package com.wintersold1er.bilitv;

import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.List;

/**
 * FeedPage 专用适配器基类：页面持有数据列表并整体回灌（setItems），
 * 子类只负责 ViewHolder 绑定与焦点视觉。
 */
public abstract class FeedAdapter<T> extends RecyclerView.Adapter<RecyclerView.ViewHolder> {

    protected final List<T> items = new ArrayList<>();

    /** 整体替换列表数据（FeedPage 在每页加载完成后调用）。 */
    public void setItems(List<T> list) {
        items.clear();
        if (list != null) {
            items.addAll(list);
        }
        notifyDataSetChanged();
    }

    /**
     * 分页追加：仅插入新尾部（notifyItemRangeInserted），不重绑已有项，
     * 保持当前焦点与滚动位置（官方分页追加只增尾部，不整表刷新）。
     */
    public void addItems(List<T> list) {
        if (list == null || list.isEmpty()) {
            return;
        }
        int start = items.size();
        items.addAll(list);
        notifyItemRangeInserted(start, list.size());
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    protected T itemAt(int position) {
        return items.get(position);
    }
}
