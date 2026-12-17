package com.wintersold1er.bilitv;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import androidx.media3.common.C;
import androidx.media3.common.Format;
import androidx.media3.common.PlaybackException;
import androidx.media3.exoplayer.ExoPlaybackException;

import org.junit.Test;

/**
 * fix-4003 解码失败降级「错误分类」纯函数单测（reviewer 门禁项 3：音频解码错误
 * 不得进视频降级阶梯——按错误类型分流）。
 *
 * <p>覆盖：
 * <ul>
 *   <li>{@link PlayerActivity#isDecoderErrorCode}：仅解码族 4001-4005 触发降级；
 *       IO/未知/其他族错误不触发（降级无益）；</li>
 *   <li>{@link PlayerActivity#isVideoRendererError}：video/* rendererFormat → 进
 *       降级阶梯；audio/* → 不进（报错而非降码率）；无法识别（非
 *       ExoPlaybackException / format 缺失 / mimeType 缺失）→ 不进（宁可漏降
 *       不可误降）。</li>
 *   <li>{@link PlayerActivity#isLeakedDecoderRuntimeError}（fix-1004）：
 *       media3 泄漏为 1004 的解码器运行时失败按「正向视频渲染器帧识别」分流
 *       （1004 结构性丢失 rendererFormat）：栈含 androidx.media3.exoplayer.video.*
 *       帧 → 视频解码管线泄漏，进降级阶梯；音频管线泄漏恒不含视频帧（音频调用
 *       链不引用 video 包，media3 1.3.1 字节码核实）→ 不进（音频错误不得污染
 *       视频黑名单/触发视频降档）；非解码栈/IAE/无 cause/非 1004 码 → 不进。</li>
 * </ul>
 */
public class PlayerDecoderErrorRoutingTest {

    private static ExoPlaybackException rendererError(String sampleMimeType, int errorCode) {
        Format format = sampleMimeType == null
                ? new Format.Builder().build() // 无 sampleMimeType 的 format
                : new Format.Builder().setSampleMimeType(sampleMimeType).build();
        return ExoPlaybackException.createForRenderer(
                new IllegalStateException("test-decoder-error"),
                "MediaCodecVideoRenderer", 0, format, C.FORMAT_HANDLED, false, errorCode);
    }

    // ---- isDecoderErrorCode：解码族 4001-4005 ----

    @Test
    public void isDecoderErrorCode_decoderFamilyTriggers() {
        assertTrue(PlayerActivity.isDecoderErrorCode(
                PlaybackException.ERROR_CODE_DECODER_INIT_FAILED));
        assertTrue(PlayerActivity.isDecoderErrorCode(
                PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED));
        assertTrue(PlayerActivity.isDecoderErrorCode(
                PlaybackException.ERROR_CODE_DECODING_FAILED));
        assertTrue(PlayerActivity.isDecoderErrorCode(
                PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES));
        assertTrue(PlayerActivity.isDecoderErrorCode(
                PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED));
    }

    @Test
    public void isDecoderErrorCode_nonDecoderFamilyDoesNotTrigger() {
        assertFalse(PlayerActivity.isDecoderErrorCode(
                PlaybackException.ERROR_CODE_UNSPECIFIED));
        assertFalse(PlayerActivity.isDecoderErrorCode(
                PlaybackException.ERROR_CODE_IO_UNSPECIFIED));
        assertFalse(PlayerActivity.isDecoderErrorCode(
                PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED));
        assertFalse(PlayerActivity.isDecoderErrorCode(9999)); // 未定义码保守不触发
    }

    // ---- isVideoRendererError：按渲染器类型分流 ----

    @Test
    public void isVideoRendererError_videoFormatEntersLadder() {
        assertTrue(PlayerActivity.isVideoRendererError(
                rendererError("video/hevc", PlaybackException.ERROR_CODE_DECODING_FAILED)));
        assertTrue(PlayerActivity.isVideoRendererError(
                rendererError("video/avc", PlaybackException.ERROR_CODE_DECODING_FAILED)));
    }

    @Test
    public void isVideoRendererError_audioFormatNeverEntersLadder() {
        // 音频解码失败降视频码率无益：必须落错误页（报错），不进降级阶梯。
        assertFalse(PlayerActivity.isVideoRendererError(
                rendererError("audio/mp4a-latm", PlaybackException.ERROR_CODE_DECODING_FAILED)));
        assertFalse(PlayerActivity.isVideoRendererError(
                rendererError("audio/mp4", PlaybackException.ERROR_CODE_DECODER_INIT_FAILED)));
    }

    @Test
    public void isVideoRendererError_unidentifiableNeverEntersLadder() {
        // rendererFormat 缺失（null format）：无法识别渲染器类型 → 不进阶梯。
        ExoPlaybackException nullFormat = ExoPlaybackException.createForRenderer(
                new IllegalStateException("test"), "MediaCodecVideoRenderer", 0,
                /* format= */ null, C.FORMAT_UNSUPPORTED_TYPE, false,
                PlaybackException.ERROR_CODE_DECODING_FAILED);
        assertFalse(PlayerActivity.isVideoRendererError(nullFormat));
        // format 存在但 sampleMimeType 缺失：同样无法识别。
        assertFalse(PlayerActivity.isVideoRendererError(
                rendererError(null, PlaybackException.ERROR_CODE_DECODING_FAILED)));
        // 非 ExoPlaybackException（裸 PlaybackException）：无法识别渲染器类型。
        assertFalse(PlayerActivity.isVideoRendererError(new PlaybackException(
                "bare", null, PlaybackException.ERROR_CODE_DECODING_FAILED)));
    }

    // ---- isLeakedDecoderRuntimeError：fix-1004 media3 泄漏的解码器运行时失败 ----
    //
    // 背景（media3 1.3.1 源码+字节码证实）：MediaCodecRenderer.render 仅把命中
    // isMediaCodecException 的 ISE 包成 4003（携带 rendererFormat），解码管线帧
    // 的其它 ISE 原样重抛（:853），由 ExoPlayerImplInternal 包成 1004
    // （:690-698）且 rendererFormat=null。修复前该形态不满足旧路由条件，
    // 直接死在终态错误页（真机 164811 会话实证）。
    //
    // 分流契约（worker-fix-player 修正）：1004 丢失 rendererFormat，无法按 format
    // 分流，改用「正向视频渲染器帧识别」——播放线程对 Renderer.render 的接口派发
    // 必然落在 MediaCodecVideoRenderer.render override（视频帧恒在调用链上）；
    // 音频渲染器不 override render 且音频调用链不引用 video 包（MediaCodecAudioRenderer
    // 字节码 0 处引用）——音频管线泄漏恒不含视频帧，不会误入视频降级阶梯。

    private static StackTraceElement frame(String className, String methodName) {
        return new StackTraceElement(className, methodName, "Source.java", 42);
    }

    /** 构造带指定栈帧的 ISE（栈[0]=抛出点）——Throwable.setStackTrace 为 public。 */
    private static IllegalStateException iseWithFrames(StackTraceElement... frames) {
        IllegalStateException e = new IllegalStateException("leaked-decoder-error");
        e.setStackTrace(frames);
        return e;
    }

    private static ExoPlaybackException leaked1004(RuntimeException cause) {
        return ExoPlaybackException.createForUnexpected(
                cause, PlaybackException.ERROR_CODE_FAILED_RUNTIME_CHECK);
    }

    @Test
    public void isLeakedDecoderRuntimeError_videoPipelineChainEntersLadder() {
        // 视频解码管线泄漏的真实栈形态：厂商 OMX 抛出点 → 框架 MediaCodec →
        // media3 共享解码管线 → MediaCodecVideoRenderer.render（接口派发落点，
        // 视频帧恒在链上）→ ExoPlayerImplInternal。
        assertTrue(PlayerActivity.isLeakedDecoderRuntimeError(leaked1004(
                iseWithFrames(
                        frame("com.vendor.omx.Bridge", "nativeError"),
                        frame("android.media.MediaCodec", "dequeueOutputBuffer"),
                        frame("androidx.media3.exoplayer.mediacodec.MediaCodecRenderer",
                                "drainOutputBuffer"),
                        frame("androidx.media3.exoplayer.mediacodec.MediaCodecRenderer",
                                "render"),
                        frame("androidx.media3.exoplayer.video.MediaCodecVideoRenderer",
                                "render"),
                        frame("androidx.media3.exoplayer.ExoPlayerImplInternal",
                                "doSomeWork")))));
        // 视频渲染器自身方法体抛出（无下层编解码帧）：视频帧在链上即判定。
        assertTrue(PlayerActivity.isLeakedDecoderRuntimeError(leaked1004(
                iseWithFrames(
                        frame("androidx.media3.exoplayer.video.MediaCodecVideoRenderer",
                                "render"),
                        frame("androidx.media3.exoplayer.ExoPlayerImplInternal",
                                "doSomeWork")))));
    }

    @Test
    public void isLeakedDecoderRuntimeError_audioChainNeverEntersLadder() {
        // 音频管线泄漏（reviewer 门禁场景）：音频渲染器不 override render，派发
        // 落点为 MediaCodecRenderer.render 基类帧，共享解码管线帧（mediacodec 包）
        // 与视频栈同形——但调用链恒无 video 包帧 → 不判为视频解码失败，落错误页
        // （不得污染视频黑名单/触发视频降档）。
        assertFalse(PlayerActivity.isLeakedDecoderRuntimeError(leaked1004(
                iseWithFrames(
                        frame("androidx.media3.exoplayer.mediacodec"
                                + ".AsynchronousMediaCodecCallback", "getOutputFormat"),
                        frame("androidx.media3.exoplayer.mediacodec.MediaCodecRenderer",
                                "processOutputMediaFormatChanged"),
                        frame("androidx.media3.exoplayer.mediacodec.MediaCodecRenderer",
                                "render"),
                        frame("androidx.media3.exoplayer.ExoPlayerImplInternal",
                                "doSomeWork")))));
        // 音频 override 帧显式在链上（processOutputBuffer/renderToEndOfStream 路径）：
        // 同样无视频帧 → 不进。
        assertFalse(PlayerActivity.isLeakedDecoderRuntimeError(leaked1004(
                iseWithFrames(
                        frame("android.media.MediaCodec", "dequeueOutputBuffer"),
                        frame("androidx.media3.exoplayer.audio.MediaCodecAudioRenderer",
                                "processOutputBuffer"),
                        frame("androidx.media3.exoplayer.mediacodec.MediaCodecRenderer",
                                "render")))));
    }

    @Test
    public void isLeakedDecoderRuntimeError_nonCodecStackNotMatched() {
        // 栈中无视频渲染器帧（如 timeline 内部纯运行时 bug）：不判为视频解码失败。
        assertFalse(PlayerActivity.isLeakedDecoderRuntimeError(leaked1004(
                iseWithFrames(frame(
                        "androidx.media3.exoplayer.timeline.PlaylistTimeline",
                        "updateTimeline")))));
        // 仅框架 MediaCodec/mediacodec 适配器帧、无视频渲染器帧：渲染器归因不可
        // 证（音视频管线共享该两段栈），保守不进——宁可落错误页不误降视频档。
        assertFalse(PlayerActivity.isLeakedDecoderRuntimeError(leaked1004(
                iseWithFrames(frame("android.media.MediaCodec", "dequeueOutputBuffer")))));
        // 空栈：无法识别抛出位置 → 不匹配（宁可漏降）。
        assertFalse(PlayerActivity.isLeakedDecoderRuntimeError(leaked1004(
                iseWithFrames())));
    }

    @Test
    public void isLeakedDecoderRuntimeError_causeTypeAndCodeGuards() {
        // IAE（参数误用族）保守排除：即使栈含完整视频解码管线帧也不进阶梯。
        IllegalArgumentException iae = new IllegalArgumentException("bad-arg");
        iae.setStackTrace(new StackTraceElement[] {
                frame("androidx.media3.exoplayer.video.MediaCodecVideoRenderer", "render")});
        assertFalse(PlayerActivity.isLeakedDecoderRuntimeError(leaked1004(iae)));
        // cause 缺失：无法取证抛出位置 → 不匹配（ExoPlaybackException 构造要求
        // cause 非空，用裸 PlaybackException 覆盖 null-cause 防御分支）。
        assertFalse(PlayerActivity.isLeakedDecoderRuntimeError(new PlaybackException(
                "no-cause", null, PlaybackException.ERROR_CODE_FAILED_RUNTIME_CHECK)));
        // 非 1004 码族即使栈含视频帧也不进本判定：1004 是泄漏 ISE 的唯一
        // 包装码（ExoPlayerImplInternal 源码证实），其余码有独立语义。
        assertFalse(PlayerActivity.isLeakedDecoderRuntimeError(
                ExoPlaybackException.createForUnexpected(
                        iseWithFrames(frame("androidx.media3.exoplayer.video"
                                + ".MediaCodecVideoRenderer", "render")),
                        PlaybackException.ERROR_CODE_UNSPECIFIED)));
    }

    @Test
    public void isLeakedDecoderRuntimeError_disjointFrom4003Branch() {
        // 泄漏 1004 不满足旧 4003 分支的两个条件（errorCode 不在 4001-4005、
        // rendererFormat 丢失）——isLeakedDecoderRuntimeError 是唯一能接住它的
        // 路径，这正是修复前卡死错误页的根因。
        ExoPlaybackException leaked = leaked1004(
                iseWithFrames(
                        frame("android.media.MediaCodec", "dequeueOutputBuffer"),
                        frame("androidx.media3.exoplayer.video.MediaCodecVideoRenderer",
                                "render")));
        assertFalse(PlayerActivity.isDecoderErrorCode(leaked.errorCode));
        assertFalse(PlayerActivity.isVideoRendererError(leaked));
        assertTrue(PlayerActivity.isLeakedDecoderRuntimeError(leaked));
    }
}
