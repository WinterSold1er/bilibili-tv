package com.wintersold1er.bilitv;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;

import org.junit.Test;

import java.lang.reflect.Type;

/**
 * 历史/收藏页 P1-5 官方对齐纯逻辑单测（JVM）：
 *
 * <ul>
 *   <li>历史子 tab 过滤按官方 decoded {@code Business} 业务码精确映射：
 *       全部=all / 连载=series / 影视=pgc / 视频=archive / 课堂=cheese
 *       （证据：smali Business.HISTORY_SERIES/PGC/UGC 常量与 PlayHistory cheese）；</li>
 *   <li>旧客户端启发式映射（bangumi/pgc→连载、movie/teleplay→影视、
 *       kid/class/course→课堂）不得再跨业务误配；</li>
 *   <li>过滤与播放分流一致性：连载/影视 tab 命中的连载系条目
 *       （series/pgc/bangumi）由 {@link HistCardAdapter#isSerialBusiness}
 *       统一判定，series 条目 bvid 空/epid&gt;0 必须走 PGC 播放而非 TOAST；</li>
 *   <li>空态文案逐字对齐官方 PageStateFragment.showNothing 默认值
 *       "什么都还没有呢 (￣▽￣)" 与 favorites feed nothing_show "什么都没有呢~"。</li>
 * </ul>
 */
public class HistFavOfficialAlignmentTest {

    private static final Gson GSON = new Gson();
    private static final Type HISTORY_ENV_TYPE =
            new TypeToken<Models.Envelope<Models.HistoryData>>() {
            }.getType();

    private static Models.HistoryItem itemWithBusiness(String business) {
        return itemWithBusiness(business, 0L, "");
    }

    private static Models.HistoryItem itemWithBusiness(String business, long epid, String bvid) {
        Models.HistoryItem item = new Models.HistoryItem();
        item.title = "t";
        Models.HistoryRef ref = new Models.HistoryRef();
        ref.business = business;
        ref.epid = epid;
        ref.bvid = bvid;
        item.history = ref;
        return item;
    }

    @Test
    public void officialBusinessConstantsMatchDecodedSmali() {
        assertEquals("series", HistFavBase.BUSINESS_SERIES);
        assertEquals("pgc", HistFavBase.BUSINESS_PGC);
        assertEquals("archive", HistFavBase.BUSINESS_ARCHIVE);
        assertEquals("cheese", HistFavBase.BUSINESS_CHEESE);
    }

    @Test
    public void historyTabMappingIsExactOfficialBusinessCode() {
        Models.HistoryItem series = itemWithBusiness("series");
        Models.HistoryItem pgc = itemWithBusiness("pgc");
        Models.HistoryItem archive = itemWithBusiness("archive");
        Models.HistoryItem cheese = itemWithBusiness("cheese");
        Models.HistoryItem unknown = itemWithBusiness("live");
        Models.HistoryItem empty = itemWithBusiness("");
        Models.HistoryItem noRef = new Models.HistoryItem();

        // 全部：任意非空条目
        assertTrue(HistFavBase.matchesHistoryTab(series, HistFavBase.HISTORY_TAB_ALL));
        assertTrue(HistFavBase.matchesHistoryTab(pgc, HistFavBase.HISTORY_TAB_ALL));
        assertTrue(HistFavBase.matchesHistoryTab(archive, HistFavBase.HISTORY_TAB_ALL));
        assertTrue(HistFavBase.matchesHistoryTab(cheese, HistFavBase.HISTORY_TAB_ALL));
        assertTrue(HistFavBase.matchesHistoryTab(unknown, HistFavBase.HISTORY_TAB_ALL));
        assertTrue(HistFavBase.matchesHistoryTab(noRef, HistFavBase.HISTORY_TAB_ALL));
        assertFalse(HistFavBase.matchesHistoryTab(null, HistFavBase.HISTORY_TAB_ALL));

        // 连载 = series（仅此一码）
        assertTrue(HistFavBase.matchesHistoryTab(series, HistFavBase.HISTORY_TAB_SERIES));
        assertFalse(HistFavBase.matchesHistoryTab(pgc, HistFavBase.HISTORY_TAB_SERIES));
        assertFalse(HistFavBase.matchesHistoryTab(
                itemWithBusiness("bangumi"), HistFavBase.HISTORY_TAB_SERIES));

        // 影视 = pgc（仅此一码）
        assertTrue(HistFavBase.matchesHistoryTab(pgc, HistFavBase.HISTORY_TAB_PGC));
        assertFalse(HistFavBase.matchesHistoryTab(series, HistFavBase.HISTORY_TAB_PGC));
        assertFalse(HistFavBase.matchesHistoryTab(
                itemWithBusiness("movie"), HistFavBase.HISTORY_TAB_PGC));
        assertFalse(HistFavBase.matchesHistoryTab(
                itemWithBusiness("teleplay"), HistFavBase.HISTORY_TAB_PGC));

        // 视频 = archive（仅此一码）
        assertTrue(HistFavBase.matchesHistoryTab(archive, HistFavBase.HISTORY_TAB_ARCHIVE));
        assertFalse(HistFavBase.matchesHistoryTab(pgc, HistFavBase.HISTORY_TAB_ARCHIVE));

        // 课堂 = cheese（仅此一码）
        assertTrue(HistFavBase.matchesHistoryTab(cheese, HistFavBase.HISTORY_TAB_CHEESE));
        assertFalse(HistFavBase.matchesHistoryTab(
                itemWithBusiness("kid"), HistFavBase.HISTORY_TAB_CHEESE));
        assertFalse(HistFavBase.matchesHistoryTab(
                itemWithBusiness("class"), HistFavBase.HISTORY_TAB_CHEESE));
        assertFalse(HistFavBase.matchesHistoryTab(
                itemWithBusiness("course"), HistFavBase.HISTORY_TAB_CHEESE));
        assertFalse(HistFavBase.matchesHistoryTab(
                itemWithBusiness("classroom"), HistFavBase.HISTORY_TAB_CHEESE));

        // 空 business / 缺 history / 非法 tab 下标不匹配非「全部」tab
        assertFalse(HistFavBase.matchesHistoryTab(empty, HistFavBase.HISTORY_TAB_SERIES));
        assertFalse(HistFavBase.matchesHistoryTab(noRef, HistFavBase.HISTORY_TAB_PGC));
        assertFalse(HistFavBase.matchesHistoryTab(archive, -1));
        assertFalse(HistFavBase.matchesHistoryTab(archive, 5));
    }

    @Test
    public void mixedHistoryListFiltersToExpectedCountPerTab() {
        Models.HistoryItem[] all = new Models.HistoryItem[] {
                itemWithBusiness("series"),
                itemWithBusiness("series"),
                itemWithBusiness("pgc"),
                itemWithBusiness("archive"),
                itemWithBusiness("archive"),
                itemWithBusiness("archive"),
                itemWithBusiness("cheese"),
                itemWithBusiness("live"),
        };
        assertEquals(8, countMatches(all, HistFavBase.HISTORY_TAB_ALL));
        assertEquals(2, countMatches(all, HistFavBase.HISTORY_TAB_SERIES));
        assertEquals(1, countMatches(all, HistFavBase.HISTORY_TAB_PGC));
        assertEquals(3, countMatches(all, HistFavBase.HISTORY_TAB_ARCHIVE));
        assertEquals(1, countMatches(all, HistFavBase.HISTORY_TAB_CHEESE));
    }

    private static int countMatches(Models.HistoryItem[] items, int tabIndex) {
        int count = 0;
        for (Models.HistoryItem item : items) {
            if (HistFavBase.matchesHistoryTab(item, tabIndex)) {
                count++;
            }
        }
        return count;
    }

    @Test
    public void isSerialBusinessCoversOfficialSeriesAndLegacyAliases() {
        // 官方 Business.HISTORY_SERIES="series"；pgc 为 history/cursor 实测值，
        // bangumi 为既有兼容别名（HistFavPlayDispatchTest.bangumiBusinessAliasAlsoPgc）。
        assertTrue(HistCardAdapter.isSerialBusiness("series"));
        assertTrue(HistCardAdapter.isSerialBusiness("pgc"));
        assertTrue(HistCardAdapter.isSerialBusiness("bangumi"));
        assertFalse(HistCardAdapter.isSerialBusiness("archive"));
        assertFalse(HistCardAdapter.isSerialBusiness("cheese"));
        assertFalse(HistCardAdapter.isSerialBusiness("live"));
        assertFalse(HistCardAdapter.isSerialBusiness(""));
        assertFalse(HistCardAdapter.isSerialBusiness(null));
    }

    @Test
    public void serialTabsMatchOnlyIsSerialBusinessAndDispatchPgc() {
        Models.HistoryItem series = itemWithBusiness("series", 326789L, "");
        series.kid = 26193L;
        Models.HistoryItem pgc = itemWithBusiness("pgc", 326789L, "");
        pgc.kid = 26193L;

        int[] serialTabs = {HistFavBase.HISTORY_TAB_SERIES, HistFavBase.HISTORY_TAB_PGC};
        for (Models.HistoryItem item : new Models.HistoryItem[] {series, pgc}) {
            boolean matchedSerialTab = false;
            for (int tab : serialTabs) {
                if (HistFavBase.matchesHistoryTab(item, tab)) {
                    matchedSerialTab = true;
                    assertTrue("tab 命中的条目必须由 isSerialBusiness 统一判定",
                            HistCardAdapter.isSerialBusiness(item.history.business));
                }
            }
            assertTrue("series 与 pgc 各自必须命中对应连载系 tab", matchedSerialTab);
            assertEquals(HistFavBase.HIST_ACTION_PGC, HistFavBase.historyAction(item));
            assertNull(HistFavBase.historyToastReason(item));
        }

        // 非连载业务码不得进入连载系 tab，也不得被判为 isSerialBusiness
        for (String business : new String[] {"archive", "cheese", "live", ""}) {
            Models.HistoryItem item = itemWithBusiness(business, 326789L, "BV1xx411c7mD");
            assertFalse(HistCardAdapter.isSerialBusiness(business));
            assertFalse(HistFavBase.matchesHistoryTab(item, HistFavBase.HISTORY_TAB_SERIES));
            assertFalse(HistFavBase.matchesHistoryTab(item, HistFavBase.HISTORY_TAB_PGC));
        }
    }

    @Test
    public void seriesBusinessWithoutEpidToastsInsteadOfVodFallback() {
        Models.HistoryItem series = itemWithBusiness("series", 0L, "");
        assertTrue(HistFavBase.matchesHistoryTab(series, HistFavBase.HISTORY_TAB_SERIES));
        assertTrue(HistCardAdapter.isSerialBusiness(series.history.business));
        assertEquals(HistFavBase.HIST_ACTION_TOAST, HistFavBase.historyAction(series));
        String reason = HistFavBase.historyToastReason(series);
        assertNotNull(reason);
        assertTrue("toast 应说明缺少剧集信息: " + reason, reason.contains("剧集"));

        // 连载系即使带 bvid 也不得回退 VOD 降级路径（与 PGC 契约一致）
        Models.HistoryItem seriesWithBvid =
                itemWithBusiness("series", 0L, "BV1xx411c7mD");
        assertEquals(HistFavBase.HIST_ACTION_TOAST, HistFavBase.historyAction(seriesWithBvid));
        assertNotNull(HistFavBase.historyToastReason(seriesWithBvid));
    }

    @Test
    public void seriesHistoryJsonMapsBusinessAndDispatchesPgc() {
        // 官方业务码 series（Business.HISTORY_SERIES）经 history/cursor 响应解析后，
        // 在「连载」tab 可见且点击走 PGC/剧集播放（bvid 恒空、epid 为播放引用）。
        String json = "{\"code\":0,\"message\":\"0\",\"ttl\":1,"
                + "\"data\":{\"cursor\":{\"max\":1,\"view_at\":1700000000,"
                + "\"business\":\"series\",\"ps\":20},\"list\":[{"
                + "\"title\":\"连载番剧\",\"cover\":\"http://i0.hdslb.com/x.jpg\","
                + "\"view_at\":1700000000,\"progress\":120,\"duration\":1440,"
                + "\"is_finish\":0,\"is_fav\":0,\"kid\":26193,"
                + "\"history\":{\"oid\":370908663,\"epid\":326789,\"bvid\":\"\","
                + "\"page\":3,\"cid\":199204975,\"part\":\"\","
                + "\"business\":\"series\",\"dt\":3}}]}}";
        Models.Envelope<Models.HistoryData> env =
                GSON.fromJson(json, HISTORY_ENV_TYPE);
        assertNotNull(env);
        assertEquals(0, env.code);
        assertNotNull(env.data);
        assertNotNull(env.data.list);
        assertEquals(1, env.data.list.size());
        assertEquals("series", env.data.cursor.business);

        Models.HistoryItem item = env.data.list.get(0);
        assertNotNull(item.history);
        assertEquals("series", item.history.business);
        assertEquals(326789L, item.history.epid);
        assertEquals("", item.history.bvid);
        assertEquals(26193L, item.kid);
        assertEquals(3, item.history.page);

        assertTrue(HistFavBase.matchesHistoryTab(item, HistFavBase.HISTORY_TAB_SERIES));
        assertFalse(HistFavBase.matchesHistoryTab(item, HistFavBase.HISTORY_TAB_PGC));
        assertTrue(HistCardAdapter.isSerialBusiness(item.history.business));
        assertEquals(HistFavBase.HIST_ACTION_PGC, HistFavBase.historyAction(item));
        assertNull(HistFavBase.historyToastReason(item));
    }

    @Test
    public void officialEmptyStateCopyIsExact() {
        // PageStateFragment.showNothing 默认参数（decoded smali_classes6/com/yst/lib/base/PageStateFragment.smali:117）
        assertEquals("什么都还没有呢 (￣▽￣)", HistFavBase.EMPTY_DEFAULT_OFFICIAL);
        // FavVideoFavoriteFragmentV3 / FavCollectionFragment nothing_show（strings.xml:594）
        assertEquals("什么都没有呢~", HistFavBase.EMPTY_FAV_MEDIA_OFFICIAL);
    }
}
