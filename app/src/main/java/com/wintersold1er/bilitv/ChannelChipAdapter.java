package com.wintersold1er.bilitv;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

/**
 * pgcstruct-p1：频道页左列 chips 适配器（官方 mGroupRv chip 复刻；垂直口径 dump
 * 页面内实测 chip 48px 高/pitch 59，横向口径资源 tvName 178.67px 宽——reviewer-31
 * B1 r19 口径统一，见 item_channel_chip.xml/dimens.xml 注释）。
 *
 * <p>官方频道列表由服务端 CategoryManager（region.json）下发，无可用拉取 API；
 * chips 数据 = off_tab_pd dump 实证的 11 个频道名（UI 静态数据，同 HomeTabs.DEFAULT_TITLES 惯例）。</p>
 *
 * <p>焦点/选中态：焦点即选中（replica 统一约定），官方频道切换无对应内容 API →
 * 选中仅更新视觉（bg_card_focus 白描边 + grey_70 文字，焦点不切白——官方无焦点
 * 切白证据，item_channel_chip.xml 注释），右侧列表不过滤（记录于对照表）。</p>
 */
public class ChannelChipAdapter extends RecyclerView.Adapter<ChannelChipAdapter.Holder> {

    /** chip 选中回调（position + 频道名）。 */
    public interface OnChipSelectListener {
        void onChipSelected(int position, String name);
    }

    private final String[] chips;
    private final OnChipSelectListener listener;
    private int selected = 0;

    public ChannelChipAdapter(String[] chips, OnChipSelectListener listener) {
        this.chips = chips;
        this.listener = listener;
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
        holder.name.setText(chips[pos]);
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
        if (position == selected) {
            return;
        }
        int old = selected;
        selected = position;
        notifyItemChanged(old);
        notifyItemChanged(selected);
        if (listener != null && selected < chips.length) {
            listener.onChipSelected(selected, chips[selected]);
        }
    }

    @Override
    public int getItemCount() {
        return chips == null ? 0 : chips.length;
    }
}
