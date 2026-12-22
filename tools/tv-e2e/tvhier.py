#!/usr/bin/env python3
"""tvhier.py — 解析 `dumpsys activity top` 中 PlayerActivity 的 View Hierarchy。

背景：本固件播放期间 uiautomator dump 只能拿到 0 文本节点（结构失明），但
`dumpsys activity top` 的 View Hierarchy 仍包含 View class、resource-id、可见性
(V/G/I) 与 bounds。该脚本为 sweep step13/14 提供替代证据通道（不改变任何判定
事实，仅补足 dump 失明时的可观测性）。

用法：
  tvhier.py <tree-file> player-visible <res-id> [<res-id> ...]
      所有给定 id 在 PlayerActivity 的 View Hierarchy 中均可见(V)且有非零 bounds → exit 0。
  tvhier.py <tree-file> panel-settings
      PlayerSettingsPanel 可见且有非零 bounds，内部可见 LinearLayout 行 >= 5 且
      TextView >= 5（面板标题+行标题/值）→ exit 0，打印证据摘要。
  tvhier.py <tree-file> row2-right-count
      输出 `player_menu_row2` 内可见菜单按钮顺序中 btn_menu_settings 的序号
      （showMenu 后焦点从 seekBar 按 DOWN×2 落到 row2 首个可见项，RIGHT×N 到设置）。
"""
import re
import sys

LINE_RE = re.compile(
    r'^(?P<indent>\s*)(?P<cls>[A-Za-z_][\w.$]*)\{[0-9a-f]+ '
    r'(?P<flags>[VGI])[^ ]* '
    r'(?P<pre>\S*)\s*'
    r'(?P<x1>-?\d+),(?P<y1>-?\d+)-(?P<x2>-?\d+),(?P<y2>-?\d+)'
    r'(?P<tail>.*)$'
)
ID_RE = re.compile(r'app:id/([A-Za-z0-9_]+)')


def parse_player_tree(path):
    """返回 PlayerActivity View Hierarchy 的节点列表（按文件顺序）。"""
    lines = open(path, encoding='utf-8', errors='replace').read().splitlines()
    in_player = False
    in_vh = False
    nodes = []
    stack = []  # (indent, visible) ancestors
    for idx, line in enumerate(lines):
        if re.match(r'\s*ACTIVITY .*com\.wintersold1er\.bilitv/\.PlayerActivity', line):
            in_player = True
            continue
        if in_player and re.match(r'\s*ACTIVITY ', line) and 'PlayerActivity' not in line:
            in_player = False
            in_vh = False
            continue
        if in_player and line.strip() == 'View Hierarchy:':
            in_vh = True
            continue
        if not (in_player and in_vh):
            continue
        m = LINE_RE.match(line)
        if not m:
            continue
        tail = m.group('tail')
        mid = ID_RE.search(tail)
        indent = len(m.group('indent'))
        while stack and stack[-1][0] >= indent:
            stack.pop()
        parent_vis = stack[-1][1] if stack else True
        own_vis = m.group('flags') == 'V'
        nodes.append({
            'line_no': idx + 1,
            'indent': indent,
            'cls': m.group('cls'),
            'vis': own_vis,
            'eff_vis': own_vis and parent_vis,
            'vischar': m.group('flags'),
            'bounds': (int(m.group('x1')), int(m.group('y1')),
                       int(m.group('x2')), int(m.group('y2'))),
            'id': mid.group(1) if mid else '',
            'raw': line.strip(),
        })
        stack.append((indent, own_vis and parent_vis))
    return nodes


def nonzero(n):
    x1, y1, x2, y2 = n['bounds']
    return x2 > x1 and y2 > y1


def subtree(nodes, pos):
    base = nodes[pos]['indent']
    out = []
    for n in nodes[pos + 1:]:
        if n['indent'] <= base:
            break
        out.append(n)
    return out


def find_by_id(nodes, rid):
    for i, n in enumerate(nodes):
        if n['id'] == rid:
            return i, n
    return None, None


def cmd_player_visible(path, ids):
    nodes = parse_player_tree(path)
    if not nodes:
        print('NO_PLAYER_VIEW_HIERARCHY')
        return 1
    ok = True
    parts = []
    for rid in ids:
        _, n = find_by_id(nodes, rid)
        good = bool(n and n['eff_vis'] and nonzero(n))
        parts.append('%s=%s' % (rid, 'VISIBLE' if good else (
            'GONE/INVISIBLE' if n and not n['vis'] else ('ZERO' if n else 'MISSING'))))
        ok = ok and good
    print(' '.join(parts))
    return 0 if ok else 1


def cmd_panel_settings(path):
    nodes = parse_player_tree(path)
    if not nodes:
        print('NO_PLAYER_VIEW_HIERARCHY')
        return 1
    for i, n in enumerate(nodes):
        if n['cls'] == 'com.wintersold1er.bilitv.PlayerSettingsPanel' and n['vis'] and nonzero(n):
            sub = [x for x in subtree(nodes, i) if x['vis'] and nonzero(x)]
            rows = sum(1 for x in sub if x['cls'] == 'android.widget.LinearLayout')
            tv = sum(1 for x in sub if 'TextView' in x['cls'])
            print('PlayerSettingsPanel VISIBLE bounds=%d,%d-%d,%d rows=%d textviews=%d' % (
                n['bounds'][0], n['bounds'][1], n['bounds'][2], n['bounds'][3], rows, tv))
            return 0 if (rows >= 5 and tv >= 5) else 1
    print('PlayerSettingsPanel NOT_VISIBLE')
    return 1


def cmd_row2_right_count(path):
    nodes = parse_player_tree(path)
    if not nodes:
        print('-1')
        return 1
    for i, n in enumerate(nodes):
        if n['id'] == 'player_menu_row2':
            sub = subtree(nodes, i)
            direct = [x for x in sub if x['indent'] == n['indent'] + 2
                      and x['cls'] == 'android.widget.LinearLayout' and x['id'].startswith('btn_menu_')]
            vis = [x['id'] for x in direct if x['vis']]
            if 'btn_menu_settings' not in vis:
                print('-1')
                return 1
            print(vis.index('btn_menu_settings'))
            return 0
    print('-1')
    return 1


def main(argv):
    if len(argv) < 3:
        print(__doc__, file=sys.stderr)
        return 2
    path, cmd, rest = argv[1], argv[2], argv[3:]
    if cmd == 'player-visible':
        if not rest:
            print(__doc__, file=sys.stderr)
            return 2
        return cmd_player_visible(path, rest)
    if cmd == 'panel-settings':
        return cmd_panel_settings(path)
    if cmd == 'row2-right-count':
        return cmd_row2_right_count(path)
    print('unknown command: %s' % cmd, file=sys.stderr)
    return 2


if __name__ == '__main__':
    sys.exit(main(sys.argv))
