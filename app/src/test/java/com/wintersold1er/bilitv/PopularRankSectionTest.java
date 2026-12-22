package com.wintersold1er.bilitv;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.view.KeyEvent;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * GM-027 影视页「热门排行榜」纯逻辑单元测试（JVM）：
 * <ul>
 *   <li>{@link PopularRankSectionView#officialTabSeasonTypes()}——tab→season_type
 *       映射（官方 dump 实测 tab 顺序 × PGC season 惯例，Season.java:7 javadoc）；</li>
 *   <li>{@link FeedPage#gridSpanSize(int, int)}——网格 header span 判定
 *       （header 占满 6 列、数据项各 1 列）；</li>
 *   <li>{@link FeedPage#shouldLoadMore(int, int, int)}——有 header 时滚动触底
 *       翻页判定的位置偏移（与无 header 原式的等价性）；</li>
 *   <li>{@link PopularRankSectionView#firstPlayableEpId(Models.PgcSeasonDetail)}——
 *       排行卡点击后 season 详情的首个可播集选取（正片优先/兜底/空防御）；</li>
 *   <li>{@link PopularRankSectionView#shouldHandleTabKey(int, int)}——fix-tab-double-jump：
 *       方向键仅 ACTION_DOWN 触发切 tab（UP 消费不动作、其它键忽略）。</li>
 * </ul>
 * 不触碰网络/Android API；被测类静态方法不依赖实例状态。KeyEvent 常量均为
 * 编译期内联的 static final int，JVM 单测安全（android.jar 方法桩不影响）。
 */
public class PopularRankSectionTest {

    // ---------------------------------------------------------- tab→season 映射

    @Test
    public void tabSeasonTypesMatchOfficialTabOrder() {
        int[] types = PopularRankSectionView.officialTabSeasonTypes();
        // 官方 dump（main_initial.xml 1184x720）子 tab 顺序：
        // 电影榜/纪录片榜/电视剧榜/综艺榜（起点 164,649）。
        assertEquals(4, types.length);
        assertEquals("电影榜", 2, types[0]);
        assertEquals("纪录片榜", 3, types[1]);
        assertEquals("电视剧榜", 5, types[2]);
        assertEquals("综艺榜", 7, types[3]);
    }

    @Test
    public void tabSeasonTypesHaveNoDuplicatesAndNoInvalidSeason() {
        int[] types = PopularRankSectionView.officialTabSeasonTypes();
        List<Integer> distinct = new ArrayList<>();
        for (int t : types) {
            assertFalse("season_type 重复: " + t, distinct.contains(t));
            distinct.add(t);
            // Season.java:7 javadoc：1=番剧 2=电影 3=纪录片 4=国创 5=电视剧，
            // 6 无效，7=特殊活动（综艺未实测）。影视页四 tab 不得落入无效值 6。
            assertFalse("无效 season_type=6", t == 6);
            assertTrue("season_type 超出已知惯例: " + t, t >= 1 && t <= 7);
        }
        // 值集合 = {2,3,5,7}（电影/纪录片/电视剧/综艺）。
        assertEquals(Arrays.asList(2, 3, 5, 7), sortCopy(distinct));
    }

    private static List<Integer> sortCopy(List<Integer> src) {
        List<Integer> copy = new ArrayList<>(src);
        java.util.Collections.sort(copy);
        return copy;
    }

    // ---------------------------------------------------------- header span 判定

    @Test
    public void gridSpanSizeHeaderOccupiesFullSixColumns() {
        // 有 1 个 header（position 0）：占满 6 列。
        assertEquals(6, FeedPage.gridSpanSize(0, 1));
        // 数据位置各占 1 列。
        assertEquals(1, FeedPage.gridSpanSize(1, 1));
        assertEquals(1, FeedPage.gridSpanSize(5, 1));
        assertEquals(1, FeedPage.gridSpanSize(23, 1));
    }

    @Test
    public void gridSpanSizeMultiHeaderAndNoHeader() {
        // 多 header（假想 3 个）：position 0..2 全宽，3 起 1 列。
        assertEquals(6, FeedPage.gridSpanSize(0, 3));
        assertEquals(6, FeedPage.gridSpanSize(2, 3));
        assertEquals(1, FeedPage.gridSpanSize(3, 3));
        // 无 header：所有位置 1 列（与未设 span lookup 的默认行为一致）。
        assertEquals(1, FeedPage.gridSpanSize(0, 0));
        assertEquals(1, FeedPage.gridSpanSize(7, 0));
    }

    // ---------------------------------------------------------- 触底翻页偏移

    @Test
    public void shouldLoadMoreNoHeaderMatchesLegacyFormula() {
        // TRI-26：无 header 判定 = 原式 last >= itemCount-1 提前 PREFETCH_MARGIN(2)
        // 个位置；NO_POSITION(-1) 与空列表恒不触发。
        for (int itemCount = 1; itemCount <= 12; itemCount++) {
            for (int last = -1; last <= itemCount + 2; last++) {
                assertEquals("itemCount=" + itemCount + " last=" + last,
                        itemCount > 0 && last >= 0
                                && last >= itemCount - 1 - FeedPage.PREFETCH_MARGIN,
                        FeedPage.shouldLoadMore(last, 0, itemCount));
            }
        }
        assertFalse(FeedPage.shouldLoadMore(-1, 0, 5));
        assertFalse(FeedPage.shouldLoadMore(0, 0, 0));
    }

    @Test
    public void shouldLoadMoreWithHeaderShiftsByHeaderCount() {
        // 有 header：数据位置整体 +headerCount 偏移——全局位置 G 的触发判定
        // 等价于无 header 时数据位置 G-headerCount 的判定（逐点等价）。
        // last>=1 限定：last=0 时 RHS 为 NO_POSITION(-1) 恒 false，
        // 而短列表（count<=2）全局首项即进入预取窗口，LHS 可为 true。
        for (int itemCount = 1; itemCount <= 12; itemCount++) {
            for (int last = 1; last <= itemCount + 3; last++) {
                assertEquals("itemCount=" + itemCount + " last=" + last,
                        FeedPage.shouldLoadMore(last, 1, itemCount),
                        FeedPage.shouldLoadMore(last - 1, 0, itemCount));
            }
        }
        // 定点：1 header + 5 数据项，TRI-26 阈值 = 1+5-1-2 = 3 → 3/4/5 触发、2 不触发。
        assertTrue(FeedPage.shouldLoadMore(5, 1, 5));
        assertTrue(FeedPage.shouldLoadMore(4, 1, 5));
        assertTrue(FeedPage.shouldLoadMore(3, 1, 5));
        assertFalse(FeedPage.shouldLoadMore(2, 1, 5));
        // header 自身可见（last=0）且已有数据时不触发（数据末位未到）。
        assertFalse(FeedPage.shouldLoadMore(0, 1, 5));
    }

    // ---------------------------------------------------------- 首个可播集选取

    private static Episode ep(long id, int sectionType) {
        Episode e = new Episode();
        e.id = id;
        e.section_type = sectionType;
        return e;
    }

    private static Models.PgcSeasonDetail detail(Episode... episodes) {
        Models.PgcSeasonDetail d = new Models.PgcSeasonDetail();
        d.episodes = new ArrayList<>(Arrays.asList(episodes));
        return d;
    }

    @Test
    public void firstPlayableEpIdPrefersMainFeature() {
        // 正片优先（section_type=0，Episode.java 实测惯例 0=正片 2=花絮）：
        // 首元素是花絮时不得误取，应跳到首个正片。
        assertEquals(22L, PopularRankSectionView.firstPlayableEpId(
                detail(ep(11L, 2), ep(22L, 0), ep(33L, 0))));
        // 全正片：取首个。
        assertEquals(7L, PopularRankSectionView.firstPlayableEpId(detail(ep(7L, 0))));
    }

    @Test
    public void firstPlayableEpIdFallsBackToFirstValid() {
        // 无正片（全花絮）：兜底首个有效 id 集。
        assertEquals(11L, PopularRankSectionView.firstPlayableEpId(
                detail(ep(11L, 2), ep(12L, 2))));
        // 含 null 元素与无效 id（<=0）：跳过取首个有效。
        List<Episode> withNulls = new ArrayList<>();
        withNulls.add(null);
        withNulls.add(ep(0L, 0));
        withNulls.add(ep(5L, 0));
        Models.PgcSeasonDetail d = new Models.PgcSeasonDetail();
        d.episodes = withNulls;
        assertEquals(5L, PopularRankSectionView.firstPlayableEpId(d));
    }

    @Test
    public void firstPlayableEpIdEmptyDefenses() {
        // 无详情/无剧集列表/空列表/全无效 id → 0（调用方提示「暂无可播放剧集」）。
        assertEquals(0L, PopularRankSectionView.firstPlayableEpId(null));
        Models.PgcSeasonDetail noList = new Models.PgcSeasonDetail();
        noList.episodes = null;
        assertEquals(0L, PopularRankSectionView.firstPlayableEpId(noList));
        assertEquals(0L, PopularRankSectionView.firstPlayableEpId(detail()));
        assertEquals(0L, PopularRankSectionView.firstPlayableEpId(
                detail(ep(0L, 0), ep(-1L, 2))));
    }

    // ---------------------------------------------------------- tab 切换按键判定
    // fix-tab-double-jump：一次按键 = DOWN+UP 事件对。DOWN 切 tab 后 requestFocus
    // 把焦点移到新 tab，UP 派发给当时持焦视图的同一 listener——仅 DOWN 可动作。

    @Test
    public void shouldHandleTabKeyTriggersOnDirectionDown() {
        // LEFT/RIGHT 的 ACTION_DOWN 触发切 tab。
        assertTrue("RIGHT DOWN 应触发",
                PopularRankSectionView.shouldHandleTabKey(
                        KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_RIGHT));
        assertTrue("LEFT DOWN 应触发",
                PopularRankSectionView.shouldHandleTabKey(
                        KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_LEFT));
    }

    @Test
    public void shouldHandleTabKeyIgnoresActionUpOfDirectionKeys() {
        // 双跳反例：电影榜单次 RIGHT 的 UP 不得再触发（否则 DOWN 切到纪录片后
        // UP 又切到电视剧，一次按键跳 2 个 tab）；LEFT 同理（综艺 UP 不再切）。
        assertFalse("RIGHT UP 不得触发",
                PopularRankSectionView.shouldHandleTabKey(
                        KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_RIGHT));
        assertFalse("LEFT UP 不得触发",
                PopularRankSectionView.shouldHandleTabKey(
                        KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_LEFT));
        // 非 DOWN/UP 的 action（如 ACTION_MULTIPLE）对方向键同样不触发。
        assertFalse(PopularRankSectionView.shouldHandleTabKey(
                KeyEvent.ACTION_MULTIPLE, KeyEvent.KEYCODE_DPAD_RIGHT));
    }

    @Test
    public void shouldHandleTabKeyIgnoresOtherKeys() {
        // 其它键一律不触发切 tab（冒泡给既有路径：DOWN 几何搜索/OK 点击/BACK）。
        int[] otherKeys = {
                KeyEvent.KEYCODE_DPAD_UP,
                KeyEvent.KEYCODE_DPAD_DOWN,
                KeyEvent.KEYCODE_DPAD_CENTER,
                KeyEvent.KEYCODE_ENTER,
                KeyEvent.KEYCODE_BACK,
        };
        for (int keyCode : otherKeys) {
            assertFalse("keyCode=" + keyCode + " DOWN 不应触发",
                    PopularRankSectionView.shouldHandleTabKey(
                            KeyEvent.ACTION_DOWN, keyCode));
            assertFalse("keyCode=" + keyCode + " UP 不应触发",
                    PopularRankSectionView.shouldHandleTabKey(
                            KeyEvent.ACTION_UP, keyCode));
        }
    }
}
