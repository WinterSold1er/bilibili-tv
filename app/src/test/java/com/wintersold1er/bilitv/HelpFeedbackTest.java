package com.wintersold1er.bilitv;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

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
        // 首版不造假提交 / 不伪造二维码
        assertFalse(src.contains("short_feedback_docs"));
        assertFalse(src.toLowerCase().contains("qrcode"));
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
        assertTrue(strings.contains("name=\"help_feedback_unavailable\""));
        assertTrue(strings.contains("name=\"help_kefu_unavailable\""));
        assertTrue(strings.contains("<string name=\"help_contact_service\">联系客服</string>"));
        assertTrue(strings.contains("name=\"help_qa_jump\""));
        assertTrue(strings.contains("name=\"help_qa_image_fmt\""));
        // help_loading 为未用文案（ProgressBar 无文本），已删除。
        assertFalse(strings.contains("name=\"help_loading\""));
    }
}
