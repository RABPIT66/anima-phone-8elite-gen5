"""Compile Anima 2B ONNX block bundles & pixel head for Galaxy S26 Ultra (Snapdragon 8 Elite Gen 5).

Target QNN parameters (from PORTING.md / ExecuTorch qc_schema.py):
  SoC: Snapdragon 8 Elite Gen 5 (SM8850 / SM8850-AC)
  soc_model = "87"
  htp_arch  = "81" (Hexagon HTP v81)

Requirements on PC (Windows / Linux x64):
  pip install onnx onnxruntime onnxruntime-qnn==2.9.0  # (QNN 2.53 matching APK qnn-runtime 2.53.0)

Usage:
  python tools/compile_s26u_v81.py --src-dir work/onnx_src --out-dir work/s26u_v81
  python tools/compile_s26u_v81.py --manifest-only --model-dir work/s26u_models --update-app-manifest
"""
from __future__ import annotations

import argparse
import hashlib
import pathlib
import sys


SOC_MODEL = "87"
HTP_ARCH = "81"
TARGET_IR_VERSION = 10


def sha256_file(path: pathlib.Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as f:
        for chunk in iter(lambda: f.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()


def lower_ir_version(onnx_path: pathlib.Path, ir_version: int = TARGET_IR_VERSION) -> None:
    import onnx

    model = onnx.load(str(onnx_path))
    if model.ir_version > ir_version:
        model.ir_version = ir_version
        onnx.save(model, str(onnx_path))


def compile_bundle_pair(src_1024: pathlib.Path, src_512: pathlib.Path, out_1024: pathlib.Path, out_512: pathlib.Path) -> None:
    import onnxruntime as ort
    import onnxruntime_qnn as qnn

    ort.register_execution_provider_library("QNNExecutionProvider", qnn.get_library_path())
    dev = [d for d in ort.get_ep_devices() if d.ep_name == "QNNExecutionProvider"][:1]
    if not dev:
        raise RuntimeError("QNNExecutionProvider device not found. Check onnxruntime-qnn installation.")

    out_1024.parent.mkdir(parents=True, exist_ok=True)
    keep = []
    pairs = [(str(src_1024), str(out_1024)), (str(src_512), str(out_512))]
    for i, (src, out) in enumerate(pairs):
        so = ort.SessionOptions()
        cfg = {
            "session.disable_cpu_ep_fallback": "1",
            "ep.context_enable": "1",
            "ep.context_file_path": out,
            "ep.context_embed_mode": "0",
            "ep.share_ep_contexts": "1",
        }
        if i == len(pairs) - 1:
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
        print(f"[S26U HTP v{HTP_ARCH}] Compiling {src} -> {out} ...", flush=True)
        keep.append(ort.InferenceSession(src, so))
    del keep
    lower_ir_version(out_1024)
    lower_ir_version(out_512)


def compile_single(src: pathlib.Path, out: pathlib.Path) -> None:
    import onnxruntime as ort
    import onnxruntime_qnn as qnn

    ort.register_execution_provider_library("QNNExecutionProvider", qnn.get_library_path())
    dev = [d for d in ort.get_ep_devices() if d.ep_name == "QNNExecutionProvider"][:1]
    if not dev:
        raise RuntimeError("QNNExecutionProvider device not found.")
    out.parent.mkdir(parents=True, exist_ok=True)
    so = ort.SessionOptions()
    for k, v in {
        "session.disable_cpu_ep_fallback": "1",
        "ep.context_enable": "1",
        "ep.context_file_path": str(out),
        "ep.context_embed_mode": "0",
    }.items():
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
    print(f"[S26U HTP v{HTP_ARCH}] Compiling {src} -> {out} ...", flush=True)
    ort.InferenceSession(str(src), so)
    lower_ir_version(out)


def generate_manifest(model_dir: pathlib.Path) -> str:
    rows = []
    for path in sorted(model_dir.rglob("*")):
        if not path.is_file():
            continue
        rel = path.relative_to(model_dir).as_posix()
        if rel in {"verified.tsv", "models.tsv", "LICENSE.md", "NOTICE.txt", "README.md"} or rel.startswith("licenses/") or rel.endswith(".part"):
            continue
        rows.append(f"{sha256_file(path)}\t{path.stat().st_size}\t{rel}")
    return "\n".join(rows) + ("\n" if rows else "")


def main() -> int:
    parser = argparse.ArgumentParser(description="Compile Anima 2B ONNX models for Snapdragon 8 Elite Gen 5 (HTP v81).")
    parser.add_argument("--src-dir", type=pathlib.Path, help="Directory with u0..u3_{512,1024}.onnx and optional headn_src.onnx")
    parser.add_argument("--out-dir", type=pathlib.Path, help="Output directory for HTP v81 EPContext .onnx and _qnn.bin files")
    parser.add_argument("--manifest-only", action="store_true", help="Only generate models.tsv manifest from --model-dir")
    parser.add_argument("--model-dir", type=pathlib.Path, help="Complete model directory to hash into models.tsv")
    parser.add_argument("--update-app-manifest", action="store_true", help="Write manifest to app/src/main/assets/models.tsv")
    args = parser.parse_args()

    repo_root = pathlib.Path(__file__).resolve().parent.parent

    if not args.manifest_only:
        if not args.src_dir or not args.out_dir:
            parser.error("--src-dir and --out-dir are required unless --manifest-only is set")
        for g in range(4):
            s1024 = args.src_dir / f"u{g}_1024.onnx"
            s512 = args.src_dir / f"u{g}_512.onnx"
            if s1024.is_file() and s512.is_file():
                compile_bundle_pair(s1024, s512, args.out_dir / f"u{g}_1024.onnx", args.out_dir / f"u{g}_512.onnx")
        head_src = args.src_dir / "headn_src.onnx"
        if head_src.is_file():
            compile_single(head_src, args.out_dir / "headn.onnx")
        print("Done compiling HTP v81 graphs. Remember to pair u0+u1 -> p0 and u2+u3 -> p1 EPContext wrappers per PORTING.md.")

    if args.model_dir:
        manifest = generate_manifest(args.model_dir)
        out_manifest = (repo_root / "app/src/main/assets/models.tsv") if args.update_app_manifest else (args.model_dir / "models.tsv")
        out_manifest.write_text(manifest, encoding="utf-8", newline="\n")
        print(f"Wrote {len(manifest.splitlines())} entries to {out_manifest}")

    return 0


if __name__ == "__main__":
    raise SystemExit(main())
