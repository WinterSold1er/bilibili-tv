package com.wintersold1er.bilitv;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;

import org.junit.Test;

import java.lang.reflect.Type;
import java.util.List;

/**
 * fix-hist（历史/收藏 PGC 条目点击修复）纯逻辑单元测试（JVM）：
 *
 * <ol>
 *   <li>数据层：history/cursor 真实响应 JSON（bilibili-API-collect
 *       history&amp;toview/history.md 样例：pgc 条目 history.epid=326789、bvid 恒空、
 *       顶层 kid=26193=ssid；archive 条目 bvid/cid/page 正常）经 Gson 解析后
 *       新字段（HistoryRef.epid / HistoryItem.kid / FavMedia.type / FavMedia.attr）
 *       确实被映射，且未知字段（uri/show_title/long_title 等）不破坏解析；</li>
 *   <li>分流层：{@link HistFavBase#historyAction} / {@link HistFavBase#favAction}
 *       对 PGC/VOD/音频/合集/失效/直播/专栏/空条目的判定与 toast 文案
 *       ——证明「PGC 条目会构造正确的 PGC Intent」的决策依据（epid>0 → PGC；
 *       一切不可播 → toast，无静默 return）。</li>
 * </ol>
 *
 * <p>不触碰 Android API / 网络 / SharedPreferences（与 AuthSessionCookieParseTest 同口径）。</p>
 */
public class HistFavPlayDispatchTest {

    private static final Gson GSON = new Gson();
    private static final Type HISTORY_ENV_TYPE =
            new TypeToken<Models.Envelope<Models.HistoryData>>() {
            }.getType();

    // ------------------------------------------------------------ 数据层：真实 JSON 解析

    /**
     * history/cursor 真实响应（bilibili-API-collect 样例原样）：pgc 条目
     * （百妖谱，history.epid=326789/bvid 空/kid=26193）+ archive 条目
     * （BV1sK4y147ob）混排。断言新字段映射 + 旧字段回归 + 分流判定。
     */
    private static final String HISTORY_SAMPLE_JSON = "{\"code\":0,\"message\":\"0\",\"ttl\":1,"
            + "\"data\":{\"cursor\":{\"max\":26193,\"view_at\":1592985807,\"business\":\"pgc\",\"ps\":5},"
            + "\"list\":["
            + "{\"title\":\"百妖谱\",\"long_title\":\"庆忌（下）\","
            + "\"cover\":\"http://i0.hdslb.com/bfs/archive/695a4566d05620a24c51d6eb935fa4767d673b45.jpg\","
            + "\"covers\":null,\"uri\":\"https://www.bilibili.com/bangumi/play/ss26193\","
            + "\"history\":{\"oid\":370908663,\"epid\":326789,\"bvid\":\"\",\"page\":0,"
            + "\"cid\":199204975,\"part\":\"\",\"business\":\"pgc\",\"dt\":3},"
            + "\"videos\":0,\"author_name\":\"\",\"author_face\":\"\",\"author_mid\":0,"
            + "\"view_at\":1592985807,\"progress\":533,\"badge\":\"国创\","
            + "\"show_title\":\"第8话 庆忌（下）\",\"duration\":1402,\"total\":12,"
            + "\"new_desc\":\"更新至第10话\",\"is_finish\":0,\"is_fav\":0,\"kid\":26193,"
            + "\"tag_name\":\"\",\"live_status\":0},"
            + "{\"title\":\"许巍 《蓝莲花》吉他Cover，这回你们不用截图抓我了吧\","
            + "\"cover\":\"http://i2.hdslb.com/bfs/archive/0225b1f1a790393097ceebb51e89796be806d6bc.jpg\","
            + "\"covers\":null,\"uri\":\"\","
            + "\"history\":{\"oid\":883617049,\"epid\":0,\"bvid\":\"BV1sK4y147ob\",\"page\":1,"
            + "\"cid\":205017957,\"part\":\"许巍 《蓝莲花》 Cover_1\",\"business\":\"archive\",\"dt\":2},"
            + "\"videos\":1,\"author_name\":\"硬核拆解\",\"author_mid\":427494870,"
            + "\"view_at\":1592999572,\"progress\":13,\"duration\":91,\"is_finish\":0,"
            + "\"is_fav\":0,\"kid\":883617049,\"live_status\":0}]}}";

    @Test
    public void pgcHistoryItemMapsEpidKidAndProgress() {
        Models.Envelope<Models.HistoryData> env =
                GSON.fromJson(HISTORY_SAMPLE_JSON, HISTORY_ENV_TYPE);
        assertNotNull(env);
        assertEquals(0, env.code);
        assertNotNull(env.data);
        assertNotNull(env.data.list);
        assertEquals(2, env.data.list.size());

        Models.HistoryItem pgc = env.data.list.get(0);
        // history 子对象：epid 是唯一播放引用（bvid 恒空——原静默 no-op 的根因字段）
        assertNotNull(pgc.history);
        assertEquals(326789L, pgc.history.epid);
        assertEquals("", pgc.history.bvid);
        assertEquals(199204975L, pgc.history.cid);
        assertEquals("pgc", pgc.history.business);
        assertEquals(370908663L, pgc.history.oid);
        // 条目顶层 kid=ssid（季编号）→ EXTRA_SEASON_ID 数据源
        assertEquals(26193L, pgc.kid);
        // 续看进度（该集已看秒数）
        assertEquals(533L, pgc.progress);
        assertEquals("百妖谱", pgc.title);
        assertEquals(1402L, pgc.duration);
        // 未建模字段（uri/show_title/long_title/total/new_desc/badge）被 Gson 静默忽略，
        // 不破坏解析——同上断言已覆盖（list 完整解析出 2 条即证明）。

        // 分流判定：epid>0 → PGC 路径，且无 toast 文案
        assertEquals(HistFavBase.HIST_ACTION_PGC, HistFavBase.historyAction(pgc));
        assertNull(HistFavBase.historyToastReason(pgc));
    }

    @Test
    public void archiveHistoryItemRegressionUnchanged() {
        Models.Envelope<Models.HistoryData> env =
                GSON.fromJson(HISTORY_SAMPLE_JSON, HISTORY_ENV_TYPE);
        Models.HistoryItem archive = env.data.list.get(1);
        // 原路径字段回归：bvid/oid(aid)/cid/page/part 与修复前一致
        assertEquals("BV1sK4y147ob", archive.history.bvid);
        assertEquals(883617049L, archive.history.oid);
        assertEquals(205017957L, archive.history.cid);
        assertEquals(1, archive.history.page);
        assertEquals("许巍 《蓝莲花》 Cover_1", archive.history.part);
        assertEquals("archive", archive.history.business);
        assertEquals(883617049L, archive.kid); // archive kid=avid
        // 分流判定：有 bvid → VOD 原路径
        assertEquals(HistFavBase.HIST_ACTION_VOD, HistFavBase.historyAction(archive));
        assertNull(HistFavBase.historyToastReason(archive));
    }

    // ------------------------------------------------------------ 分流层：历史

    private static Models.HistoryItem historyItem(String business, long epid, String bvid) {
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
    public void pgcWithoutEpidToastsInsteadOfVodFallback() {
        // PGC 但 epid 缺失（老数据/异常）：不得回退 VOD 降级路径，给明确 toast
        Models.HistoryItem item = historyItem("pgc", 0, "");
        assertEquals(HistFavBase.HIST_ACTION_TOAST, HistFavBase.historyAction(item));
        String reason = HistFavBase.historyToastReason(item);
        assertNotNull(reason);
        assertTrue("toast 应说明缺少剧集信息: " + reason, reason.contains("剧集"));
    }

    @Test
    public void archiveWithoutBvidToasts() {
        Models.HistoryItem item = historyItem("archive", 0, "");
        assertEquals(HistFavBase.HIST_ACTION_TOAST, HistFavBase.historyAction(item));
        assertEquals("视频信息不完整，无法播放", HistFavBase.historyToastReason(item));
    }

    @Test
    public void nullHistoryItemToasts() {
        assertEquals(HistFavBase.HIST_ACTION_TOAST, HistFavBase.historyAction(null));
        assertEquals("视频信息不完整，无法播放", HistFavBase.historyToastReason(null));
        Models.HistoryItem noRef = new Models.HistoryItem();
        assertEquals(HistFavBase.HIST_ACTION_TOAST, HistFavBase.historyAction(noRef));
    }

    @Test
    public void liveAndArticleHistoryToasts() {
        Models.HistoryItem live = historyItem("live", 0, "");
        assertEquals(HistFavBase.HIST_ACTION_TOAST, HistFavBase.historyAction(live));
        assertTrue(HistFavBase.historyToastReason(live).contains("直播"));

        Models.HistoryItem article = historyItem("article", 0, "");
        assertEquals(HistFavBase.HIST_ACTION_TOAST, HistFavBase.historyAction(article));
        assertTrue(HistFavBase.historyToastReason(article).contains("专栏"));

        Models.HistoryItem articleList = historyItem("article-list", 0, "");
        assertEquals(HistFavBase.HIST_ACTION_TOAST, HistFavBase.historyAction(articleList));
    }

    @Test
    public void bangumiBusinessAliasAlsoPgc() {
        // 子 tab「连载」口径：bangumi 与 pgc 同属连载系（HistCardAdapter.isSerialBusiness）
        Models.HistoryItem item = historyItem("bangumi", 12345L, "");
        item.kid = 999L;
        assertEquals(HistFavBase.HIST_ACTION_PGC, HistFavBase.historyAction(item));
        assertNull(HistFavBase.historyToastReason(item));
    }

    // ------------------------------------------------------------ 分流层：收藏

    private static Models.FavMedia favMedia(int type, int attr, String bvid) {
        Models.FavMedia m = new Models.FavMedia();
        m.type = type;
        m.attr = attr;
        m.bvid = bvid;
        m.title = "t";
        return m;
    }

    @Test
    public void favVideoWithBvidIsVod() {
        // type=2 视频稿件（resource/list 唯一有 bvid 的类型）→ 原 VOD 路径
        Models.FavMedia m = favMedia(2, 0, "BV1CZ4y1T7gC");
        assertEquals(HistFavBase.FAV_ACTION_VOD, HistFavBase.favAction(m));
        assertNull(HistFavBase.favToastReason(m));
    }

    @Test
    public void favAudioToasts() {
        // type=12 音频：无 bvid，播放器无音频分支 → 分型 toast（不再静默）
        Models.FavMedia m = favMedia(12, 0, "");
        assertEquals(HistFavBase.FAV_ACTION_TOAST, HistFavBase.favAction(m));
        assertTrue(HistFavBase.favToastReason(m).contains("音频"));
    }

    @Test
    public void favCollectionToasts() {
        // type=21 视频合集：无 bvid（id=合集 id），播放器无合集分支 → 分型 toast
        Models.FavMedia m = favMedia(21, 0, "");
        assertEquals(HistFavBase.FAV_ACTION_TOAST, HistFavBase.favAction(m));
        assertTrue(HistFavBase.favToastReason(m).contains("合集"));
    }

    @Test
    public void favDeletedAndInvalidToasts() {
        // attr=9 up 主删除（即使带 bvid 也不播死视频）
        Models.FavMedia deleted = favMedia(2, 9, "BV1CZ4y1T7gC");
        assertEquals(HistFavBase.FAV_ACTION_TOAST, HistFavBase.favAction(deleted));
        assertTrue(HistFavBase.favToastReason(deleted).contains("删除"));
        // attr=1 其他原因删除
        Models.FavMedia invalid = favMedia(2, 1, "BV1CZ4y1T7gC");
        assertEquals(HistFavBase.FAV_ACTION_TOAST, HistFavBase.favAction(invalid));
        assertTrue(HistFavBase.favToastReason(invalid).contains("失效"));
    }

    @Test
    public void favNullAndUnknownTypeToasts() {
        assertEquals(HistFavBase.FAV_ACTION_TOAST, HistFavBase.favAction(null));
        assertEquals("视频信息不完整，无法播放", HistFavBase.favToastReason(null));
        // 未知类型且无 bvid（接口演进兜底）：通用「信息不完整」而非静默
        Models.FavMedia unknown = favMedia(99, 0, null);
        assertEquals(HistFavBase.FAV_ACTION_TOAST, HistFavBase.favAction(unknown));
        assertEquals("视频信息不完整，无法播放", HistFavBase.favToastReason(unknown));
    }

    // ------------------------------------------------------------ 数据层：收藏字段映射

    @Test
    public void favMediaJsonMapsTypeAndAttr() {
        // resource/list 真实条目形态（bilibili-API-collect fav/list.md 样例字段子集）
        String json = "{\"bvid\":\"BV1CZ4y1T7gC\",\"title\":\"猛 男 生 存\",\"type\":2,"
                + "\"attr\":0,\"id\":371494037,\"page\":1,\"duration\":546,\"fav_time\":1598884777}";
        Models.FavMedia m = GSON.fromJson(json, Models.FavMedia.class);
        assertNotNull(m);
        assertEquals("BV1CZ4y1T7gC", m.bvid);
        assertEquals(2, m.type);
        assertEquals(0, m.attr);
        assertEquals(546, m.duration);
        assertEquals(HistFavBase.FAV_ACTION_VOD, HistFavBase.favAction(m));
    }

    @Test
    public void historyCursorPaginationFieldsRegression() {
        // 翻页 cursor 字段回归（max/view_at/business/ps）
        Models.Envelope<Models.HistoryData> env =
                GSON.fromJson(HISTORY_SAMPLE_JSON, HISTORY_ENV_TYPE);
        Models.HistoryCursor cursor = env.data.cursor;
        assertNotNull(cursor);
        assertEquals(26193L, cursor.max);
        assertEquals(1592985807L, cursor.view_at);
        assertEquals("pgc", cursor.business);
        assertEquals(5, cursor.ps);
        // list 为完整解析结果（2 条）
        List<Models.HistoryItem> list = env.data.list;
        assertEquals(2, list.size());
    }
}