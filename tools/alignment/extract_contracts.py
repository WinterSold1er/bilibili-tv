#!/usr/bin/env python3
"""从官方反编译资产抽取机器可读的行为契约库。

抽取类别：
  - ui       : layout 节点/摘要、selector、anim/animator 资源契约
  - menu     : assets/menu_v2_default.json 全量页面/行/菜单项
  - strings  : res/values*/strings.xml 全量文案 + string-array
  - behavior : 业务 smali 行为钩子（按键/焦点/点击/滚动分页/返回/生命周期/网络）

所有条目都来自对官方资产的确定性扫描；不凭空生成。
输出：contracts*.jsonl, index.csv, INDEX.md, FOCUS_PAGINATION_BACK.md, stats.json
"""

from __future__ import annotations

import argparse
import collections
import csv
import hashlib
import json
import os
import re
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

VERSION = "1.0.0"

ANDROID_NS = "{http://schemas.android.com/apk/res/android}"

CATEGORY_ORDER = ["ui", "menu", "strings", "behavior"]
CATEGORY_PREFIX = {"ui": "UI", "menu": "MENU", "strings": "STR", "behavior": "BEH"}

FOCUS_USER_KEYWORDS = [
    "返回", "退出", "回顶", "返回顶部", "顶部", "加载更多", "没有更多",
    "分页", "无限", "上拉", "再按一次", "确认退出", "加载失败",
]
FOCUS_USER_KEYWORDS_ASCII = [
    "onbackpressed", "go2top", "loadmore", "has_more", "hasmore", "scrolltop",
    "backpress", "exit", "load more",
]


# ---------------------------------------------------------------------------
# helpers
# ---------------------------------------------------------------------------

def local_name(tag_or_attr: str) -> str:
    return tag_or_attr.split("}")[-1]


def read_text(path: Path) -> str:
    return path.read_text(encoding="utf-8", errors="replace")


def decode_smali_string(raw: str) -> str:
    """Decode \\uXXXX / common escapes in smali const-string without mangling UTF-8."""
    raw = re.sub(r"\\u([0-9a-fA-F]{4})", lambda m: chr(int(m.group(1), 16)), raw)
    repl = {"\\n": "\n", "\\t": "\t", "\\r": "\r", '\\"': '"', "\\\\": "\\", "\\'": "'"}
    out = []
    i = 0
    while i < len(raw):
        if raw[i] == "\\" and i + 1 < len(raw):
            pair = raw[i:i + 2]
            if pair in repl:
                out.append(repl[pair])
                i += 2
                continue
        out.append(raw[i])
        i += 1
    return "".join(out)


def decode_java_string(raw: str) -> str:
    raw = re.sub(r"\\u([0-9a-fA-F]{4})", lambda m: chr(int(m.group(1), 16)), raw)
    repl = {"\\n": "\n", "\\t": "\t", "\\r": "\r", '\\"': '"', "\\\\": "\\", "\\'": "'"}
    out = []
    i = 0
    while i < len(raw):
        if raw[i] == "\\" and i + 1 < len(raw):
            pair = raw[i:i + 2]
            if pair in repl:
                out.append(repl[pair])
                i += 2
                continue
        out.append(raw[i])
        i += 1
    return "".join(out)


def add_flag(rec: dict, flag: str) -> None:
    flags = rec.setdefault("flags", [])
    if flag not in flags:
        flags.append(flag)


def norm_id(raw: str | None) -> str | None:
    if not raw:
        return None
    s = raw.strip()
    for pref in ("@+id/", "@id/", "@android:id/"):
        if s.startswith(pref):
            return s[len(pref):]
    return s.lstrip("@")


def extract_resource_refs(value: str) -> list[str]:
    if not isinstance(value, str) or "@" not in value:
        return []
    return re.findall(r"@(?:string|drawable|color|dimen|style|anim|animator|layout|id|mipmap|font|raw|xml|array|bool|integer|fraction)/[A-Za-z0-9_.]+", value)


# ---------------------------------------------------------------------------
# UI: layouts / selectors / animators
# ---------------------------------------------------------------------------

LAYOUT_HANDLED_ATTRS = {
    "id", "text", "focusable", "focusableInTouchMode", "clickable",
    "visibility", "layout_width", "layout_height", "background", "src",
    "style", "stateListAnimator", "contentDescription", "hint", "enabled",
    "selected", "importantForAccessibility", "duplicateParentState",
    "layout_gravity", "gravity", "textSize", "textColor", "textStyle",
    "maxLines", "ellipsize", "singleLine", "orientation", "padding",
    "paddingLeft", "paddingRight", "paddingTop", "paddingBottom",
    "paddingStart", "paddingEnd",
}
NEXT_FOCUS_ATTRS = (
    "nextFocusDown", "nextFocusUp", "nextFocusLeft", "nextFocusRight",
    "nextFocusForward", "nextFocusBackward",
)
MARGIN_ATTRS = (
    "layout_margin", "layout_marginLeft", "layout_marginRight",
    "layout_marginTop", "layout_marginBottom", "layout_marginStart",
    "layout_marginEnd",
)


def parse_dimens(decoded: Path) -> dict[str, str]:
    p = decoded / "res" / "values" / "dimens.xml"
    out: dict[str, str] = {}
    if not p.exists():
        return out
    try:
        root = ET.parse(p).getroot()
    except Exception:
        return out
    for el in root:
        if local_name(el.tag) == "dimen":
            name = el.attrib.get("name")
            if name:
                out[name] = (el.text or "").strip()
    return out


def resolve_dimen(val: str | None, dimens: dict[str, str]) -> str | None:
    if isinstance(val, str) and val.startswith("@dimen/"):
        return dimens.get(val.split("/", 1)[1])
    return None


def parse_layouts(decoded: Path, dimens: dict[str, str], stats: dict) -> list[dict]:
    entries: list[dict] = []
    res = decoded / "res"
    if not res.exists():
        return entries
    layout_dirs = sorted(
        [p for p in res.iterdir() if p.is_dir() and p.name.startswith("layout")],
        key=lambda p: p.name,
    )
    parse_errors: list[str] = []
    for d in layout_dirs:
        qualifier = d.name[len("layout"):]
        for f in sorted(d.glob("*.xml"), key=lambda p: p.name):
            rel = f.relative_to(decoded).as_posix()
            layout_name = f.stem
            mhex = re.search(r"(0x[0-9a-fA-F]+)", layout_name)
            layout_hex = mhex.group(1).lower() if mhex else ""
            try:
                root = ET.parse(f).getroot()
            except Exception as exc:
                parse_errors.append(f"{rel}: {exc}")
                continue

            nodes: list[dict] = []
            ids: set[str] = set()
            text_literals: set[str] = set()
            string_refs: set[str] = set()
            resource_refs: set[str] = set()
            next_edges: list[str] = []
            tag_hist: collections.Counter = collections.Counter()
            focusable_count = 0
            clickable_count = 0
            gone_count = 0
            include_refs: list[str] = []
            max_depth = 0
            node_index = 0

            def walk(el, path_parts: list[str], depth: int) -> None:
                nonlocal node_index, max_depth, focusable_count, clickable_count, gone_count
                node_index += 1
                max_depth = max(max_depth, depth)
                tag = local_name(el.tag)
                attrs = {local_name(k): v for k, v in el.attrib.items()}
                tag_hist[tag] += 1
                xpath = "/" + "/".join(path_parts)
                raw_id = attrs.get("id")
                id_name = norm_id(raw_id)
                if id_name:
                    ids.add(id_name)
                text = attrs.get("text")
                text_ref = None
                if isinstance(text, str) and text.startswith("@string/"):
                    text_ref = text.split("/", 1)[1]
                    string_refs.add(text_ref)
                elif isinstance(text, str) and text.strip():
                    text_literals.add(text.strip())
                if attrs.get("visibility") == "gone":
                    gone_count += 1
                if str(attrs.get("focusable", "")).lower() == "true":
                    focusable_count += 1
                if str(attrs.get("clickable", "")).lower() == "true":
                    clickable_count += 1
                next_focus = {}
                for na in NEXT_FOCUS_ATTRS:
                    if na in attrs:
                        next_focus[na] = attrs[na]
                        next_edges.append(f"{id_name or xpath} {na}->{attrs[na]}")
                for av in attrs.values():
                    resource_refs.update(extract_resource_refs(av))
                # margin/padding + resolved dimens
                dims = {}
                for da in ("layout_width", "layout_height") + MARGIN_ATTRS + (
                    "padding", "paddingLeft", "paddingRight", "paddingTop", "paddingBottom",
                    "textSize",
                ):
                    if da in attrs:
                        rv = resolve_dimen(attrs[da], dimens)
                        if rv is not None:
                            dims[da] = {"raw": attrs[da], "resolved": rv}
                if tag == "include" and attrs.get("layout"):
                    include_refs.append(attrs["layout"])
                extra_attrs = {
                    k: v for k, v in attrs.items()
                    if k not in LAYOUT_HANDLED_ATTRS and k not in NEXT_FOCUS_ATTRS and k not in MARGIN_ATTRS
                }
                node_rec = {
                    "category": "ui",
                    "subcategory": "layout_node",
                    "stable_key": f"ui_node:{rel}#{node_index}",
                    "title": f"{tag}#{id_name}" if id_name else (f"{tag}[{text[:24]}]" if text else f"{tag}@{xpath}"),
                    "layout_ref": rel,
                    "layout_name": layout_name,
                    "layout_hex": layout_hex,
                    "qualifier": qualifier,
                    "node_index": node_index,
                    "xpath": xpath,
                    "depth": depth,
                    "tag": tag,
                    "id": raw_id,
                    "id_name": id_name,
                    "text": text,
                    "text_ref": text_ref,
                    "focusable": attrs.get("focusable"),
                    "focusable_in_touch_mode": attrs.get("focusableInTouchMode"),
                    "clickable": attrs.get("clickable"),
                    "visibility": attrs.get("visibility"),
                    "layout_width": attrs.get("layout_width"),
                    "layout_height": attrs.get("layout_height"),
                    "margins": {k: attrs[k] for k in MARGIN_ATTRS if k in attrs},
                    "padding": {k: attrs[k] for k in attrs if k.startswith("padding")},
                    "next_focus": next_focus,
                    "background": attrs.get("background"),
                    "src": attrs.get("src"),
                    "style": attrs.get("style"),
                    "state_list_animator": attrs.get("stateListAnimator"),
                    "content_description": attrs.get("contentDescription"),
                    "hint": attrs.get("hint"),
                    "enabled": attrs.get("enabled"),
                    "selected": attrs.get("selected"),
                    "duplicate_parent_state": attrs.get("duplicateParentState"),
                    "include_layout": attrs.get("layout") if tag == "include" else None,
                    "resolved_dimensions": dims,
                    "resources_referenced": sorted(set(extract_resource_refs_from_dict(attrs))),
                    "extra_attrs": extra_attrs,
                    "source_file": rel,
                    "line": 0,
                    "confidence": "static_parse_exact",
                }
                entries.append(node_rec)
                nodes.append(node_rec)

                child_counts: collections.Counter = collections.Counter()
                for child in list(el):
                    ctag = local_name(child.tag)
                    child_counts[ctag] += 1
                    walk(child, path_parts + [f"{ctag}[{child_counts[ctag]}]"], depth + 1)

            def extract_resource_refs_from_dict(d: dict) -> list[str]:
                out: list[str] = []
                for v in d.values():
                    out.extend(extract_resource_refs(v))
                return out

            walk(root, [f"{local_name(root.tag)}[1]"], 1)

            summary = {
                "category": "ui",
                "subcategory": "layout_summary",
                "stable_key": f"ui_layout:{rel}",
                "title": f"layout {rel} ({len(nodes)} nodes, {len(ids)} ids)",
                "layout_ref": rel,
                "layout_name": layout_name,
                "layout_hex": layout_hex,
                "qualifier": qualifier,
                "node_count": len(nodes),
                "max_depth": max_depth,
                "id_count": len(ids),
                "ids": sorted(ids),
                "text_literal_count": len(text_literals),
                "text_literals": sorted(text_literals),
                "string_refs": sorted(string_refs),
                "resource_refs": sorted(resource_refs),
                "include_refs": sorted(set(include_refs)),
                "tag_histogram": dict(sorted(tag_hist.items())),
                "focusable_count": focusable_count,
                "clickable_count": clickable_count,
                "gone_count": gone_count,
                "next_focus_edges": sorted(next_edges),
                "owner_classes": [],
                "source_file": rel,
                "line": 0,
                "confidence": "static_parse_exact",
            }
            entries.append(summary)

    stats["ui_parse_errors"] = parse_errors
    stats["layout_files"] = len(layout_dirs) and sum(1 for d in layout_dirs for _ in d.glob("*.xml"))
    return entries


def parse_ui_resources(decoded: Path) -> list[dict]:
    """Parse selector / anim / animator XML resources as UI resource contracts."""
    entries: list[dict] = []
    res = decoded / "res"
    if not res.exists():
        return entries
    # selectors in drawable*/color*
    for d in sorted(res.iterdir(), key=lambda p: p.name):
        if not d.is_dir():
            continue
        if not (d.name.startswith("drawable") or d.name.startswith("color")):
            continue
        qualifier = d.name
        for f in sorted(d.glob("*.xml"), key=lambda p: p.name):
            try:
                raw = read_text(f)
            except Exception:
                continue
            if "<selector" not in raw:
                continue
            try:
                root = ET.parse(f).getroot()
            except Exception:
                continue
            rel = f.relative_to(decoded).as_posix()
            states: list[dict] = []
            for child in list(root):
                if local_name(child.tag) != "item":
                    continue
                attrs = {local_name(k): v for k, v in child.attrib.items()}
                states.append(attrs)
            entries.append({
                "category": "ui",
                "subcategory": "selector",
                "stable_key": f"ui_selector:{rel}",
                "title": f"selector {rel} ({len(states)} states)",
                "resource_ref": f"@drawable/{f.stem}",
                "qualifier": qualifier,
                "states": states,
                "state_count": len(states),
                "source_file": rel,
                "line": 0,
                "confidence": "static_parse_exact",
            })
    # anim / animator xml
    for d in sorted(res.iterdir(), key=lambda p: p.name):
        if not d.is_dir():
            continue
        if not (d.name.startswith("anim") or d.name.startswith("animator")):
            continue
        sub = "animator" if d.name.startswith("animator") else "animation"
        qualifier = d.name
        for f in sorted(d.glob("*.xml"), key=lambda p: p.name):
            try:
                root = ET.parse(f).getroot()
            except Exception:
                continue
            rel = f.relative_to(decoded).as_posix()
            root_attrs = {local_name(k): v for k, v in root.attrib.items()}
            children = []
            for ch in list(root):
                children.append({
                    "tag": local_name(ch.tag),
                    "attrs": {local_name(k): v for k, v in ch.attrib.items()},
                })
            entries.append({
                "category": "ui",
                "subcategory": sub,
                "stable_key": f"ui_{sub}:{rel}",
                "title": f"{sub} {rel} ({local_name(root.tag)}/{len(children)} steps)",
                "resource_ref": f"@anim/{f.stem}" if sub == "animation" else f"@animator/{f.stem}",
                "qualifier": qualifier,
                "root_tag": local_name(root.tag),
                "root_attrs": root_attrs,
                "steps": children,
                "source_file": rel,
                "line": 0,
                "confidence": "static_parse_exact",
            })
    return entries


# ---------------------------------------------------------------------------
# Menu
# ---------------------------------------------------------------------------

def parse_menu(decoded: Path) -> tuple[list[dict], dict]:
    p = decoded / "assets" / "menu_v2_default.json"
    entries: list[dict] = []
    stats: dict = {"menu_pages": 0, "menu_items": 0, "menu_groups": {}, "menu_types": {}}
    if not p.exists():
        return entries, stats
    data = json.loads(read_text(p))
    if not isinstance(data, list):
        return entries, stats
    group_counter: collections.Counter = collections.Counter()
    type_counter: collections.Counter = collections.Counter()
    for page_idx, page in enumerate(data):
        if not isinstance(page, dict):
            continue
        page_name = str(page.get("page") or f"page_{page_idx}")
        list_val = page.get("list")
        rows = list_val if isinstance(list_val, list) else []
        item_count = 0
        entry_count = 0
        page_group_hist: collections.Counter = collections.Counter()
        page_type_hist: collections.Counter = collections.Counter()

        def walk_item(item, line_idx: int, group_key: str, item_idx: int, order_in_line: int, json_path: str):
            nonlocal item_count, entry_count
            if not isinstance(item, dict):
                return
            if "type" in item or "name" in item:
                item_count += 1
                entry_count += 1
                menu_type = item.get("type")
                name = item.get("name")
                extras = {k: v for k, v in item.items() if k not in ("type", "name")}
                flags = []
                if group_key == "tab":
                    flags.append("menu_tab")
                elif group_key == "button":
                    flags.append("menu_button")
                if any(str(k).startswith("checked") or "checked" in str(k) for k in extras):
                    flags.append("has_checked_state")
                if any("icon" in str(k) for k in extras):
                    flags.append("has_icon")
                if any("toast" in str(k) for k in extras):
                    flags.append("has_toast")
                group_counter[group_key] += 1
                page_group_hist[group_key] += 1
                if menu_type is not None:
                    type_counter[str(menu_type)] += 1
                    page_type_hist[str(menu_type)] += 1
                entries.append({
                    "category": "menu",
                    "subcategory": "menu_item",
                    "stable_key": f"menu:{page_name}:{line_idx}:{group_key}:{item_idx}:{menu_type}:{name}",
                    "title": f"{page_name} L{line_idx + 1} {group_key} #{item_idx} type={menu_type} {name}",
                    "page": page_name,
                    "page_index": page_idx,
                    "line_index": line_idx,
                    "line_number": line_idx + 1,
                    "group": group_key,
                    "item_index": item_idx,
                    "order_in_line": order_in_line,
                    "menu_type": menu_type,
                    "name": name,
                    "extras": extras,
                    "json_path": json_path,
                    "json_file": "assets/menu_v2_default.json",
                    "source_file": "assets/menu_v2_default.json",
                    "line": 0,
                    "flags": flags,
                    "confidence": "static_json_exact",
                })
                return
            # nested container
            for nk, nv in item.items():
                if isinstance(nv, list):
                    for ni, sub in enumerate(nv):
                        walk_item(sub, line_idx, f"{group_key}.{nk}", ni, order_in_line + ni, f"{json_path}.{nk}[{ni}]")

        for line_idx, row in enumerate(rows):
            if not isinstance(row, dict):
                continue
            order = 0
            for group_key, group_val in row.items():
                if isinstance(group_val, list):
                    for item_idx, item in enumerate(group_val):
                        walk_item(item, line_idx, group_key, item_idx, order, f"$[{page_idx}].list[{line_idx}].{group_key}[{item_idx}]")
                        order += 1
                elif isinstance(group_val, (str, int, float, bool)) or group_val is None:
                    # Row-level metadata (e.g. condition) preserved as row contract
                    entries.append({
                        "category": "menu",
                        "subcategory": "menu_row_meta",
                        "stable_key": f"menu_meta:{page_name}:{line_idx}:{group_key}",
                        "title": f"{page_name} L{line_idx + 1} meta {group_key}={group_val}",
                        "page": page_name,
                        "page_index": page_idx,
                        "line_index": line_idx,
                        "line_number": line_idx + 1,
                        "meta_key": group_key,
                        "meta_value": group_val,
                        "json_path": f"$[{page_idx}].list[{line_idx}].{group_key}",
                        "json_file": "assets/menu_v2_default.json",
                        "source_file": "assets/menu_v2_default.json",
                        "line": 0,
                        "flags": ["menu_row_meta"],
                        "confidence": "static_json_exact",
                    })

        entries.append({
            "category": "menu",
            "subcategory": "menu_page",
            "stable_key": f"menu_page:{page_name}",
            "title": f"menu page {page_name} ({len(rows)} lines, {item_count} items)",
            "page": page_name,
            "page_index": page_idx,
            "row_count": len(rows),
            "item_count": item_count,
            "group_histogram": dict(sorted(page_group_hist.items())),
            "type_histogram": {k: v for k, v in sorted(page_type_hist.items(), key=lambda kv: (-kv[1], kv[0]))},
            "json_path": f"$[{page_idx}]",
            "json_file": "assets/menu_v2_default.json",
            "source_file": "assets/menu_v2_default.json",
            "line": 0,
            "confidence": "static_json_exact",
        })
        stats["menu_pages"] += 1
    stats["menu_items"] = sum(1 for e in entries if e["subcategory"] == "menu_item")
    stats["menu_groups"] = dict(sorted(group_counter.items()))
    stats["menu_types"] = dict(sorted(type_counter.items()))
    return entries, stats


# ---------------------------------------------------------------------------
# Strings
# ---------------------------------------------------------------------------

FRAMEWORK_STRING_PREFIXES = (
    "abc_", "androidx_", "mtrl_", "material_", "design_", "tooltip_",
    "status_bar_", "compat_", "exo_", "google_", "common_android_play_",
    "android_",
)


def parse_strings(decoded: Path) -> tuple[list[dict], dict]:
    entries: list[dict] = []
    stats: dict = {"string_files": [], "string_entries": 0, "framework_strings": 0, "app_strings": 0}
    res = decoded / "res"
    if not res.exists():
        return entries, stats
    for d in sorted([p for p in res.iterdir() if p.is_dir() and p.name.startswith("values")], key=lambda p: p.name):
        qualifier = d.name[len("values"):] or "default"
        sf = d / "strings.xml"
        if sf.exists():
            rel = sf.relative_to(decoded).as_posix()
            stats["string_files"].append(rel)
            line_map: dict[str, int] = {}
            for i, line in enumerate(read_text(sf).splitlines(), 1):
                m = re.search(r'<string\b[^>]*\bname="([^"]+)"', line)
                if m and m.group(1) not in line_map:
                    line_map[m.group(1)] = i
            try:
                root = ET.parse(sf).getroot()
            except Exception:
                root = None
            if root is not None:
                for el in root:
                    if local_name(el.tag) != "string":
                        continue
                    name = el.attrib.get("name")
                    if not name:
                        continue
                    value = "".join(el.itertext())
                    is_fw = name.startswith(FRAMEWORK_STRING_PREFIXES)
                    placeholders = re.findall(r"%(?:\d+\$)?[sdif]", value)
                    entries.append({
                        "category": "strings",
                        "subcategory": "string",
                        "stable_key": f"string:{qualifier}:{name}",
                        "title": f"{name} = {value[:80]}",
                        "name": name,
                        "value": value,
                        "qualifier": qualifier,
                        "is_framework": is_fw,
                        "placeholders": placeholders,
                        "has_chinese": bool(re.search(r"[\u4e00-\u9fff]", value)),
                        "source_file": rel,
                        "line": line_map.get(name, 0),
                        "confidence": "static_parse_exact",
                    })
        af = d / "arrays.xml"
        if af.exists():
            try:
                root = ET.parse(af).getroot()
            except Exception:
                root = None
            if root is not None:
                rel = af.relative_to(decoded).as_posix()
                for el in root:
                    tag = local_name(el.tag)
                    if tag not in ("string-array", "array", "integer-array"):
                        continue
                    name = el.attrib.get("name")
                    if not name:
                        continue
                    items = [("".join(it.itertext()) if local_name(it.tag) == "item" else it.text or "") for it in list(el)]
                    entries.append({
                        "category": "strings",
                        "subcategory": "string_array",
                        "stable_key": f"string_array:{qualifier}:{tag}:{name}",
                        "title": f"{name} = [{', '.join(x.strip() for x in items)[:100]}]",
                        "name": name,
                        "array_type": tag,
                        "items": items,
                        "qualifier": qualifier,
                        "is_framework": name.startswith(FRAMEWORK_STRING_PREFIXES),
                        "source_file": rel,
                        "line": 0,
                        "confidence": "static_parse_exact",
                    })
    stats["string_entries"] = sum(1 for e in entries if e["subcategory"] == "string")
    stats["framework_strings"] = sum(1 for e in entries if e["subcategory"] == "string" and e.get("is_framework"))
    stats["app_strings"] = stats["string_entries"] - stats["framework_strings"]
    return entries, stats


# ---------------------------------------------------------------------------
# Behavior: smali hook scan
# ---------------------------------------------------------------------------

# (regex pattern, fixed hook name or None->matched text, subcategory, action)
HOOK_SPECS = [
    # key
    (r"onKeyDown", "onKeyDown", "key", "重写/调用按键按下事件处理"),
    (r"onKeyUp", "onKeyUp", "key", "重写/调用按键抬起事件处理"),
    (r"dispatchKeyEvent", "dispatchKeyEvent", "key", "在 Activity/View 层分发按键事件"),
    (r"setOnKeyListener", "setOnKeyListener", "key", "注册 View 按键监听器"),
    (r"handleKeyEventByTopLayer", "handleKeyEventByTopLayer", "key", "顶层按键事件处理"),
    (r"delegateKeyEvent", "delegateKeyEvent", "key", "委托式按键事件处理"),
    (r"getKeyCode", "getKeyCode", "key", "读取按键 keyCode 并分支"),
    (r"KEYCODE_[A-Z0-9_]+", None, "key", "引用 Android 按键码常量"),
    # focus
    (r"requestFocus", "requestFocus", "focus", "请求焦点"),
    (r"clearFocus", "clearFocus", "focus", "清除焦点"),
    (r"setNextFocus[A-Za-z]*", None, "focus", "配置遥控器方向键 nextFocus 跳转"),
    (r"setOnFocusChangeListener", "setOnFocusChangeListener", "focus", "注册焦点变化监听"),
    (r"setFocusable", "setFocusable", "focus", "设置可聚焦属性"),
    (r"setFocusableInTouchMode", "setFocusableInTouchMode", "focus", "设置触屏模式可聚焦"),
    (r"setDescendantFocusability", "setDescendantFocusability", "focus", "设置子视图焦点分发策略"),
    (r"findFocus", "findFocus", "focus", "查找当前焦点 View"),
    # click
    (r"setOnClickListener", "setOnClickListener", "click", "注册点击监听器"),
    (r"setOnItemClickListener", "setOnItemClickListener", "click", "注册列表项点击监听器"),
    (r"setOnItemSelectedListener", "setOnItemSelectedListener", "click", "注册列表项选中监听器"),
    (r"setOnLongClickListener", "setOnLongClickListener", "click", "注册长按监听器"),
    (r"setOnTouchListener", "setOnTouchListener", "click", "注册触摸监听器"),
    (r"setOnHoverListener", "setOnHoverListener", "click", "注册悬停监听器"),
    (r"performClick", "performClick", "click", "主动触发点击"),
    # scroll & load more / pagination
    (r"addOnScrollListener", "addOnScrollListener", "scroll_load", "添加 RecyclerView 滚动监听"),
    (r"removeOnScrollListener", "removeOnScrollListener", "scroll_load", "移除 RecyclerView 滚动监听"),
    (r"setOnScrollListener", "setOnScrollListener", "scroll_load", "注册 AbsListView 滚动监听"),
    (r"onScrollStateChanged", "onScrollStateChanged", "scroll_load", "滚动状态变化回调"),
    (r"onScrolled", "onScrolled", "scroll_load", "滚动位移回调"),
    (r"scrollToPositionWithOffset", "scrollToPositionWithOffset", "scroll_load", "带偏移滚动到指定位置"),
    (r"scrollToPositionCenter[A-Za-z0-9_]*", None, "scroll_load", "居中滚动到指定位置"),
    (r"scrollToPosition", "scrollToPosition", "scroll_load", "滚动到指定列表位置"),
    (r"smoothScrollToPosition", "smoothScrollToPosition", "scroll_load", "平滑滚动到指定位置"),
    (r"setSelection", "setSelection", "scroll_load", "设置选中/滚动位置"),
    (r"scrollBy", "scrollBy", "scroll_load", "相对滚动"),
    (r"scrollTo", "scrollTo", "scroll_load", "绝对滚动"),
    (r"loadMoreGuessYouLike", "loadMoreGuessYouLike", "scroll_load", "加载更多猜你喜欢"),
    (r"checkAndLoadMore", "checkAndLoadMore", "scroll_load", "检查并触发加载更多"),
    (r"safeLoadData", "safeLoadData", "scroll_load", "带 hasMore/isLoading 保护的加载"),
    (r"doOnLoadCallBack", "doOnLoadCallBack", "scroll_load", "加载完成回调处理"),
    (r"loadMore", "loadMore", "scroll_load", "加载更多/下一页"),
    (r"loadData", "loadData", "scroll_load", "加载列表数据"),
    (r"has_more", "has_more", "scroll_load", "读取 has_more 分页字段"),
    (r"hasMore", "hasMore", "scroll_load", "读取 hasMore 分页字段"),
    (r"isLoadMore", "isLoadMore", "scroll_load", "判断加载更多状态"),
    (r"onLoadMore", "onLoadMore", "scroll_load", "加载更多回调/入口"),
    (r"pageNum", "pageNum", "scroll_load", "维护分页 pageNum"),
    (r"getPageNum", "getPageNum", "scroll_load", "读取分页 pageNum"),
    (r"nextPage", "nextPage", "scroll_load", "请求下一页"),
    (r"pageIndex", "pageIndex", "scroll_load", "分页 pageIndex"),
    (r"lastPagePosition", "lastPagePosition", "scroll_load", "记录末页位置阈值"),
    # back / exit / top
    (r"OnBackPressedDispatcher", "OnBackPressedDispatcher", "back", "注册/调用 OnBackPressedDispatcher"),
    (r"onBackPressed", "onBackPressed", "back", "重写/调用返回键处理"),
    (r"go2Top", "go2Top", "back", "回到列表顶部并聚焦顶栏"),
    (r"go2Title", "go2Title", "back", "聚焦顶部标题/栏"),
    (r"backProcess", "backProcess", "back", "统一返回流程处理"),
    (r"needShowBackTip", "needShowBackTip", "back", "返回前提示判定"),
    (r"getBackTip", "getBackTip", "back", "获取返回提示文案"),
    (r"mBackHome", "mBackHome", "back", "返回首页标记"),
    (r"finish\(\)", "finish()", "back", "结束当前 Activity"),
    (r"exitApp", "exitApp", "back", "退出应用"),
    (r"doubleBack", "doubleBack", "back", "双击返回退出逻辑"),
    (r"onBackKey", "onBackKey", "back", "返回键专门处理"),
    # lifecycle / timer / network
    (r"onResume", "onResume", "lifecycle_network", "生命周期 onResume"),
    (r"onPause", "onPause", "lifecycle_network", "生命周期 onPause"),
    (r"onDestroy", "onDestroy", "lifecycle_network", "生命周期 onDestroy"),
    (r"onStart", "onStart", "lifecycle_network", "生命周期 onStart"),
    (r"onStop", "onStop", "lifecycle_network", "生命周期 onStop"),
    (r"postDelayed", "postDelayed", "lifecycle_network", "定时延迟任务"),
    (r"removeCallbacks", "removeCallbacks", "lifecycle_network", "移除定时任务"),
    (r"scheduleAtFixedRate", "scheduleAtFixedRate", "lifecycle_network", "周期定时任务"),
    (r"CountDownTimer", "CountDownTimer", "lifecycle_network", "倒计时器"),
    (r"ConnectivityManager", "ConnectivityManager", "lifecycle_network", "网络状态管理引用"),
    (r"NetworkCallback", "NetworkCallback", "lifecycle_network", "网络状态变化回调"),
    (r"registerNetworkCallback", "registerNetworkCallback", "lifecycle_network", "注册网络状态监听"),
    (r"ACTION_CONNECTIVITY_CHANGE", "ACTION_CONNECTIVITY_CHANGE", "lifecycle_network", "监听系统网络变化广播"),
    (r"onNetworkStateChanged", "onNetworkStateChanged", "lifecycle_network", "应用网络状态切换处理"),
    (r"onConnectivityChanged", "onConnectivityChanged", "lifecycle_network", "连通性变化处理"),
]

EXACT_HOOKS: dict[str, tuple[str, str]] = {}
DYNAMIC_HOOKS: list[tuple[re.Pattern, str, str]] = []
for _pat, _hook, _subcat, _action in HOOK_SPECS:
    if _hook is not None:
        EXACT_HOOKS[_hook] = (_subcat, _action)
    else:
        DYNAMIC_HOOKS.append((re.compile(r"^" + _pat + r"$"), _subcat, _action))

MASTER_HOOK_RE = re.compile(
    r"(?<![A-Za-z0-9_$])(?:" + "|".join(p for p, _, _, _ in sorted(HOOK_SPECS, key=lambda x: -len(x[0]))) + r")(?![A-Za-z0-9_$])"
)
TARGET_RE = re.compile(r"(L[^;\s]+;->[A-Za-z0-9_$<>]+(?:\([^)]*\))?[^\s,]*)")
FIELD_RE = re.compile(r"^\.field\b")
METHOD_DECL_RE = re.compile(r"^\.method\s+(.*)$")
METHOD_SIG_RE = re.compile(r"([A-Za-z0-9_$<>]+\([^)]*\)[^\s]*)")
LAYOUT_HEX_RE = re.compile(r"0x7f0c[0-9a-fA-F]{4}")

RELEVANT_SMALI_PATH_HINTS = (
    "/com/xiaodianshi/", "/com/yst/", "/com/bilibili/", "/com/bili/", "/tv/danmaku/",
)

BACK_HOOKS = {
    "onBackPressed", "OnBackPressedDispatcher", "go2Top", "go2Title", "backProcess",
    "needShowBackTip", "getBackTip", "mBackHome", "finish()", "exitApp", "doubleBack", "onBackKey",
}
KEY_BACK_HOOKS = {"dispatchKeyEvent", "onKeyDown", "onKeyUp", "setOnKeyListener", "handleKeyEventByTopLayer", "delegateKeyEvent", "getKeyCode"}
LOAD_TRIGGER_HOOKS = {
    "loadMore", "loadData", "LoadMore", "loadMoreGuessYouLike", "checkAndLoadMore",
    "safeLoadData", "onLoadMore", "isLoadMore",
}
LOAD_STATE_HOOKS = {
    "has_more", "hasMore", "pageNum", "getPageNum", "nextPage", "pageIndex",
    "lastPagePosition", "prePosition",
}
SCROLL_LIST_HOOKS = {
    "addOnScrollListener", "setOnScrollListener", "onScrolled", "onScrollStateChanged",
    "scrollToPosition", "smoothScrollToPosition", "scrollToPositionWithOffset",
    "scrollToPositionCenter", "scrollToPositionCenter2",
}
SCROLL_BY_HOOKS = {"scrollBy", "scrollTo", "setSelection"}


def resolve_hook(text: str) -> tuple[str, str, str] | None:
    if text in EXACT_HOOKS:
        subcat, action = EXACT_HOOKS[text]
        return text, subcat, action
    for rx, subcat, action in DYNAMIC_HOOKS:
        if rx.match(text):
            return text, subcat, action
    return None


def parse_method_sig(rest: str) -> str:
    m = METHOD_SIG_RE.search(rest)
    return m.group(1) if m else rest.strip()


def clean_class_from_line(line: str, rel: str) -> str:
    m = re.search(r"^\.class\s+.*?(L[^;\s]+;)", line)
    if m:
        return m.group(1)[1:-1].replace("/", ".")
    # fallback from path: smali*/com/xiaodianshi/.../Foo.smali -> com.xiaodianshi....Foo
    parts = rel.split("/")
    if len(parts) > 1:
        return ".".join(parts[1:])[:-len(".smali")]
    return rel


def extract_target(line: str, hook: str) -> str:
    m = TARGET_RE.search(line)
    if m:
        return m.group(1)
    return hook


def classify_kind(line: str, where: str) -> str:
    if where == "def":
        return "definition"
    s = line.strip()
    if s.startswith("const-string") or s.startswith("const-string/jumbo"):
        return "literal"
    if "invoke" in s or "->" in s:
        return "call"
    if s.startswith(".field"):
        return "field"
    return "reference"


def collect_signals(body_lines: list[tuple[int, str]], key_method: bool) -> dict:
    strings: list[str] = []
    resources: list[str] = []
    ints: list[int] = []
    for _, txt in body_lines:
        if "const-string" in txt:
            m = re.search(r'"((?:[^"\\]|\\.)*)"', txt)
            if m:
                s = decode_smali_string(m.group(1))
                if s and len(s) <= 120 and s.strip() and s not in strings:
                    strings.append(s)
        if "0x7f" in txt:
            for rid in re.findall(r"0x7f[0-9a-fA-F]{6}", txt):
                rl = rid.lower()
                if rl not in resources:
                    resources.append(rl)
        if key_method:
            m = re.search(r"const(?:/4|/16)?\s+[vp]\d+,\s*(0x[0-9a-fA-F]+|\d+)", txt)
            if m:
                try:
                    iv = int(m.group(1), 0)
                except ValueError:
                    continue
                if 0 < iv <= 0xFF and iv not in ints:
                    ints.append(iv)
    return {
        "strings": strings[:20],
        "resources": resources[:20],
        "keycode_const_ints": ints[:20],
    }


def iter_smali_files(decoded: Path):
    for sm in sorted([p for p in decoded.glob("smali*") if p.is_dir()], key=lambda p: p.name):
        for root, dirs, files in os.walk(sm):
            dirs.sort()
            files.sort()
            for fn in files:
                if not fn.endswith(".smali"):
                    continue
                p = Path(root) / fn
                rel = p.relative_to(decoded).as_posix()
                if any(hint in "/" + rel for hint in RELEVANT_SMALI_PATH_HINTS):
                    yield p, rel


def scan_smali(decoded: Path, stats: dict, verbose: bool = False) -> tuple[dict, dict]:
    """Scan relevant smali files. Returns (records_by_key, layout_owner_map)."""
    records: dict[str, dict] = {}
    layout_owner_map: dict[str, set[str]] = collections.defaultdict(set)
    files_scanned = 0
    methods_seen = 0
    hits_seen = 0

    def add_record(key: str, rec: dict) -> None:
        existing = records.get(key)
        if existing is not None:
            existing["occurrences"] += 1
            ev = rec["evidence"][0]
            if len(existing["evidence"]) < 30:
                if not any(e["file"] == ev["file"] and e["line"] == ev["line"] and e["kind"] == ev["kind"] for e in existing["evidence"]):
                    existing["evidence"].append(ev)
            # merge flags
            for f in rec.get("flags", []):
                add_flag(existing, f)
        else:
            records[key] = rec

    def make_hit_record(class_name: str, method_sig: str, hook: str, subcat: str, action: str,
                        kind: str, target: str, rel: str, line_no: int, txt: str,
                        signals: dict, flags: list[str]) -> tuple[str, dict]:
        snippet = txt.strip()[:260]
        ev = {"file": rel, "line": line_no, "kind": kind, "snippet": snippet}
        key = f"behavior:{subcat}:{class_name}:{method_sig}:{hook}:{target}"
        rec = {
            "category": "behavior",
            "subcategory": subcat,
            "stable_key": key,
            "title": f"{hook} @ {class_name.rsplit('.', 1)[-1]}.{method_sig.split('(')[0]}",
            "hook": hook,
            "class": class_name,
            "method": method_sig,
            "kind": kind,
            "target": target,
            "action": action,
            "signals": signals,
            "flags": flags,
            "occurrences": 1,
            "evidence": [ev],
            "source_file": rel,
            "line": line_no,
            "confidence": "static_exact_hit",
        }
        return key, rec

    for path, rel in iter_smali_files(decoded):
        files_scanned += 1
        if verbose and files_scanned % 2000 == 0:
            print(f"  [smali] {files_scanned} files...", file=sys.stderr)
        try:
            lines = read_text(path).splitlines()
        except Exception:
            continue
        if not lines:
            continue
        class_name = ""
        for ln in lines:
            if ln.startswith(".class"):
                class_name = clean_class_from_line(ln, rel)
                break
        if not class_name:
            class_name = clean_class_from_line("", rel)

        # layout id references (heuristic owner mapping)
        if "7f0c" in "\n".join(lines).lower():
            simple_tail = class_name.rsplit(".", 1)[-1]
            if simple_tail == "R" or simple_tail.startswith("R$"):
                simple_tail = ""
            for ln in lines:
                low = ln.lower()
                if "7f0c" in low:
                    for hx in LAYOUT_HEX_RE.findall(low):
                        if simple_tail:
                            layout_owner_map[hx.lower()].add(class_name)

        file_record_keys: list[str] = []
        file_markers = {
            "back": [],
            "top": [],
            "scroll_to_top": [],
            "load_trigger": [],
            "load_state": [],
            "scroll_list": [],
        }

        cur_method: str | None = None
        cur_method_line = 0
        cur_method_decl = ""
        cur_body: list[tuple[int, str]] = []

        def process_method(method_sig: str, decl_line_no: int, decl_line: str, body: list[tuple[int, str]]) -> None:
            nonlocal methods_seen, hits_seen
            methods_seen += 1
            zero_scroll_lines: set[int] = set()
            for i, (ln, txt) in enumerate(body):
                if "scrollToPosition(I)V" in txt or "smoothScrollToPosition(I)V" in txt:
                    prev = "\n".join(x for _, x in body[max(0, i - 8):i])
                    if re.search(r"const(?:/4|/16)?\s+[vp]\d+,\s*0x0\b", prev):
                        zero_scroll_lines.add(ln)
                        file_markers["scroll_to_top"].append({
                            "file": rel, "line": ln, "method": method_sig,
                            "snippet": txt.strip()[:200],
                        })
            raw_hits: list[tuple[int, str, str, str, str, str, str]] = []
            # method declaration itself
            for m in MASTER_HOOK_RE.finditer(decl_line):
                resolved = resolve_hook(m.group(0))
                if not resolved:
                    continue
                hook, subcat, action = resolved
                raw_hits.append((decl_line_no, decl_line, "def", hook, subcat, action, hook))
            for ln, txt in body:
                for m in MASTER_HOOK_RE.finditer(txt):
                    resolved = resolve_hook(m.group(0))
                    if not resolved:
                        continue
                    hook, subcat, action = resolved
                    kind = classify_kind(txt, "body")
                    target = extract_target(txt, hook)
                    raw_hits.append((ln, txt, kind, hook, subcat, action, target))
            if not raw_hits:
                return
            key_method = any(s == "key" for _, _, _, _, s, _, _ in raw_hits) or any(
                h in ("getKeyCode", "dispatchKeyEvent", "onKeyDown", "onKeyUp") for _, _, _, h, _, _, _ in raw_hits
            )
            signals = collect_signals(body, key_method)
            # Also include strings from method decl? none.
            for ln, txt, kind, hook, subcat, action, target in raw_hits:
                hits_seen += 1
                flags: list[str] = []
                if subcat == "back" or hook in BACK_HOOKS:
                    flags.append("focus_back_key")
                elif subcat == "key":
                    flags.append("focus_key_handler")
                    if hook == "KEYCODE_BACK" or "back" in method_sig.lower() or "back" in class_name.lower():
                        flags.append("focus_back_key")
                if subcat == "scroll_load":
                    flags.append("focus_infinite_list")
                if hook in ("go2Top", "go2Title"):
                    flags.append("focus_back_key")
                    flags.append("back_to_top_candidate")
                if ln in zero_scroll_lines and hook in ("scrollToPosition", "smoothScrollToPosition"):
                    flags.append("back_to_top_candidate")
                    flags.append("focus_back_key")
                key, rec = make_hit_record(class_name, method_sig, hook, subcat, action, kind, target,
                                           rel, ln, txt, signals, sorted(set(flags)))
                add_record(key, rec)
                file_record_keys.append(key)

                # collect class markers
                ev_marker = {"file": rel, "line": ln, "hook": hook, "method": method_sig, "kind": kind, "snippet": txt.strip()[:200]}
                if subcat == "back" or hook in BACK_HOOKS:
                    file_markers["back"].append(ev_marker)
                if hook in ("go2Top", "go2Title"):
                    file_markers["top"].append(ev_marker)
                if hook in LOAD_TRIGGER_HOOKS:
                    file_markers["load_trigger"].append(ev_marker)
                if hook in LOAD_STATE_HOOKS:
                    file_markers["load_state"].append(ev_marker)
                if hook in SCROLL_LIST_HOOKS:
                    file_markers["scroll_list"].append(ev_marker)

        # process file sequentially
        top_field_lines: list[tuple[int, str]] = []
        for idx, line in enumerate(lines, 1):
            if line.startswith(".method"):
                # flush previous (shouldn't happen)
                if cur_method is not None:
                    process_method(cur_method, cur_method_line, cur_method_decl, cur_body)
                m = METHOD_DECL_RE.match(line)
                cur_method = parse_method_sig(m.group(1)) if m else "<method>"
                cur_method_line = idx
                cur_method_decl = line
                cur_body = []
            elif line.startswith(".end method"):
                if cur_method is not None:
                    process_method(cur_method, cur_method_line, cur_method_decl, cur_body)
                cur_method = None
                cur_body = []
            elif cur_method is not None:
                cur_body.append((idx, line))
            else:
                if FIELD_RE.match(line.strip()):
                    top_field_lines.append((idx, line))
        if cur_method is not None:
            process_method(cur_method, cur_method_line, cur_method_decl, cur_body)

        # Field-level hook references (hasMore/pageNum/mBackHome fields etc.)
        for ln, txt in top_field_lines:
            for m in MASTER_HOOK_RE.finditer(txt):
                resolved = resolve_hook(m.group(0))
                if not resolved:
                    continue
                hook, subcat, action = resolved
                kind = "field"
                target = extract_target(txt, hook)
                flags = []
                if subcat == "back" or hook in BACK_HOOKS:
                    flags.append("focus_back_key")
                if subcat == "scroll_load":
                    flags.append("focus_infinite_list")
                key, rec = make_hit_record(class_name, "<field>", hook, subcat, action, kind, target,
                                           rel, ln, txt, {"strings": [], "resources": [], "keycode_const_ints": []},
                                           sorted(set(flags)))
                add_record(key, rec)
                file_record_keys.append(key)
                ev_marker = {"file": rel, "line": ln, "hook": hook, "method": "<field>", "kind": kind, "snippet": txt.strip()[:200]}
                if hook in LOAD_STATE_HOOKS:
                    file_markers["load_state"].append(ev_marker)

        # Class-level composite pattern candidates
        def make_composite(kind: str, subcat: str, hook: str, title: str, action: str,
                           evidence: list[dict], flags: list[str], signals: dict | None = None) -> tuple[str, dict]:
            key = f"behavior:pattern:{kind}:{class_name}"
            rec = {
                "category": "behavior",
                "subcategory": subcat,
                "stable_key": key,
                "title": title,
                "hook": hook,
                "class": class_name,
                "method": "<class>",
                "kind": "pattern_candidate",
                "target": hook,
                "action": action,
                "signals": signals or {"strings": [], "resources": [], "keycode_const_ints": []},
                "flags": flags,
                "occurrences": len(evidence),
                "evidence": evidence[:30],
                "source_file": rel,
                "line": evidence[0]["line"] if evidence else 0,
                "confidence": "static_pattern_candidate",
            }
            return key, rec

        back_ev = file_markers["back"]
        top_ev = file_markers["top"] + file_markers["scroll_to_top"]
        if back_ev and top_ev:
            evs = []
            seen_lines: set[tuple[str, int]] = set()
            top_line_keys = {(e["file"], e["line"]) for e in top_ev}
            ordered = top_ev[:6] + [e for e in back_ev if (e["file"], e["line"]) not in top_line_keys][:6]
            for e in ordered:
                lk = (e["file"], e["line"])
                if lk in seen_lines:
                    continue
                seen_lines.add(lk)
                evs.append({
                    "file": e["file"], "line": e["line"],
                    "kind": "top_evidence" if lk in top_line_keys else "back_evidence",
                    "snippet": e["snippet"],
                })
            key, rec = make_composite(
                "back_to_top", "pattern_candidate", "pattern_back_to_top",
                f"pattern back->top @ {class_name.rsplit('.', 1)[-1]}",
                "同类类内同时存在返回/按键处理与回顶(go2Top/scrollToPosition(0))证据，疑似返回键回顶模式",
                evs,
                ["focus_back_key", "back_to_top_candidate", "pattern_candidate"],
            )
            add_record(key, rec)
            for k in file_record_keys:
                if k in records:
                    add_flag(records[k], "back_to_top_candidate")

        load_trigger = file_markers["load_trigger"]
        load_state = file_markers["load_state"]
        scroll_list = file_markers["scroll_list"]
        class_is_loader = "LoadMore" in class_name or "loadmore" in class_name.lower()
        if (load_trigger or class_is_loader) and (load_state or scroll_list):
            evs = []
            seen_lines = set()

            def add_ev(file_name: str, line_no: int, kind: str, snippet: str) -> None:
                lk = (file_name, line_no)
                if lk in seen_lines:
                    return
                seen_lines.add(lk)
                evs.append({"file": file_name, "line": line_no, "kind": kind, "snippet": snippet})

            # Prefer meaningful load triggers/states over type-descriptor mentions
            for e in load_trigger:
                if ".method" in e["snippet"] or "invoke" in e["snippet"] or "getKeyCode" in e["snippet"]:
                    add_ev(e["file"], e["line"], "load_trigger", e["snippet"])
            for e in load_trigger[:3]:
                add_ev(e["file"], e["line"], "load_trigger", e["snippet"])
            for e in load_state[:4]:
                add_ev(e["file"], e["line"], "load_state", e["snippet"])
            for e in scroll_list[:4]:
                add_ev(e["file"], e["line"], "scroll_list", e["snippet"])
            # include field evidence lines
            for ln, txt in top_field_lines:
                if "hasMore" in txt or "has_more" in txt or "pageNum" in txt:
                    add_ev(rel, ln, "load_state_field", txt.strip()[:200])
            if evs:
                key, rec = make_composite(
                    "infinite_list", "pattern_candidate", "pattern_infinite_list",
                    f"pattern infinite-list @ {class_name.rsplit('.', 1)[-1]}",
                    "类内同时存在分页加载触发与 hasMore/pageNum/滚动列表证据，疑似无限列表/分页加载模式",
                    evs,
                    ["focus_infinite_list", "infinite_list_candidate", "pattern_candidate"],
                )
                add_record(key, rec)
                for k in file_record_keys:
                    if k in records:
                        add_flag(records[k], "infinite_list_candidate")

    stats["smali_files_scanned"] = files_scanned
    stats["smali_methods_seen"] = methods_seen
    stats["smali_hook_hits_raw"] = hits_seen
    stats["behavior_records"] = len(records)
    return records, layout_owner_map


# ---------------------------------------------------------------------------
# finalize / outputs
# ---------------------------------------------------------------------------

def apply_focus_keyword_flags(entries: list[dict]) -> None:
    for e in entries:
        texts: list[str] = []
        if isinstance(e.get("title"), str):
            texts.append(e["title"])
        for k in ("name", "value", "text", "text_literals", "ids"):
            v = e.get(k)
            if isinstance(v, str):
                texts.append(v)
            elif isinstance(v, list):
                texts.extend(str(x) for x in v[:50])
        joined = " ".join(texts)
        low = joined.lower()
        if any(kw in joined for kw in FOCUS_USER_KEYWORDS) or any(kw in low for kw in FOCUS_USER_KEYWORDS_ASCII):
            add_flag(e, "focus_user_example_keyword")


def finalize(entries: list[dict], out_dir: Path, stats: dict, decoded_label: str) -> None:
    apply_focus_keyword_flags(entries)
    order = {c: i for i, c in enumerate(CATEGORY_ORDER)}
    entries.sort(key=lambda e: (order.get(e["category"], 99), e.get("subcategory", ""), e.get("stable_key", "")))
    counters: collections.Counter = collections.Counter()
    for e in entries:
        cat = e["category"]
        counters[cat] += 1
        e["contract_id"] = f"{CATEGORY_PREFIX.get(cat, 'X')}-{counters[cat]:06d}"
        # deterministic stable hash of stable_key
        e["stable_hash"] = hashlib.sha1(e.get("stable_key", "").encode("utf-8")).hexdigest()[:12]

    # sort by category order then contract_id, and write jsonl
    entries.sort(key=lambda e: (order.get(e["category"], 99), e["contract_id"]))
    out_dir.mkdir(parents=True, exist_ok=True)

    def dump_jsonl(path: Path, rows: list[dict]) -> None:
        with path.open("w", encoding="utf-8") as fh:
            for r in rows:
                fh.write(json.dumps(r, ensure_ascii=False, sort_keys=True, separators=(",", ":")) + "\n")

    dump_jsonl(out_dir / "contracts.jsonl", entries)
    by_cat: dict[str, list[dict]] = {c: [] for c in CATEGORY_ORDER}
    for e in entries:
        by_cat.setdefault(e["category"], []).append(e)
    cat_filename = {"ui": "contracts_ui.jsonl", "menu": "contracts_menu.jsonl",
                    "strings": "contracts_strings.jsonl", "behavior": "contracts_behavior.jsonl"}
    for cat, rows in by_cat.items():
        dump_jsonl(out_dir / cat_filename.get(cat, f"contracts_{cat}.jsonl"), rows)

    # index.csv
    index_fields = [
        "contract_id", "category", "subcategory", "title", "source_file", "line",
        "flags", "subcategory_flags", "stable_hash",
    ]
    with (out_dir / "index.csv").open("w", encoding="utf-8", newline="") as fh:
        w = csv.DictWriter(fh, fieldnames=index_fields)
        w.writeheader()
        for e in entries:
            w.writerow({
                "contract_id": e["contract_id"],
                "category": e["category"],
                "subcategory": e["subcategory"],
                "title": e.get("title", ""),
                "source_file": e.get("source_file", ""),
                "line": e.get("line", 0),
                "flags": "|".join(e.get("flags", [])),
                "subcategory_flags": e.get("stable_key", ""),
                "stable_hash": e.get("stable_hash", ""),
            })

    # stats aggregation
    by_cat_sub: dict[str, dict[str, int]] = {}
    flag_counts: collections.Counter = collections.Counter()
    focus_counts: dict[str, collections.Counter] = collections.defaultdict(collections.Counter)
    for e in entries:
        c = e["category"]
        s = e.get("subcategory", "")
        by_cat_sub.setdefault(c, {}).setdefault(s, 0)
        by_cat_sub[c][s] += 1
        for f in e.get("flags", []):
            flag_counts[f] += 1
            if f.startswith("focus_") or f in ("back_to_top_candidate", "infinite_list_candidate"):
                focus_counts[f][c] += 1

    stats.update({
        "extractor": "tools/alignment/extract_contracts.py",
        "version": VERSION,
        "decoded_dir": decoded_label,
        "total_contracts": len(entries),
        "by_category": dict(counters),
        "by_category_subcategory": by_cat_sub,
        "flag_counts": dict(sorted(flag_counts.items())),
        "focus_counts_by_category": {k: dict(sorted(v.items())) for k, v in sorted(focus_counts.items())},
        "output_files": [
            "contracts.jsonl", "contracts_ui.jsonl", "contracts_menu.jsonl",
            "contracts_strings.jsonl", "contracts_behavior.jsonl",
            "index.csv", "INDEX.md", "FOCUS_PAGINATION_BACK.md", "stats.json",
        ],
    })
    with (out_dir / "stats.json").open("w", encoding="utf-8") as fh:
        json.dump(stats, fh, ensure_ascii=False, indent=2, sort_keys=True)
        fh.write("\n")

    write_index_md(out_dir, entries, stats)
    write_focus_md(out_dir, entries, stats)


def write_index_md(out_dir: Path, entries: list[dict], stats: dict) -> None:
    lines: list[str] = []
    lines.append("# 官方行为契约库索引\n")
    lines.append(f"- 抽取器：`{stats.get('extractor')}` v{stats.get('version')}")
    lines.append(f"- 官方资产根：`{stats.get('decoded_dir')}`")
    lines.append(f"- 契约总条目：**{stats.get('total_contracts', 0)}**")
    lines.append("- 机器可读：`contracts.jsonl`（全量）+ 分类别 `contracts_*.jsonl` + `index.csv`")
    lines.append("- 重点清单：`FOCUS_PAGINATION_BACK.md`（无限列表/分页/返回键/回顶）\n")
    lines.append("## 1. 类别统计\n")
    lines.append("| 类别 | 条目数 | 说明 |")
    lines.append("|---|---:|---|")
    cat_desc = {
        "ui": "layout 节点/摘要 + selector + anim/animator 资源",
        "menu": "menu_v2_default.json 页面/行/菜单项/行元数据",
        "strings": "values*/strings.xml 文案 + string-array",
        "behavior": "smali 行为钩子（按键/焦点/点击/滚动分页/返回/生命周期网络）+ 类级模式候选",
    }
    for c in CATEGORY_ORDER:
        lines.append(f"| `{c}` | {stats.get('by_category', {}).get(c, 0)} | {cat_desc.get(c, '')} |")
    lines.append("")
    lines.append("### 子类别明细\n")
    lines.append("| 类别 | 子类别 | 条目数 |")
    lines.append("|---|---|---:|")
    for c in CATEGORY_ORDER:
        for s, n in sorted(stats.get("by_category_subcategory", {}).get(c, {}).items(), key=lambda kv: (-kv[1], kv[0])):
            lines.append(f"| `{c}` | `{s}` | {n} |")
    lines.append("")
    lines.append("## 2. 关键标记（flags）统计\n")
    lines.append("| flag | 条目数 |")
    lines.append("|---|---:|")
    for f, n in sorted(stats.get("flag_counts", {}).items(), key=lambda kv: (-kv[1], kv[0])):
        lines.append(f"| `{f}` | {n} |")
    lines.append("")
    lines.append("## 3. 重点模式分类计数\n")
    lines.append("| flag | ui | menu | strings | behavior |")
    lines.append("|---|---:|---:|---:|---:|")
    fc = stats.get("focus_counts_by_category", {})
    all_flags = sorted(fc.keys())
    for f in all_flags:
        d = fc.get(f, {})
        lines.append(f"| `{f}` | {d.get('ui', 0)} | {d.get('menu', 0)} | {d.get('strings', 0)} | {d.get('behavior', 0)} |")
    lines.append("")
    lines.append("## 4. 契约 Schema（核心字段）\n")
    lines.append("所有条目共享 `contract_id` / `category` / `subcategory` / `stable_key` / `stable_hash` / `title` / `source_file` / `line` / `flags` / `confidence`。")
    lines.append("")
    lines.append("- `ui/layout_node`：`layout_ref, xpath, node_index, tag, id, id_name, text, text_ref, focusable, clickable, visibility, layout_width, layout_height, margins, padding, next_focus, background, src, style, state_list_animator, resolved_dimensions, resources_referenced, extra_attrs`")
    lines.append("- `ui/layout_summary`：`layout_ref, qualifier, node_count, id_count, ids, text_literals, string_refs, resource_refs, include_refs, tag_histogram, focusable_count, clickable_count, gone_count, next_focus_edges, owner_classes`")
    lines.append("- `ui/selector|animation|animator`：`resource_ref, qualifier, states/steps, root_tag`")
    lines.append("- `menu/menu_item`：`page, page_index, line_index, line_number, group, item_index, order_in_line, menu_type, name, extras, json_path`")
    lines.append("- `menu/menu_page`：`page, row_count, item_count, group_histogram, type_histogram, json_path`")
    lines.append("- `strings/string`：`name, value, qualifier, is_framework, placeholders, has_chinese`")
    lines.append("- `strings/string_array`：`name, array_type, items, qualifier`")
    lines.append("- `behavior/*`：`hook, class, method, kind, target, action, signals{strings,resources,keycode_const_ints}, flags, occurrences, evidence[{file,line,kind,snippet}]`")
    lines.append("- `behavior/pattern_candidate`：`kind=pattern_candidate`, `hook=pattern_back_to_top|pattern_infinite_list`, 组合类内多条证据 `evidence`\n")
    lines.append("## 5. 文件清单\n")
    for fn in [
        "contracts.jsonl", "contracts_ui.jsonl", "contracts_menu.jsonl",
        "contracts_strings.jsonl", "contracts_behavior.jsonl", "index.csv",
        "FOCUS_PAGINATION_BACK.md", "COVERAGE_MATRIX.md", "coverage.jsonl",
        "coverage.csv", "coverage_stats.json", "stats.json", "README.md",
    ]:
        lines.append(f"- `{fn}`")
    lines.append("")
    lines.append("## 6. 样例条目\n")
    shown: collections.Counter = collections.Counter()
    for e in entries:
        c = e["category"]
        s = e["subcategory"]
        if shown[(c, s)] >= 1:
            continue
        shown[(c, s)] += 1
        snippet = json.dumps(e, ensure_ascii=False, sort_keys=True)[:420]
        lines.append(f"- **{e['contract_id']}** (`{c}/{s}`): `{snippet}`")
    lines.append("")
    (out_dir / "INDEX.md").write_text("\n".join(lines) + "\n", encoding="utf-8")


def write_focus_md(out_dir: Path, entries: list[dict], stats: dict) -> None:
    focus_flags = ["focus_infinite_list", "infinite_list_candidate", "focus_back_key", "back_to_top_candidate", "pattern_candidate", "focus_user_example_keyword"]
    lines: list[str] = []
    lines.append("# 重点自动标记：无限列表/分页 & 返回键/回顶\n")
    lines.append("该文件由 `extract_contracts.py` 自动生成，所有条目均带官方资产证据位置（文件:行）。"
                 "`pattern_candidate` / `back_to_top_candidate` 是静态证据组合出的**候选模式**，不是运行期证明。\n")
    lines.append("## 1. 标记数量\n")
    lines.append("| flag | 条目数 |")
    lines.append("|---|---:|")
    for f in focus_flags:
        lines.append(f"| `{f}` | {stats.get('flag_counts', {}).get(f, 0)} |")
    lines.append("")
    for flag, heading in [
        ("pattern_candidate", "2. 类级模式候选（pattern_candidate）"),
        ("back_to_top_candidate", "3. 返回键/回顶候选（back_to_top_candidate）"),
        ("focus_infinite_list", "4. 无限列表/分页相关行为（focus_infinite_list）"),
        ("focus_back_key", "5. 返回键/回顶相关行为（focus_back_key）"),
        ("focus_user_example_keyword", "6. 文案/菜单/节点中的用户示例关键词（focus_user_example_keyword）"),
    ]:
        rows = [e for e in entries if flag in e.get("flags", [])]
        lines.append(f"## {heading}\n")
        lines.append(f"共 **{len(rows)}** 条。\n")
        # show composite/pattern first then up to 40 representative
        rows_sorted = sorted(rows, key=lambda e: (0 if e.get("subcategory") == "pattern_candidate" else 1, e.get("category", ""), e.get("stable_key", "")))
        limit = 80 if flag in ("pattern_candidate", "back_to_top_candidate") else 40
        for e in rows_sorted[:limit]:
            src = f"{e.get('source_file','')}:{e.get('line',0)}"
            if e["category"] == "behavior":
                ev = e.get("evidence", [])
                ev_str = "; ".join(f"{x['file']}:{x['line']}({x.get('kind','')})" for x in ev[:6])
                lines.append(f"- `{e['contract_id']}` [{e['subcategory']}] `{e.get('hook')}` @ `{e.get('class')}` — {e.get('action','')}；证据：{ev_str}")
            else:
                lines.append(f"- `{e['contract_id']}` [{e['category']}/{e['subcategory']}] {e.get('title','')}（`{src}`）")
        if len(rows_sorted) > limit:
            lines.append(f"- ……其余 {len(rows_sorted)-limit} 条见 `contracts.jsonl`（按 flag 过滤）。")
        lines.append("")
    # Special concrete evidence appendix for known key classes if found
    lines.append("## 7. 自动抽取到的关键类证据摘录\n")
    key_classes = [
        "com.xiaodianshi.tv.yst.ui.main.MainActivity",
        "com.xiaodianshi.tv.yst.ui.main.MainFragment",
        "com.xiaodianshi.tv.yst.ui.main.content.MainRecommendFragment",
        "com.xiaodianshi.tv.yst.ui.main.content.dynamicview.LoadMoreHelper",
    ]
    for kc in key_classes:
        rows = [e for e in entries if e["category"] == "behavior" and e.get("class") == kc]
        lines.append(f"### `{kc}`（{len(rows)} 条行为契约）\n")
        for e in rows[:25]:
            ev = "; ".join(f"{x['file']}:{x['line']}" for x in e.get("evidence", [])[:5])
            first_snippet = ""
            evs = e.get("evidence") or []
            if evs:
                first_snippet = evs[0].get("snippet", "")[:180]
            lines.append(f"- `{e['contract_id']}` `{e.get('hook')}` @ `{e.get('method')}` [{e.get('kind')}] flags={','.join(e.get('flags', []))}；{ev}"
                         + (f"；例：`{first_snippet}`" if first_snippet else ""))
        lines.append("")
    (out_dir / "FOCUS_PAGINATION_BACK.md").write_text("\n".join(lines) + "\n", encoding="utf-8")


def main() -> int:
    ap = argparse.ArgumentParser(description="Extract official behavior contracts from decoded APK")
    ap.add_argument("--decoded", default="/home/csy/Downloads/tv-bili/ibili-spec/decoded",
                    help="官方反编译资产目录 (decoded)")
    ap.add_argument("--out", default="docs/alignment", help="输出目录")
    ap.add_argument("--quiet", action="store_true")
    args = ap.parse_args()
    decoded = Path(args.decoded).resolve()
    out_dir = Path(args.out)
    if not decoded.exists():
        print(f"decoded dir not found: {decoded}", file=sys.stderr)
        return 2
    verbose = not args.quiet
    stats: dict = {}
    all_entries: list[dict] = []

    if verbose:
        print(f"[extract] decoded={decoded}", file=sys.stderr)
    dimens = parse_dimens(decoded)
    if verbose:
        print("[extract] parsing layouts / selectors / animators ...", file=sys.stderr)
    ui_entries = parse_layouts(decoded, dimens, stats)
    ui_res_entries = parse_ui_resources(decoded)
    all_entries.extend(ui_entries)
    all_entries.extend(ui_res_entries)
    stats["selectors"] = sum(1 for e in ui_res_entries if e["subcategory"] == "selector")
    stats["animators"] = sum(1 for e in ui_res_entries if e["subcategory"] == "animator")
    stats["animations"] = sum(1 for e in ui_res_entries if e["subcategory"] == "animation")

    if verbose:
        print("[extract] parsing menu_v2_default.json ...", file=sys.stderr)
    menu_entries, menu_stats = parse_menu(decoded)
    all_entries.extend(menu_entries)
    stats.update(menu_stats)

    if verbose:
        print("[extract] parsing strings ...", file=sys.stderr)
    string_entries, string_stats = parse_strings(decoded)
    all_entries.extend(string_entries)
    stats.update(string_stats)

    if verbose:
        print("[extract] scanning smali behavior hooks ...", file=sys.stderr)
    behavior_records, layout_owner_map = scan_smali(decoded, stats, verbose=verbose)
    behavior_entries = list(behavior_records.values())
    all_entries.extend(behavior_entries)

    # apply inferred owner classes to layout summaries
    for e in ui_entries:
        if e["subcategory"] == "layout_summary":
            hex_id = e.get("layout_hex") or ""
            owners = sorted(layout_owner_map.get(hex_id, []))
            e["owner_classes"] = owners

    stats["layout_owner_mapping_size"] = len(layout_owner_map)
    stats["layout_summaries_with_owner"] = sum(
        1 for e in ui_entries if e["subcategory"] == "layout_summary" and e.get("owner_classes")
    )

    finalize(all_entries, out_dir, stats, str(decoded))
    if verbose:
        print(f"[extract] wrote {len(all_entries)} contracts to {out_dir}", file=sys.stderr)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
