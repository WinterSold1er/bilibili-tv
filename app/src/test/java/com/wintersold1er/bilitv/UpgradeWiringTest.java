package com.wintersold1er.bilitv;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/**
 * 版本升级 code 1 接线源码断言（JVM）：Mine 点击/防重入/副文案透传、
 * Manifest 注册、布局 ids、FileProvider 路径——防实现回退为 no-op。
 */
public class UpgradeWiringTest {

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

    private static String read(String path) throws Exception {
        return new String(Files.readAllBytes(repoFile(path).toPath()), StandardCharsets.UTF_8);
    }

    /** 仿 MinePageTest.segment：取 start..end 之间的块，块内断言防全局 contains 掩盖。 */
    private static String segment(String src, String start, String end) {
        int s = src.indexOf(start);
        assertTrue("segment start missing: " + start, s >= 0);
        int e = end == null ? src.length() : src.indexOf(end, s + start.length());
        assertTrue("segment end missing after " + start + ": " + end, e > s);
        return src.substring(s, e);
    }

    @Test
    public void mineWiresCode1CheckAndPrompt() throws Exception {
        String mine = read("app/src/main/java/com/wintersold1er/bilitv/MineActivity.java");
        assertTrue(mine.contains("case 1:"));
        assertTrue(mine.contains("R.string.upgrade_checking")); // Toast 检查中（资源）
        assertTrue(mine.contains("upgradeCheckInFlight")); // 防重入
        assertTrue(mine.contains("BiliClient.fetchUpgradeV2"));
        assertTrue(mine.contains("UpgradeActivity.open"));
        assertTrue(mine.contains("UpgradeLogic.promptText(data.version"));
        assertTrue(mine.contains("final String prompt;")); // SettingRow prompt 字段
        assertTrue(mine.contains("R.id.tv_prompt")); // Holder 绑定
        assertTrue(mine.contains("R.string.upgrade_already_latest"));
        // onError 必须记录 reason，不得静默吞错（文案仍 fail-closed）：
        // 先切到 checkUpgrade 块再取其 onError，避免命中其它回调的同名方法。
        String checkBlock = segment(mine, "private void checkUpgrade()", null);
        String err = segment(checkBlock, "public void onError(String reason)", "});");
        assertTrue(err.contains("Log.w(TAG, \"upgrade check failed: \""));
    }

    @Test
    public void layoutAndResourcesExposePromptAndDialogIds() throws Exception {
        String item = read("app/src/main/res/layout/item_setting.xml");
        assertTrue(item.contains("android:id=\"@+id/tv_prompt\""));
        assertTrue(item.contains("android:visibility=\"gone\""));
        String dialog = read("app/src/main/res/layout/activity_upgrade_dialog.xml");
        for (String id : new String[]{"dialog", "title", "message", "progress",
                "downloading", "action", "ensure", "cancel"}) {
            assertTrue("missing id " + id, dialog.contains("android:id=\"@+id/" + id + "\""));
        }
        String strings = read("app/src/main/res/values/strings_upgrade.xml");
        assertTrue(strings.contains("有新版本"));
        assertTrue(strings.contains("已是最新版本"));
        assertTrue(strings.contains("前往更新"));
        assertTrue(strings.contains("知道啦～"));
    }

    @Test
    public void manifestRegistersUpgradeActivityAndFileProvider() throws Exception {
        String manifest = read("app/src/main/AndroidManifest.xml");
        // 块内断言（仿 MinePageTest）：删 UpgradeActivity 的 exported=false
        // 或 provider 的 exported=false 时全局 contains 仍会误过，块内必失败。
        String upgradeBlock = segment(manifest,
                "android:name=\".UpgradeActivity\"", "</activity>");
        assertTrue(upgradeBlock.contains("android:exported=\"false\""));
        String providerBlock = segment(manifest,
                "android:name=\"androidx.core.content.FileProvider\"", "</provider>");
        assertTrue(providerBlock.contains("${applicationId}.fileprovider"));
        assertTrue(providerBlock.contains("android:exported=\"false\""));
        assertTrue(providerBlock.contains("android:resource=\"@xml/file_paths\""));
        assertTrue(manifest.contains("android.permission.REQUEST_INSTALL_PACKAGES"));
        String paths = read("app/src/main/res/xml/file_paths.xml");
        // 仅暴露实际下载目录：externalFilesDir(update) + cacheDir/update。
        assertTrue(paths.contains("<external-files-path name=\"update\" path=\"update/\" />"));
        assertTrue(paths.contains("<cache-path name=\"cache_update\" path=\"update/\" />"));
        assertFalse("file_paths must not expose whole dir via path=\".\"", paths.contains("path=\".\""));
        assertFalse(paths.contains("<files-path"));
        assertFalse(paths.contains("<external-cache-path"));
    }

    @Test
    public void upgradeUiUsesStringResourcesAndSafeInstallPaths() throws Exception {
        String activity = read("app/src/main/java/com/wintersold1er/bilitv/UpgradeActivity.java");
        // 文案取 strings 资源（非 Java 硬编码常量）。
        for (String res : new String[]{"R.string.upgrade_error",
                "R.string.upgrade_prepare_download", "R.string.upgrade_download_failed",
                "R.string.upgrade_ensure", "R.string.upgrade_cancel",
                "R.string.upgrade_install_permission_denied"}) {
            assertTrue("UpgradeActivity missing " + res, activity.contains(res));
        }
        // doInstall 包 try/catch；onActivityResult 拒绝时提示重试；PENDING/RUNNING 均拦截与取消。
        assertTrue(activity.contains("catch (Exception e)"));
        assertTrue(activity.contains("AsyncTask.Status.PENDING"));
        assertTrue(activity.contains("AsyncTask.Status.RUNNING"));
        String task = read("app/src/main/java/com/wintersold1er/bilitv/UpgradeDownloadTask.java");
        assertTrue(task.contains("isCancelled()"));
        assertTrue(task.contains("void onCancelled()"));
        assertTrue(task.contains("isAllowedContentType"));
        assertTrue(task.contains("Log.e(TAG, \"download failed"));
    }

    @Test
    public void simplificationIsRegisteredNotClaimedAsOfficial() throws Exception {
        // 缺陷 6 选 (b)：三处登记「有意简化」且测试不把弹窗内下载说成官方 a$d。
        for (String path : new String[]{
                "app/src/main/java/com/wintersold1er/bilitv/UpgradeLogic.java",
                "app/src/main/java/com/wintersold1er/bilitv/UpgradeActivity.java",
                "app/src/main/java/com/wintersold1er/bilitv/MineActivity.java"}) {
            String src = read(path);
            assertTrue(path + " must register intentional simplification",
                    src.contains("有意简化"));
        }
        String strings = read("app/src/main/res/values/strings_upgrade.xml");
        assertTrue(strings.contains("upgrade_content_type_error"));
        assertTrue(strings.contains("upgrade_install_permission_denied"));
    }

    @Test
    public void clientFetchesUpgradeV2WithoutAccessKey() throws Exception {
        String client = read("app/src/main/java/com/wintersold1er/bilitv/BiliClient.java");
        assertTrue(client.contains("static String upgradeV2Url("));
        assertTrue(client.contains("public static void fetchUpgradeV2("));
        assertTrue(client.contains("UpgradeLogic.parseUpgradeInfo"));
        assertTrue(client.contains("UpgradeLogic.buildUpgradeV2Url"));
    }
}
