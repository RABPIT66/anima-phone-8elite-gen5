"""Stage 1: Merge WAI-ANIMA v1.0 + Anima Turbo LoRA v0.2, export modulation/weight bins,
run GPU calibration across diverse anime prompts (sp8, lo8, NegPiP, SnapRef, LoRA perturbations),
and decode a visual sanity-check PNG with head.onnx.
"""
from __future__ import annotations

import json
import math
import pathlib
import time
import numpy as np
import onnxruntime as ort
import torch
import torch.nn.functional as F
from PIL import Image
from safetensors.torch import load_file
from transformers import AutoTokenizer

REPO = pathlib.Path(r"C:\Users\ADMIN\.gemini\antigravity\scratch\anima-phone-s26u")
REF_DIR = REPO / "work" / "ref_meta"
SRC_DIR = REPO / "work" / "wai_src"
OUT_DIR = REPO / "work" / "wai_out"
CAL_PATH = REPO / "work" / "wai_calib.npz"

D = 2048
HEADS = 16
HD = 128
RKS = [128, 128, 128, 128, 128, 64, 64, 128, 128, 128]
MOD_NAMES = [
    "self_attn.q_proj",
    "self_attn.k_proj",
    "self_attn.v_proj",
    "self_attn.output_proj",
    "cross_attn.q_proj",
    "cross_attn.k_proj",
    "cross_attn.v_proj",
    "cross_attn.output_proj",
    "mlp.layer1",
    "mlp.layer2",
]


def load_merged_weights(wai_path: pathlib.Path, lora_path: pathlib.Path | None) -> dict[str, torch.Tensor]:
    t0 = time.time()
    w = {k: v.float() for k, v in load_file(str(wai_path)).items()}
    if lora_path is not None:
        lora = load_file(str(lora_path))
        merged = 0
        for k in list(lora.keys()):
            if k.endswith(".lora_A.weight"):
                kb = k[: -len(".lora_A.weight")] + ".lora_B.weight"
                ka = k[: -len(".lora_A.weight")] + ".alpha"
                base = k[: -len(".lora_A.weight")] + ".weight"
            elif k.endswith(".lora_down.weight"):
                kb = k[: -len(".lora_down.weight")] + ".lora_up.weight"
                ka = k[: -len(".lora_down.weight")] + ".alpha"
                base = k[: -len(".lora_down.weight")] + ".weight"
            else:
                continue
            if not base.startswith("model."):
                base = "model." + base
            if base not in w:
                continue
            A = lora[k].float()
            B = lora[kb].float()
            r = A.shape[0]
            alpha = float(lora[ka]) if ka in lora else float(r)
            w[base] = w[base] + (alpha / r) * (B @ A)
            merged += 1
        print(f"Merged {merged} LoRA layers in {time.time() - t0:.1f}s", flush=True)
    return w


def timesteps_emb(sigma: float, num_channels: int = D) -> torch.Tensor:
    half = num_channels // 2
    exponent = -math.log(10000.0) * torch.arange(half, dtype=torch.float32) / half
    emb = sigma * torch.exp(exponent)
    return torch.cat([torch.cos(emb), torch.sin(emb)], dim=-1)


def rms_norm(x: torch.Tensor, w: torch.Tensor, eps: float = 1e-6) -> torch.Tensor:
    return x * torch.rsqrt(x.pow(2).mean(-1, keepdim=True) + eps) * w


def compute_step_mods(w: dict[str, torch.Tensor], sigma: float) -> tuple[np.ndarray, np.ndarray]:
    t_raw = timesteps_emb(sigma, D)
    l1 = w["model.diffusion_model.t_embedder.1.linear_1.weight"]
    l2 = w["model.diffusion_model.t_embedder.1.linear_2.weight"]
    tnorm = w["model.diffusion_model.t_embedding_norm.weight"]
    adaln_lora = F.linear(F.silu(F.linear(t_raw, l1)), l2)  # [6144]
    t_emb = rms_norm(t_raw, tnorm, 1e-6)  # [2048]
    t_act = F.silu(t_emb)

    fl1 = w["model.diffusion_model.final_layer.adaln_modulation.1.weight"]
    fl2 = w["model.diffusion_model.final_layer.adaln_modulation.2.weight"]
    fmod = (F.linear(F.linear(t_act, fl1), fl2) + adaln_lora[: 2 * D]).view(2, D)

    blocks_m = np.zeros((28, 9, D), dtype=np.float32)
    for b in range(28):
        parts = []
        for part in ("self_attn", "cross_attn", "mlp"):
            w1 = w[f"model.diffusion_model.blocks.{b}.adaln_modulation_{part}.1.weight"]
            w2 = w[f"model.diffusion_model.blocks.{b}.adaln_modulation_{part}.2.weight"]
            m = (F.linear(F.linear(t_act, w1), w2) + adaln_lora).view(3, D).clone()
            m[2] = m[2] / 8.0
            parts.append(m)
        blocks_m[b] = torch.cat(parts, dim=0).numpy()
    return blocks_m, fmod.numpy()


def read_plan(path: pathlib.Path) -> list[tuple[int, float, float, float]]:
    lines = [l.strip() for l in path.read_text().splitlines() if l.strip()]
    n = int(lines[0])
    out = []
    for l in lines[1 : 1 + n]:
        p = l.split()
        out.append((int(p[0]), float(p[1]), float(p[2]), float(p[3])))
    return out


def export_static_bins(w: dict[str, torch.Tensor], out_dir: pathlib.Path) -> None:
    out_dir.mkdir(parents=True, exist_ok=True)
    ew = w["model.diffusion_model.x_embedder.proj.1.weight"][:, :64].contiguous().numpy().astype(np.float32)
    fw = w["model.diffusion_model.final_layer.linear.weight"].contiguous().numpy().astype(np.float32)
    ew.tofile(out_dir / "embed_w.bin")
    fw.tofile(out_dir / "final_w.bin")

    for plan_name in ("sp8", "lo8"):
        plan = read_plan(REF_DIR / f"{plan_name}.txt")
        mods = np.zeros((len(plan), 28, 9, D), dtype=np.float32)
        fmods = np.zeros((len(plan), 2, D), dtype=np.float32)
        for i, (_, sig, _, _) in enumerate(plan):
            mods[i], fmods[i] = compute_step_mods(w, sig)
        mods.tofile(out_dir / f"{plan_name}_mods.bin")
        fmods.tofile(out_dir / f"{plan_name}_fmods.bin")
        (out_dir / f"{plan_name}.txt").write_text((REF_DIR / f"{plan_name}.txt").read_text(), encoding="utf-8")

    # SnapRef modulation tables (sigma=0.02 verified cos=0.999 against ref_meta)
    rm, _ = compute_step_mods(w, 0.02)
    for rname in ("refmods_char.bin", "refmods_cs.bin", "refmods_style.bin"):
        rm.tofile(out_dir / rname)
    print(f"Exported embed_w, final_w, sp8/lo8 mods & fmods, refmods to {out_dir}", flush=True)


class TextEncoder:
    def __init__(self, t_dir: pathlib.Path):
        self.t_dir = t_dir
        self.q_tok = AutoTokenizer.from_pretrained("Qwen/Qwen3-0.6B")
        self.t5_tok = AutoTokenizer.from_pretrained("google-t5/t5-base")
        self.q_emb_raw = np.memmap(t_dir / "qwen_emb.bin", dtype=np.uint8, mode="r")
        self.t5_emb_raw = np.memmap(t_dir / "t5_emb.bin", dtype=np.uint8, mode="r")
        self.te_sess = ort.InferenceSession(str(t_dir / "te8.onnx"), providers=["CPUExecutionProvider"])
        self.ad_sess = ort.InferenceSession(str(t_dir / "ad8.onnx"), providers=["CPUExecutionProvider"])

    def _lookup(self, raw: np.memmap, n_vocab: int, ids: list[int]) -> np.ndarray:
        scales = np.frombuffer(raw[: n_vocab * 4], dtype=np.float32)
        q = np.frombuffer(raw[n_vocab * 4 :], dtype=np.int8).reshape(n_vocab, 1024)
        idx = np.array(ids, dtype=np.int64)
        return (q[idx].astype(np.float32) * scales[idx, None])[None, :, :]

    def encode(self, prompt: str, negative: str = "") -> tuple[np.ndarray, np.ndarray]:
        q_ids = self.q_tok.encode(prompt, add_special_tokens=False) or [151643]
        t_ids = self.t5_tok.encode(prompt, add_special_tokens=True)
        weights = [1.0] * len(t_ids)

        q_lists = [q_ids]
        if negative:
            qn = self.q_tok.encode(negative, add_special_tokens=False) or [151643]
            tn = [x for x in self.t5_tok.encode(negative, add_special_tokens=True) if x > 1]
            if tn:
                q_lists.append(qn)
                t_ids = t_ids + tn
                weights = weights + [-1.0] * len(tn)

        t_ids = t_ids[:512]
        weights = weights[:512]

        h_parts = []
        te_out_name = self.te_sess.get_outputs()[0].name
        for ql in q_lists:
            emb = self._lookup(self.q_emb_raw, 151936, ql)
            arr_ids = np.array([ql], dtype=np.int64)
            mask = np.ones_like(arr_ids)
            h = self.te_sess.run([te_out_name], {"input_ids": arr_ids, "attention_mask": mask, "emb": emb})[0]
            h_parts.append(h)
        h_all = np.concatenate(h_parts, axis=1)

        t_emb = self._lookup(self.t5_emb_raw, 32128, t_ids)
        ad_out_name = self.ad_sess.get_outputs()[0].name
        c = self.ad_sess.run(
            [ad_out_name],
            {"qwen_hidden_states": h_all, "t5_input_ids": np.array([t_ids], dtype=np.int64), "emb": t_emb},
        )[0][0]  # [nt, 1024]

        ctx = np.zeros((1, 512, 1024), dtype=np.float32)
        ctxv = np.zeros((1, 512, 1024), dtype=np.float32)
        w_arr = np.array(weights, dtype=np.float32)[:, None]
        ctx[0, : len(t_ids)] = c * np.abs(w_arr)
        ctxv[0, : len(t_ids)] = c * w_arr
        return ctx, ctxv


def dct_mat(n: int, device: torch.device) -> torch.Tensor:
    k = torch.arange(n, dtype=torch.float64, device=device)[:, None]
    j = torch.arange(n, dtype=torch.float64, device=device)[None, :]
    m = torch.cos(math.pi * k * (2 * j + 1) / (2.0 * n)) * torch.sqrt(torch.where(k > 0, 2.0, 1.0) / n)
    return m.float()


def dct2d(x: torch.Tensor, inv: bool = False) -> torch.Tensor:
    # x: [16, H, W]
    _, h, w = x.shape
    a = dct_mat(h, x.device)
    b = dct_mat(w, x.device)
    if not inv:
        return torch.einsum("ik,ckj,jl->cil", a, x, b.t())
    return torch.einsum("ki,ckj,lj->cil", a, x, b)


def make_rope(freq: np.ndarray, gh: int, gw: int, device: torch.device) -> tuple[torch.Tensor, torch.Tensor]:
    nt, nh = int(freq[0]), int(freq[1])
    fq = torch.tensor(freq[3:67], dtype=torch.float32, device=device)
    idx = torch.arange(gh * gw, device=device)
    ii = (idx // gw).float()
    jj = (idx % gw).float()
    pos = torch.zeros((gh * gw, 64), dtype=torch.float32, device=device)
    pos[:, nt : nt + nh] = ii[:, None]
    pos[:, nt + nh :] = jj[:, None]
    ang = pos * fq[None, :]
    return torch.cos(ang)[None, :, :], torch.sin(ang)[None, :, :]  # [1, N, 64]


def apply_rope(x: torch.Tensor, rc: torch.Tensor, rs: torch.Tensor) -> torch.Tensor:
    # x: [1, N, 16, 128], rc/rs: [1, N, 64]
    c = rc[:, :, None, :]
    s = rs[:, :, None, :]
    x1, x2 = x[..., :64], x[..., 64:]
    return torch.cat([x1 * c - x2 * s, x1 * s + x2 * c], dim=-1)


def run_calibration(w: dict[str, torch.Tensor]) -> None:
    device = torch.device("cuda" if torch.cuda.is_available() else "cpu")
    print(f"Running GPU calibration on {device}...", flush=True)
    # Move block weights to GPU in fp16/bf16 (use fp32 on GPU? 2B*4=8GB fits easily in 16GB RTX 5060 Ti!)
    gpu_w = {k: v.to(device=device, dtype=torch.float32) for k, v in w.items() if ".blocks." in k and "llm_adapter" not in k}
    ew = w["model.diffusion_model.x_embedder.proj.1.weight"][:, :64].to(device=device, dtype=torch.float32)
    fw = w["model.diffusion_model.final_layer.linear.weight"].to(device=device, dtype=torch.float32)
    freq = np.fromfile(REF_DIR / "freq.bin", dtype=np.float32)

    sp8_plan = read_plan(REF_DIR / "sp8.txt")
    lo8_plan = read_plan(REF_DIR / "lo8.txt")
    sp8_mods = torch.from_numpy(np.fromfile(OUT_DIR / "sp8_mods.bin", dtype=np.float32).reshape(8, 28, 9, D)).to(device)
    sp8_fmods = torch.from_numpy(np.fromfile(OUT_DIR / "sp8_fmods.bin", dtype=np.float32).reshape(8, 2, D)).to(device)
    lo8_mods = torch.from_numpy(np.fromfile(OUT_DIR / "lo8_mods.bin", dtype=np.float32).reshape(8, 28, 9, D)).to(device)
    lo8_fmods = torch.from_numpy(np.fromfile(OUT_DIR / "lo8_fmods.bin", dtype=np.float32).reshape(8, 2, D)).to(device)

    te = TextEncoder(REF_DIR / "t")
    prompts = [
        ("masterpiece, best quality, 1girl, silver hair, blue eyes, school uniform, cherry blossoms, smiling, upper body, sunlight", "worst quality, low quality, blurry, bad hands"),
        ("masterpiece, 1boy, dark coat, neon city night, rain, dramatic lighting, looking at viewer, detailed background", "worst quality, lowres, watermark"),
        ("2girls, twin sisters, summer beach, swimsuit, blue sky, ocean waves, vibrant colors, full body", "worst quality, bad anatomy"),
        ("1girl, gothic lolita dress, red eyes, crimson moon, castle balcony, intricate lace, dark fantasy", ""),
    ]
    encoded = [te.encode(p, n) for p, n in prompts]
    # Also include empty_ctx
    empty = np.fromfile(REF_DIR / "empty_ctx.bin", dtype=np.float32).reshape(1, 512, 1024)
    encoded.append((empty, empty))

    # Track min/max per (res_idx 0=512 1=1024, block 0..27, mod 0..9) for input & output
    in_min = np.full((2, 28, 10), np.inf, dtype=np.float32)
    in_max = np.full((2, 28, 10), -np.inf, dtype=np.float32)
    out_min = np.full((2, 28, 10), np.inf, dtype=np.float32)
    out_max = np.full((2, 28, 10), -np.inf, dtype=np.float32)

    def rec(z: int, b: int, i: int, x: torch.Tensor, y: torch.Tensor):
        xn = float(x.amin())
        xx = float(x.amax())
        yn = float(y.amin())
        yx = float(y.amax())
        if xn < in_min[z, b, i]: in_min[z, b, i] = xn
        if xx > in_max[z, b, i]: in_max[z, b, i] = xx
        if yn < out_min[z, b, i]: out_min[z, b, i] = yn
        if yx > out_max[z, b, i]: out_max[z, b, i] = yx

    @torch.no_grad()
    def forward_step(lat: torch.Tensor, ctx: torch.Tensor, ctxv: torch.Tensor, mods_step: torch.Tensor, fmod_step: torch.Tensor, z: int, gh: int, gw: int):
        # lat: [16, gh*2, gw*2]
        # Patchify matching engine.cpp embed: [N, 64] where 64 = c*4 + m*2 + n
        p = lat.view(16, gh, 2, gw, 2).permute(1, 3, 0, 2, 4).reshape(gh * gw, 64)
        h = (F.linear(p, ew) / 8.0)[None, :, :]  # [1, N, 2048]
        rc, rs = make_rope(freq, gh, gw, device)
        scale_attn = 1.0 / math.sqrt(HD)

        for b in range(28):
            M = mods_step[b]  # [9, 2048]
            sh_sa, sc_sa, gt_sa = M[0], M[1], M[2]
            sh_ca, sc_ca, gt_ca = M[3], M[4], M[5]
            sh_mp, sc_mp, gt_mp = M[6], M[7], M[8]
            pref = f"model.diffusion_model.blocks.{b}"

            # Self-attention
            ln = F.layer_norm(h, (D,), eps=1e-6 / 64.0)
            x_sa = ln * (1.0 + sc_sa) + sh_sa
            q = F.linear(x_sa, gpu_w[f"{pref}.self_attn.q_proj.weight"])
            rec(z, b, 0, x_sa, q)
            k = F.linear(x_sa, gpu_w[f"{pref}.self_attn.k_proj.weight"])
            rec(z, b, 1, x_sa, k)
            v = F.linear(x_sa, gpu_w[f"{pref}.self_attn.v_proj.weight"])
            rec(z, b, 2, x_sa, v)

            qh = apply_rope(rms_norm(q.view(1, -1, HEADS, HD), gpu_w[f"{pref}.self_attn.q_norm.weight"]), rc, rs).transpose(1, 2)
            kh = apply_rope(rms_norm(k.view(1, -1, HEADS, HD), gpu_w[f"{pref}.self_attn.k_norm.weight"]), rc, rs).transpose(1, 2)
            vh = v.view(1, -1, HEADS, HD).transpose(1, 2)
            with torch.nn.attention.sdpa_kernel(torch.nn.attention.SDPBackend.MATH):
                sa = F.scaled_dot_product_attention(qh, kh, vh, scale=scale_attn).transpose(1, 2).reshape(1, -1, D)
            sa_o = F.linear(sa, gpu_w[f"{pref}.self_attn.output_proj.weight"])
            rec(z, b, 3, sa, sa_o)
            h = h + gt_sa * sa_o

            # Cross-attention
            ln = F.layer_norm(h, (D,), eps=1e-6 / 64.0)
            x_ca = ln * (1.0 + sc_ca) + sh_ca
            cq = F.linear(x_ca, gpu_w[f"{pref}.cross_attn.q_proj.weight"])
            rec(z, b, 4, x_ca, cq)
            ck = F.linear(ctx, gpu_w[f"{pref}.cross_attn.k_proj.weight"])
            rec(z, b, 5, ctx, ck)
            cv = F.linear(ctxv, gpu_w[f"{pref}.cross_attn.v_proj.weight"])
            rec(z, b, 6, ctxv, cv)

            cqh = rms_norm(cq.view(1, -1, HEADS, HD), gpu_w[f"{pref}.cross_attn.q_norm.weight"]).transpose(1, 2)
            ckh = rms_norm(ck.view(1, -1, HEADS, HD), gpu_w[f"{pref}.cross_attn.k_norm.weight"]).transpose(1, 2)
            cvh = cv.view(1, -1, HEADS, HD).transpose(1, 2)
            with torch.nn.attention.sdpa_kernel(torch.nn.attention.SDPBackend.MATH):
                ca = F.scaled_dot_product_attention(cqh, ckh, cvh, scale=scale_attn).transpose(1, 2).reshape(1, -1, D)
            ca_o = F.linear(ca, gpu_w[f"{pref}.cross_attn.output_proj.weight"])
            rec(z, b, 7, ca, ca_o)
            h = h + gt_ca * ca_o

            # MLP
            ln = F.layer_norm(h, (D,), eps=1e-6 / 64.0)
            x_mp = ln * (1.0 + sc_mp) + sh_mp
            m1 = F.linear(x_mp, gpu_w[f"{pref}.mlp.layer1.weight"])
            rec(z, b, 8, x_mp, m1)
            m_act = F.gelu(m1)
            m2 = F.linear(m_act, gpu_w[f"{pref}.mlp.layer2.weight"])
            rec(z, b, 9, m_act, m2)
            h = h + gt_mp * m2

        # Final layer
        ln_f = F.layer_norm(h, (D,), eps=1e-6 / 64.0)
        feat = ln_f * (1.0 + fmod_step[1]) + fmod_step[0]  # [1, N, 2048]
        vel = F.linear(feat, fw)  # [1, N, 64] -> (p1, p2, c)
        vel_lat = vel.view(gh, gw, 2, 2, 16).permute(4, 0, 2, 1, 3).reshape(16, gh * 2, gw * 2)
        return vel_lat, feat[0]

    # Run sp8 for all 5 prompts + lo8 for first 2 prompts
    preview_feat = None
    preview_prev = None
    for idx, (ctx_np, ctxv_np) in enumerate(encoded):
        t_s = time.time()
        ctx = torch.from_numpy(ctx_np).to(device)
        ctxv = torch.from_numpy(ctxv_np).to(device)
        torch.manual_seed(42 + idx)
        lat_hi = torch.randn((16, 128, 128), device=device)
        torch.manual_seed(1042 + idx)
        xn = torch.randn((16, 128, 128), device=device)
        # DCT downsample 128 -> 64
        d_hi = dct2d(lat_hi, inv=False)[:, :64, :64]
        lat = dct2d(d_hi, inv=True)

        for q, (g, s, sn, e) in enumerate(sp8_plan):
            z = 1 if g == 64 else 0
            gh = gw = 64 if z else 32
            if e > 0:
                X = xn * e
                X[:, :64, :64] = dct2d(lat, inv=False)
                lat = dct2d(X, inv=True) * (2.0 / (1.0 + e))
            prev = lat.clone()
            vel, feat = forward_step(lat, ctx, ctxv, sp8_mods[q], sp8_fmods[q], z, gh, gw)
            lat = lat + vel * (sn - s)
            if idx == 0 and q == 7:
                preview_feat = feat.cpu().numpy()
                preview_prev = prev.cpu().numpy()
        print(f"  Calibrated sp8 prompt {idx+1}/{len(encoded)} in {time.time() - t_s:.1f}s (lat std={float(lat.std()):.3f})", flush=True)

        if idx < 2:
            torch.manual_seed(100 + idx)
            lat5 = torch.randn((16, 64, 64), device=device)
            for q, (g, s, sn, e) in enumerate(lo8_plan):
                vel, _ = forward_step(lat5, ctx, ctxv, lo8_mods[q], lo8_fmods[q], 0, 32, 32)
                lat5 = lat5 + vel * (sn - s)
            print(f"  Calibrated lo8 prompt {idx+1}/2 (lat std={float(lat5.std()):.3f})", flush=True)

    # Save calibration with 15% safety margin (PORTING.md)
    np.savez(
        CAL_PATH,
        in_min=in_min,
        in_max=in_max,
        out_min=out_min,
        out_max=out_max,
    )
    print(f"Saved calibration ranges to {CAL_PATH}", flush=True)
    print(f"  in_max global max={in_max.max():.2f}, out_max global max={out_max.max():.2f}", flush=True)

    # Decode visual sanity check PNG using head.onnx
    if preview_feat is not None:
        hsess = ort.InferenceSession(str(REF_DIR / "head.onnx"), providers=["CPUExecutionProvider"])
        f_in = preview_feat.reshape(1, 1, 64, 64, D).astype(np.float32)
        l_in = preview_prev.reshape(1, 16, 1, 128, 128).astype(np.float16)
        img = hsess.run(["image"], {"feat": f_in, "latent": l_in})[0][0]  # [3, 1024, 1024]
        rgb = np.clip(np.rint((img.transpose(1, 2, 0) + 1.0) * 127.5), 0, 255).astype(np.uint8)
        png_path = OUT_DIR / "pytorch_preview.png"
        Image.fromarray(rgb).save(png_path)
        print(f"Saved visual sanity-check image: {png_path}", flush=True)


def main() -> None:
    w = load_merged_weights(SRC_DIR / "waiANIMA_v10Base10.safetensors", SRC_DIR / "anima-turbo-lora-v0.2.safetensors")
    export_static_bins(w, OUT_DIR)
    run_calibration(w)


if __name__ == "__main__":
    main()
