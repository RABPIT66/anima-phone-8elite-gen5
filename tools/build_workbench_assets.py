"""Convert Project Tagging Workbench JSON assets into compact Android assets for anima-phone.

Outputs:
  1. app/src/main/assets/workbench_tags.json
     Structured tag dictionary (12 categories, 87 subcategories, 745 tags) with Korean labels,
     descriptions, detailed guides, search aliases, dependencies, and advanced flags.
  2. app/src/main/assets/tag_covariance.acov
     Compact gzip-compressed binary co-occurrence/covariance table (743x743 float32 joint probabilities)
     allowing exact on-device covariance, phi, conditional probability, lift, and log2-lift computation.

Binary format (little-endian, gzip compressed):
  magic:      b"ACOV" (4 bytes)
  version:    uint32 = 1
  total_rows: uint64
  tag_count:  uint32 (N)
  tags:       N entries of [uint16 utf8_len][utf8 bytes]
  counts:     N * uint32  (seed/candidate occurrence count)
  probs:      N * float32 (marginal probability P(tag))
  joint_prob: N * N * float32 (row-major P(seed_i and cand_j))
"""
from __future__ import annotations

import argparse
import gzip
import hashlib
import json
import math
import pathlib
import shutil
import struct
import sys
import zlib


DEFAULT_WORKBENCH = pathlib.Path(r"C:\Users\ADMIN\Documents\ChatGPT\Project Tagging Workbench")
REPO_ROOT = pathlib.Path(__file__).resolve().parent.parent


def norm_tag(value: str) -> str:
    return " ".join(str(value or "").replace("_", " ").split()).strip().lower()


def build_dictionary(src_dict: dict) -> dict:
    groups_out = []
    for group in src_dict.get("groups", []):
        subgroups_out = []
        for sub in group.get("subgroups", []):
            tags_out = []
            for item in sub.get("tags", []):
                entry = {
                    "id": item.get("id", ""),
                    "tag": item["tag"],
                    "kor": item.get("kor_label", ""),
                    "desc": item.get("desc", ""),
                    "detail": item.get("desc_detail", ""),
                    "grade": int(item.get("grade", 1)),
                    "aliases": [a for a in item.get("search_tags", []) if isinstance(a, str) and a.strip()],
                }
                if item.get("promptTag") is not None:
                    entry["promptTag"] = item["promptTag"]
                if item.get("seedTag") is not None:
                    entry["seedTag"] = item["seedTag"]
                if item.get("forcedDependencies"):
                    entry["deps"] = list(item["forcedDependencies"])
                if item.get("advanced"):
                    entry["advanced"] = True
                if item.get("advancedNote"):
                    entry["advancedNote"] = item["advancedNote"]
                if item.get("excludeRecommendation"):
                    entry["excludeRec"] = True
                if item.get("specialBackground"):
                    entry["specialBg"] = True
                tags_out.append(entry)
            sub_entry = {
                "key": sub["key"],
                "name": sub.get("name", sub["key"]),
                "tags": tags_out,
            }
            if sub.get("relatedTags"):
                sub_entry["relatedTags"] = list(sub["relatedTags"])
            if sub.get("separatorBefore"):
                sub_entry["separatorBefore"] = True
            subgroups_out.append(sub_entry)
        groups_out.append({
            "id": group["id"],
            "title": group.get("title", group["id"]),
            "accent": group.get("accent", "95,179,163"),
            "subgroups": subgroups_out,
        })

    rec = src_dict.get("recommendation", {})
    return {
        "version": 1,
        "source": "Project Tagging Workbench",
        "groups": groups_out,
        "excludedGroups": list(rec.get("excludedGroups", ["scene_background"])),
        "seedGroups": rec.get("seedGroups", {}),
        "bucketWeights": rec.get("bucketWeights", {}),
    }


def build_covariance_binary(src_rec: dict) -> tuple[bytes, dict]:
    total_rows = int(src_rec["total_rows"])
    candidates: dict = src_rec["candidates"]
    relations: dict = src_rec["relations"]

    # Unified ordered tag vocabulary (preserve candidate order, append any relation-only keys)
    tags: list[str] = list(candidates.keys())
    seen = {norm_tag(t) for t in tags}
    for key in relations.keys():
        n = norm_tag(key)
        if n not in seen:
            tags.append(key)
            seen.add(n)

    n = len(tags)
    tag_to_idx = {norm_tag(t): i for i, t in enumerate(tags)}

    counts = [0] * n
    probs = [0.0] * n
    for i, tag in enumerate(tags):
        rec = candidates.get(tag) or relations.get(tag) or {}
        counts[i] = int(rec.get("n", 0))
        bp = rec.get("bp", rec.get("p"))
        probs[i] = float(bp) if bp is not None else (counts[i] / total_rows if total_rows > 0 else 0.0)

    # Row-major joint probability matrix [seed_i][cand_j]
    jp = [0.0] * (n * n)
    populated = 0
    for seed_tag, seed_rec in relations.items():
        si = tag_to_idx.get(norm_tag(seed_tag))
        if si is None:
            continue
        pairs = seed_rec.get("r") or seed_rec.get("candidates") or {}
        row_off = si * n
        for cand_tag, pair in pairs.items():
            ci = tag_to_idx.get(norm_tag(cand_tag))
            if ci is None:
                continue
            val = float(pair.get("jp", 0.0))
            jp[row_off + ci] = val
            if val > 0.0:
                populated += 1

    buf = bytearray()
    buf.extend(b"ACOV")
    buf.extend(struct.pack("<IQI", 1, total_rows, n))
    for tag in tags:
        encoded = tag.encode("utf-8")
        buf.extend(struct.pack("<H", len(encoded)))
        buf.extend(encoded)
    buf.extend(struct.pack(f"<{n}I", *counts))
    buf.extend(struct.pack(f"<{n}f", *probs))
    buf.extend(struct.pack(f"<{n * n}f", *jp))

    # Sanity-check exact covariance/lift reconstruction on sample pairs
    max_cov_err = 0.0
    max_ll_err = 0.0
    checked = 0
    for seed_tag, seed_rec in list(relations.items())[:25]:
        si = tag_to_idx[norm_tag(seed_tag)]
        ps = probs[si]
        ns = counts[si]
        pairs = seed_rec.get("r") or {}
        for cand_tag, pair in list(pairs.items())[:40]:
            ci = tag_to_idx.get(norm_tag(cand_tag))
            if ci is None:
                continue
            pc = probs[ci]
            p_sc = jp[si * n + ci]
            cov = p_sc - ps * pc
            cp = (p_sc / ps) if ps > 0 else 0.0
            lift = (cp / pc) if pc > 0 else 0.0
            ll = math.log2(lift) if lift > 0 else 0.0
            max_cov_err = max(max_cov_err, abs(cov - float(pair.get("cv", 0.0))))
            if float(pair.get("lf", 0.0)) > 0:
                max_ll_err = max(max_ll_err, abs(ll - float(pair.get("ll", 0.0))))
            checked += 1

    stats = {
        "tag_count": n,
        "total_rows": total_rows,
        "nonzero_pairs": populated,
        "raw_bytes": len(buf),
        "checked_pairs": checked,
        "max_cov_err": max_cov_err,
        "max_ll_err": max_ll_err,
    }
    return bytes(buf), stats


def build_pose_meta_and_packs(wb_root: pathlib.Path, out_dir: pathlib.Path) -> None:
    assets_dir = wb_root / "assets"
    json_dir = assets_dir / "json"

    # 1. Combined pose catalog + compatibility metadata
    cat = json.loads((json_dir / "pose_catalog.json").read_text(encoding="utf-8"))
    compat_list = json.loads((json_dir / "pose_compatibility.json").read_text(encoding="utf-8"))
    compat_map = {}
    for row in compat_list:
        code = row.get("code")
        comp = row.get("compatibility", "ok")
        if code and comp != "ok":
            entry = {"c": comp}
            if row.get("note"):
                entry["n"] = row["note"]
            compat_map[code] = entry
    pose_meta = {
        "groups": cat.get("groups", []),
        "poses": [
            {"code": p["code"], "tags": p.get("tags", []), "group": p.get("group", ""), "label": p.get("label", "")}
            for p in cat.get("poses", [])
        ],
        "compat": compat_map,
    }
    out_meta = out_dir / "pose_meta.json"
    out_meta.write_text(json.dumps(pose_meta, ensure_ascii=False, separators=(",", ":")), encoding="utf-8")

    # 2. Extract OpenPose-only depth WebP images from pose_img.pak into compact pose_depth.pak
    pose_pak_src = assets_dir / "pose_img.pak"
    if pose_pak_src.is_file():
        magic = b"TGPAK\x00\x01\x00"
        hdr = struct.Struct("<8sQQ")
        with pose_pak_src.open("rb") as src:
            m, idx_off, idx_sz = hdr.unpack(src.read(hdr.size))
            if m != magic:
                raise RuntimeError("Invalid pose_img.pak magic")
            src.seek(idx_off)
            src_index = json.loads(src.read(idx_sz))

            angles = [f"A{h}{v}" for h in (1, 2, 3, 4) for v in (1, 2, 3)]
            wanted_keys = []
            for p in pose_meta["poses"]:
                for ang in angles:
                    k = f"pose_img/OpenPose/{p['code']}_{ang}.png"
                    kh = hashlib.sha256(k.encode("utf-8")).hexdigest()
                    if kh in src_index:
                        wanted_keys.append((kh, src_index[kh]))

            out_pose_pak = out_dir / "pose_depth.pak"
            new_index = {}
            with out_pose_pak.open("wb") as dst:
                dst.write(hdr.pack(magic, 0, 0))
                for kh, entry in wanted_keys:
                    pos, stored, start, size, codec, crc = entry
                    src.seek(pos)
                    raw = src.read(stored)
                    new_pos = dst.tell()
                    dst.write(raw)
                    new_index[kh] = [new_pos, stored, start, size, codec, crc]
                end_off = dst.tell()
                encoded = json.dumps(new_index, separators=(",", ":")).encode("ascii")
                dst.write(encoded)
                dst.seek(0)
                dst.write(hdr.pack(magic, end_off, len(encoded)))
        print(f"pose_meta.json: {len(pose_meta['poses'])} poses, {len(compat_map)} compat warnings, {out_meta.stat().st_size:,} B")
        print(f"pose_depth.pak: {len(new_index)} OpenPose depth images, {out_pose_pak.stat().st_size:,} B")

    # 3. Copy tag_img.pak -> tag_cards.pak directly (770 WebP tag card illustrations)
    tag_pak_src = assets_dir / "tag_img.pak"
    if tag_pak_src.is_file():
        out_tag_pak = out_dir / "tag_cards.pak"
        shutil.copyfile(tag_pak_src, out_tag_pak)
        print(f"tag_cards.pak: {out_tag_pak.stat().st_size:,} B")

    # 4. Build expression stats, manifest, and expr_chibi.pak (layered WebP chibi face previews)
    build_expression_assets(wb_root, out_dir)


def build_expression_assets(wb_root: pathlib.Path, out_dir: pathlib.Path) -> None:
    assets_dir = wb_root / "assets"
    stats_src = assets_dir / "json" / "expression_stats.json"
    chibi_dir = assets_dir / "expr_chibi_v5"
    manifest_src = chibi_dir / "manifest.json"
    if not stats_src.is_file() or not manifest_src.is_file():
        print("Expression assets not found in Workbench; skipping.")
        return

    stats_data = json.loads(stats_src.read_text(encoding="utf-8"))
    out_stats = out_dir / "expression_stats.json"
    out_stats.write_text(json.dumps(stats_data, ensure_ascii=False, separators=(",", ":")), encoding="utf-8")

    manifest_data = json.loads(manifest_src.read_text(encoding="utf-8"))
    out_manifest = out_dir / "expr_chibi_manifest.json"
    out_manifest.write_text(json.dumps(manifest_data, ensure_ascii=False, separators=(",", ":")), encoding="utf-8")

    magic = b"TGPAK\x00\x01\x00"
    hdr = struct.Struct("<8sQQ")
    out_pak = out_dir / "expr_chibi.pak"
    webp_files = sorted(chibi_dir.rglob("*.webp"))
    new_index = {}
    with out_pak.open("wb") as dst:
        dst.write(hdr.pack(magic, 0, 0))
        for fp in webp_files:
            rel_key = "expr_chibi_v5/" + fp.relative_to(chibi_dir).as_posix()
            raw = fp.read_bytes()
            kh = hashlib.sha256(rel_key.encode("utf-8")).hexdigest()
            pos = dst.tell()
            dst.write(raw)
            crc = zlib.crc32(raw) & 0xFFFFFFFF
            new_index[kh] = [pos, len(raw), 0, len(raw), "webp", crc]
        end_off = dst.tell()
        encoded = json.dumps(new_index, separators=(",", ":")).encode("ascii")
        dst.write(encoded)
        dst.seek(0)
        dst.write(hdr.pack(magic, end_off, len(encoded)))

    print(f"expression_stats.json: {len(stats_data.get('tags', []))} tags, {out_stats.stat().st_size:,} B")
    print(f"expr_chibi_manifest.json: {out_manifest.stat().st_size:,} B")
    print(f"expr_chibi.pak: {len(new_index)} WebP layers, {out_pak.stat().st_size:,} B")


def build_wd_taxonomy(wb_root: pathlib.Path, out_dir: pathlib.Path) -> None:
    """Convert Workbench wd_tag_taxonomy.json (CC-BY-4.0 Mexes) into compact gzipped tag->bucket TSV."""
    src_path = wb_root / "assets/json/wd_tag_taxonomy.json"
    if not src_path.is_file():
        return
    data = json.loads(src_path.read_text(encoding="utf-8"))
    slots = data.get("slots", [])

    def slot_to_bucket(raw_slot: str) -> str:
        parts = str(raw_slot or "").split(":", 1)
        cat = parts[0]
        sub = parts[1] if len(parts) > 1 else ""
        if cat == "appearance":
            return "people" if sub == "demographics" else ("body" if sub == "anatomy" else "appearance")
        if cat == "clothing":
            return "clothing"
        if cat == "equipment":
            return "equipment"
        if cat == "pose":
            return "expression" if sub == "expression" else ("scene" if sub == "camera" else "pose")
        if cat == "scenery":
            return "scene"
        if cat == "creature":
            return "creature"
        if cat == "other":
            if sub == "character":
                return "character"
            if sub in ("copyright", "artist"):
                return "source"
            if sub == "unclassified":
                return "unknown"
            return "style"
        return "unknown"

    slot_buckets = [slot_to_bucket(s) for s in slots]
    tags_map = data.get("tags", {})
    aliases_map = data.get("aliases", {})

    resolved: dict[str, str] = {}
    for raw_tag, idx in tags_map.items():
        if isinstance(idx, int) and 0 <= idx < len(slot_buckets):
            b = slot_buckets[idx]
            if b != "unknown":
                resolved[norm_tag(raw_tag)] = b
    for alias, target in aliases_map.items():
        ak = norm_tag(alias)
        tk = norm_tag(target)
        if ak and ak not in resolved and tk in resolved:
            resolved[ak] = resolved[tk]

    lines = [f"{k}\t{v}" for k, v in sorted(resolved.items())]
    gz = gzip.compress(("\n".join(lines) + "\n").encode("utf-8"), compresslevel=9, mtime=0)
    out_path = out_dir / "wd_taxonomy.tsv.gz"
    out_path.write_bytes(gz)
    print(f"wd_taxonomy.tsv.gz: {len(lines):,} classified tags, {len(gz):,} B")


def main() -> int:
    parser = argparse.ArgumentParser(description="Build compact Workbench tag & covariance assets.")
    parser.add_argument("--workbench", type=pathlib.Path, default=DEFAULT_WORKBENCH)
    parser.add_argument("--out-dir", type=pathlib.Path, default=REPO_ROOT / "app/src/main/assets")
    args = parser.parse_args()

    json_dir = args.workbench / "assets/json"
    dict_path = json_dir / "tag_dictionary.json"
    rec_path = json_dir / "tag_recommendations.json"
    if not dict_path.is_file() or not rec_path.is_file():
        print(f"Missing Workbench assets in {json_dir}", file=sys.stderr)
        return 1

    args.out_dir.mkdir(parents=True, exist_ok=True)

    with dict_path.open(encoding="utf-8") as f:
        src_dict = json.load(f)
    compact_dict = build_dictionary(src_dict)
    out_dict = args.out_dir / "workbench_tags.json"
    out_dict.write_text(json.dumps(compact_dict, ensure_ascii=False, separators=(",", ":")), encoding="utf-8")

    with rec_path.open(encoding="utf-8") as f:
        src_rec = json.load(f)
    raw_bin, stats = build_covariance_binary(src_rec)
    gz_bin = gzip.compress(raw_bin, compresslevel=9, mtime=0)
    out_cov = args.out_dir / "tag_covariance.acov"
    out_cov.write_bytes(gz_bin)

    tag_total = sum(len(s["tags"]) for g in compact_dict["groups"] for s in g["subgroups"])
    print(f"workbench_tags.json: {len(compact_dict['groups'])} groups, {tag_total} tags, {out_dict.stat().st_size:,} bytes")
    print(
        f"tag_covariance.acov: {stats['tag_count']}x{stats['tag_count']} matrix, "
        f"{stats['nonzero_pairs']:,} nonzero pairs, raw={stats['raw_bytes']:,} B -> gz={len(gz_bin):,} B "
        f"(max_cov_err={stats['max_cov_err']:.2e}, max_ll_err={stats['max_ll_err']:.2e})"
    )
    build_pose_meta_and_packs(args.workbench, args.out_dir)
    build_wd_taxonomy(args.workbench, args.out_dir)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
