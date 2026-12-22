#!/usr/bin/env python3
"""state.py — 状态采集与签名（View Hierarchy + uiautomator XML 双通道）。

设计要点（tcl_m7642 / bilibili-tv 实测）：
  * `dumpsys activity top` 的 View Hierarchy 给出 class / flags / resource-id /
    相对 bounds / 焦点标记（第二组 flags 的第 2 个字符 F）与选中标记（第 3 个字符 S），
    且在播放器/直播期间仍可用（uiautomator 对 ExoPlayer Surface 结构性失明/可能不 idle）。
  * View Hierarchy 不含文本、也不包含 Dialog 独立窗口；非播放页用 uiautomator dump
    补齐文本/焦点/scrollable/弹窗节点（ExitConfirmDialog 只在 uiautomator 里可见）。
  * 坐标：View Hierarchy 的 bounds 相对父视图；ScaledLayout 子树的子视图坐标处于
    设计画布（1024x576），需按 ScaledLayout 实际屏幕宽度换算（1920/1024=1.875）。
  * 状态签名对易变文本脱敏（tv_time 时钟等），对焦点/可见文本/交互节点/滚动位置
    求哈希，用于状态图去重。
"""
from __future__ import annotations

import hashlib
import json
import re
import xml.etree.ElementTree as ET
from dataclasses import dataclass, field
from datetime import datetime
from typing import Any, Dict, Iterable, List, Optional, Sequence, Tuple

PACKAGE = "com.wintersold1er.bilitv"
DESIGN_W = 1024
DESIGN_H = 576

# 易变文本：只按 resource-id 脱敏，避免误伤视频时长（如 07:36）等稳定文本。
MASKED_TEXT_IDS = {"tv_time", "exo_position", "exo_duration"}

EXIT_DIALOG_IDS = {
    "exit_dialog_root",
    "exit_dialog_panel",
    "exit_title",
    "exit_confirm",
    "exit_cancel",
}
EXIT_DIALOG_TEXT_MARKERS = ("确定退出云视听小电视",)

# 计算 focus 节点可读 label 时优先采用的子节点 id（uiautomator 中父容器 text 为空）。
PREFERRED_LABEL_IDS = (
    "tv_title",
    "tab_title",
    "bubble_text",
    "tv_region_title",
    "tv_group_name",
    "tv_channel_name",
    "tv_name",
    "tv_title_big",
    "title_big",
    "state_text",
)

ACT_RE = re.compile(
    r"^\s*ACTIVITY\s+(?P<comp>\S+)\s+(?P<hash>[0-9a-f]+)\s+pid=(?P<pid>\S*)"
)
VIEW_RE = re.compile(
    r"^(?P<indent>[ \t]*)(?P<cls>[A-Za-z_$][\w.$]*)\{"
    r"(?P<vhash>[0-9a-f]+)\s+"
    r"(?P<flags>\S+)\s+"
    r"(?P<flags2>\S+)\s+"
    r"(?P<x1>-?\d+),(?P<y1>-?\d+)-(?P<x2>-?\d+),(?P<y2>-?\d+)"
    r"(?P<tail>.*)$"
)
ID_RE = re.compile(r"#(?:[0-9a-f]+)\s+([^\s}]+)")
BOUNDS_RE = re.compile(r"\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]")
WINDOW_FOCUS_RE = re.compile(
    r"mCurrentFocus=Window\{[0-9a-f]+\s+u\d+\s+([^}\s]+)\}"
)
WINDOW_FOCUSED_APP_RE = re.compile(
    r"mFocusedApp=(?:AppWindowToken\{[^}]*token=)?Token\{[0-9a-f]+\s+"
    r"ActivityRecord\{[0-9a-f]+\s+u\d+\s+([^}\s]+)"
)
RESUMED_RE = re.compile(
    r"mResumedActivity:\s*ActivityRecord\{[0-9a-f]+\s+u\d+\s+([^}\s]+)"
)
COMPONENT_RE = re.compile(r"^(?P<pkg>[A-Za-z0-9_.]+)/(?P<act>\S+)$")


def short_rid(raw: str) -> str:
    """把 `com.pkg:id/row_card_root` 归一为 `row_card_root`，android 系统 id 保留前缀。"""
    raw = (raw or "").strip()
    if not raw:
        return ""
    if ":id/" in raw:
        prefix, name = raw.split(":id/", 1)
        if prefix == "android":
            return "android:" + name
        return name
    return raw


def simple_cls(cls: str) -> str:
    return (cls or "").rsplit(".", 1)[-1]


def norm_text(text: str) -> str:
    return re.sub(r"\s+", " ", (text or "").strip())


def round_bounds(b: Sequence[float]) -> List[int]:
    return [int(round(float(v))) for v in b]


def parse_component(comp: str) -> Tuple[str, str, str]:
    """返回 (component, package, simple_activity)。"""
    comp = (comp or "").strip()
    if not comp:
        return "", "", ""
    m = COMPONENT_RE.match(comp)
    if m:
        pkg, act = m.group("pkg"), m.group("act")
    else:
        pkg, act = "", comp
    if act.startswith("."):
        full_act = (pkg + act) if pkg else act
    else:
        full_act = act
    simple = full_act.rsplit(".", 1)[-1] if full_act else ""
    return comp, pkg, simple


@dataclass
class HierarchySection:
    component: str
    package: str
    activity: str
    resumed: bool
    nodes: List[Dict[str, Any]] = field(default_factory=list)
    has_hierarchy: bool = False
    raw_lines: List[str] = field(default_factory=list)


def _parse_flags(flags: str, flags2: str) -> Dict[str, bool]:
    """View Hierarchy 两组 flags 解析（AOSP View.toString 形态）。

    第一组：V/I/G 可见性 + F focusable + E enabled + C clickable；
    第二组：第 2 位 F = focused，第 3 位 S = selected。
    """
    flags = flags or ""
    flags2 = flags2 or ""
    return {
        "visible": bool(flags) and flags[0] == "V",
        "focusable": len(flags) > 1 and flags[1] == "F",
        "enabled": len(flags) > 2 and flags[2] == "E",
        "clickable": len(flags) > 6 and flags[6] == "C",
        "focused": len(flags2) > 1 and flags2[1] == "F",
        "selected": len(flags2) > 2 and flags2[2] == "S",
    }


def _parse_hierarchy_lines(lines: Sequence[str]) -> List[Dict[str, Any]]:
    """解析单个 Activity section 里的 View Hierarchy 行（按缩进建树并换算绝对坐标）。"""
    start = None
    for i, line in enumerate(lines):
        if line.strip() == "View Hierarchy:":
            start = i + 1
            break
    if start is None:
        return []

    nodes: List[Dict[str, Any]] = []
    stack: List[Dict[str, Any]] = []
    for raw_line in lines[start:]:
        if not raw_line.strip():
            continue
        m = VIEW_RE.match(raw_line)
        if not m:
            if nodes:
                break
            # DecorView@xxxx[Activity] 根行不匹配 VIEW_RE，跳过继续
            continue
        indent = len(m.group("indent"))
        while stack and stack[-1]["indent"] >= indent:
            stack.pop()
        parent = stack[-1] if stack else None
        transform = parent["child_transform"] if parent else (0.0, 0.0, 1.0, 1.0)
        ox, oy, sx, sy = transform
        x1, y1, x2, y2 = (int(m.group(k)) for k in ("x1", "y1", "x2", "y2"))
        ax1 = ox + x1 * sx
        ay1 = oy + y1 * sy
        ax2 = ox + x2 * sx
        ay2 = oy + y2 * sy
        abs_bounds = (ax1, ay1, ax2, ay2)
        cls = m.group("cls")
        flags = _parse_flags(m.group("flags"), m.group("flags2"))
        rid_match = ID_RE.search(m.group("tail") or "")
        rid = short_rid(rid_match.group(1)) if rid_match else ""
        own_vis = flags["visible"]
        parent_eff_vis = parent["eff_vis"] if parent else True
        eff_vis = own_vis and parent_eff_vis
        abs_w = max(0.0, ax2 - ax1)
        abs_h = max(0.0, ay2 - ay1)
        if cls.endswith("ScaledLayout") and abs_w > 0 and abs_h > 0:
            # 子视图处于设计画布坐标（1024x576），ScaledLayout 以节点自身屏幕宽高缩放。
            child_transform = (
                ax1,
                ay1,
                abs_w / float(DESIGN_W),
                abs_h / float(DESIGN_H),
            )
        else:
            child_transform = (ax1, ay1, sx, sy)
        node = {
            "indent": indent,
            "depth": len(stack),
            "cls": cls,
            "cls_simple": simple_cls(cls),
            "rid": rid,
            "vis_flag": m.group("flags"),
            "state_flag": m.group("flags2"),
            "vis": own_vis,
            "eff_vis": eff_vis,
            "focusable": flags["focusable"],
            "clickable": flags["clickable"],
            "enabled": flags["enabled"],
            "focused": flags["focused"],
            "selected": flags["selected"],
            "rel_bounds": (x1, y1, x2, y2),
            "abs_bounds": abs_bounds,
            "nonzero": abs_w > 0 and abs_h > 0,
            "scrollable": any(
                k in cls
                for k in (
                    "RecyclerView",
                    "ScrollView",
                    "HorizontalScrollView",
                    "ListView",
                    "GridView",
                    "WrapperVerticalGridView",
                    "HorizontalGridView",
                )
            ),
            "child_transform": child_transform,
        }
        nodes.append(node)
        stack.append(node)
    return nodes


def parse_activity_top(top_text: str) -> List[HierarchySection]:
    """解析 dumpsys activity top，返回各 ACTIVITY section 的结构化结果。"""
    lines = (top_text or "").replace("\r", "").splitlines()
    starts = [i for i, line in enumerate(lines) if ACT_RE.match(line)]
    sections: List[HierarchySection] = []
    for si, start in enumerate(starts):
        end = starts[si + 1] if si + 1 < len(starts) else len(lines)
        chunk = lines[start:end]
        m = ACT_RE.match(chunk[0])
        comp = m.group("comp") if m else ""
        comp, pkg, act = parse_component(comp)
        resumed = any(re.search(r"\bmResumed=true\b", ln) for ln in chunk[:80])
        has_h = any(ln.strip() == "View Hierarchy:" for ln in chunk)
        nodes = _parse_hierarchy_lines(chunk) if has_h else []
        sections.append(
            HierarchySection(
                component=comp,
                package=pkg,
                activity=act,
                resumed=resumed,
                nodes=nodes,
                has_hierarchy=has_h,
                raw_lines=chunk,
            )
        )
    return sections


def pick_target_section(
    sections: Sequence[HierarchySection], package: str = PACKAGE
) -> Optional[HierarchySection]:
    candidates = [s for s in sections if s.package == package]
    if not candidates:
        return None
    for s in candidates:
        if s.resumed:
            return s
    return candidates[-1]


def section_to_raw_text(section: Optional[HierarchySection]) -> str:
    if section is None:
        return ""
    return "\n".join(section.raw_lines)


def parse_ui_xml(xml_text: Optional[str]) -> Optional[List[Dict[str, Any]]]:
    """解析 uiautomator dump XML，返回按文档顺序的节点列表；不可解析返回 None。"""
    if not xml_text:
        return None
    text = xml_text.replace("\r", "")
    idx = text.find("<?xml")
    if idx < 0:
        idx = text.find("<hierarchy")
    if idx < 0:
        return None
    payload = text[idx:]
    end = payload.find("</hierarchy>")
    if end >= 0:
        payload = payload[: end + len("</hierarchy>")]
    try:
        root = ET.fromstring(payload)
    except ET.ParseError:
        return None

    nodes: List[Dict[str, Any]] = []

    def visit(elem: ET.Element, parent_idx: Optional[int], depth: int) -> None:
        if elem.tag != "node":
            for child in list(elem):
                visit(child, parent_idx, depth)
            return
        idx = len(nodes)
        raw_id = elem.get("resource-id") or ""
        text_val = norm_text_keep(elem.get("text") or "")
        desc_val = norm_text_keep(elem.get("content-desc") or "")
        b = BOUNDS_RE.match(elem.get("bounds") or "")
        bounds = tuple(int(b.group(i)) for i in range(1, 5)) if b else (0, 0, 0, 0)
        node = {
            "idx": idx,
            "parent": parent_idx,
            "depth": depth,
            "rid": short_rid(raw_id),
            "raw_rid": raw_id,
            "cls": simple_cls(elem.get("class") or ""),
            "text": text_val,
            "desc": desc_val,
            "bounds": bounds,
            "focusable": elem.get("focusable") == "true",
            "clickable": elem.get("clickable") == "true",
            "focused": elem.get("focused") == "true",
            "scrollable": elem.get("scrollable") == "true",
            "selected": elem.get("selected") == "true",
            "enabled": elem.get("enabled", "true") == "true",
            "children": [],
            "label": "",
        }
        nodes.append(node)
        if parent_idx is not None:
            nodes[parent_idx]["children"].append(idx)
        for child in list(elem):
            visit(child, idx, depth + 1)

    for child in list(root):
        visit(child, None, 0)
    if not nodes:
        return None
    _compute_labels(nodes)
    return nodes


def norm_text_keep(text: str) -> str:
    """只压缩空白，不脱敏（脱敏在建 snapshot 时按 id 处理）。"""
    return norm_text(text)


def _compute_labels(nodes: List[Dict[str, Any]]) -> None:
    """自底向上为每个节点计算可读 label（自身 text/desc 优先，其次子节点最佳文本）。"""
    for node in reversed(nodes):
        # 递归聚合后代：优先 id 文本（tv_title 等），其次普通文本；旁支图片 desc 不作首选。
        pref: List[str] = []
        plain: List[str] = []
        if node["text"]:
            if node["rid"] in PREFERRED_LABEL_IDS:
                pref.append(node["text"])
            else:
                plain.append(node["text"])
        for cidx in node["children"]:
            child = nodes[cidx]
            for t in child.get("_pref", []):
                if t not in pref:
                    pref.append(t)
            for t in child.get("_plain", []):
                if t not in plain:
                    plain.append(t)
        node["_pref"] = pref
        node["_plain"] = plain
        own = node["text"] or node["desc"]
        if own:
            node["label"] = own[:160]
            continue
        if pref:
            node["label"] = " · ".join(pref[:2])[:160]
        elif plain:
            node["label"] = " · ".join(plain[:2])[:160]
        else:
            # 回退：取第一个后代 desc（例如 region_tab -> iv_region_icon desc 分区管理）
            fallback = ""
            stack = list(node["children"])
            while stack and not fallback:
                ci = stack.pop(0)
                c = nodes[ci]
                if c["desc"]:
                    fallback = c["desc"]
                    break
                stack.extend(c["children"])
            node["label"] = fallback[:160]


def masked_text(rid: str, text: str) -> str:
    if not text:
        return ""
    if rid in MASKED_TEXT_IDS:
        return "<" + rid + ">"
    return text


def extract_focus_from_window(window_text: str) -> Dict[str, str]:
    focus_comp = ""
    focused_app = ""
    m = WINDOW_FOCUS_RE.search(window_text or "")
    if m:
        focus_comp = m.group(1)
    m2 = WINDOW_FOCUSED_APP_RE.search(window_text or "")
    if m2:
        focused_app = m2.group(1)
    return {"window_component": focus_comp, "focused_app_component": focused_app}


def extract_resumed_component(activities_text: str) -> str:
    m = RESUMED_RE.search(activities_text or "")
    return m.group(1) if m else ""


def build_snapshot(
    *,
    top_text: str,
    window_text: str,
    activities_text: str,
    ui_xml: Optional[str],
    ts: Optional[str] = None,
    package: str = PACKAGE,
) -> Dict[str, Any]:
    """把一次采集的原始输出归一为状态快照（含哈希签名）。"""
    ts = ts or datetime.now().astimezone().isoformat(timespec="milliseconds")
    sections = parse_activity_top(top_text)
    target = pick_target_section(sections, package)
    win = extract_focus_from_window(window_text)
    resumed_comp = extract_resumed_component(activities_text)

    ui_nodes = parse_ui_xml(ui_xml)
    channel = "ui+hier" if ui_nodes is not None else "hier"
    ui_ok = ui_nodes is not None

    # 前台判定：mResumedActivity 优先；否则 View Hierarchy 的 resumed section；
    # 否则 mCurrentFocus 窗口组件。
    if resumed_comp:
        fg_comp, fg_pkg, fg_act = parse_component(resumed_comp)
    elif target is not None:
        fg_comp, fg_pkg, fg_act = target.component, target.package, target.activity
    elif win["window_component"]:
        fg_comp, fg_pkg, fg_act = parse_component(win["window_component"])
    else:
        fg_comp, fg_pkg, fg_act = "", "", ""

    # View Hierarchy 中的 resumed section 优先作为 activity/package（app 自己的视图树）；
    # 如果 mResumedActivity 是别的包（例如 app 退出到桌面），fg_* 如实为外部包。
    hierarchy_pkg = target.package if target else ""
    hierarchy_act = target.activity if target else ""

    dialog = "none"
    focus: Optional[Dict[str, Any]] = None
    texts: List[Dict[str, Any]] = []
    interactives: List[Dict[str, Any]] = []
    scrollables: List[Dict[str, Any]] = []
    focusable_nodes: List[Dict[str, Any]] = []
    visible_ids: List[str] = []

    if ui_nodes is not None:
        # 弹窗检测（ExitConfirmDialog 是独立窗口，不在 dumpsys activity top 里）。
        for n in ui_nodes:
            if n["rid"] in EXIT_DIALOG_IDS:
                dialog = "exit"
                break
            if n["text"] and any(mk in n["text"] for mk in EXIT_DIALOG_TEXT_MARKERS):
                dialog = "exit"
                break
        focused_nodes = [n for n in ui_nodes if n["focused"]]
        fnode = focused_nodes[0] if focused_nodes else None
        if fnode is not None:
            focus = {
                "rid": fnode["rid"],
                "cls": fnode["cls"],
                "label": fnode["label"],
                "text": masked_text(fnode["rid"], fnode["text"]),
                "desc": fnode["desc"],
                "bounds": list(fnode["bounds"]),
                "selected": fnode["selected"],
                "focusable": fnode["focusable"],
                "clickable": fnode["clickable"],
                "source": "ui",
                "multi_focused_count": len(focused_nodes),
            }
        for n in ui_nodes:
            if n["bounds"][2] <= n["bounds"][0] or n["bounds"][3] <= n["bounds"][1]:
                continue
            if n["rid"]:
                visible_ids.append(n["rid"])
            val = n["text"] or n["desc"]
            if val:
                if n["rid"] in MASKED_TEXT_IDS:
                    shown = "<" + n["rid"] + ">"
                elif n["text"]:
                    shown = n["text"]
                else:
                    shown = "[desc]" + n["desc"]
                texts.append(
                    {
                        "rid": n["rid"],
                        "text": shown,
                        "bounds": list(n["bounds"]),
                        "selected": n["selected"],
                    }
                )
            if n["focusable"] or n["clickable"] or n["scrollable"]:
                interactives.append(
                    {
                        "rid": n["rid"],
                        "cls": n["cls"],
                        "bounds": list(n["bounds"]),
                        "flags": "".join(
                            ch
                            for ch, on in (
                                ("F", n["focusable"]),
                                ("C", n["clickable"]),
                                ("S", n["scrollable"]),
                                ("E", n["selected"]),
                                ("O", n["focused"]),
                            )
                            if on
                        ),
                        "label": n["label"] if (n["focusable"] or n["clickable"]) else "",
                    }
                )
            if n["scrollable"]:
                scrollables.append(
                    {
                        "rid": n["rid"],
                        "cls": n["cls"],
                        "bounds": list(n["bounds"]),
                    }
                )
            if n["focusable"]:
                focusable_nodes.append(
                    {
                        "rid": n["rid"],
                        "cls": n["cls"],
                        "label": n["label"][:120],
                        "bounds": list(n["bounds"]),
                        "clickable": n["clickable"],
                        "selected": n["selected"],
                        "source": "ui",
                    }
                )
    else:
        # hierarchy-only（播放器/直播或 uiautomator 失明回退）：无文本、无弹窗窗口信息。
        if target is not None:
            for n in target.nodes:
                if not n["eff_vis"] or not n["nonzero"]:
                    continue
                if n["rid"]:
                    visible_ids.append(n["rid"])
                b = round_bounds(n["abs_bounds"])
                if n["focused"] and focus is None:
                    focus = {
                        "rid": n["rid"],
                        "cls": n["cls_simple"],
                        "label": n["rid"] or n["cls_simple"],
                        "text": "",
                        "desc": "",
                        "bounds": b,
                        "selected": n["selected"],
                        "focusable": n["focusable"],
                        "clickable": n["clickable"],
                        "source": "hierarchy",
                    }
                if n["rid"] or n["focusable"] or n["clickable"] or n["scrollable"]:
                    interactives.append(
                        {
                            "rid": n["rid"],
                            "cls": n["cls_simple"],
                            "bounds": b,
                            "flags": "".join(
                                ch
                                for ch, on in (
                                    ("F", n["focusable"]),
                                    ("C", n["clickable"]),
                                    ("S", n["scrollable"]),
                                    ("E", n["selected"]),
                                    ("O", n["focused"]),
                                )
                                if on
                            ),
                            "label": "",
                        }
                    )
                if n["scrollable"]:
                    scrollables.append(
                        {"rid": n["rid"], "cls": n["cls_simple"], "bounds": b}
                    )
                if n["focusable"]:
                    focusable_nodes.append(
                        {
                            "rid": n["rid"],
                            "cls": n["cls_simple"],
                            "label": n["rid"],
                            "bounds": b,
                            "clickable": n["clickable"],
                            "selected": n["selected"],
                            "source": "hierarchy",
                        }
                    )
        if dialog == "none" and ui_nodes is None:
            # hierarchy 通道看不到 Dialog 窗口：标记 unknown（安全策略据此禁止 CENTER）。
            dialog = "unknown"

    fg_pkg = fg_pkg or hierarchy_pkg
    if not fg_act and hierarchy_act:
        fg_act = hierarchy_act
        fg_pkg = hierarchy_pkg

    state: Dict[str, Any] = {
        "ts": ts,
        "activity": fg_act,
        "activity_component": fg_comp,
        "package": fg_pkg,
        "hierarchy_activity": hierarchy_act,
        "hierarchy_package": hierarchy_pkg,
        "resumed_component": resumed_comp,
        "window_component": win["window_component"],
        "focused_app_component": win["focused_app_component"],
        "dialog": dialog,
        "focus": focus,
        "texts": texts,
        "interactives": interactives,
        "scrollables": scrollables,
        "focusable_nodes": focusable_nodes,
        "visible_ids": sorted(set(visible_ids)),
        "channel": channel,
        "ui_ok": ui_ok,
        "counts": {
            "ui_nodes": len(ui_nodes) if ui_nodes is not None else 0,
            "hier_nodes": len(target.nodes) if target is not None else 0,
            "texts": len(texts),
            "focusable_nodes": len(focusable_nodes),
        },
        "hierarchy_sha": hashlib.sha1(
            (section_to_raw_text(target)).encode("utf-8", "replace")
        ).hexdigest()[:12],
    }
    basis = _signature_basis(state)
    sig = hashlib.sha1(
        json.dumps(basis, sort_keys=True, ensure_ascii=False).encode("utf-8")
    ).hexdigest()[:16]
    state["sig"] = sig
    state["sig_basis"] = basis
    return state


def _signature_basis(state: Dict[str, Any]) -> Dict[str, Any]:
    """构造状态签名输入（跨采集稳定，反映焦点/文本/交互节点/滚动位置/弹窗）。"""
    f = state.get("focus") or {}
    focus_basis = None
    if f:
        focus_basis = {
            "rid": f.get("rid", ""),
            "cls": f.get("cls", ""),
            "label": f.get("label", ""),
            "bounds": round_bounds(f.get("bounds", [0, 0, 0, 0])),
            "selected": bool(f.get("selected")),
            "source": f.get("source", ""),
        }
    basis: Dict[str, Any] = {
        "activity": state.get("activity_component") or state.get("activity") or "",
        "package": state.get("package") or "",
        "dialog": state.get("dialog") or "none",
        "channel": state.get("channel"),
        "focus": focus_basis,
        "texts": [
            [t.get("rid", ""), t.get("text", ""), list(t.get("bounds", []))]
            for t in state.get("texts", [])
        ],
        "interactives": [
            [
                x.get("rid", ""),
                x.get("cls", ""),
                list(x.get("bounds", [])),
                x.get("flags", ""),
            ]
            for x in state.get("interactives", [])
        ],
        "scrollables": [
            [s.get("rid", ""), s.get("cls", ""), list(s.get("bounds", []))]
            for s in state.get("scrollables", [])
        ],
        "visible_ids": sorted(set(state.get("visible_ids", []) or [])),
    }
    return basis


# ---------------------------------------------------------------------------
# 状态查询辅助
# ---------------------------------------------------------------------------


def focus_rid(state: Dict[str, Any]) -> str:
    return ((state or {}).get("focus") or {}).get("rid", "")


def focus_label(state: Dict[str, Any]) -> str:
    return ((state or {}).get("focus") or {}).get("label", "")


def focus_bounds(state: Dict[str, Any]) -> Optional[List[int]]:
    f = (state or {}).get("focus") or {}
    b = f.get("bounds")
    return list(b) if b else None


def focus_center(state: Dict[str, Any]) -> Optional[Tuple[float, float]]:
    b = focus_bounds(state)
    if not b:
        return None
    return ((b[0] + b[2]) / 2.0, (b[1] + b[3]) / 2.0)


def state_has_id(state: Dict[str, Any], rid: str) -> bool:
    if rid in (state.get("visible_ids") or []):
        return True
    for n in state.get("interactives", []) or []:
        if n.get("rid") == rid:
            return True
    for n in state.get("texts", []) or []:
        if n.get("rid") == rid:
            return True
    if state.get("focus") and state["focus"].get("rid") == rid:
        return True
    return False


def visible_text_values(state: Dict[str, Any]) -> List[str]:
    out = []
    for t in state.get("texts", []) or []:
        v = t.get("text", "")
        if v and not v.startswith("<"):
            out.append(v)
    return out


def find_focusable(
    state: Dict[str, Any],
    *,
    rid: Optional[str] = None,
    label_contains: Optional[str] = None,
    clickable: Optional[bool] = None,
) -> Optional[Dict[str, Any]]:
    for n in state.get("focusable_nodes", []) or []:
        if rid is not None and n.get("rid") != rid:
            continue
        if label_contains is not None and label_contains not in (n.get("label") or ""):
            continue
        if clickable is not None and bool(n.get("clickable")) != clickable:
            continue
        return n
    return None


def is_app_package(pkg: str, package: str = PACKAGE) -> bool:
    return bool(pkg) and (pkg == package)


def state_summary(state: Dict[str, Any]) -> Dict[str, Any]:
    f = state.get("focus") or {}
    return {
        "activity": state.get("activity", ""),
        "package": state.get("package", ""),
        "dialog": state.get("dialog", "none"),
        "channel": state.get("channel", ""),
        "ui_ok": state.get("ui_ok", False),
        "focus": {
            "rid": f.get("rid", ""),
            "cls": f.get("cls", ""),
            "label": f.get("label", ""),
            "bounds": f.get("bounds", []),
            "source": f.get("source", ""),
            "selected": f.get("selected", False),
        }
        if f
        else None,
        "texts": [t.get("text", "") for t in state.get("texts", [])][:20],
        "counts": state.get("counts", {}),
    }


def state_for_file(state: Dict[str, Any]) -> Dict[str, Any]:
    """落盘用：去掉体积较大的 sig_basis（追踪时可重算），保留完整归一化信息。"""
    out = {k: v for k, v in state.items() if k != "sig_basis"}
    return out
