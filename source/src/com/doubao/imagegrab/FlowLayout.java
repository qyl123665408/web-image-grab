package com.doubao.imagegrab;

import android.content.Context;
import android.util.AttributeSet;
import android.view.View;
import android.view.ViewGroup;

/** 支持自动换行的横向流式布局（v1.6.0：窄屏工具按钮自动折行）。 */
public class FlowLayout extends ViewGroup {

    private int horizontalSpacing = 0;
    private int verticalSpacing = 0;

    public FlowLayout(Context context) {
        super(context);
    }

    public FlowLayout(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    public FlowLayout(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
    }

    public void setSpacing(int horizontal, int vertical) {
        horizontalSpacing = Math.max(0, horizontal);
        verticalSpacing = Math.max(0, vertical);
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int widthMode = MeasureSpec.getMode(widthMeasureSpec);
        int widthSize = MeasureSpec.getSize(widthMeasureSpec);
        int maxRowWidth = widthMode == MeasureSpec.UNSPECIFIED
                ? Integer.MAX_VALUE
                : Math.max(0, widthSize - getPaddingLeft() - getPaddingRight());

        int rowWidth = 0;
        int rowHeight = 0;
        int totalHeight = 0;
        int widestRow = 0;
        int count = getChildCount();
        for (int i = 0; i < count; i++) {
            View child = getChildAt(i);
            if (child.getVisibility() == GONE) continue;
            measureChildWithMargins(child, widthMeasureSpec, 0, heightMeasureSpec, 0);
            MarginLayoutParams lp = (MarginLayoutParams) child.getLayoutParams();
            int cw = child.getMeasuredWidth() + lp.leftMargin + lp.rightMargin;
            int ch = child.getMeasuredHeight() + lp.topMargin + lp.bottomMargin;
            if (rowWidth > 0 && rowWidth + horizontalSpacing + cw > maxRowWidth) {
                widestRow = Math.max(widestRow, rowWidth);
                totalHeight += rowHeight + verticalSpacing;
                rowWidth = 0;
                rowHeight = 0;
            }
            if (rowWidth > 0) rowWidth += horizontalSpacing;
            rowWidth += cw;
            rowHeight = Math.max(rowHeight, ch);
        }
        widestRow = Math.max(widestRow, rowWidth);
        totalHeight += rowHeight;

        int desiredWidth = widestRow + getPaddingLeft() + getPaddingRight();
        int desiredHeight = totalHeight + getPaddingTop() + getPaddingBottom();
        int measuredWidth = widthMode == MeasureSpec.UNSPECIFIED
                ? desiredWidth
                : (widthMode == MeasureSpec.AT_MOST ? Math.min(widthSize, desiredWidth) : widthSize);
        setMeasuredDimension(measuredWidth, resolveSize(desiredHeight, heightMeasureSpec));
    }

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        int available = Math.max(0, getMeasuredWidth() - getPaddingLeft() - getPaddingRight());
        int x = getPaddingLeft();
        int y = getPaddingTop();
        int rowHeight = 0;
        int count = getChildCount();
        for (int i = 0; i < count; i++) {
            View child = getChildAt(i);
            if (child.getVisibility() == GONE) continue;
            MarginLayoutParams lp = (MarginLayoutParams) child.getLayoutParams();
            int cw = child.getMeasuredWidth() + lp.leftMargin + lp.rightMargin;
            int ch = child.getMeasuredHeight() + lp.topMargin + lp.bottomMargin;
            if (x > getPaddingLeft() && x + cw > getPaddingLeft() + available) {
                x = getPaddingLeft();
                y += rowHeight + verticalSpacing;
                rowHeight = 0;
            }
            int left = x + lp.leftMargin;
            int top = y + lp.topMargin;
            child.layout(left, top, left + child.getMeasuredWidth(), top + child.getMeasuredHeight());
            x += cw + horizontalSpacing;
            rowHeight = Math.max(rowHeight, ch);
        }
    }

    @Override
    protected LayoutParams generateDefaultLayoutParams() {
        return new MarginLayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
    }

    @Override
    protected LayoutParams generateLayoutParams(LayoutParams p) {
        return new MarginLayoutParams(p);
    }

    @Override
    public LayoutParams generateLayoutParams(AttributeSet attrs) {
        return new MarginLayoutParams(getContext(), attrs);
    }

    @Override
    protected boolean checkLayoutParams(LayoutParams p) {
        return p instanceof MarginLayoutParams;
    }
}