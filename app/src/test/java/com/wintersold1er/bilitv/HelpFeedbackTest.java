package com.wintersold1er.bilitv;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;

/**
 * 帮助与反馈（code 11 /faq）JVM 单测：type 分派、help_self 官方字段名解析、
 * resolveWebUrl https 校验、问答展开态、BiliClient URL 与源码接线。
 * 官方字段名取自 decoded smali：HelpTabPage（show_entry）、FeedbackExt
 * （ext_type/feed_link/jump_url）、QuestionAnswer（imgs/jump_info）、
 * HelpContentPagerAdapter 经 bl/pr1 分派 1/2/3。
 */
public class HelpFeedbackTest {

    // ------------------------------------------------------------ type 分派

    @Test
    public void kindForType_mapsOfficialDispatch() {
        assertEquals(HelpPageLogic.Kind.FEEDBACK, HelpPageLogic.kindForType(1));
        assertEquals(HelpPageLogic.Kind.WEBVIEW, HelpPageLogic.kindForType(2));
        assertEquals(HelpPageLogic.Kind.KEFU, HelpPageLogic.kindForType(3));
    }

    @Test
    public void kindForType_unknownAndNegativeFallBackToQa() {
        assertEquals(HelpPageLogic.Kind.QA, HelpPageLogic.kindForType(-1));
        assertEquals(HelpPageLogic.Kind.QA, HelpPageLogic.kindForType(0));
        assertEquals(HelpPageLogic.Kind.QA, HelpPageLogic.kindForType(4));
        assertEquals(HelpPageLogic.Kind.QA, HelpPageLogic.kindForType(99));
        assertEquals(HelpPageLogic.Kind.QA, HelpPageLogic.kindForType(Integer.MIN_VALUE));
        assertEquals(HelpPageLogic.Kind.QA, HelpPageLogic.kindForType(Integer.MAX_VALUE));
    }

    @Test
    public void kindOf_nullTabIsQa_andUsesTabType() {
        assertEquals(HelpPageLogic.Kind.QA, HelpPageLogic.kindOf(null));
        Models.HelpTabPage tab = new Models.HelpTabPage();
        assertEquals(HelpPageLogic.Kind.QA, HelpPageLogic.kindOf(tab)); // 默认 type=-1
        tab.type = 2;
        assertEquals(HelpPageLogic.Kind.WEBVIEW, HelpPageLogic.kindOf(tab));
        tab.type = 3;
        assertEquals(HelpPageLogic.Kind.KEFU, HelpPageLogic.kindOf(tab));
    }

    // ------------------------------------------------------------ resolveTabs

    /** 官方式样本：Envelope 包裹、多个 tab、list、ext.jump_url、show_entry。 */
    private static final String OFFICIAL_SAMPLE =
            "{\"code\":0,\"message\":\"0\",\"data\":{\"tabs\":["
                    + "{\"id\":\"qa\",\"name\":\"常见问题\",\"type\":-1,\"show_entry\":true,"
                    + "\"list\":["
                    + "{\"title\":\"如何登录？\",\"solution\":\"打开扫码登录\",\"imgs\":[\"https://example.com/a.png\"],"
                    + "\"jump_info\":{\"jump_schema\":\"bilibili://x\"}},"
                    + "{\"title\":\"播放失败怎么办？\",\"solution\":\"检查网络\"}"
                    + "]},"
                    + "{\"id\":\"h5\",\"name\":\"使用帮助\",\"type\":2,"
                    + "\"ext\":{\"ext_type\":1,\"feed_link\":\"https://example.com/feed\","
                    + "\"jump_url\":\"https://www.bilibili.com/help\"}},"
                    + "{\"id\":\"fb\",\"name\":\"意见反馈\",\"type\":1},"
                    + "{\"id\":\"kefu\",\"name\":\"联系客服\",\"type\":3,\"show_entry\":false}"
                    + "]}}";

    @Test
    public void resolveTabs_parsesOfficialEnvelopeSample() {
        List<Models.HelpTabPage> tabs = HelpPageLogic.resolveTabs(OFFICIAL_SAMPLE);
        assertEquals(4, tabs.size());

        Models.HelpTabPage qa = tabs.get(0);
        assertEquals("qa", qa.id);
        assertEquals("常见问题", qa.name);
        assertEquals(-1, qa.type);
        assertTrue(qa.showContactService);
        assertNotNull(qa.list);
        assertEquals(2, qa.list.size());
        assertEquals("如何登录？", qa.list.get(0).title);
        assertEquals("打开扫码登录", qa.list.get(0).solution);
        assertEquals(1, qa.list.get(0).images.size());
        assertEquals("https://example.com/a.png", qa.list.get(0).images.get(0));
        assertNotNull(qa.list.get(0).jumpInfo);
        assertEquals("bilibili://x", qa.list.get(0).jumpInfo.jumpScheme);
        assertNull(qa.list.get(1).images);
        assertNull(qa.list.get(1).jumpInfo);

        Models.HelpTabPage h5 = tabs.get(1);
        assertEquals(HelpPageLogic.Kind.WEBVIEW, HelpPageLogic.kindOf(h5));
        assertNotNull(h5.ext);
        assertEquals(1, h5.ext.extType);
        assertEquals("https://example.com/feed", h5.ext.feedbackLink);
        assertEquals("https://www.bilibili.com/help", h5.ext.jumpUrl);

        assertEquals(HelpPageLogic.Kind.FEEDBACK, HelpPageLogic.kindOf(tabs.get(2)));
        assertNull(tabs.get(2).ext);
        assertNull(tabs.get(2).list);
        assertEquals(HelpPageLogic.Kind.KEFU, HelpPageLogic.kindOf(tabs.get(3)));
        assertFalse(tabs.get(3).showContactService);
    }

    @Test
    public void resolveTabs_bareDataObjectAlsoParses() {
        List<Models.HelpTabPage> tabs = HelpPageLogic.resolveTabs(
                "{\"tabs\":[{\"name\":\"仅名称\"}]}");
        assertEquals(1, tabs.size());
        assertEquals("仅名称", tabs.get(0).name);
        assertEquals(-1, tabs.get(0).type); // 字段缺失靠 Models 默认值
        assertFalse(tabs.get(0).showContactService);
        assertNull(tabs.get(0).list);
    }

    @Test
    public void resolveTabs_nullEmptyAndMalformedReturnEmpty() {
        assertTrue(HelpPageLogic.resolveTabs(null).isEmpty());
        assertTrue(HelpPageLogic.resolveTabs("").isEmpty());
        assertTrue(HelpPageLogic.resolveTabs("   ").isEmpty());
        assertTrue(HelpPageLogic.resolveTabs("not json").isEmpty());
        assertTrue(HelpPageLogic.resolveTabs("[1,2]").isEmpty());
        assertTrue(HelpPageLogic.resolveTabs("{\"code\":0}").isEmpty());
        assertTrue(HelpPageLogic.resolveTabs("{\"code\":0,\"data\":null}").isEmpty());
        assertTrue(HelpPageLogic.resolveTabs("{\"code\":0,\"data\":[]}").isEmpty());
        assertTrue(HelpPageLogic.resolveTabs("{\"code\":0,\"data\":{\"tabs\":null}}").isEmpty());
        assertTrue(HelpPageLogic.resolveTabs("{\"code\":0,\"data\":{\"tabs\":[]}}").isEmpty());
        assertTrue(HelpPageLogic.resolveTabs("{\"code\":0,\"data\":{\"tabs\":\"x\"}}").isEmpty());
        assertTrue(HelpPageLogic.resolveTabs("{\"code\":-1,\"data\":{\"tabs\":[]}}").isEmpty());
    }

    @Test
    public void resolveTabs_fractionalCodeReturnsEmpty() {
        // code 必须是整型：0.5 经 getAsInt() 截断为 0 会误放行，须判空。
        assertTrue(HelpPageLogic.resolveTabs(
                "{\"code\":0.5,\"data\":{\"tabs\":[{\"name\":\"x\"}]}}").isEmpty());
        assertTrue(HelpPageLogic.resolveTabs(
                "{\"code\":1.5,\"data\":{\"tabs\":[{\"name\":\"x\"}]}}").isEmpty());
        assertTrue(HelpPageLogic.resolveTabs(
                "{\"code\":-0.5,\"data\":{\"tabs\":[{\"name\":\"x\"}]}}").isEmpty());
        // 整值形式（0.0 / 1e0）仍合法；非零整型仍拒绝。
        assertEquals(1, HelpPageLogic.resolveTabs(
                "{\"code\":0.0,\"data\":{\"tabs\":[{\"name\":\"x\"}]}}").size());
        assertTrue(HelpPageLogic.resolveTabs(
                "{\"code\":1,\"data\":{\"tabs\":[{\"name\":\"x\"}]}}").isEmpty());
    }

    @Test
    public void resolveTabs_skipsNonObjectTabElements() {
        List<Models.HelpTabPage> tabs = HelpPageLogic.resolveTabs(
                "{\"data\":{\"tabs\":[null,\"x\",42,{\"name\":\"有效\"}]}}");
        assertEquals(1, tabs.size());
        assertEquals("有效", tabs.get(0).name);
    }

    @Test
    public void resolveTabs_nonNumericCodeReturnsEmptyWithoutThrowing() {
        // 旧实现 code.getAsInt() 对 "abc" 抛 NumberFormatException 逸出 catch。
        assertTrue(HelpPageLogic.resolveTabs(
                "{\"code\":\"abc\",\"data\":{\"tabs\":[{\"name\":\"x\"}]}}").isEmpty());
        assertTrue(HelpPageLogic.resolveTabs(
                "{\"code\":\"0\",\"data\":{\"tabs\":[{\"name\":\"x\"}]}}").isEmpty());
        assertTrue(HelpPageLogic.resolveTabs(
                "{\"code\":true,\"data\":{\"tabs\":[{\"name\":\"x\"}]}}").isEmpty());
        assertTrue(HelpPageLogic.resolveTabs(
                "{\"code\":[],\"data\":{\"tabs\":[{\"name\":\"x\"}]}}").isEmpty());
        // null code 视为缺失，仍可解析裸 data。
        assertEquals(1, HelpPageLogic.resolveTabs(
                "{\"code\":null,\"data\":{\"tabs\":[{\"name\":\"x\"}]}}").size());
    }

    @Test
    public void resolveTabs_badElementDoesNotDropGoodTabs() {
        // 单元素字段类型错误（type 为数组）只跳过自身，保留其余。
        List<Models.HelpTabPage> tabs = HelpPageLogic.resolveTabs(
                "{\"data\":{\"tabs\":[{\"name\":\"坏\",\"type\":[]},"
                        + "{\"name\":\"好1\"},{\"name\":\"坏2\",\"ext\":{\"ext_type\":\"zz\"}},"
                        + "{\"name\":\"好2\"}]}}");
        assertEquals(2, tabs.size());
        assertEquals("好1", tabs.get(0).name);
        assertEquals("好2", tabs.get(1).name);
    }

    @Test
    public void models_defaultsAlignWithOfficialConstructors() {
        // FeedbackExt: extType=-1, feed_link/jump_url=""（FeedbackExt.smali:44-55）。
        Models.FeedbackExt ext = new Models.FeedbackExt();
        assertEquals(-1, ext.extType);
        assertEquals("", ext.feedbackLink);
        assertEquals("", ext.jumpUrl);
        // HelpTabPage: id/name=""（HelpTabPage.smali:56-62）。
        Models.HelpTabPage tab = new Models.HelpTabPage();
        assertEquals("", tab.id);
        assertEquals("", tab.name);
        assertEquals(-1, tab.type);
        // QuestionAnswer: title/solution=""（QuestionAnswer.smali:44-51）。
        Models.QuestionAnswer qa = new Models.QuestionAnswer();
        assertEquals("", qa.title);
        assertEquals("", qa.solution);
        // 缺字段经 Gson 解析同样保留默认值，而非 null/0。
        List<Models.HelpTabPage> parsed = HelpPageLogic.resolveTabs(
                "{\"data\":{\"tabs\":[{\"ext\":{}}]}}");
        assertEquals(1, parsed.size());
        assertEquals("", parsed.get(0).id);
        assertEquals("", parsed.get(0).name);
        assertNotNull(parsed.get(0).ext);
        assertEquals(-1, parsed.get(0).ext.extType);
        assertEquals("", parsed.get(0).ext.jumpUrl);
    }

    // ------------------------------------------------------------ answers / 展开

    @Test
    public void answersOf_nullSafeAndFiltersNulls() {
        assertTrue(HelpPageLogic.answersOf(null).isEmpty());
        Models.HelpTabPage tab = new Models.HelpTabPage();
        assertTrue(HelpPageLogic.answersOf(tab).isEmpty()); // list null
        Models.QuestionAnswer a = new Models.QuestionAnswer();
        a.title = "Q1";
        tab.list = java.util.Arrays.asList(null, a, null);
        List<Models.QuestionAnswer> answers = HelpPageLogic.answersOf(tab);
        assertEquals(1, answers.size());
        assertSame(a, answers.get(0));
    }

    @Test
    public void toggleAndIsExpanded_singleExpansionSemantics() {
        assertEquals(0, HelpPageLogic.toggleExpandedIndex(-1, 0));
        assertEquals(-1, HelpPageLogic.toggleExpandedIndex(0, 0)); // 再点收起
        assertEquals(2, HelpPageLogic.toggleExpandedIndex(0, 2)); // 切到另一行
        assertTrue(HelpPageLogic.isExpanded(1, 1));
        assertFalse(HelpPageLogic.isExpanded(1, 0));
        assertFalse(HelpPageLogic.isExpanded(-1, 0));
    }

    @Test
    public void expandedAnswer_boundsSafe() {
        Models.HelpTabPage tab = new Models.HelpTabPage();
        Models.QuestionAnswer a = new Models.QuestionAnswer();
        a.title = "Q";
        tab.list = java.util.Collections.singletonList(a);
        assertSame(a, HelpPageLogic.expandedAnswer(tab, 0));
        assertNull(HelpPageLogic.expandedAnswer(tab, -1));
        assertNull(HelpPageLogic.expandedAnswer(tab, 1));
        assertNull(HelpPageLogic.expandedAnswer(null, 0));
    }

    @Test
    public void safeAccessors_nullSafe() {
        assertEquals("", HelpPageLogic.displayName(null));
        assertEquals("", HelpPageLogic.questionTitle(null));
        assertEquals("", HelpPageLogic.answerText(null));
        assertFalse(HelpPageLogic.showContactEntry(null));
        Models.HelpTabPage tab = new Models.HelpTabPage();
        tab.name = "  帮助  ";
        assertEquals("帮助", HelpPageLogic.displayName(tab));
        tab.showContactService = true;
        assertTrue(HelpPageLogic.showContactEntry(tab));
    }

    // ------------------------------------------------------------ resolveWebUrl

    @Test
    public void resolveWebUrl_httpsOnly() {
        Models.HelpTabPage tab = new Models.HelpTabPage();
        assertNull(HelpPageLogic.resolveWebUrl(null));
        assertNull(HelpPageLogic.resolveWebUrl(tab)); // ext null
        tab.ext = new Models.FeedbackExt();
        assertNull(HelpPageLogic.resolveWebUrl(tab)); // jumpUrl null
        tab.ext.jumpUrl = "http://example.com/help";
        assertNull(HelpPageLogic.resolveWebUrl(tab));
        tab.ext.jumpUrl = "javascript:alert(1)";
        assertNull(HelpPageLogic.resolveWebUrl(tab));
        tab.ext.jumpUrl = "";
        assertNull(HelpPageLogic.resolveWebUrl(tab));
        tab.ext.jumpUrl = "https://www.bilibili.com/help?a=1";
        assertEquals("https://www.bilibili.com/help?a=1", HelpPageLogic.resolveWebUrl(tab));
    }

    // ------------------------------------------------------------ jump / images (2a)

    @Test
    public void resolveJumpUrl_httpsOnly() {
        assertNull(HelpPageLogic.resolveJumpUrl(null));
        Models.QuestionAnswer qa = new Models.QuestionAnswer();
        assertNull(HelpPageLogic.resolveJumpUrl(qa)); // jumpInfo null
        assertFalse(HelpPageLogic.hasJumpInfo(qa));
        qa.jumpInfo = new Models.FeedJumpInfo();
        assertNull(HelpPageLogic.resolveJumpUrl(qa)); // scheme null
        qa.jumpInfo.jumpScheme = "  ";
        assertNull(HelpPageLogic.resolveJumpUrl(qa));
        assertFalse(HelpPageLogic.hasJumpInfo(qa));
        qa.jumpInfo.jumpScheme = "bilibili://x"; // 深链无路由宿主 → 不跳转
        assertNull(HelpPageLogic.resolveJumpUrl(qa));
        assertTrue(HelpPageLogic.hasJumpInfo(qa));
        qa.jumpInfo.jumpScheme = "http://example.com/a";
        assertNull(HelpPageLogic.resolveJumpUrl(qa));
        qa.jumpInfo.jumpScheme = " https://www.bilibili.com/help ";
        assertEquals("https://www.bilibili.com/help",
                HelpPageLogic.resolveJumpUrl(qa));
    }

    @Test
    public void firstImageUrl_firstNonBlankOnly() {
        assertNull(HelpPageLogic.firstImageUrl(null));
        Models.QuestionAnswer qa = new Models.QuestionAnswer();
        assertNull(HelpPageLogic.firstImageUrl(qa));
        assertFalse(HelpPageLogic.hasImages(qa));
        qa.images = java.util.Collections.emptyList();
        assertNull(HelpPageLogic.firstImageUrl(qa));
        qa.images = java.util.Arrays.asList(" ", "https://example.com/2.png");
        assertNull(HelpPageLogic.firstImageUrl(qa)); // 官方取 get(0)，空白即无图
        qa.images = java.util.Arrays.asList(" https://example.com/1.png ",
                "https://example.com/2.png");
        assertEquals("https://example.com/1.png", HelpPageLogic.firstImageUrl(qa));
        assertTrue(HelpPageLogic.hasImages(qa));
    }

    // ------------------------------------------------------------ BiliClient

    @Test
    public void helpSelfUrl_exactOfficialEndpointNoParams() {
        assertEquals("https://api.bilibili.com/x/tv/personal_center/help_self",
                BiliClient.helpSelfUrl());
    }

    // ------------------------------------------------------------ 源码接线

    private static File repoFile(String repoRelativePath) {
        File dir = new File(System.getProperty("user.dir", ".")).getAbsoluteFile();
        File[] candidates = {
                new File(dir, repoRelativePath),
                new File(dir, "app/" + repoRelativePath),
                new File(new File(dir, ".."), repoRelativePath),
                new File(new File(dir, ".."), "app/" + repoRelativePath),
        };
        for (File f : candidates) {
            if (f.exists()) {
                return f;
            }
        }
        return candidates[0];
    }

    private static String readRepo(String path) throws Exception {
        return new String(Files.readAllBytes(repoFile(path).toPath()), StandardCharsets.UTF_8);
    }

    /** start..end 之间的源码段（end 为 null 取到文件尾）。 */
    private static String segment(String src, String start, String end) {
        int s = src.indexOf(start);
        assertTrue("segment start missing: " + start, s >= 0);
        int e = end == null ? src.length() : src.indexOf(end, s + start.length());
        assertTrue("segment end missing after " + start + ": " + end, e > s);
        return src.substring(s, e);
    }

    /** 某 @+id 视图的 opening tag（属性全在起始标签内，避免全文件 contains
     *  误命中同文件其它视图的同名属性）。 */
    private static String openingTag(String xml, String id) {
        String marker = "@+id/" + id;
        int s = xml.indexOf(marker);
        assertTrue("layout missing @" + marker, s >= 0);
        int e = xml.indexOf('>', s);
        assertTrue("unterminated opening tag for @" + marker, e > s);
        return xml.substring(s, e);
    }

    @Test
    public void activityWiring_fetchTabsWebViewExpandAndRetry() throws Exception {
        String src = readRepo("app/src/main/java/com/wintersold1er/bilitv/HelpFeedbackActivity.java");
        assertTrue(src.contains("BiliClient.fetchHelpTabAndContent"));
        assertTrue(src.contains("WebViewActivity.open(this, url, false, WEBVIEW_FROM)"));
        assertTrue(src.contains("HelpPageLogic.resolveTabs"));
        assertTrue(src.contains("HelpPageLogic.toggleExpandedIndex"));
        assertTrue(src.contains("isFinishing()"));
        assertTrue(src.contains("isDestroyed()"));
        assertTrue(src.contains("loadGeneration"));
        assertTrue(src.contains("R.layout.page_help_feedback"));
        assertTrue(src.contains("R.layout.item_help_tab"));
        assertTrue(src.contains("R.layout.item_help_qa"));
        assertTrue(src.contains("setContentViewScaled"));
        // Phase 2：type1/3 为展示页（无提交），接 short_feedback_docs 与 QR。
        assertTrue(src.contains("BiliClient.fetchShortFeedbackDocs"));
        assertTrue(src.contains("HelpPageLogic.parseFeedbackDocs"));
        assertTrue(src.contains("HelpPageLogic.feedbackCategories"));
        assertTrue(src.contains("HelpPageLogic.deviceInfoLines"));
        assertTrue(src.contains("HelpPageLogic.resolveFeedLink"));
        assertTrue(src.contains("QRCodeWriter"));
        assertTrue(src.contains("R.layout.help_feedback_pane"));
        assertTrue(src.contains("R.layout.help_kefu_pane"));
        assertTrue(src.contains("Glide.with(this).load(HelpPageLogic.FEEDBACK_LEFT_QR_URL)"));
        assertTrue(src.contains("HelpPageLogic.kefuQrUrl()"));
        assertTrue(src.contains("HelpPageLogic.kefuText()"));
        assertFalse(src.contains("submit"));
        // FEEDBACK / KEFU 分支不再 showPlaceholder。
        String feedback = segment(src, "case FEEDBACK:", "case KEFU:");
        assertFalse(feedback.contains("showPlaceholder"));
        assertTrue(feedback.contains("renderFeedback(tab)"));
        String kefu = segment(src, "case KEFU:", "case QA:");
        assertFalse(kefu.contains("showPlaceholder"));
        assertTrue(kefu.contains("renderKefu(tab)"));
        // 致命缺陷回归：展开监听必须绑在焦点 View question 本身，而非父 row。
        // question 是 focusable+clickable，DPAD_CENTER/触摸由它消费 performClick，
        // 挂 row 时父监听不可达；同时初始焦点必须落 question 而非 row。
        assertTrue(src.contains("question.setOnClickListener(v -> toggleQaRow(index))"));
        assertFalse(src.contains("row.setOnClickListener"));
        assertTrue(src.contains("firstQuestion.requestFocus()"));
        assertFalse(src.contains("list.getChildAt(0).requestFocus()"));
        // 2a：show_entry 客服条目、jump https 跳转、图片占位均已接线。
        assertTrue(src.contains("HelpPageLogic.showContactEntry(tab)"));
        assertTrue(src.contains("R.string.help_contact_service"));
        assertTrue(src.contains("HelpPageLogic.resolveJumpUrl(answer)"));
        assertTrue(src.contains("HelpPageLogic.firstImageUrl(answer)"));
        assertTrue(src.contains("R.id.help_qa_image"));
        assertTrue(src.contains("R.id.help_qa_jump"));
        // 联系客服降级回归：不得再 showPlaceholder（会清空/遮挡 QA 列表，
        // 重复点击叠加占位）；改为 Toast 提示 + 焦点还给被点的客服条目，幂等。
        String contact = segment(src, "private void onContactServiceClicked(",
                "private void toggleQaRow");
        assertTrue(contact.contains("Toast.makeText(this, R.string.help_contact_service_unavailable, Toast.LENGTH_SHORT).show()"));
        assertTrue(contact.contains("clicked.requestFocus()"));
        assertFalse(contact.contains("showPlaceholder"));
        // showPlaceholder 须先 removeAllViews() 替换再 addView，调用方
        // （renderContent / 空 QA）亦不得叠加占位。
        String placeholder = segment(src, "private void showPlaceholder(",
                "private void renderQaList");
        assertTrue(placeholder.contains("bodyFrame.removeAllViews()"));
        assertTrue(placeholder.indexOf("bodyFrame.removeAllViews()")
                < placeholder.indexOf("bodyFrame.addView("));
    }

    @Test
    public void clientWiring_fetchUsesGetRawChannel() throws Exception {
        String src = readRepo("app/src/main/java/com/wintersold1er/bilitv/BiliClient.java");
        assertTrue(src.contains("fetchHelpTabAndContent"));
        assertTrue(src.contains("/x/tv/personal_center/help_self"));
        assertTrue(src.contains("getRaw(helpSelfUrl(), cb)"));
        assertTrue(src.contains("fetchShortFeedbackDocs"));
        assertTrue(src.contains("/x/tv/short_feedback_docs"));
        assertTrue(src.contains("getRaw(shortFeedbackDocsUrl(), cb)"));
    }

    @Test
    public void shortFeedbackDocsUrl_clientExact() {
        // URL 单一来源 BiliClient.shortFeedbackDocsUrl()（HelpPageLogic
        // 不再重复定义，避免两处漂移）。
        assertEquals("https://api.bilibili.com/x/tv/short_feedback_docs",
                BiliClient.shortFeedbackDocsUrl());
    }

    // ------------------------------------------------------------ type1 反馈展示

    @Test
    public void feedbackCategories_sixOfficialOrderAndTypes() {
        List<Models.FeedbackCategory> cats = HelpPageLogic.feedbackCategories();
        assertEquals(6, cats.size());
        assertEquals("播放卡顿", cats.get(0).label);
        assertEquals("483", cats.get(0).type);
        assertEquals("音画不同步", cats.get(1).label);
        assertEquals("484", cats.get(1).type);
        assertEquals("黑屏 花屏", cats.get(2).label);
        assertEquals("482", cats.get(2).type);
        assertEquals("频繁加载失败", cats.get(3).label);
        assertEquals("486", cats.get(3).type);
        assertEquals("闪退、设备响应慢", cats.get(4).label);
        assertEquals("487", cats.get(4).type);
        assertEquals("无法播放", cats.get(5).label);
        assertEquals("488", cats.get(5).type);
        assertEquals("483", HelpPageLogic.categoryAt(0).type);
        assertNull(HelpPageLogic.categoryAt(-1));
        assertNull(HelpPageLogic.categoryAt(6));
        try {
            cats.add(new Models.FeedbackCategory("x", "1"));
            fail("categories must be unmodifiable");
        } catch (UnsupportedOperationException expected) {
            // 只读视图
        }
    }

    @Test
    public void feedbackQrUrls_matchOfficialDefaults() {
        assertEquals("https://i0.hdslb.com/bfs/activity-plat/static/20230207/704b55e9b972baf7a38c1412859ea03a/sl7TuSshsP.png",
                HelpPageLogic.FEEDBACK_LEFT_QR_URL);
        assertEquals("https://i0.hdslb.com/bfs/activity-plat/static/20230207/704b55e9b972baf7a38c1412859ea03a/IZxSBvcSK4.png",
                HelpPageLogic.FEEDBACK_RIGHT_QR_URL);
        // 左/右 QR 标题已由 strings_help 的 help_feedback_qr_left/right
        // 承载（布局直接引用），HelpPageLogic 不再定义未用常量。
    }

    @Test
    public void feedbackGridCell_rowMajorForSixCategories() {
        // 崩溃回归锚点：GridLayout.spec 的 start 必须 >= 0。
        // 3 列（help_feedback_pane.xml columnCount）→ 2 行 × 3 列，
        // 6 分类行优先全部落在合法的非负行/列内。
        int[][] expected = {{0, 0}, {0, 1}, {0, 2}, {1, 0}, {1, 1}, {1, 2}};
        assertEquals(3, HelpPageLogic.FEEDBACK_GRID_COLUMNS);
        for (int i = 0; i < expected.length; i++) {
            int[] cell = HelpPageLogic.feedbackGridCell(i, 3);
            assertEquals("row of index " + i, expected[i][0], cell[0]);
            assertEquals("col of index " + i, expected[i][1], cell[1]);
            assertTrue(cell[0] >= 0 && cell[1] >= 0);
        }
        // 其它列数同样行优先；无效列数回退 FEEDBACK_GRID_COLUMNS，
        // 负下标按 0 处理，均不产生负坐标。
        assertEquals(1, HelpPageLogic.feedbackGridCell(2, 2)[0]);
        assertEquals(0, HelpPageLogic.feedbackGridCell(2, 2)[1]);
        assertEquals(1, HelpPageLogic.feedbackGridCell(1, 0)[1]); // 回退 3 列：(0,1)
        assertEquals(1, HelpPageLogic.feedbackGridCell(1, -1)[1]);
        assertEquals(0, HelpPageLogic.feedbackGridCell(-5, 3)[0]);
        assertEquals(0, HelpPageLogic.feedbackGridCell(-5, 3)[1]);
        // 6 分类下标与网格一一对应（无越界/重叠）。
        boolean[] seen = new boolean[2 * 3];
        for (int i = 0; i < 6; i++) {
            int[] cell = HelpPageLogic.feedbackGridCell(i, 3);
            assertFalse(seen[cell[0] * 3 + cell[1]]);
            seen[cell[0] * 3 + cell[1]] = true;
        }
        // 行布局锚点：恰 2 行、每行 3 项（col==0 换行，Activity 据此建行）。
        int[] rowCounts = new int[2];
        for (int i = 0; i < 6; i++) {
            rowCounts[HelpPageLogic.feedbackGridCell(i, 3)[0]]++;
        }
        assertEquals(3, rowCounts[0]);
        assertEquals(3, rowCounts[1]);
    }

    @Test
    public void renderFeedback_rowsUseLinearLayoutWeight() throws Exception {
        String src = readRepo("app/src/main/java/com/wintersold1er/bilitv/HelpFeedbackActivity.java");
        String feedback = segment(src, "private void renderFeedback(",
                "private void selectFeedbackCategory(");
        // round-024 零宽回归：GridLayout 列权重 spec + width=0 未分配宽度，
        // 6 项 bounds 宽均为 0。改行布局后不得再出现 GridLayout。
        assertFalse(feedback.contains("GridLayout.LayoutParams"));
        assertFalse(feedback.contains("GridLayout.spec"));
        assertFalse(src.contains("import android.widget.GridLayout"));
        // 行布局必须经 feedbackGridCell 计算的行/列：col==0 换行建
        // horizontal LinearLayout，子项 width=0 + layout_weight=1 均分。
        assertTrue(feedback.contains("HelpPageLogic.feedbackGridCell(index, columns)"));
        assertTrue(feedback.contains("currentRow.setOrientation(LinearLayout.HORIZONTAL)"));
        assertTrue(feedback.contains("0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)"));
        assertTrue(feedback.contains("currentRow.addView(item)"));
        assertTrue(feedback.contains("item.setFocusable(true)"));
        assertTrue(feedback.contains("item.setClickable(true)"));
        assertTrue(feedback.contains("item.setOnClickListener(v -> selectFeedbackCategory(index))"));
        // 冷态直启：onCreate 须先 Prefs.init 再 load（BiliClient → Prefs.buvid3）。
        String onCreate = segment(src, "protected void onCreate(",
                "// ---------------------------------------------------------------- 加载");
        assertTrue(onCreate.indexOf("Prefs.init(this)") < onCreate.indexOf("load();"));
    }

    @Test
    public void feedbackCategories_useSelectedAwareBackground() throws Exception {
        // reviewer-67 #5：分类项不得再用无 state_selected 的 bg_acct_btn，
        // 否则选中仅靠文字色区分；须用 bg_feedback_category（选中粉填充 +
        // 焦点描边），并保留 setSelected 与选中/未选中文字色同步。
        String src = readRepo("app/src/main/java/com/wintersold1er/bilitv/HelpFeedbackActivity.java");
        String feedback = segment(src, "private void renderFeedback(",
                "private void selectFeedbackCategory(");
        assertTrue(feedback.contains("R.drawable.bg_feedback_category"));
        assertFalse(feedback.contains("R.drawable.bg_acct_btn"));
        String select = segment(src, "private void selectFeedbackCategory(",
                "private void showFeedbackDoc()");
        assertTrue(select.contains("item.setSelected(selected)"));
        assertTrue(select.contains("R.color.white"));
        assertTrue(select.contains("R.color.white_text_70"));
        String drawable = readRepo("app/src/main/res/drawable/bg_feedback_category.xml");
        assertTrue(drawable.contains("android:state_selected=\"true\""));
        assertTrue(drawable.contains("android:state_focused=\"true\""));
        assertTrue(drawable.contains("@color/pink"));
    }

    @Test
    public void showFeedbackDoc_rendersHtmlNotRawEscapedText() throws Exception {
        String src = readRepo("app/src/main/java/com/wintersold1er/bilitv/HelpFeedbackActivity.java");
        String show = segment(src, "private void showFeedbackDoc(",
                "private int dpToPx");
        // round-024：short_feedback_docs 的 doc 含 <br> / <font color>，
        // 旧实现 doc.setText(raw) 直显转义文本；须用 HtmlCompat 解析。
        assertTrue(show.contains(
                "doc.setText(HtmlCompat.fromHtml(text, HtmlCompat.FROM_HTML_MODE_LEGACY))"));
        assertFalse(show.contains("doc.setText(text"));
        assertTrue(src.contains("import androidx.core.text.HtmlCompat"));
        // 解析层不剥离 HTML：feedbackDocForIndex 原样返回含标签的 doc，
        // 渲染交给 HtmlCompat（纯文本 doc 经 fromHtml 原样返回）。
        List<Models.FeedbackDoc> docs = HelpPageLogic.parseFeedbackDocs(
                "{\"data\":[{\"type\":\"483\",\"doc\":\"引导<br>"
                        + "<font color=\\\"#FFFFFF\\\">【设置】</font>试一下\"}]}");
        assertEquals("引导<br><font color=\"#FFFFFF\">【设置】</font>试一下",
                HelpPageLogic.feedbackDocForIndex(docs, 0));
    }

    @Test
    public void parseFeedbackDocs_envelopeAndBareArray() {
        String env = "{\"code\":0,\"data\":[{\"type\":\"483\",\"doc\":\"卡顿引导\"},"
                + "{\"type\":\"482\",\"doc\":\"黑屏引导\"}]}";
        List<Models.FeedbackDoc> docs = HelpPageLogic.parseFeedbackDocs(env);
        assertEquals(2, docs.size());
        assertEquals("483", docs.get(0).type);
        assertEquals("卡顿引导", docs.get(0).doc);
        assertEquals(1, HelpPageLogic.parseFeedbackDocs(
                "[{\"type\":\"488\",\"doc\":\"无法播放引导\"}]").size());
    }

    @Test
    public void parseFeedbackDocs_nullEmptyMalformedAndBadCodeReturnEmpty() {
        assertTrue(HelpPageLogic.parseFeedbackDocs(null).isEmpty());
        assertTrue(HelpPageLogic.parseFeedbackDocs("").isEmpty());
        assertTrue(HelpPageLogic.parseFeedbackDocs("not json").isEmpty());
        assertTrue(HelpPageLogic.parseFeedbackDocs("{\"code\":-1,\"data\":[]}").isEmpty());
        assertTrue(HelpPageLogic.parseFeedbackDocs("{\"code\":\"0\",\"data\":[]}").isEmpty());
        assertTrue(HelpPageLogic.parseFeedbackDocs("{\"code\":0,\"data\":null}").isEmpty());
        assertTrue(HelpPageLogic.parseFeedbackDocs("{\"code\":0,\"data\":{}}").isEmpty());
        assertTrue(HelpPageLogic.parseFeedbackDocs("{\"code\":0}").isEmpty());
        // 坏元素逐个跳过，保留其余
        List<Models.FeedbackDoc> docs = HelpPageLogic.parseFeedbackDocs(
                "{\"data\":[null,\"x\",{\"type\":\"483\",\"doc\":\"好\"},"
                        + "{\"type\":[],\"doc\":\"坏\"}]}");
        assertEquals(1, docs.size());
        assertEquals("好", docs.get(0).doc);
    }

    @Test
    public void parseFeedbackDocs_nonNumericAndFractionalCodeReturnEmpty() {
        // 与 resolveTabs 同口径：code 必须是整型 0，非数字字符串/布尔/
        // 数组/小数（0.5 经截断误放行）均判空，不抛异常。
        assertTrue(HelpPageLogic.parseFeedbackDocs(
                "{\"code\":\"abc\",\"data\":[{\"type\":\"483\",\"doc\":\"x\"}]}").isEmpty());
        assertTrue(HelpPageLogic.parseFeedbackDocs(
                "{\"code\":\"0\",\"data\":[{\"type\":\"483\",\"doc\":\"x\"}]}").isEmpty());
        assertTrue(HelpPageLogic.parseFeedbackDocs(
                "{\"code\":true,\"data\":[{\"type\":\"483\",\"doc\":\"x\"}]}").isEmpty());
        assertTrue(HelpPageLogic.parseFeedbackDocs(
                "{\"code\":[],\"data\":[{\"type\":\"483\",\"doc\":\"x\"}]}").isEmpty());
        assertTrue(HelpPageLogic.parseFeedbackDocs(
                "{\"code\":0.5,\"data\":[{\"type\":\"483\",\"doc\":\"x\"}]}").isEmpty());
        assertTrue(HelpPageLogic.parseFeedbackDocs(
                "{\"code\":1.5,\"data\":[{\"type\":\"483\",\"doc\":\"x\"}]}").isEmpty());
        assertTrue(HelpPageLogic.parseFeedbackDocs(
                "{\"code\":-0.5,\"data\":[{\"type\":\"483\",\"doc\":\"x\"}]}").isEmpty());
        // 整值形式 0.0 仍合法。
        assertEquals(1, HelpPageLogic.parseFeedbackDocs(
                "{\"code\":0.0,\"data\":[{\"type\":\"483\",\"doc\":\"x\"}]}").size());
    }

    @Test
    public void feedbackDocForType_firstMatchWinsEvenWhenDocEmpty() {
        // 官方回调首条 type 匹配即定：首条 doc 空 → null，
        // 不跳过改取后续同 type 的非空条目。
        List<Models.FeedbackDoc> docs = HelpPageLogic.parseFeedbackDocs(
                "{\"data\":[{\"type\":\"483\",\"doc\":\"\"},"
                        + "{\"type\":\"483\",\"doc\":\"第二条\"},"
                        + "{\"type\":\"484\",\"doc\":\"音画引导\"}]}");
        assertNull(HelpPageLogic.feedbackDocForType(docs, "483"));
        assertEquals("音画引导", HelpPageLogic.feedbackDocForType(docs, "484"));
        // 首条 doc 为 null 同理。
        List<Models.FeedbackDoc> nullDoc = java.util.Arrays.asList(
                new Models.FeedbackDoc(), new Models.FeedbackDoc());
        nullDoc.get(0).type = "483";
        nullDoc.get(0).doc = null;
        nullDoc.get(1).type = "483";
        nullDoc.get(1).doc = "后续条目";
        assertNull(HelpPageLogic.feedbackDocForType(nullDoc, "483"));
    }

    @Test
    public void feedbackDocForType_matchesFirstAndNullSafe() {
        List<Models.FeedbackDoc> docs = HelpPageLogic.parseFeedbackDocs(
                "{\"data\":[{\"type\":\"483\",\"doc\":\"第一\"},"
                        + "{\"type\":\"483\",\"doc\":\"第二\"},"
                        + "{\"type\":\"482\",\"doc\":\"\"},"
                        + "{\"doc\":\"无 type\"}]}");
        assertEquals("第一", HelpPageLogic.feedbackDocForType(docs, "483"));
        assertNull(HelpPageLogic.feedbackDocForType(docs, "482")); // 空 doc 不匹配
        assertNull(HelpPageLogic.feedbackDocForType(docs, "999"));
        assertNull(HelpPageLogic.feedbackDocForType(docs, null));
        assertNull(HelpPageLogic.feedbackDocForType(docs, " "));
        assertNull(HelpPageLogic.feedbackDocForType(null, "483"));
        assertNull(HelpPageLogic.feedbackDocForType(java.util.Collections.emptyList(), "483"));
        // 按分类 / 下标
        assertEquals("第一", HelpPageLogic.feedbackDocForCategory(docs,
                HelpPageLogic.categoryAt(0)));
        assertEquals("第一", HelpPageLogic.feedbackDocForIndex(docs, 0));
        assertNull(HelpPageLogic.feedbackDocForIndex(docs, 99));
        assertNull(HelpPageLogic.feedbackDocForCategory(docs, null));
    }

    // ------------------------------------------------------------ type3 客服展示

    @Test
    public void kefuDefaults_matchOfficialConfigDefaults() {
        assertEquals("https://service.bilibili.com/v2/chat/pc/index.html?sysNum=102d1b48515346ec8e9fb543b54ec454&groupId=ed7e9ca5d4d542c08fe35e1e0956b4d6&robotFlag=32",
                HelpPageLogic.kefuQrUrl());
        assertEquals("扫码反馈问题", HelpPageLogic.kefuText());
    }

    @Test
    public void deviceInfoLines_officialLabelsAndMissingPlaceholders() {
        List<String> lines = HelpPageLogic.deviceInfoLines(
                "TV Model X", "XX123", 42L, "1.2.3", "H265");
        assertEquals(java.util.Arrays.asList(
                "设备型号：TV Model X", "设备ID：XX123", "MID：42",
                "当前版本：1.2.3", "编码格式：H265"), lines);
        // 缺值 → 「-」，不崩；codec 无来源 → 不生成编码格式行
        assertEquals(java.util.Arrays.asList(
                "设备型号：-", "设备ID：-", "MID：-", "当前版本：-"),
                HelpPageLogic.deviceInfoLines(null, " ", 0L, null, null));
        assertEquals(java.util.Arrays.asList(
                "设备型号：M", "设备ID：-", "MID：-", "当前版本：V"),
                HelpPageLogic.deviceInfoLines(" M ", null, -5L, "V", " "));
    }

    @Test
    public void resolveFeedLink_httpsOnly() {
        assertNull(HelpPageLogic.resolveFeedLink(null));
        Models.FeedbackExt ext = new Models.FeedbackExt();
        assertNull(HelpPageLogic.resolveFeedLink(ext)); // 默认 ""
        ext.feedbackLink = "http://example.com/kefu.png";
        assertNull(HelpPageLogic.resolveFeedLink(ext));
        ext.feedbackLink = "javascript:alert(1)";
        assertNull(HelpPageLogic.resolveFeedLink(ext));
        ext.feedbackLink = " https://example.com/kefu.png ";
        assertEquals("https://example.com/kefu.png", HelpPageLogic.resolveFeedLink(ext));
    }

    @Test
    public void qrGeneration_wiringUsesZxingEncode() throws Exception {
        String src = readRepo("app/src/main/java/com/wintersold1er/bilitv/HelpFeedbackActivity.java");
        assertTrue(src.contains("new QRCodeWriter().encode("));
        assertTrue(src.contains("BarcodeFormat.QR_CODE"));
        assertTrue(src.contains("setQrBitmap(qr, HelpPageLogic.kefuQrUrl(), qrText)"));
    }

    @Test
    public void layoutsAndStrings_existWithExpectedIds() throws Exception {
        String page = readRepo("app/src/main/res/layout/page_help_feedback.xml");
        assertTrue(page.contains("@+id/help_tabs"));
        assertTrue(page.contains("@+id/help_content"));
        assertTrue(page.contains("@+id/help_loading"));
        assertTrue(page.contains("@+id/help_retry"));
        assertTrue(page.contains("@+id/help_body"));
        assertTrue(page.contains("@string/help_title"));
        String tab = readRepo("app/src/main/res/layout/item_help_tab.xml");
        assertTrue(tab.contains("@+id/help_tab_title"));
        assertTrue(tab.contains("@+id/help_tab_underline"));
        String qa = readRepo("app/src/main/res/layout/item_help_qa.xml");
        assertTrue(qa.contains("@+id/help_qa_question"));
        assertTrue(qa.contains("@+id/help_qa_answer"));
        assertTrue(qa.contains("@+id/help_qa_image"));
        assertTrue(qa.contains("@+id/help_qa_jump"));
        // question 必须保持 focusable+clickable 才能成为焦点/点击 View：
        // 限定到 help_qa_question 自身的 opening tag（全文件 contains 会被
        // 同文件 help_qa_jump 的同名属性误放行）。
        String questionTag = openingTag(qa, "help_qa_question");
        assertTrue(questionTag.contains("android:focusable=\"true\""));
        assertTrue(questionTag.contains("android:clickable=\"true\""));
        String strings = readRepo("app/src/main/res/values/strings_help.xml");
        assertTrue(strings.contains("<string name=\"help_title\">帮助与反馈</string>"));
        assertTrue(strings.contains("name=\"help_retry\""));
        // type1/type3 已实现为展示页，旧占位文案已删除（与 help_loading 同处置）。
        assertFalse(strings.contains("name=\"help_feedback_unavailable\""));
        assertFalse(strings.contains("name=\"help_kefu_unavailable\""));
        assertTrue(strings.contains("<string name=\"help_contact_service\">联系客服</string>"));
        assertTrue(strings.contains("name=\"help_qa_jump\""));
        assertTrue(strings.contains("name=\"help_qa_image_fmt\""));
        // help_loading 为未用文案（ProgressBar 无文本），已删除。
        assertFalse(strings.contains("name=\"help_loading\""));
        String feedbackPane = readRepo("app/src/main/res/layout/help_feedback_pane.xml");
        assertTrue(feedbackPane.contains("@+id/help_feedback_title"));
        assertTrue(feedbackPane.contains("@+id/help_feedback_grid"));
        assertTrue(feedbackPane.contains("@+id/help_feedback_doc"));
        assertTrue(feedbackPane.contains("@+id/help_feedback_qr_left"));
        assertTrue(feedbackPane.contains("@+id/help_feedback_qr_right"));
        // round-024：容器改 vertical LinearLayout（Activity 动态建行），
        // 不得再是 GridLayout / columnCount（列权重未生效致零宽）。
        assertFalse(feedbackPane.contains("<GridLayout"));
        assertFalse(feedbackPane.contains("android:columnCount"));
        String gridTag = openingTag(feedbackPane, "help_feedback_grid");
        assertTrue(gridTag.contains("android:layout_width=\"match_parent\""));
        assertTrue(gridTag.contains("android:orientation=\"vertical\""));
        // 溢出保护：ScrollView 不抢焦点（子项优先）。
        assertTrue(feedbackPane.contains("<ScrollView"));
        assertTrue(feedbackPane.contains("android:focusable=\"false\""));
        assertTrue(feedbackPane.contains("android:descendantFocusability=\"afterDescendants\""));
        String kefuPane = readRepo("app/src/main/res/layout/help_kefu_pane.xml");
        assertTrue(kefuPane.contains("@+id/help_kefu_title"));
        assertTrue(kefuPane.contains("@+id/help_kefu_device_info"));
        assertTrue(kefuPane.contains("@+id/help_kefu_qr"));
        assertTrue(kefuPane.contains("@+id/help_kefu_qr_text"));
        assertTrue(kefuPane.contains("@+id/help_kefu_feed_link"));
        assertTrue(kefuPane.contains("<ScrollView"));
        assertTrue(kefuPane.contains("android:focusable=\"false\""));
        // 官方顺序：标题 → QR → 设备信息（设备信息在 QR 之后）。
        assertTrue(kefuPane.indexOf("@+id/help_kefu_title")
                < kefuPane.indexOf("@+id/help_kefu_qr\""));
        assertTrue(kefuPane.indexOf("@+id/help_kefu_qr\"")
                < kefuPane.indexOf("@+id/help_kefu_device_info"));
        assertTrue(strings.contains("name=\"help_feedback_title_default\""));
        assertTrue(strings.contains("name=\"help_feedback_doc_empty\""));
        assertTrue(strings.contains("name=\"help_kefu_text\""));
        assertTrue(strings.contains("name=\"help_kefu_feed_link\""));
    }
}
