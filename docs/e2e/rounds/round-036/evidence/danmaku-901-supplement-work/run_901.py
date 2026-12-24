#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""round-036 901 弹幕开关补充实测：复用 run_round.py 的 _enter_player_menu /
_open_menu_and_dump（保活）进入 VOD 播放器 -> 设置 -> 更多 二级面板，
dump 901 行位置与值，切换一次（行值翻转 + hint 截图 + logcat danmaku toggled），
再切回恢复，最后 BACK 退出。仅 emulator-5556 / ANDROID_ADB_SERVER_PORT=5041。"""
import os, sys, time, json, re
sys.path.insert(0, "tools/emulator-e2e")
import run_round as rr

OUT = "docs/e2e/rounds/round-036/evidence/danmaku-901-supplement-work"
RESULT = os.path.join(OUT, "901-result.json")

def panel_rows(root):
    """设置/更多面板行：x>=880、y<=420 的文本节点按 top 聚类（行内 label 左、value 右）。"""
    nodes = []
    for n in rr.iter_nodes(root):
        t = (n.get("text") or "").strip()
        b = rr.parse_bounds(n.get("bounds"))
        if not t or not b:
            continue
        # 排除面板标题（top~50 的『设置』/『更多』/浮层标题），行体 top>=108
        if b[0] >= 880 and 80 <= b[1] <= 500:
            nodes.append((b[1], b[0], t))
    nodes.sort()
    rows = []
    for top, left, t in nodes:
        if rows and abs(rows[-1][0] - top) <= 12:
            rows[-1][1].append((left, t))
        else:
            rows.append([top, [(left, t)]])
    out = []
    for top, items in rows:
        items.sort()
        label = items[0][1]
        value = items[-1][1] if len(items) > 1 and items[-1][1] != label else ""
        out.append({"top": top, "label": label, "value": value})
    return out

def hint_text(root):
    for n in rr.iter_nodes(root):
        if (n.get("resource-id") or "").endswith("/tv_player_hint"):
            return n.get("text") or ""
    return None

def main():
    dev = rr.Device("emulator-5556")
    rnd = rr.Round(OUT, dev)
    rnd.begin(("901", "danmaku-901-supplement", "901 弹幕开关补充实测", "PlayerActivity 更多面板",
               rr.PKG + "/.PlayerActivity", ""))
    res = {"started": time.strftime("%Y-%m-%dT%H:%M:%S"), "checks": []}
    def chk(cid, verdict, detail):
        res["checks"].append({"id": cid, "verdict": verdict, "detail": detail})
        rnd.log(f"901[{cid}] {verdict} — {detail}")
    try:
        # 进入 VOD 播放器（直播形态则 BACK 重试一次，换首卡）
        entered = False
        for attempt in (1, 2):
            ok, why = rr._enter_player_menu(rnd, f"901a{attempt}")
            if not ok:
                chk(f"enter_attempt{attempt}", "UNVERIFIED", why)
                continue
            ok_m, root_m, p_m, used = rr._open_menu_and_dump(rnd, f"901-menu-a{attempt}")
            vod, live = rr._menu_form_hits(root_m) if root_m is not None else ([], [])
            rnd.log(f"901 menu attempt{attempt}: ok={ok_m} used={used} vod={vod} live={live} p={p_m}")
            if ok_m and vod and not live:
                res["menu_dump"] = str(p_m); res["menu_attempt"] = attempt
                chk("enter_vod", "PASS", f"VOD 形态菜单命中 {vod}（attempt {attempt}，{used} 轮）")
                entered = True
                break
            chk(f"enter_attempt{attempt}", "UNVERIFIED",
                f"菜单未命中 VOD 形态 ok={ok_m} vod={vod} live={live}")
            rnd.key("BACK"); rnd.key("BACK"); time.sleep(2)
        if not entered:
            res["conclusion"] = "UNVERIFIED: 未进入 VOD 播放器/菜单"
            return res
        # 纯 D-pad 路径进设置面板：tap 开面板后 DPAD 被焦点层抢键（源码注释实测），
        # 故从菜单焦点自适应 DOWN 到播控行、RIGHT 到 btn_menu_settings 后 OK 开面板。
        ROW2 = ("btn_menu_next", "btn_menu_quality", "btn_menu_speed",
                "btn_menu_follow", "btn_menu_settings", "btn_menu_line", "btn_menu_playlist")
        def focus_tail(root):
            for n in rr.iter_nodes(root):
                if n.get("focused") == "true":
                    return (n.get("resource-id") or "").rsplit("/", 1)[-1]
            return ""
        ft = ""
        for i in range(6):
            rnd.key("DPAD_DOWN", settle=0.6)
            ok_f, root_f, _p_f = rnd.dump(f"901-focus-down{i}")
            ft = focus_tail(root_f) if root_f is not None else ""
            rnd.log(f"901 focus after DOWN{i}: {ft}")
            if ft in ROW2:
                break
        if ft not in ROW2:
            chk("settings_panel", "UNVERIFIED", f"DOWN 6 次后焦点未落播控行（最后={ft!r}）")
            res["conclusion"] = "UNVERIFIED: D-pad 焦点未落播控行"
            return res
        for i in range(8):
            if ft == "btn_menu_settings":
                break
            rnd.key("DPAD_RIGHT", settle=0.6)
            ok_f, root_f, _p_f = rnd.dump(f"901-focus-right{i}")
            ft = focus_tail(root_f) if root_f is not None else ""
            rnd.log(f"901 focus after RIGHT{i}: {ft}")
            if ft not in ROW2:
                break
        if ft != "btn_menu_settings":
            chk("settings_panel", "UNVERIFIED", f"RIGHT 8 次后焦点未达 btn_menu_settings（最后={ft!r}）")
            res["conclusion"] = "UNVERIFIED: 焦点未达设置项"
            return res
        rnd.key("DPAD_CENTER", settle=1.0); time.sleep(1.0)
        ok_s, root_s, p_s = rnd.dump("901-settings")
        rows_s = panel_rows(root_s) if root_s is not None else []
        rnd.log(f"901 settings rows: {rows_s}")
        labels_s = [r["label"] for r in rows_s]
        if not ok_s or "更多" not in labels_s:
            chk("settings_panel", "UNVERIFIED", f"设置面板 dump 未含『更多』行 rows={rows_s} p={p_s}")
            res["conclusion"] = "UNVERIFIED: 设置面板未捕获"
            return res
        chk("settings_panel", "PASS", f"一级面板 5 行在场: {labels_s}")
        # DOWN x4 到「更多」(selectedRow 0->4) 后 OK 进二级面板；未进则重试一次
        for _try in (1, 2):
            for _ in range(4):
                rnd.key("DPAD_DOWN", settle=0.5)
            rnd.key("DPAD_CENTER", settle=0.5)
            time.sleep(1.0)
            ok_2, root_2, p_2 = rnd.dump(f"901-more-try{_try}")
            _rows_t = panel_rows(root_2) if root_2 is not None else []
            if any(r["label"] == "弹幕开关" for r in _rows_t):
                break
            rnd.log(f"901 more try{_try} 未进二级面板 rows={[r['label'] for r in _rows_t]}，重试")
        rows_2 = panel_rows(root_2) if root_2 is not None else []
        rnd.log(f"901 more rows: {rows_2}")
        idx901 = next((i for i, r in enumerate(rows_2) if r["label"] == "弹幕开关"), -1)
        res["more_dump"] = str(p_2); res["more_rows"] = rows_2; res["idx901"] = idx901
        if not ok_2 or idx901 < 0:
            chk("more_901_row", "UNVERIFIED", f"二级面板 dump 无『弹幕开关』行 rows={rows_2}")
            res["conclusion"] = "UNVERIFIED: 更多面板未捕获 901 行"
            return res
        initial = rows_2[idx901]["value"]
        second_ok = idx901 == 1 and len(rows_2) >= 2 and rows_2[0]["label"] == "进度显示"
        chk("more_901_row", "PASS" if second_ok else "UNVERIFIED",
            f"901『弹幕开关』位于第 {idx901+1} 位（首行={rows_2[0]['label'] if rows_2 else '?'}），初始值={initial!r}，全行序={[r['label'] for r in rows_2]}")
        # DOWN 到 901 行（初始 moreSelectedRow=0，idx901 步）
        for _ in range(idx901):
            rnd.key("DPAD_DOWN", settle=0.5)
        # 切换一次：OK 后立即截图（hint 仅 1600ms），再 dump 行值
        rnd.key("DPAD_CENTER", settle=0.15)
        shot_off = rnd.shot("901-after-toggle")
        ok_a, root_a, p_a = rnd.dump("901-after-toggle")
        rows_a = panel_rows(root_a) if root_a is not None else []
        res["after_toggle_dump"] = str(p_a); res["after_toggle_rows"] = rows_a
        res["after_toggle_hint_dump"] = hint_text(root_a) if root_a is not None else None
        res["after_toggle_shot"] = str(shot_off) if shot_off else None
        val_a = rows_a[idx901]["value"] if idx901 < len(rows_a) and rows_a[idx901]["label"] == "弹幕开关" else "?"
        flipped = (val_a in ("开启", "关闭")) and val_a != initial
        chk("toggle_flips_row", "PASS" if flipped else "UNVERIFIED",
            f"切换后 901 行值 {initial!r} -> {val_a!r}（dump {p_a}）")
        # logcat: danmaku toggled 行（setDanmakuEnabled 日志）
        lc = dev.sh("logcat -d -t 300 | grep -i 'danmaku toggled' | tail -n 5", timeout=30)
        with open(os.path.join(OUT, "logs", "901-logcat-danmaku.txt"), "w") as f:
            f.write(lc or "<no danmaku toggled line>")
        res["logcat_toggled"] = lc.strip().splitlines()[-1:] if lc.strip() else []
        chk("toggle_logcat", "PASS" if "danmaku toggled" in (lc or "") else "UNVERIFIED",
            f"logcat 末条: {res['logcat_toggled']}")
        # 切回恢复
        rnd.key("DPAD_CENTER", settle=0.15)
        shot_b = rnd.shot("901-after-restore")
        ok_b, root_b, p_b = rnd.dump("901-after-restore")
        rows_b = panel_rows(root_b) if root_b is not None else []
        res["after_restore_dump"] = str(p_b); res["after_restore_rows"] = rows_b
        res["after_restore_hint_dump"] = hint_text(root_b) if root_b is not None else None
        res["after_restore_shot"] = str(shot_b) if shot_b else None
        val_b = rows_b[idx901]["value"] if idx901 < len(rows_b) and rows_b[idx901]["label"] == "弹幕开关" else "?"
        chk("toggle_restore", "PASS" if val_b == initial else "UNVERIFIED",
            f"切回后 901 行值 {val_b!r}（期望恢复为 {initial!r}）")
        lc2 = dev.sh("logcat -d -t 300 | grep -i 'danmaku toggled' | tail -n 3", timeout=30)
        res["logcat_toggled_all"] = lc2.strip().splitlines() if lc2.strip() else []
        res["conclusion"] = "PASS" if (flipped and val_b == initial) else "UNVERIFIED"
    except Exception as e:
        import traceback; traceback.print_exc()
        chk("exception", "UNVERIFIED", repr(e))
        res["conclusion"] = f"UNVERIFIED: exception {e!r}"
    finally:
        # 退出：二级 BACK -> 一级 BACK -> 菜单 BACK x2；再 ensure_home
        try:
            rnd.key("BACK", settle=0.5); rnd.key("BACK", settle=0.5)
            rnd.key("BACK", settle=0.5); rnd.key("BACK", settle=0.5)
            time.sleep(2)
            rnd.ensure_home("901")
        except Exception as e:
            rnd.log(f"901 exit cleanup warn: {e!r}")
        res["finished"] = time.strftime("%Y-%m-%dT%H:%M:%S")
        res["fg_after"] = rnd.fg_activity()
        try:
            if rnd.cur is not None:
                rnd.end()
        except Exception as e:
            rnd.log(f"901 end warn: {e!r}")
        with open(RESULT, "w") as f:
            json.dump(res, f, ensure_ascii=False, indent=1)
        rnd.close()
    return res

if __name__ == "__main__":
    r = main()
    print("901 CONCLUSION:", r.get("conclusion"))
    for c in r.get("checks", []):
        print(c["id"], c["verdict"], c["detail"])
