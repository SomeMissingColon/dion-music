package com.eddyizm.tempus.util;

import android.content.Context;
import android.graphics.Rect;
import android.view.View;
import android.view.ViewGroup;

import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

/** When a list is laid out as a grid, size each tile to fill its column (instead of the fixed horizontal-row tile size). */
public final class GridTileSize {
    private GridTileSize() {}

    /** @return the tile edge in px for a grid parent, or {@code fallbackPx} when the parent is not a grid. */
    public static int forParent(ViewGroup parent, int fallbackPx, int itemEndPaddingPx) {
        if (!(parent instanceof RecyclerView)) return fallbackPx;
        RecyclerView.LayoutManager lm = ((RecyclerView) parent).getLayoutManager();
        if (!(lm instanceof GridLayoutManager)) return fallbackPx;
        GridLayoutManager grid = (GridLayoutManager) lm;
        if (grid.getOrientation() != RecyclerView.VERTICAL) return fallbackPx;
        int width = parent.getWidth() > 0 ? parent.getWidth()
                : parent.getResources().getDisplayMetrics().widthPixels;
        int available = width - parent.getPaddingLeft() - parent.getPaddingRight();
        return Math.max(fallbackPx / 3, available / grid.getSpanCount() - itemEndPaddingPx);
    }

    /** Vertical gap between grid rows, in dp. */
    public static RecyclerView.ItemDecoration rowGap(Context context, int dp) {
        final int px = Math.round(dp * context.getResources().getDisplayMetrics().density);
        return new RecyclerView.ItemDecoration() {
            @Override
            public void getItemOffsets(Rect outRect, View view, RecyclerView parent, RecyclerView.State state) {
                outRect.bottom = px;
            }
        };
    }
}
