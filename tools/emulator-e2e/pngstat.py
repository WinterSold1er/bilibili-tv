#!/usr/bin/env python3
"""pngstat.py — bilibili-tv 模拟器 E2E 巡检（tools/emulator-e2e/）截图像素断言模块。

语义承自 tools/tv-e2e/sweeps/pngstat.py（TCL 真机版），按 redroid 模拟器适配：
screencap 输出本就是干净 PNG（无固件 banner），不再做 banner 剥离叙事，但保留
魔数/IEND 完整性校验——「PNG 合法 ≠ 画面正常」的黑白屏判据完整保留。

依赖 PIL + numpy；缺失时显式报错退出非零——绝不静默放行假数据。

子命令（stdout 机器可读；退出码 0=PASS/成功，1=FAIL，2=错误，3=用法）：
  stats  FILE                    全图亮度统计 JSON（width/height/mean/stddev/min/max）
  region FILE X0 Y0 X1 Y1        区域亮度统计 JSON（越界钳制，x1<x0 交换）
  diff   FILE_A FILE_B           MEANDIFF=.. MAXDIFF=.. CHANGEDFRAC=..
  check  FILE --not-blank        黑白屏判据：均匀(std<1)/过曝(mean>=250)/
                                 暗且低离散(mean<=5 且 std<=10) → FAIL，其余 PASS
  --selftest                     合成 PNG 自测断言栈（不碰设备）

亮度：PIL convert("L")，ITU-R 601-2。run_round.py 直接 import 本模块函数。
"""
import json
import sys

MEAN_MIN = 5.0
MEAN_MAX = 250.0
STD_MIN = 1.0
BLACK_STD_MAX = 10.0   # 暗屏判定的离散上限：真黑屏/空白屏是均匀或近似均匀；
                      # 暗色主题但含内容的页面实测 std≈20-24，不得误杀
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
    """加载 PNG → uint16 灰度数组。魔数/完整性/PIL 解码失败都显式报错（rc=2）。"""
    np, Image = load_deps()
    try:
        with open(path, "rb") as f:
            head = f.read(8)
            f.seek(0)
            if head != b"\x89PNG\r\n\x1a\n":
                err(f"{path} 不是合法 PNG（魔数缺失）——screencap 输出可能被截断/污染")
            data = f.read()
    except OSError as e:
        err(f"无法读取 {path}: {e}")
    if len(data) < 70 or b"IEND" not in data[-64:]:
        # 70B ≈ 最小合法 PNG（魔数 8 + IHDR 25 + IEND 12 + 冗余）；合成小图可能极小，
        # 阈值只拦「明显截断」，完整性由 IEND + PIL 解码双重兜底。
        err(f"{path} PNG 数据不完整（{len(data)} 字节，缺少 IEND 结尾），截图被截断")
    try:
        import io
        im = Image.open(io.BytesIO(data))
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


def check_luma(a):
    """黑白屏判据核心（与 tv-e2e fix-sweep-black-criterion 同语义）。

    真黑屏/空白屏的本质是「均匀」（std≈0）或「暗且近均匀」（std<=BLACK_STD_MAX）。
    暗色主题稀疏内容页（mean≈2-5、std≈17-24）是正常渲染，不得误判。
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


def check_not_blank(path):
    """→ (verdict, detail_str)。VERDICT=PASS|FAIL mean=.. stddev=..[ reason=..]"""
    np, _ = load_deps()
    a = load_luma(path)
    verdict, mean, std, reason = check_luma(a)
    detail = f"VERDICT={verdict} mean={mean:.3f} stddev={std:.3f}"
    if reason:
        detail += f" reason={reason}"
    return verdict, detail


def region_stats(path, x0, y0, x1, y1):
    """区域亮度统计 → dict（越界钳制；无交集抛 ValueError）。"""
    np, _ = load_deps()
    a = load_luma(path)
    h, w = a.shape
    x0, x1 = sorted((int(x0), int(x1)))
    y0, y1 = sorted((int(y0), int(y1)))
    cx0, cy0 = max(0, x0), max(0, y0)
    cx1, cy1 = min(w, x1), min(h, y1)
    if cx1 <= cx0 or cy1 <= cy0:
        raise ValueError(f"区域 ({x0},{y0})-({x1},{y1}) 与图像 {w}x{h} 无交集")
    crop = a[cy0:cy1, cx0:cx1]
    d = stats_dict(np, crop)
    d.update({"x0": cx0, "y0": cy0, "x1": cx1, "y1": cy1, "pixels": int(crop.size)})
    return d


def mean_diff(pa, pb):
    """两图亮度差 → dict(meandiff, maxdiff, changedfrac)。尺寸不一致抛 ValueError。"""
    np, _ = load_deps()
    a = load_luma(pa).astype(np.int16)
    b = load_luma(pb).astype(np.int16)
    if a.shape != b.shape:
        raise ValueError(f"分辨率不一致: {pa} {a.shape[::-1]} vs {pb} {b.shape[::-1]}")
    d = np.abs(a - b)
    return {
        "meandiff": round(float(d.mean()), 3),
        "maxdiff": int(d.max()),
        "changedfrac": round(float((d > CHANGED_DELTA).mean()), 4),
    }


# ------------------------------------------------------------------ CLI

def cmd_stats(path):
    np, _ = load_deps()
    print(json.dumps(stats_dict(np, load_luma(path)), ensure_ascii=False))


def cmd_region(path, x0, y0, x1, y1):
    try:
        print(json.dumps(region_stats(path, x0, y0, x1, y1), ensure_ascii=False))
    except ValueError as e:
        err(str(e))


def cmd_diff(pa, pb):
    try:
        d = mean_diff(pa, pb)
    except ValueError as e:
        err(str(e))
    print(f"MEANDIFF={d['meandiff']} MAXDIFF={d['maxdiff']} CHANGEDFRAC={d['changedfrac']}")


def cmd_check(path):
    verdict, detail = check_not_blank(path)
    print(detail)
    sys.exit(0 if verdict == "PASS" else 1)


def cmd_selftest():
    """合成 PNG 自测断言栈（不碰设备）。全部通过 exit 0，否则 exit 1。"""
    import os
    import tempfile
    np, Image = load_deps()
    tmp = tempfile.mkdtemp(prefix="emu-pngstat-selftest-")

    def mk(name, arr):
        p = os.path.join(tmp, name)
        Image.fromarray(arr.astype(np.uint8), mode="L").convert("RGB").save(p)
        return p

    black = mk("black.png", np.zeros((64, 64)))
    white = mk("white.png", np.full((64, 64), 255))
    flat = mk("flat.png", np.full((64, 64), 128))
    g1 = mk("g1.png", np.tile(np.arange(64, dtype=np.uint8), (64, 1)))
    g2 = mk("g2.png", np.tile(np.arange(64, dtype=np.uint8)[::-1], (64, 1)))
    # 暗色主题稀疏内容页（mean≈2.4/std≈17 → 须 PASS）与含稀疏噪声黑屏（须 FAIL）
    dp = np.zeros((64, 64), dtype=np.uint16)
    dp.reshape(-1)[:82] = 120
    darkpage = mk("darkpage.png", dp)
    nb = np.zeros((64, 64), dtype=np.uint16)
    nb.reshape(-1)[::256] = 120
    noisyblack = mk("noisyblack.png", nb)

    checks = []

    def expect(label, ok, info=""):
        checks.append(bool(ok))
        print(f"  [{'OK' if ok else 'BAD'}] {label} {info}")

    def verdict_of(path):
        v, detail = check_not_blank(path)
        return v, detail

    v, d = verdict_of(black)
    expect("check 纯黑 → FAIL", v == "FAIL", d)
    v, d = verdict_of(white)
    expect("check 纯白 → FAIL", v == "FAIL", d)
    v, d = verdict_of(flat)
    expect("check 均匀灰(std<1) → FAIL", v == "FAIL", d)
    v, d = verdict_of(g1)
    expect("check 渐变 → PASS", v == "PASS", d)
    v, d = verdict_of(darkpage)
    expect("check 暗色主题稀疏内容页 → PASS", v == "PASS", d)
    v, d = verdict_of(noisyblack)
    expect("check 黑屏含稀疏噪声 → FAIL", v == "FAIL", d)

    d12 = mean_diff(g1, g2)
    expect("diff(g1,g2) meandiff>10", d12["meandiff"] > 10, str(d12))
    d11 = mean_diff(g1, g1)
    expect("diff(g1,g1) meandiff==0", d11["meandiff"] == 0.0, str(d11))
    try:
        mean_diff(g1, black)  # 同尺寸不抛；构造异尺寸验证
        ok = False
    except ValueError:
        ok = True
    small = mk("small.png", np.zeros((32, 32)))
    try:
        mean_diff(g1, small)
        ok = False
    except ValueError:
        ok = True
    expect("diff 异尺寸 → ValueError", ok)

    rs = region_stats(g1, 0, 0, 32, 64)
    expect("region(g1,0,0,32,64) 宽32像素2048", rs["width"] == 32 and rs["pixels"] == 2048, str(rs))
    st = json.loads(json.dumps(stats_dict(np, load_luma(g1))))
    expect("stats(g1) mean≈31.5", abs(st["mean"] - 31.5) < 0.5, str(st))

    bad = os.path.join(tmp, "bad.png")
    with open(bad, "wb") as f:
        f.write(b"not a png at all")
    try:
        load_luma(bad)
        ok = False
    except SystemExit as e:
        ok = (e.code == 2)
    expect("load_luma(非法PNG) → SystemExit 2", ok)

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