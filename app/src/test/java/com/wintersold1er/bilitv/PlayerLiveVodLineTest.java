package com.wintersold1er.bilitv;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.junit.Test;

/** 直播多线路（LivePlayInfo lineUrls）与 VOD 多线路（候选/选址/门控/保进度）纯逻辑测试。 */
public class PlayerLiveVodLineTest {

    private static LivePlayInfo.RawUrlInfo ui(String host, String extra) {
        LivePlayInfo.RawUrlInfo u = new LivePlayInfo.RawUrlInfo();
        u.host = host;
        u.extra = extra;
        return u;
    }

    private static LivePlayInfo.RawCodec codec(String base, LivePlayInfo.RawUrlInfo... infos) {
        LivePlayInfo.RawCodec c = new LivePlayInfo.RawCodec();
        c.codec_name = "avc";
        c.current_qn = 250;
        c.base_url = base;
        c.url_info = Arrays.asList(infos);
        return c;
    }

    private static LivePlayInfo.RawPlayInfo rawWith(LivePlayInfo.RawCodec codec) {
        LivePlayInfo.RawFormat f = new LivePlayInfo.RawFormat();
        f.format_name = "flv";
        f.codec = Arrays.asList(codec);
        LivePlayInfo.RawStream st = new LivePlayInfo.RawStream();
        st.protocol_name = "http_stream";
        st.format = Arrays.asList(f);
        LivePlayInfo.RawPlayurl p = new LivePlayInfo.RawPlayurl();
        p.stream = Arrays.asList(st);
        LivePlayInfo.RawPlayurlInfo pi = new LivePlayInfo.RawPlayurlInfo();
        pi.playurl = p;
        LivePlayInfo.RawPlayInfo r = new LivePlayInfo.RawPlayInfo();
        r.playurl_info = pi;
        return r;
    }

    @Test
    public void pickKeepsAllThreeUrlInfosInOrder() {
        LivePlayInfo info = LivePlayInfo.pick(rawWith(codec("?x=1",
                ui("https://a/", "e1"), ui("https://b/", "e2"), ui("https://c/", "e3"))));
        assertNotNull(info);
        assertEquals(Arrays.asList("https://a/?x=1e1", "https://b/?x=1e2", "https://c/?x=1e3"),
                info.lineUrls);
        assertEquals("https://a/?x=1e1", info.url);
        assertEquals("https://b/?x=1e2", info.backupUrl);
    }

    @Test
    public void pickFiltersNullBuildUrlAndHandlesSingleLine() {
        LivePlayInfo info = LivePlayInfo.pick(rawWith(codec("?y=2",
                ui("", "bad"), ui("https://only/", "ok"))));
        assertNotNull(info);
        assertEquals(Arrays.asList("https://only/?y=2ok"), info.lineUrls);
        assertNull(info.backupUrl);
    }

    @Test
    public void lineNamesMatchOfficialHardcodedNames() {
        assertEquals("主线路", LivePlayInfo.lineName(0));
        assertEquals("备用线路1", LivePlayInfo.lineName(1));
        assertEquals("备用线路2", LivePlayInfo.lineName(2));
        assertEquals(Arrays.asList("主线路", "备用线路1", "备用线路2"),
                Arrays.asList(LivePlayInfo.lineNames(3)));
        assertEquals(0, LivePlayInfo.lineNames(0).length);
    }

    @Test
    public void liveWrapIndexNegativeAndOverflow() {
        assertEquals(0, LivePlayInfo.wrapLineIndex(-5, 3));
        assertEquals(2, LivePlayInfo.wrapLineIndex(2, 3));
        assertEquals(0, LivePlayInfo.wrapLineIndex(3, 3));
        assertEquals(1, LivePlayInfo.wrapLineIndex(4, 3));
        assertEquals(-1, LivePlayInfo.wrapLineIndex(0, 0));
        assertEquals("b", LivePlayInfo.lineUrlAt(Arrays.asList("a", "b"), 5));
        assertNull(LivePlayInfo.lineUrlAt(new ArrayList<String>(), 0));
    }

    @Test
    public void vodCandidatesDeduplicateAndDropEmpty() {
        List<String> c = PlayerActivity.buildLineCandidates("main",
                Arrays.asList("", "b1", "main", "b2", "b1", null));
        assertEquals(Arrays.asList("main", "b1", "b2"), c);
        assertTrue(PlayerActivity.buildLineCandidates(null, null).isEmpty());
    }

    @Test
    public void vodSelectionZeroPrimaryThenBackupsAndInvalidNull() {
        List<String> c = Arrays.asList("main", "b1", "b2");
        assertEquals("main", PlayerActivity.lineUrlAt(c, 0));
        assertEquals("b1", PlayerActivity.lineUrlAt(c, 1));
        assertEquals("b2", PlayerActivity.lineUrlAt(c, 2));
        assertNull(PlayerActivity.lineUrlAt(c, 3));
        assertNull(PlayerActivity.lineUrlAt(c, -1));
        String[] sel = PlayerActivity.selectLineFromCandidates(c, 2);
        assertEquals("b2", sel[0]);
        assertEquals("main", sel[1]); // fallback = first different
        // wrap 归一（官方 m() %size）：99 % 3 = 0 → 主线路，不再 clamp 到末位。
        String[] wrapped = PlayerActivity.selectLineFromCandidates(c, 99);
        assertEquals("main", wrapped[0]);
        assertEquals("b1", wrapped[1]);
        // 持久化 4 / 候选 3 → 1（与直播取流 wrap 同口径，缺陷5）。
        assertEquals("b1", PlayerActivity.selectLineFromCandidates(c, 4)[0]);
        assertNull(PlayerActivity.selectLineFromCandidates(new ArrayList<String>(), 0));
    }

    @Test
    public void dashCandidatesUseBaseUrlPlusBackups() {
        Models.DashVideo v = new Models.DashVideo();
        v.base_url = "https://v/seg.m4s";
        v.backup_url = Arrays.asList("https://v2/seg.m4s", "https://v/seg.m4s");
        assertEquals(Arrays.asList("https://v/seg.m4s", "https://v2/seg.m4s"),
                PlayerActivity.dashVideoLineCandidates(v));
        Models.PlayurlData d = new Models.PlayurlData();
        Models.Durl durl = new Models.Durl();
        durl.url = "https://m.mp4";
        durl.backup_url = Arrays.asList("https://m2.mp4");
        d.durl = Arrays.asList(durl);
        assertEquals(Arrays.asList("https://m.mp4", "https://m2.mp4"),
                PlayerActivity.durlLineCandidates(d));
    }

    @Test
    public void lineEntryGatingLiveSizePositiveVodAtLeastTwo() {
        assertTrue(PlayerActivity.lineEntryVisible(true, 1));
        assertTrue(PlayerActivity.lineEntryVisible(true, 3));
        assertFalse(PlayerActivity.lineEntryVisible(true, 0));
        assertFalse(PlayerActivity.lineEntryVisible(false, 1));
        assertTrue(PlayerActivity.lineEntryVisible(false, 2));
    }

    @Test
    public void lineSwitchResumeLiveZeroVodKeepsPosition() {
        assertEquals(0L, PlayerActivity.lineSwitchResumePosition(123456L, true));
        assertEquals(123456L, PlayerActivity.lineSwitchResumePosition(123456L, false));
        assertEquals(0L, PlayerActivity.lineSwitchResumePosition(-10L, false));
    }

    // ---- reviewer-11 #1：线路切换意图单次消费 + 失效 ----

    @Test
    public void lineSwitchIntentConsumedExactlyOnce() {
        PlayerActivity.LineSwitchIntent intent = new PlayerActivity.LineSwitchIntent();
        assertEquals(-1L, intent.consume()); // 未 arm：不可消费
        intent.arm(600000L);
        assertTrue(intent.isArmed());
        assertEquals(600000L, intent.consume()); // 首次消费
        assertEquals(-1L, intent.consume()); // 第二次恒 -1：不重复 seek
        assertFalse(intent.isArmed());
    }

    @Test
    public void lineSwitchIntentInvalidatedByFailureOrEpisodeSwitch() {
        PlayerActivity.LineSwitchIntent intent = new PlayerActivity.LineSwitchIntent();
        intent.arm(600000L);
        int genAfterArm = intent.generation();
        intent.invalidate(); // 模拟 showError / onError / 切集 / 切清晰度
        assertTrue("invalidate 必须推进代际", intent.generation() > genAfterArm);
        assertEquals(-1L, intent.consume()); // 失效后旧集位置不可泄漏到新源
        // 重新 arm 后可正常消费一次（新一次线路切换意图独立）。
        intent.arm(120000L);
        assertEquals(120000L, intent.consume());
        assertEquals(-1L, intent.consume());
    }

    @Test
    public void lineSwitchIntentArmClampsNegativePosition() {
        PlayerActivity.LineSwitchIntent intent = new PlayerActivity.LineSwitchIntent();
        intent.arm(-50L);
        assertEquals(0L, intent.consume());
    }

    // ---- reviewer-11 #2：直播 FLV/HLS 故障转移门控 ----

    @Test
    public void liveFailoverGatesBackupBeforeHlsAndResetAllowsNewLine() {
        // FLV 已尝试、未降级 HLS、备用未试且有备用 → 先试备用 CDN。
        assertTrue(PlayerActivity.liveFlvBackupGate(true, false, false, true));
        assertTrue(PlayerActivity.liveHlsGate(true, false));
        // 备用已试（旧线残留标志）→ 不再试备用，直接 HLS（这正是切线须复位的反例）。
        assertFalse(PlayerActivity.liveFlvBackupGate(true, false, true, true));
        // 无备用 → 不试备用。
        assertFalse(PlayerActivity.liveFlvBackupGate(true, false, false, false));
        // 未尝试 FLV（HLS 源）或已降级 HLS → 两门控均关。
        assertFalse(PlayerActivity.liveFlvBackupGate(false, false, false, true));
        assertFalse(PlayerActivity.liveHlsGate(false, false));
        assertFalse(PlayerActivity.liveFlvBackupGate(true, true, false, true));
        assertFalse(PlayerActivity.liveHlsGate(true, true));
    }

    // ---- reviewer-11 #3：DASH 音频按同一 line_index 选线 ----

    @Test
    public void dashAudioSelectionFollowsLineIndexWithBaseFallback() {
        Models.DashAudio a = new Models.DashAudio();
        a.base_url = "https://a/main.m4s";
        a.backup_url = Arrays.asList("https://a2/main.m4s", "https://a/main.m4s", "");
        assertEquals(Arrays.asList("https://a/main.m4s", "https://a2/main.m4s"),
                PlayerActivity.dashAudioLineCandidates(a));
        assertEquals("https://a/main.m4s", PlayerActivity.selectDashAudioUrl(a, 0));
        assertEquals("https://a2/main.m4s", PlayerActivity.selectDashAudioUrl(a, 1));
        // 越界：回退主址（不抛、不返回 null 阻断播放）。
        assertEquals("https://a/main.m4s", PlayerActivity.selectDashAudioUrl(a, 5));
        assertEquals("https://a/main.m4s", PlayerActivity.selectDashAudioUrl(a, -1));
        // 无 backup：任何 index 恒主址。
        Models.DashAudio solo = new Models.DashAudio();
        solo.base_url = "https://solo.m4s";
        assertEquals("https://solo.m4s", PlayerActivity.selectDashAudioUrl(solo, 2));
        assertNull(PlayerActivity.selectDashAudioUrl(null, 0));
        assertTrue(PlayerActivity.dashAudioLineCandidates(null).isEmpty());
    }

    // ---- reviewer-11 #4/#5：面板加载值 wrap / 未知不钳制、步进禁用 ----

    @Test
    public void panelLoadLineValueWrapsWhenKnownPreservesWhenUnknown() {
        assertEquals(1, PlayerSettingsPanel.loadLineValue(4, 3)); // wrap，与取流同口径
        assertEquals(2, PlayerSettingsPanel.loadLineValue(2, 3));
        assertEquals(0, PlayerSettingsPanel.loadLineValue(-1, 3));
        assertEquals(4, PlayerSettingsPanel.loadLineValue(4, 0)); // 未知：原样保留
        assertEquals(1, PlayerSettingsPanel.loadLineValue(1, -1));
        assertTrue(PlayerSettingsPanel.lineRowSteppable(3));
        assertFalse(PlayerSettingsPanel.lineRowSteppable(0));
        assertFalse(PlayerSettingsPanel.lineRowSteppable(-1));
        // 步进先 wrap 再前进：脏值 4/size 3 先落 1 再 +1 → 2。
        assertEquals(2, PlayerSettingsPanel.nextLineIndex(4, 3, 1));
        assertEquals(0, PlayerSettingsPanel.nextLineIndex(4, 3, -1));
    }
}
