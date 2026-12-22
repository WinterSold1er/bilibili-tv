package com.wintersold1er.bilitv;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 官方列表分页/无限加载与 BACK 回顶语义对齐纯逻辑单测（JVM）：
 *
 * <ul>
 *   <li>官方证据（decoded MainActivity.dispatchKeyEvent KEYCODE_BACK 分支 /
 *       MainRecommendFragment.go2Top / DynamicFragment.go2Top / LoadMoreHelper）：
 *       内容区持焦按 BACK 先回顶并把焦点收回顶栏，顶栏持焦才走退出/返回上层；</li>
 *   <li>{@link MainActivity#decideBackAction} 四段路由优先级与分支；</li>
 *   <li>{@link FeedPage} 触底翻页门控（loading/done/refresh/header 偏移/单列行卡）
 *       与跨页去重（VideoCard/Season/LiveRoom/自定义键/空键）；</li>
 *   <li>{@link PgcPartitionPage#filterUniqueSeasons} 与
 *       {@link HistFavBase#filterUniqueHistory}/{@link HistFavBase#filterUniqueFavMedia}
 *       跨页去重与脏项保留；</li>
 *   <li>默认视频卡去重键 bvid 优先、cid 兜底。</li>
 * </ul>
 */
public class ListPaginationBackTopAlignmentTest {

    // ------------------------------------------------------------ BACK 回顶路由

    @Test
    public void backActionOverlayClosesOverlayFirst() {
        assertEquals(MainActivity.BackAction.CLOSE_OVERLAY,
                MainActivity.decideBackAction(true, false, false));
        // 覆盖页打开时即使 tab 行隐藏/焦点在顶栏也优先关闭覆盖页
        assertEquals(MainActivity.BackAction.CLOSE_OVERLAY,
                MainActivity.decideBackAction(true, true, true));
    }

    @Test
    public void backActionHiddenTabRowRestoresTabRow() {
        assertEquals(MainActivity.BackAction.RESTORE_TAB_ROW,
                MainActivity.decideBackAction(false, true, false));
        assertEquals(MainActivity.BackAction.RESTORE_TAB_ROW,
                MainActivity.decideBackAction(false, true, true));
    }

    @Test
    public void backActionContentFocusGoesTopBeforeExit() {
        // 官方 f2()==false（标题栏未持焦）→ go2Top() 消费 BACK
        assertEquals(MainActivity.BackAction.GO_TOP,
                MainActivity.decideBackAction(false, false, false));
    }

    @Test
    public void backActionTopChromeFocusExits() {
        // 官方 f2()==true（标题栏持焦）→ onBackPressed 正常退出/返回
        assertEquals(MainActivity.BackAction.EXIT,
                MainActivity.decideBackAction(false, false, true));
    }

    // ------------------------------------------------------------ FeedPage 分页门控

    @Test
    public void triggerLoadMoreGatesOnLoadingDoneRefreshingAndEmpty() {
        // TRI-26 预取裕量=2（官方 prePosition）：count=10 阈值 = 10-1-2 = 7
        assertTrue(FeedPage.shouldTriggerLoadMore(false, false, false, 10, 9, 0));
        assertTrue(FeedPage.shouldTriggerLoadMore(false, false, false, 10, 8, 0));
        assertTrue(FeedPage.shouldTriggerLoadMore(false, false, false, 10, 7, 0));
        // 阈值更早一位 → 不触发
        assertFalse(FeedPage.shouldTriggerLoadMore(false, false, false, 10, 6, 0));
        // loading / done / 静默刷新在途 → 不触发
        assertFalse(FeedPage.shouldTriggerLoadMore(true, false, false, 10, 9, 0));
        assertFalse(FeedPage.shouldTriggerLoadMore(false, true, false, 10, 9, 0));
        assertFalse(FeedPage.shouldTriggerLoadMore(false, false, true, 10, 9, 0));
        // 空列表 → 不触发
        assertFalse(FeedPage.shouldTriggerLoadMore(false, false, false, 0, 0, 0));
        // NO_POSITION（无可见项）→ 不触发，防首屏误触发
        assertFalse(FeedPage.shouldTriggerLoadMore(false, false, false,
                1, RecyclerViewSlot.NO_POSITION, 1));
    }

    @Test
    public void triggerLoadMoreHandlesHeaderOffset() {
        // TRI-26 + header：阈值 = 1 + 5 - 1 - 2 = 3
        assertTrue(FeedPage.shouldTriggerLoadMore(false, false, false, 5, 5, 1));
        assertTrue(FeedPage.shouldTriggerLoadMore(false, false, false, 5, 4, 1));
        assertTrue(FeedPage.shouldTriggerLoadMore(false, false, false, 5, 3, 1));
        assertFalse(FeedPage.shouldTriggerLoadMore(false, false, false, 5, 2, 1));
        // 无 header：阈值 = 5 - 1 - 2 = 2
        assertTrue(FeedPage.shouldTriggerLoadMore(false, false, false, 5, 2, 0));
        assertFalse(FeedPage.shouldTriggerLoadMore(false, false, false, 5, 1, 0));
    }

    @Test
    public void shouldLoadMoreShortListAndNoPositionBoundaries() {
        // 短列表（count<=margin+1）：阈值落在首项附近，与官方 prePosition 语义一致
        assertTrue(FeedPage.shouldLoadMore(1, 0, 2));
        assertTrue(FeedPage.shouldLoadMore(0, 0, 1));
        assertTrue(FeedPage.shouldLoadMore(0, 0, 3));
        // NO_POSITION / 空列表恒不触发
        assertFalse(FeedPage.shouldLoadMore(RecyclerViewSlot.NO_POSITION, 0, 10));
        assertFalse(FeedPage.shouldLoadMore(0, 0, 0));
        assertFalse(FeedPage.shouldLoadMore(RecyclerViewSlot.NO_POSITION, 1, 5));
        assertEquals(2, FeedPage.PREFETCH_MARGIN);
    }

    // ------------------------------------------------------------ TRI-26 ChannelPage / PGC

    @Test
    public void channelAndPgcPrefetchThresholdIsOfficialPrePositionTwo() {
        // count=10 阈值=7：末位-2 触发，更早不触发
        assertTrue(ChannelPage.shouldLoadMore(7, 10));
        assertTrue(ChannelPage.shouldLoadMore(9, 10));
        assertFalse(ChannelPage.shouldLoadMore(6, 10));
        assertTrue(PgcPartitionPage.shouldLoadMore(7, 10));
        assertFalse(PgcPartitionPage.shouldLoadMore(6, 10));
        assertEquals(2, ChannelPage.PREFETCH_MARGIN);
        assertEquals(2, PgcPartitionPage.PREFETCH_MARGIN);
        // 短列表 / NO_POSITION / 空列表边界
        assertTrue(ChannelPage.shouldLoadMore(0, 2));
        assertTrue(PgcPartitionPage.shouldLoadMore(0, 1));
        assertFalse(ChannelPage.shouldLoadMore(RecyclerViewSlot.NO_POSITION, 10));
        assertFalse(PgcPartitionPage.shouldLoadMore(0, 0));
    }

    @Test
    public void channelTriggerGatesOnLoadingHasMoreErrorAndChannels() {
        assertTrue(ChannelPage.shouldTriggerLoadMore(false, true, false, true, 10, 7));
        // loading（重复请求防线）/ 无更多 / 翻页错误 footer / 无频道 → 不触发
        assertFalse(ChannelPage.shouldTriggerLoadMore(true, true, false, true, 10, 9));
        assertFalse(ChannelPage.shouldTriggerLoadMore(false, false, false, true, 10, 9));
        assertFalse(ChannelPage.shouldTriggerLoadMore(false, true, true, true, 10, 9));
        assertFalse(ChannelPage.shouldTriggerLoadMore(false, true, false, false, 10, 9));
        assertFalse(ChannelPage.shouldTriggerLoadMore(false, true, false, true, 0, 0));
    }

    @Test
    public void pgcTriggerGatesOnLoadingHasNextAndEmpty() {
        assertTrue(PgcPartitionPage.shouldTriggerLoadMore(false, true, 10, 7));
        assertFalse(PgcPartitionPage.shouldTriggerLoadMore(true, true, 10, 9));
        assertFalse(PgcPartitionPage.shouldTriggerLoadMore(false, false, 10, 9));
        assertFalse(PgcPartitionPage.shouldTriggerLoadMore(false, true, 0, 0));
        assertFalse(PgcPartitionPage.shouldTriggerLoadMore(false, true, 10, 6));
    }

    // ------------------------------------------------------------ TRI-27 DPAD_DOWN 直达

    @Test
    public void dpadDownTriggersOnlyWhenFocusInPrefetchWindowOrListCannotScroll() {
        // FeedPage：count=10, header=0 阈值=7；持焦末行/前2行触发
        assertTrue(FeedPage.shouldLoadMoreOnDpadDown(true, 9, 9, 0, 10));
        assertTrue(FeedPage.shouldLoadMoreOnDpadDown(true, 7, 9, 0, 10));
        // 持焦远离末位且可继续下滚 → 不触发（焦点正常 DOWN 移动）
        assertFalse(FeedPage.shouldLoadMoreOnDpadDown(true, 3, 5, 0, 10));
        // 无法下滚（已到底）且焦点在列表内 → 直达触发
        assertTrue(FeedPage.shouldLoadMoreOnDpadDown(false, 3, 9, 0, 10));
        // 无焦点 / NO_POSITION / 空列表 → 不触发
        assertFalse(FeedPage.shouldLoadMoreOnDpadDown(false,
                RecyclerViewSlot.NO_POSITION, 9, 0, 10));
        assertFalse(FeedPage.shouldLoadMoreOnDpadDown(false, 0,
                RecyclerViewSlot.NO_POSITION, 0, 10));
        assertFalse(FeedPage.shouldLoadMoreOnDpadDown(false, 0, 0, 0, 0));
        // header 偏移：count=5, header=1 阈值=3
        assertTrue(FeedPage.shouldLoadMoreOnDpadDown(true, 3, 5, 1, 5));
        assertFalse(FeedPage.shouldLoadMoreOnDpadDown(true, 2, 4, 1, 5));
        // Channel / PGC 同语义（无 header）
        assertTrue(ChannelPage.shouldLoadMoreOnDpadDown(true, 8, 9, 10));
        assertFalse(ChannelPage.shouldLoadMoreOnDpadDown(true, 6, 6, 10));
        assertTrue(ChannelPage.shouldLoadMoreOnDpadDown(false, 0, 9, 10));
        assertTrue(PgcPartitionPage.shouldLoadMoreOnDpadDown(true, 7, 9, 10));
        assertFalse(PgcPartitionPage.shouldLoadMoreOnDpadDown(true, 5, 5, 10));
        assertFalse(PgcPartitionPage.shouldLoadMoreOnDpadDown(true, 9, 9, 0));
    }

    @Test
    public void dpadDownRetriesWhenFocusAbovePrefetchWindowAndViewportAtBottom() {
        // reviewer-r7b 反例（纯逻辑谓词部分）：count=10 阈值=7，持焦 focused=3
        // 在预取窗口上方、末可见 lastVisible=9 已到底。此时 canScrollDown=false
        // 是滚动度量 offset+extent 已达 range 时的真实值（见
        // dpadDownKeyListenerIsListScopedAndNonConsuming 的源码结构断言：三页
        // handler 均经 canScrollDownFromMetrics 判定，而非恒 true 的无参
        // canScrollVertically），第二分支必须触发以便失败后重试同页。
        // 对照：仅把 canScrollDown 改为 true（仍可下滚）则不触发——证明重试
        // 依赖到底判定，而非持焦/末可见单独决定。
        assertTrue(FeedPage.shouldLoadMoreOnDpadDown(false, 3, 9, 0, 10));
        assertFalse(FeedPage.shouldLoadMoreOnDpadDown(true, 3, 9, 0, 10));
        assertTrue(ChannelPage.shouldLoadMoreOnDpadDown(false, 3, 9, 10));
        assertFalse(ChannelPage.shouldLoadMoreOnDpadDown(true, 3, 9, 10));
        assertTrue(PgcPartitionPage.shouldLoadMoreOnDpadDown(false, 3, 9, 10));
        assertFalse(PgcPartitionPage.shouldLoadMoreOnDpadDown(true, 3, 9, 10));
        // 已到底但末可见仍未进入预取窗口（lastVisible=6<7）→ 不重试，
        // 避免把第二分支变成无条件直达。
        assertFalse(FeedPage.shouldLoadMoreOnDpadDown(false, 3, 6, 0, 10));
        assertFalse(ChannelPage.shouldLoadMoreOnDpadDown(false, 3, 6, 10));
        assertFalse(PgcPartitionPage.shouldLoadMoreOnDpadDown(false, 3, 6, 10));
        // 注：翻页失败后 loading/done 复位、page 不推进属生产 fetch 错误路径，
        // 本纯逻辑测试只断言 DPAD_DOWN 在上述状态下会尝试 maybeLoadMore；
        // 门控复位本身不由此处伪造。
    }

    @Test
    public void canScrollDownFromMetricsIsFalseOnlyAtBottom() {
        // 仍有向下余量：offset+extent < range → true（第二分支不触发）
        assertTrue(FeedPage.canScrollDownFromMetrics(0, 500, 1000));
        assertTrue(ChannelPage.canScrollDownFromMetrics(499, 500, 1000));
        assertTrue(PgcPartitionPage.canScrollDownFromMetrics(0, 1, 2));
        // 恰好到底：offset+extent == range → false（第二分支可达）
        assertFalse(FeedPage.canScrollDownFromMetrics(500, 500, 1000));
        assertFalse(ChannelPage.canScrollDownFromMetrics(0, 1000, 1000));
        assertFalse(PgcPartitionPage.canScrollDownFromMetrics(250, 750, 1000));
        // 空内容 range=0 → false（无可滚空间）
        assertFalse(FeedPage.canScrollDownFromMetrics(0, 0, 0));
        assertFalse(ChannelPage.canScrollDownFromMetrics(0, 0, 0));
        assertFalse(PgcPartitionPage.canScrollDownFromMetrics(0, 0, 0));
    }

    /** 避免在纯逻辑测试中直接依赖 RecyclerView 常量初始化。 */
    private static final class RecyclerViewSlot {
        static final int NO_POSITION = -1;
    }

    // ------------------------------------------------------------ FeedPage 去重

    private static Models.VideoCard video(String bvid, long cid) {
        Models.VideoCard c = new Models.VideoCard();
        c.bvid = bvid;
        c.cid = cid;
        c.title = "t";
        return c;
    }

    @Test
    public void defaultItemKeyPrefersBvidThenCid() {
        assertEquals("bvid:BV1xx", FeedPage.defaultItemKey(video("BV1xx", 9)));
        assertEquals("bvid:BV2", FeedPage.defaultItemKey(video("  BV2  ", 0)));
        assertEquals("cid:9", FeedPage.defaultItemKey(video("", 9)));
        assertEquals("cid:9", FeedPage.defaultItemKey(video(null, 9)));
        assertNull(FeedPage.defaultItemKey(video("", 0)));

        Season s = new Season();
        s.season_id = 42;
        assertEquals("season:42", FeedPage.defaultItemKey(s));
        Season zero = new Season();
        assertNull(FeedPage.defaultItemKey(zero));

        LiveRoom r = new LiveRoom();
        r.roomid = 7;
        assertEquals("room:7", FeedPage.defaultItemKey(r));
        LiveRoom badRoom = new LiveRoom();
        assertNull(FeedPage.defaultItemKey(badRoom));
        assertNull(FeedPage.defaultItemKey(null));
        assertNull(FeedPage.defaultItemKey("unknown"));
    }

    @Test
    public void filterNewItemsDropsCrossPageDuplicatesAndKeepsUnknownKeys() {
        Set<String> seen = new HashSet<>();
        Models.VideoCard a = video("A", 0);
        Models.VideoCard b = video("B", 0);
        Models.VideoCard aDup = video("A", 0);
        Models.VideoCard noKey = video("", 0);

        List<Models.VideoCard> first =
                FeedPage.filterNewItems(Arrays.asList(a, b, noKey), seen, null);
        assertEquals(3, first.size());
        assertEquals(2, seen.size());

        // 第二页：A 重复丢弃，C 新增，无键项不去重原样保留
        Models.VideoCard c = video("C", 0);
        List<Models.VideoCard> second =
                FeedPage.filterNewItems(Arrays.asList(aDup, c, noKey), seen, null);
        assertEquals(2, second.size());
        assertSame(c, second.get(0));
        assertSame(noKey, second.get(1));

        // 同页重复只保留首个
        Set<String> fresh = new HashSet<>();
        Models.VideoCard a2 = video("A", 0);
        List<Models.VideoCard> dedup =
                FeedPage.filterNewItems(Arrays.asList(a, a2), fresh, null);
        assertEquals(1, dedup.size());
        assertSame(a, dedup.get(0));

        // null 输入与 null 条目防御
        assertTrue(FeedPage.filterNewItems(null, new HashSet<>(), null).isEmpty());
        List<Models.VideoCard> withNull =
                FeedPage.filterNewItems(Arrays.asList(null, a), new HashSet<>(), null);
        assertEquals(1, withNull.size());
    }

    @Test
    public void filterNewItemsUsesCustomKeyExtractor() {
        FeedPage.KeyExtractor<String> extractor = item -> item == null ? null : item.toLowerCase();
        Set<String> seen = new HashSet<>();
        List<String> out = FeedPage.filterNewItems(
                Arrays.asList("A", "a", "B", null), seen, extractor);
        assertEquals(Arrays.asList("A", "B"), out);
        assertTrue(seen.contains("a"));
        assertTrue(seen.contains("b"));
    }

    // ------------------------------------------------------------ PGC 去重

    private static Season season(long id) {
        Season s = new Season();
        s.season_id = id;
        s.title = "s" + id;
        return s;
    }

    @Test
    public void pgcFilterUniqueSeasonsDeduplicatesAndKeepsInvalidIdItems() {
        Set<Long> seen = new HashSet<>();
        Season s1 = season(1);
        Season s1Dup = season(1);
        Season s2 = season(2);
        Season invalid = season(0);
        List<Season> out = PgcPartitionPage.filterUniqueSeasons(
                Arrays.asList(s1, s1Dup, s2, invalid, null), seen);
        assertEquals(3, out.size());
        assertSame(s1, out.get(0));
        assertSame(s2, out.get(1));
        assertSame(invalid, out.get(2));
        assertTrue(seen.contains(1L));
        assertTrue(seen.contains(2L));
        assertFalse(seen.contains(0L));
        assertTrue(PgcPartitionPage.filterUniqueSeasons(null, new HashSet<>()).isEmpty());
    }

    // ------------------------------------------------------------ 历史/收藏去重

    private static Models.HistoryItem historyItem(String bvid, long epid, long kid, long oid) {
        Models.HistoryItem item = new Models.HistoryItem();
        item.title = "h";
        Models.HistoryRef ref = new Models.HistoryRef();
        ref.bvid = bvid;
        ref.epid = epid;
        ref.oid = oid;
        item.history = ref;
        item.kid = kid;
        return item;
    }

    @Test
    public void historyFilterDeduplicatesByBvidEpidOrOid() {
        Set<String> seen = new HashSet<>();
        Models.HistoryItem archive = historyItem("BV1", 0, 0, 0);
        Models.HistoryItem archiveDup = historyItem("BV1", 0, 0, 0);
        Models.HistoryItem pgc = historyItem("", 100, 9, 0);
        Models.HistoryItem pgcDup = historyItem("", 100, 9, 0);
        Models.HistoryItem live = historyItem("", 0, 0, 55);
        Models.HistoryItem noRef = new Models.HistoryItem();
        List<Models.HistoryItem> out = HistFavBase.filterUniqueHistory(
                Arrays.asList(archive, archiveDup, pgc, pgcDup, live, noRef, null), seen);
        assertEquals(4, out.size());
        assertSame(archive, out.get(0));
        assertSame(pgc, out.get(1));
        assertSame(live, out.get(2));
        assertSame(noRef, out.get(3));
        assertTrue(HistFavBase.filterUniqueHistory(null, new HashSet<>()).isEmpty());
    }

    @Test
    public void favMediaFilterDeduplicatesByBvidOrTitleAndFavTime() {
        Set<String> seen = new HashSet<>();
        Models.FavMedia m1 = new Models.FavMedia();
        m1.bvid = "BV9";
        Models.FavMedia m1Dup = new Models.FavMedia();
        m1Dup.bvid = "BV9";
        Models.FavMedia noBvid = new Models.FavMedia();
        noBvid.title = "audio";
        noBvid.fav_time = 123;
        Models.FavMedia noBvidOther = new Models.FavMedia();
        noBvidOther.title = "audio";
        noBvidOther.fav_time = 456;
        List<Models.FavMedia> out = HistFavBase.filterUniqueFavMedia(
                Arrays.asList(m1, m1Dup, noBvid, noBvidOther, null), seen);
        assertEquals(3, out.size());
        assertSame(m1, out.get(0));
        assertSame(noBvid, out.get(1));
        assertSame(noBvidOther, out.get(2));
        assertTrue(HistFavBase.filterUniqueFavMedia(null, new HashSet<>()).isEmpty());
    }

    // ------------------------------------------------------------ reviewer-r5a2 #1/#5 夹切换守卫与无键去重

    @Test
    public void staleMediaCallbackDetectsSeqOrFolderMismatch() {
        // 同代际同夹：有效回调
        assertFalse(HistFavBase.isStaleMediaCallback(3, 3, 42L, 42L));
        // 代际已递增（closeFolder/openFolder/新请求作废旧请求）：过期
        assertTrue(HistFavBase.isStaleMediaCallback(1, 2, 42L, 42L));
        // folderId 不同（夹 A 回调落入夹 B）：过期
        assertTrue(HistFavBase.isStaleMediaCallback(2, 2, 42L, 43L));
        assertTrue(HistFavBase.isStaleMediaCallback(1, 2, 42L, 43L));
    }

    @Test
    public void favMediaKeyReturnsNullOnlyWhenAllIdentifiersEmpty() {
        Models.FavMedia byBvid = new Models.FavMedia();
        byBvid.bvid = "BV1";
        byBvid.title = "x";
        byBvid.fav_time = 9;
        assertEquals("bvid:BV1", HistFavBase.favMediaKey(byBvid));

        Models.FavMedia byTitleTime = new Models.FavMedia();
        byTitleTime.title = "audio";
        byTitleTime.fav_time = 123;
        assertEquals("t:audio@123", HistFavBase.favMediaKey(byTitleTime));

        Models.FavMedia byTitleOnly = new Models.FavMedia();
        byTitleOnly.title = "only-title";
        assertEquals("t:only-title@0", HistFavBase.favMediaKey(byTitleOnly));

        Models.FavMedia byTimeOnly = new Models.FavMedia();
        byTimeOnly.fav_time = 77;
        assertEquals("t:@77", HistFavBase.favMediaKey(byTimeOnly));

        // bvid/title/fav_time（及无 cid/oid 可用）全空 → 无键保留
        Models.FavMedia allEmpty = new Models.FavMedia();
        assertNull(HistFavBase.favMediaKey(allEmpty));
        Models.FavMedia emptyStrings = new Models.FavMedia();
        emptyStrings.bvid = "";
        emptyStrings.title = "";
        emptyStrings.fav_time = 0;
        assertNull(HistFavBase.favMediaKey(emptyStrings));
        assertNull(HistFavBase.favMediaKey(null));
    }

    @Test
    public void favMediaFilterKeepsAllEmptyKeyEntriesInsteadOfCollapsing() {
        Set<String> seen = new HashSet<>();
        Models.FavMedia first = new Models.FavMedia();
        Models.FavMedia second = new Models.FavMedia();
        Models.FavMedia third = new Models.FavMedia();
        third.bvid = "";
        third.title = "";
        third.fav_time = 0;
        List<Models.FavMedia> out = HistFavBase.filterUniqueFavMedia(
                Arrays.asList(first, second, third), seen);
        // 修复前三者同为 "t:@0" 只留首条；现无键均保留且不登记 seen
        assertEquals(3, out.size());
        assertSame(first, out.get(0));
        assertSame(second, out.get(1));
        assertSame(third, out.get(2));
        assertTrue(seen.isEmpty());
    }

    // ------------------------------------------------------------ reviewer-r5a2 #3 焦点恢复纯谓词

    @Test
    public void shouldRestoreGridFocusOnlyWhenGloballyFocusless() {
        // grid 与全局均无焦点（真正悬空）：恢复
        assertTrue(FeedPage.shouldRestoreGridFocus(false, false));
        // grid 内已有焦点：不重复抢
        assertFalse(FeedPage.shouldRestoreGridFocus(true, false));
        assertFalse(FeedPage.shouldRestoreGridFocus(true, true));
        // grid 无焦点但顶栏 tab/气泡已持焦：不得窃取用户焦点
        assertFalse(FeedPage.shouldRestoreGridFocus(false, true));
    }

    // ------------------------------------------------------------ 源码结构断言（诚实边界）
    //
    // FeedPage/PgcPartitionPage/SearchActivity/MainActivity 的 Activity/View
    // 状态机依赖 Android 运行时，JVM unitTests（returnDefaultValues）无法实例化；
    // 故纯逻辑（谓词/守卫/去重键）直接断言真行为，异步接线（同步异常复位、
    // 代际丢弃、游标仅成功推进、BACK 滚顶+焦点）以源码结构断言核对分支存在与
    // 顺序，不得误读为运行时覆盖。

    private static String readSource(String fileName) throws IOException {
        Path[] candidates = {
                Paths.get("src/main/java/com/wintersold1er/bilitv", fileName),
                Paths.get("app/src/main/java/com/wintersold1er/bilitv", fileName),
        };
        for (Path p : candidates) {
            if (Files.isRegularFile(p)) {
                return new String(Files.readAllBytes(p), StandardCharsets.UTF_8);
            }
        }
        throw new AssertionError("source not found for " + fileName);
    }

    private static String segment(String source, String startMarker, String endMarker) {
        int start = source.indexOf(startMarker);
        assertTrue("marker not found: " + startMarker, start >= 0);
        int end = endMarker == null ? source.length() : source.indexOf(endMarker, start);
        assertTrue("end marker not found after " + startMarker + ": " + endMarker, end > start);
        return source.substring(start, end);
    }

    @Test
    public void feedFetchSyncExceptionResetsLoadingAndCursorOnlyAdvancesOnSuccess()
            throws IOException {
        String src = readSource("FeedPage.java");
        String fetch = segment(src, "private void fetch(int p)", "private void maybeLoadMore()");
        // loader.fetch 位于 try 内且 catch 复位走与 onError 等价的 handler
        assertTrue(fetch.indexOf("try {") >= 0
                && fetch.indexOf("try {") < fetch.indexOf("loader.fetch("));
        assertTrue(fetch.contains("catch (RuntimeException e)"));
        assertTrue(fetch.contains("handleFetchError(gen,"));
        String handler = segment(src, "private void handleFetchError",
                "private void maybeLoadMore()");
        assertTrue(handler.contains("loading = false;"));
        // 失败处理绝不推进 page（同页重试）；成功 onResult 才推进
        assertFalse(handler.contains("page ="));
        assertTrue(fetch.contains("page = requestedPage;"));
    }

    @Test
    public void pgcLoadSeqDiscardsStaleAndEmptyLaterPageDoesNotAdvanceCursor()
            throws IOException {
        String src = readSource("PgcPartitionPage.java");
        String load = segment(src, "private void loadPage(final int page)",
                "private void handleLoadError");
        assertTrue(load.contains("final int seq = ++loadSeq;"));
        assertTrue(load.contains("if (seq != loadSeq)"));
        assertTrue(load.contains("catch (RuntimeException e)"));
        assertTrue(load.contains("handleLoadError(seq, requestPage,"));
        String emptyBranch = segment(load, "if (data == null || data.list == null",
                "hasNext = data.has_next == 1;");
        // 空页：page1 清空置 currentPage=0；page>1 仅 hasNext=false，游标不推进
        assertTrue(emptyBranch.contains("hasNext = false;"));
        assertFalse(emptyBranch.contains("currentPage = requestPage;"));
        assertTrue(load.contains("currentPage = requestPage;"));
        String handler = segment(src, "private void handleLoadError",
                "static List<Season> filterUniqueSeasons");
        assertTrue(handler.contains("loading = false;"));
        assertFalse(handler.contains("currentPage ="));
    }

    @Test
    public void searchActivityPageAdvancesOnlyOnSuccess() throws IOException {
        String src = readSource("SearchActivity.java");
        String apply = segment(src, "private void applySearchData",
                "private void applyTabsFromApi");
        assertTrue(apply.contains("page = nextPage;"));
        String doSearch = segment(src, "private void doSearchPage(final int nextPage)",
                "private void applySearchData");
        String onError = segment(doSearch, "public void onError(String reason)",
                "}));");
        assertTrue(onError.contains("searching = false;"));
        assertFalse(onError.contains("page ="));
        assertTrue(doSearch.contains("if (seq != searchSeq)"));
    }

    @Test
    public void restoreFocusAfterAppendUsesGlobalFocusNotGridOnly() throws IOException {
        String src = readSource("FeedPage.java");
        String restore = segment(src, "private void restoreFocusAfterAppend",
                "static boolean shouldRestoreGridFocus");
        assertTrue(restore.contains("shouldRestoreGridFocus("));
        assertTrue(restore.contains("hasGlobalFocus()"));
        assertFalse(restore.contains("if (grid.findFocus() != null)"));
        String hasGlobal = segment(src, "private boolean hasGlobalFocus()",
                "public boolean isAtTop()");
        assertTrue(hasGlobal.contains("getCurrentFocus()"));
        assertTrue(hasGlobal.contains("getRootView()"));
    }

    @Test
    public void handleBackNavigationGoTopScrollsAndRestoresTabFocus() throws IOException {
        String src = readSource("MainActivity.java");
        String back = segment(src, "private boolean handleBackNavigation()",
                "private void handleBackKeyExit()");
        String goTop = segment(back, "case GO_TOP:", "case EXIT:");
        assertTrue(goTop.contains("scrollToTop();"));
        assertTrue(goTop.contains("homeScroll.scrollTo(0, 0);"));
        assertTrue(goTop.contains("restoreTabFocus();"));
    }

    @Test
    public void restoreTabRowBranchIsUnreachableWhileTabScrollNeverHidden()
            throws IOException {
        String src = readSource("MainActivity.java");
        // 全仓仅设 VISIBLE，从未设 GONE → hiddenTabRow 入参恒 false，
        // RESTORE_TAB_ROW 分支当前不可达（防御保留，非运行时覆盖）。
        assertFalse(src.contains("tabScroll.setVisibility(View.GONE)"));
        assertTrue(src.contains("tabScroll.setVisibility(View.VISIBLE)"));
        String back = segment(src, "private boolean handleBackNavigation()",
                "private void handleBackKeyExit()");
        assertTrue(back.contains("case RESTORE_TAB_ROW:"));
    }

    @Test
    public void histFavMediaCallbacksGuardedBySeqAndFolderId() throws IOException {
        String src = readSource("HistFavBase.java");
        String load = segment(src, "private void loadMediaPage(final int page)",
                "private void mediaLoadError");
        assertTrue(load.contains("final int seq = ++mediaLoadSeq;"));
        assertTrue(load.contains("final long folderId = currentFolderId;"));
        assertTrue(load.contains("BiliClient.fetchFavList(folderId, page"));
        assertTrue(load.contains("isStaleMediaCallback(seq, mediaLoadSeq, folderId, currentFolderId)"));
        String open = segment(src, "private void openFolder",
                "private void closeFolder()");
        assertTrue(open.contains("mediaLoadSeq++"));
        assertTrue(open.contains("mediaLoading = false;"));
        String close = segment(src, "private void closeFolder()",
                "private void loadMediaPage");
        assertTrue(close.contains("mediaLoadSeq++"));
        assertTrue(close.contains("mediaLoading = false;"));
        assertTrue(close.contains("mediaPage = 0;"));
    }

    // ------------------------------------------------------------ TRI-27 接线（源码结构断言）

    @Test
    public void dpadDownKeyListenerIsListScopedAndNonConsuming() throws IOException {
        // 三页均仅在内容列表上挂 OnKeyListener，ACTION_DOWN+DPAD_DOWN → 直达，
        // 恒 return false 不消费（焦点移动不被破坏），且复用 maybeLoadMore 门控。
        String feed = readSource("FeedPage.java");
        String feedListener = segment(feed, "grid.setOnKeyListener",
                "    /** 重置并加载第 1 页。 */");
        assertTrue(feedListener.contains("KeyEvent.ACTION_DOWN"));
        assertTrue(feedListener.contains("KEYCODE_DPAD_DOWN"));
        assertTrue(feedListener.contains("onDpadDownLoadMore();"));
        assertTrue(feedListener.contains("return false;"));
        String feedHandler = segment(feed, "private void onDpadDownLoadMore()",
                "    /** 当前焦点是否位于 grid 子项内");
        assertTrue(feedHandler.contains("shouldLoadMoreOnDpadDown("));
        // 已到底判定必须来自滚动度量（offset+extent<range）：recyclerview 1.3.2
        // 的 LayoutManager 只有无参 canScrollVertically（垂直 LM 恒 true），
        // 用它谓词第二分支（已到底重试）生产永不成立。
        assertTrue(feedHandler.contains("canScrollDownFromMetrics("));
        assertTrue(feedHandler.contains("computeVerticalScrollOffset()"));
        assertTrue(feedHandler.contains("computeVerticalScrollExtent()"));
        assertTrue(feedHandler.contains("computeVerticalScrollRange()"));
        assertFalse(feedHandler.contains("canScrollVertically()"));
        assertTrue(feedHandler.contains("maybeLoadMore();"));

        String channel = readSource("ChannelPage.java");
        String channelListener = segment(channel, "list.setOnKeyListener",
                "    /**\n     * 频道行卡适配器");
        assertTrue(channelListener.contains("KEYCODE_DPAD_DOWN"));
        assertTrue(channelListener.contains("return false;"));
        String channelHandler = segment(channel, "private void onDpadDownLoadMore()",
                "    // ==================== 数据加载");
        assertTrue(channelHandler.contains("shouldLoadMoreOnDpadDown("));
        assertTrue(channelHandler.contains("canScrollDownFromMetrics("));
        assertTrue(channelHandler.contains("computeVerticalScrollOffset()"));
        assertTrue(channelHandler.contains("computeVerticalScrollExtent()"));
        assertTrue(channelHandler.contains("computeVerticalScrollRange()"));
        assertFalse(channelHandler.contains("canScrollVertically()"));
        assertTrue(channelHandler.contains("maybeLoadMore();"));

        String pgc = readSource("PgcPartitionPage.java");
        String pgcListener = segment(pgc, "list.setOnKeyListener",
                "    private void maybeLoadMore()");
        assertTrue(pgcListener.contains("KEYCODE_DPAD_DOWN"));
        assertTrue(pgcListener.contains("return false;"));
        String pgcHandler = segment(pgc, "private void onDpadDownLoadMore()",
                "    // ==================== 数据加载");
        assertTrue(pgcHandler.contains("shouldLoadMoreOnDpadDown("));
        assertTrue(pgcHandler.contains("canScrollDownFromMetrics("));
        assertTrue(pgcHandler.contains("computeVerticalScrollOffset()"));
        assertTrue(pgcHandler.contains("computeVerticalScrollExtent()"));
        assertTrue(pgcHandler.contains("computeVerticalScrollRange()"));
        assertFalse(pgcHandler.contains("canScrollVertically()"));
        assertTrue(pgcHandler.contains("maybeLoadMore();"));
    }

    @Test
    public void maybeLoadMoreUsesPrefetchPredicateNotLastOnly() throws IOException {
        // TRI-26：三页 maybeLoadMore 均经 shouldTriggerLoadMore（预取裕量），
        // 不再仅 last >= itemCount - 1 的末位判定。
        String feed = readSource("FeedPage.java");
        String feedMaybe = segment(feed, "private void maybeLoadMore()",
                "    /**\n     * 触底翻页门控");
        assertTrue(feedMaybe.contains("shouldTriggerLoadMore("));
        assertFalse(feedMaybe.contains("last >= headerCount"));
        String channel = readSource("ChannelPage.java");
        String channelMaybe = segment(channel, "private void maybeLoadMore()",
                "    /**\n     * TRI-26 纯函数");
        assertTrue(channelMaybe.contains("shouldTriggerLoadMore("));
        assertFalse(channelMaybe.contains("last >= rowAdapter.getItemCount() - 1"));
        String pgc = readSource("PgcPartitionPage.java");
        String pgcMaybe = segment(pgc, "private void maybeLoadMore()",
                "    /**\n     * TRI-26 纯函数");
        assertTrue(pgcMaybe.contains("shouldTriggerLoadMore("));
        assertFalse(pgcMaybe.contains("last >= adapter.getItemCount() - 1"));
    }
}
