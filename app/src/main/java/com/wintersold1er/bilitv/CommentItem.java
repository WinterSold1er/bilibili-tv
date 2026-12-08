package com.wintersold1er.bilitv;

import java.util.List;

/**
 * 单条评论（主评论或楼中楼子评论）。
 * 字段对应 /x/v2/reply 与 /x/v2/reply/reply 响应 data.replies[] 元素：
 * rpid / member.uname / member.avatar / content.message / like / ctime / rcount / action。
 * 注意：实测匿名响应 member 中头像字段是 avatar（face 可能缺失），mid 为 JSON 字符串（Gson 自动转 long）。
 */
public class CommentItem {

    /** 评论 ID（楼中楼请求的 root 参数用它）。 */
    public long rpid;
    public Member member;
    public Content content;
    /** 点赞数。 */
    public int like;
    /** 发布时间 unix 秒。 */
    public long ctime;
    /** 子评论（楼中楼）条数。 */
    public int rcount;
    /** UP 操作标记（0=无）。 */
    public int action;
    /** 子评论才有：根评论 rpid。 */
    public long root;
    /** 子评论才有：父评论 rpid。 */
    public long parent;

    public static class Member {
        public long mid;
        public String uname;
        /** 部分响应存在；匿名实测可能缺失，用 {@link CommentItem#faceUrl()} 兜底。 */
        public String face;
        /** 实测匿名响应的头像字段。 */
        public String avatar;
    }

    public static class Content {
        public String message;
        /** emoji 占位（本地渲染用；无 emoji 时接口不返回该键）。 */
        public List<EmojiExt> emoji_extensions;
    }

    public static class EmojiExt {
        public long id;
        public String emoji;
        public String url;
        public String text;
    }

    /** 头像 URL：face 优先，缺失时用 avatar。 */
    public String faceUrl() {
        if (member == null) {
            return null;
        }
        if (member.face != null && !member.face.isEmpty()) {
            return member.face;
        }
        return member.avatar;
    }

    /** 评论正文（member/content 缺失时返回 null）。 */
    public String messageText() {
        return content == null ? null : content.message;
    }
}