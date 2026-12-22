# Round-009 step 07 UNVERIFIED 诊断（补充诊断）

> 结论：**工具断言文案过时 + 进入搜索页等待不足（时序竞态），非 App 缺陷。**
> App 侧 `SearchActivity` 的 `rec_words` JsonNull 修复已生效；本文件记录
> round-009 step 07 动态区「猜你想搜 / 热门搜索」两条断言 UNVERIFIED 的根因，
> 供 round-010 用修复后的工具复跑。round-009 原始产物与 `REPORT.md` 数据未改动。

## 现象（round-009 原始记录）

- step 07 判定 UNVERIFIED（P5 / F0 / U2，13s）：静态区「综合 / 默认排序」与
  软键盘区域 PASS；动态区两条断言均缺失：
  `deep_text:搜索页动态区:猜你想搜`、`deep_text:搜索页动态区:热门搜索`。
- 与 round-008 相同，未恢复命中。`dumps/07-search.xml`、
  `screenshots/07-search-page.png` 已留档。

## 根因 1：hotwords 断言文案过时（`run_round.py:2108` 旧版）

旧工具断言服务端 `hotwords.title` 文案「热门搜索」，但 App 已按官方证据改为
本地 `title_hot_search`「大家都在搜」：

- 官方证据：`decoded/res/values/strings.xml:1068` `title_hot_search=大家都在搜`；
  `smali_classes5/.../ui/search/defaults/e.smali:1146`（与
  `SearchDefaultFragment.smali:1101`）使用 `title_hot_search`。
- App 证据：`app/src/main/java/com/wintersold1er/bilitv/SearchActivity.java:888-893`
  `rebuildSuggestRows` 的 hotwords 分支：

  ```java
  } else if (sec.contains("hotwords")) {
      if (!trendingAll.isEmpty()) {
          // 官方 defaults/e.l 用本地 title_hot_search（大家都在搜），不采用
          // 服务端 hotwords.title（响应里为「热门搜索」）。
          rows.add(MiddleAdapter.Row.header(
                  getString(R.string.title_hot_search), false));
  ```

  注释明示不采用服务端标题。因此页面上永不出现「热门搜索」，旧断言必然
  UNVERIFIED。历史说明：round-007 的 PASS 系旧构建用了服务端 `hotwords.title`
  「热门搜索」的偏差行为；App 按官方证据改为「大家都在搜」后，E2E 断言未跟进。

修复：`tools/emulator-e2e/run_round.py` 的 `step_07` 改断言
`deep_text:搜索页动态区:大家都在搜`（`dynamic=True`）。

## 根因 2：时序竞态——固定 sleep + 单次 dump 落空

- `HomeFetchGate`（全 App 串行、≥2s 间隔的请求门）使 `rec_words` 请求在
  home 请求排队期间被延迟。旧 `step_07` 仅 `_enter_search` 内固定 `sleep 4`
  后单次 dump `07-search`，round-009 的 dump 在 tap 后约 7s 仍未出现动态区。
- Lead 手动实测（当前已装 APK = round-009 同一 APK）：冷启动 → 等 6s →
  tap 搜索气泡 → **2s 后** dump 已出现「历史搜索 / 大家都在搜 / 词条…」。
  即：home 稳定后再进入搜索页，动态区 2s 内到达；工具在 home 请求尚在
  队列中时进入搜索页并过早采样，才落空。

修复：`step_07` 在 `_enter_search` 之后、最终 `07-search` 断言 dump 之前，
有界轮询 `07-search-wait`（至多 `E2E_SEARCH_DYNAMIC_WAIT`=9s，每
`E2E_SEARCH_DYNAMIC_POLL`=1s 一次），命中「大家都在搜」或「猜你想搜」任一
即停；轮询只等待、不记断言、不改静态区判据；超时/dump 失败仍走最终
`07-search` 断言的 UNVERIFIED 诚实语义。

## 根因 3（已排除）：JsonNull 修复未生效——实测证伪

`rec_words` 响应（Lead 手动抓取）：

```text
GET /x/tv/search/rec_words?history_items=mv&access_key=&...
historys.title  = 历史搜索
hot_guess.title = 猜你想搜        （但 hot_guess.list 当前为空）
hotwords.title  = 热门搜索        （list 27 条）
order           = [historys, hot_guess, hotwords, rank]
rank            = null
```

`historys.title` / `hot_guess.title` / `hotwords.list` 27 条均正常解析，
`rank=null` 不再使解析崩溃——**JsonNull 修复已生效**。`hot_guess.list`
为空时官方逻辑空区块隐藏 → 「猜你想搜」分区不存在属**数据态**，断言保持
`dynamic=True`（缺席 → UNVERIFIED，不得改成 FAIL 或恒真 PASS）。

## 结论与修复对照

| 问题 | 性质 | 修复位置 |
|---|---|---|
| 断言「热门搜索」与官方/实现文案不符 | 工具断言过时 | `run_round.py` `step_07` → 「大家都在搜」 |
| 固定 sleep 后单次 dump，`HomeFetchGate` 延迟下落空 | 工具等待不足 | `run_round.py` `_wait_search_dynamic` 有界轮询（`07-search-wait` ≤9s/1s） |
| 「猜你想搜」缺席 | 数据态（`hot_guess.list` 空 → 隐藏） | 保持 `dynamic=True` → UNVERIFIED |
| `rec_words` JsonNull 解析 | App 修复已生效（实测） | 无需改动 App |

`--selftest`：修复前 371/371 → 修复后 379/379（新增 `_search_dynamic_ready`
纯判定用例 + 轮询命中即停 / 「猜你想搜」OR 标记 / 超时 UNVERIFIED 用例）。
本诊断未跑真实 E2E；round-010 将用新工具全量复跑验证。
