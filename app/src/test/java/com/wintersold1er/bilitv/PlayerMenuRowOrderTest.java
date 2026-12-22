package com.wintersold1er.bilitv;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.xml.parsers.DocumentBuilderFactory;

import org.junit.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

/**
 * 播放器行1（互动行）菜单顺序 / nextFocus 链 / 无死菜单节点 的 JVM 单测。
 *
 * <p>契约（官方行1 6 项：35 弹幕 / 26 点赞 / 34 不感兴趣 / 28 收藏 / 27 投币 / 44 分享）：
 * <ul>
 *   <li>官方 6 项序 = btn_menu_danmaku → btn_menu_like → btn_menu_disliked →
 *       btn_menu_fav → btn_menu_coin → btn_menu_share（TRI-07：34 已接反馈面板）；</li>
 *   <li>nextFocusLeft/Right 构成闭环（左=逆序前一项，右=顺序后一项）；</li>
 *   <li>XML 中不存在 btn_menu_triple / btn_menu_detail（三连=官方 58 子菜单 5802 + 长按 OK；
 *       视频简介 type=56 为服务端驱动项，默认行1 无静态槽）；</li>
 *   <li>PlayerActivity.menuRowItems 的数组序与 XML 行1 顺序同源一致。</li>
 * </ul>
 * 测试直接解析真实源文件（layout XML + PlayerActivity.java），任何一处顺序漂移/节点残留都会失败。
 */
public class PlayerMenuRowOrderTest {

    private static final String[] EXPECTED_ROW1_IDS = {
            "btn_menu_danmaku",
            "btn_menu_like",
            "btn_menu_disliked",
            "btn_menu_fav",
            "btn_menu_coin",
            "btn_menu_share"
    };

    private static final String[] EXPECTED_JAVA_FIELDS = {
            "btnMenuDanmaku",
            "btnMenuLike",
            "btnMenuDisliked",
            "btnMenuFav",
            "btnMenuCoin",
            "btnMenuShare"
    };

    private static String readRepoFile(String repoRelativePath) throws Exception {
        return new String(Files.readAllBytes(
                locateRepoFile(repoRelativePath).toPath()), StandardCharsets.UTF_8);
    }

    private static Document parsePlayerLayout() throws Exception {
        File file = locateRepoFile("app/src/main/res/layout/activity_player.xml");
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

    private static String snakeToCamel(String snake) {
        String[] parts = snake.split("_");
        StringBuilder sb = new StringBuilder(parts[0]);
        for (int i = 1; i < parts.length; i++) {
            sb.append(Character.toUpperCase(parts[i].charAt(0)))
                    .append(parts[i].substring(1));
        }
        return sb.toString();
    }

    /** XML 行1 直接子节点顺序 = 官方 6 项序。 */
    @Test
    public void row1LayoutOrderMatchesOfficialRelativeOrder() throws Exception {
        Document doc = parsePlayerLayout();
        Element row = findById(doc, "player_menu_row");
        assertNotNull("layout missing player_menu_row", row);

        List<String> ids = directChildIds(row);
        assertEquals("row1 direct children count", EXPECTED_ROW1_IDS.length, ids.size());
        assertEquals(Arrays.asList(EXPECTED_ROW1_IDS), ids);
    }

    /** nextFocusLeft/Right 在行1 6 项上形成闭环：右=顺序后一项，左=顺序前一项（首尾相接）。 */
    @Test
    public void row1NextFocusChainIsClosedLoop() throws Exception {
        Document doc = parsePlayerLayout();
        for (int i = 0; i < EXPECTED_ROW1_IDS.length; i++) {
            Element item = findById(doc, EXPECTED_ROW1_IDS[i]);
            assertNotNull("layout missing " + EXPECTED_ROW1_IDS[i], item);
            assertEquals("focusable@" + EXPECTED_ROW1_IDS[i], "true",
                    item.getAttribute("android:focusable"));

            String expectedRight = EXPECTED_ROW1_IDS[(i + 1) % EXPECTED_ROW1_IDS.length];
            String expectedLeft = EXPECTED_ROW1_IDS[
                    (i + EXPECTED_ROW1_IDS.length - 1) % EXPECTED_ROW1_IDS.length];
            assertEquals("nextFocusRight@" + EXPECTED_ROW1_IDS[i],
                    expectedRight, refName(item.getAttribute("android:nextFocusRight")));
            assertEquals("nextFocusLeft@" + EXPECTED_ROW1_IDS[i],
                    expectedLeft, refName(item.getAttribute("android:nextFocusLeft")));
        }
    }

    /** 行1 不应残留已移出的三连/视频简介节点；PlayerActivity 也不得再引用对应字段。 */
    @Test
    public void deadMenuNodesAbsent() throws Exception {
        Document doc = parsePlayerLayout();
        assertNull("btn_menu_triple node must not exist", findById(doc, "btn_menu_triple"));
        assertNull("btn_menu_detail node must not exist", findById(doc, "btn_menu_detail"));

        String java = readRepoFile("app/src/main/java/com/wintersold1er/bilitv/PlayerActivity.java");
        assertFalse("PlayerActivity must not reference btnMenuTriple",
                Pattern.compile("\\bbtnMenuTriple\\b").matcher(java).find());
        assertFalse("PlayerActivity must not reference btnMenuDetail",
                Pattern.compile("\\bbtnMenuDetail\\b").matcher(java).find());
    }

    /** PlayerActivity.menuRowItems 数组序必须与 XML 行1 顺序一致（行内 LEFT/RIGHT 环序同源）。 */
    @Test
    public void menuRowItemsOrderMatchesLayout() throws Exception {
        Document doc = parsePlayerLayout();
        Element row = findById(doc, "player_menu_row");
        assertNotNull("layout missing player_menu_row", row);
        List<String> xmlIds = directChildIds(row);

        List<String> expectedJavaFields = new ArrayList<>();
        for (String id : xmlIds) {
            expectedJavaFields.add(snakeToCamel(id));
        }
        assertEquals("layout -> java field mapping",
                Arrays.asList(EXPECTED_JAVA_FIELDS), expectedJavaFields);

        String java = readRepoFile("app/src/main/java/com/wintersold1er/bilitv/PlayerActivity.java");
        Matcher m = Pattern.compile(
                "menuRowItems\\s*=\\s*new\\s+View\\s*\\[\\]\\s*\\{([^}]*)\\}",
                Pattern.DOTALL).matcher(java);
        assertTrue("menuRowItems initializer not found", m.find());
        List<String> actualFields = new ArrayList<>();
        Matcher fieldMatcher = Pattern.compile("\\bbtnMenu[A-Za-z0-9_]+\\b")
                .matcher(m.group(1));
        while (fieldMatcher.find()) {
            actualFields.add(fieldMatcher.group());
        }
        assertEquals("menuRowItems order must match XML row1 order",
                expectedJavaFields, actualFields);
        assertEquals("menuRowItems official relative order",
                Arrays.asList(EXPECTED_JAVA_FIELDS), actualFields);
    }
}
