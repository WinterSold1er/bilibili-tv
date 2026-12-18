#!/usr/bin/env python3
"""pngstat.py — bilibili-tv 实机 E2E 巡检的截图像素断言工具（sweep.sh 专用）。

依赖 PIL + numpy（本机已验证：PIL 13.0.0 / numpy 2.5.4）。依赖缺失时显式报错
退出非零——绝不静默放行假数据。

子命令（stdout 均为机器可读单行/JSON；退出码 0=PASS/成功，1=FAIL，2=错误）：
  stats  FILE                    全图亮度统计（JSON: width/height/mean/stddev/min/max）
  region FILE X0 Y0 X1 Y1        区域亮度统计（JSON；坐标越界自动钳制，x1<x0 自动交换）
  diff   FILE_A FILE_B           两图亮度差：MEANDIFF=<float> MAXDIFF=<int> CHANGEDFRAC=<float>
                                 （CHANGEDFRAC = 亮度差 > 8/255 的像素占比）
   check  FILE --not-blank        黑白屏判据：均匀(std<1)/过曝(mean>=250)/
                                  暗且低离散(mean<=5 且 std<=10) → FAIL，其余 PASS
                                  （启发式；输出 VERDICT=PASS|FAIL mean=.. stddev=..）

亮度定义：PIL convert("L")，ITU-R 601-2（L = 0.299R + 0.587G + 0.114B）。
截图来源为 TCL 固件 screencap（1920x1080 8-bit RGBA），已由 tvscreen.sh 剥离
固件 banner；本工具拒绝非 PNG（魔数缺失时报错并提示先经 tvscreen.sh 处理）。
"""
import sys

MEAN_MIN = 5.0
MEAN_MAX = 250.0
STD_MIN = 1.0
BLACK_STD_MAX = 10.0   # 暗屏判定的离散上限：真黑屏/空白屏是均匀或近似均匀（std≈0~7）；
                      # 暗色主题但含内容的页面实测 std≈20-24（关于页/协议页），不得误杀
CHANGED_DELTA = 8


def err(msg):
    print(f"ERROR: {msg}", file=sys.stderr)
    sys.exit(2)


def load_deps():
    try:
        import numpy as np
        from PIL import Image
        return np, Image
    except ImportError as e:
        err(f"缺少依赖: {e}（需要 pillow + numpy；pip install pillow numpy）")


def load_luma(path):
    np, Image = load_deps()
    try:
        with open(path, "rb") as f:
            if f.read(8) != b"\x89PNG\r\n\x1a\n":
                err(f"{path} 不是合法 PNG（魔数缺失）——固件 banner 未剥离？先经 tvscreen.sh 处理")
    except OSError as e:
        err(f"无法读取 {path}: {e}")
    try:
        im = Image.open(path)
        im.load()
    except Exception as e:
        err(f"PIL 无法解码 {path}: {e}")
    if im.mode not in ("L", "RGB", "RGBA", "P"):
        im = im.convert("RGB")
    return np.asarray(im.convert("L"), dtype=np.uint16)


def stats_dict(np, a):
    return {
        "width": int(a.shape[1]),
        "height": int(a.shape[0]),
        "mean": round(float(a.mean()), 3),
        "stddev": round(float(a.std()), 3),
        "min": int(a.min()),
        "max": int(a.max()),
    }


def cmd_stats(path):
    import json
    np, _ = load_deps()
    print(json.dumps(stats_dict(np, load_luma(path)), ensure_ascii=False))


def cmd_region(path, x0, y0, x1, y1):
    import json
    np, _ = load_deps()
    a = load_luma(path)
    h, w = a.shape
    x0, x1 = sorted((x0, x1))
    y0, y1 = sorted((y0, y1))
    cx0, cy0 = max(0, x0), max(0, y0)
    cx1, cy1 = min(w, x1), min(h, y1)
    if cx1 <= cx0 or cy1 <= cy0:
        err(f"区域 ({x0},{y0})-({x1},{y1}) 与图像 {w}x{h} 无交集")
    crop = a[cy0:cy1, cx0:cx1]
    d = stats_dict(np, crop)
    d.update({"x0": cx0, "y0": cy0, "x1": cx1, "y1": cy1,
              "pixels": int(crop.size)})
    print(json.dumps(d, ensure_ascii=False))


def cmd_diff(pa, pb):
    np, _ = load_deps()
    a = load_luma(pa).astype(np.int16)
    b = load_luma(pb).astype(np.int16)
    if a.shape != b.shape:
        err(f"分辨率不一致: {pa} {a.shape[::-1]} vs {pb} {b.shape[::-1]}（diff 要求同尺寸）")
    d = np.abs(a - b)
    changed = float((d > CHANGED_DELTA).mean())
    print(f"MEANDIFF={float(d.mean()):.3f} MAXDIFF={int(d.max())} CHANGEDFRAC={changed:.4f}")


def cmd_check(path):
    np, _ = load_deps()
    a = load_luma(path)
    verdict, mean, std, reason = check_luma(a)
    print(f"VERDICT={verdict} mean={mean:.3f} stddev={std:.3f}"
          + (f" reason={reason}" if reason else ""))
    sys.exit(0 if verdict == "PASS" else 1)


def check_luma(a):
    """黑白屏判据核心（供 cmd_check 与 --selftest 共用）。

    fix-sweep-black-criterion (2026-12-15 验收轮)：旧判据仅用 mean 下限
    （mean<=MEAN_MIN → near-pure-black），把暗色主题、内容稀疏的页面误判为黑屏——
    实测关于页/用户协议页 mean≈4.3-4.6、stddev≈23-24，截图证实完整渲染（标题/正文/
    按钮全部可见），属判据标定错误而非 App 缺陷。真黑屏/空白屏的本质是「均匀」
    （std≈0）或「暗且近均匀」（std≤BLACK_STD_MAX）。新判据检测力不降：纯黑(std=0)、
    均匀灰、含稀疏噪声的黑屏(mean≤5 且 std≤10)仍全部 FAIL。
    """
    mean = float(a.mean())
    std = float(a.std())
    if std < STD_MIN:
        return "FAIL", mean, std, "uniform(std<1)"
    if mean >= MEAN_MAX:
        return "FAIL", mean, std, "near-pure-white"
    if mean <= MEAN_MIN and std <= BLACK_STD_MAX:
        return "FAIL", mean, std, "near-pure-black"
    return "PASS", mean, std, ""


def cmd_selftest():
    """本地合成 PNG 自测断言栈（不碰设备）。全部通过 exit 0，否则 exit 1。"""
    import os
    import tempfile
    np, Image = load_deps()
    tmp = tempfile.mkdtemp(prefix="pngstat-selftest-")

    def mk(name, arr):
        p = os.path.join(tmp, name)
        Image.fromarray(arr.astype(np.uint8), mode="L").convert("RGB").save(p)
        return p

    black = mk("black.png", np.zeros((64, 64)))
    white = mk("white.png", np.full((64, 64), 255))
    flat = mk("flat.png", np.full((64, 64), 128))
    g1 = mk("g1.png", np.tile(np.arange(64, dtype=np.uint8), (64, 1)))
    g2 = mk("g2.png", np.tile(np.arange(64, dtype=np.uint8)[::-1], (64, 1)))
    # fix-sweep-black-criterion：暗色主题稀疏内容页（实测 mean≈2.4/std≈17 → 须 PASS）
    # 与含稀疏噪声的黑屏（mean≈0.5/std≈7.5 → 须 FAIL near-pure-black）。
    dp = np.zeros((64, 64), dtype=np.uint16)
    dp.reshape(-1)[:82] = 120
    darkpage = mk("darkpage.png", dp)
    nb = np.zeros((64, 64), dtype=np.uint16)
    nb.reshape(-1)[::256] = 120
    noisyblack = mk("noisyblack.png", nb)

    checks = []

    def run(label, expect_pass, fn):
        try:
            fn()
            actual = True
            detail = ""
        except SystemExit as e:
            actual = (e.code == 0)
            detail = f"exit={e.code}"
        except Exception as e:  # noqa: BLE001
            actual = False
            detail = f"exception={e}"
        ok = (actual == expect_pass)
        checks.append(ok)
        print(f"  [{'OK' if ok else 'BAD'}] {label} (期望{'PASS' if expect_pass else 'FAIL'}: {detail})")

    # 黑白屏判据
    run("check 纯黑 → FAIL", False, lambda: cmd_check(black))
    run("check 纯白 → FAIL", False, lambda: cmd_check(white))
    run("check 均匀灰(std<1) → FAIL", False, lambda: cmd_check(flat))
    run("check 渐变 → PASS", True, lambda: cmd_check(g1))
    run("check 暗色主题稀疏内容页(mean≈2.4,std≈17) → PASS", True, lambda: cmd_check(darkpage))
    run("check 黑屏含稀疏噪声(mean≈0.5,std≈7.5) → FAIL", False, lambda: cmd_check(noisyblack))
    # 判据核心直接验证
    v, mean, std, reason = check_luma(np.zeros((8, 8), dtype=np.uint16))
    ok = v == "FAIL" and reason == "uniform(std<1)"
    checks.append(ok)
    print(f"  [{'OK' if ok else 'BAD'}] check_luma(纯黑) verdict={v} reason={reason}")
    v, mean, std, reason = check_luma(dp)
    ok = v == "PASS"
    checks.append(ok)
    print(f"  [{'OK' if ok else 'BAD'}] check_luma(暗色内容页) verdict={v} mean={mean:.2f} std={std:.1f}")
    v, mean, std, reason = check_luma(nb)
    ok = v == "FAIL" and reason == "near-pure-black"
    checks.append(ok)
    print(f"  [{'OK' if ok else 'BAD'}] check_luma(稀疏噪声黑屏) verdict={v} reason={reason}")
    # diff / region / stats（经子进程调用真实 CLI）
    import subprocess
    def cli(*args):
        r = subprocess.run([sys.executable, os.path.abspath(__file__), *args],
                           capture_output=True, text=True)
        if r.returncode != 0:
            raise RuntimeError(f"rc={r.returncode} {r.stderr.strip()}")
        return r.stdout.strip()
    out = cli("diff", g1, g2)
    md = float(out.split()[0].split("=")[1])
    ok = md > 10
    checks.append(ok)
    print(f"  [{'OK' if ok else 'BAD'}] diff(g1,g2) MEANDIFF={md} (>10 期望)")
    out = cli("diff", g1, g1)
    md0 = float(out.split()[0].split("=")[1])
    ok = md0 == 0.0
    checks.append(ok)
    print(f"  [{'OK' if ok else 'BAD'}] diff(g1,g1) MEANDIFF={md0} (==0 期望)")
    import json as _json
    out = _json.loads(cli("region", g1, "0", "0", "32", "64"))
    ok = out["width"] == 32 and out["pixels"] == 32 * 64
    checks.append(ok)
    print(f"  [{'OK' if ok else 'BAD'}] region(g1,0,0,32,64) {out}")
    out = _json.loads(cli("stats", g1))
    ok = abs(out["mean"] - 31.5) < 0.5
    checks.append(ok)
    print(f"  [{'OK' if ok else 'BAD'}] stats(g1) mean={out['mean']} (~31.5 期望)")
    # 非法输入 → exit 2
    bad = os.path.join(tmp, "bad.png")
    with open(bad, "wb") as f:
        f.write(b"not a png at all")
    r = subprocess.run([sys.executable, os.path.abspath(__file__), "stats", bad],
                       capture_output=True, text=True)
    ok = r.returncode == 2
    checks.append(ok)
    print(f"  [{'OK' if ok else 'BAD'}] stats(非法PNG) rc={r.returncode} (==2 期望)")
    n_ok = sum(checks)
    print(f"SELFTEST: {n_ok}/{len(checks)} 通过 → {tmp}")
    sys.exit(0 if n_ok == len(checks) else 1)


def usage():
    print(__doc__, file=sys.stderr)
    sys.exit(3)


def main(argv):
    if len(argv) < 2:
        usage()
    cmd = argv[1]
    if cmd == "--selftest":
        cmd_selftest()
    elif cmd == "stats" and len(argv) == 3:
        cmd_stats(argv[2])
    elif cmd == "region" and len(argv) == 7:
        try:
            x0, y0, x1, y1 = (int(v) for v in argv[3:7])
        except ValueError:
            err(f"region 坐标必须是整数: {argv[3:7]}")
        cmd_region(argv[2], x0, y0, x1, y1)
    elif cmd == "diff" and len(argv) == 4:
        cmd_diff(argv[2], argv[3])
    elif cmd == "check" and len(argv) == 4 and argv[3] == "--not-blank":
        cmd_check(argv[2])
    else:
        usage()


if __name__ == "__main__":
    main(sys.argv)
