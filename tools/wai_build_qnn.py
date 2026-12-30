"""Stage 2 & 3: Compact Anima 2B QDQ ONNX block bundles (u0..u3 x {1024,512}),
compile with QNN 2.53 for Galaxy S26 Ultra (Snapdragon 8 Elite Gen 5, soc_model=87, htp_arch=81),
and merge into p0_{512,1024}.onnx and p1_{512,1024}.onnx EPContext wrappers.

Compact graph design (~340 nodes/block, ~2,400 nodes per 7-block bundle):
  - Shared QDQ input for SA q/k/v projections
  - Single Split ops instead of per-head Slice+Reshape loops
  - 16-head sequential attention with (head - 4) * 1e-6 ordering (~155MB working buffer)
  - 2-chunk MLP for N=4096 (peak MLP activation 32MB) and 1-chunk for N=1024
  - Single-op opset 23 RMSNormalization and Gelu
  - W8A16 QDQ for all 10 Linear layers per block + fully quantized QDQ LoRA branches using lq.bin
"""
from __future__ import annotations

import argparse
import math
import pathlib
import time
import numpy as np
import onnx
from onnx import TensorProto, helper, numpy_helper

REPO = pathlib.Path(r"C:\Users\ADMIN\.gemini\antigravity\scratch\anima-phone-s26u")
REF_DIR = REPO / "work" / "ref_meta"
SRC_DIR = REPO / "work" / "wai_src"
OUT_DIR = REPO / "work" / "wai_out"
ONNX_DIR = REPO / "work" / "wai_onnx"
CAL_PATH = REPO / "work" / "wai_calib.npz"

SOC_MODEL = "87"
HTP_ARCH = "81"
D = 2048
HEADS = 16
HD = 128
NR = 1024
RKS = [128, 128, 128, 128, 128, 64, 64, 128, 128, 128]
INS = [2048, 2048, 2048, 2048, 2048, 1024, 1024, 2048, 2048, 8192]
OUS = [2048, 2048, 2048, 2048, 2048, 2048, 2048, 2048, 8192, 2048]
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


def load_merged_np(wai_path: pathlib.Path, lora_path: pathlib.Path | None) -> dict[str, np.ndarray]:
    import torch
    from safetensors.torch import load_file

    w = {k: v.float() for k, v in load_file(str(wai_path)).items()}
    if lora_path is not None:
        lora = load_file(str(lora_path))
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
    return {k: v.numpy() for k, v in w.items() if ".blocks." in k and "llm_adapter" not in k}


class GraphBuilder:
    def __init__(self, weights: dict[str, np.ndarray], calib: dict[str, np.ndarray], lq: np.ndarray):
        self.w = weights
        self.calib = calib
        self.lq = lq.reshape(2, 28, 10)
        self.nodes: list[onnx.NodeProto] = []
        self.inits: list[onnx.TensorProto] = []
        self.const_cache: dict[str, str] = {}
        self.uid = 0

    def name(self, p: str) -> str:
        self.uid += 1
        return f"{p}_{self.uid}"

    def add_init(self, name: str, arr: np.ndarray) -> str:
        self.inits.append(numpy_helper.from_array(arr, name=name))
        return name

    def scalar_f16(self, val: float, tag: str) -> str:
        key = f"f16_{tag}"
        if key not in self.const_cache:
            self.const_cache[key] = self.add_init(key, np.array(val, dtype=np.float16))
        return self.const_cache[key]

    def scalar_f32(self, val: float, tag: str) -> str:
        key = f"f32_{tag}"
        if key not in self.const_cache:
            self.const_cache[key] = self.add_init(key, np.array(val, dtype=np.float32))
        return self.const_cache[key]

    def scalar_i8(self, val: int, tag: str) -> str:
        key = f"i8_{tag}"
        if key not in self.const_cache:
            self.const_cache[key] = self.add_init(key, np.array(val, dtype=np.int8))
        return self.const_cache[key]

    def scalar_u16(self, val: int, tag: str) -> str:
        key = f"u16_{tag}"
        if key not in self.const_cache:
            self.const_cache[key] = self.add_init(key, np.array(val, dtype=np.uint16))
        return self.const_cache[key]

    def i64_1d(self, vals: list[int], tag: str) -> str:
        key = f"i64_{tag}"
        if key not in self.const_cache:
            self.const_cache[key] = self.add_init(key, np.array(vals, dtype=np.int64))
        return self.const_cache[key]

    def op(self, op_type: str, inputs: list[str], outputs: list[str] | None = None, **attrs) -> str:
        if outputs is None:
            outputs = [self.name(op_type.lower())]
        self.nodes.append(helper.make_node(op_type, inputs, outputs, **attrs))
        return outputs[0]

    def op_multi(self, op_type: str, inputs: list[str], n_out: int, prefix: str, **attrs) -> list[str]:
        outs = [self.name(f"{prefix}_{i}") for i in range(n_out)]
        self.nodes.append(helper.make_node(op_type, inputs, outs, **attrs))
        return outs

    def cast(self, x: str, to: int) -> str:
        return self.op("Cast", [x], to=to)

    def split_equal(self, x: str, axis: int, num_outputs: int, prefix: str = "sp") -> list[str]:
        return self.op_multi("Split", [x], num_outputs, prefix, axis=axis, num_outputs=num_outputs)

    def qdq_u16_asym(self, x_f32: str, lo: float, hi: float, tag: str) -> str:
        span = max(hi - lo, 1e-3)
        lo2 = min(lo - 0.15 * span, 0.0)
        hi2 = max(hi + 0.15 * span, 0.0)
        scale = max((hi2 - lo2) / 65535.0, 1e-7)
        zp = int(np.clip(round(-lo2 / scale), 0, 65535))
        sc_n = self.add_init(f"sc_{tag}", np.array(scale, dtype=np.float32))
        zp_n = self.add_init(f"zp_{tag}", np.array(zp, dtype=np.uint16))
        q = self.op("QuantizeLinear", [x_f32, sc_n, zp_n])
        return self.op("DequantizeLinear", [q, sc_n, zp_n])

    def qdq_u16_sym(self, x_f32: str, lim: float, tag: str) -> str:
        scale = max(lim / 32767.0, 1e-7)
        sc_n = self.add_init(f"sc_{tag}", np.array(scale, dtype=np.float32))
        zp_n = self.scalar_u16(32768, "32768")
        q = self.op("QuantizeLinear", [x_f32, sc_n, zp_n])
        return self.op("DequantizeLinear", [q, sc_n, zp_n])

    def make_linear_weights_dq(self, b: int, i: int, z: int) -> tuple[str, str, str, str]:
        key = f"w_{b}_{i}"
        w_orig = self.w[f"model.diffusion_model.blocks.{b}.{MOD_NAMES[i]}.weight"]  # [OUT, IN]
        w_t = np.ascontiguousarray(w_orig.T, dtype=np.float32)  # [IN, OUT]
        max_abs = np.max(np.abs(w_t), axis=0)
        w_scale = np.maximum(max_abs / 127.0, 1e-8).astype(np.float32)
        w_q = np.clip(np.rint(w_t / w_scale[None, :]), -127, 127).astype(np.int8)
        w_z = np.zeros((w_t.shape[1],), dtype=np.int8)
        self.add_init(f"{key}_q", w_q)
        self.add_init(f"{key}_s", w_scale)
        self.add_init(f"{key}_z", w_z)

        w_dq = self.op("DequantizeLinear", [f"{key}_q", f"{key}_s", f"{key}_z"], axis=1)
        inv127 = self.scalar_f32(1.0 / 127.0, "inv127")
        z_i8 = self.scalar_i8(0, "0")
        a_dq = self.op("DequantizeLinear", [f"A{b}_{i}", inv127, z_i8])
        b_dq = self.op("DequantizeLinear", [f"B{b}_{i}", inv127, z_i8])
        g_sc = self.add_init(f"lq_{z}_{b}_{i}", np.array(float(self.lq[z, b, i]), dtype=np.float32))
        g_zp = self.scalar_u16(0, "0")
        g_dq = self.op("DequantizeLinear", [f"G{b}_{i}", g_sc, g_zp])
        return w_dq, a_dq, b_dq, g_dq

    def quantize_input(self, x_f16: str, lo: float, hi: float, tag: str) -> str:
        return self.qdq_u16_asym(self.cast(x_f16, TensorProto.FLOAT), lo, hi, tag)

    def linear_lora_from_dq(
        self,
        x_dq: str,
        in_lo: float,
        in_hi: float,
        b: int,
        i: int,
        z: int,
        dq_pack: tuple[str, str, str, str],
        tag_suffix: str = "",
    ) -> str:
        w_dq, a_dq, b_dq, g_dq = dq_pack
        out_lo = float(self.calib["out_min"][z, b, i])
        out_hi = float(self.calib["out_max"][z, b, i])

        y_main = self.op("MatMul", [x_dq, w_dq])
        y_main_dq = self.qdq_u16_asym(y_main, out_lo, out_hi, f"ym_{b}_{i}{tag_suffix}")

        in_lim = max(abs(in_lo), abs(in_hi), 1.0)
        out_lim = max(abs(out_lo), abs(out_hi), 1.0) * 1.3
        t1_lim = max(16.0 * in_lim, 32.0)
        t2_lim = max(t1_lim * 0.5, 16.0)

        t1 = self.op("MatMul", [x_dq, a_dq])
        t1_dq = self.qdq_u16_sym(t1, t1_lim, f"l1_{b}_{i}{tag_suffix}")
        t2 = self.op("Mul", [t1_dq, g_dq])
        t2_dq = self.qdq_u16_sym(t2, t2_lim, f"l2_{b}_{i}{tag_suffix}")
        ly = self.op("MatMul", [t2_dq, b_dq])
        ly_dq = self.qdq_u16_sym(ly, out_lim, f"ly_{b}_{i}{tag_suffix}")

        y_sum = self.op("Add", [y_main_dq, ly_dq])
        y_out_dq = self.qdq_u16_asym(y_sum, out_lo * 1.15, out_hi * 1.15, f"yo_{b}_{i}{tag_suffix}")
        return self.cast(y_out_dq, TensorProto.FLOAT16)

    def linear_lora(self, x_f16: str, b: int, i: int, z: int, dq_pack: tuple[str, str, str, str], tag_suffix: str = "") -> str:
        in_lo = float(self.calib["in_min"][z, b, i])
        in_hi = float(self.calib["in_max"][z, b, i])
        x_dq = self.quantize_input(x_f16, in_lo, in_hi, f"in_{b}_{i}{tag_suffix}")
        return self.linear_lora_from_dq(x_dq, in_lo, in_hi, b, i, z, dq_pack, tag_suffix)

    def layer_norm_f16(self, x_f16: str) -> str:
        if "ln_ones" not in self.const_cache:
            self.const_cache["ln_ones"] = self.add_init("ln_ones", np.ones((D,), dtype=np.float16))
            self.const_cache["ln_zeros"] = self.add_init("ln_zeros", np.zeros((D,), dtype=np.float16))
        return self.op(
            "LayerNormalization",
            [x_f16, self.const_cache["ln_ones"], self.const_cache["ln_zeros"]],
            axis=-1,
            epsilon=1e-6 / 64.0,
        )

    def rms_norm_hd(self, x_f16: str, b: int, key_suffix: str) -> str:
        w_name = f"rn_{b}_{key_suffix.replace('.', '_')}"
        if w_name not in self.const_cache:
            arr = self.w[f"model.diffusion_model.blocks.{b}.{key_suffix}"].astype(np.float16)
            self.const_cache[w_name] = self.add_init(w_name, arr)
        return self.op("RMSNormalization", [x_f16, self.const_cache[w_name]], axis=-1, epsilon=1e-6)

    def apply_rope_4d(self, x_4d: str, rc_4d: str, rs_4d: str) -> str:
        """x_4d: [1, N, 16, 128] fp16; rc_4d, rs_4d: [1, N, 1, 64] fp16."""
        x1, x2 = self.split_equal(x_4d, axis=3, num_outputs=2, prefix="rp")
        o1 = self.op("Sub", [self.op("Mul", [x1, rc_4d]), self.op("Mul", [x2, rs_4d])])
        o2 = self.op("Add", [self.op("Mul", [x1, rs_4d]), self.op("Mul", [x2, rc_4d])])
        return self.op("Concat", [o1, o2], axis=3)

    def build_bundle(
        self,
        group: int,
        z: int,
        b_start: int | None = None,
        b_end: int | None = None,
    ) -> onnx.ModelProto:
        if b_start is None:
            b_start = group * 7
        if b_end is None:
            b_end = b_start + 7
        # z: 0 = 512급(1024토큰), 1 = 1024급(4096토큰), 2 = 768급 전용(2400토큰)
        N = 2400 if z == 2 else (4096 if z == 1 else 1024)
        tag_name = "768" if z == 2 else ("1024" if z == 1 else "512")
        cal_z = 1 if z >= 1 else 0
        has_ref = (group in (0, 1, 2) and z == 0) or (group == 2 and z >= 1)
        emit_kv = group in (0, 1, 2) and z == 0

        inputs: list[onnx.ValueInfoProto] = [
            helper.make_tensor_value_info(f"h{group}", TensorProto.FLOAT16, [1, N, D]),
            helper.make_tensor_value_info("ctx", TensorProto.FLOAT, [1, 512, 1024]),
            helper.make_tensor_value_info("ctx_v", TensorProto.FLOAT, [1, 512, 1024]),
        ]
        if has_ref:
            inputs.append(helper.make_tensor_value_info(f"rb{group}", TensorProto.FLOAT, [1, 1, NR]))
        inputs.extend([
            helper.make_tensor_value_info("rc", TensorProto.FLOAT, [1, N, 64]),
            helper.make_tensor_value_info("rs", TensorProto.FLOAT, [1, N, 64]),
        ])
        for b in range(b_start, b_end):
            inputs.append(helper.make_tensor_value_info(f"M{b}", TensorProto.FLOAT, [1, 9, D]))
        if has_ref:
            for b in range(b_start, b_end):
                inputs.extend([
                    helper.make_tensor_value_info(f"rk{b}", TensorProto.INT8, [1, D, NR]),
                    helper.make_tensor_value_info(f"rks{b}", TensorProto.FLOAT, [1, D, 1]),
                    helper.make_tensor_value_info(f"rv{b}", TensorProto.INT8, [1, NR, D]),
                    helper.make_tensor_value_info(f"rvs{b}", TensorProto.FLOAT, [1, 1, D]),
                ])
        for b in range(b_start, b_end):
            for i in range(10):
                inputs.extend([
                    helper.make_tensor_value_info(f"A{b}_{i}", TensorProto.INT8, [INS[i], RKS[i]]),
                    helper.make_tensor_value_info(f"B{b}_{i}", TensorProto.INT8, [RKS[i], OUS[i]]),
                    helper.make_tensor_value_info(f"G{b}_{i}", TensorProto.UINT16, [1, 1, RKS[i]]),
                ])

        ctx_16 = self.cast("ctx", TensorProto.FLOAT16)
        ctxv_16 = self.cast("ctx_v", TensorProto.FLOAT16)
        sh_rc4 = self.i64_1d([1, N, 1, 64], "rc4")
        rc_4d = self.op("Reshape", [self.cast("rc", TensorProto.FLOAT16), sh_rc4])
        rs_4d = self.op("Reshape", [self.cast("rs", TensorProto.FLOAT16), sh_rc4])

        sa_mask = None
        if has_ref:
            rb_16 = self.cast(f"rb{group}", TensorProto.FLOAT16)
            zeros_n = self.add_init(f"zeros_mask_{N}", np.zeros((1, 1, N), dtype=np.float16))
            sa_mask = self.op("Concat", [zeros_n, rb_16], axis=2)  # [1, 1, N + 1024]

        one_16 = self.scalar_f16(1.0, "1")
        attn_sc = self.scalar_f16(1.0 / math.sqrt(HD), "attn_sc")
        eps_ord = self.scalar_f16(1e-6, "eps_ord")

        sh_n_hd = self.i64_1d([1, N, HEADS, HD], "n_hd")
        sh_n_d = self.i64_1d([1, N, D], "n_d")
        sh_ctx_hd = self.i64_1d([1, 512, HEADS, HD], "ctx_hd")
        sh_h_n = self.i64_1d([1, N, HD], "h_n")
        sh_h_512 = self.i64_1d([1, 512, HD], "h_512")

        h_cur = f"h{group}"
        kv_outputs: list[onnx.ValueInfoProto] = []

        for b in range(b_start, b_end):
            # Split M{b} [1, 9, D] -> 9 tensors of [1, 1, D] in 1 op!
            m_16 = self.cast(f"M{b}", TensorProto.FLOAT16)
            m_s = self.split_equal(m_16, axis=1, num_outputs=9, prefix=f"m{b}")
            sh_sa, sc_sa, gt_sa = m_s[0], self.op("Add", [m_s[1], one_16]), m_s[2]
            sh_ca, sc_ca, gt_ca = m_s[3], self.op("Add", [m_s[4], one_16]), m_s[5]
            sh_mp, sc_mp, gt_mp = m_s[6], self.op("Add", [m_s[7], one_16]), m_s[8]

            dq = [self.make_linear_weights_dq(b, i, cal_z) for i in range(10)]

            # ---- 1. Self-Attention ----
            ln_sa = self.layer_norm_f16(h_cur)
            x_sa = self.op("Add", [self.op("Mul", [ln_sa, sc_sa]), sh_sa])
            # Share ONE quantized input across Q, K, V projections!
            sa_lo = min(float(self.calib["in_min"][cal_z, b, 0]), float(self.calib["in_min"][cal_z, b, 1]), float(self.calib["in_min"][cal_z, b, 2]))
            sa_hi = max(float(self.calib["in_max"][cal_z, b, 0]), float(self.calib["in_max"][cal_z, b, 1]), float(self.calib["in_max"][cal_z, b, 2]))
            x_sa_dq = self.quantize_input(x_sa, sa_lo, sa_hi, f"xsa_{b}")

            q_lin = self.linear_lora_from_dq(x_sa_dq, sa_lo, sa_hi, b, 0, cal_z, dq[0])
            k_lin = self.linear_lora_from_dq(x_sa_dq, sa_lo, sa_hi, b, 1, cal_z, dq[1])
            v_lin = self.linear_lora_from_dq(x_sa_dq, sa_lo, sa_hi, b, 2, cal_z, dq[2])

            q4 = self.apply_rope_4d(self.rms_norm_hd(self.op("Reshape", [q_lin, sh_n_hd]), b, "self_attn.q_norm.weight"), rc_4d, rs_4d)
            k_norm4 = self.rms_norm_hd(self.op("Reshape", [k_lin, sh_n_hd]), b, "self_attn.k_norm.weight")
            if emit_kv:
                self.op("Reshape", [k_norm4, sh_n_d], outputs=[f"k{b}"])
                self.op("Identity", [v_lin], outputs=[f"v{b}"])
                kv_outputs.append(helper.make_tensor_value_info(f"k{b}", TensorProto.FLOAT16, [1, NR, D]))
                kv_outputs.append(helper.make_tensor_value_info(f"v{b}", TensorProto.FLOAT16, [1, NR, D]))

            k4 = self.op("Mul", [self.apply_rope_4d(k_norm4, rc_4d, rs_4d), attn_sc])
            # Transpose [1, N, 16, 128] -> [1, 16, N, 128] (and K -> [1, 16, 128, N]) then Split into 16 heads!
            q_bhnd = self.op("Transpose", [q4], perm=[0, 2, 1, 3])
            k_bhdn = self.op("Transpose", [k4], perm=[0, 2, 3, 1])
            v_bhnd = self.op("Transpose", [self.op("Reshape", [v_lin, sh_n_hd])], perm=[0, 2, 1, 3])

            q_heads = [self.op("Reshape", [t, sh_h_n]) for t in self.split_equal(q_bhnd, axis=1, num_outputs=HEADS, prefix=f"qh{b}")]
            k_heads_raw = self.split_equal(k_bhdn, axis=1, num_outputs=HEADS, prefix=f"kh{b}")
            v_heads_raw = self.split_equal(v_bhnd, axis=1, num_outputs=HEADS, prefix=f"vh{b}")
            sh_h_nt = self.i64_1d([1, HD, N], "h_nt")
            k_heads = [self.op("Reshape", [t, sh_h_nt]) for t in k_heads_raw]
            v_heads = [self.op("Reshape", [t, sh_h_n]) for t in v_heads_raw]

            if has_ref:
                inv127_f32 = self.scalar_f32(1.0 / 127.0, "inv127")
                z_i8 = self.scalar_i8(0, "0")
                rk_f32 = self.op("DequantizeLinear", [f"rk{b}", inv127_f32, z_i8])
                rk_16 = self.op("Mul", [self.op("Mul", [self.cast(rk_f32, TensorProto.FLOAT16), self.cast(f"rks{b}", TensorProto.FLOAT16)]), attn_sc])
                sh_rk4 = self.i64_1d([1, HEADS, HD, NR], "rk4")
                sh_h_nrt = self.i64_1d([1, HD, NR], "h_nrt")
                rk_sp = [self.op("Reshape", [t, sh_h_nrt]) for t in self.split_equal(self.op("Reshape", [rk_16, sh_rk4]), axis=1, num_outputs=HEADS, prefix=f"rkh{b}")]

                rv_f32 = self.op("DequantizeLinear", [f"rv{b}", inv127_f32, z_i8])
                rv_16 = self.op("Mul", [self.cast(rv_f32, TensorProto.FLOAT16), self.cast(f"rvs{b}", TensorProto.FLOAT16)])
                sh_rv4 = self.i64_1d([1, NR, HEADS, HD], "rv4")
                sh_h_nr = self.i64_1d([1, NR, HD], "h_nr")
                rv_bh = self.op("Transpose", [self.op("Reshape", [rv_16, sh_rv4])], perm=[0, 2, 1, 3])
                rv_sp = [self.op("Reshape", [t, sh_h_nr]) for t in self.split_equal(rv_bh, axis=1, num_outputs=HEADS, prefix=f"rvh{b}")]

                k_heads = [self.op("Concat", [k_heads[hh], rk_sp[hh]], axis=2) for hh in range(HEADS)]
                v_heads = [self.op("Concat", [v_heads[hh], rv_sp[hh]], axis=1) for hh in range(HEADS)]

            sa_outs_all: list[str] = []
            sa_chunks = 2 if z >= 1 else 1
            if sa_chunks == 2:
                q_head_parts = [self.split_equal(qh, axis=1, num_outputs=2, prefix=f"qhp{b}_{hh}") for hh, qh in enumerate(q_heads)]
                prev_chunk_dep: str | None = None
                for ci in range(2):
                    sa_outs: list[str] = []
                    for hh in range(HEADS):
                        qh = q_head_parts[hh][ci]
                        if hh >= 1:
                            qh = self.op("Add", [qh, self.op("Mul", [sa_outs[hh - 1], eps_ord])])
                        elif prev_chunk_dep is not None:
                            qh = self.op("Add", [qh, self.op("Mul", [prev_chunk_dep, eps_ord])])
                        scores = self.op("MatMul", [qh, k_heads[hh]])
                        if has_ref:
                            scores = self.op("Add", [scores, sa_mask])
                        probs = self.op("Softmax", [scores], axis=-1)
                        sa_outs.append(self.op("MatMul", [probs, v_heads[hh]]))
                    prev_chunk_dep = sa_outs[-1]
                    sa_outs_all.append(self.op("Concat", sa_outs, axis=2))
                sa_cat = self.op("Concat", sa_outs_all, axis=1)  # [1, N, 2048]
            else:
                sa_outs = []
                for hh in range(HEADS):
                    qh = q_heads[hh]
                    if hh >= 1:
                        qh = self.op("Add", [qh, self.op("Mul", [sa_outs[hh - 1], eps_ord])])
                    scores = self.op("MatMul", [qh, k_heads[hh]])
                    if has_ref:
                        scores = self.op("Add", [scores, sa_mask])
                    probs = self.op("Softmax", [scores], axis=-1)
                    sa_outs.append(self.op("MatMul", [probs, v_heads[hh]]))
                sa_cat = self.op("Concat", sa_outs, axis=2)  # [1, N, 2048]
            sa_o = self.linear_lora(sa_cat, b, 3, cal_z, dq[3])
            h_cur = self.op("Add", [h_cur, self.op("Mul", [gt_sa, sa_o])])

            # ---- 2. Cross-Attention ----
            ln_ca = self.layer_norm_f16(h_cur)
            x_ca = self.op("Add", [self.op("Mul", [ln_ca, sc_ca]), sh_ca])
            cq_lin = self.linear_lora(x_ca, b, 4, cal_z, dq[4])
            ck_lin = self.linear_lora(ctx_16, b, 5, cal_z, dq[5])
            cv_lin = self.linear_lora(ctxv_16, b, 6, cal_z, dq[6])

            cq4 = self.rms_norm_hd(self.op("Reshape", [cq_lin, sh_n_hd]), b, "cross_attn.q_norm.weight")
            ck4 = self.op("Mul", [self.rms_norm_hd(self.op("Reshape", [ck_lin, sh_ctx_hd]), b, "cross_attn.k_norm.weight"), attn_sc])
            cv4 = self.op("Reshape", [cv_lin, sh_ctx_hd])

            cq_bh = self.op("Transpose", [cq4], perm=[0, 2, 1, 3])
            ck_bh = self.op("Transpose", [ck4], perm=[0, 2, 3, 1])
            cv_bh = self.op("Transpose", [cv4], perm=[0, 2, 1, 3])
            sh_h_512t = self.i64_1d([1, HD, 512], "h_512t")

            cq_heads = [self.op("Reshape", [t, sh_h_n]) for t in self.split_equal(cq_bh, axis=1, num_outputs=HEADS, prefix=f"cqh{b}")]
            ck_heads = [self.op("Reshape", [t, sh_h_512t]) for t in self.split_equal(ck_bh, axis=1, num_outputs=HEADS, prefix=f"ckh{b}")]
            cv_heads = [self.op("Reshape", [t, sh_h_512]) for t in self.split_equal(cv_bh, axis=1, num_outputs=HEADS, prefix=f"cvh{b}")]

            ca_outs: list[str] = []
            for hh in range(HEADS):
                cqh = cq_heads[hh]
                if hh >= 1:
                    cqh = self.op("Add", [cqh, self.op("Mul", [ca_outs[hh - 1], eps_ord])])
                cscores = self.op("MatMul", [cqh, ck_heads[hh]])
                cprobs = self.op("Softmax", [cscores], axis=-1)
                ca_outs.append(self.op("MatMul", [cprobs, cv_heads[hh]]))
            ca_cat = self.op("Concat", ca_outs, axis=2)
            ca_o = self.linear_lora(ca_cat, b, 7, cal_z, dq[7])
            h_cur = self.op("Add", [h_cur, self.op("Mul", [gt_ca, ca_o])])

            # ---- 3. MLP (2 chunks for N=4096/2400 to keep peak activation <=32MB, 1 chunk for N=1024) ----
            ln_mp = self.layer_norm_f16(h_cur)
            x_mp = self.op("Add", [self.op("Mul", [ln_mp, sc_mp]), sh_mp])
            if z >= 1:
                x_parts = self.split_equal(x_mp, axis=1, num_outputs=2, prefix=f"mp{b}")
                m_outs = []
                for ci, xp in enumerate(x_parts):
                    m1 = self.linear_lora(xp, b, 8, cal_z, dq[8], f"_c{ci}")
                    m_act = self.op("Gelu", [m1], approximate="none")
                    m_outs.append(self.linear_lora(m_act, b, 9, cal_z, dq[9], f"_c{ci}"))
                m2 = self.op("Concat", m_outs, axis=1)
            else:
                m1 = self.linear_lora(x_mp, b, 8, cal_z, dq[8])
                m_act = self.op("Gelu", [m1], approximate="none")
                m2 = self.linear_lora(m_act, b, 9, cal_z, dq[9])

            next_h_name = f"h{group + 1}" if b == b_end - 1 else self.name(f"h_b{b}")
            h_cur = self.op("Add", [h_cur, self.op("Mul", [gt_mp, m2])], outputs=[next_h_name])

        outputs = [helper.make_tensor_value_info(f"h{group + 1}", TensorProto.FLOAT16, [1, N, D])] + kv_outputs
        graph = helper.make_graph(self.nodes, f"u{group}_{tag_name}", inputs, outputs, self.inits)
        return helper.make_model(graph, ir_version=10, opset_imports=[helper.make_opsetid("", 23)])


def lower_ir(path: pathlib.Path, ir_version: int = 10) -> None:
    m = onnx.load(str(path))
    if m.ir_version > ir_version:
        m.ir_version = ir_version
        onnx.save(m, str(path))


def compile_shared_qnn(entries: list[tuple[pathlib.Path, pathlib.Path]]) -> None:
    import onnxruntime as ort
    import onnxruntime_qnn as qnn

    dev = [d for d in ort.get_ep_devices() if d.ep_name == "QNNExecutionProvider"][:1]
    if not dev:
        ort.register_execution_provider_library("QNNExecutionProvider", qnn.get_library_path())
        dev = [d for d in ort.get_ep_devices() if d.ep_name == "QNNExecutionProvider"][:1]
    if not dev:
        raise RuntimeError("QNNExecutionProvider not available")

    first_out = entries[0][1]
    first_out.parent.mkdir(parents=True, exist_ok=True)
    for _, out_p in entries:
        if out_p.exists():
            out_p.unlink()
    qnn_bin = first_out.with_name(first_out.stem + "_qnn.bin")
    if qnn_bin.exists():
        qnn_bin.unlink()

    keep = []
    for i, (src_p, out_p) in enumerate(entries):
        src, out = str(src_p), str(out_p)
        t0 = time.time()
        so = ort.SessionOptions()
        cfg = {
            "session.disable_cpu_ep_fallback": "1",
            "ep.context_enable": "1",
            "ep.context_file_path": out,
            "ep.context_embed_mode": "0",
            "ep.share_ep_contexts": "1",
        }
        if i == len(entries) - 1:
            cfg["ep.stop_share_ep_contexts"] = "1"
        for k, v in cfg.items():
            so.add_session_config_entry(k, v)
        so.add_provider_for_devices(
            dev,
            {
                "backend_path": qnn.get_qnn_htp_path(),
                "soc_model": SOC_MODEL,
                "htp_arch": HTP_ARCH,
                "enable_htp_fp16_precision": "1",
                "enable_htp_spill_fill_buffer": "1",
                "htp_graph_finalization_optimization_mode": "3",
            },
        )
        print(f"[QNN HTP v{HTP_ARCH}] Compiling {src_p.name} -> {out_p.name} ...", flush=True)
        keep.append(ort.InferenceSession(src, so))
        print(f"  done in {time.time() - t0:.1f}s", flush=True)
    del keep
    for _, out_p in entries:
        lower_ir(out_p)
        m = onnx.load(str(out_p))
        for n in m.graph.node:
            attrs = {a.name: (a.s.decode() if a.type == 3 else a.i) for a in n.attribute if a.name in ("ep_cache_context", "max_size", "ep_sdk_version")}
            print(f"  {out_p.name}: node={n.name} attrs={attrs}", flush=True)
    if qnn_bin.exists():
        print(f"  shared bin {qnn_bin.name}: {qnn_bin.stat().st_size / 1e6:.1f} MB", flush=True)


def merge_ep_pair(a_path: pathlib.Path, b_path: pathlib.Path, out_path: pathlib.Path, mid_tensor: str) -> None:
    ma = onnx.load(str(a_path))
    mb = onnx.load(str(b_path))

    for m in (ma, mb):
        for node in m.graph.node:
            for attr in node.attribute:
                if attr.name == "ep_cache_context":
                    attr.s = pathlib.Path(attr.s.decode()).name.encode()

    seen_in: set[str] = set()
    merged_inputs = []
    for vi in list(ma.graph.input) + list(mb.graph.input):
        if vi.name == mid_tensor or vi.name in seen_in:
            continue
        seen_in.add(vi.name)
        merged_inputs.append(vi)

    merged_outputs = [vi for vi in ma.graph.output if vi.name != mid_tensor] + list(mb.graph.output)
    merged_value_info = [vi for vi in ma.graph.output if vi.name == mid_tensor]
    merged_nodes = list(ma.graph.node) + list(mb.graph.node)

    opsets: dict[str, int] = {}
    for op in list(ma.opset_import) + list(mb.opset_import):
        opsets[op.domain] = max(opsets.get(op.domain, 0), op.version)

    g = helper.make_graph(merged_nodes, out_path.stem, merged_inputs, merged_outputs, value_info=merged_value_info)
    out_m = helper.make_model(
        g,
        ir_version=10,
        opset_imports=[helper.make_opsetid(dom, ver) for dom, ver in opsets.items()],
    )
    onnx.save(out_m, str(out_path))
    print(f"Merged {a_path.name} + {b_path.name} -> {out_path.name} (in={len(merged_inputs)}, out={len(merged_outputs)})", flush=True)


def verify_qnnhook_parse(onnx_path: pathlib.Path) -> list[tuple[str, str]]:
    raw = onnx_path.read_bytes().decode("latin1")
    k = "QNNExecutionProvider_QNNExecutionProvider_"
    want = []
    last = ""
    i = 0
    while i < len(raw):
        if raw.startswith(k, i):
            e = i + len(k)
            while e < len(raw) and (raw[e].isdigit() or raw[e] == "_"):
                e += 1
            t = raw[i:e]
            if t.endswith("_1_0"):
                last = t
            i = e
        elif raw.startswith("_qnn.bin", i):
            e = i
            while e > 0 and (raw[e - 1].isalnum() or raw[e - 1] == "_"):
                e -= 1
            want.append((last, raw[e : i + 8]))
            i += 8
        else:
            i += 1
    return want


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--smoke-block", type=int, default=None, help="Export & test single block b")
    parser.add_argument("--export-only", action="store_true", help="Only export u0..u3 ONNX graphs")
    parser.add_argument("--compile-only", action="store_true", help="Only QNN-compile already exported ONNX graphs")
    parser.add_argument("--groups", type=str, default="0,1,2,3", help="Comma-separated group indices (0..3)")
    args = parser.parse_args()

    ONNX_DIR.mkdir(parents=True, exist_ok=True)
    OUT_DIR.mkdir(parents=True, exist_ok=True)
    groups = [int(x) for x in args.groups.split(",") if x.strip()]

    if args.smoke_block is not None:
        b = args.smoke_block
        if not args.compile_only:
            w = load_merged_np(SRC_DIR / "waiANIMA_v10Base10.safetensors", SRC_DIR / "anima-turbo-lora-v0.2.safetensors")
            cal = dict(np.load(CAL_PATH))
            lq = np.fromfile(REF_DIR / "lq.bin", dtype=np.float32)
            for z, tag in ((1, "1024"), (2, "768"), (0, "512")):
                t0 = time.time()
                m = GraphBuilder(w, cal, lq).build_bundle(0, z, b_start=b, b_end=b + 1)
                p = ONNX_DIR / f"smoke_b{b}_{tag}.onnx"
                onnx.save(m, str(p))
                print(f"Exported {p.name} ({p.stat().st_size / 1e6:.1f} MB, {len(m.graph.node)} nodes) in {time.time() - t0:.1f}s", flush=True)
        if not args.export_only:
            compile_shared_qnn([
                (ONNX_DIR / f"smoke_b{b}_1024.onnx", ONNX_DIR / f"smoke_b{b}_qnn_1024.onnx"),
                (ONNX_DIR / f"smoke_b{b}_768.onnx", ONNX_DIR / f"smoke_b{b}_qnn_768.onnx"),
                (ONNX_DIR / f"smoke_b{b}_512.onnx", ONNX_DIR / f"smoke_b{b}_qnn_512.onnx"),
            ])
        return

    res_modes = ((1, "1024"), (2, "768"), (0, "512"))
    if not args.compile_only:
        w = load_merged_np(SRC_DIR / "waiANIMA_v10Base10.safetensors", SRC_DIR / "anima-turbo-lora-v0.2.safetensors")
        cal = dict(np.load(CAL_PATH))
        lq = np.fromfile(REF_DIR / "lq.bin", dtype=np.float32)
        for g in groups:
            for z, tag in res_modes:
                t0 = time.time()
                m = GraphBuilder(w, cal, lq).build_bundle(g, z)
                p = ONNX_DIR / f"u{g}_{tag}.onnx"
                onnx.save(m, str(p))
                print(f"Exported {p.name} ({p.stat().st_size / 1e6:.1f} MB, {len(m.graph.node)} nodes) in {time.time() - t0:.1f}s", flush=True)

    if not args.export_only:
        for g in groups:
            compile_shared_qnn([
                (ONNX_DIR / f"u{g}_1024.onnx", OUT_DIR / f"u{g}_1024.onnx"),
                (ONNX_DIR / f"u{g}_768.onnx", OUT_DIR / f"u{g}_768.onnx"),
                (ONNX_DIR / f"u{g}_512.onnx", OUT_DIR / f"u{g}_512.onnx"),
            ])
        if set(groups) >= {0, 1}:
            for tag in ("1024", "768", "512"):
                out_p = OUT_DIR / f"p0_{tag}.onnx"
                merge_ep_pair(OUT_DIR / f"u0_{tag}.onnx", OUT_DIR / f"u1_{tag}.onnx", out_p, "h1")
                print("  qnnhook parse:", verify_qnnhook_parse(out_p), flush=True)
        if set(groups) >= {2, 3}:
            for tag in ("1024", "768", "512"):
                out_p = OUT_DIR / f"p1_{tag}.onnx"
                merge_ep_pair(OUT_DIR / f"u2_{tag}.onnx", OUT_DIR / f"u3_{tag}.onnx", out_p, "h3")
                print("  qnnhook parse:", verify_qnnhook_parse(out_p), flush=True)


if __name__ == "__main__":
    main()
