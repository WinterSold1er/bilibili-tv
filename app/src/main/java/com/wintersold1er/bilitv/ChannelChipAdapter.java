package com.wintersold1er.bilitv;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.List;

/**
 * pgcstruct-p1：频道页左列 chips 适配器（官方 mGroupRv chip 复刻；垂直口径 dump
 * 页面内实测 chip 48px 高/pitch 59，横向口径资源 tvName 178.67px 宽——reviewer-31
 * B1 r19 口径统一，见 item_channel_chip.xml/dimens.xml 注释）。
 *
 * <p>数据源：官方 GET /x/tv/channel/v2/list（UGCSquareApiService.getUGCSquareGroups，
 * 字段 channel_list[].id/title）。由 {@link ChannelPage} 拉取后经 {@link #setItems}
 * 注入：官方 dump 可见的前 11 项与接口前 11 项一致（搞笑 242/游戏 241/…/美妆穿搭 235），
 * 其余频道经 chips 列滚动可达（官方 mGroupRv 同为 RecyclerView 可滚动）。</p>
 *
 * <p>焦点/选中态：焦点即选中（replica 统一约定），官方频道切换内容按服务端分组 id
 * 拉取（/x/tv/channel/v2/content，由 {@link ChannelPage} 在回调中加载）；选中仅更新
 * 视觉（bg_card_focus 白描边 + grey_70 文字，焦点不切白——官方无焦点切白证据，
 * item_channel_chip.xml 注释）。</p>
 */
public class ChannelChipAdapter extends RecyclerView.Adapter<ChannelChipAdapter.Holder> {

    /** chip 选中回调（position + 分组对象）。 */
    public interface OnChipSelectListener {
        void onChipSelected(int position, BiliClient.ChannelGroup group);
    }

    private final List<BiliClient.ChannelGroup> chips = new ArrayList<>();
    private final OnChipSelectListener listener;
    private int selected = -1;

    public ChannelChipAdapter(OnChipSelectListener listener) {
        this.listener = listener;
    }

    /** 整体替换频道列表（null 视为空列表；选中态复位，由页面 setSelected 指定目标项）。 */
    public void setItems(List<BiliClient.ChannelGroup> list) {
        chips.clear();
        if (list != null) {
            chips.addAll(list);
        }
        selected = -1;
        notifyDataSetChanged();
    }

    /** 仅更新选中态（不触发回调；页面程序化指定初始/目标频道时使用）。 */
    public void setSelected(int position) {
        if (position < -1 || position >= chips.size() || position == selected) {
            return;
        }
        int old = selected;
        selected = position;
        if (old >= 0 && old < chips.size()) {
            notifyItemChanged(old);
        }
        if (selected >= 0) {
            notifyItemChanged(selected);
        }
    }

    static class Holder extends RecyclerView.ViewHolder {
        final TextView name;
        /** G-13 选中态胶囊 indicator（官方 0x7f080416；默认 invisible）。 */
        final View indicator;

        Holder(@NonNull View v) {
            super(v);
            name = v.findViewById(R.id.tv_chip_name);
            indicator = v.findViewById(R.id.chip_indicator);
        }
    }

    @NonNull
    @Override
    public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View v = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_channel_chip, parent, false);
        RecyclerView.LayoutParams lp = new RecyclerView.LayoutParams(
                // reviewer-30 面板 7：chip 总宽 = tvName 178.67 + indicator marginStart
                // 10.67 + indicator 4.27 = 193.61px→129.07dp（channel_chip_item_w）。
                parent.getResources().getDimensionPixelSize(R.dimen.channel_chip_item_w),
                parent.getResources().getDimensionPixelSize(R.dimen.channel_chip_h));
        v.setLayoutParams(lp);
        return new Holder(v);
    }

    @Override
    public void onBindViewHolder(@NonNull Holder holder, int position) {
        final int pos = position;
        final BiliClient.ChannelGroup item = chips.get(pos);
        holder.name.setText(item == null || item.title == null ? "" : item.title);
        holder.itemView.setSelected(pos == selected);
        // G-13 选中态 = 官方胶囊 indicator（药丸，资源证据 0x7f080416）；焦点即选中约定不变。
        holder.indicator.setVisibility(pos == selected ? View.VISIBLE : View.INVISIBLE);
        // 焦点即选中
        holder.itemView.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override
            public void onFocusChange(View v, boolean hasFocus) {
                if (hasFocus) {
                    select(pos);
                }
            }
        });
        holder.itemView.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                select(pos);
            }
        });
    }

    private void select(int position) {
        if (position < 0 || position >= chips.size() || position == selected) {
            return;
        }
        int old = selected;
        selected = position;
        if (old >= 0 && old < chips.size()) {
            notifyItemChanged(old);
        }
        notifyItemChanged(selected);
        if (listener != null) {
            listener.onChipSelected(selected, chips.get(selected));
        }
    }

    @Override
    public int getItemCount() {
        return chips.size();
    }
}
