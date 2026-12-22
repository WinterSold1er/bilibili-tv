package com.wintersold1er.bilitv;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.fail;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.google.gson.Gson;
import com.google.gson.JsonParser;
import com.google.gson.reflect.TypeToken;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.xml.parsers.DocumentBuilderFactory;

import org.junit.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

/**
 * P1-11 / Note #1250：直播页 persistent 信息块 / 聊天列对齐官方证据的 JVM 单测。
 *
 * <p>官方证据：
 * <ul>
 *   <li>layout_live_decoration_widget 0x7f0c0191（left info block + right chat column
 *       geometry, v_title_bg, liveChatTitle, chatList);</li>
 *   <li>LiveDecorationWidget.getFunctionWidgetConfig() persistent(true)
 *       (smali a.smali:2665-2690) + FunctionWidgetConfig.FLAG_PERSISTENT_WIDGET=0x10
 *       (functionwidget/a.smali:314-330) → 控件/菜单开合常驻；</li>
 *   <li>liveChatTitle ← LiveExt.chat_title (getChatTitle(), a.smali:1537-1553);
 *       tvLiveHot ← LiveExt.popularity_text (getPopularityText(), a.smali:1505-1521).</li>
 * </ul>
 *
 * <p>本测试直接读取真实 XML / 源码文件，断言持久显隐纯函数、服务端标题优先/保底、
 * 几何与 z-order（装饰层位于控制/状态叠层之下）、直播单行菜单几何以及 Round-0 状态
 * （无 btn_icon_comment / btn_icon_chatlist）。
 */
public class PlayerLiveInfoPersistentTest {

    private static final String ANDROID_NS = "android:";

    private static String readRepoFile(String repoRelativePath) throws Exception {
        return new String(Files.readAllBytes(
                locateRepoFile(repoRelativePath).toPath()), StandardCharsets.UTF_8);
    }

    private static Document parseXml(String repoRelativePath) throws Exception {
        File file = locateRepoFile(repoRelativePath);
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(false);
        return factory.newDocumentBuilder().parse(file);
    }

    private static File locateRepoFile(String repoRelativePath) {
        File dir = new File(System.getProperty("user.dir", ".")).getAbsoluteFile();
        for (int depth = 0; depth < 10 && dir != null; depth++, dir = dir.getParentFile()) {
            File candidate = new File(dir, repoRelativePath);
            if (candidate.isFile()) {
                return candidate;
            }
        }
        throw new AssertionError("Cannot locate repo file '" + repoRelativePath
                + "' from cwd=" + System.getProperty("user.dir"));
    }

    private static String idName(Element e) {
        String raw = e.getAttribute("android:id");
        if (raw == null) {
            return "";
        }
        if (raw.startsWith("@+id/")) {
            return raw.substring("@+id/".length());
        }
        if (raw.startsWith("@id/")) {
            return raw.substring("@id/".length());
        }
        return raw;
    }

    private static Element findById(Document doc, String id) {
        NodeList all = doc.getElementsByTagName("*");
        for (int i = 0; i < all.getLength(); i++) {
            Node n = all.item(i);
            if (n instanceof Element && id.equals(idName((Element) n))) {
                return (Element) n;
            }
        }
        return null;
    }

    private static Element requireById(Document doc, String id) {
        Element e = findById(doc, id);
        assertNotNull("layout missing #" + id, e);
        return e;
    }

    private static String attr(Element e, String name) {
        return e.getAttribute(ANDROID_NS + name);
    }

    private static void assertAttr(Element e, String name, String expected) {
        assertEquals("#" + idName(e) + " android:" + name, expected, attr(e, name));
    }

    /** persistent(true)：可见性只取决于直播形态 + 数据到达，与菜单/叠层开关无关。 */
    @Test
    public void persistentVisibilityDependsOnlyOnLiveAndLoaded() {
        assertTrue(PlayerActivity.liveInfoBlockVisible(true, true));
        assertFalse(PlayerActivity.liveInfoBlockVisible(true, false));
        assertFalse(PlayerActivity.liveInfoBlockVisible(false, true));
        assertFalse(PlayerActivity.liveInfoBlockVisible(false, false));
    }

    /** syncLiveInfoBlockVisibility 不得再依赖 menuVisible / bottomBar / 叠层隐藏态。 */
    @Test
    public void syncLiveInfoBlockVisibilityHasNoMenuOrOverlayGate() throws Exception {
        String java = readRepoFile(
                "app/src/main/java/com/wintersold1er/bilitv/PlayerActivity.java");
        Matcher m = Pattern.compile(
                "private\\s+void\\s+syncLiveInfoBlockVisibility\\s*\\(\\)\\s*\\{(.*?)\\n    \\}",
                Pattern.DOTALL).matcher(java);
        assertTrue("syncLiveInfoBlockVisibility not found", m.find());
        String body = m.group(1);
        assertTrue("must delegate to pure visibility function",
                body.contains("liveInfoBlockVisible(isLive, liveInfoLoaded)"));
        assertFalse("must not gate on menuVisible", body.contains("menuVisible"));
        assertFalse("must not gate on bottomBar", body.contains("bottomBar"));
        assertFalse("must not gate on overlayHidden", body.contains("overlayHidden"));
    }

    /** 官方 chat_title 服务端优先；空/空白 → 本地保底「聊天」。 */
    @Test
    public void liveChatTitlePrefersServerFieldAndFallsBack() {
        assertEquals("官方聊天标题",
                PlayerActivity.resolveLiveChatTitle("  官方聊天标题 \n", "聊天"));
        assertEquals("聊天", PlayerActivity.resolveLiveChatTitle(null, "聊天"));
        assertEquals("聊天", PlayerActivity.resolveLiveChatTitle("", "聊天"));
        assertEquals("聊天", PlayerActivity.resolveLiveChatTitle(" \t\r\n", "聊天"));
        assertEquals("", PlayerActivity.resolveLiveChatTitle(null, null));
    }

    /**
     * 真实解析链路（官方 AutoPlayCard.live_ext 结构，LiveExt.smali:53-56/125-128
     * + AutoPlayCard.smali:610-612 live_ext）：搜索直播卡 JSON 经生产
     * {@link SearchActivity#mapTvCard} 解析，live_ext 两字段保留在
     * TvCardMapped.liveExt；{@link SearchActivity#liveExtrasFor} 按
     * PlayerActivity extras 常量构建非空 extras，再喂入生产 resolver。
     * 覆盖：无 subtitle2 时 searchInfo 兜底 popularity_text、subtitle2 优先
     * 且 liveExt 仍保留、无 live_ext / 空白 live_ext / 仅单字段。
     */
    @Test
    public void searchLiveCardParsesLiveExtAndBuildsExtras() {
        String live = "{\"card_type\":4,\"card_id\":1931163820,"
                + "\"title\":\"房间标题\",\"horizontal_url\":\"http://l\","
                + "\"live_ext\":{\"chat_title\":\"  官方聊天栏 \\n\","
                + "\"popularity_text\":\" 1.2万人气 \"}}";
        SearchActivity.TvCardMapped m = SearchActivity.mapTvCard(
                JsonParser.parseString(live).getAsJsonObject(), 0);
        assertNotNull(m);
        assertEquals("live", m.kind);
        assertEquals(1931163820L, m.liveRoomId);
        assertEquals(1931163820L, m.card.cid);
        assertEquals(" 1.2万人气 ", m.searchInfo);
        assertNotNull("search live card live_ext must parse", m.liveExt);
        assertEquals("  官方聊天栏 \n", m.liveExt.chat_title);
        assertEquals(" 1.2万人气 ", m.liveExt.popularity_text);

        java.util.Map<String, String> extras = SearchActivity.liveExtrasFor(m.liveExt);
        assertEquals(2, extras.size());
        assertEquals(m.liveExt.chat_title,
                extras.get(PlayerActivity.EXTRA_LIVE_CHAT_TITLE));
        assertEquals(m.liveExt.popularity_text,
                extras.get(PlayerActivity.EXTRA_LIVE_POPULARITY_TEXT));
        assertEquals("官方聊天栏", PlayerActivity.resolveLiveChatTitle(
                extras.get(PlayerActivity.EXTRA_LIVE_CHAT_TITLE), "聊天"));
        assertEquals("1.2万人气", PlayerActivity.resolveLivePopularityText(
                extras.get(PlayerActivity.EXTRA_LIVE_POPULARITY_TEXT), "1234 人气"));

        // subtitle2 优先作 searchInfo，liveExt 仍保留供透传。
        String withSub = "{\"card_type\":15,\"card_id\":200,\"title\":\"直播\","
                + "\"subtitle2\":\"9.9万\",\"live_ext\":{\"chat_title\":\"聊\","
                + "\"popularity_text\":\"9.9万人气\"}}";
        SearchActivity.TvCardMapped sub = SearchActivity.mapTvCard(
                JsonParser.parseString(withSub).getAsJsonObject(), 0);
        assertNotNull(sub);
        assertEquals("9.9万", sub.searchInfo);
        assertNotNull(sub.liveExt);
        assertEquals("聊", sub.liveExt.chat_title);
        assertEquals("9.9万人气", sub.liveExt.popularity_text);

        // 无 live_ext → liveExt null → extras 空 → resolver 保底。
        SearchActivity.TvCardMapped noExt = SearchActivity.mapTvCard(
                JsonParser.parseString("{\"card_type\":4,\"card_id\":300,"
                        + "\"title\":\"直播\",\"subtitle2\":\"人气\"}")
                        .getAsJsonObject(), 0);
        assertNotNull(noExt);
        assertNull(noExt.liveExt);
        assertTrue(SearchActivity.liveExtrasFor(noExt.liveExt).isEmpty());
        assertTrue(SearchActivity.liveExtrasFor(null).isEmpty());
        assertEquals("聊天", PlayerActivity.resolveLiveChatTitle(null, "聊天"));
        assertEquals("1234 人气",
                PlayerActivity.resolveLivePopularityText(null, "1234 人气"));

        // 空白 live_ext → 两字段归一 null → extras 空。
        SearchActivity.TvCardMapped blank = SearchActivity.mapTvCard(
                JsonParser.parseString("{\"card_type\":4,\"card_id\":301,"
                        + "\"title\":\"直播\",\"live_ext\":{\"chat_title\":\"   \","
                        + "\"popularity_text\":\"  \"}}").getAsJsonObject(), 0);
        assertNotNull(blank);
        assertNotNull(blank.liveExt);
        assertNull(blank.liveExt.chat_title);
        assertNull(blank.liveExt.popularity_text);
        assertTrue(SearchActivity.liveExtrasFor(blank.liveExt).isEmpty());

        // 仅单字段 → extras 只含该键。
        Models.LiveExt onlyChat = new Models.LiveExt();
        onlyChat.chat_title = "仅聊天";
        java.util.Map<String, String> only = SearchActivity.liveExtrasFor(onlyChat);
        assertEquals(1, only.size());
        assertEquals("仅聊天", only.get(PlayerActivity.EXTRA_LIVE_CHAT_TITLE));
        assertFalse(only.containsKey(PlayerActivity.EXTRA_LIVE_POPULARITY_TEXT));
    }

    /**
     * getRoomList / get_info DTO 无 live_ext 字段（实测样本 grep 均为 0）：
     * 反射断言字段不存在 + 实测形态 JSON 正常解析其既有字段。
     */
    @Test
    public void liveRoomDtosHaveNoLiveExtFields() throws Exception {
        try {
            LiveRoom.class.getDeclaredField("live_ext");
            fail("LiveRoom must not declare live_ext (getRoomList has none)");
        } catch (NoSuchFieldException expected) {
            // 预期：无此字段
        }
        Models.Envelope<List<LiveRoom>> env = new Gson().fromJson(
                "{\"code\":0,\"data\":[{\"roomid\":1931163820,\"uid\":456,"
                        + "\"title\":\"房间标题\",\"online\":1234,"
                        + "\"live_status\":1}]}",
                new TypeToken<Models.Envelope<List<LiveRoom>>>() {
                }.getType());
        assertNotNull(env);
        assertNotNull(env.data);
        assertEquals(1931163820L, env.data.get(0).roomid);
        assertEquals(1234L, env.data.get(0).online);
        assertEquals(Integer.valueOf(1), env.data.get(0).live_status);
        // Models.LiveExt 仍按官方 JSON 键映射（Gson 行为断言，非源码字面）。
        Models.LiveExt ext = new Gson().fromJson(
                "{\"chat_title\":\"聊\",\"popularity_text\":\"1.2万人气\"}",
                Models.LiveExt.class);
        assertNotNull(ext);
        assertEquals("聊", ext.chat_title);
        assertEquals("1.2万人气", ext.popularity_text);
    }

    /**
     * Room/get_info 证据守卫：API-EXTRA.md §3.2 字段清单与实测样本
     * live_room_info.json 均无 chat_title / popularity_text —— LiveRoomInfo
     * 不得再声明这两字段（曾误挂导致生产恒 null 的假接线）。get_info JSON
     * 经生产 TypeToken 解析时 online/title 正常落值。
     */
    @Test
    public void liveRoomInfoHasNoLiveExtFieldsFromGetInfo() throws Exception {
        try {
            LiveRoomInfo.class.getDeclaredField("chat_title");
            fail("LiveRoomInfo must not declare chat_title (get_info has none)");
        } catch (NoSuchFieldException expected) {
            // 预期：无此字段
        }
        try {
            LiveRoomInfo.class.getDeclaredField("popularity_text");
            fail("LiveRoomInfo must not declare popularity_text (get_info has none)");
        } catch (NoSuchFieldException expected) {
            // 预期：无此字段
        }
        String json = "{\"code\":0,\"data\":{\"room_id\":1931163820,"
                + "\"uid\":456,\"title\":\"房间标题\",\"online\":111649,"
                + "\"live_status\":1,\"area_name\":\"团播\"}}";
        Models.Envelope<LiveRoomInfo> env = new Gson().fromJson(json,
                new TypeToken<Models.Envelope<LiveRoomInfo>>() {
                }.getType());
        assertNotNull(env);
        assertNotNull(env.data);
        assertEquals(1931163820L, env.data.room_id);
        assertEquals(111649L, env.data.online);
        assertTrue(env.data.isLive());
    }

    /** 服务端 popularity_text 非空优先（trim），空/空白/缺省回退本地格式化模板。 */
    @Test
    public void livePopularityTextPrefersServerFieldAndFallsBack() {
        assertEquals("服务端人气",
                PlayerActivity.resolveLivePopularityText("  服务端人气 \n", "1.2万 人气"));
        assertEquals("1.2万 人气",
                PlayerActivity.resolveLivePopularityText(null, "1.2万 人气"));
        assertEquals("1.2万 人气",
                PlayerActivity.resolveLivePopularityText("", "1.2万 人气"));
        assertEquals("1.2万 人气",
                PlayerActivity.resolveLivePopularityText(" \t\r\n", "1.2万 人气"));
        assertEquals("", PlayerActivity.resolveLivePopularityText(null, null));
    }

    /**
     * 官方链路接线守卫（源码检查，仅覆盖 Activity/Intent 层在 JVM 不可运行的
     * 接线点；解析与 extras 构建行为由 searchLiveCardParsesLiveExtAndBuildsExtras
     * 覆盖，DTO 无 live_ext 字段由反射测试覆盖）。链路：SearchActivity 搜索
     * 直播卡 → liveExtrasFor → playVideo Intent extras → PlayerActivity
     * onCreate/onNewIntent 读取 → startLiveFlow 应用；Room/get_info（info.*）
     * 与 getRoomList 入口（LiveSquareActivity / 结束页）不得参与。
     */
    @Test
    public void liveExtWiresThroughSearchIntentExtrasNotGetInfo() throws Exception {
        // extras 键值直接断言常量（行为，非源码字面）。
        assertEquals("live_chat_title", PlayerActivity.EXTRA_LIVE_CHAT_TITLE);
        assertEquals("live_popularity_text", PlayerActivity.EXTRA_LIVE_POPULARITY_TEXT);

        String search = readRepoFile(
                "app/src/main/java/com/wintersold1er/bilitv/SearchActivity.java");
        assertTrue("convertTvCard caches live_ext by room id",
                search.contains("liveExtByRoomId.put(m.liveRoomId, m.liveExt)"));
        assertTrue("playVideo forwards cached live_ext extras",
                Pattern.compile("liveExtrasFor\\s*\\(\\s*liveExtByRoomId\\.get\\(card\\.cid\\)\\s*\\)")
                        .matcher(search).find());

        String java = readRepoFile(
                "app/src/main/java/com/wintersold1er/bilitv/PlayerActivity.java");
        // onCreate + onNewIntent 各读一次两 extras（计数 ≥2）。
        int chatReads = countOccurrences(java, "intent.getStringExtra(EXTRA_LIVE_CHAT_TITLE)");
        int popReads = countOccurrences(java,
                "intent.getStringExtra(EXTRA_LIVE_POPULARITY_TEXT)");
        assertTrue("onCreate/onNewIntent must read chat_title extra, got " + chatReads,
                chatReads >= 2);
        assertTrue("onCreate/onNewIntent must read popularity extra, got " + popReads,
                popReads >= 2);
        assertTrue("startLiveFlow applies intent chat title",
                Pattern.compile("applyLiveChatTitle\\s*\\(\\s*serverChatTitle\\s*\\)")
                        .matcher(java).find());
        assertTrue("startLiveFlow applies intent popularity with get_info online",
                Pattern.compile("updateLiveOnline\\s*\\(\\s*info\\.online\\s*,\\s*"
                        + "serverPopularityText\\s*\\)").matcher(java).find());
        assertFalse("production must not read info.chat_title (get_info has none)",
                java.contains("info.chat_title"));
        assertFalse("production must not read info.popularity_text (get_info has none)",
                java.contains("info.popularity_text"));
        assertFalse("production must not hardcode null chat title",
                Pattern.compile("applyLiveChatTitle\\s*\\(\\s*null\\s*\\)")
                        .matcher(java).find());
        assertFalse("no LiveRoom.live_ext fake wiring remains in PlayerActivity",
                java.contains("room.live_ext"));
        assertTrue("updateLiveOnline must resolve server popularity first",
                Pattern.compile("resolveLivePopularityText\\s*\\(\\s*serverPopularityText\\s*,")
                        .matcher(java).find());
        assertTrue("updateLiveOnline keeps local fallback resource",
                java.contains("getString(R.string.player_live_info_hot,"));
        assertTrue("applyLiveChatTitle must resolve server title first",
                java.contains("resolveLiveChatTitle(serverChatTitle,"));
        assertTrue("content switch must reset chat title to fallback",
                java.contains("liveChatTitle.setText(R.string.player_live_chat_title);"));

        String square = readRepoFile(
                "app/src/main/java/com/wintersold1er/bilitv/LiveSquareActivity.java");
        assertFalse("LiveSquare getRoomList entry has no live_ext source",
                square.contains("live_ext"));
        assertTrue("LiveSquare keeps roomid + title contract",
                square.contains("EXTRA_LIVE_ROOM_ID, room.roomid")
                        && square.contains("EXTRA_TITLE, room.title"));

        String room = readRepoFile(
                "app/src/main/java/com/wintersold1er/bilitv/LiveRoom.java");
        assertFalse("LiveRoom must not declare live_ext field",
                room.contains("public Models.LiveExt live_ext;"));
        String info = readRepoFile(
                "app/src/main/java/com/wintersold1er/bilitv/LiveRoomInfo.java");
        assertFalse("LiveRoomInfo must not declare chat_title field",
                info.contains("public String chat_title"));
        assertFalse("LiveRoomInfo must not declare popularity_text field",
                info.contains("public String popularity_text"));
        String client = readRepoFile(
                "app/src/main/java/com/wintersold1er/bilitv/BiliClient.java");
        assertTrue("Room/get_info must parse Envelope<LiveRoomInfo>",
                client.contains("new TypeToken<Models.Envelope<LiveRoomInfo>>()"));
        assertTrue("fetchLiveRooms must parse Envelope<List<LiveRoom>>",
                client.contains("new TypeToken<Models.Envelope<List<LiveRoom>>>()"));
    }

    private static int countOccurrences(String text, String needle) {
        int count = 0;
        int idx = 0;
        while ((idx = text.indexOf(needle, idx)) >= 0) {
            count++;
            idx += needle.length();
        }
        return count;
    }

    /** 官方 0x7f0c0191 几何 / 层级 / 初始态与 Round-0 移除状态（无 comment/chatlist 图标槽）。 */
    @Test
    public void liveDecorationLayoutMatchesOfficialGeometryAndLayerOrder() throws Exception {
        Document doc = parseXml("app/src/main/res/layout/activity_player.xml");
        Element vTitleBg = requireById(doc, "vLiveTitleBg");
        Element info = requireById(doc, "live_info_block");
        Element chatColumn = requireById(doc, "live_chat_column");
        Element chatTitle = requireById(doc, "liveChatTitle");
        Element chatList = requireById(doc, "live_chat_list");
        Element loadingScrim = requireById(doc, "loading_scrim");
        Element bottomBar = requireById(doc, "bottom_bar");

        // 装饰层声明序 v_title_bg → video_title_fl → 右聊天列，且在 loading_scrim /
        // bottom_bar 之前（控制/状态叠层绘制其上，遮挡关系与官方 decoration 层一致）。
        int idxBg = childIndex(doc.getDocumentElement(), vTitleBg);
        int idxInfo = childIndex(doc.getDocumentElement(), info);
        int idxChat = childIndex(doc.getDocumentElement(), chatColumn);
        int idxScrim = childIndex(doc.getDocumentElement(), loadingScrim);
        int idxBottom = childIndex(doc.getDocumentElement(), bottomBar);
        assertTrue("v_title_bg must precede video_title_fl", idxBg >= 0 && idxBg < idxInfo);
        assertTrue("info block must precede chat column", idxInfo < idxChat);
        assertTrue("live decoration must sit below loading_scrim", idxChat < idxScrim);
        assertTrue("live decoration must sit below bottom_bar", idxChat < idxBottom);
        assertTrue("vLiveTitleBg initial gone", "gone".equals(attr(vTitleBg, "visibility")));
        assertTrue("live_info_block initial gone", "gone".equals(attr(info, "visibility")));
        assertTrue("liveChatColumn initial gone", "gone".equals(attr(chatColumn, "visibility")));

        // v_title_bg：match × 213.33px(142.22dp)，底部黑渐变（官方 0x7f080417）。
        assertAttr(vTitleBg, "layout_height", "142.22dp");
        assertAttr(vTitleBg, "layout_gravity", "bottom");
        assertAttr(vTitleBg, "background", "@drawable/player_bg_live_title_scrim");
        assertAttr(vTitleBg, "focusable", "false");

        // video_title_fl：marginStart 48px÷1.5=32dp，marginBottom 85.33px÷1.5=56.89dp。
        assertAttr(info, "layout_marginStart", "32dp");
        assertAttr(info, "layout_marginBottom", "56.89dp");
        assertAttr(info, "layout_gravity", "bottom|start");
        assertAttr(info, "focusable", "false");
        assertAttr(info, "focusableInTouchMode", "false");

        Element title = requireById(doc, "tvLiveTitle");
        assertAttr(title, "layout_width", "309.33dp");
        assertAttr(title, "textSize", "14.22sp");
        assertAttr(title, "textStyle", "bold");
        assertAttr(title, "maxLines", "2");
        assertAttr(title, "lineSpacingExtra", "3.55dp");
        assertAttr(title, "textColor", "@color/white_text");

        Element subRow = requireById(doc, "live_info_sub_row");
        assertAttr(subRow, "layout_marginTop", "4.27dp");
        assertAttr(subRow, "gravity", "center_vertical");
        Element area = requireById(doc, "tvLiveArea");
        assertAttr(area, "textSize", "9.95sp");
        assertAttr(area, "textColor", "#FFEEEEEE");
        Element divider = requireById(doc, "vLiveHotDivider");
        assertAttr(divider, "layout_width", "0.71dp");
        assertAttr(divider, "layout_height", "5.69dp");
        assertAttr(divider, "layout_marginEnd", "5.33dp");
        assertEquals("divider must not have marginStart", "",
                attr(divider, "layout_marginStart"));
        assertAttr(divider, "background", "@color/white_text_40");
        Element hot = requireById(doc, "tvLiveHot");
        assertAttr(hot, "textSize", "9.95sp");
        assertAttr(hot, "textColor", "#E6EEEEEE");

        // 右侧聊天列：426.66px÷1.5=284.44dp，gravity end，渐变 0x7f0803f7。
        assertAttr(chatColumn, "layout_width", "@dimen/live_chat_col_w");
        assertAttr(chatColumn, "layout_gravity", "end");
        assertAttr(chatColumn, "background", "@drawable/player_bg_live_chat_gradient");
        assertAttr(chatColumn, "focusable", "false");
        assertAttr(chatTitle, "textSize", "@dimen/live_chat_title_text");
        assertAttr(chatTitle, "text", "@string/player_live_chat_title");
        assertAttr(chatTitle, "textColor", "@color/white_text");
        assertAttr(chatList, "layout_marginStart", "@dimen/live_chat_list_ms");
        assertAttr(chatList, "layout_marginEnd", "@dimen/live_chat_list_me");
        assertAttr(chatList, "layout_marginBottom", "@dimen/live_chat_list_mb");

        // Round-0：直播底栏自研图标槽已移除，不得回归。
        assertNull("btn_icon_comment must stay removed",
                findById(doc, "btn_icon_comment"));
        assertNull("btn_icon_chatlist must stay removed",
                findById(doc, "btn_icon_chatlist"));
    }

    /** 信息块底边（画布 576−85.33=490.67）恰压官方直播单行菜单顶边（row2 带顶 490.4）。 */
    @Test
    public void liveInfoBlockBottomEdgeMeetsSingleRowMenuTop() throws Exception {
        Document doc = parseXml("app/src/main/res/layout/activity_player.xml");
        Element root = doc.getDocumentElement();
        Element row2 = requireById(doc, "player_menu_row2");
        float canvasHeight = 576f;
        float dpToDesignPx = 1.5f;
        float infoBottom = canvasHeight - 56.89f * dpToDesignPx;
        float row2Height = parseDp(attr(row2, "layout_height"));
        float row2BottomMargin = parseDp(attr(row2, "layout_marginBottom"));
        float row2Top = canvasHeight - (row2Height + row2BottomMargin) * dpToDesignPx;
        float diff = infoBottom - row2Top;
        assertTrue("info block bottom " + infoBottom + " should meet row2 top " + row2Top
                + " within 1 design px, diff=" + diff,
                diff >= 0f && diff <= 1.0f);
        assertNotNull(root);
    }

    /** 直播单行底栏：XML 行1 契约不动；运行时行2（next 占位之后）接收 btnMenuDanmaku。 */
    @Test
    public void liveSingleRowMenuKeepsVodXmlOrderAndMovesDanmakuAtRuntime() throws Exception {
        Document doc = parseXml("app/src/main/res/layout/activity_player.xml");
        Element row1 = requireById(doc, "player_menu_row");
        Element row2 = requireById(doc, "player_menu_row2");
        assertEquals("btn_menu_danmaku must remain first XML child of row1",
                "btn_menu_danmaku", idName((Element) firstElementChild(row1)));
        assertFalse("row2 XML must not duplicate btn_menu_danmaku",
                containsDirectChildId(row2, "btn_menu_danmaku"));
        assertEquals("row2 sits at official single-row geometry", "32dp",
                attr(row2, "layout_marginBottom"));

        String java = readRepoFile(
                "app/src/main/java/com/wintersold1er/bilitv/PlayerActivity.java");
        assertTrue("applyMenuVisibilityForContent must apply live row layout",
                Pattern.compile("private\\s+void\\s+applyMenuVisibilityForContent\\s*\\(\\)\\s*\\{"
                        + "\\s*(?://[^\\n]*\\n\\s*)*applyLiveMenuRowLayout\\(\\);",
                        Pattern.DOTALL).matcher(java).find());
        assertTrue("live moves danmaku into row2 after next placeholder",
                java.contains("int nextSlot = playerMenuRow2.indexOfChild(btnMenuNext);")
                        && java.contains("playerMenuRow2.addView(btnMenuDanmaku, insertAt, useLp);"));
        assertTrue("VOD restores danmaku into row1 slot 0",
                java.contains("playerMenuRow.addView(btnMenuDanmaku, 0, restoreLp);"));
        assertTrue("live logical row1 is empty",
                java.contains("if (row == ROW_MENU) {\n                return EMPTY_MENU_ROW;"));

        List<String> row2Ids = directChildIds(row2);
        // TRI-29/13：行2 末尾追加 VOD-only 一级入口「线路」(14) → 「播放列表」(33)，
        // 既有项相对序不变；直播 liveMenuRow2Items 不含这两项（直播切线未接 /
        // 直播无队列，GONE）。TRI-06：行2 最末追加直播「举报」(47)，直播数组末位
        // 包含（官方独立末行 tab 压缩单行后的位置）。TRI-33：直播「更多」(46)
        // 位于 51 用手机看之后、倍速之前（官方 common_live_v2 首组末项），
        // 仅入直播数组。
        List<String> expectedRow2Xml = Arrays.asList(
                "btn_menu_next", "btn_menu_live_booking", "btn_menu_live_square",
                "btn_menu_quality", "btn_menu_watch_phone", "btn_menu_more",
                "btn_menu_speed", "btn_menu_follow", "btn_menu_settings",
                "btn_menu_line", "btn_menu_playlist", "btn_menu_report");
        assertEquals("row2 XML order", expectedRow2Xml, row2Ids);

        List<String> expectedLiveFields = new ArrayList<>();
        for (String id : expectedRow2Xml) {
            if ("btn_menu_line".equals(id) || "btn_menu_playlist".equals(id)) {
                continue; // VOD-only：不入直播单行数组
            }
            expectedLiveFields.add(snakeToCamel(id));
            if ("btn_menu_next".equals(id)) {
                expectedLiveFields.add("btnMenuDanmaku");
            }
        }
        Matcher m = Pattern.compile(
                "liveMenuRow2Items\\s*=\\s*new\\s+View\\s*\\[\\]\\s*\\{([^}]*)\\}")
                .matcher(java);
        assertTrue("liveMenuRow2Items initializer not found", m.find());
        List<String> actualLiveFields = new ArrayList<>();
        Matcher fm = Pattern.compile("\\bbtnMenu[A-Za-z0-9_]+\\b").matcher(m.group(1));
        while (fm.find()) {
            actualLiveFields.add(fm.group());
        }
        assertEquals("liveMenuRow2Items = layout order with danmaku after next placeholder",
                expectedLiveFields, actualLiveFields);
    }

    /** 官方 common_live_v2 可见序：弹幕(35)→开播提醒(40)→直播广场(41)→清晰度(8)→用手机看(51)→更多(46)。 */
    @Test
    public void liveVisibleMenuOrderMatchesOfficialCommonLiveV2() throws Exception {
        Document doc = parseXml("app/src/main/res/layout/activity_player.xml");
        List<String> row2Ids = directChildIds(requireById(doc, "player_menu_row2"));

        Set<String> liveVisible = new HashSet<>(Arrays.asList(
                "btn_menu_live_booking", "btn_menu_live_square",
                "btn_menu_quality", "btn_menu_watch_phone", "btn_menu_more"));
        List<String> liveOrder = new ArrayList<>();
        liveOrder.add("btn_menu_danmaku");
        for (String id : row2Ids) {
            if (liveVisible.contains(id)) {
                liveOrder.add(id);
            }
        }
        assertEquals("live visible order must match official common_live_v2",
                Arrays.asList("btn_menu_danmaku", "btn_menu_live_booking",
                        "btn_menu_live_square", "btn_menu_quality",
                        "btn_menu_watch_phone", "btn_menu_more"),
                liveOrder);

        // VOD/PGC 行2 既有可见相对序零破坏：下一集→清晰度→倍速→追番→设置。
        Set<String> vodVisible = new HashSet<>(Arrays.asList(
                "btn_menu_next", "btn_menu_quality", "btn_menu_speed",
                "btn_menu_follow", "btn_menu_settings"));
        List<String> vodOrder = new ArrayList<>();
        for (String id : row2Ids) {
            if (vodVisible.contains(id)) {
                vodOrder.add(id);
            }
        }
        assertEquals("VOD/PGC row2 visible order must stay unchanged",
                Arrays.asList("btn_menu_next", "btn_menu_quality", "btn_menu_speed",
                        "btn_menu_follow", "btn_menu_settings"),
                vodOrder);
    }

    /** XML 行2 nextFocus 静态链 = XML 行序闭环（运行期由 syncMenuNextFocus 按形态重写）。 */
    @Test
    public void row2XmlNextFocusChainIsClosedLoopInXmlOrder() throws Exception {
        Document doc = parseXml("app/src/main/res/layout/activity_player.xml");
        List<String> ids = directChildIds(requireById(doc, "player_menu_row2"));
        // TRI-29/13/06/33：行2 追加线路 + 播放列表 + 举报 + 更多（8 → 12），闭环仍按 XML 行序。
        assertEquals(12, ids.size());
        for (int i = 0; i < ids.size(); i++) {
            Element item = requireById(doc, ids.get(i));
            String expectedLeft = ids.get((i - 1 + ids.size()) % ids.size());
            String expectedRight = ids.get((i + 1) % ids.size());
            assertEquals("nextFocusLeft@" + ids.get(i), expectedLeft,
                    refName(attr(item, "nextFocusLeft")));
            assertEquals("nextFocusRight@" + ids.get(i), expectedRight,
                    refName(attr(item, "nextFocusRight")));
        }
    }

    /** 纯函数验证运行期可见闭环：直播官方序 + 可选项 GONE 跳过 + VOD 恢复。 */
    @Test
    public void visibleRingNeighborsMatchesLiveOfficialOrderAndVodRestore() {
        // 行2 数组序 = [next, danmaku, booking, square, quality, watchPhone, speed, follow, settings]
        boolean[] liveShown = {false, true, true, true, true, true, false, false, false};
        int[] liveRight = PlayerActivity.visibleRingNeighbors(liveShown, 1);
        int[] liveLeft = PlayerActivity.visibleRingNeighbors(liveShown, -1);
        assertEquals(2, liveRight[1]); // 弹幕 → 开播提醒
        assertEquals(3, liveRight[2]); // 开播提醒 → 直播广场
        assertEquals(4, liveRight[3]); // 直播广场 → 清晰度
        assertEquals(5, liveRight[4]); // 清晰度 → 用手机看
        assertEquals(1, liveRight[5]); // 用手机看 → 弹幕
        assertEquals(-1, liveRight[0]); // GONE 项无邻接
        assertEquals(5, liveLeft[1]);
        assertEquals(1, liveLeft[2]);
        assertEquals(2, liveLeft[3]);
        assertEquals(3, liveLeft[4]);
        assertEquals(4, liveLeft[5]);

        // 开播提醒/用手机看动态 GONE 时，环跳过它们仍然闭合。
        boolean[] optionalGone = {false, true, false, true, true, false, false, false, false};
        int[] rightOpt = PlayerActivity.visibleRingNeighbors(optionalGone, 1);
        assertEquals(3, rightOpt[1]); // 弹幕 → 直播广场
        assertEquals(4, rightOpt[3]); // 直播广场 → 清晰度
        assertEquals(1, rightOpt[4]); // 清晰度 → 弹幕
        assertEquals(-1, rightOpt[2]);

        // VOD/PGC 行2 恢复：可见 ring = next → quality → speed → settings → next。
        boolean[] vodShown = {true, false, false, true, false, true, false, true};
        int[] vodRight = PlayerActivity.visibleRingNeighbors(vodShown, 1);
        assertEquals(3, vodRight[0]);
        assertEquals(5, vodRight[3]);
        assertEquals(7, vodRight[5]);
        assertEquals(0, vodRight[7]);
        int[] vodLeft = PlayerActivity.visibleRingNeighbors(vodShown, -1);
        assertEquals(7, vodLeft[0]);
        assertEquals(0, vodLeft[3]);

        // 单可见项自环；全隐藏全 -1。
        int[] single = PlayerActivity.visibleRingNeighbors(
                new boolean[]{false, true, false}, 1);
        assertEquals(1, single[1]);
        assertEquals(-1, single[0]);
        int[] none = PlayerActivity.visibleRingNeighbors(new boolean[]{false, false}, 1);
        assertEquals(-1, none[0]);
        assertEquals(-1, none[1]);
    }

    /** 形态切换与开播提醒显隐变化时须重写 nextFocus；focusSearch 兜底限制在当前行。 */
    @Test
    public void menuNextFocusSyncWiredIntoFormSwitchAndBookingUpdate() throws Exception {
        String java = readRepoFile(
                "app/src/main/java/com/wintersold1er/bilitv/PlayerActivity.java");
        assertTrue("applyMenuVisibilityForContent must sync nextFocus after visibility",
                Pattern.compile("private\\s+void\\s+applyMenuVisibilityForContent\\s*\\(\\)\\s*\\{"
                        + ".*?applyLiveInfoBlockUi\\(\\);\\s*\\n(?:\\s*//[^\\n]*\\n)*"
                        + "\\s*syncMenuNextFocus\\(\\);",
                        Pattern.DOTALL).matcher(java).find());
        assertTrue("live booking visibility update must resync nextFocus",
                Pattern.compile("setMenuButtonVisible\\(btnMenuLiveBooking,\\s*\\n?\\s*"
                        + "isLive && liveStreamingConfirmed\\);\\s*\\n(?:\\s*//[^\\n]*\\n)*"
                        + "\\s*syncMenuNextFocus\\(\\);", Pattern.DOTALL)
                        .matcher(java).find());
        assertTrue("focus fallback must restrict target to current row",
                java.contains("rowContains(items, target)"));
        assertTrue("nextFocus sync uses pure visible-ring helper",
                java.contains("visibleRingNeighbors(shown, -1)")
                        && java.contains("visibleRingNeighbors(shown, 1)"));
    }

    /** 文案资源：保底标题「聊天」、人气本地保底模板 %1$s 人气。 */
    @Test
    public void liveFallbackStringsPresent() throws Exception {
        Document strings = parseXml("app/src/main/res/values/strings_player.xml");
        assertEquals("聊天", stringValue(strings, "player_live_chat_title"));
        assertEquals("%1$s 人气", stringValue(strings, "player_live_info_hot"));
    }

    private static String stringValue(Document doc, String name) {
        NodeList nodes = doc.getElementsByTagName("string");
        for (int i = 0; i < nodes.getLength(); i++) {
            Element e = (Element) nodes.item(i);
            if (name.equals(e.getAttribute("name"))) {
                return e.getTextContent();
            }
        }
        throw new AssertionError("string resource missing: " + name);
    }

    private static Node firstElementChild(Element parent) {
        for (Node n = parent.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element) {
                return n;
            }
        }
        return null;
    }

    private static List<String> directChildIds(Element parent) {
        List<String> ids = new ArrayList<>();
        for (Node n = parent.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element) {
                String id = idName((Element) n);
                if (!id.isEmpty()) {
                    ids.add(id);
                }
            }
        }
        return ids;
    }

    private static String refName(String raw) {
        if (raw == null) {
            return "";
        }
        if (raw.startsWith("@+id/")) {
            return raw.substring("@+id/".length());
        }
        if (raw.startsWith("@id/")) {
            return raw.substring("@id/".length());
        }
        return raw;
    }

    private static String snakeToCamel(String snake) {
        String[] parts = snake.split("_");
        StringBuilder sb = new StringBuilder(parts[0]);
        for (int i = 1; i < parts.length; i++) {
            sb.append(Character.toUpperCase(parts[i].charAt(0)))
                    .append(parts[i].substring(1));
        }
        return sb.toString();
    }

    private static boolean containsDirectChildId(Element parent, String id) {
        for (Node n = parent.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element && id.equals(idName((Element) n))) {
                return true;
            }
        }
        return false;
    }

    private static int childIndex(Element parent, Element target) {
        int idx = 0;
        for (Node n = parent.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element) {
                if (n == target) {
                    return idx;
                }
                idx++;
            }
        }
        return -1;
    }

    private static float parseDp(String raw) {
        assertNotNull(raw);
        assertTrue("expected dp value but got: " + raw, raw.endsWith("dp"));
        return Float.parseFloat(raw.substring(0, raw.length() - 2));
    }
}
