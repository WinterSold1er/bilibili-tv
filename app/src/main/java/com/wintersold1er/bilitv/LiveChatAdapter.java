package com.wintersold1er.bilitv;

import android.os.Handler;
import android.os.Looper;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.List;

/**
 * impl-live-chat-column：直播页右侧聊天列消息适配器（audit-from-baseline P2）。
 *
 * <p>官方形态对照：直播页右侧聊天列（layout_live_decoration_widget 0x7f0c0191 的 chatList）
 * 官方实现是 RecyclerView（LiveChatList extends RecyclerView），item 为单 TextView
 * （0x7f0c0366 tvDMName，8.53sp grey_white，「uname ：content」）。本适配器复刻该形态：
 * 消息项 = item_live_chat_message.xml 单 TextView，文案「用户：内容」，用户名用弹幕色
 * （info[0][3]）着色、正文 white_text——着色口径与既有 {@link LiveDanmakuOverlay} 一致
 * （官方 item 为纯 grey_white，此处沿用本 app 既有聊天列表着色约定，见 REPORT 分工说明）。
 *
 * <p>性能（任务要求 4）：
 * <ul>
 *   <li>条数上限 {@link #MAX_ITEMS}=50，超出移除最旧，防无限增长；</li>
 *   <li>合并刷新：{@link #addMessage} 仅入 pending 缓冲，经 {@link #COALESCE_MS}
 *       时间窗合并成批 {@link #submitBatch}，批内用 notifyItemRangeInserted/Removed
 *       增量通知（非每条 notifyDataSetChanged，杜绝逐项抖动）；</li>
 *   <li>自动滚底由 RecyclerView stackFromEnd + scrollToPosition 承担，纯程序化、不抢焦点
 *       （聊天列全链路 focusable=false，焦点仍由 DPAD 控制，任务要求 3）。</li>
 * </ul>
 *
 * <p>线程：{@code onDanmakuEx} 已由 {@link LiveDanmakuClient} 投递到主线程；addMessage
 * 仍做主线程守卫（非主线程自动转投），与 {@link LiveDanmakuOverlay#addDanmaku} 同约定。
 * Activity 销毁/切房间经 {@link #clear()} 移除待执行 flush 任务并清空数据，无泄漏。
 */
public class LiveChatAdapter extends RecyclerView.Adapter<LiveChatAdapter.ChatViewHolder> {

    /** 最大保留条数（任务要求 4：防无限增长）。 */
    public static final int MAX_ITEMS = 50;
    /** 合并刷新时间窗（ms）：窗口内到达的消息成批提交，减少 UI 刷新次数。 */
    private static final long COALESCE_MS = 100L;
    /** 单条消息最大长度（与 LiveDanmakuOverlay.MAX_TEXT_LEN 同口径，防超长刷屏）。 */
    private static final int MAX_TEXT_LEN = 60;

    /** 一条聊天消息（text=弹幕 info[1]，user=info[2][1]，color=info[0][3]）。 */
    static final class ChatMsg {
        final String text;
        final String user;
        final int color;

        ChatMsg(String text, String user, int color) {
            this.text = text;
            this.user = user;
            this.color = color;
        }
    }

    /** 消息项 ViewHolder：单 TextView（item_live_chat_message.xml，官方 0x7f0c0366 等价）。 */
    static final class ChatViewHolder extends RecyclerView.ViewHolder {
        final TextView tvMessage;

        ChatViewHolder(View itemView) {
            super(itemView);
            tvMessage = (TextView) itemView;
        }
    }

    private final List<ChatMsg> items = new ArrayList<>();
    private final List<ChatMsg> pending = new ArrayList<>();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private boolean flushScheduled;
    /** 关联的 RecyclerView（attach 注入）：flush 后 scrollToPosition 滚底用。 */
    private RecyclerView recyclerView;

    /** 注入 RecyclerView（PlayerActivity 接线时调用一次）。 */
    public void attach(RecyclerView rv) {
        this.recyclerView = rv;
    }

    /**
     * 追加一条消息（非主线程调用自动转投主线程）。空文本丢弃；超长按 MAX_TEXT_LEN 截断。
     *
     * @param text  弹幕文本（info[1]）
     * @param user  用户名（info[2][1]）
     * @param color 弹幕颜色（十进制 RGB，info[0][3]），用于用户名着色
     */
    public void addMessage(final String text, final String user, final int color) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post(() -> addMessage(text, user, color));
            return;
        }
        if (text == null || text.isEmpty()) {
            return;
        }
        String shown = text.length() > MAX_TEXT_LEN ? text.substring(0, MAX_TEXT_LEN) + "…" : text;
        pending.add(new ChatMsg(shown, user, color));
        if (!flushScheduled) {
            flushScheduled = true;
            mainHandler.postDelayed(flushRunnable, COALESCE_MS);
        }
    }

    private final Runnable flushRunnable = new Runnable() {
        @Override
        public void run() {
            flushScheduled = false;
            if (pending.isEmpty()) {
                return;
            }
            List<ChatMsg> batch = new ArrayList<>(pending);
            pending.clear();
            submitBatch(batch);
            scrollToBottom();
        }
    };

    /**
     * 成批提交：先移除超限最旧（头部），再尾部插入新消息，均用增量通知
     * （notifyItemRangeRemoved/Inserted），避免 notifyDataSetChanged 全量重绑抖动。
     * 位置簿记：移除 R 个头部项后，新 batch 落在移除后坐标系的 items.size() 起。
     */
    private void submitBatch(List<ChatMsg> batch) {
        if (batch.isEmpty()) {
            return;
        }
        // 极热房间单窗口爆发：一批超上限时只保留最新 MAX_ITEMS 条——同时保证下方
        // removed = size + batch - MAX 恒 ≤ size（subList(0, removed) 不越界）。
        if (batch.size() > MAX_ITEMS) {
            batch = batch.subList(batch.size() - MAX_ITEMS, batch.size());
        }
        int removed = Math.max(0, items.size() + batch.size() - MAX_ITEMS);
        if (removed > 0) {
            items.subList(0, removed).clear();
            notifyItemRangeRemoved(0, removed);
        }
        int insertStart = items.size();
        items.addAll(batch);
        notifyItemRangeInserted(insertStart, batch.size());
    }

    /** 滚到底（stackFromEnd 已锚定底端，此处双保险；纯程序化不涉焦点）。 */
    private void scrollToBottom() {
        if (recyclerView != null && !items.isEmpty()) {
            recyclerView.scrollToPosition(items.size() - 1);
        }
    }

    /** 清空（切房间/退出/转 VOD）：移除待执行 flush + 清数据，防旧内容残留与泄漏。 */
    public void clear() {
        mainHandler.removeCallbacks(flushRunnable);
        flushScheduled = false;
        pending.clear();
        if (!items.isEmpty()) {
            items.clear();
            notifyDataSetChanged();
        }
    }

    @NonNull
    @Override
    public ChatViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View v = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_live_chat_message, parent, false);
        return new ChatViewHolder(v);
    }

    @Override
    public void onBindViewHolder(@NonNull ChatViewHolder holder, int position) {
        ChatMsg m = items.get(position);
        String shownUser = (m.user == null || m.user.isEmpty()) ? "游客" : m.user;
        SpannableStringBuilder sb = new SpannableStringBuilder();
        int userStart = sb.length();
        sb.append(shownUser).append("：").append(m.text);
        sb.setSpan(new ForegroundColorSpan(m.color == 0 ? 0xFFFFFFFF : m.color),
                userStart, userStart + shownUser.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        holder.tvMessage.setText(sb);
    }

    @Override
    public int getItemCount() {
        return items.size();
    }
}