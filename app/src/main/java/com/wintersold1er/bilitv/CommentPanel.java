package com.wintersold1er.bilitv;

import android.content.Context;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.AttributeSet;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;

/**
 * 右侧半屏评论面板（覆盖层，不阻塞播放）。
 *
 * - 数据：BiliClient.fetchComments(aid, page) 分页（匿名仅首页少量热评，
 *   登录 Cookie 才能完整分页；BiliClient 自动携带）。hasMore 时自动 chained
 *   翻页（上限 20 页；空页立即停止，防匿名态空翻页死循环）。
 * - 楼中楼：主评论行按 OK（rcount>0 时）展开/收起——fetchCommentReplies
 *   chained 拉取（上限 3 页），子评论以缩进插入父评论下方；收起按 ownerRpid 移除。
 * - 交互（TV 遥控器）：行 focusable，DPAD 上下滚动由 RecyclerView 焦点导航处理；
 *   OK 触发展开（OnClickListener）；BACK 由 PlayerActivity 消费关闭本面板。
 * - 异常：加载失败显示中文错误 + 「重试」按钮（重拉失败页）；空数据显示「暂无评论」。
 * - 线程：BiliClient 回调在 OkHttp 线程，全部经 Handler 切回主线程；
 *   generation 计数器丢弃 close/重开后的过期回调。
 */
public class CommentPanel extends FrameLayout {

    private static final String TAG = "BiliTV.Comment";

    private static final int KIND_COMMENT = 0;
    private static final int KIND_REPLY = 1;
    private static final int KIND_STATUS = 2;

    /** 主评论自动翻页上限（防失控）。 */
    private static final int MAX_PAGES = 20;
    /** 楼中楼拉取页数上限。 */
    private static final int MAX_REPLY_PAGES = 3;

    /** 面板行（主评论/楼中楼子评论/状态行）。 */
    private static final class Row {
        int kind;
        CommentItem comment;
        String statusText;
        boolean error;
        int retryPage = -1;   // 状态行：重试时重拉的页码
        long ownerRpid;       // 子评论/占位状态行：归属主评论 rpid（收起时按它移除）
    }

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final List<Row> rows = new ArrayList<>();
    private final HashSet<Long> expandedRoots = new HashSet<>();
    private CommentAdapter adapter;
    private RecyclerView listView;

    private long aid = -1;
    private boolean open;
    private boolean loading;
    /** 打开/关闭代数：丢弃过期异步回调。 */
    private int generation;
    /** 分页请求令牌：每次新加载链递增；过期令牌回调丢弃（防旧页覆盖/重复追加新页）。 */
    private int pageToken;
    /** 已加载主评论 rpid 去重集合（防跨页/重试重复追加）。 */
    private final HashSet<Long> addedRids = new HashSet<>();

    public CommentPanel(Context context) {
        this(context, null);
    }

    public CommentPanel(Context context, AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    private void init() {
        setBackgroundResource(R.drawable.player_bg_panel);
        setFocusable(false);

        LinearLayout column = new LinearLayout(getContext());
        column.setOrientation(LinearLayout.VERTICAL);
        addView(column, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        TextView title = new TextView(getContext());
        title.setText(R.string.player_comments_title);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        title.setTextColor(0xFFFFFFFF);
        title.setTypeface(title.getTypeface(), Typeface.BOLD);
        title.setPadding(dp(16), dp(12), dp(16), dp(2));
        column.addView(title, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        TextView hint = new TextView(getContext());
        hint.setText(R.string.player_comments_hint);
        hint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        hint.setTextColor(0xB3FFFFFF);
        hint.setPadding(dp(16), 0, dp(16), dp(8));
        column.addView(hint, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        View divider = new View(getContext());
        divider.setBackgroundColor(0x66FB7299);
        column.addView(divider, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Math.max(1, dp(1))));

        listView = new RecyclerView(getContext());
        listView.setLayoutManager(new LinearLayoutManager(getContext()));
        listView.setClipToPadding(false);
        listView.setPadding(0, dp(4), 0, dp(8));
        adapter = new CommentAdapter();
        listView.setAdapter(adapter);
        column.addView(listView, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
    }

    private int dp(int v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v,
                getResources().getDisplayMetrics());
    }

    // ---------------------------------------------------------------- 外部接口（主线程）

    public boolean isOpen() {
        return open;
    }

    /** 打开面板并加载第 1 页。aid 必须 >0（由 PlayerActivity ensureAid 保证）。 */
    public void open(long videoAid) {
        generation++;
        pageToken++; // 使旧加载链的全部回调失效
        aid = videoAid;
        open = true;
        loading = false;
        rows.clear();
        expandedRoots.clear();
        addedRids.clear();
        rows.add(statusRow(getContext().getString(R.string.player_comments_loading),
                false, -1, 0));
        adapter.notifyDataSetChanged();
        setVisibility(VISIBLE);
        setAlpha(0f);
        animate().alpha(1f).setDuration(180).start();
        Log.i(TAG, "open: aid=" + aid);
        loadPage(1, generation);
    }

    /** 关闭面板（BACK）。清空数据释放内存。 */
    public void close() {
        if (!open) {
            return;
        }
        generation++;
        open = false;
        loading = false;
        setVisibility(GONE);
        clearFocus();
        rows.clear();
        expandedRoots.clear();
        adapter.notifyDataSetChanged();
        Log.i(TAG, "close");
    }

    /** Activity 销毁：停 Handler 回调。 */
    public void shutdown() {
        close();
        handler.removeCallbacksAndMessages(null);
    }

    // ---------------------------------------------------------------- 主评论加载

    private void loadPage(final int page, final int gen) {
        if (loading) {
            Log.w(TAG, "loadPage " + page + " skipped: a load is already in flight");
            return; // 加载中闸门：快速滚动/重复触发不产生并行加载链
        }
        loading = true;
        final int token = ++pageToken; // 页请求令牌：旧链回调按令牌丢弃
        if (page > 1) {
            rows.add(statusRow(getContext().getString(R.string.player_comments_loading),
                    false, -1, 0));
            adapter.notifyItemInserted(rows.size() - 1);
        }
        BiliClient.fetchComments(aid, page, new BiliClient.Callback<Models.CommentPage>() {
            @Override
            public void onSuccess(final Models.CommentPage p) {
                handler.post(new Runnable() {
                    @Override
                    public void run() {
                        if (gen != generation || token != pageToken) {
                            return; // 面板已关闭/重开，或已有新加载链：旧页回调丢弃
                        }
                        loading = false;
                        boolean empty = p == null || p.items == null || p.items.isEmpty();
                        removeTrailingStatus();
                        if (empty) {
                            if (page == 1) {
                                rows.add(statusRow(getContext().getString(
                                        R.string.player_comments_empty), false, -1, 0));
                            }
                            adapter.notifyDataSetChanged();
                            focusFirstRow();
                            return;
                        }
                        int added = 0;
                        int dup = 0;
                        for (CommentItem ci : p.items) {
                            if (ci != null && ci.messageText() != null) {
                                if (ci.rpid > 0 && !addedRids.add(ci.rpid)) {
                                    dup++; // 跨页/重试重复：去重跳过
                                    continue;
                                }
                                rows.add(commentRow(ci));
                                added++;
                            }
                        }
                        boolean hasMore = p.hasMore && page < MAX_PAGES;
                        adapter.notifyDataSetChanged();
                        if (hasMore) {
                            loadPage(page + 1, gen);
                        } else {
                            Log.i(TAG, "comments loaded: page=" + page + ", added=" + added
                                    + ", dup=" + dup + ", rows=" + rows.size()
                                    + ", total=" + p.total);
                            focusFirstRow();
                        }
                    }
                });
            }

            @Override
            public void onError(final String reason) {
                handler.post(new Runnable() {
                    @Override
                    public void run() {
                        if (gen != generation || token != pageToken) {
                            return; // 过期回调：已有新加载链或面板已关闭/重开
                        }
                        loading = false;
                        String msg = getContext().getString(
                                R.string.player_comments_load_failed,
                                reason == null || reason.isEmpty() ? "网络异常" : reason);
                        Log.w(TAG, "loadPage " + page + " failed: " + reason);
                        if (page == 1) {
                            rows.clear();
                        }
                        removeTrailingStatus();
                        rows.add(statusRow(msg, true, page, 0));
                        adapter.notifyDataSetChanged();
                    }
                });
            }
        });
    }

    private void retryPage(int page) {
        if (page <= 0 || loading) {
            return;
        }
        if (page == 1) {
            rows.clear();
            expandedRoots.clear();
            addedRids.clear();
        }
        removeTrailingStatus();
        rows.add(statusRow(getContext().getString(R.string.player_comments_loading),
                false, -1, 0));
        adapter.notifyDataSetChanged();
        loadPage(page, generation);
    }

    // ---------------------------------------------------------------- 楼中楼

    private void toggleReplies(CommentItem parent, int rowIndex) {
        if (parent == null || parent.rpid <= 0) {
            return;
        }
        if (expandedRoots.contains(parent.rpid)) {
            expandedRoots.remove(parent.rpid);
            removeRowsForOwner(parent.rpid);
            return;
        }
        expandedRoots.add(parent.rpid);
        Row placeholder = statusRow(getContext().getString(
                R.string.player_comments_reply_loading), false, -1, parent.rpid);
        int at = rowIndex + 1;
        if (at > rows.size()) {
            at = rows.size();
        }
        rows.add(at, placeholder);
        adapter.notifyItemInserted(at);
        fetchReplies(parent.rpid, placeholder, new ArrayList<CommentItem>(), 1, generation);
    }

    private void fetchReplies(final long root, final Row placeholder,
                              final List<CommentItem> acc, final int page, final int gen) {
        BiliClient.fetchCommentReplies(aid, root, page,
                new BiliClient.Callback<Models.CommentPage>() {
            @Override
            public void onSuccess(final Models.CommentPage p) {
                handler.post(new Runnable() {
                    @Override
                    public void run() {
                        if (gen != generation) {
                            return;
                        }
                        List<CommentItem> items = p == null ? null : p.items;
                        if (items == null || items.isEmpty()) {
                            if (page == 1 && acc.isEmpty()) {
                                // 第一页就空：占位行改为「暂无楼中楼」
                                int at = rows.indexOf(placeholder);
                                if (at >= 0) {
                                    placeholder.statusText = getContext().getString(
                                            R.string.player_comments_reply_empty);
                                    adapter.notifyItemChanged(at);
                                }
                                return;
                            }
                            insertReplies(placeholder, acc, root);
                            return;
                        }
                        acc.addAll(items);
                        if (p.hasMore && page < MAX_REPLY_PAGES) {
                            fetchReplies(root, placeholder, acc, page + 1, gen);
                        } else {
                            insertReplies(placeholder, acc, root);
                        }
                    }
                });
            }

            @Override
            public void onError(final String reason) {
                handler.post(new Runnable() {
                    @Override
                    public void run() {
                        if (gen != generation) {
                            return;
                        }
                        int at = rows.indexOf(placeholder);
                        if (at >= 0) {
                            placeholder.statusText = getContext().getString(
                                    R.string.player_comments_reply_failed,
                                    reason == null || reason.isEmpty() ? "网络异常" : reason);
                            placeholder.error = true;
                            adapter.notifyItemChanged(at);
                        }
                    }
                });
            }
        });
    }

    /** 拉取完成：移除占位行，插入子评论行（ownerRpid=root，收起时整体移除）。 */
    private void insertReplies(Row placeholder, List<CommentItem> acc, long root) {
        if (!expandedRoots.contains(root)) {
            // 加载期间用户已收起该楼中楼：丢弃在途回调，避免孤儿子评论追加
            Log.i(TAG, "replies dropped: root=" + root + " collapsed while loading");
            return;
        }
        int at = rows.indexOf(placeholder);
        if (at >= 0) {
            rows.remove(at);
            adapter.notifyItemRemoved(at);
        } else {
            at = rows.size();
        }
        HashSet<Long> seen = new HashSet<>();
        int inserted = 0;
        for (CommentItem ci : acc) {
            if (ci == null || ci.messageText() == null) {
                continue;
            }
            if (ci.rpid > 0 && !seen.add(ci.rpid)) {
                continue; // 分页重复：去重
            }
            Row r = replyRow(ci);
            r.ownerRpid = root;
            rows.add(at, r);
            at++;
            inserted++;
        }
        adapter.notifyDataSetChanged();
        Log.i(TAG, "replies inserted: root=" + root + ", count=" + inserted);
    }

    private void removeRowsForOwner(long rpid) {
        boolean changed = false;
        for (int i = rows.size() - 1; i >= 0; i--) {
            Row r = rows.get(i);
            if (r.ownerRpid == rpid && r.kind != KIND_COMMENT) {
                rows.remove(i);
                changed = true;
            }
        }
        if (changed) {
            adapter.notifyDataSetChanged();
        }
    }

    // ---------------------------------------------------------------- 行构造/工具

    private Row commentRow(CommentItem ci) {
        Row r = new Row();
        r.kind = KIND_COMMENT;
        r.comment = ci;
        return r;
    }

    private Row replyRow(CommentItem ci) {
        Row r = new Row();
        r.kind = KIND_REPLY;
        r.comment = ci;
        return r;
    }

    private Row statusRow(String text, boolean error, int retryPage, long ownerRpid) {
        Row r = new Row();
        r.kind = KIND_STATUS;
        r.statusText = text;
        r.error = error;
        r.retryPage = retryPage;
        r.ownerRpid = ownerRpid;
        return r;
    }

    private void removeTrailingStatus() {
        while (!rows.isEmpty() && rows.get(rows.size() - 1).kind == KIND_STATUS) {
            rows.remove(rows.size() - 1);
        }
    }

    private void focusFirstRow() {
        if (!open || listView.getFocusedChild() != null) {
            return;
        }
        post(new Runnable() {
            @Override
            public void run() {
                if (!open) {
                    return;
                }
                View first = listView.getChildAt(0);
                if (first != null) {
                    first.requestFocus();
                } else {
                    listView.requestFocus();
                }
            }
        });
    }

    private String uname(CommentItem ci) {
        return ci.member != null && ci.member.uname != null && !ci.member.uname.isEmpty()
                ? ci.member.uname
                : getContext().getString(R.string.player_comments_anonymous);
    }

    private String metaText(CommentItem ci) {
        StringBuilder sb = new StringBuilder();
        String t = formatTime(ci.ctime);
        if (!t.isEmpty()) {
            sb.append(t);
        }
        if (ci.like > 0) {
            if (sb.length() > 0) {
                sb.append(" · ");
            }
            sb.append(getContext().getString(R.string.player_comments_like, ci.like));
        }
        return sb.toString();
    }

    private static String formatTime(long ctime) {
        if (ctime <= 0) {
            return "";
        }
        long diff = System.currentTimeMillis() / 1000L - ctime;
        if (diff < 60) {
            return "刚刚";
        }
        if (diff < 3600) {
            return (diff / 60) + "分钟前";
        }
        if (diff < 86400) {
            return (diff / 3600) + "小时前";
        }
        if (diff < 86400L * 30) {
            return (diff / 86400) + "天前";
        }
        return new java.text.SimpleDateFormat("MM-dd", Locale.CHINA)
                .format(new java.util.Date(ctime * 1000L));
    }

    // ---------------------------------------------------------------- 适配器

    private final class CommentAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {

        @Override
        public int getItemViewType(int position) {
            return rows.get(position).kind;
        }

        @NonNull
        @Override
        public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            if (viewType == KIND_COMMENT) {
                LinearLayout ll = new LinearLayout(getContext());
                ll.setOrientation(LinearLayout.VERTICAL);
                ll.setFocusable(true);
                ll.setBackgroundResource(R.drawable.player_bg_comment_row);
                ll.setPadding(dp(12), dp(8), dp(12), dp(8));

                LinearLayout head = new LinearLayout(getContext());
                head.setOrientation(LinearLayout.HORIZONTAL);
                head.setGravity(Gravity.CENTER_VERTICAL);
                TextView author = new TextView(getContext());
                author.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
                author.setTextColor(0xFFFFFFFF);
                author.setTypeface(author.getTypeface(), Typeface.BOLD);
                author.setMaxLines(1);
                author.setEllipsize(TextUtils.TruncateAt.END);
                head.addView(author, new LinearLayout.LayoutParams(0,
                        LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
                TextView meta = new TextView(getContext());
                meta.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
                meta.setTextColor(0xB3FFFFFF);
                meta.setPadding(dp(8), 0, 0, 0);
                head.addView(meta, new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT));
                ll.addView(head, new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT));

                TextView body = new TextView(getContext());
                body.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
                body.setTextColor(0xE6FFFFFF);
                body.setPadding(0, dp(3), 0, 0);
                ll.addView(body, new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT));

                TextView repliesHint = new TextView(getContext());
                repliesHint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
                repliesHint.setTextColor(0x99FB7299);
                repliesHint.setPadding(0, dp(2), 0, 0);
                ll.addView(repliesHint, new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT));

                TagHolder holder = new TagHolder(ll);
                holder.author = author;
                holder.meta = meta;
                holder.body = body;
                holder.repliesHint = repliesHint;
                return holder;
            }
            if (viewType == KIND_REPLY) {
                LinearLayout ll = new LinearLayout(getContext());
                ll.setOrientation(LinearLayout.VERTICAL);
                ll.setFocusable(true);
                ll.setBackgroundResource(R.drawable.player_bg_comment_row);
                ll.setPadding(dp(36), dp(6), dp(12), dp(6));

                TextView head = new TextView(getContext());
                head.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
                head.setTextColor(0xB3FFFFFF);
                head.setMaxLines(1);
                head.setEllipsize(TextUtils.TruncateAt.END);
                ll.addView(head, new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT));

                TextView body = new TextView(getContext());
                body.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
                body.setTextColor(0xCCFFFFFF);
                body.setPadding(0, dp(2), 0, 0);
                ll.addView(body, new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT));

                TagHolder holder = new TagHolder(ll);
                holder.author = head;
                holder.body = body;
                return holder;
            }
            // KIND_STATUS
            LinearLayout ll = new LinearLayout(getContext());
            ll.setOrientation(LinearLayout.HORIZONTAL);
            ll.setGravity(Gravity.CENTER);
            ll.setPadding(dp(12), dp(10), dp(12), dp(10));
            TextView text = new TextView(getContext());
            text.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            text.setGravity(Gravity.CENTER);
            ll.addView(text, new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            Button retry = new Button(getContext());
            retry.setText(R.string.retry);
            retry.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            retry.setFocusable(true);
            retry.setVisibility(GONE);
            ll.addView(retry, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT));
            TagHolder holder = new TagHolder(ll);
            holder.body = text;
            holder.retry = retry;
            return holder;
        }

        @Override
        public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
            if (!(holder instanceof TagHolder)) {
                return;
            }
            TagHolder h = (TagHolder) holder;
            final Row row = rows.get(position);
            if (row.kind == KIND_COMMENT && row.comment != null) {
                final CommentItem ci = row.comment;
                h.author.setText(uname(ci));
                h.meta.setText(metaText(ci));
                h.body.setText(ci.messageText());
                boolean expandable = ci.rcount > 0;
                h.repliesHint.setVisibility(expandable ? VISIBLE : GONE);
                if (expandable) {
                    h.repliesHint.setText(expandedRoots.contains(ci.rpid)
                            ? "已展开 · OK 收起（" + ci.rcount + " 条）"
                            : "共 " + ci.rcount + " 条楼中楼 · OK 展开");
                }
                h.itemView.setFocusable(true);
                h.itemView.setOnClickListener(new OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        int pos = holder.getAdapterPosition();
                        if (pos >= 0 && pos < rows.size()) {
                            toggleReplies(rows.get(pos).comment, pos);
                        }
                    }
                });
            } else if (row.kind == KIND_REPLY && row.comment != null) {
                CommentItem ci = row.comment;
                h.author.setText("└ " + uname(ci)
                        + (metaText(ci).isEmpty() ? "" : " · " + metaText(ci)));
                h.body.setText(ci.messageText());
                h.itemView.setFocusable(true);
                h.itemView.setOnClickListener(null);
            } else if (row.kind == KIND_STATUS) {
                h.body.setText(row.statusText == null ? "" : row.statusText);
                h.body.setTextColor(row.error ? 0xFFFF6B6B : 0xB3FFFFFF);
                final int retryPage = row.retryPage;
                if (row.error && retryPage > 0) {
                    h.retry.setVisibility(VISIBLE);
                    h.retry.setOnClickListener(new OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            retryPage(retryPage);
                        }
                    });
                } else {
                    h.retry.setVisibility(GONE);
                    h.retry.setOnClickListener(null);
                }
                h.itemView.setFocusable(false);
            }
        }

        @Override
        public int getItemCount() {
            return rows.size();
        }
    }

    /** 简单标签持有者（避免 findViewById）。 */
    private static final class TagHolder extends RecyclerView.ViewHolder {
        TextView author;
        TextView body;
        TextView meta;
        TextView repliesHint;
        Button retry;

        TagHolder(@NonNull View itemView) {
            super(itemView);
        }
    }
}