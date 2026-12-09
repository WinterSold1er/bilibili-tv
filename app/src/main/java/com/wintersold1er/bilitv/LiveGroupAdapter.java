package com.wintersold1er.bilitv;

import android.content.Context;
import android.graphics.Typeface;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.List;

/**
 * fix-live-follow-hist L-2：直播广场左侧分区组 rail 适配器（官方 mGroupRv）。
 *
 * <p>焦点语义与在追页左竖 tab 一致（官方 rv_left 独立焦点组）：焦点即选中，
 * D-pad 移动落焦触发 {@link OnFocusChangeListener}；触摸模式点击不获焦不切换
 * （B-2 同类根因）→ 同时挂 {@link View.OnClickListener}：点击 requestFocus()
 * + 切换（X-1/B-2 统一修复）。</p>
 */
public class LiveGroupAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {

    /** 分区组选中回调（主线程）。 */
    public interface OnGroupSelect {
        void onGroupSelect(LiveAreaClient.Group group, int index);
    }

    private final List<LiveAreaClient.Group> groups = new ArrayList<>();
    private final OnGroupSelect listener;
    private final int itemGap;
    private int selected = 0;

    public LiveGroupAdapter(Context context, OnGroupSelect listener) {
        this.listener = listener;
        this.itemGap = context.getResources()
                .getDimensionPixelSize(R.dimen.follow_tab_gap);
    }

    /** 整体替换分区组列表（调用方已前置「全部推荐」）。 */
    public void setGroups(List<LiveAreaClient.Group> list) {
        groups.clear();
        if (list != null) {
            groups.addAll(list);
        }
        selected = 0;
        notifyDataSetChanged();
    }

    @Override
    public int getItemCount() {
        return groups.size();
    }

    static class Holder extends RecyclerView.ViewHolder {
        final View root;
        final TextView name;
        final View indicator;

        Holder(@NonNull View v) {
            super(v);
            root = v;
            name = v.findViewById(R.id.tv_group_name);
            indicator = v.findViewById(R.id.tv_group_indicator);
        }
    }

    @NonNull
    @Override
    public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View v = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_live_group, parent, false);
        return new Holder(v);
    }

    @Override
    public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
        final LiveAreaClient.Group group = groups.get(position);
        final int index = position;
        Holder h = (Holder) holder;
        h.name.setText(group.name == null ? "" : group.name);
        boolean isSel = index == selected;
        h.root.setSelected(isSel);
        // P1-4 官方 bl/bp1.smali bind 同款选中视觉：选中 = 文字 black+bold +
        // 指示条 VISIBLE（选中底由 root 的 bg_group_selected selector 呈现）；
        // 非选中 = grey_70 normal + 指示条 INVISIBLE。官方 item 无焦点描边。
        h.name.setTextColor(androidx.core.content.ContextCompat.getColor(
                h.name.getContext(), isSel ? android.R.color.black : R.color.grey_70));
        h.name.setTypeface(Typeface.DEFAULT, isSel ? Typeface.BOLD : Typeface.NORMAL);
        h.indicator.setVisibility(isSel ? View.VISIBLE : View.INVISIBLE);

        // item 间距：首项无 topMargin，其余 itemGap（与在追页 tab pitch 同款）。
        ViewGroup.LayoutParams lp = h.root.getLayoutParams();
        if (lp instanceof RecyclerView.LayoutParams) {
            ((RecyclerView.LayoutParams) lp).topMargin = index > 0 ? itemGap : 0;
            h.root.setLayoutParams(lp);
        }

        // 焦点即选中（D-pad 语义）：P1-4 焦点移挂 tv_group_name——marquee 仅在
        // TextView 自身获焦时原生触发（官方靠 MarqueeTextView.isFocused() override
        // 模拟父组焦点；我方不新增自定义 View 类）；root 改不可聚焦容器。
        h.name.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override
            public void onFocusChange(View v, boolean hasFocus) {
                if (hasFocus) {
                    select(index);
                }
            }
        });
        // X-1/B-2：触摸模式点击死区（指示条/gap）不获焦 → 显式落焦文字 + 切换。
        h.root.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (!h.name.hasFocus()) {
                    h.name.requestFocus();
                }
                select(index);
            }
        });
    }

    private void select(int index) {
        if (index == selected || index < 0 || index >= groups.size()) {
            return;
        }
        selected = index;
        notifyDataSetChanged();
        if (listener != null) {
            listener.onGroupSelect(groups.get(index), index);
        }
    }
}