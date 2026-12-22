#!/usr/bin/env python3
"""selftest.py — 离线自测：真实解析器夹具 + 假设备状态机 + 策略/预算/异常/报告断言。"""
from __future__ import annotations

import json
import os
import shutil
import tempfile
from pathlib import Path
from typing import Any, Dict, List, Optional, Tuple

from . import state as S
from .device import TARGET_PACKAGE
from .engine import Budget, BudgetExceeded, Explorer, Policy
from . import scenarios as SC
from .report import generate_reports

PASS = 0
FAIL = 0
FAILURES: List[str] = []


def check(name: str, cond: bool, detail: str = "") -> None:
    global PASS, FAIL
    if cond:
        PASS += 1
        print("  ok   %s" % name)
    else:
        FAIL += 1
        FAILURES.append("%s: %s" % (name, detail))
        print("  FAIL %s %s" % (name, detail))


def approx_bounds(actual, expected, tol=1) -> bool:
    if len(actual) != 4 or len(expected) != 4:
        return False
    return all(abs(int(actual[i]) - int(expected[i])) <= tol for i in range(4))


# ---------------------------------------------------------------------------
# 真实通道格式夹具（View Hierarchy + uiautomator XML）
# ---------------------------------------------------------------------------

TOP_FIXTURE = """TASK com.tcl.cyberui id=4002 userId=0
  ACTIVITY com.tcl.cyberui/.MainActivity ced0bdf pid=24322
    Local Activity 1eb6ec4 State:
      mResumed=false mStopped=true mToSleep=false mFinished=false
    View Hierarchy:
      DecorView@e6e547b[MainActivity]
        android.widget.FrameLayout{d22b7ac V.E...... ........ 0,0-1920,1080}

TASK com.wintersold1er.bilitv id=4374 userId=0
  ACTIVITY com.wintersold1er.bilitv/.MainActivity 1b69e2a pid=32100
    Local Activity 15e9edc State:
      mResumed=true mStopped=false mToSleep=false mFinished=false
    View Hierarchy:
      DecorView@ac17f56[MainActivity]
        com.wintersold1er.bilitv.ScaledLayout{85457ad V.E...... ........ 0,0-1920,1080}
          android.widget.FrameLayout{43f0cc4 V.E...... ........ 0,0-1024,576 #7f0b025a app:id/root}
            android.widget.FrameLayout{ad6c721 V.E...... ........ 0,0-1024,576 #7f0b00bf app:id/content_root}
              com.wintersold1er.bilitv.FeedPage{bb39bd7 V.E...... ........ 0,112-1024,576}
                androidx.recyclerview.widget.RecyclerView{e9f9d07 V.ED..... ........ 0,0-1024,464 #3}
                  android.widget.LinearLayout{3fa54d9 VFE...C.. ........ 43,-35-389,56 #7f0b025c app:id/row_card_root}
                  android.widget.LinearLayout{cee268e VFE...C.. .F...... 43,253-389,344 #7f0b025c app:id/row_card_root}
                    androidx.appcompat.widget.AppCompatTextView{6a0c611 V.ED..... ........ 13,11-178,54 #7f0b0350 app:id/tv_title}
            android.widget.FrameLayout{2a50746 V.E...... ........ 0,0-1024,112 #7f0b02e2 app:id/top_bar}
              android.widget.LinearLayout{df36ecd VFE...C.. ........ 78,19-152,51 #7f0b02b7 app:id/tab_item}
                androidx.appcompat.widget.AppCompatTextView{3990ad0 V.ED..... ..S..... 83,24-147,46 #7f0b0350 app:id/tab_title}
    Looper (main, tid 2) {4706bcc}
      Message 0: { when=+315ms }
"""

TOP_FOCUSED_CARD_WRAPPER = """  ACTIVITY com.wintersold1er.bilitv/.MainActivity 1b69e2a pid=32100
    Local Activity 15e9edc State:
      mResumed=true mStopped=false mToSleep=false mFinished=false
    View Hierarchy:
      DecorView@ac17f56[MainActivity]
        com.wintersold1er.bilitv.ScaledLayout{85457ad V.E...... ........ 0,0-1920,1080}
          android.widget.FrameLayout{43f0cc4 V.E...... ........ 0,0-1024,576 #7f0b025a app:id/root}
            android.widget.FrameLayout{ad6c721 V.E...... ........ 0,0-1024,576 #7f0b00bf app:id/content_root}
              com.wintersold1er.bilitv.FeedPage{bb39bd7 V.E...... ........ 0,112-1024,576}
                androidx.recyclerview.widget.RecyclerView{e9f9d07 V.ED..... ........ 0,0-1024,464 #3}
                  android.widget.LinearLayout{3fa54d9 VFE...C.. ........ 43,-35-389,56 #7f0b025c app:id/row_card_root}
    Looper (main, tid 2) {4706bcc}
"""

WINDOW_MAIN = "  mFocusedApp=Token{fc0bff2 ActivityRecord{59886fd u0 com.wintersold1er.bilitv/.MainActivity t4374}}\n  mCurrentFocus=Window{5f30df u0 com.wintersold1er.bilitv/com.wintersold1er.bilitv.MainActivity}\n"
ACT_MAIN = "    mResumedActivity: ActivityRecord{1b69e2a u0 com.wintersold1er.bilitv/.MainActivity t4374}\n"

UI_HOME = """<?xml version='1.0' encoding='UTF-8' standalone='yes' ?>
<hierarchy rotation="0">
 <node index="0" text="" resource-id="" class="android.widget.FrameLayout" package="com.wintersold1er.bilitv" content-desc="" clickable="false" enabled="true" focusable="false" focused="false" scrollable="false" selected="false" bounds="[0,0][1920,1080]">
  <node index="0" text="" resource-id="com.wintersold1er.bilitv:id/root" class="android.widget.FrameLayout" package="com.wintersold1er.bilitv" content-desc="" clickable="false" enabled="true" focusable="false" focused="false" scrollable="false" selected="false" bounds="[0,0][1920,1080]">
   <node index="0" text="" resource-id="com.wintersold1er.bilitv:id/content_root" class="android.widget.FrameLayout" package="com.wintersold1er.bilitv" content-desc="" clickable="false" enabled="true" focusable="false" focused="false" scrollable="false" selected="false" bounds="[0,0][1920,1080]">
    <node index="0" text="" resource-id="androidx.recyclerview.widget.RecyclerView" class="androidx.recyclerview.widget.RecyclerView" package="com.wintersold1er.bilitv" content-desc="" clickable="false" enabled="true" focusable="false" focused="false" scrollable="true" selected="false" bounds="[0,210][1920,1080]">
     <node index="0" text="" resource-id="com.wintersold1er.bilitv:id/row_card_root" class="android.widget.LinearLayout" package="com.wintersold1er.bilitv" content-desc="" clickable="true" enabled="true" focusable="true" focused="false" scrollable="false" selected="false" bounds="[81,210][729,315]">
      <node index="0" text="视频A" resource-id="com.wintersold1er.bilitv:id/tv_title" class="android.widget.TextView" package="com.wintersold1er.bilitv" content-desc="" clickable="false" enabled="true" focusable="false" focused="false" scrollable="false" selected="false" bounds="[386,230][696,280]" />
     </node>
     <node index="1" text="" resource-id="com.wintersold1er.bilitv:id/row_card_root" class="android.widget.LinearLayout" package="com.wintersold1er.bilitv" content-desc="" clickable="true" enabled="true" focusable="true" focused="true" scrollable="false" selected="false" bounds="[81,684][729,855]">
      <node index="0" text="测试标题" resource-id="com.wintersold1er.bilitv:id/tv_title" class="android.widget.TextView" package="com.wintersold1er.bilitv" content-desc="" clickable="false" enabled="true" focusable="false" focused="false" scrollable="false" selected="false" bounds="[386,714][696,795]" />
     </node>
    </node>
    <node index="1" text="" resource-id="com.wintersold1er.bilitv:id/top_bar" class="android.widget.FrameLayout" package="com.wintersold1er.bilitv" content-desc="" clickable="false" enabled="true" focusable="false" focused="false" scrollable="false" selected="false" bounds="[0,0][1920,210]">
     <node index="0" text="" resource-id="com.wintersold1er.bilitv:id/tab_item" class="android.widget.LinearLayout" package="com.wintersold1er.bilitv" content-desc="" clickable="true" enabled="true" focusable="true" focused="false" scrollable="false" selected="true" bounds="[673,118][812,188]">
      <node index="0" text="推荐" resource-id="com.wintersold1er.bilitv:id/tab_title" class="android.widget.TextView" package="com.wintersold1er.bilitv" content-desc="" clickable="false" enabled="true" focusable="false" focused="false" scrollable="false" selected="true" bounds="[673,126][812,180]" />
     </node>
     <node index="1" text="18:37" resource-id="com.wintersold1er.bilitv:id/tv_time" class="android.widget.TextView" package="com.wintersold1er.bilitv" content-desc="" clickable="false" enabled="true" focusable="false" focused="false" scrollable="false" selected="false" bounds="[1568,36][1622,69]" />
    </node>
   </node>
  </node>
 </node>
</hierarchy>
"""

UI_DIALOG = """<?xml version='1.0' encoding='UTF-8' standalone='yes' ?>
<hierarchy rotation="0">
 <node index="0" text="" resource-id="com.wintersold1er.bilitv:id/exit_dialog_root" class="android.widget.FrameLayout" package="com.wintersold1er.bilitv" content-desc="" clickable="false" enabled="true" focusable="false" focused="false" scrollable="false" selected="false" bounds="[0,0][1920,1080]">
  <node index="0" text="" resource-id="com.wintersold1er.bilitv:id/exit_dialog_panel" class="android.widget.LinearLayout" package="com.wintersold1er.bilitv" content-desc="" clickable="false" enabled="true" focusable="false" focused="false" scrollable="false" selected="false" bounds="[600,400][1320,680]">
   <node index="0" text="确定退出云视听小电视?" resource-id="com.wintersold1er.bilitv:id/exit_title" class="android.widget.TextView" package="com.wintersold1er.bilitv" content-desc="" clickable="false" enabled="true" focusable="false" focused="false" scrollable="false" selected="false" bounds="[620,420][1300,470]" />
   <node index="0" text="确定" resource-id="com.wintersold1er.bilitv:id/exit_confirm" class="android.widget.TextView" package="com.wintersold1er.bilitv" content-desc="" clickable="true" enabled="true" focusable="true" focused="true" scrollable="false" selected="false" bounds="[700,560][900,620]" />
   <node index="1" text="取消" resource-id="com.wintersold1er.bilitv:id/exit_cancel" class="android.widget.TextView" package="com.wintersold1er.bilitv" content-desc="" clickable="true" enabled="true" focusable="true" focused="false" scrollable="false" selected="false" bounds="[1020,560][1220,620]" />
  </node>
 </node>
</hierarchy>
"""


def build_fixture_state(ui_xml: str, top: str = TOP_FIXTURE) -> Dict[str, Any]:
    return S.build_snapshot(
        top_text=top,
        window_text=WINDOW_MAIN,
        activities_text=ACT_MAIN,
        ui_xml=ui_xml,
    )


# ---------------------------------------------------------------------------
# 假设备：用于引擎/状态机/预算/异常/报告真实路径测试
# ---------------------------------------------------------------------------


def _hier_from_nodes(activity: str, nodes: List[Dict[str, Any]]) -> str:
    lines = [
        "  ACTIVITY com.wintersold1er.bilitv/.%s 1b69e2a pid=32100" % activity,
        "    Local Activity 15e9edc State:",
        "      mResumed=true mStopped=false mToSleep=false mFinished=false",
        "    View Hierarchy:",
        "      DecorView@ac17f56[%s]" % activity,
        "        com.wintersold1er.bilitv.ScaledLayout{85457ad V.E...... ........ 0,0-1920,1080}",
        "          android.widget.FrameLayout{43f0cc4 V.E...... ........ 0,0-1024,576 #7f0b025a app:id/root}",
    ]
    for i, n in enumerate(nodes):
        b = n["bounds"]
        # bounds in fake ui are already screen px; convert to design canvas /1.875
        x1, y1, x2, y2 = (int(round(v / 1.875)) for v in b)
        flags = "VFE...C.." if n.get("focusable") else ("V.ED....." if n.get("clickable") else "V.E......")
        if not n.get("focusable") and n.get("clickable"):
            flags = "V.ED...C."
        if n.get("focusable") and not n.get("clickable"):
            flags = "VFED....."
        flags2 = ".F......" if n.get("focused") else ("..S....." if n.get("selected") else "........")
        idpart = (" #7f0b0%03x app:id/%s" % (i + 100, n["rid"])) if n.get("rid") else ""
        cls = n.get("cls_full") or "android.widget.LinearLayout"
        lines.append(
            "            %s{%x %s %s %d,%d-%d,%d%s}"
            % (cls, 0x100 + i, flags, flags2, x1, y1, x2, y2, idpart)
        )
    lines.append("    Looper (main, tid 2) {4706bcc}")
    return "\n".join(lines)


def _ui_from_nodes(activity: str, nodes: List[Dict[str, Any]]) -> str:
    def esc(s: str) -> str:
        return (
            (s or "")
            .replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace('"', "&quot;")
        )

    def inside(child, parent) -> bool:
        cb, pb = child["bounds"], parent["bounds"]
        return (
            cb[0] >= pb[0]
            and cb[1] >= pb[1]
            and cb[2] <= pb[2]
            and cb[3] <= pb[3]
            and child is not parent
        )

    def node_line(i: int, n: Dict[str, Any], indent: str, self_closing: bool = False) -> str:
        b = n["bounds"]
        rid = ("com.wintersold1er.bilitv:id/" + n["rid"]) if n.get("rid") else ""
        text = n.get("text", "")
        desc = n.get("desc", "")
        close = " />" if self_closing else ">"
        return (
            '%s<node index="%d" text="%s" resource-id="%s" class="%s" package="%s" content-desc="%s" '
            'clickable="%s" enabled="true" focusable="%s" focused="%s" scrollable="%s" selected="%s" bounds="[%d,%d][%d,%d]"%s'
            % (
                indent,
                i,
                esc(text),
                rid,
                n.get("cls_full") or "android.widget.LinearLayout",
                TARGET_PACKAGE,
                esc(desc),
                "true" if n.get("clickable") else "false",
                "true" if n.get("focusable") else "false",
                "true" if n.get("focused") else "false",
                "true" if n.get("scrollable") else "false",
                "true" if n.get("selected") else "false",
                b[0],
                b[1],
                b[2],
                b[3],
                close,
            )
        )

    lines = [
        "<?xml version='1.0' encoding='UTF-8' standalone='yes' ?>",
        '<hierarchy rotation="0">',
        ' <node index="0" text="" resource-id="" class="android.widget.FrameLayout" package="%s" content-desc="" clickable="false" enabled="true" focusable="false" focused="false" scrollable="false" selected="false" bounds="[0,0][1920,1080]">'
        % TARGET_PACKAGE,
    ]
    # 把 tv_title 文本节点嵌进几何包含它的 row_card_root 下（贴近真实 dump 结构）
    children_map: Dict[int, List[int]] = {}
    attached = set()
    for pi, pnode in enumerate(nodes):
        if pnode.get("rid") == "row_card_root":
            for ci, cnode in enumerate(nodes):
                if ci == pi or ci in attached:
                    continue
                if cnode.get("rid") in ("tv_title", "tv_source") and inside(cnode, pnode):
                    children_map.setdefault(pi, []).append(ci)
                    attached.add(ci)
    for i, n in enumerate(nodes):
        if i in attached:
            continue
        kids = children_map.get(i, [])
        if kids:
            lines.append(node_line(i, n, "  ", self_closing=False))
            for ci in kids:
                lines.append(node_line(ci, nodes[ci], "   ", self_closing=True))
            lines.append("  </node>")
        else:
            lines.append(node_line(i, n, "  ", self_closing=True))
    lines.append(" </node>")
    lines.append("</hierarchy>")
    return "\n".join(lines)


def n(rid: str, bounds, *, text="", desc="", focused=False, focusable=True, clickable=True, cls="android.widget.LinearLayout", selected=False, scrollable=False) -> Dict[str, Any]:
    return {
        "rid": rid,
        "bounds": list(bounds),
        "text": text,
        "desc": desc,
        "focused": focused,
        "focusable": focusable,
        "clickable": clickable,
        "cls_full": cls,
        "selected": selected,
        "scrollable": scrollable,
    }


class FakeDevice:
    def __init__(self, states: Dict[str, List[Dict[str, Any]]], transitions: Dict[Tuple[str, str], str], *, package: str = TARGET_PACKAGE, activity: str = "MainActivity", initial: Optional[str] = None) -> None:
        self.states = states
        self.transitions = transitions
        self.package = package
        self.activity = activity
        self.cur = initial or next(iter(states))
        self.sent: List[str] = []
        self.ui_calls = 0

    def capture_raw(self) -> Dict[str, Any]:
        nodes = self.states[self.cur]
        act = self.activity if self.package == TARGET_PACKAGE else "SystemHome"
        top = _hier_from_nodes(act if self.package == TARGET_PACKAGE else "MainActivity", nodes)
        if self.package != TARGET_PACKAGE:
            top = "  ACTIVITY com.tcl.cyberui/.SystemHome 1 pid=2\n    mResumed=true\n    View Hierarchy:\n"
        win = (
            "  mCurrentFocus=Window{1 u0 %s/%s.%s}\n"
            % (self.package, self.package, act)
        )
        activities = "    mResumedActivity: ActivityRecord{1 u0 %s/.%s t1}\n" % (self.package, act)
        return {"window": win, "activities": activities, "top": top, "errors": []}

    def ui_dump(self, timeout=None) -> Optional[str]:
        self.ui_calls += 1
        if self.package != TARGET_PACKAGE:
            return None
        return _ui_from_nodes(self.activity, self.states[self.cur])

    def send_key(self, key: str) -> Tuple[bool, str]:
        k = "CENTER" if key == "OK" else key
        self.sent.append(k)
        nxt = self.transitions.get((self.cur, k))
        if nxt is None:
            nxt = self.transitions.get((self.cur, "*"), self.cur)
        if nxt.startswith("EXTERNAL:"):
            self.package = nxt.split(":", 1)[1]
            self.activity = "SystemHome"
            self.cur = self.cur  # ui_dump returns None for external
            return True, ""
        self.cur = nxt
        return True, ""

    def long_press(self, key: str = "CENTER") -> Tuple[bool, str]:
        return self.send_key("LONG_" + key)

    @property
    def serial(self) -> str:
        return "fake-serial"


# ---------------------------------------------------------------------------
# Tests
# ---------------------------------------------------------------------------


def test_parsers() -> None:
    print("[1] View Hierarchy / uiautomator 解析器与签名")
    sections = S.parse_activity_top(TOP_FIXTURE)
    check("parse sections count", len(sections) == 2, str(len(sections)))
    tgt = S.pick_target_section(sections)
    check("pick bilitv resumed section", tgt is not None and tgt.activity == "MainActivity" and tgt.resumed)
    check("hierarchy nodes parsed", tgt is not None and len(tgt.nodes) >= 10, str(len(tgt.nodes) if tgt else 0))
    if tgt is not None:
        foc = [x for x in tgt.nodes if x["focused"]]
        check("hierarchy focused flag (.F......) parsed", len(foc) == 1 and foc[0]["rid"] == "row_card_root", str([(x["rid"], x["focused"]) for x in tgt.nodes]))
        if foc:
            b = S.round_bounds(foc[0]["abs_bounds"])
            check("ScaledLayout abs bounds match uiautomator [81,684,729,855]", approx_bounds(b, [81, 684, 729, 855]), str(b))
        sel = [x for x in tgt.nodes if x["selected"]]
        check("selected flag (..S.....) parsed on tab_title", any(x["rid"] == "tab_title" and x["selected"] for x in tgt.nodes), str([x["rid"] for x in sel]))

    ui_nodes = S.parse_ui_xml(UI_HOME)
    check("ui xml parsed", ui_nodes is not None and len(ui_nodes) >= 8, str(len(ui_nodes) if ui_nodes else 0))

    st = build_fixture_state(UI_HOME)
    check("snapshot activity MainActivity", st["activity"] == "MainActivity" and st["package"] == TARGET_PACKAGE, str((st["activity"], st["package"])))
    check("snapshot channel ui+hier", st["channel"] == "ui+hier" and st["ui_ok"])
    foc = st.get("focus") or {}
    check("snapshot focus row_card_root", foc.get("rid") == "row_card_root", str(foc))
    check("snapshot focus bounds match hierarchy", approx_bounds(foc.get("bounds", []), [81, 684, 729, 855]), str(foc.get("bounds")))
    check("focus label from descendant tv_title", foc.get("label") == "测试标题", str(foc.get("label")))
    check("clock masked in texts", any(t["text"] == "<tv_time>" for t in st["texts"]), str([t for t in st["texts"] if t["rid"] == "tv_time"]))
    check("scrollable detected", any(s["cls"] == "RecyclerView" or s["rid"] == "" for s in st["scrollables"]) and len(st["scrollables"]) >= 1, str(st["scrollables"]))

    # 时钟变化不改变签名
    ui_home2 = UI_HOME.replace("18:37", "23:59")
    st2 = build_fixture_state(ui_home2)
    check("clock-only change keeps signature", st2["sig"] == st["sig"], "%s vs %s" % (st["sig"], st2["sig"]))
    # 焦点变化改变签名
    ui_focus_a = UI_HOME.replace('resource-id="com.wintersold1er.bilitv:id/row_card_root" class="android.widget.LinearLayout" package="com.wintersold1er.bilitv" content-desc="" clickable="true" enabled="true" focusable="true" focused="true" scrollable="false" selected="false" bounds="[81,684][729,855]"', 'resource-id="com.wintersold1er.bilitv:id/row_card_root" class="android.widget.LinearLayout" package="com.wintersold1er.bilitv" content-desc="" clickable="true" enabled="true" focusable="true" focused="false" scrollable="false" selected="false" bounds="[81,684][729,855]"').replace('resource-id="com.wintersold1er.bilitv:id/row_card_root" class="android.widget.LinearLayout" package="com.wintersold1er.bilitv" content-desc="" clickable="true" enabled="true" focusable="true" focused="false" scrollable="false" selected="false" bounds="[81,210][729,315]"', 'resource-id="com.wintersold1er.bilitv:id/row_card_root" class="android.widget.LinearLayout" package="com.wintersold1er.bilitv" content-desc="" clickable="true" enabled="true" focusable="true" focused="true" scrollable="false" selected="false" bounds="[81,210][729,315]"')
    st_focus_a = build_fixture_state(ui_focus_a)
    check("focus change changes signature", st_focus_a["sig"] != st["sig"])
    check("focus A rid/label", (st_focus_a.get("focus") or {}).get("label") == "视频A", str(st_focus_a.get("focus")))

    # 弹窗快照
    st_dlg = build_fixture_state(UI_DIALOG)
    check("exit dialog detected", st_dlg["dialog"] == "exit")
    check("exit dialog focus default exit_confirm", (st_dlg.get("focus") or {}).get("rid") == "exit_confirm", str(st_dlg.get("focus")))
    check("dialog signature differs", st_dlg["sig"] != st["sig"])

    # hierarchy-only（无 ui）回退
    st_h = S.build_snapshot(top_text=TOP_FIXTURE, window_text=WINDOW_MAIN, activities_text=ACT_MAIN, ui_xml=None)
    check("hierarchy-only channel/fallback", st_h["channel"] == "hier" and not st_h["ui_ok"] and st_h["dialog"] == "unknown")
    check("hierarchy-only focus", (st_h.get("focus") or {}).get("rid") == "row_card_root", str(st_h.get("focus")))
    check("hierarchy-only has no texts", st_h["texts"] == [])


def test_policy() -> None:
    print("[2] 安全策略")
    policy = Policy()
    st_home = build_fixture_state(UI_HOME)
    st_dlg = build_fixture_state(UI_DIALOG)
    ok, why = policy.center_allowed(st_dlg)
    check("exit dialog CENTER hard-blocked", not ok and "exit" in why, why)
    # 即使 override 也不能绕过退出弹窗
    ok, why = policy.center_allowed(st_dlg, override=lambda s, f: (True, "try bypass"))
    check("override cannot bypass exit dialog hard block", not ok, why)
    # 默认：row_card_root 禁止
    ok, why = policy.center_allowed(st_home)
    check("default center blocked on row_card_root", not ok, why)
    # 默认：tab_item 放行（需聚焦 tab_item）
    st_tab = dict(st_home)
    st_tab["focus"] = {"rid": "tab_item", "cls": "LinearLayout", "label": "推荐", "bounds": [673, 118, 812, 188], "selected": True, "clickable": True, "focusable": True, "source": "ui"}
    st_tab["active"] = True
    ok, why = policy.center_allowed(st_tab)
    check("default center allowed on tab_item", ok, why)
    # 覆盖页只读
    st_overlay = dict(st_tab)
    st_overlay["visible_ids"] = list(st_home.get("visible_ids", [])) + ["mine_scroll"]
    ok, why = policy.center_allowed(st_overlay)
    check("profile overlay center blocked (mine_scroll)", not ok and "mine_scroll" in why, why)
    # 风险焦点文字
    st_buy = dict(st_tab)
    st_buy["focus"] = {"rid": "bubble_server", "cls": "FrameLayout", "label": "购买超大", "bounds": [461, 36, 654, 96], "selected": False, "clickable": True, "focusable": True, "source": "ui"}
    ok, why = policy.center_allowed(st_buy)
    check("purchase bubble center blocked", not ok and "risky" in why, why)
    # 风险页面检测
    st_pay = dict(st_home)
    st_pay["texts"] = [{"rid": "tv_pay", "text": "确认支付", "bounds": [1, 1, 2, 2]}]
    risky, why = policy.risky_page(st_pay)
    check("risky payment page detected", risky and "确认支付" in why, why)
    # hierarchy-only 不可靠 → hard block
    st_h = S.build_snapshot(top_text=TOP_FIXTURE, window_text=WINDOW_MAIN, activities_text=ACT_MAIN, ui_xml=None)
    ok, why = policy.center_allowed(st_h)
    check("hierarchy-only center blocked", not ok, why)


def test_engine_fake() -> None:
    print("[3] 引擎/状态机/异常/预算/报告（假设备全真实路径）")
    home_nodes = [
        n("row_card_root", [81, 210, 729, 315], focusable=True, clickable=True),
        n("tv_title", [386, 230, 696, 280], text="视频A", focusable=False, clickable=False, cls="android.widget.TextView"),
        n("row_card_root", [81, 340, 729, 460], focused=True, focusable=True, clickable=True),
        n("tv_title", [386, 360, 696, 420], text="视频B", focusable=False, clickable=False, cls="android.widget.TextView"),
    ]
    # home: focus cardB; DOWN -> focus cardC (add cardC in state)
    home_c = [
        n("row_card_root", [81, 210, 729, 315], focusable=True, clickable=True),
        n("tv_title", [386, 230, 696, 280], text="视频A", focusable=False, clickable=False, cls="android.widget.TextView"),
        n("row_card_root", [81, 340, 729, 460], focusable=True, clickable=True),
        n("row_card_root", [81, 500, 729, 620], focused=True, focusable=True, clickable=True),
        n("tv_title", [386, 520, 696, 580], text="视频C", focusable=False, clickable=False, cls="android.widget.TextView"),
    ]
    dialog_nodes = [
        n("exit_confirm", [700, 560, 900, 620], text="确定", focused=True, focusable=True, clickable=True, cls="android.widget.TextView"),
        n("exit_cancel", [1020, 560, 1220, 620], text="取消", focused=False, focusable=True, clickable=True, cls="android.widget.TextView"),
    ]
    dialog_cancel = [
        n("exit_confirm", [700, 560, 900, 620], text="确定", focused=False, focusable=True, clickable=True, cls="android.widget.TextView"),
        n("exit_cancel", [1020, 560, 1220, 620], text="取消", focused=True, focusable=True, clickable=True, cls="android.widget.TextView"),
    ]
    states = {"home": home_nodes, "home_c": home_c, "dialog": dialog_nodes, "dialog_cancel": dialog_cancel}
    transitions = {
        ("home", "DOWN"): "home_c",
        ("home_c", "UP"): "home",
        ("home", "BACK"): "dialog",
        ("dialog", "BACK"): "home",
        ("dialog", "LEFT"): "dialog_cancel",
        ("dialog", "RIGHT"): "dialog",
        ("dialog_cancel", "RIGHT"): "dialog",
        ("dialog_cancel", "LEFT"): "dialog_cancel",
    }
    dev = FakeDevice(states, transitions)
    tmp = Path(tempfile.mkdtemp(prefix="exp-selftest-"))
    try:
        budget = Budget(max_actions=50, max_states=50, max_seconds=120)
        exp = Explorer(dev, str(tmp / "run"), budget=budget, log_to_stdout=False)
        st0 = exp.capture(label="init")
        check("fake initial focus label 视频B", (st0.get("focus") or {}).get("label") == "视频B", str(st0.get("focus")))
        res_down = exp.press("DOWN", scenario="selftest")
        check("DOWN produces new state (home_c)", res_down.get("changed") and exp.state is not None and (exp.state.get("focus") or {}).get("label") == "视频C", str(res_down.get("to")))
        res_up = exp.press("UP", scenario="selftest")
        check("UP returns to known home state (dedup)", res_up.get("to") == "s0001", str(res_up.get("to")))
        # 重复 DOWN 再次应复用已有状态 home_c（s0002）
        res_down2 = exp.press("DOWN", scenario="selftest")
        check("second DOWN dedup to s0002", res_down2.get("to") == "s0002", str(res_down2.get("to")))
        exp.press("UP", scenario="selftest")
        # 首页 BACK -> 退出弹窗；再按 OK 必须被拦截且不发送
        res_back = exp.press("BACK", scenario="selftest")
        check("BACK opens exit dialog state", (exp.state.get("dialog") == "exit") and (exp.state.get("focus") or {}).get("rid") == "exit_confirm", str(exp.state.get("dialog")))
        sent_before = len(dev.sent)
        res_block = exp.press("CENTER", scenario="selftest")
        check("CENTER blocked on exit dialog", res_block.get("blocked") and len(dev.sent) == sent_before, str(res_block))
        check("blocked CENTER did not send key", len(dev.sent) == sent_before)
        # 弹窗内 LEFT 移动焦点到取消；RIGHT 回确定
        res_left = exp.press("LEFT", scenario="selftest")
        check("dialog LEFT focuses exit_cancel", (exp.state.get("focus") or {}).get("rid") == "exit_cancel", str(exp.state.get("focus")))
        res_right = exp.press("RIGHT", scenario="selftest")
        check("dialog RIGHT focuses exit_confirm", (exp.state.get("focus") or {}).get("rid") == "exit_confirm", str(exp.state.get("focus")))
        # BACK 关闭弹窗回 home
        res_close = exp.press("BACK", scenario="selftest")
        check("dialog BACK closes to home", exp.state.get("dialog") == "none" and res_close.get("to") == "s0001", str(exp.state.get("dialog")))

        # 方向无响应可疑异常：卡在 home，构造几何候选存在但 DOWN 无变化
        dev_stuck = FakeDevice(
            {"s": [
                n("row_card_root", [81, 210, 729, 315], focused=True, focusable=True, clickable=True),
                n("row_card_root", [81, 500, 729, 620], focusable=True, clickable=True),
            ]},
            {("s", "*"): "s"},
        )
        exp2 = Explorer(dev_stuck, str(tmp / "run2"), budget=Budget(), log_to_stdout=False)
        exp2.capture(label="stuck")
        exp2.press("DOWN", scenario="anomaly_test")
        check("DIRECTION_NO_RESPONSE_SUSPECT captured", any(a["type_name"] == "DIRECTION_NO_RESPONSE_SUSPECT" for a in exp2.anomalies), str([a["type_name"] for a in exp2.anomalies]))

        # 焦点丢失异常
        lost_nodes = [
            n("row_card_root", [81, 210, 729, 315], focusable=True, clickable=True),
            n("row_card_root", [81, 500, 729, 620], focusable=True, clickable=True),
        ]
        dev_lost = FakeDevice(
            {"f": [n("row_card_root", [81, 210, 729, 315], focused=True, focusable=True, clickable=True), n("row_card_root", [81, 500, 729, 620], focusable=True, clickable=True)],
             "nofocus": lost_nodes},
            {("f", "DOWN"): "nofocus"},
        )
        exp3 = Explorer(dev_lost, str(tmp / "run3"), budget=Budget(), log_to_stdout=False)
        exp3.capture(label="f")
        exp3.press("DOWN", scenario="lost_test")
        check("FOCUS_LOST captured", any(a["type_name"] == "FOCUS_LOST" for a in exp3.anomalies), str([a["type_name"] for a in exp3.anomalies]))

        # 意外退出到外部包异常（BACK 导致; 默认 BACK 会发送）
        dev_exit = FakeDevice(
            {"h": home_nodes},
            {("h", "BACK"): "EXTERNAL:com.tcl.cyberui"},
        )
        exp4 = Explorer(dev_exit, str(tmp / "run4"), budget=Budget(), log_to_stdout=False)
        exp4.capture(label="h")
        exp4.press("BACK", scenario="exit_test")
        check("UNEXPECTED_APP_EXIT captured", any(a["type_name"] == "UNEXPECTED_APP_EXIT" for a in exp4.anomalies), str([a["type_name"] for a in exp4.anomalies]))

        # 细化异常分类：
        # (a) 同一焦点项因容器滚动被上移 → FOCUS_SCROLL_RECENTER，不是反向换项
        def row_nodes(y, title="同一视频"):
            return [
                n("row_card_root", [557, y, 1206, y + 172], focused=True, focusable=True, clickable=True),
                n("tv_title", [600, y + 10, 1100, y + 60], text=title, focusable=False, clickable=False, cls="android.widget.TextView"),
            ]
        dev_recenter = FakeDevice(
            {"a": row_nodes(908), "b": row_nodes(726)},
            {("a", "DOWN"): "b"},
        )
        exp_r = Explorer(dev_recenter, str(tmp / "run_recenter"), budget=Budget(), log_to_stdout=False)
        exp_r.capture(label="a")
        exp_r.press("DOWN", scenario="recenter_test")
        rtypes = [a["type_name"] for a in exp_r.anomalies]
        check("same-item scroll recenter classified FOCUS_SCROLL_RECENTER", "FOCUS_SCROLL_RECENTER" in rtypes and "FOCUS_DIRECTION_REVERSAL" not in rtypes, str(rtypes))

        # (b) tab 行横向自动滚动（逻辑向右、屏幕 x 回移）不误报 FOCUS_DIRECTION_REVERSAL
        dev_tab = FakeDevice(
            {
                "t1": [n("tab_item", [1781, 118, 1920, 188], focused=True, focusable=True, clickable=True),
                       n("tab_title", [1800, 126, 1900, 180], text="国创", focusable=False, clickable=False, cls="android.widget.TextView")],
                "t2": [n("tab_item", [1268, 118, 1406, 188], focused=True, focusable=True, clickable=True),
                       n("tab_title", [1290, 126, 1380, 180], text="电影", focusable=False, clickable=False, cls="android.widget.TextView")],
            },
            {("t1", "RIGHT"): "t2"},
        )
        exp_t = Explorer(dev_tab, str(tmp / "run_tabscroll"), budget=Budget(), log_to_stdout=False)
        exp_t.capture(label="t1")
        exp_t.press("RIGHT", scenario="tabscroll_test")
        ttypes = [a["type_name"] for a in exp_t.anomalies]
        check("tab row auto-scroll not flagged as direction reversal", "FOCUS_DIRECTION_REVERSAL" not in ttypes, str(ttypes))

        # (c) 气泡行 DOWN 回到右侧选中 tab（水平跨度大、垂直仅 87px）不误报 FOCUS_LARGE_JUMP
        dev_bubble = FakeDevice(
            {
                "b1": [n("bubble_server", [461, 36, 654, 96], desc="购买超大", focused=True, focusable=True, clickable=True)],
                "b2": [n("tab_item", [1517, 118, 1656, 188], focused=True, focusable=True, clickable=True),
                       n("tab_title", [1530, 126, 1640, 180], text="频道", focusable=False, clickable=False, cls="android.widget.TextView")],
            },
            {("b1", "DOWN"): "b2"},
        )
        exp_b = Explorer(dev_bubble, str(tmp / "run_bubblejump"), budget=Budget(), log_to_stdout=False)
        exp_b.capture(label="b1")
        exp_b.press("DOWN", scenario="bubblejump_test")
        btypes = [a["type_name"] for a in exp_b.anomalies]
        check("bubble->selected tab horizontal relocation not flagged FOCUS_LARGE_JUMP", "FOCUS_LARGE_JUMP" not in btypes, str(btypes))

        # 预算 max_actions 封顶
        exp_b = Explorer(FakeDevice(states, transitions), str(tmp / "run5"), budget=Budget(max_actions=1, max_states=50, max_seconds=120), log_to_stdout=False)
        exp_b.capture()
        exp_b.press("DOWN", scenario="budget")
        raised = False
        try:
            exp_b.press("UP", scenario="budget")
        except BudgetExceeded as exc:
            raised = "max_actions" in exc.reason
        check("BudgetExceeded(max_actions) raised", raised)

        # 状态上限预算
        exp_s = Explorer(FakeDevice(states, transitions), str(tmp / "run6"), budget=Budget(max_actions=50, max_states=2, max_seconds=120), log_to_stdout=False)
        exp_s.capture()
        exp_s.press("DOWN", scenario="budget_states")
        raised_s = False
        try:
            exp_s.press("UP", scenario="budget_states")
        except BudgetExceeded as exc:
            raised_s = "max_states" in exc.reason
        check("BudgetExceeded(max_states) raised", raised_s)

        # model_explore（有界 DFS）在假设备上运行并记录边/去重
        dev_m = FakeDevice(states, transitions)
        exp_m = Explorer(dev_m, str(tmp / "run7"), budget=Budget(max_actions=60, max_states=30, max_seconds=120), log_to_stdout=False)
        exp_m.capture(label="model_init")
        summary = exp_m.model_explore(keys=("UP", "DOWN", "LEFT", "RIGHT", "CENTER", "BACK", "MENU"), max_new_states=4, max_depth=2, scenario="model_selftest")
        check("model_explore returns summary", isinstance(summary, dict) and summary.get("states_after", 0) >= 2, str(summary))
        check("model_explore records edges", len(exp_m.graph.edges) >= 3, str(len(exp_m.graph.edges)))
        check("model_explore respects max_new_states", len(exp_m.graph.states) - 1 <= 4, str(len(exp_m.graph.states)))
        check("model_explore dedup sig map consistent", len(exp_m.graph.sig_to_sid) == len(exp_m.graph.states))

        # 报告生成 + JSONL 行数断言
        meta = {
            "start_time": "2026-01-01T00:00:00",
            "end_time": "2026-01-01T00:01:00",
            "elapsed_seconds": 60.0,
            "serial": "fake-serial",
            "package": TARGET_PACKAGE,
            "dropbox_before": {"available": True, "total_entries": 2, "target_count": 0, "target_sections": []},
            "dropbox_after": {"available": True, "total_entries": 2, "target_count": 0, "target_sections": []},
            "restore": {"method": "fake", "verified": True},
        }
        rep = generate_reports(exp_m, Path(tmp / "run7"), meta)
        for fname in ("summary.json", "summary.md", "anomalies.md", "evidence_index.md", "evidence_index.json"):
            p = Path(tmp / "run7") / fname
            check("report %s exists non-empty" % fname, p.exists() and p.stat().st_size > 0, str(p))
        check("summary stats states match", rep["stats"]["states"] == len(exp_m.graph.states), str(rep["stats"]["states"]))
        graph_lines = (Path(tmp / "run7") / "state_graph.jsonl").read_text(encoding="utf-8").strip().splitlines()
        check("state_graph.jsonl has state+edge lines", len(graph_lines) >= len(exp_m.graph.states) + len(exp_m.graph.edges), str(len(graph_lines)))

        # 场景辅助函数
        check("is_loading detects state_progress", SC.is_loading({"visible_ids": ["state_progress"], "texts": []}))
        check("is_loading detects 加载中 text", SC.is_loading({"visible_ids": [], "texts": [{"text": "加载中..."}]}))
        check("tv_titles only tv_title", SC.tv_titles({"texts": [{"rid": "tv_title", "text": "T1"}, {"rid": "tv_source", "text": "S1"}]}) == ["T1"])
        b_before = {"activity": "MainActivity", "package": TARGET_PACKAGE, "dialog": "none"}
        b_after = {"activity": "MainActivity", "package": TARGET_PACKAGE, "dialog": "exit"}
        cls, why = SC.classify_back(exp, b_before, b_after)
        check("classify_back exit_dialog_opened", cls == "exit_dialog_opened", cls + " " + why)
    finally:
        shutil.rmtree(tmp, ignore_errors=True)


def run_all() -> int:
    global PASS, FAIL, FAILURES
    PASS = FAIL = 0
    FAILURES = []
    test_parsers()
    test_policy()
    test_engine_fake()
    print("")
    print("SELFTEST %s: %d passed, %d failed" % ("OK" if FAIL == 0 else "FAILED", PASS, FAIL))
    for f in FAILURES:
        print("  - " + f)
    return 0 if FAIL == 0 else 1


if __name__ == "__main__":
    raise SystemExit(run_all())
