package com.wintersold1er.bilitv;

import android.text.TextUtils;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.bumptech.glide.Glide;
import com.bumptech.glide.load.resource.bitmap.RoundedCorners;

import java.util.List;

/**
 * 直播广场直播卡适配器（item_live_card.xml，P1-1 横排行卡）。
 *
 * <p>与 {@link LiveAdapter}（首页/通用直播卡，死代码但保持可编译——其 Holder 引用
 * 的 cover_frame/iv_cover/tv_title/tv_uname/tv_online 五个 id 在本布局全部保留）
 * 的差异 = 官方 LiveSquare 行卡形态 + 角标：P1-1 起卡片为官方 0x7f0c01e4 横排
 * 行卡（左 cover 96.71x54.4dp + 右文本列 126.93dp：标题 2 行 9.95sp + 状态行；
 * 人气 pill 封面左下）；封面左上「LIVE」角标（pink 底，live_status=1 时显示）
 * + 右上分区角标（parent_name，接口返回时显示）。焦点白描边（bg_card_focus）+
 * 封面瞬时 1.05（applyFocusScale）+ CENTER 激活与 LiveAdapter 同契约。</p>
 */
public class LiveSquareAdapter extends FeedAdapter<LiveRoom> {

    private final FeedPage.ItemCallback<LiveRoom> callback;

    public LiveSquareAdapter(FeedPage.ItemCallback<LiveRoom> callback) {
        this.callback = callback;
    }

    /**
     * fix-live-group-cascade（verify-v32 测5 page=2 路径实测崩溃修复）：追加感知
     * 的列表回灌。FeedPage 分页追加（page≥2）时新列表 = 旧列表前缀逐项引用相同 +
     * 更长尾部——此时仅 {@code notifyItemRangeInserted} 插入新尾部，**不重绑既有
     * holder**：持焦卡片 View 不被 scrap，框架焦点恢复（removeViewInternal →
     * rootViewRequestFocus）不被触发。原 {@code notifyDataSetChanged} 全量重绑会
     * scrap 持焦卡 → 焦点恢复落到左侧 rail → LiveGroupAdapter 级联 select →
     * reload → 卡片列表处于布局中途再 notifyDataSetChanged →
     * IllegalStateException（Cannot call this method while RecyclerView is
     * computing a layout or scrolling，emulator-5558 实测 FATAL）。
     *
     * <p>非追加形态（整页替换/分组重载/清空：前缀引用不一致或长度不增）退回
     * {@link FeedAdapter#setItems(List)} 原全量替换语义；重载路径的 reentrant
     * notify 窗口由 LiveSquareActivity#onGroupSelected 的 post 延迟消除。</p>
     */
    @Override
    public void setItems(List<LiveRoom> list) {
        final int oldCount = getItemCount();
        final int newCount = list == null ? 0 : list.size();
        if (list != null && newCount > oldCount && prefixMatchesRef(list, oldCount)) {
            // 追加：既有 items 与新列表前缀逐项同引用，直接续接尾部。
            items.addAll(list.subList(oldCount, newCount));
            notifyItemRangeInserted(oldCount, newCount - oldCount);
            return;
        }
        super.setItems(list);
    }

    /** 前缀引用一致性：前 n 项与当前 items 逐项 ==（LiveRoom 按页解析，无共享可变对象）。 */
    private boolean prefixMatchesRef(List<LiveRoom> list, int n) {
        if (items.size() != n) {
            return false;
        }
        for (int i = 0; i < n; i++) {
            if (items.get(i) != list.get(i)) {
                return false;
            }
        }
        return true;
    }

    static class Holder extends RecyclerView.ViewHolder {
        final View root;
        final View coverFrame;
        final ImageView cover;
        final TextView title;
        final TextView uname;
        final TextView online;
        final TextView liveBadge;
        final TextView areaBadge;

        Holder(@NonNull View v) {
            super(v);
            root = v;
            coverFrame = v.findViewById(R.id.cover_frame);
            cover = v.findViewById(R.id.iv_cover);
            title = v.findViewById(R.id.tv_title);
            uname = v.findViewById(R.id.tv_uname);
            online = v.findViewById(R.id.tv_online);
            liveBadge = v.findViewById(R.id.tv_live_badge);
            areaBadge = v.findViewById(R.id.tv_area_badge);
        }
    }

    @NonNull
    @Override
    public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View v = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_live_card, parent, false);
        // P1-1：行卡固定 230.04x60.8dp + 行距 2.13dp（官方 345x91.2px + 3.2px 行距，
        // pitch 94.4px）；宽高以布局参数为准，避免 RecyclerView 测量差异（HomeRowAdapter
        // 同模式）。单列纵排下卡片左对齐，focus 描边贴合卡缘（官方 wrap_content 同口径）。
        v.setLayoutParams(new RecyclerView.LayoutParams(
                v.getResources().getDimensionPixelSize(R.dimen.live_card_w),
                v.getResources().getDimensionPixelSize(R.dimen.live_card_h)));
        ((RecyclerView.LayoutParams) v.getLayoutParams()).bottomMargin =
                v.getResources().getDimensionPixelSize(R.dimen.live_card_gap);
        return new Holder(v);
    }

    @Override
    public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
        final LiveRoom room = itemAt(position);
        Holder h = (Holder) holder;
        final View itemView = h.root;
        h.title.setText(room.title == null ? "" : room.title);
        h.uname.setText(room.uname == null ? "" : room.uname);

        // L-5：LIVE 角标——live_status 缺失视为直播中（与 LiveAdapter 在线判定同口径）。
        boolean live = room.live_status == null || room.live_status == 1;
        if (live) {
            // P2-3：人气 pill（封面左下）——官方 0x7f0c01e4 tvLeftBottomLabelText
            // 纯人气数（如 2.3w）无「在线」前缀；#eeeeee = 我方 white_text。
            h.online.setText(LiveAdapter.fmtOnline(room.online));
            h.online.setTextColor(androidx.core.content.ContextCompat.getColor(
                    itemView.getContext(), R.color.white_text));
        } else {
            h.online.setText(R.string.live_offline);
            h.online.setTextColor(androidx.core.content.ContextCompat.getColor(
                    itemView.getContext(), R.color.grey_50));
        }
        h.liveBadge.setVisibility(live ? View.VISIBLE : View.GONE);

        // L-5：分区角标——parent_name 优先（一级分区），缺失退二级分区名。
        String area = !TextUtils.isEmpty(room.parent_name) ? room.parent_name
                : (!TextUtils.isEmpty(room.area_v2_name) ? room.area_v2_name
                : room.area_name);
        if (!TextUtils.isEmpty(area)) {
            h.areaBadge.setText(area);
            h.areaBadge.setVisibility(View.VISIBLE);
        } else {
            h.areaBadge.setVisibility(View.GONE);
        }

        String url = room.cover == null ? "" : room.cover.replace("http://", "https://");
        int radius = itemView.getResources().getDimensionPixelSize(R.dimen.cover_radius);
        Glide.with(itemView).load(TextUtils.isEmpty(url) ? null : url)
                .placeholder(android.R.color.transparent)
                .transform(new RoundedCorners(radius))
                .into(h.cover);

        VideoGridAdapter.applyFocusScale(itemView, h.coverFrame);
        itemView.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (callback != null) {
                    callback.onActivate(room);
                }
            }
        });
    }
}