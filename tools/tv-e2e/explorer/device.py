#!/usr/bin/env python3
"""device.py — 真机 adb 通道封装（所有设备操作在 tvlock 持锁进程内执行）。

* 只操作显式 serial（默认 127.0.0.1:15555，可用 TV_ADB_SERIAL 覆盖），绝不触碰
  emulator-5554 / emulator-5556。
* 启动入口由 explorer.py 自动通过 tools/tv-e2e/tvlock.sh 重新执行自身，整个探索会话
  持有 /tmp/tv-device.lock，避免多条 adb 命令之间被其他成员插入操作。
* 采集分两步：系统快照（dumpsys window / activity activities / activity top）与
  uiautomator dump（非播放页，带超时；播放器/直播 skip 由上层决定）。
"""
from __future__ import annotations

import os
import re
import subprocess
import time
from typing import Any, Dict, List, Optional, Sequence, Tuple

DEFAULT_SERIAL = "127.0.0.1:15555"
TARGET_PACKAGE = "com.wintersold1er.bilitv"

KEYCODES: Dict[str, int] = {
    "UP": 19,
    "DOWN": 20,
    "LEFT": 21,
    "RIGHT": 22,
    "CENTER": 23,
    "BACK": 4,
    "MENU": 82,
}
KEY_ALIASES = {
    "DPAD_UP": "UP",
    "DPAD_DOWN": "DOWN",
    "DPAD_LEFT": "LEFT",
    "DPAD_RIGHT": "RIGHT",
    "DPAD_CENTER": "CENTER",
    "OK": "CENTER",
    "ENTER": "CENTER",
}

# 按键后动画/页面切换的基础静置时间（秒）；实际可按场景覆盖。
DEFAULT_SETTLE = {
    "UP": 0.45,
    "DOWN": 0.45,
    "LEFT": 0.45,
    "RIGHT": 0.45,
    "CENTER": 0.7,
    "BACK": 0.6,
    "MENU": 0.5,
}


class DeviceError(RuntimeError):
    pass


def normalize_key(key: str) -> str:
    k = (key or "").strip().upper()
    if k in KEY_ALIASES:
        k = KEY_ALIASES[k]
    if k not in KEYCODES:
        raise ValueError("unsupported key: %r" % (key,))
    return k


class AdbDevice:
    """对目标电视 serial 的最小 adb 封装（直接调用 adb -s SERIAL）。"""

    def __init__(
        self,
        serial: Optional[str] = None,
        package: str = TARGET_PACKAGE,
        adb_bin: str = "adb",
        shell_timeout: float = 8.0,
        ui_timeout: float = 6.0,
    ) -> None:
        self.serial = serial or os.environ.get("TV_ADB_SERIAL") or DEFAULT_SERIAL
        self.package = package
        self.adb_bin = adb_bin
        self.shell_timeout = shell_timeout
        self.ui_timeout = ui_timeout
        self._remote_ui = "/sdcard/tv_explorer_ui.xml"

    # ------------------------------------------------------------------ low level
    def _run(
        self,
        args: Sequence[str],
        *,
        timeout: float,
        binary: bool = False,
    ) -> subprocess.CompletedProcess:
        cmd = [self.adb_bin, "-s", self.serial, *args]
        try:
            return subprocess.run(
                cmd,
                stdout=subprocess.PIPE,
                stderr=subprocess.PIPE,
                timeout=timeout,
                text=not binary,
                encoding=None if binary else "utf-8",
                errors=None if binary else "replace",
            )
        except FileNotFoundError as exc:
            raise DeviceError("adb not found: %s" % exc) from exc
        except subprocess.TimeoutExpired as exc:
            raise TimeoutError("adb command timed out after %.1fs: %s" % (timeout, " ".join(cmd))) from exc

    def shell(self, command: str, timeout: Optional[float] = None) -> str:
        cp = self._run(
            ["shell", command], timeout=timeout or self.shell_timeout
        )
        out = cp.stdout or ""
        if cp.returncode != 0:
            err = (cp.stderr or "").strip()
            raise DeviceError(
                "adb shell failed rc=%s: %s (%s)"
                % (cp.returncode, command[:120], err[:200])
            )
        return out.replace("\r", "")

    def is_online(self) -> bool:
        cp = self._run(["get-state"], timeout=5.0)
        return cp.returncode == 0 and (cp.stdout or "").strip() == "device"

    # ------------------------------------------------------------------ capture
    def capture_raw(self) -> Dict[str, Any]:
        """一次 shell 调用带回 window/activities/top 三份文本，避免三次往返。"""
        combined = (
            "echo __EXP_WIN__; dumpsys window | grep -E 'mCurrentFocus|mFocusedApp'; "
            "echo __EXP_ACT__; dumpsys activity activities | grep -E 'mResumedActivity' | head -5; "
            "echo __EXP_TOP__; dumpsys activity top"
        )
        errors: List[str] = []
        for attempt in range(2):
            try:
                out = self.shell(combined, timeout=self.shell_timeout + 2.0)
            except (DeviceError, TimeoutError) as exc:
                errors.append(str(exc))
                time.sleep(0.4)
                continue
            if "__EXP_WIN__" in out and "__EXP_ACT__" in out and "__EXP_TOP__" in out:
                win_part, rest = out.split("__EXP_WIN__", 1)[1].split("__EXP_ACT__", 1)
                act_part, top_part = rest.split("__EXP_TOP__", 1)
                return {
                    "window": win_part,
                    "activities": act_part,
                    "top": top_part,
                    "errors": errors,
                }
            errors.append("capture_raw markers missing (attempt %d)" % (attempt + 1))
        # 回退：逐条命令（某些固件 shell 管道行为异常时）
        try:
            win = self.shell("dumpsys window | grep -E 'mCurrentFocus|mFocusedApp'")
            act = self.shell("dumpsys activity activities | grep -E 'mResumedActivity' | head -5")
            top = self.shell("dumpsys activity top", timeout=self.shell_timeout + 2.0)
            return {"window": win, "activities": act, "top": top, "errors": errors}
        except (DeviceError, TimeoutError) as exc:
            errors.append(str(exc))
            raise DeviceError("capture_raw failed: %s" % "; ".join(errors[-2:]))

    def ui_dump(self, timeout: Optional[float] = None) -> Optional[str]:
        """uiautomator dump 并取回 XML；超时/未生成/无 XML 返回 None（绝不抛异常中断采集）。"""
        cmd = (
            "uiautomator dump %s >/dev/null 2>&1; "
            "cat %s 2>/dev/null; rm -f %s"
            % (self._remote_ui, self._remote_ui, self._remote_ui)
        )
        try:
            cp = self._run(
                ["shell", cmd], timeout=timeout or self.ui_timeout
            )
        except TimeoutError:
            return None
        out = (cp.stdout or "").replace("\r", "")
        if "<hierarchy" not in out:
            return None
        return out

    # ------------------------------------------------------------------ input
    def send_key(self, key: str) -> Tuple[bool, str]:
        k = normalize_key(key)
        code = KEYCODES[k]
        try:
            cp = self._run(["shell", "input", "keyevent", str(code)], timeout=4.0)
        except (DeviceError, TimeoutError) as exc:
            return False, str(exc)
        if cp.returncode != 0:
            return False, (cp.stderr or "").strip()[:200]
        return True, ""

    def long_press(self, key: str = "CENTER") -> Tuple[bool, str]:
        k = normalize_key(key)
        code = KEYCODES[k]
        try:
            cp = self._run(
                ["shell", "input", "keyevent", "--longpress", str(code)],
                timeout=5.0,
            )
        except (DeviceError, TimeoutError) as exc:
            return False, str(exc)
        if cp.returncode != 0:
            return False, (cp.stderr or "").strip()[:200]
        return True, ""

    # ------------------------------------------------------------------ crash channel
    def dropbox_snapshot(self, package: Optional[str] = None) -> Dict[str, Any]:
        """通过可用通道 dropbox 采集目标包崩溃条目（logcat/crash 缓冲在本固件不可信）。"""
        package = package or self.package
        result: Dict[str, Any] = {
            "available": False,
            "total_entries": 0,
            "target_count": 0,
            "target_sections": [],
            "error": "",
        }
        try:
            head = self.shell("dumpsys dropbox", timeout=6.0)
        except (DeviceError, TimeoutError) as exc:
            result["error"] = "dumpsys dropbox failed: %s" % exc
            return result
        m = re.search(r"Drop box contents:\s*(\d+)", head)
        if not m:
            result["error"] = "dropbox unavailable: %s" % head.strip().splitlines()[:1]
            return result
        result["available"] = True
        result["total_entries"] = int(m.group(1))
        try:
            full = self.shell("dumpsys dropbox --print", timeout=12.0)
        except (DeviceError, TimeoutError) as exc:
            result["error"] = "dumpsys dropbox --print failed: %s" % exc
            return result
        sections = [s.strip() for s in full.split("=" * 40) if s.strip()]
        matched = [s for s in sections if ("Process: %s" % package) in s]
        result["target_count"] = len(matched)
        result["target_sections"] = matched
        return result


def device_capture_with_ui(
    device: AdbDevice,
    *,
    skip_ui_activities: Sequence[str] = ("PlayerActivity",),
) -> Tuple[Dict[str, Any], Optional[str]]:
    """采集原始系统快照；非播放页再做 uiautomator dump。返回 (raw, ui_xml)。

    播放器/直播只取 View Hierarchy（避免 uiautomator 对 Surface 失明或等待 idle 超时）。
    """
    raw = device.capture_raw()
    # 轻量判断当前是否是播放器：从 top 文本中的 bilitv 目标 section 看是否 PlayerActivity
    m = re.search(
        r"mResumedActivity:\s*ActivityRecord\{[0-9a-f]+\s+u\d+\s+(\S+)",
        raw.get("activities", ""),
    )
    comp = m.group(1) if m else ""
    is_player = any(comp.endswith("." + a) or comp.endswith("/." + a) for a in skip_ui_activities)
    if not comp:
        # 没有 mResumedActivity 行时，若 View Hierarchy 仅/包含 PlayerActivity 也按播放器处理
        is_player = any(
            ("ACTIVITY " + TARGET_PACKAGE + "/." + a) in top
            or ("ACTIVITY " + TARGET_PACKAGE + "/" + a) in top
            for a in skip_ui_activities
        ) and "MainActivity" not in top
    ui_xml = None if is_player else device.ui_dump()
    return raw, ui_xml
