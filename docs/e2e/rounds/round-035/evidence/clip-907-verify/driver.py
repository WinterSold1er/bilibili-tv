#!/usr/bin/env python3
"""907 verify driver for emulator-5556 only. ANDROID_ADB_SERVER_PORT=5041.
Replicates run_round.py _open_menu_and_dump / _pause_playback_for_menu_capture
timing (pause -> DOWN -> DPAD_UP keepalive <3s -> suspend+tick_lock+final key
+settle -> dump in idle window) for the 907 row, plus DPAD_RIGHT 10s-step
seek + tv_time_current polling across OP start=458 end=549.
No kill-server / uninstall / pm clear / logout / KEYCODE_POWER.
"""
import os, re, subprocess, sys, threading, time, xml.etree.ElementTree as ET
from pathlib import Path

ENV = dict(os.environ, ANDROID_ADB_SERVER_PORT="5041")
ADB = ["adb", "-s", "emulator-5556"]
BASE = Path(__file__).resolve().parent
DUMPS, SHOTS, LOGS = BASE/"dumps", BASE/"screenshots", BASE/"logs"
for d in (DUMPS, SHOTS, LOGS): d.mkdir(parents=True, exist_ok=True)
KEYS = {"DPAD_UP":19,"DPAD_DOWN":20,"DPAD_LEFT":21,"DPAD_RIGHT":22,
        "DPAD_CENTER":23,"BACK":4,"MENU":82}

def sh(cmd, timeout=60, check=False):
    r = subprocess.run(cmd, env=ENV, capture_output=True, text=True, timeout=timeout)
    if check and r.returncode: raise RuntimeError(f"{cmd} rc={r.returncode} {r.stderr}")
    return r
def adb_shell(cmd, timeout=60): return sh(ADB+["shell", *cmd.split()], timeout=timeout)
def key(name, settle=0.3):
    adb_shell(f"input keyevent {KEYS[name]}", timeout=15); time.sleep(settle)
def log(msg):
    print(f"[{time.strftime('%H:%M:%S')}] {msg}", flush=True)
    with open(LOGS/"driver.log","a") as f: f.write(f"[{time.strftime('%H:%M:%S')}] {msg}\n")

def dump(tag):
    remote = f"/sdcard/907v-{tag}.xml"
    r = adb_shell(f"uiautomator dump {remote} >/dev/null 2>&1; cat {remote}", timeout=45)
    out = DUMPS/f"{tag}.xml"; out.write_text(r.stdout or "")
    root = None
    try: root = ET.fromstring(r.stdout)
    except Exception as e: log(f"dump {tag} parse fail {e} rc={r.returncode} len={len(r.stdout or '')}")
    log(f"dump {tag}: len={len(r.stdout or '')} ok={root is not None}")
    return root, out
def shot(tag):
    remote = f"/sdcard/907v-{tag}.png"
    adb_shell(f"screencap -p {remote}", timeout=30)
    r = sh(ADB+["pull", remote, str(SHOTS/f"{tag}.png")], timeout=30)
    log(f"shot {tag}: rc={r.returncode}"); return SHOTS/f"{tag}.png"
def logcat_save(tag):
    r = sh(ADB+["shell","logcat","-d","-v","time"], timeout=60)
    (LOGS/f"{tag}-logcat-full.txt").write_text(r.stdout or "")
    filt = [l for l in (r.stdout or "").splitlines()
            if "BiliTV.Player" in l or "PlayerSettings" in l or "tv clip" in l or "clip" in l.lower() and "clipboard" not in l.lower()]
    (LOGS/f"{tag}-logcat-filtered.txt").write_text("\n".join(filt)+"\n")
    log(f"logcat {tag}: full={len(r.stdout or '')} filtered_lines={len(filt)}")
    return r.stdout or ""
def wait_ready(timeout=75):
    t0=time.monotonic()
    while time.monotonic()-t0 < timeout:
        r = sh(ADB+["shell","logcat","-d","-v","time","*:S","BiliTV.Player:V"], timeout=30)
        txt = r.stdout or ""
        if "onPlaybackStateChanged: READY" in txt:
            for l in txt.splitlines():
                if "onPlaybackStateChanged: READY" in l: log("READY: "+l)
            return True
        time.sleep(2)
    log("wait_ready TIMEOUT"); return False

def parse_time(s):
    if not s: return None
    parts = s.strip().split(":")
    try: v = 0
    except: return None
    try:
        for p in parts: v = v*60 + int(p)
    except ValueError: return None
    return v
def nodes(root): return list(root.iter()) if root is not None else []
def by_rid(root, rid): return [n for n in nodes(root) if n.get("resource-id","").endswith("/"+rid)]
def by_text(root, text): return [n for n in nodes(root) if n.get("text")==text]
def texts_with_bounds(root):
    return [(n.get("text"), n.get("bounds"), n.get("resource-id","")) for n in nodes(root) if n.get("text")]

def start_pgc(ep, season, title):
    sh(ADB+["shell","am","force-stop","com.wintersold1er.bilitv"], timeout=30)
    time.sleep(1)
    r = sh(ADB+["shell","am","start","-W","-n","com.wintersold1er.bilitv/.PlayerActivity",
                "--el","ep_id",str(ep),"--el","season_id",str(season),"--es","title",title], timeout=45)
    (LOGS/f"am-start-ep{ep}.txt").write_text((r.stdout or "")+"\n"+(r.stderr or ""))
    log(f"am start ep{ep}: rc={r.returncode}\n{r.stdout}")

def ka_loop(stop, pause, tick_lock, stats, slock):
    while not stop.is_set():
        if not pause.is_set():
            with slock: stats["att"]+=1
            r = adb_shell("input keyevent 19", timeout=10)
            if r.returncode==0:
                with slock: stats["ok"]+=1
        # wait in slices so pause/stop react promptly
        for _ in range(10):
            if stop.is_set(): return
            time.sleep(0.1)

def menu_capture(tag):
    """Pause (hidden-state CENTER), DOWN, keepalive, idle-window dump. <=3 attempts."""
    time.sleep(4)  # let HUD auto-hide so CENTER = togglePlayPause+showMenu
    for attempt in range(1,4):
        t = tag if attempt==1 else f"{tag}-r{attempt}"
        key("DPAD_CENTER", 0.5)          # pause + showMenu
        key("DPAD_DOWN", 0.4)            # menu focus move / reset hide timer
        stop, pause, tick_lock = threading.Event(), threading.Event(), threading.Lock()
        stats={"att":0,"ok":0}; slock=threading.Lock()
        th = threading.Thread(target=ka_loop, args=(stop,pause,tick_lock,stats,slock), daemon=True)
        th.start()
        try:
            shot(f"{t}-shot")
            pause.set(); locked = tick_lock.acquire(timeout=5)
            if locked:
                adb_shell("input keyevent 19", timeout=10)  # final keepalive resets 3s timer
                time.sleep(0.3)  # settle, no key injection -> idle window
            root, p = dump(t)
        finally:
            pause.clear()
            if locked: tick_lock.release()
            stop.set(); th.join(timeout=5)
            adb_shell("input keyevent 19", timeout=10)
        log(f"menu_capture {t}: ka ok={stats['ok']}/{stats['att']} settings={bool(by_rid(root,'btn_menu_settings'))}")
        if root is not None and by_rid(root, "btn_menu_settings"):
            return root
        if attempt<3: time.sleep(1.0)
    return None

def open_settings_more(tag):
    root = menu_capture(tag+"-menu")
    if root is None: return None
    anchor = by_rid(root, "btn_menu_settings")[0]
    m = re.match(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", anchor.get("bounds",""))
    if not m: log("btn_menu_settings no bounds"); return None
    cx, cy = (int(m.group(1))+int(m.group(3)))//2, (int(m.group(2))+int(m.group(4)))//2
    log(f"tap btn_menu_settings {anchor.get('bounds')} -> ({cx},{cy})")
    adb_shell(f"input tap {cx} {cy}", timeout=15); time.sleep(1.0)
    root1, _ = dump(tag+"-panel-main"); shot(tag+"-panel-main")
    key("DPAD_UP", 0.6)   # row0 wraps -> row4 更多 (single key, less loss risk)
    key("DPAD_CENTER", 0.6)                     # open secondary 更多 panel
    root2, _ = dump(tag+"-more"); shot(tag+"-more")
    for txt, b, rid in texts_with_bounds(root2):
        log(f"  more-node text={txt!r} bounds={b} rid={rid}")
    return root2

def poll_position(tag, max_rounds=14):
    """DPAD_DOWN (show menu) + dump each round; record tv_time_current + hint."""
    seq=[]
    for i in range(max_rounds):
        key("DPAD_DOWN", 0.25)
        root, _ = dump(f"{tag}-{i}")
        tc = by_rid(root, "tv_time_current")
        hint = by_rid(root, "tv_player_hint")
        cur = tc[0].get("text") if tc else None
        htxt = hint[0].get("text") if hint else None
        log(f"poll {tag}-{i}: tv_time_current={cur} ({parse_time(cur)}s) hint={htxt!r}")
        seq.append((i, cur, parse_time(cur), htxt))
        if parse_time(cur) is not None and parse_time(cur) >= 549:
            log(f"poll {tag}: reached >=549 at round {i}"); break
        time.sleep(0.5)
    return seq

def seek_right(n, interval=0.12):
    for _ in range(n):
        adb_shell("input keyevent 22", timeout=10); time.sleep(interval)
    log(f"DPAD_RIGHT x{n} (10s each) done")

def close_panels_and_resume():
    key("BACK", 0.4); key("BACK", 0.4); time.sleep(4.5)  # close more->main->close, let HUD hide
    key("DPAD_CENTER", 0.5)  # hidden-state: resume (togglePlayPause+showMenu)

def main():
    phase = sys.argv[1] if len(sys.argv)>1 else "row"
    sh(ADB+["shell","logcat","-c"], timeout=20)
    if phase == "row":
        start_pgc(276902, 28000, "907-verify-ep276902")
        if not wait_ready(): logcat_save("row-notready"); return
        time.sleep(2); logcat_save("row-ready")
        root = open_settings_more("907v-row")
        log("907 row present in more panel: " + str(bool(root and by_text(root, "跳过片头片尾"))))
        if root:
            for n in by_text(root, "跳过片头片尾"): log(f"907 ROW: text={n.get('text')} bounds={n.get('bounds')} rid={n.get('resource-id')}")
        logcat_save("row-more")
    elif phase == "seek":
        # Assumes player currently paused at early position from row phase.
        # Seek while paused: DPAD_RIGHT x44 (~+440s) then play, poll.
        seek_right(44)
        root,_ = dump("seek-after-seek44"); 
        tc = by_rid(root,"tv_time_current"); log("after seek44 (paused, menu may be hidden) tc=" + str(tc[0].get('text') if tc else None))
        key("DPAD_CENTER", 0.5)  # play
        seq = poll_position("seek-poll", max_rounds=16)
        with open(LOGS/"seek-seq.txt","w") as f:
            for r in seq: f.write(f"{r}\n")
        logcat_save("seek-done")
    elif phase == "seek-off":
        # Fresh launch (fresh Tracker), toggle 907 OFF first via panel, then seek+poll.
        start_pgc(276902, 28000, "907-verify-off")
        if not wait_ready(): logcat_save("off-notready"); return
        time.sleep(2)
        root = open_settings_more("907v-off")
        if root and by_text(root, "跳过片头片尾"):
            for _ in range(3): key("DPAD_DOWN", 0.6)  # idx0->idx3 = 907
            key("DPAD_CENTER", 0.5)  # toggle OFF
            time.sleep(0.5); root2,_ = dump("907v-off-toggled"); shot("907v-off-toggled")
            for txt,b,rid in texts_with_bounds(root2): log(f"  off-node {txt!r} {b}")
            logcat_save("off-toggled")
        else:
            log("OFF PHASE: 907 row not found, abort toggle"); logcat_save("off-norow")
        key("BACK", 0.5); key("BACK", 0.5)  # more->main, close panel
        time.sleep(4.5)  # HUD auto-hide
        # seek +440 while paused (no playback race):
        key("DPAD_CENTER", 0.6)  # hidden-state CENTER: pause if playing + showMenu
        time.sleep(4.5)  # HUD hide -> DPAD_RIGHT = Activity seekRelative
        seek_right(44)
        key("DPAD_CENTER", 0.5)  # play from ~440s+
        seq = poll_position("off-poll", max_rounds=20)
        with open(LOGS/"off-seq.txt","w") as f:
            for r in seq: f.write(f"{r}\n")
        logcat_save("off-done")
    elif phase == "restore-on":
        # Re-open panel, toggle 907 back ON, verify dump, leave ON.
        time.sleep(4.5); key("DPAD_CENTER", 0.5)  # pause if playing
        root = open_settings_more("907v-restore")
        if root and by_text(root, "跳过片头片尾"):
            for _ in range(3): key("DPAD_DOWN", 0.6)
            key("DPAD_CENTER", 0.6)
            time.sleep(0.5); root2,_ = dump("907v-restore-toggled"); shot("907v-restore-toggled")
            for txt,b,rid in texts_with_bounds(root2): log(f"  restore-node {txt!r} {b}")
        else: log("RESTORE: 907 row not found")
        logcat_save("restore-done")
    elif phase == "ugc":
        sh(ADB+["shell","am","force-stop","com.wintersold1er.bilitv"], timeout=30); time.sleep(1)
        r = sh(ADB+["shell","am","start","-W","-n","com.wintersold1er.bilitv/.PlayerActivity",
                    "--es","bvid","BV1wUUDzpEqh","--es","title","907-ugc-control"], timeout=45)
        (LOGS/"ugc-am-start.txt").write_text((r.stdout or "")+"\n"+(r.stderr or ""))
        log(f"ugc am start rc={r.returncode}")
        if wait_ready():
            time.sleep(3)
            key("DPAD_CENTER", 0.5)  # dismiss preview if present / pause
            time.sleep(2)
            root = menu_capture("ugc-menu")
            log("ugc more-panel attempt: " + str(bool(root)))
            logcat_save("ugc-done")
        else: logcat_save("ugc-notready")


def _more_row_value(root, label):
    """Value text node immediately after label node in dump order."""
    seq = [n for n in nodes(root) if n.get("text")]
    for i, n in enumerate(seq):
        if n.get("text") == label and i + 1 < len(seq):
            return seq[i+1].get("text"), seq[i+1].get("bounds"), n.get("bounds")
    return None, None, None

def phase_off2():
    sh(ADB+["shell","logcat","-c"], timeout=20)
    start_pgc(276902, 28000, "907-verify-off2")
    if not wait_ready(): logcat_save("off2-notready"); return
    time.sleep(2)
    root = menu_capture("907v-off2-menu")
    if root is None or not by_rid(root, "btn_menu_settings"):
        log("off2: menu capture failed"); logcat_save("off2-nomenu"); return
    anchor = by_rid(root, "btn_menu_settings")[0]
    m = re.match(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", anchor.get("bounds",""))
    cx, cy = (int(m.group(1))+int(m.group(3)))//2, (int(m.group(2))+int(m.group(4)))//2
    adb_shell(f"input tap {cx} {cy}", timeout=15); time.sleep(1.5)
    dump("907v-off2-panel-main"); shot("907v-off2-panel-main")
    for _ in range(4): key("DPAD_DOWN", 1.2)   # sel0 -> sel4 更多
    key("DPAD_CENTER", 1.2)
    root2, _ = dump("907v-off2-more"); shot("907v-off2-more")
    log(f"off2 more: 907 present={bool(by_text(root2, '跳过片头片尾'))} value={_more_row_value(root2, '跳过片头片尾')}")
    if not by_text(root2, "跳过片头片尾"):
        logcat_save("off2-norow"); return
    for _ in range(3): key("DPAD_DOWN", 1.2)   # idx0 -> idx3 907
    key("DPAD_CENTER", 1.2)                    # toggle OFF
    root3, _ = dump("907v-off2-toggled"); shot("907v-off2-toggled")
    log(f"off2 after toggle: 907 value={_more_row_value(root3, '跳过片头片尾')}")
    logcat_save("off2-toggled")
    key("BACK", 0.8); key("BACK", 0.8); time.sleep(4.5)
    key("DPAD_CENTER", 0.8)   # hidden-state: pause (if playing) + showMenu
    time.sleep(4.5)           # HUD hide
    seek_right(44)            # paused, hidden-state RIGHT = seekRelative +10s
    key("DPAD_CENTER", 0.8)   # play
    seq = poll_position("off2-poll", max_rounds=20)
    with open(LOGS/"off2-seq.txt","w") as f:
        for r in seq: f.write(f"{r}\n")
    logcat_save("off2-done")

def phase_off2_seek():
    """Assumes: 907 toggled OFF, more panel open, player paused early."""
    key("BACK", 1.5); time.sleep(3); key("BACK", 1.5); time.sleep(4.5)
    key("DPAD_CENTER", 1.0)   # hidden-state: pause (if playing) + showMenu
    time.sleep(4.5)           # HUD hide
    seek_right(44)
    key("DPAD_CENTER", 1.0)   # play
    seq = poll_position("off2-poll", max_rounds=20)
    with open(LOGS/"off2-seq.txt","w") as f:
        for r in seq: f.write(f"{r}\n")
    logcat_save("off2-done")

if __name__ == "__main__":
    if len(sys.argv) > 1 and sys.argv[1] == "off2":
        phase_off2()
    elif len(sys.argv) > 1 and sys.argv[1] == "off2-seek":
        phase_off2_seek()
    else:
        main()
