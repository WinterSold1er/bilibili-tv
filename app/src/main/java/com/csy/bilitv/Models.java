package com.csy.bilitv;

import java.util.List;

/**
 * Gson 数据模型：对应 B 站公开 API 响应结构（勘察见 api-recon/API.md）。
 * 字段名与接口 JSON 一致，直接反序列化。
 */
public final class Models {

    private Models() {
    }

    /** 通用响应信封：code==0 为成功，否则 message 为原因。 */
    public static class Envelope<T> {
        public int code;
        public String message;
        public T data;
    }

    public static class Owner {
        public long mid;
        public String name;
    }

    public static class Stat {
        public long view;
        public long danmaku;
    }

    /** popular / rcmd 列表卡片（两接口卡片字段同构，rcmd 额外自带 cid）。 */
    public static class VideoCard {
        public String bvid;
        public long cid;
        public String pic;
        public String title;
        public long duration; // 秒
        public Owner owner;
        public Stat stat;
    }

    /** popular（热门）接口 data。 */
    public static class PopularData {
        public List<VideoCard> list;
    }

    /** rcmd（推荐）接口 data：卡片在 item 字段。 */
    public static class RcmdData {
        public List<VideoCard> item;
    }

    public static class Page {
        public int page;
        public long cid;
        public String part;
        public long duration;
    }

    /** view（详情）接口 data：cid 优先取顶层，缺失时取 pages[0].cid。 */
    public static class ViewData {
        public String bvid;
        public String title;
        public String desc;
        public String pic;
        public Owner owner;
        public long cid;
        public List<Page> pages;
    }

    public static class Durl {
        public long size;
        public long len;
        public String url;
        public List<String> backup_url;
    }

    /** playurl 接口 data：匿名走 platform=html5 + fnval=1，取 durl[0].url（720P MP4 混流）。 */
    public static class PlayurlData {
        public List<Durl> durl;
        public int quality;
    }

    /** search/type 单条结果：title 含 &lt;em class="keyword"&gt; 标签，展示前需去标签。 */
    public static class SearchResult {
        public String type; // "video" 等
        public String bvid;
        public String title;
        public String author;
        public String pic;
        public long play;
        public String duration; // "12:34" 或 "1:02:33"
    }

    /** search/type 接口 data。 */
    public static class SearchData {
        public List<SearchResult> result;
        public int page;
        public int numPages;
        public int numResults;
    }
}