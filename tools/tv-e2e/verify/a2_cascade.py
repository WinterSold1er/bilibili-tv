#!/usr/bin/env python3
"""a2_cascade.py — A2 断言：降级机制证据（metrics 级联）评估器。

A2 是 verify_fallback.sh 的确定性「机制触发」断言：用 dumpsys media.metrics
的 before/after diff 证明 app 降级级联真实触发过。⚠ 它证明的是「机制触发」，
不是「用户可见提示出现」——后者是断言 A（提示文案捕获），两者在
verify_fallback 报告中分开输出，绝不互相顶替。

证据源（并集，按 record id 去重）：
  1) repro 证据目录：diff(metrics-before.txt, metrics-after.txt) 与每个
     diff(metrics-before.txt, metrics-poll-*.txt) 的 '>' 新增行；
  2) 本观察窗：diff(metrics-fb-start.txt, metrics-fb-end.txt) 的 '>' 新增行。
     （--skip-repro 复用复现态时级联多发生在复现阶段、fb 窗 diff 常为空，
      故 repro 源是主证据源；两源取并集覆盖"级联晚触发"情形。）

判据（r5 修订——引入 ts 批次规则，修掉「初始音频被误标为重准备」假阳性）：
  metrics 记录形态 [ver:kind:rid:..:..:..:pid:f8:ts:state:attrs]，ts 为记录
  创建时刻（纳秒）。失败条目 = 首个 video+errcode 条目（初始 HEVC）。
  初始播放设置批次 = 与失败条目同 ts 秒创建的记录（视频解码器+音频轨+音频
  解码器同秒创建是 prepare 的固有形态，实测 repro-20261215-1646xx/1648xx）。
  级联证据 = 失败之后新创建的记录：
    核心（任一即 PASS）：
      (a) 第二个视频解码器实例：同 pid、rid≠失败 rid、**ts ≥ 失败 ts**
          （同秒创建的 AVC 尝试实测存在——repro-164608 rid=1038 ts=失败秒；
           级联重准备不可能早于失败，故 ≥ 安全）。按 codec/mime/宽高标注
          「同档换编码 / 降档换分辨率 / 同规格重准备」。
    辅助（核心无证据时补充，任一即 PASS）：
      (b) 音频重准备：同 pid 音频解码条目、**ts > 失败 ts**（严格更晚——
          同秒音频条目是初始设置批次，实测 repro-164811 rid=1047 与失败
          同秒 = 初始音频带 latency，旧判据据此误判 PASS；真实重准备实测
          均 +1s：repro-164608 rid=1040 / 会话162656 rid=1034）；
      (c) 音频轨重建：同 pid audiotrack 条目、ts > 失败 ts。
  判定：有核心或辅助证据 → PASS；有源但零证据 → FAIL（级联未触发或证据窗
  错位——实测 repro-164811 即此形态：失败后无任何新记录，数秒后 ExoPlayer
  ERROR_CODE_FAILED_RUNTIME_CHECK 终态错误页）；源缺失/快照失败 → UNVERIFIED。

用法:
  a2_cascade.py --repro-dir DIR [--fb-start FILE] [--fb-end FILE]

退出码: 0=PASS  1=FAIL  2=UNVERIFIED；stdout 末行恒为 A2=<状态>（机读）。
"""
import argparse
import glob
import os
import re
import subprocess
import sys

REC_RE = re.compile(r'^\s*\d+:\s*\[(.*)\]\s*$')


def parse_record(line):
    """解析 metrics 记录行 → dict(kind, rid, pid, ts, attrs, raw)；不匹配返回 None。"""
    s = line.lstrip('>').strip()
    m = REC_RE.match(s)
    if not m:
        return None
    parts = m.group(1).split(':')
    if len(parts) < 11:
        return None
    _ver, kind, rid = parts[0], parts[1], parts[2]
    pid, ts = parts[6], parts[8]
    attrs = {}
    for kv in parts[10:]:
        if '=' in kv:
            k, v = kv.split('=', 1)
            attrs[k] = v
    try:
        ts_i = int(ts)
    except ValueError:
        ts_i = -1
    return {'kind': kind, 'rid': rid, 'pid': pid, 'ts': ts_i,
            'attrs': attrs, 'raw': s}


def load_snapshot(path):
    """读快照文件；缺失/SNAPSHOT_FAILED 返回 None（该源不可用）。"""
    if not path or not os.path.isfile(path):
        return None
    try:
        with open(path, encoding='utf-8', errors='replace') as f:
            text = f.read()
    except OSError:
        return None
    if 'SNAPSHOT_FAILED' in text:
        return None
    return text


def diff_added(before_path, after_path):
    """系统 diff 的 '>' 新增行列表；文件不可用返回 None。"""
    if load_snapshot(before_path) is None or load_snapshot(after_path) is None:
        return None
    try:
        p = subprocess.run(['diff', before_path, after_path],
                           capture_output=True, text=True, timeout=30)
    except (OSError, subprocess.TimeoutExpired):
        return None
    return [ln for ln in (p.stdout or '').splitlines() if ln.startswith('>')]


def rid_int(r):
    try:
        return int(r)
    except ValueError:
        return 0


def main():
    ap = argparse.ArgumentParser(add_help=False)
    ap.add_argument('--repro-dir', default='')
    ap.add_argument('--fb-start', default='')
    ap.add_argument('--fb-end', default='')
    args = ap.parse_args()

    sources = []          # [(源名, 新增行列表或 None)]
    repro_dir = args.repro_dir
    if repro_dir:
        before = os.path.join(repro_dir, 'metrics-before.txt')
        after = os.path.join(repro_dir, 'metrics-after.txt')
        sources.append(('repro:after', diff_added(before, after)))
        for pf in sorted(glob.glob(os.path.join(repro_dir, 'metrics-poll-*.txt'))):
            sources.append(('repro:%s' % os.path.basename(pf)[8:-4],
                            diff_added(before, pf)))
    if args.fb_start and args.fb_end:
        sources.append(('fb-window', diff_added(args.fb_start, args.fb_end)))

    usable = [(name, adds) for name, adds in sources if adds is not None]
    if not usable:
        print('A2 源: 全部不可用（快照缺失或 SNAPSHOT_FAILED）')
        print('A2=UNVERIFIED')
        print('A2_EVIDENCE=')
        return 2

    # 并集 + 按 (kind, rid) 去重
    records = {}
    per_source = []
    for name, adds in usable:
        n_rec = 0
        for ln in adds:
            rec = parse_record(ln)
            if rec is None:
                continue
            key = (rec['kind'], rec['rid'])
            if key not in records:
                records[key] = rec
                n_rec += 1
        per_source.append('%s:+%d' % (name, n_rec))

    media = [r for r in records.values()
             if r['kind'] in ('codec', 'audiotrack')]
    failed_video = [r for r in media
                    if r['kind'] == 'codec'
                    and r['attrs'].get('android.media.mediacodec.mode') == 'video'
                    and 'android.media.mediacodec.errcode' in r['attrs']]

    print('A2 源: %s' % ' '.join(per_source))
    if not failed_video:
        if not media:
            print('A2: diff 有源但无任何媒体记录（源异常/时间窗不对）')
            print('A2=UNVERIFIED')
            print('A2_EVIDENCE=')
            return 2
        # 无失败条目：级联对比基准缺失，只能找「严格晚于最早媒体记录」的重准备信号
        base_ts = min((r['ts'] for r in media if r['ts'] > 0), default=-1)
        ev = []
        for r in media:
            if r['ts'] <= base_ts:
                continue
            a = r['attrs']
            if (r['kind'] == 'codec'
                    and a.get('android.media.mediacodec.mode') == 'video'):
                ev.append('第二视频解码器实例 rid=%s（无失败基准，独立信号）' % r['rid'])
            elif (r['kind'] == 'codec'
                  and a.get('android.media.mediacodec.mode') == 'audio'):
                ev.append('音频重准备 rid=%s（无失败基准，独立信号）' % r['rid'])
        if ev:
            for e in ev:
                print('A2 证据: %s' % e)
            print('A2=PASS')
            print('A2_EVIDENCE=%s' % ' | '.join(ev))
            return 0
        print('A2: 未找到失败视频条目（errcode）且无更晚的媒体记录——源异常，不判定')
        print('A2=UNVERIFIED')
        print('A2_EVIDENCE=')
        return 2

    fv = min(failed_video, key=lambda r: (rid_int(r['rid']), r['ts']))
    fv_pid, fv_ts = fv['pid'], fv['ts']
    fv_codec = fv['attrs'].get('android.media.mediacodec.codec', '?')
    fv_mime = fv['attrs'].get('android.media.mediacodec.mime', '?')
    fv_wh = '%sx%s' % (fv['attrs'].get('android.media.mediacodec.width', '?'),
                       fv['attrs'].get('android.media.mediacodec.height', '?'))
    print('A2 失败条目: pid=%s codec=%s mime=%s %s rid=%s ts=%s'
          % (fv_pid, fv_codec, fv_mime, fv_wh, fv['rid'], fv_ts))

    core, aux = [], []
    for r in sorted(media, key=lambda x: (rid_int(x['rid']), x['ts'])):
        if r['rid'] == fv['rid'] or r['pid'] != fv_pid:
            continue
        a = r['attrs']
        if r['kind'] == 'codec' and a.get('android.media.mediacodec.mode') == 'video':
            # 核心：第二个视频解码器实例（ts ≥ 失败 ts；级联不可能早于失败）
            if r['ts'] < fv_ts:
                continue
            codec = a.get('android.media.mediacodec.codec', '?')
            mime = a.get('android.media.mediacodec.mime', '?')
            wh = '%sx%s' % (a.get('android.media.mediacodec.width', '?'),
                            a.get('android.media.mediacodec.height', '?'))
            if codec != fv_codec or mime != fv_mime:
                core.append('同档换编码 rid=%s %s(%s)→%s(%s) pid=%s ts=%s'
                            % (r['rid'], fv_codec, fv_mime, codec, mime,
                               r['pid'], r['ts']))
            elif wh != fv_wh and '?' not in wh:
                core.append('降档换分辨率 rid=%s %s→%s pid=%s ts=%s'
                            % (r['rid'], fv_wh, wh, r['pid'], r['ts']))
            else:
                core.append('同规格重准备 rid=%s %s(%s) pid=%s ts=%s'
                            % (r['rid'], codec, mime, r['pid'], r['ts']))
        elif r['kind'] == 'codec' and a.get('android.media.mediacodec.mode') == 'audio':
            # 辅助：音频重准备（严格晚于失败秒——同秒=初始设置批次）
            if r['ts'] > fv_ts:
                lat = '（latency 记录）' if any(
                    k.startswith('android.media.mediacodec.latency')
                    for k in a) else ''
                aux.append('音频重准备 rid=%s pid=%s ts=%s%s'
                           % (r['rid'], r['pid'], r['ts'], lat))
        elif r['kind'] == 'audiotrack':
            # 辅助：音频轨重建（严格晚于失败秒）
            if r['ts'] > fv_ts:
                aux.append('音频轨重建 rid=%s pid=%s ts=%s'
                           % (r['rid'], r['pid'], r['ts']))

    if core:
        for e in core:
            print('A2 核心证据: %s' % e)
    if aux:
        for e in aux:
            print('A2 辅助证据: %s' % e)
    if core or aux:
        print('A2=PASS')
        print('A2_EVIDENCE=%s' % ' | '.join(core + aux))
        return 0

    print('A2: diff 有源（%d 条媒体记录）但失败之后（ts 批次规则）无任何级联信号'
          '——级联未触发重准备（实测形态：数秒后 ExoPlayer 终态错误页）' % len(media))
    print('A2=FAIL')
    print('A2_EVIDENCE=')
    return 1


if __name__ == '__main__':
    sys.exit(main())