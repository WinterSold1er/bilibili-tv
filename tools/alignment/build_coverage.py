#!/usr/bin/env python3
"""用仓库 app/src 对官方契约库做启发式静态覆盖映射。

输出：coverage.jsonl, coverage.csv, coverage_stats.json, COVERAGE_MATRIX.md
并把 coverage 汇总合并进 stats.json（若存在）。

重要：所有判定为启发式静态匹配，不代表语义等价或运行期通过。
"""

from __future__ import annotations

import argparse
import collections
import csv
import json
import re
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

VERSION = "1.0.0"
STATUSES = ["aligned", "suspect", "missing", "unknown"]
CATEGORY_ORDER = ["ui", "menu", "strings", "behavior"]

FRAMEWORK_STRING_PREFIXES = (
    "abc_", "androidx_", "mtrl_", "material_", "design_", "tooltip_",
    "status_bar_", "compat_", "exo_", "google_", "common_android_play_", "android_",
)


def local_name(x: str) -> str:
    return x.split("}")[-1]


def norm_ws(s: str) -> str:
    return re.sub(r"\s+", " ", (s or "")).strip()


def norm_loose(s: str) -> str:
    s = s or ""
    s = re.sub(r"%(?:\d+\$)?[sdif]", "", s)
    s = re.sub(r"\{[^}]*\}", "", s)
    s = re.sub(r"[\s\u3000]+", "", s)
    s = re.sub(r"[，。！？、；：,.!?;:\"'“”‘’（）()【】\[\]<>《》…—\-_/\\|~`·]+", "", s)
    return s.lower()


def norm_id(raw: str | None) -> str | None:
    if not raw:
        return None
    s = raw.strip()
    for pref in ("@+id/", "@id/", "@android:id/"):
        if s.startswith(pref):
            return s[len(pref):]
    return s.lstrip("@")


def simple_class(fqcn: str) -> str:
    if not fqcn:
        return ""
    s = fqcn.split("$", 1)[0]
    return s.rsplit(".", 1)[-1]


def scan_java_source(text: str) -> tuple[str, set[str]]:
    """Strip comments and collect string literals.

    Returns (code_without_comments_and_strings, decoded_literals_set).
    Lightweight lexer sufficient for static coverage heuristics.
    """
    code_out: list[str] = []
    literals: set[str] = set()
    i = 0
    n = len(text)
    while i < n:
        c = text[i]
        nxt = text[i + 1] if i + 1 < n else ""
        # line comment
        if c == "/" and nxt == "/":
            j = text.find("\n", i)
            if j == -1:
                break
            i = j
            continue
        # block comment
        if c == "/" and nxt == "*":
            j = text.find("*/", i + 2)
            if j == -1:
                break
            i = j + 2
            code_out.append(" ")
            continue
        # string literal
        if c == '"':
            buf = []
            i += 1
            while i < n:
                ch = text[i]
                if ch == "\\" and i + 1 < n:
                    buf.append(ch)
                    buf.append(text[i + 1])
                    i += 2
                    continue
                if ch == '"':
                    i += 1
                    break
                buf.append(ch)
                i += 1
            raw = "".join(buf)
            # decode common escapes
            raw = re.sub(r"\\u([0-9a-fA-F]{4})", lambda m: chr(int(m.group(1), 16)), raw)
            raw = raw.replace("\\n", "\n").replace("\\t", "\t").replace("\\r", "\r").replace('\\"', '"').replace("\\\\", "\\")
            literals.add(raw)
            code_out.append(' "" ')
            continue
        # char literal
        if c == "'":
            i += 1
            while i < n:
                ch = text[i]
                if ch == "\\" and i + 1 < n:
                    i += 2
                    continue
                if ch == "'":
                    i += 1
                    break
                i += 1
            code_out.append(" ")
            continue
        code_out.append(c)
        i += 1
    return "".join(code_out), literals


def parse_app_layouts(res_dir: Path) -> tuple[set[str], set[str], set[str], set[str]]:
    ids: set[str] = set()
    texts: set[str] = set()
    string_refs: set[str] = set()
    resource_stems: set[str] = set()
    if not res_dir.exists():
        return ids, texts, string_refs, resource_stems
    for d in sorted(res_dir.iterdir(), key=lambda p: p.name):
        if not d.is_dir():
            continue
        if d.name.startswith("layout"):
            for f in sorted(d.glob("*.xml")):
                try:
                    root = ET.parse(f).getroot()
                except Exception:
                    continue
                for el in root.iter():
                    tag = local_name(el.tag)
                    for k, v in el.attrib.items():
                        kk = local_name(k)
                        if kk == "id":
                            nid = norm_id(v)
                            if nid:
                                ids.add(nid)
                        elif kk == "text":
                            if v.startswith("@string/"):
                                string_refs.add(v.split("/", 1)[1])
                            elif v.strip():
                                texts.add(norm_ws(v))
                    if tag == "include":
                        for k, v in el.attrib.items():
                            if local_name(k) == "layout":
                                resource_stems.add(Path(v.split("/")[-1]).stem)
        elif d.name.startswith(("drawable", "color", "anim", "animator")):
            for f in d.iterdir():
                if f.is_file():
                    resource_stems.add(f.stem)
    return ids, texts, string_refs, resource_stems


def parse_app_strings(res_dir: Path) -> tuple[set[str], set[str]]:
    names: set[str] = set()
    values: set[str] = set()
    if not res_dir.exists():
        return names, values
    for d in sorted(res_dir.iterdir(), key=lambda p: p.name):
        if not (d.is_dir() and d.name.startswith("values")):
            continue
        sf = d / "strings.xml"
        if sf.exists():
            try:
                root = ET.parse(sf).getroot()
            except Exception:
                root = None
            if root is not None:
                for el in root:
                    if local_name(el.tag) != "string":
                        continue
                    name = el.attrib.get("name")
                    if name:
                        names.add(name)
                    val = "".join(el.itertext())
                    if val:
                        values.add(val)
        af = d / "arrays.xml"
        if af.exists():
            try:
                root = ET.parse(af).getroot()
            except Exception:
                root = None
            if root is not None:
                for el in root:
                    for it in list(el):
                        val = "".join(it.itertext())
                        if val:
                            values.add(val)
    return names, values


def build_app_index(repo: Path) -> dict:
    app_src = repo / "app" / "src"
    java_files = sorted(app_src.rglob("*.java"))
    code_parts: list[str] = []
    literal_set: set[str] = set()
    class_simple: set[str] = set()
    for f in java_files:
        class_simple.add(f.stem)
        try:
            txt = f.read_text(encoding="utf-8", errors="replace")
        except Exception:
            continue
        code, lits = scan_java_source(txt)
        code_parts.append(code)
        literal_set.update(lits)
    java_code = "\n".join(code_parts)
    identifiers = set(re.findall(r"\b[A-Za-z_$][A-Za-z0-9_$]*\b", java_code))
    res_dir = app_src / "main" / "res"
    app_ids, layout_texts, layout_string_refs, resource_stems = parse_app_layouts(res_dir)
    string_names, string_values = parse_app_strings(res_dir)

    literals_norm = {norm_ws(x) for x in literal_set if norm_ws(x)}
    string_values_norm = {norm_ws(x) for x in string_values if norm_ws(x)}
    layout_texts_norm = {norm_ws(x) for x in layout_texts if norm_ws(x)}
    exact_texts = literals_norm | string_values_norm | layout_texts_norm
    loose_texts = {norm_loose(x) for x in (literal_set | string_values | layout_texts) if norm_loose(x)}
    # concatenated loose text for Chinese n-gram substring check
    loose_concat = "\u0001".join(sorted(loose_texts))

    return {
        "java_files": len(java_files),
        "java_code": java_code,
        "java_identifiers": identifiers,
        "java_literals": literal_set,
        "literals_norm": literals_norm,
        "class_simple": class_simple,
        "ids": app_ids,
        "layout_texts": layout_texts,
        "layout_texts_norm": layout_texts_norm,
        "layout_string_refs": layout_string_refs,
        "string_names": string_names,
        "string_values": string_values,
        "string_values_norm": string_values_norm,
        "exact_texts": exact_texts,
        "loose_texts": loose_texts,
        "loose_concat": loose_concat,
        "resource_stems": resource_stems,
    }


def token_present(idx: dict, token: str) -> bool:
    tok = token.strip()
    if not tok:
        return False
    if tok.endswith("()"):
        tok = tok[:-2]
    return tok in idx["java_identifiers"]


PATTERN_TOKENS = {
    "pattern_back_to_top": [
        "onBackPressed", "go2Top", "go2Title", "scrollToPosition", "dispatchKeyEvent", "KEYCODE_BACK",
    ],
    "pattern_infinite_list": [
        "loadMore", "loadData", "hasMore", "has_more", "pageNum", "addOnScrollListener",
        "onScrolled", "LoadMore", "onLoadMore",
    ],
}


def behavior_tokens(c: dict) -> list[str]:
    hook = c.get("hook") or ""
    tokens: list[str] = []
    if hook in PATTERN_TOKENS:
        tokens.extend(PATTERN_TOKENS[hook])
    elif hook == "has_more":
        tokens.extend(["has_more", "hasMore"])
    elif hook in ("LoadMore", "loadMore", "loadMoreGuessYouLike"):
        tokens.extend([hook, "loadMore", "LoadMore"])
    elif hook == "OnBackPressedDispatcher":
        tokens.extend(["OnBackPressedDispatcher", "onBackPressedDispatcher"])
    elif hook == "finish()":
        tokens.append("finish()")
    else:
        tokens.append(hook)
    # add target method token if informative
    target = c.get("target") or ""
    m = re.search(r"->([A-Za-z0-9_$<>]+)\(", target)
    if m:
        t = m.group(1)
        if t and t not in tokens and t not in ("invoke", "<init>"):
            tokens.append(t)
    return list(dict.fromkeys(tokens))


def behavior_area(class_name: str) -> str:
    parts = (class_name or "<unknown>").split(".")
    for i, p in enumerate(parts):
        if p == "ui" and i + 1 < len(parts):
            return "ui." + parts[i + 1]
        if p in ("player", "activity", "widget", "support", "ad", "api", "interaction"):
            return p
        if p in ("bilibili", "bili", "yst"):
            return p
    return ".".join(parts[:4]) if len(parts) > 4 else ".".join(parts)


def classify_ui_layout(c: dict, idx: dict) -> dict:
    ids = []
    for i in c.get("ids", []):
        n = norm_id(i)
        if n:
            ids.append(n)
    ids = list(dict.fromkeys(ids))
    srefs = list(dict.fromkeys(c.get("string_refs", [])))
    texts = list(dict.fromkeys(c.get("text_literals", [])))
    owners = list(dict.fromkeys(c.get("owner_classes", [])))
    matched_ids = [i for i in ids if i in idx["ids"]]
    matched_srefs = [s for s in srefs if s in idx["string_names"]]
    matched_texts = [t for t in texts if norm_ws(t) in idx["exact_texts"]]
    matched_owners = [simple_class(o) for o in owners if simple_class(o) in idx["class_simple"]]
    signals = len(ids) + len(srefs) + len(texts)
    if signals == 0 and not owners:
        return {
            "coverage_status": "unknown",
            "coverage_reason": "no_named_signals_or_owner",
            "coverage_confidence": "low",
            "coverage_matches": {"ids": [], "strings": [], "texts": [], "owners": []},
        }
    align_reasons = []
    if ids and len(matched_ids) >= 2 and len(matched_ids) / len(ids) >= 0.2:
        align_reasons.append("id_overlap")
    if matched_ids and matched_owners:
        align_reasons.append("id_and_owner_class")
    if matched_owners and (matched_srefs or matched_texts):
        align_reasons.append("owner_and_text")
    text_total = len(srefs) + len(texts)
    text_matched = len(matched_srefs) + len(matched_texts)
    if text_total and text_matched >= 2 and text_matched / text_total >= 0.5:
        align_reasons.append("text_overlap")
    if align_reasons:
        conf = "high" if ("id_overlap" in align_reasons or "id_and_owner_class" in align_reasons) else "medium"
        return {
            "coverage_status": "aligned",
            "coverage_reason": "+".join(align_reasons),
            "coverage_confidence": conf,
            "coverage_matches": {
                "ids": matched_ids[:20], "strings": matched_srefs[:20],
                "texts": matched_texts[:20], "owners": matched_owners[:10],
                "matched_counts": {"ids": len(matched_ids), "total_ids": len(ids),
                                   "strings": len(matched_srefs), "texts": len(matched_texts),
                                   "owners": len(matched_owners)},
            },
        }
    if matched_ids or matched_srefs or matched_texts or matched_owners:
        return {
            "coverage_status": "suspect",
            "coverage_reason": "weak_or_partial_signal_match",
            "coverage_confidence": "low",
            "coverage_matches": {
                "ids": matched_ids[:20], "strings": matched_srefs[:20],
                "texts": matched_texts[:20], "owners": matched_owners[:10],
                "matched_counts": {"ids": len(matched_ids), "total_ids": len(ids),
                                   "strings": len(matched_srefs), "texts": len(matched_texts),
                                   "owners": len(matched_owners)},
            },
        }
    return {
        "coverage_status": "missing",
        "coverage_reason": "no_named_signal_match_in_app",
        "coverage_confidence": "low",
        "coverage_matches": {
            "ids": [], "strings": [], "texts": [], "owners": [],
            "matched_counts": {"ids": 0, "total_ids": len(ids), "strings": 0,
                               "texts": 0, "owners": 0},
        },
    }


def classify_ui_node(c: dict, idx: dict, layout_status: dict[str, str]) -> dict:
    id_name = norm_id(c.get("id_name") or c.get("id"))
    text_ref = c.get("text_ref")
    text = c.get("text")
    matched_id = bool(id_name and id_name in idx["ids"])
    matched_sref = bool(text_ref and text_ref in idx["string_names"])
    matched_text = bool(text and not str(text).startswith("@") and norm_ws(str(text)) in idx["exact_texts"])
    if matched_id or matched_sref or matched_text:
        parts = []
        if matched_id:
            parts.append("id")
        if matched_sref:
            parts.append("string_ref")
        if matched_text:
            parts.append("text")
        return {
            "coverage_status": "aligned",
            "coverage_reason": "node_" + "_".join(parts) + "_match",
            "coverage_confidence": "high" if matched_id or matched_sref else "medium",
            "coverage_matches": {
                "id": id_name if matched_id else None,
                "text_ref": text_ref if matched_sref else None,
                "text": text if matched_text else None,
            },
        }
    has_signal = bool(id_name or text_ref or (text and str(text).strip()))
    if not has_signal:
        return {
            "coverage_status": "unknown",
            "coverage_reason": "node_without_id_or_text",
            "coverage_confidence": "low",
            "coverage_matches": {},
        }
    pstat = layout_status.get(c.get("layout_ref", ""), "unknown")
    if pstat in ("aligned", "suspect"):
        return {
            "coverage_status": "suspect",
            "coverage_reason": f"node_signal_absent_parent_layout_{pstat}",
            "coverage_confidence": "low",
            "coverage_matches": {"id": id_name, "text_ref": text_ref, "text": text if isinstance(text, str) else None},
        }
    return {
        "coverage_status": "missing",
        "coverage_reason": "node_signal_absent",
        "coverage_confidence": "low",
        "coverage_matches": {"id": id_name, "text_ref": text_ref, "text": text if isinstance(text, str) else None},
    }


def classify_ui_resource(c: dict, idx: dict) -> dict:
    ref = c.get("resource_ref") or ""
    stem = ref.split("/", 1)[-1] if "/" in ref else ""
    if not stem or stem.startswith("APKTOOL_RENAMED"):
        return {
            "coverage_status": "unknown",
            "coverage_reason": "obfuscated_resource_name",
            "coverage_confidence": "low",
            "coverage_matches": {},
        }
    if stem in idx["resource_stems"]:
        return {
            "coverage_status": "aligned",
            "coverage_reason": "resource_stem_match",
            "coverage_confidence": "medium",
            "coverage_matches": {"stem": stem},
        }
    return {
        "coverage_status": "missing",
        "coverage_reason": "resource_stem_absent",
        "coverage_confidence": "low",
        "coverage_matches": {"stem": stem},
    }


def classify_menu_item(c: dict, idx: dict) -> dict:
    name = c.get("name")
    if not isinstance(name, str) or not name.strip():
        return {
            "coverage_status": "unknown",
            "coverage_reason": "empty_menu_name",
            "coverage_confidence": "low",
            "coverage_matches": {},
        }
    nn = norm_ws(name)
    if nn in idx["exact_texts"] or name in idx["string_values"]:
        return {
            "coverage_status": "aligned",
            "coverage_reason": "exact_menu_name_literal",
            "coverage_confidence": "high",
            "coverage_matches": {"name": name},
        }
    # weak partial Chinese/ASCII n-gram check against literals/strings
    compact = norm_loose(name)
    partial = None
    if len(compact) >= 2:
        chunks = [compact[i:i + 2] for i in range(len(compact) - 1)]
        for ch in chunks:
            if len(ch) == 2 and not ch.isdigit() and ch in idx["loose_concat"]:
                partial = ch
                break
    if partial:
        return {
            "coverage_status": "suspect",
            "coverage_reason": "menu_name_partial_token_match",
            "coverage_confidence": "low",
            "coverage_matches": {"name": name, "partial_token": partial},
        }
    return {
        "coverage_status": "missing",
        "coverage_reason": "menu_name_absent_in_app_text",
        "coverage_confidence": "low",
        "coverage_matches": {"name": name},
    }


def classify_menu_meta(c: dict, idx: dict) -> dict:
    val = c.get("meta_value")
    if val is None or str(val).strip() == "":
        return {"coverage_status": "unknown", "coverage_reason": "empty_meta_value",
                "coverage_confidence": "low", "coverage_matches": {}}
    s = norm_ws(str(val))
    if s in idx["exact_texts"] or s in idx["java_identifiers"]:
        return {"coverage_status": "aligned", "coverage_reason": "meta_value_exact_match",
                "coverage_confidence": "medium", "coverage_matches": {"value": str(val)}}
    return {"coverage_status": "suspect", "coverage_reason": "meta_value_semantic_unverified",
            "coverage_confidence": "low", "coverage_matches": {"value": str(val)}}


def classify_string(c: dict, idx: dict) -> dict:
    if c.get("is_framework"):
        return {
            "coverage_status": "unknown",
            "coverage_reason": "framework_or_library_resource",
            "coverage_confidence": "low",
            "coverage_matches": {},
        }
    val = c.get("value") or ""
    if not val.strip():
        return {
            "coverage_status": "unknown",
            "coverage_reason": "empty_string_value",
            "coverage_confidence": "low",
            "coverage_matches": {},
        }
    nv = norm_ws(val)
    if nv in idx["exact_texts"] or val in idx["string_values"]:
        return {
            "coverage_status": "aligned",
            "coverage_reason": "exact_string_value_match",
            "coverage_confidence": "high",
            "coverage_matches": {"value": val[:160]},
        }
    lv = norm_loose(val)
    if lv and lv in idx["loose_texts"]:
        return {
            "coverage_status": "suspect",
            "coverage_reason": "loose_normalized_string_match",
            "coverage_confidence": "medium",
            "coverage_matches": {"value": val[:160], "loose": lv[:160]},
        }
    # 4-char Chinese substring heuristic
    partial = None
    if len(lv) >= 5:
        for i in range(0, len(lv) - 3):
            ch = lv[i:i + 4]
            if re.search(r"[\u4e00-\u9fff]", ch) and ch in idx["loose_concat"]:
                partial = ch
                break
    if partial:
        return {
            "coverage_status": "suspect",
            "coverage_reason": "string_partial_substring_match",
            "coverage_confidence": "low",
            "coverage_matches": {"value": val[:160], "partial": partial},
        }
    return {
        "coverage_status": "missing",
        "coverage_reason": "string_value_absent_in_app_text",
        "coverage_confidence": "low",
        "coverage_matches": {"value": val[:160]},
    }


def classify_string_array(c: dict, idx: dict) -> dict:
    items = c.get("items") or []
    if not items:
        return {"coverage_status": "unknown", "coverage_reason": "empty_array",
                "coverage_confidence": "low", "coverage_matches": {}}
    matched = []
    for it in items:
        s = str(it)
        if s.startswith("@string/"):
            name = s.split("/", 1)[1]
            if name in idx["string_names"]:
                matched.append(s)
        else:
            if norm_ws(s) in idx["exact_texts"] or s in idx["string_values"]:
                matched.append(s)
    if matched and len(matched) >= max(1, len(items) // 2):
        return {"coverage_status": "aligned", "coverage_reason": "array_items_match",
                "coverage_confidence": "medium",
                "coverage_matches": {"matched": matched[:10], "total": len(items)}}
    if matched:
        return {"coverage_status": "suspect", "coverage_reason": "partial_array_items_match",
                "coverage_confidence": "low",
                "coverage_matches": {"matched": matched[:10], "total": len(items)}}
    return {"coverage_status": "missing", "coverage_reason": "array_items_absent",
            "coverage_confidence": "low", "coverage_matches": {"total": len(items)}}


def classify_behavior(c: dict, idx: dict) -> dict:
    tokens = behavior_tokens(c)
    present_tokens = [t for t in tokens if token_present(idx, t)]
    owner = simple_class(c.get("class", ""))
    owner_present = bool(owner and owner in idx["class_simple"])
    signals = (c.get("signals") or {}).get("strings") or []
    signal_matches = []
    for s in signals:
        if not isinstance(s, str):
            continue
        ss = s.strip()
        if len(ss) < 2 or ss.lower() in ("true", "false", "null"):
            continue
        if norm_ws(ss) in idx["exact_texts"]:
            signal_matches.append(ss)
            continue
        if len(ss) >= 4 and re.search(r"[\u4e00-\u9fff]", ss) and norm_ws(ss) in idx["loose_concat"]:
            signal_matches.append(ss)
    token_hit = bool(present_tokens)
    matches = {
        "hook_tokens": present_tokens,
        "tokens_checked": tokens[:6],
        "owner_class": owner,
        "owner_class_present": owner_present,
        "signal_matches": signal_matches[:5],
    }
    if owner_present and token_hit:
        return {
            "coverage_status": "aligned",
            "coverage_reason": "owner_class_and_hook_present",
            "coverage_confidence": "high",
            "coverage_matches": matches,
        }
    if signal_matches:
        return {
            "coverage_status": "aligned",
            "coverage_reason": "exact_signal_literal_present",
            "coverage_confidence": "medium",
            "coverage_matches": matches,
        }
    if token_hit:
        return {
            "coverage_status": "suspect",
            "coverage_reason": "hook_keyword_present_semantics_unverified",
            "coverage_confidence": "low",
            "coverage_matches": matches,
        }
    if owner_present:
        return {
            "coverage_status": "suspect",
            "coverage_reason": "owner_class_present_hook_absent",
            "coverage_confidence": "low",
            "coverage_matches": matches,
        }
    return {
        "coverage_status": "missing",
        "coverage_reason": "hook_keyword_and_owner_absent",
        "coverage_confidence": "low",
        "coverage_matches": matches,
    }


def empty_counts() -> dict:
    return {s: 0 for s in STATUSES}


def add_count(d: dict, status: str) -> None:
    d[status] = d.get(status, 0) + 1


def render_matrix_md(out_path: Path, cov_stats: dict, contracts_meta: dict) -> None:
    lines: list[str] = []
    lines.append("# 官方行为契约 × 当前 app/src 静态覆盖矩阵\n")
    lines.append("> **置信度声明**：本矩阵是启发式静态映射，不是语义等价证明，也不是运行期通过证明。"
                 "`aligned` 表示存在较强静态信号（资源 id/文案字面量/类名+行为关键词），"
                 "`suspect` 仅表示弱信号命中（关键词/局部片段），"
                 "`missing` 表示启发式未发现对应信号（不等于官方行为一定缺失，架构/命名差异也会导致 missing），"
                 "`unknown` 表示契约本身缺乏可映射信号（如混淆资源名、框架资源、无 id 无文案的布局节点）。\n")
    tot = cov_stats["totals"]
    lines.append("## 1. 总览\n")
    lines.append(f"- 契约来源：`{contracts_meta.get('decoded_dir', '')}`；契约版本：`{contracts_meta.get('version', '')}`")
    lines.append(f"- 契约总数：**{cov_stats['total_contracts']}**；app Java 文件：**{cov_stats['app_index']['java_files']}**；"
                 f"app 资源 id：**{cov_stats['app_index']['app_ids']}**；app 字符串名：**{cov_stats['app_index']['string_names']}**")
    lines.append("")
    lines.append("| 类别 | 总数 | aligned | suspect | missing | unknown | aligned% | suspect% | missing% | unknown% |")
    lines.append("|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|")
    for cat in CATEGORY_ORDER:
        d = cov_stats["by_category"].get(cat, {})
        n = d.get("total", 0)
        pct = lambda x: f"{(100.0 * d.get(x, 0) / n):.1f}%" if n else "0.0%"
        lines.append(f"| `{cat}` | {n} | {d.get('aligned',0)} | {d.get('suspect',0)} | {d.get('missing',0)} | {d.get('unknown',0)} | {pct('aligned')} | {pct('suspect')} | {pct('missing')} | {pct('unknown')} |")
    n = tot.get("total", 0)
    pct = lambda x: f"{(100.0 * tot.get(x, 0) / n):.1f}%" if n else "0.0%"
    lines.append(f"| **合计** | **{n}** | **{tot.get('aligned',0)}** | **{tot.get('suspect',0)}** | **{tot.get('missing',0)}** | **{tot.get('unknown',0)}** | **{pct('aligned')}** | **{pct('suspect')}** | **{pct('missing')}** | **{pct('unknown')}** |")
    lines.append("")
    lines.append("## 2. 按类别/子类别明细\n")
    for cat in CATEGORY_ORDER:
        lines.append(f"### 2.{CATEGORY_ORDER.index(cat)+1} `{cat}`\n")
        lines.append("| 子类别 | 总数 | aligned | suspect | missing | unknown |")
        lines.append("|---|---:|---:|---:|---:|---:|")
        for sub, d in sorted(cov_stats["by_subcategory"].get(cat, {}).items(), key=lambda kv: (-kv[1].get("total", 0), kv[0])):
            lines.append(f"| `{sub}` | {d.get('total',0)} | {d.get('aligned',0)} | {d.get('suspect',0)} | {d.get('missing',0)} | {d.get('unknown',0)} |")
        lines.append("")

    lines.append("## 3. 重点标记（无限列表/分页/返回键/回顶）覆盖情况\n")
    lines.append("| flag | 总数 | aligned | suspect | missing | unknown |")
    lines.append("|---|---:|---:|---:|---:|---:|")
    for flag, d in sorted(cov_stats["by_flag"].items(), key=lambda kv: (-kv[1].get("total", 0), kv[0])):
        lines.append(f"| `{flag}` | {d.get('total',0)} | {d.get('aligned',0)} | {d.get('suspect',0)} | {d.get('missing',0)} | {d.get('unknown',0)} |")
    lines.append("")
    lines.append("### 3.1 返回/回顶与无限加载候选模式（pattern_candidate）覆盖明细\n")
    pattern_rows = cov_stats.get("pattern_rows", [])
    if pattern_rows:
        lines.append("| contract_id | 模式 | 官方类 | 证据定位（前 3 条） | 覆盖状态 | 原因 |")
        lines.append("|---|---|---|---|---|---|")
        for r in pattern_rows[:40]:
            ev = "; ".join(f"`{x['file']}:{x['line']}`" for x in r.get("evidence", [])[:3])
            lines.append(f"| `{r['contract_id']}` | `{r.get('hook')}` | `{r.get('class')}` | {ev} | `{r.get('coverage_status')}` | `{r.get('coverage_reason')}` |")
    else:
        lines.append("（未发现 pattern_candidate 条目）")
    lines.append("")

    lines.append("## 4. 页面 / 模块聚合\n")
    lines.append("### 4.1 菜单页面聚合（menu_v2_default.json 39 页）\n")
    lines.append("| page | 条目数 | aligned | suspect | missing | unknown |")
    lines.append("|---|---:|---:|---:|---:|---:|")
    for page, d in sorted(cov_stats["menu_by_page"].items(), key=lambda kv: (-kv[1].get("total", 0), kv[0])):
        lines.append(f"| `{page}` | {d.get('total',0)} | {d.get('aligned',0)} | {d.get('suspect',0)} | {d.get('missing',0)} | {d.get('unknown',0)} |")
    lines.append("")
    lines.append("### 4.2 UI 归属类聚合（由 smali 对 layout id 的引用反推；Top 30）\n")
    lines.append("| owner class / group | 条目数 | aligned | suspect | missing | unknown |")
    lines.append("|---|---:|---:|---:|---:|---:|")
    for owner, d in cov_stats["ui_by_owner"][:30]:
        lines.append(f"| `{owner}` | {d.get('total',0)} | {d.get('aligned',0)} | {d.get('suspect',0)} | {d.get('missing',0)} | {d.get('unknown',0)} |")
    lines.append("")
    lines.append("### 4.3 行为契约按模块聚合（Top 30）\n")
    lines.append("| area | 条目数 | aligned | suspect | missing | unknown |")
    lines.append("|---|---:|---:|---:|---:|---:|")
    for area, d in cov_stats["behavior_by_area"][:30]:
        lines.append(f"| `{area}` | {d.get('total',0)} | {d.get('aligned',0)} | {d.get('suspect',0)} | {d.get('missing',0)} | {d.get('unknown',0)} |")
    lines.append("")

    lines.append("## 5. 缺口示例（missing / suspect 高优先条目）\n")
    lines.append("以下仅列有限样例，完整明细见 `coverage.jsonl` / `coverage.csv`。\n")
    for cat in CATEGORY_ORDER:
        samples = cov_stats["samples"].get(cat, {})
        lines.append(f"### `{cat}` missing 样例\n")
        rows = samples.get("missing", [])
        if not rows:
            lines.append("- （无）")
        for r in rows[:15]:
            src = f"{r.get('source_file','')}:{r.get('line',0)}"
            lines.append(f"- `{r['contract_id']}` {r.get('title','')} — `{src}`")
        lines.append("")
        lines.append(f"### `{cat}` suspect 样例\n")
        rows = samples.get("suspect", [])
        if not rows:
            lines.append("- （无）")
        for r in rows[:10]:
            src = f"{r.get('source_file','')}:{r.get('line',0)}"
            lines.append(f"- `{r['contract_id']}` {r.get('title','')} — `{src}` ({r.get('coverage_reason','')})")
        lines.append("")

    lines.append("## 6. 启发式规则与置信度边界\n")
    lines.append("### 6.1 判定规则\n")
    lines.append("- **UI layout summary**：官方 layout 的命名 id / @string / 字面量文案 / smali 反推 owner class 与 app 资源 id 集合、字符串名集合、Java 字面量集合、Java 文件类名集合求交；"
                 "`aligned` 需满足如 ≥2 个 id 命中且命中率≥20%、或 id+owner 类双命中、或 owner 类+文案命中、或文案命中≥2 且命中率≥50%；弱命中归 `suspect`。")
    lines.append("- **UI layout_node**：节点自身 id / string_ref / 文案字面量命中 → `aligned`；未命中但父 layout 为 aligned/suspect → `suspect`；无 id 且无文案 → `unknown`；否则 `missing`。")
    lines.append("- **UI selector/animation/animator**：资源名（stem）精确命中 app 资源文件名 → `aligned`；混淆名（APKTOOL_RENAMED_*）→ `unknown`；否则 `missing`。")
    lines.append("- **菜单项**：菜单中文/英文 name 与 app 文案字面量/字符串值精确相等 → `aligned`；未精确命中但 2-gram 片段在 app 文案集合出现 → `suspect`；否则 `missing`。")
    lines.append("- **字符串**：非框架资源；值精确命中 app 文案/字符串/布局文案 → `aligned`；去空白/占位符/标点后 loose 命中或 4 字中文片段命中 → `suspect`；框架/库资源（abc_/mtrl_/androidx_/exo_ 等）→ `unknown`；否则 `missing`。")
    lines.append("- **行为契约**：从 smali 命中点抽取 hook、类名、方法、信号字符串/资源 id/按键常量；"
                 "`aligned` 需 (owner 简单类名存在于 app 且 hook 关键词存在于 app Java 代码) 或 (官方方法内提取的字符串信号字面量在 app 文案/字面量中精确出现)；"
                 "仅 hook 关键词存在或仅 owner 类存在 → `suspect`；两者都不存在 → `missing`。")
    lines.append("")
    lines.append("### 6.2 边界（不得夸大）\n")
    lines.append("- 官方 layout/资源大量被 apktool 重命名为 `APKTOOL_RENAMED_0x...`，语义映射只能借助命名 id/文案/owner class；无法映射的记 `unknown`，不代表缺失。")
    lines.append("- `app` 是从零重写的 TV 客户端，类名/资源命名与官方不同；`missing` 只表示“启发式未找到静态信号”，可能是架构差异而非功能缺失，需结合真机端到端验证。")
    lines.append("- 行为契约的 `suspect` 仅表示关键词在 app 代码中出现（例如 `loadMore`/`onBackPressed`），未证明按键分支、触发条件、阈值或状态机与官方一致。")
    lines.append("- `pattern_candidate`（返回键回顶/无限列表）是同一类内多条静态证据的组合候选，仍需真机/模拟器脚本验证。")
    lines.append("- `aligned` 仅是静态信号较强，仍可能因文案相同但交互不同而误判。\n")
    lines.append("## 7. 产物文件\n")
    lines.append("- `coverage.jsonl`：完整契约 + coverage 字段（机读全量）")
    lines.append("- `coverage.csv`：扁平机读明细")
    lines.append("- `coverage_stats.json`：聚合统计")
    lines.append("- `COVERAGE_MATRIX.md`：本文件")
    lines.append("")
    out_path.write_text("\n".join(lines) + "\n", encoding="utf-8")


def main() -> int:
    ap = argparse.ArgumentParser(description="Build static coverage matrix for official contracts vs app/src")
    ap.add_argument("--repo", default=".", help="bilibili-tv repo root")
    ap.add_argument("--out", default="docs/alignment", help="alignment output dir")
    ap.add_argument("--contracts", default="", help="contracts.jsonl path (default <out>/contracts.jsonl)")
    ap.add_argument("--quiet", action="store_true")
    args = ap.parse_args()
    repo = Path(args.repo).resolve()
    out_dir = Path(args.out)
    if not out_dir.is_absolute():
        out_dir = (repo / out_dir) if args.out == "docs/alignment" else Path(args.out)
    contracts_path = Path(args.contracts) if args.contracts else out_dir / "contracts.jsonl"
    if not contracts_path.exists():
        print(f"contracts not found: {contracts_path}", file=sys.stderr)
        return 2

    if not args.quiet:
        print(f"[coverage] repo={repo}", file=sys.stderr)
        print("[coverage] indexing app/src ...", file=sys.stderr)
    idx = build_app_index(repo)
    if not args.quiet:
        print(f"[coverage] java_files={idx['java_files']} ids={len(idx['ids'])} "
              f"string_names={len(idx['string_names'])} classes={len(idx['class_simple'])}", file=sys.stderr)

    contracts = []
    with contracts_path.open(encoding="utf-8") as fh:
        for line in fh:
            line = line.strip()
            if line:
                contracts.append(json.loads(line))

    # Precompute layout statuses and owners for node classification/aggregation
    layout_status: dict[str, str] = {}
    layout_owner: dict[str, list[str]] = {}
    for c in contracts:
        if c["category"] == "ui" and c["subcategory"] == "layout_summary":
            res = classify_ui_layout(c, idx)
            layout_status[c["layout_ref"]] = res["coverage_status"]
            layout_owner[c["layout_ref"]] = c.get("owner_classes", [])

    # Precompute menu item statuses for page aggregation
    menu_item_status_by_page: dict[str, collections.Counter] = collections.defaultdict(collections.Counter)
    menu_pages: list[str] = []
    for c in contracts:
        if c["category"] == "menu":
            p = c.get("page", "<unknown>")
            if c["subcategory"] == "menu_page":
                menu_pages.append(p)
            if c["subcategory"] == "menu_item":
                res = classify_menu_item(c, idx)
                menu_item_status_by_page[p][res["coverage_status"]] += 1

    cov_rows: list[dict] = []
    stats_by_cat: dict[str, dict] = {c: {"total": 0, **empty_counts()} for c in CATEGORY_ORDER}
    stats_by_sub: dict[str, dict[str, dict]] = {c: {} for c in CATEGORY_ORDER}
    stats_by_flag: dict[str, dict] = {}
    menu_by_page: dict[str, dict] = {}
    ui_by_owner_counter: dict[str, dict] = {}
    behavior_by_area: dict[str, dict] = {}
    samples: dict[str, dict[str, list[dict]]] = {c: {"missing": [], "suspect": []} for c in CATEGORY_ORDER}
    pattern_rows: list[dict] = []

    for c in contracts:
        cat = c["category"]
        sub = c.get("subcategory", "")
        if cat == "ui":
            if sub == "layout_summary":
                res = classify_ui_layout(c, idx)
            elif sub == "layout_node":
                res = classify_ui_node(c, idx, layout_status)
            else:
                res = classify_ui_resource(c, idx)
        elif cat == "menu":
            if sub == "menu_item":
                res = classify_menu_item(c, idx)
            elif sub == "menu_meta":
                res = classify_menu_meta(c, idx)
            elif sub == "menu_row_meta":
                res = classify_menu_meta(c, idx)
            else:  # menu_page aggregated from items
                page = c.get("page", "<unknown>")
                item_counts = menu_item_status_by_page.get(page, collections.Counter())
                if item_counts.get("aligned", 0) > 0:
                    st = "aligned"
                    reason = f"page_has_aligned_items({item_counts.get('aligned',0)})"
                elif item_counts.get("suspect", 0) > 0:
                    st = "suspect"
                    reason = f"page_has_suspect_items({item_counts.get('suspect',0)})"
                elif item_counts.get("missing", 0) > 0:
                    st = "missing"
                    reason = f"page_items_missing({item_counts.get('missing',0)})"
                else:
                    st = "unknown"
                    reason = "page_items_unknown_or_empty"
                res = {"coverage_status": st, "coverage_reason": reason,
                       "coverage_confidence": "low", "coverage_matches": {"page": page}}
        elif cat == "strings":
            if sub == "string":
                res = classify_string(c, idx)
            elif sub == "string_array":
                res = classify_string_array(c, idx)
            else:
                res = {"coverage_status": "unknown", "coverage_reason": "unhandled_string_subtype",
                       "coverage_confidence": "low", "coverage_matches": {}}
        elif cat == "behavior":
            res = classify_behavior(c, idx)
        else:
            res = {"coverage_status": "unknown", "coverage_reason": "unhandled_category",
                   "coverage_confidence": "low", "coverage_matches": {}}

        status = res["coverage_status"]
        merged = dict(c)
        merged.update({
            "coverage_status": status,
            "coverage_reason": res["coverage_reason"],
            "coverage_confidence": res["coverage_confidence"],
            "coverage_matches": res.get("coverage_matches", {}),
        })
        cov_rows.append(merged)

        # aggregate
        for d, key in ((stats_by_cat.setdefault(cat, {"total": 0, **empty_counts()}), None),):
            d["total"] = d.get("total", 0) + 1
            add_count(d, status)
        sd = stats_by_sub[cat].setdefault(sub, {"total": 0, **empty_counts()})
        sd["total"] += 1
        add_count(sd, status)
        for flag in c.get("flags", []):
            fd = stats_by_flag.setdefault(flag, {"total": 0, **empty_counts()})
            fd["total"] += 1
            add_count(fd, status)
        if cat == "menu":
            page = c.get("page", "<unknown>")
            pd = menu_by_page.setdefault(page, {"total": 0, **empty_counts()})
            pd["total"] += 1
            add_count(pd, status)
        if cat == "ui":
            if sub == "layout_summary":
                owners = c.get("owner_classes") or []
                owner_key = owners[0] if owners else "(no_owner_inferred)"
            elif sub == "layout_node":
                owners = layout_owner.get(c.get("layout_ref", ""), [])
                owner_key = owners[0] if owners else "(no_owner_inferred)"
            else:
                owner_key = "(ui_resource)"
            ud = ui_by_owner_counter.setdefault(owner_key, {"total": 0, **empty_counts()})
            ud["total"] += 1
            add_count(ud, status)
        if cat == "behavior":
            area = behavior_area(c.get("class", ""))
            bd = behavior_by_area.setdefault(area, {"total": 0, **empty_counts()})
            bd["total"] += 1
            add_count(bd, status)

        if status in ("missing", "suspect") and len(samples[cat][status]) < 25:
            # prioritize focus flags and non-generic entries
            if c.get("flags") or len(samples[cat][status]) < 10:
                samples[cat][status].append({
                    "contract_id": c["contract_id"],
                    "title": c.get("title", ""),
                    "source_file": c.get("source_file", ""),
                    "line": c.get("line", 0),
                    "coverage_reason": res["coverage_reason"],
                    "flags": c.get("flags", []),
                })
        if sub == "pattern_candidate":
            pattern_rows.append({
                "contract_id": c["contract_id"],
                "hook": c.get("hook"),
                "class": c.get("class"),
                "evidence": c.get("evidence", []),
                "coverage_status": status,
                "coverage_reason": res["coverage_reason"],
                "coverage_matches": res.get("coverage_matches", {}),
            })

    # sort stats deterministic
    totals = {"total": 0, **empty_counts()}
    for cat in CATEGORY_ORDER:
        for st in ["total"] + STATUSES:
            totals[st] = totals.get(st, 0) + stats_by_cat.get(cat, {}).get(st, 0)
    ui_by_owner = sorted(ui_by_owner_counter.items(), key=lambda kv: (-kv[1]["total"], kv[0]))
    behavior_by_area_sorted = sorted(behavior_by_area.items(), key=lambda kv: (-kv[1]["total"], kv[0]))

    cov_stats = {
        "version": VERSION,
        "generator": "tools/alignment/build_coverage.py",
        "total_contracts": len(cov_rows),
        "totals": totals,
        "by_category": stats_by_cat,
        "by_subcategory": stats_by_sub,
        "by_flag": stats_by_flag,
        "menu_by_page": menu_by_page,
        "ui_by_owner": ui_by_owner[:120],
        "behavior_by_area": behavior_by_area_sorted[:120],
        "pattern_rows": sorted(pattern_rows, key=lambda r: (r["coverage_status"], r["class"] or "")),
        "samples": samples,
        "app_index": {
            "java_files": idx["java_files"],
            "app_ids": len(idx["ids"]),
            "string_names": len(idx["string_names"]),
            "string_values": len(idx["string_values"]),
            "java_literals": len(idx["java_literals"]),
            "java_classes": len(idx["class_simple"]),
            "resource_stems": len(idx["resource_stems"]),
        },
        "output_files": [
            "coverage.jsonl", "coverage.csv", "coverage_stats.json", "COVERAGE_MATRIX.md",
        ],
    }

    out_dir.mkdir(parents=True, exist_ok=True)
    with (out_dir / "coverage.jsonl").open("w", encoding="utf-8") as fh:
        for r in cov_rows:
            fh.write(json.dumps(r, ensure_ascii=False, sort_keys=True, separators=(",", ":")) + "\n")

    csv_fields = [
        "contract_id", "category", "subcategory", "title", "source_file", "line",
        "flags", "coverage_status", "coverage_reason", "coverage_confidence",
        "owner_class_present", "signal_match_count", "matched_count",
    ]
    with (out_dir / "coverage.csv").open("w", encoding="utf-8", newline="") as fh:
        w = csv.DictWriter(fh, fieldnames=csv_fields)
        w.writeheader()
        for r in cov_rows:
            m = r.get("coverage_matches") or {}
            mc = m.get("matched_counts") if isinstance(m.get("matched_counts"), dict) else {}
            matched_count = 0
            if mc:
                matched_count = sum(v for k, v in mc.items() if k != "total_ids")
            elif m:
                matched_count = len(m.get("ids", []) or []) + len(m.get("strings", []) or []) + len(m.get("texts", []) or [])
            w.writerow({
                "contract_id": r["contract_id"],
                "category": r["category"],
                "subcategory": r["subcategory"],
                "title": r.get("title", ""),
                "source_file": r.get("source_file", ""),
                "line": r.get("line", 0),
                "flags": "|".join(r.get("flags", [])),
                "coverage_status": r["coverage_status"],
                "coverage_reason": r["coverage_reason"],
                "coverage_confidence": r["coverage_confidence"],
                "owner_class_present": m.get("owner_class_present", ""),
                "signal_match_count": len(m.get("signal_matches", [])) if isinstance(m.get("signal_matches"), list) else "",
                "matched_count": matched_count,
            })

    with (out_dir / "coverage_stats.json").open("w", encoding="utf-8") as fh:
        json.dump(cov_stats, fh, ensure_ascii=False, indent=2, sort_keys=True)
        fh.write("\n")

    # merge into stats.json if present
    stats_path = out_dir / "stats.json"
    contracts_meta: dict = {}
    if stats_path.exists():
        try:
            stats_obj = json.loads(stats_path.read_text(encoding="utf-8"))
            contracts_meta = {"decoded_dir": stats_obj.get("decoded_dir"), "version": stats_obj.get("version")}
            stats_obj["coverage"] = {
                "total_contracts": len(cov_rows),
                "totals": totals,
                "by_category": stats_by_cat,
                "by_subcategory": stats_by_sub,
                "by_flag": stats_by_flag,
                "output_files": cov_stats["output_files"],
            }
            stats_path.write_text(json.dumps(stats_obj, ensure_ascii=False, indent=2, sort_keys=True) + "\n", encoding="utf-8")
        except Exception:
            pass

    render_matrix_md(out_dir / "COVERAGE_MATRIX.md", cov_stats, contracts_meta)
    if not args.quiet:
        print(f"[coverage] wrote {len(cov_rows)} rows to {out_dir}", file=sys.stderr)
        print(f"[coverage] totals={totals}", file=sys.stderr)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
