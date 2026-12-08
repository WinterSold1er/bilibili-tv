package com.wintersold1er.bilitv;

/**
 * 单条视频弹幕。来源两种通道（字段语义一致）：
 * - seg.so（protobuf，按 6 分钟分段，TV 端推荐）；
 * - list.so（raw deflate XML，全片一次取，上限约 1500~1800 条）。
 * 纯 Java 类，不依赖 Android，便于 host 端单测。
 */
public class DanmakuItem {

    /** 弹幕 ID（seg.so f1；list.so 也有 id 字段）。 */
    public long id;
    /** 出现时间，单位毫秒（seg.so f2 progress / list.so p 属性第 0 字段秒数 x1000）。 */
    public long progressMs;
    /** 1=滚动 4=底部 5=顶端 6=逆向 7=高级 8=代码。 */
    public int mode;
    /** 字号（实测常见 18/25）。 */
    public int fontSize;
    /** RGB 十进制（16777215=白色）。 */
    public int color;
    /** 弹幕文本（seg.so f7 / list.so <d> 标签内容）。 */
    public String text;
    /** 发送时间 unix 秒（可能为 0）。 */
    public long ctime;

    /** 出现时间（秒），供播放器 seek 使用。 */
    public float getProgressSeconds() {
        return progressMs / 1000f;
    }

    /** 颜色十六进制展示串（如 #FFFFFF）。 */
    public String getColorHex() {
        return String.format("#%06X", color & 0xFFFFFF);
    }
}