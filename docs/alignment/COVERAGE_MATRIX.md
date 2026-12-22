# 官方行为契约 × 当前 app/src 静态覆盖矩阵

> **置信度声明**：本矩阵是启发式静态映射，不是语义等价证明，也不是运行期通过证明。`aligned` 表示存在较强静态信号（资源 id/文案字面量/类名+行为关键词），`suspect` 仅表示弱信号命中（关键词/局部片段），`missing` 表示启发式未发现对应信号（不等于官方行为一定缺失，架构/命名差异也会导致 missing），`unknown` 表示契约本身缺乏可映射信号（如混淆资源名、框架资源、无 id 无文案的布局节点）。

## 1. 总览

- 契约来源：`/home/csy/Downloads/tv-bili/ibili-spec/decoded`；契约版本：`1.0.0`
- 契约总数：**18173**；app Java 文件：**136**；app 资源 id：**469**；app 字符串名：**165**

| 类别 | 总数 | aligned | suspect | missing | unknown | aligned% | suspect% | missing% | unknown% |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| `ui` | 9642 | 758 | 2944 | 3944 | 1996 | 7.9% | 30.5% | 40.9% | 20.7% |
| `menu` | 1080 | 134 | 544 | 400 | 2 | 12.4% | 50.4% | 37.0% | 0.2% |
| `strings` | 1230 | 121 | 174 | 863 | 72 | 9.8% | 14.1% | 70.2% | 5.9% |
| `behavior` | 6221 | 565 | 4782 | 874 | 0 | 9.1% | 76.9% | 14.0% | 0.0% |
| **合计** | **18173** | **1578** | **8444** | **6081** | **2070** | **8.7%** | **46.5%** | **33.5%** | **11.4%** |

## 2. 按类别/子类别明细

### 2.1 `ui`

| 子类别 | 总数 | aligned | suspect | missing | unknown |
|---|---:|---:|---:|---:|---:|
| `layout_node` | 7931 | 666 | 2699 | 3098 | 1468 |
| `layout_summary` | 1050 | 91 | 245 | 669 | 45 |
| `selector` | 580 | 1 | 0 | 175 | 404 |
| `animation` | 63 | 0 | 0 | 1 | 62 |
| `animator` | 18 | 0 | 0 | 1 | 17 |

### 2.2 `menu`

| 子类别 | 总数 | aligned | suspect | missing | unknown |
|---|---:|---:|---:|---:|---:|
| `menu_item` | 1039 | 104 | 535 | 400 | 0 |
| `menu_page` | 39 | 30 | 9 | 0 | 0 |
| `menu_row_meta` | 2 | 0 | 0 | 0 | 2 |

### 2.3 `strings`

| 子类别 | 总数 | aligned | suspect | missing | unknown |
|---|---:|---:|---:|---:|---:|
| `string` | 1227 | 121 | 174 | 860 | 72 |
| `string_array` | 3 | 0 | 0 | 3 | 0 |

### 2.4 `behavior`

| 子类别 | 总数 | aligned | suspect | missing | unknown |
|---|---:|---:|---:|---:|---:|
| `lifecycle_network` | 1914 | 124 | 1529 | 261 | 0 |
| `focus` | 1595 | 191 | 1396 | 8 | 0 |
| `key` | 979 | 46 | 853 | 80 | 0 |
| `scroll_load` | 844 | 64 | 509 | 271 | 0 |
| `click` | 454 | 127 | 298 | 29 | 0 |
| `back` | 349 | 11 | 113 | 225 | 0 |
| `pattern_candidate` | 86 | 2 | 84 | 0 | 0 |

## 3. 重点标记（无限列表/分页/返回键/回顶）覆盖情况

| flag | 总数 | aligned | suspect | missing | unknown |
|---|---:|---:|---:|---:|---:|
| `back_to_top_candidate` | 1202 | 75 | 831 | 296 | 0 |
| `focus_key_handler` | 979 | 46 | 853 | 80 | 0 |
| `focus_user_example_keyword` | 923 | 67 | 557 | 299 | 0 |
| `focus_infinite_list` | 869 | 64 | 534 | 271 | 0 |
| `infinite_list_candidate` | 593 | 32 | 410 | 151 | 0 |
| `menu_button` | 591 | 17 | 293 | 281 | 0 |
| `focus_back_key` | 498 | 21 | 240 | 237 | 0 |
| `menu_tab` | 448 | 87 | 242 | 119 | 0 |
| `pattern_candidate` | 86 | 2 | 84 | 0 | 0 |
| `has_checked_state` | 24 | 14 | 2 | 8 | 0 |
| `has_icon` | 17 | 0 | 9 | 8 | 0 |
| `has_toast` | 10 | 0 | 2 | 8 | 0 |
| `menu_row_meta` | 2 | 0 | 0 | 0 | 2 |

### 3.1 返回/回顶与无限加载候选模式（pattern_candidate）覆盖明细

| contract_id | 模式 | 官方类 | 证据定位（前 3 条） | 覆盖状态 | 原因 |
|---|---|---|---|---|---|
| `BEH-005299` | `pattern_back_to_top` | `com.xiaodianshi.tv.yst.ui.main.MainActivity` | `smali_classes5/com/xiaodianshi/tv/yst/ui/main/MainActivity.smali:3777`; `smali_classes5/com/xiaodianshi/tv/yst/ui/main/MainActivity.smali:3937`; `smali_classes5/com/xiaodianshi/tv/yst/ui/main/MainActivity.smali:7301` | `aligned` | `owner_class_and_hook_present` |
| `BEH-005300` | `pattern_back_to_top` | `com.xiaodianshi.tv.yst.ui.main.MainActivity$a` | `smali_classes5/com/xiaodianshi/tv/yst/ui/main/MainActivity$a.smali:323` | `aligned` | `owner_class_and_hook_present` |
| `BEH-005292` | `pattern_back_to_top` | `com.xiaodianshi.tv.yst.activity.VipActivity` | `smali/com/xiaodianshi/tv/yst/activity/VipActivity.smali:7680`; `smali/com/xiaodianshi/tv/yst/activity/VipActivity.smali:8175`; `smali/com/xiaodianshi/tv/yst/activity/VipActivity.smali:8179` | `suspect` | `hook_keyword_present_semantics_unverified` |
| `BEH-005293` | `pattern_back_to_top` | `com.xiaodianshi.tv.yst.tribe.route.RouterErrorFragment` | `smali_classes5/com/xiaodianshi/tv/yst/tribe/route/RouterErrorFragment.smali:310`; `smali_classes5/com/xiaodianshi/tv/yst/tribe/route/RouterErrorFragment.smali:276`; `smali_classes5/com/xiaodianshi/tv/yst/tribe/route/RouterErrorFragment.smali:281` | `suspect` | `hook_keyword_present_semantics_unverified` |
| `BEH-005353` | `pattern_infinite_list` | `com.xiaodianshi.tv.yst.ui.continuous.fragment.UpCtsFragment2` | `smali_classes5/com/xiaodianshi/tv/yst/ui/continuous/fragment/UpCtsFragment2.smali:2702`; `smali_classes5/com/xiaodianshi/tv/yst/ui/continuous/fragment/UpCtsFragment2.smali:5152`; `smali_classes5/com/xiaodianshi/tv/yst/ui/continuous/fragment/UpCtsFragment2.smali:5156` | `suspect` | `hook_keyword_present_semantics_unverified` |
| `BEH-005294` | `pattern_back_to_top` | `com.xiaodianshi.tv.yst.ui.dynamicview.DynamicViewFragment` | `smali_classes5/com/xiaodianshi/tv/yst/ui/dynamicview/DynamicViewFragment.smali:854`; `smali_classes5/com/xiaodianshi/tv/yst/ui/dynamicview/DynamicViewFragment.smali:2251`; `smali_classes5/com/xiaodianshi/tv/yst/ui/dynamicview/DynamicViewFragment.smali:2267` | `suspect` | `hook_keyword_present_semantics_unverified` |
| `BEH-005354` | `pattern_infinite_list` | `com.xiaodianshi.tv.yst.ui.index.v2.ZoneIndexActivity` | `smali_classes5/com/xiaodianshi/tv/yst/ui/index/v2/ZoneIndexActivity.smali:2504`; `smali_classes5/com/xiaodianshi/tv/yst/ui/index/v2/ZoneIndexActivity.smali:5311`; `smali_classes5/com/xiaodianshi/tv/yst/ui/index/v2/ZoneIndexActivity.smali:7042` | `suspect` | `hook_keyword_present_semantics_unverified` |
| `BEH-005295` | `pattern_back_to_top` | `com.xiaodianshi.tv.yst.ui.individuation.ChildFeedFragment` | `smali/com/xiaodianshi/tv/yst/ui/individuation/ChildFeedFragment.smali:3699` | `suspect` | `hook_keyword_present_semantics_unverified` |
| `BEH-005296` | `pattern_back_to_top` | `com.xiaodianshi.tv.yst.ui.individuation.IndividuationFragment` | `smali/com/xiaodianshi/tv/yst/ui/individuation/IndividuationFragment.smali:2392`; `smali/com/xiaodianshi/tv/yst/ui/individuation/IndividuationFragment.smali:11898`; `smali/com/xiaodianshi/tv/yst/ui/individuation/IndividuationFragment.smali:11938` | `suspect` | `hook_keyword_present_semantics_unverified` |
| `BEH-005297` | `pattern_back_to_top` | `com.xiaodianshi.tv.yst.ui.main.ChildFragment` | `smali_classes5/com/xiaodianshi/tv/yst/ui/main/ChildFragment.smali:4855`; `smali_classes5/com/xiaodianshi/tv/yst/ui/main/ChildFragment.smali:5169`; `smali_classes5/com/xiaodianshi/tv/yst/ui/main/ChildFragment.smali:5526` | `suspect` | `hook_keyword_present_semantics_unverified` |
| `BEH-005298` | `pattern_back_to_top` | `com.xiaodianshi.tv.yst.ui.main.IChildPageListener` | `smali_classes5/com/xiaodianshi/tv/yst/ui/main/IChildPageListener.smali:31` | `suspect` | `hook_keyword_present_semantics_unverified` |
| `BEH-005301` | `pattern_back_to_top` | `com.xiaodianshi.tv.yst.ui.main.MainFragment` | `smali/com/xiaodianshi/tv/yst/ui/main/MainFragment.smali:5313` | `suspect` | `hook_keyword_present_semantics_unverified` |
| `BEH-005302` | `pattern_back_to_top` | `com.xiaodianshi.tv.yst.ui.main.content.ChildPlayListFragment` | `smali/com/xiaodianshi/tv/yst/ui/main/content/ChildPlayListFragment.smali:8369`; `smali/com/xiaodianshi/tv/yst/ui/main/content/ChildPlayListFragment.smali:8382` | `suspect` | `hook_keyword_present_semantics_unverified` |
| `BEH-005355` | `pattern_infinite_list` | `com.xiaodianshi.tv.yst.ui.main.content.ChildPlayListFragment` | `smali/com/xiaodianshi/tv/yst/ui/main/content/ChildPlayListFragment.smali:8406`; `smali/com/xiaodianshi/tv/yst/ui/main/content/ChildPlayListFragment.smali:8440`; `smali/com/xiaodianshi/tv/yst/ui/main/content/ChildPlayListFragment.smali:1672` | `suspect` | `hook_keyword_present_semantics_unverified` |
| `BEH-005303` | `pattern_back_to_top` | `com.xiaodianshi.tv.yst.ui.main.content.ChildSelectedFragment` | `smali_classes5/com/xiaodianshi/tv/yst/ui/main/content/ChildSelectedFragment.smali:2100`; `smali_classes5/com/xiaodianshi/tv/yst/ui/main/content/ChildSelectedFragment.smali:2111` | `suspect` | `hook_keyword_present_semantics_unverified` |
| `BEH-005304` | `pattern_back_to_top` | `com.xiaodianshi.tv.yst.ui.main.content.DynamicFragment` | `smali_classes5/com/xiaodianshi/tv/yst/ui/main/content/DynamicFragment.smali:5148`; `smali_classes5/com/xiaodianshi/tv/yst/ui/main/content/DynamicFragment.smali:9511`; `smali_classes5/com/xiaodianshi/tv/yst/ui/main/content/DynamicFragment.smali:10194` | `suspect` | `hook_keyword_present_semantics_unverified` |
| `BEH-005356` | `pattern_infinite_list` | `com.xiaodianshi.tv.yst.ui.main.content.DynamicFragment` | `smali_classes5/com/xiaodianshi/tv/yst/ui/main/content/DynamicFragment.smali:7696`; `smali_classes5/com/xiaodianshi/tv/yst/ui/main/content/DynamicFragment.smali:7795`; `smali_classes5/com/xiaodianshi/tv/yst/ui/main/content/DynamicFragment.smali:10121` | `suspect` | `hook_keyword_present_semantics_unverified` |
| `BEH-005305` | `pattern_back_to_top` | `com.xiaodianshi.tv.yst.ui.main.content.IMainPagerFragment` | `smali_classes5/com/xiaodianshi/tv/yst/ui/main/content/IMainPagerFragment.smali:47`; `smali_classes5/com/xiaodianshi/tv/yst/ui/main/content/IMainPagerFragment.smali:32`; `smali_classes5/com/xiaodianshi/tv/yst/ui/main/content/IMainPagerFragment.smali:53` | `suspect` | `hook_keyword_present_semantics_unverified` |
| `BEH-005306` | `pattern_back_to_top` | `com.xiaodianshi.tv.yst.ui.main.content.MainOtherFragment` | `smali/com/xiaodianshi/tv/yst/ui/main/content/MainOtherFragment.smali:796`; `smali/com/xiaodianshi/tv/yst/ui/main/content/MainOtherFragment.smali:4287`; `smali/com/xiaodianshi/tv/yst/ui/main/content/MainOtherFragment.smali:4355` | `suspect` | `hook_keyword_present_semantics_unverified` |
| `BEH-005307` | `pattern_back_to_top` | `com.xiaodianshi.tv.yst.ui.main.content.MainRecommendFragment` | `smali_classes5/com/xiaodianshi/tv/yst/ui/main/content/MainRecommendFragment.smali:573`; `smali_classes5/com/xiaodianshi/tv/yst/ui/main/content/MainRecommendFragment.smali:2113`; `smali_classes5/com/xiaodianshi/tv/yst/ui/main/content/MainRecommendFragment.smali:2152` | `suspect` | `hook_keyword_present_semantics_unverified` |
| `BEH-005308` | `pattern_back_to_top` | `com.xiaodianshi.tv.yst.ui.main.content.MainRecommendFragment$refreshBangumi$1` | `smali_classes5/com/xiaodianshi/tv/yst/ui/main/content/MainRecommendFragment$refreshBangumi$1.smali:234`; `smali_classes5/com/xiaodianshi/tv/yst/ui/main/content/MainRecommendFragment$refreshBangumi$1.smali:265` | `suspect` | `hook_keyword_present_semantics_unverified` |
| `BEH-005309` | `pattern_back_to_top` | `com.xiaodianshi.tv.yst.ui.main.content.OGVV2Fragment` | `smali_classes5/com/xiaodianshi/tv/yst/ui/main/content/OGVV2Fragment.smali:4176`; `smali_classes5/com/xiaodianshi/tv/yst/ui/main/content/OGVV2Fragment.smali:4281`; `smali_classes5/com/xiaodianshi/tv/yst/ui/main/content/OGVV2Fragment.smali:4792` | `suspect` | `hook_keyword_present_semantics_unverified` |
| `BEH-005310` | `pattern_back_to_top` | `com.xiaodianshi.tv.yst.ui.main.content.PremiumRegionFragment` | `smali_classes5/com/xiaodianshi/tv/yst/ui/main/content/PremiumRegionFragment.smali:3495`; `smali_classes5/com/xiaodianshi/tv/yst/ui/main/content/PremiumRegionFragment.smali:3933`; `smali_classes5/com/xiaodianshi/tv/yst/ui/main/content/PremiumRegionFragment.smali:3943` | `suspect` | `hook_keyword_present_semantics_unverified` |
| `BEH-005311` | `pattern_back_to_top` | `com.xiaodianshi.tv.yst.ui.main.content.SVipTabFragment` | `smali_classes5/com/xiaodianshi/tv/yst/ui/main/content/SVipTabFragment.smali:2952`; `smali_classes5/com/xiaodianshi/tv/yst/ui/main/content/SVipTabFragment.smali:2991`; `smali_classes5/com/xiaodianshi/tv/yst/ui/main/content/SVipTabFragment.smali:2132` | `suspect` | `hook_keyword_present_semantics_unverified` |
| `BEH-005357` | `pattern_infinite_list` | `com.xiaodianshi.tv.yst.ui.main.content.SVipTabFragment` | `smali_classes5/com/xiaodianshi/tv/yst/ui/main/content/SVipTabFragment.smali:502`; `smali_classes5/com/xiaodianshi/tv/yst/ui/main/content/SVipTabFragment.smali:790`; `smali_classes5/com/xiaodianshi/tv/yst/ui/main/content/SVipTabFragment.smali:1473` | `suspect` | `hook_keyword_present_semantics_unverified` |
| `BEH-005358` | `pattern_infinite_list` | `com.xiaodianshi.tv.yst.ui.main.content.SVipTabFragment$loadMoreGuessYouLike$1` | `smali_classes5/com/xiaodianshi/tv/yst/ui/main/content/SVipTabFragment$loadMoreGuessYouLike$1.smali:361` | `suspect` | `hook_keyword_present_semantics_unverified` |
| `BEH-005312` | `pattern_back_to_top` | `com.xiaodianshi.tv.yst.ui.main.content.SectionKt` | `smali_classes5/com/xiaodianshi/tv/yst/ui/main/content/SectionKt.smali:1747` | `suspect` | `hook_keyword_present_semantics_unverified` |
| `BEH-005313` | `pattern_back_to_top` | `com.xiaodianshi.tv.yst.ui.main.content.SmartChannelTabFragment` | `smali_classes5/com/xiaodianshi/tv/yst/ui/main/content/SmartChannelTabFragment.smali:851`; `smali_classes5/com/xiaodianshi/tv/yst/ui/main/content/SmartChannelTabFragment.smali:908`; `smali_classes5/com/xiaodianshi/tv/yst/ui/main/content/SmartChannelTabFragment.smali:861` | `suspect` | `hook_keyword_present_semantics_unverified` |
| `BEH-005314` | `pattern_back_to_top` | `com.xiaodianshi.tv.yst.ui.main.content.SmartChannelTabFragment$interceptListener$1` | `smali_classes5/com/xiaodianshi/tv/yst/ui/main/content/SmartChannelTabFragment$interceptListener$1.smali:614` | `suspect` | `hook_keyword_present_semantics_unverified` |
| `BEH-005315` | `pattern_back_to_top` | `com.xiaodianshi.tv.yst.ui.main.content.VipTabFragment` | `smali_classes5/com/xiaodianshi/tv/yst/ui/main/content/VipTabFragment.smali:1991`; `smali_classes5/com/xiaodianshi/tv/yst/ui/main/content/VipTabFragment.smali:2030`; `smali_classes5/com/xiaodianshi/tv/yst/ui/main/content/VipTabFragment.smali:2003` | `suspect` | `hook_keyword_present_semantics_unverified` |
| `BEH-005316` | `pattern_back_to_top` | `com.xiaodianshi.tv.yst.ui.main.content.childregion.ChildRegionOGVTabFragment` | `smali_classes5/com/xiaodianshi/tv/yst/ui/main/content/childregion/ChildRegionOGVTabFragment.smali:18215`; `smali_classes5/com/xiaodianshi/tv/yst/ui/main/content/childregion/ChildRegionOGVTabFragment.smali:21076`; `smali_classes5/com/xiaodianshi/tv/yst/ui/main/content/childregion/ChildRegionOGVTabFragment.smali:21145` | `suspect` | `hook_keyword_present_semantics_unverified` |
| `BEH-005359` | `pattern_infinite_list` | `com.xiaodianshi.tv.yst.ui.main.content.childregion.ChildRegionOGVTabFragment` | `smali_classes5/com/xiaodianshi/tv/yst/ui/main/content/childregion/ChildRegionOGVTabFragment.smali:4452`; `smali_classes5/com/xiaodianshi/tv/yst/ui/main/content/childregion/ChildRegionOGVTabFragment.smali:4597`; `smali_classes5/com/xiaodianshi/tv/yst/ui/main/content/childregion/ChildRegionOGVTabFragment.smali:10233` | `suspect` | `hook_keyword_present_semantics_unverified` |
| `BEH-005317` | `pattern_back_to_top` | `com.xiaodianshi.tv.yst.ui.main.content.childregion.ChildRegionOGVTabFragment$onRecyclerViewCreated$3` | `smali_classes5/com/xiaodianshi/tv/yst/ui/main/content/childregion/ChildRegionOGVTabFragment$onRecyclerViewCreated$3.smali:37`; `smali_classes5/com/xiaodianshi/tv/yst/ui/main/content/childregion/ChildRegionOGVTabFragment$onRecyclerViewCreated$3.smali:39`; `smali_classes5/com/xiaodianshi/tv/yst/ui/main/content/childregion/ChildRegionOGVTabFragment$onRecyclerViewCreated$3.smali:73` | `suspect` | `hook_keyword_present_semantics_unverified` |
| `BEH-005360` | `pattern_infinite_list` | `com.xiaodianshi.tv.yst.ui.main.content.childregion.ChildRegionOGVTabState$GuessYouLikeLoadMore` | `smali_classes5/com/xiaodianshi/tv/yst/ui/main/content/childregion/ChildRegionOGVTabState$GuessYouLikeLoadMore.smali:64`; `smali_classes5/com/xiaodianshi/tv/yst/ui/main/content/childregion/ChildRegionOGVTabState$GuessYouLikeLoadMore.smali:83`; `smali_classes5/com/xiaodianshi/tv/yst/ui/main/content/childregion/ChildRegionOGVTabState$GuessYouLikeLoadMore.smali:117` | `suspect` | `hook_keyword_present_semantics_unverified` |
| `BEH-005361` | `pattern_infinite_list` | `com.xiaodianshi.tv.yst.ui.main.content.childregion.ChildRegionOGVTabViewModel` | `smali_classes5/com/xiaodianshi/tv/yst/ui/main/content/childregion/ChildRegionOGVTabViewModel.smali:43`; `smali_classes5/com/xiaodianshi/tv/yst/ui/main/content/childregion/ChildRegionOGVTabViewModel.smali:420`; `smali_classes5/com/xiaodianshi/tv/yst/ui/main/content/childregion/ChildRegionOGVTabViewModel.smali:610` | `suspect` | `hook_keyword_present_semantics_unverified` |
| `BEH-005362` | `pattern_infinite_list` | `com.xiaodianshi.tv.yst.ui.main.content.dynamic.detail.LoadMoreUseCase` | `smali_classes5/com/xiaodianshi/tv/yst/ui/main/content/dynamic/detail/LoadMoreUseCase.smali:189`; `smali_classes5/com/xiaodianshi/tv/yst/ui/main/content/dynamic/detail/LoadMoreUseCase.smali:503` | `suspect` | `hook_keyword_present_semantics_unverified` |
| `BEH-005363` | `pattern_infinite_list` | `com.xiaodianshi.tv.yst.ui.main.content.dynamicview.LoadMoreHelper` | `smali_classes5/com/xiaodianshi/tv/yst/ui/main/content/dynamicview/LoadMoreHelper.smali:199`; `smali_classes5/com/xiaodianshi/tv/yst/ui/main/content/dynamicview/LoadMoreHelper.smali:269`; `smali_classes5/com/xiaodianshi/tv/yst/ui/main/content/dynamicview/LoadMoreHelper.smali:316` | `suspect` | `hook_keyword_present_semantics_unverified` |
| `BEH-005364` | `pattern_infinite_list` | `com.xiaodianshi.tv.yst.ui.main.content.dynamicview.LoadMoreHelper$loadData$1` | `smali_classes5/com/xiaodianshi/tv/yst/ui/main/content/dynamicview/LoadMoreHelper$loadData$1.smali:200` | `suspect` | `hook_keyword_present_semantics_unverified` |
| `BEH-005318` | `pattern_back_to_top` | `com.xiaodianshi.tv.yst.ui.main.content.dynamicview.NewDynamicFragment` | `smali_classes5/com/xiaodianshi/tv/yst/ui/main/content/dynamicview/NewDynamicFragment.smali:2892`; `smali_classes5/com/xiaodianshi/tv/yst/ui/main/content/dynamicview/NewDynamicFragment.smali:3248`; `smali_classes5/com/xiaodianshi/tv/yst/ui/main/content/dynamicview/NewDynamicFragment.smali:3288` | `suspect` | `hook_keyword_present_semantics_unverified` |
| `BEH-005365` | `pattern_infinite_list` | `com.xiaodianshi.tv.yst.ui.main.content.dynamicview.NewDynamicFragment` | `smali_classes5/com/xiaodianshi/tv/yst/ui/main/content/dynamicview/NewDynamicFragment.smali:1336`; `smali_classes5/com/xiaodianshi/tv/yst/ui/main/content/dynamicview/NewDynamicFragment.smali:3423`; `smali_classes5/com/xiaodianshi/tv/yst/ui/main/content/dynamicview/NewDynamicFragment.smali:3587` | `suspect` | `hook_keyword_present_semantics_unverified` |

## 4. 页面 / 模块聚合

### 4.1 菜单页面聚合（menu_v2_default.json 39 页）

| page | 条目数 | aligned | suspect | missing | unknown |
|---|---:|---:|---:|---:|---:|
| `no_detail_common_v159_ugc` | 51 | 6 | 24 | 21 | 0 |
| `detail_common_v159_ugc` | 50 | 6 | 24 | 20 | 0 |
| `no_detail_common_v159_ogv` | 50 | 6 | 23 | 21 | 0 |
| `detail_common_v159_ogv` | 49 | 6 | 23 | 20 | 0 |
| `no_detail_common_v159` | 46 | 6 | 20 | 20 | 0 |
| `detail_common_v159` | 45 | 6 | 20 | 19 | 0 |
| `no_detail_common_ad_v177` | 45 | 6 | 22 | 17 | 0 |
| `feed_ad_ogv` | 36 | 3 | 18 | 15 | 0 |
| `feed_ad_ugc` | 36 | 3 | 19 | 14 | 0 |
| `pgc_view` | 36 | 5 | 17 | 14 | 0 |
| `ugc_view` | 36 | 8 | 16 | 12 | 0 |
| `feed` | 31 | 8 | 14 | 9 | 0 |
| `fav` | 30 | 8 | 13 | 9 | 0 |
| `ppl_ugc` | 30 | 7 | 14 | 9 | 0 |
| `common_ugc` | 29 | 3 | 16 | 10 | 0 |
| `upper` | 29 | 7 | 13 | 9 | 0 |
| `ppl_pgc` | 27 | 4 | 14 | 9 | 0 |
| `detail_common` | 25 | 3 | 13 | 9 | 0 |
| `dynamic` | 25 | 3 | 13 | 9 | 0 |
| `feed_ogv` | 25 | 3 | 12 | 10 | 0 |
| `feed_ugc_ddc` | 25 | 3 | 13 | 9 | 0 |
| `feed_ugc_live` | 25 | 3 | 14 | 8 | 0 |
| `no_detail_common` | 25 | 3 | 12 | 10 | 0 |
| `top` | 25 | 3 | 14 | 8 | 0 |
| `carousel` | 24 | 2 | 14 | 8 | 0 |
| `common_ogv` | 24 | 3 | 12 | 9 | 0 |
| `feed_ugc` | 24 | 3 | 13 | 8 | 0 |
| `no_feed_ogv` | 24 | 0 | 15 | 9 | 0 |
| `no_feed_ugc` | 23 | 0 | 15 | 8 | 0 |
| `projection` | 23 | 0 | 12 | 11 | 0 |
| `common_live_v2` | 18 | 2 | 8 | 7 | 1 |
| `common_live_v2_square` | 17 | 0 | 9 | 7 | 1 |
| `live_view` | 13 | 0 | 9 | 4 | 0 |
| `no_feed_live` | 13 | 0 | 7 | 6 | 0 |
| `projection_live` | 12 | 0 | 7 | 5 | 0 |
| `child_view` | 10 | 2 | 6 | 2 | 0 |
| `common_live` | 9 | 0 | 6 | 3 | 0 |
| `feed_live` | 8 | 0 | 6 | 2 | 0 |
| `gaoneng` | 7 | 3 | 4 | 0 | 0 |

### 4.2 UI 归属类聚合（由 smali 对 layout id 的引用反推；Top 30）

| owner class / group | 条目数 | aligned | suspect | missing | unknown |
|---|---:|---:|---:|---:|---:|
| `(no_owner_inferred)` | 8979 | 757 | 2944 | 3766 | 1512 |
| `(ui_resource)` | 661 | 1 | 0 | 177 | 483 |
| `com.xiaodianshi.tv.yst.ui.splash.SplashActivity` | 2 | 0 | 0 | 1 | 1 |

### 4.3 行为契约按模块聚合（Top 30）

| area | 条目数 | aligned | suspect | missing | unknown |
|---|---:|---:|---:|---:|---:|
| `yst` | 5877 | 547 | 4525 | 805 | 0 |
| `bilibili` | 197 | 12 | 157 | 28 | 0 |
| `tv.danmaku.biliplayerv2.service` | 43 | 0 | 27 | 16 | 0 |
| `tv.danmaku.biliplayerimpl.danmaku` | 14 | 0 | 8 | 6 | 0 |
| `com.xiaodianshi.tv.ystdynamicview` | 12 | 1 | 6 | 5 | 0 |
| `tv.danmaku.videoplayer.coreV2` | 12 | 2 | 10 | 0 | 0 |
| `tv.danmaku.biliplayerimpl.videodirector` | 9 | 0 | 1 | 8 | 0 |
| `tv.danmaku.biliplayerimpl.toast` | 8 | 0 | 8 | 0 | 0 |
| `player` | 7 | 0 | 7 | 0 | 0 |
| `tv.danmaku.biliplayerimpl.functionwidget` | 7 | 0 | 6 | 1 | 0 |
| `tv.danmaku.biliplayerv2.IPlayerContainer` | 7 | 0 | 6 | 1 | 0 |
| `tv.danmaku.biliplayerimpl.panel` | 6 | 3 | 3 | 0 | 0 |
| `tv.danmaku.biliplayerimpl.core` | 4 | 0 | 3 | 1 | 0 |
| `tv.danmaku.videoplayer.core` | 4 | 0 | 4 | 0 | 0 |
| `widget` | 4 | 0 | 4 | 0 | 0 |
| `tv.danmaku.biliplayerimpl.render` | 3 | 0 | 2 | 1 | 0 |
| `api` | 2 | 0 | 2 | 0 | 0 |
| `tv.danmaku.biliplayerimpl.ActivityStateService` | 2 | 0 | 1 | 1 | 0 |
| `bili` | 1 | 0 | 1 | 0 | 0 |
| `tv.danmaku.biliplayerimpl.cache` | 1 | 0 | 0 | 1 | 0 |
| `tv.danmaku.biliplayerv2.panel` | 1 | 0 | 1 | 0 | 0 |

## 5. 缺口示例（missing / suspect 高优先条目）

以下仅列有限样例，完整明细见 `coverage.jsonl` / `coverage.csv`。

### `ui` missing 样例

- `UI-000063` animation res/anim/arg.xml (alpha/0 steps) — `res/anim/arg.xml:0`
- `UI-000081` animator res/animator/arg.xml (set/3 steps) — `res/animator/arg.xml:0`
- `UI-000084` androidx.appcompat.widget.ActionBarOverlayLayout#decor_content_parent — `res/layout-v21/APKTOOL_RENAMED_0x7f0c0017.xml:0`
- `UI-000086` androidx.appcompat.widget.ActionBarContainer#action_bar_container — `res/layout-v21/APKTOOL_RENAMED_0x7f0c0017.xml:0`
- `UI-000087` androidx.appcompat.widget.Toolbar#action_bar — `res/layout-v21/APKTOOL_RENAMED_0x7f0c0017.xml:0`
- `UI-000088` androidx.appcompat.widget.ActionBarContextView#action_context_bar — `res/layout-v21/APKTOOL_RENAMED_0x7f0c0017.xml:0`
- `UI-000155` LinearLayout#ll_account_login — `res/layout-v21/APKTOOL_RENAMED_0x7f0c01e9.xml:0`
- `UI-000156` com.xiaodianshi.tv.yst.widget.DrawEditText#name — `res/layout-v21/APKTOOL_RENAMED_0x7f0c01e9.xml:0`
- `UI-000157` View#name_line — `res/layout-v21/APKTOOL_RENAMED_0x7f0c01e9.xml:0`
- `UI-000158` com.xiaodianshi.tv.yst.widget.DrawEditText#password — `res/layout-v21/APKTOOL_RENAMED_0x7f0c01e9.xml:0`
- `UI-000758` androidx.constraintlayout.widget.ConstraintLayout#cl_child_exit_dialog — `res/layout-v22/APKTOOL_RENAMED_0x7f0c03b9.xml:0`
- `UI-000759` ImageView#iv_child_exit_header_bg — `res/layout-v22/APKTOOL_RENAMED_0x7f0c03b9.xml:0`
- `UI-000760` TextView#tv_child_exit_title — `res/layout-v22/APKTOOL_RENAMED_0x7f0c03b9.xml:0`
- `UI-000761` TextView#tv_child_exit_app — `res/layout-v22/APKTOOL_RENAMED_0x7f0c03b9.xml:0`
- `UI-000763` ImageView#iv_child_exit_mascot — `res/layout-v22/APKTOOL_RENAMED_0x7f0c03b9.xml:0`

### `ui` suspect 样例

- `UI-000089` com.xiaodianshi.tv.yst.widget.UpDownSwitchView#usv — `res/layout-v21/APKTOOL_RENAMED_0x7f0c0039.xml:0` (node_signal_absent_parent_layout_suspect)
- `UI-000092` com.xiaodianshi.tv.yst.widget.DrawRelativeLayout#qr_error_holder — `res/layout-v21/APKTOOL_RENAMED_0x7f0c0039.xml:0` (node_signal_absent_parent_layout_suspect)
- `UI-000093` ImageView#qr_error_refresh — `res/layout-v21/APKTOOL_RENAMED_0x7f0c0039.xml:0` (node_signal_absent_parent_layout_suspect)
- `UI-000094` TextView#qr_error_tips — `res/layout-v21/APKTOOL_RENAMED_0x7f0c0039.xml:0` (node_signal_absent_parent_layout_suspect)
- `UI-000095` ImageView#barcode — `res/layout-v21/APKTOOL_RENAMED_0x7f0c0039.xml:0` (node_signal_absent_parent_layout_suspect)
- `UI-000096` ProgressBar#qr_loading — `res/layout-v21/APKTOOL_RENAMED_0x7f0c0039.xml:0` (node_signal_absent_parent_layout_suspect)
- `UI-000097` com.xiaodianshi.tv.yst.widget.TvTextView[@string/login_scan_qr_ti] — `res/layout-v21/APKTOOL_RENAMED_0x7f0c0039.xml:0` (node_signal_absent_parent_layout_suspect)
- `UI-000099` TextView[@string/press] — `res/layout-v21/APKTOOL_RENAMED_0x7f0c0039.xml:0` (node_signal_absent_parent_layout_suspect)
- `UI-000102` TextView[@string/press_account_lo] — `res/layout-v21/APKTOOL_RENAMED_0x7f0c0039.xml:0` (node_signal_absent_parent_layout_suspect)
- `UI-000103` LinearLayout#v_pass_word_login — `res/layout-v21/APKTOOL_RENAMED_0x7f0c0039.xml:0` (node_signal_absent_parent_layout_suspect)

### `menu` missing 样例

- `MENU-000003` carousel L1 tab #2 type=1 选集 — `assets/menu_v2_default.json:0`
- `MENU-000004` carousel L1 tab #3 type=10 选集 — `assets/menu_v2_default.json:0`
- `MENU-000007` carousel L2 button #0 type=701 0.5x — `assets/menu_v2_default.json:0`
- `MENU-000008` carousel L2 button #1 type=702 0.75x — `assets/menu_v2_default.json:0`
- `MENU-000010` carousel L2 button #3 type=704 1.25x — `assets/menu_v2_default.json:0`
- `MENU-000011` carousel L2 button #4 type=705 1.5x — `assets/menu_v2_default.json:0`
- `MENU-000015` carousel L3 button #1 type=2503 单集循环 — `assets/menu_v2_default.json:0`
- `MENU-000020` carousel L4 button #3 type=903 问题反馈 — `assets/menu_v2_default.json:0`
- `MENU-000025` child_view L1 tab #1 type=34 不感兴趣 — `assets/menu_v2_default.json:0`
- `MENU-000030` child_view L2 button #2 type=5503 问题反馈 — `assets/menu_v2_default.json:0`
- `MENU-000034` common_live L1 tab #1 type=14 线路 — `assets/menu_v2_default.json:0`
- `MENU-000038` common_live L3 button #1 type=903 问题反馈 — `assets/menu_v2_default.json:0`
- `MENU-000040` common_live L4 tab #0 type=47 举报 — `assets/menu_v2_default.json:0`
- `MENU-000041` common_live_v2 L1 tab #0 type=35 关闭 — `assets/menu_v2_default.json:0`
- `MENU-000049` common_live_v2 L3 button #1 type=5201 滚动速度 — `assets/menu_v2_default.json:0`

### `menu` suspect 样例

- `MENU-000002` carousel L1 tab #1 type=29 设置 — `assets/menu_v2_default.json:0` (menu_name_partial_token_match)
- `MENU-000005` carousel L1 tab #4 type=33 播放列表 — `assets/menu_v2_default.json:0` (menu_name_partial_token_match)
- `MENU-000006` carousel L1 tab #5 type=8 清晰度 — `assets/menu_v2_default.json:0` (menu_name_partial_token_match)
- `MENU-000009` carousel L2 button #2 type=703 1.0x — `assets/menu_v2_default.json:0` (menu_name_partial_token_match)
- `MENU-000012` carousel L2 button #5 type=706 2.0x — `assets/menu_v2_default.json:0` (menu_name_partial_token_match)
- `MENU-000013` carousel L2 tab #0 type=7 播放速度 — `assets/menu_v2_default.json:0` (menu_name_partial_token_match)
- `MENU-000014` carousel L3 button #0 type=2501 自动连播 — `assets/menu_v2_default.json:0` (menu_name_partial_token_match)
- `MENU-000016` carousel L3 tab #0 type=25 播放方式 — `assets/menu_v2_default.json:0` (menu_name_partial_token_match)
- `MENU-000017` carousel L4 button #0 type=906 进度显示 — `assets/menu_v2_default.json:0` (menu_name_partial_token_match)
- `MENU-000018` carousel L4 button #1 type=901 弹幕开关 — `assets/menu_v2_default.json:0` (menu_name_partial_token_match)

### `strings` missing 样例

- `STR-000028` account_forget_button = 忘记密码 — `res/values-zh-rCN/strings.xml:30`
- `STR-000030` account_passport_button = 康佳通行证登录 — `res/values-zh-rCN/strings.xml:32`
- `STR-000031` account_password_tip = 请输入登录密码 — `res/values-zh-rCN/strings.xml:33`
- `STR-000032` account_register_button = 注册账号 — `res/values-zh-rCN/strings.xml:34`
- `STR-000033` account_tip_0 = 按 — `res/values-zh-rCN/strings.xml:35`
- `STR-000034` account_tip_1 = 回到二维码界面 — `res/values-zh-rCN/strings.xml:36`
- `STR-000035` account_username_tip = 请输入手机号 — `res/values-zh-rCN/strings.xml:37`
- `STR-000036` account_username_tip_error = 用户格式错误，请重新输入 — `res/values-zh-rCN/strings.xml:38`
- `STR-000037` action_user_cancel_login = 用户取消登录 — `res/values-zh-rCN/strings.xml:39`
- `STR-000039` cancel = 取 消 — `res/values-zh-rCN/strings.xml:41`
- `STR-000123` Player_options_title_action_quit = 播完退出 — `res/values/strings.xml:14`
- `STR-000451` introduction_cancel = 退出应用 — `res/values/strings.xml:351`
- `STR-000499` lab_warning_messge = 部分不支持或存在风险的功能可能在播控中无法显示或者造成卡顿/闪屏/音画不同步的后果,您可以返回该页面恢复默认选项. — `res/values/strings.xml:400`
- `STR-000508` lib_feed_server_error_tip = 服务器抽风了，再按一次试试吧~ — `res/values/strings.xml:409`
- `STR-000608` mod_file_browser_up_floor = 返回上一级 — `res/values/strings.xml:514`

### `strings` suspect 样例

- `STR-000041` choose_error = 加载失败,请重试 — `res/values-zh-rCN/strings.xml:43` (string_partial_substring_match)
- `STR-000043` choose_title = 手机扫码登录 — `res/values-zh-rCN/strings.xml:45` (string_partial_substring_match)
- `STR-000052` err_qr_code_timeout = 二维码已失效，请重新获取 — `res/values-zh-rCN/strings.xml:54` (string_partial_substring_match)
- `STR-000079` network_unconnected = 网络异常，请检查您的网络 — `res/values-zh-rCN/strings.xml:81` (string_partial_substring_match)
- `STR-000101` set_password = 请设置登录密码 — `res/values-zh-rCN/strings.xml:103` (string_partial_substring_match)
- `STR-000116` Player_danmaku_keyword_sync_failed = 网络异常，同步失败~ — `res/values/strings.xml:7` (string_partial_substring_match)
- `STR-000165` account_invalid = 账号密码已失效，请重新登录 — `res/values/strings.xml:56` (string_partial_substring_match)
- `STR-000219` auth_failed = "云视听播控平台鉴权失败
该节目暂时无法观看" — `res/values/strings.xml:110` (string_partial_substring_match)
- `STR-000222` auth_status_error_toast = 抱歉，你的登录状态异常! — `res/values/strings.xml:114` (string_partial_substring_match)
- `STR-000223` back_left_side = 按【返回键】回侧边列表 — `res/values/strings.xml:115` (string_partial_substring_match)

### `behavior` missing 样例

- `BEH-000025` go2Top @ VipActivity.go2Top — `smali/com/xiaodianshi/tv/yst/activity/VipActivity.smali:7680`
- `BEH-000036` getBackTip @ PauseAdEntity.getBackTip — `smali/com/xiaodianshi/tv/yst/api/entity/PauseAdEntity.smali:483`
- `BEH-000042` getBackTip @ RouterErrorFragment.getBackTip — `smali_classes5/com/xiaodianshi/tv/yst/tribe/route/RouterErrorFragment.smali:281`
- `BEH-000043` getBackTip @ RouterErrorFragment.getBackTip — `smali_classes5/com/xiaodianshi/tv/yst/tribe/route/RouterErrorFragment.smali:276`
- `BEH-000044` go2Top @ RouterErrorFragment.go2Top — `smali_classes5/com/xiaodianshi/tv/yst/tribe/route/RouterErrorFragment.smali:310`
- `BEH-000045` needShowBackTip @ RouterErrorFragment.needShowBackTip — `smali_classes5/com/xiaodianshi/tv/yst/tribe/route/RouterErrorFragment.smali:327`
- `BEH-000046` needShowBackTip @ RouterErrorFragment.needShowBackTip — `smali_classes5/com/xiaodianshi/tv/yst/tribe/route/RouterErrorFragment.smali:324`
- `BEH-000048` backProcess @ BaseActivity.backProcess$default — `smali_classes5/com/xiaodianshi/tv/yst/ui/base/BaseActivity.smali:303`
- `BEH-000049` backProcess @ BaseActivity.backProcess$default — `smali_classes5/com/xiaodianshi/tv/yst/ui/base/BaseActivity.smali:310`
- `BEH-000050` backProcess @ BaseActivity.backProcess — `smali_classes5/com/xiaodianshi/tv/yst/ui/base/BaseActivity.smali:657`
- `BEH-000063` go2Top @ DynamicViewFragment.H1 — `smali_classes5/com/xiaodianshi/tv/yst/ui/dynamicview/DynamicViewFragment.smali:854`
- `BEH-000064` getBackTip @ DynamicViewFragment.getBackTip — `smali_classes5/com/xiaodianshi/tv/yst/ui/dynamicview/DynamicViewFragment.smali:2084`
- `BEH-000065` getBackTip @ DynamicViewFragment.getBackTip — `smali_classes5/com/xiaodianshi/tv/yst/ui/dynamicview/DynamicViewFragment.smali:2079`
- `BEH-000066` go2Title @ DynamicViewFragment.go2Top — `smali_classes5/com/xiaodianshi/tv/yst/ui/dynamicview/DynamicViewFragment.smali:2267`
- `BEH-000067` go2Top @ DynamicViewFragment.go2Top — `smali_classes5/com/xiaodianshi/tv/yst/ui/dynamicview/DynamicViewFragment.smali:2251`

### `behavior` suspect 样例

- `BEH-000001` onBackPressed @ EnhancedChronosFragment.onBackPressed — `smali_classes4/com/bilibili/common/chronoscommon/EnhancedChronosFragment.smali:370` (hook_keyword_present_semantics_unverified)
- `BEH-000002` onBackPressed @ BaseToolbarFragment.q1 — `smali_classes4/com/bilibili/lib/mod/BaseToolbarFragment.smali:95` (hook_keyword_present_semantics_unverified)
- `BEH-000003` onBackPressed @ ModEnvLightBrowserFragment.onBackPressed — `smali_classes4/com/bilibili/lib/mod/ModEnvLightBrowserFragment.smali:217` (hook_keyword_present_semantics_unverified)
- `BEH-000004` onBackPressed @ SignleFragmentActivity.onBackPressed — `smali_classes4/com/bilibili/lib/mod/SignleFragmentActivity.smali:127` (hook_keyword_present_semantics_unverified)
- `BEH-000005` onBackPressed @ SignleFragmentActivity.onBackPressed — `smali_classes4/com/bilibili/lib/mod/SignleFragmentActivity.smali:119` (hook_keyword_present_semantics_unverified)
- `BEH-000006` onBackPressed @ SignleFragmentActivity.onBackPressed — `smali_classes4/com/bilibili/lib/mod/SignleFragmentActivity.smali:104` (hook_keyword_present_semantics_unverified)
- `BEH-000007` onBackPressed @ BaseAppCompatActivity.onBackPressed — `smali_classes4/com/bilibili/lib/ui/BaseAppCompatActivity.smali:107` (hook_keyword_present_semantics_unverified)
- `BEH-000008` onBackPressed @ KFCFragment.dispatchKeyEvent — `smali_classes4/com/bilibili/opd/app/bizcommon/context/KFCFragment.smali:135` (hook_keyword_present_semantics_unverified)
- `BEH-000009` onBackPressed @ KFCFragment.onBackPressed — `smali_classes4/com/bilibili/opd/app/bizcommon/context/KFCFragment.smali:630` (hook_keyword_present_semantics_unverified)
- `BEH-000010` onBackPressed @ KFCFragment.onBackPressed — `smali_classes4/com/bilibili/opd/app/bizcommon/context/KFCFragment.smali:601` (hook_keyword_present_semantics_unverified)

## 6. 启发式规则与置信度边界

### 6.1 判定规则

- **UI layout summary**：官方 layout 的命名 id / @string / 字面量文案 / smali 反推 owner class 与 app 资源 id 集合、字符串名集合、Java 字面量集合、Java 文件类名集合求交；`aligned` 需满足如 ≥2 个 id 命中且命中率≥20%、或 id+owner 类双命中、或 owner 类+文案命中、或文案命中≥2 且命中率≥50%；弱命中归 `suspect`。
- **UI layout_node**：节点自身 id / string_ref / 文案字面量命中 → `aligned`；未命中但父 layout 为 aligned/suspect → `suspect`；无 id 且无文案 → `unknown`；否则 `missing`。
- **UI selector/animation/animator**：资源名（stem）精确命中 app 资源文件名 → `aligned`；混淆名（APKTOOL_RENAMED_*）→ `unknown`；否则 `missing`。
- **菜单项**：菜单中文/英文 name 与 app 文案字面量/字符串值精确相等 → `aligned`；未精确命中但 2-gram 片段在 app 文案集合出现 → `suspect`；否则 `missing`。
- **字符串**：非框架资源；值精确命中 app 文案/字符串/布局文案 → `aligned`；去空白/占位符/标点后 loose 命中或 4 字中文片段命中 → `suspect`；框架/库资源（abc_/mtrl_/androidx_/exo_ 等）→ `unknown`；否则 `missing`。
- **行为契约**：从 smali 命中点抽取 hook、类名、方法、信号字符串/资源 id/按键常量；`aligned` 需 (owner 简单类名存在于 app 且 hook 关键词存在于 app Java 代码) 或 (官方方法内提取的字符串信号字面量在 app 文案/字面量中精确出现)；仅 hook 关键词存在或仅 owner 类存在 → `suspect`；两者都不存在 → `missing`。

### 6.2 边界（不得夸大）

- 官方 layout/资源大量被 apktool 重命名为 `APKTOOL_RENAMED_0x...`，语义映射只能借助命名 id/文案/owner class；无法映射的记 `unknown`，不代表缺失。
- `app` 是从零重写的 TV 客户端，类名/资源命名与官方不同；`missing` 只表示“启发式未找到静态信号”，可能是架构差异而非功能缺失，需结合真机端到端验证。
- 行为契约的 `suspect` 仅表示关键词在 app 代码中出现（例如 `loadMore`/`onBackPressed`），未证明按键分支、触发条件、阈值或状态机与官方一致。
- `pattern_candidate`（返回键回顶/无限列表）是同一类内多条静态证据的组合候选，仍需真机/模拟器脚本验证。
- `aligned` 仅是静态信号较强，仍可能因文案相同但交互不同而误判。

## 7. 产物文件

- `coverage.jsonl`：完整契约 + coverage 字段（机读全量）
- `coverage.csv`：扁平机读明细
- `coverage_stats.json`：聚合统计
- `COVERAGE_MATRIX.md`：本文件

