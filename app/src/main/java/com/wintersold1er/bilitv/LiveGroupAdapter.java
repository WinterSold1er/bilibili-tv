package com.wintersold1er.bilitv;

import android.content.Context;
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

        Holder(@NonNull View v) {
            super(v);
            root = v;
            name = v.findViewById(R.id.tv_group_name);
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
        h.root.setSelected(index == selected);

        // item 间距：首项无 topMargin，其余 itemGap（与在追页 tab pitch 同款）。
        ViewGroup.LayoutParams lp = h.root.getLayoutParams();
        if (lp instanceof RecyclerView.LayoutParams) {
            ((RecyclerView.LayoutParams) lp).topMargin = index > 0 ? itemGap : 0;
            h.root.setLayoutParams(lp);
        }

        // 焦点即选中（D-pad 语义，官方 rv_left 独立焦点组同款）。
        h.root.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override
            public void onFocusChange(View v, boolean hasFocus) {
                if (hasFocus) {
                    select(index);
                }
            }
        });
        // X-1/B-2：触摸模式点击不获焦 → 显式 requestFocus + 切换。
        h.root.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (!v.hasFocus()) {
                    v.requestFocus();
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