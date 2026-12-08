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
 * 复审⑧ 搜索页「猜你想搜/热门搜索」列适配器（官方 off_search.xml hot_words_view）。
 * 两类行：HEADER（列头，不可聚焦）与 ITEM（词条，可聚焦可点；hint 类 ITEM 置
 * focusable=false 作纯提示，避免 CENTER 空动作）。词条点击回调上层填入搜索框并搜索。
 */
public class SuggestAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {

    public static final int TYPE_HEADER = 0;
    public static final int TYPE_ITEM = 1;

    /** 行数据：type + 文案 + 是否可聚焦（hint 行 false）。 */
    public static class Row {
        public final int type;
        public final String text;
        public final boolean focusable;

        public Row(int type, String text, boolean focusable) {
            this.type = type;
            this.text = text;
            this.focusable = focusable;
        }

        public static Row header(String text) {
            return new Row(TYPE_HEADER, text, false);
        }

        public static Row item(String text) {
            return new Row(TYPE_ITEM, text, true);
        }

        public static Row hint(String text) {
            return new Row(TYPE_ITEM, text, false);
        }
    }

    /** 词条点击（CENTER/OK）回调。 */
    public interface OnSuggestClickListener {
        void onSuggestClick(String word);
    }

    private final List<Row> rows = new ArrayList<>();
    private OnSuggestClickListener clickListener;

    public void setOnSuggestClickListener(OnSuggestClickListener l) {
        this.clickListener = l;
    }

    /** 全量替换行集（保持引用稳定，配合 notifyDataSetChanged）。 */
    public void setRows(List<Row> newRows) {
        rows.clear();
        if (newRows != null) {
            rows.addAll(newRows);
        }
        notifyDataSetChanged();
    }

    @Override
    public int getItemViewType(int position) {
        return rows.get(position).type;
    }

    @Override
    public int getItemCount() {
        return rows.size();
    }

    @NonNull
    @Override
    public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        LayoutInflater inflater = LayoutInflater.from(parent.getContext());
        if (viewType == TYPE_HEADER) {
            return new HeaderHolder(inflater.inflate(R.layout.item_search_suggest_header, parent, false));
        }
        return new ItemHolder(inflater.inflate(R.layout.item_search_suggest, parent, false));
    }

    @Override
    public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
        final Row row = rows.get(position);
        if (holder instanceof HeaderHolder) {
            ((HeaderHolder) holder).title.setText(row.text);
        } else if (holder instanceof ItemHolder) {
            final ItemHolder h = (ItemHolder) holder;
            h.text.setText(row.text);
            h.itemView.setFocusable(row.focusable);
            h.itemView.setFocusableInTouchMode(row.focusable);
            h.itemView.setOnClickListener(row.focusable && clickListener != null
                    ? new View.OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            clickListener.onSuggestClick(row.text);
                        }
                    }
                    : null);
        }
    }

    static class HeaderHolder extends RecyclerView.ViewHolder {
        final TextView title;

        HeaderHolder(@NonNull View v) {
            super(v);
            title = v.findViewById(R.id.suggest_header_text);
        }
    }

    static class ItemHolder extends RecyclerView.ViewHolder {
        final TextView text;

        ItemHolder(@NonNull View v) {
            super(v);
            text = v.findViewById(R.id.suggest_text);
        }
    }
}