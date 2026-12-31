/*
 * Copyright (C) 2008 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.android.launcher3;

import static android.view.MotionEvent.ACTION_DOWN;

import static com.android.launcher3.CellLayout.FOLDER;
import static com.android.launcher3.CellLayout.HOTSEAT;
import static com.android.launcher3.CellLayout.WORKSPACE;
import static com.android.launcher3.util.MultiTranslateDelegate.INDEX_BUBBLE_ADJUSTMENT_ANIM;
import static com.android.launcher3.util.MultiTranslateDelegate.INDEX_WIDGET_CENTERING;

import android.app.WallpaperManager;
import android.content.Context;
import android.graphics.Point;
import android.graphics.PointF;
import android.graphics.Rect;
import android.os.Trace;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.Nullable;

import com.android.launcher3.CellLayout.ContainerType;
import com.android.launcher3.celllayout.CellLayoutLayoutParams;
import com.android.launcher3.folder.FolderIcon;
import com.android.launcher3.model.data.ItemInfo;
import com.android.launcher3.views.ActivityContext;
import com.android.launcher3.widget.LauncherAppWidgetHostView;
import com.android.launcher3.widget.NavigableAppWidgetHostView;
import app.lawnchair.preferences2.PreferenceCacheExtensionsKt;

import app.lawnchair.preferences2.PreferenceManager2;

public class ShortcutAndWidgetContainer extends ViewGroup implements FolderIcon.FolderIconParent {
    static final String TAG = "ShortcutAndWidgetContainer";

    // These are temporary variables to prevent having to allocate a new object just
    // to
    // return an (x, y) value from helper functions. Do NOT use them to maintain
    // other state.
    private final int[] mTmpCellXY = new int[2];

    @ContainerType
    private final int mContainerType;
    private final WallpaperManager mWallpaperManager;

    private int mCellWidth;
    private int mCellHeight;
    private Point mBorderSpace;

    private int mCountX;
    private int mCountY;

    private final ActivityContext mActivity;
    private boolean mInvertIfRtl = false;
    public boolean mHasOnLayoutBeenCalled = false;

    private final PreferenceManager2 mPreferenceManager2;
    @Nullable
    private TranslationProvider mTranslationProvider = null;

    public ShortcutAndWidgetContainer(Context context, @ContainerType int containerType) {
        super(context);
        mActivity = ActivityContext.lookupContext(context);
        mWallpaperManager = WallpaperManager.getInstance(context);
        mContainerType = containerType;
        setClipChildren(false);
        mPreferenceManager2 = PreferenceManager2.getInstance(context);
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        boolean mAllowWidgetOverlap = PreferenceCacheExtensionsKt.firstCached(mPreferenceManager2.getAllowWidgetOverlap());
        // Fork: attaching (e.g. when a page scrolls in) must not re-enable clipping for pages that
        // hold edge-to-edge or overhanging widgets, otherwise their top/edges flash clipped.
        boolean clip = !mAllowWidgetOverlap && !hasOverhangingWidget();
        setClipChildren(clip);
        setClipToPadding(clip);
        setClipToOutline(clip);
    }

    public void setCellDimensions(int cellWidth, int cellHeight, int countX, int countY,
            Point borderSpace) {
        mCellWidth = cellWidth;
        mCellHeight = cellHeight;
        mCountX = countX;
        mCountY = countY;
        mBorderSpace = borderSpace;
    }

    public View getChildAt(int cellX, int cellY) {
        final int count = getChildCount();
        for (int i = 0; i < count; i++) {
            View child = getChildAt(i);
            CellLayoutLayoutParams lp = (CellLayoutLayoutParams) child.getLayoutParams();

            if ((lp.getCellX() <= cellX) && (cellX < lp.getCellX() + lp.cellHSpan)
                    && (lp.getCellY() <= cellY) && (cellY < lp.getCellY() + lp.cellVSpan)) {
                return child;
            }
        }
        return null;
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int count = getChildCount();

        int widthSpecSize = MeasureSpec.getSize(widthMeasureSpec);
        int heightSpecSize = MeasureSpec.getSize(heightMeasureSpec);
        setMeasuredDimension(widthSpecSize, heightSpecSize);

        for (int i = 0; i < count; i++) {
            View child = getChildAt(i);
            if (child.getVisibility() != GONE) {
                measureChild(child);
            }
        }
    }

    /**
     * Adds view to Layout a new position and it does not trigger a layout request.
     * For more information check documentation for
     * {@code ViewGroup#addViewInLayout(View, int, LayoutParams, boolean)}
     *
     * @param child view to be added
     * @return true if the child was added, false otherwise
     */
    public boolean addViewInLayout(View child, LayoutParams layoutParams) {
        return super.addViewInLayout(child, -1, layoutParams, true);
    }

    public void setupLp(View child) {
        CellLayoutLayoutParams lp = (CellLayoutLayoutParams) child.getLayoutParams();
        if (child instanceof NavigableAppWidgetHostView) {
            DeviceProfile profile = mActivity.getDeviceProfile();
            final PointF appWidgetScale = profile.getAppWidgetScale((ItemInfo) child.getTag());
            lp.setup(mCellWidth, mCellHeight, invertLayoutHorizontally(), mCountX, mCountY,
                    appWidgetScale.x, appWidgetScale.y, mBorderSpace,
                    isNoMargin(child) ? new Rect() : profile.widgetPadding);
            applyWidgetAdjust(child, lp, true);
        } else {
            lp.setup(mCellWidth, mCellHeight, invertLayoutHorizontally(), mCountX, mCountY,
                    mBorderSpace);
        }
    }

    /** Fork: true if a widget draws outside this container (edge-to-edge or negative inset). */
    public boolean hasOverhangingWidget() {
        for (int i = 0; i < getChildCount(); i++) {
            View c = getChildAt(i);
            if (isNoMargin(c)) return true;
            if (c.getTag() instanceof com.android.launcher3.model.data.LauncherAppWidgetInfo w) {
                for (int side = 0; side < 4; side++) {
                    if (w.getInsetPx(side) < 0) return true;
                }
            }
        }
        return false;
    }

    private static boolean isNoMargin(View child) {
        return child.getTag() instanceof com.android.launcher3.model.data.LauncherAppWidgetInfo w
                && w.hasOptionFlag(com.android.launcher3.model.data.LauncherAppWidgetInfo
                        .OPTION_NO_MARGIN);
    }

    /** Fork: extends a "no margin" widget over the page padding when it touches a side. */
    /** Fork: the widget's full cell rect (no fine-resize insets), in this container's coords. */
    public void getCellRectNoInsets(View child, Rect out) {
        CellLayoutLayoutParams lp = (CellLayoutLayoutParams) child.getLayoutParams();
        DeviceProfile profile = mActivity.getDeviceProfile();
        final PointF sc = profile.getAppWidgetScale((ItemInfo) child.getTag());
        lp.setup(mCellWidth, mCellHeight, invertLayoutHorizontally(), mCountX, mCountY,
                sc.x, sc.y, mBorderSpace, isNoMargin(child) ? new Rect() : profile.widgetPadding);
        applyWidgetAdjust(child, lp, false);
        out.set(lp.x, lp.y, lp.x + lp.width, lp.y + lp.height);
        setupLp(child);
    }

    private void applyWidgetAdjust(View child, CellLayoutLayoutParams lp, boolean withInsets) {
        applyNoMarginBleed(child, lp);
        if (withInsets && child.getTag()
                instanceof com.android.launcher3.model.data.LauncherAppWidgetInfo w) {
            int l = w.getInsetPx(0), t = w.getInsetPx(1), r = w.getInsetPx(2), b = w.getInsetPx(3);
            if (l < 0 || t < 0 || r < 0 || b < 0) {
                setClipChildren(false);
                setClipToPadding(false);
                setClipToOutline(false);
            }
            // Fork: ignore stored insets that would leave less than half a cell.
            if (lp.width - l - r < mCellWidth / 2) {
                l = 0;
                r = 0;
            }
            if (lp.height - t - b < mCellHeight / 2) {
                t = 0;
                b = 0;
            }
            lp.x += l;
            lp.y += t;
            lp.width = Math.max(1, lp.width - l - r);
            lp.height = Math.max(1, lp.height - t - b);
            // Never let a widget start above the top of the page (status bar area): its top
            // handle would become unreachable. (Margem-off widgets may use the page padding.)
            int minY = (isNoMargin(child) && getParent() instanceof CellLayout c2)
                    ? -c2.getPaddingTop() : 0;
            if (lp.y < minY) {
                lp.y = minY;
            }
            // Same at the bottom: never go past the page, or the strip down to the hotseat.
            if (getHeight() > 0 && getParent() instanceof CellLayout c3) {
                int maxBottom = getHeight() + bottomOverhangLimit(c3);
                if (lp.y + lp.height > maxBottom) {
                    lp.y = Math.max(minY, maxBottom - lp.height);
                    lp.height = Math.min(lp.height, maxBottom - lp.y);
                }
            }
            // Fork: never past the sides of the page either (only "Margem" off may use the
            // page padding). A widget that is too wide is narrowed, one off the edge slides back.
            if (getWidth() > 0 && getParent() instanceof CellLayout c4) {
                boolean bleed = isNoMargin(child);
                int minX = bleed ? -c4.getPaddingLeft() : 0;
                int maxX = getWidth() + (bleed ? c4.getPaddingRight() : 0);
                lp.width = Math.min(lp.width, maxX - minX);
                if (lp.x < minX) lp.x = minX;
                if (lp.x + lp.width > maxX) lp.x = maxX - lp.width;
            }
            if (l < 0 || t < 0 || r < 0 || b < 0) {
                trimOverhang(child, lp);
            }
        }
    }

    /**
     * Fork: a widget stretched past its own cells gives that space back while something sits
     * there. The stored size is untouched, so it grows again once the neighbour leaves.
     */
    private void trimOverhang(View widget, CellLayoutLayoutParams lp) {
        int ownX = lp.useTmpCoords ? lp.getTmpCellX() : lp.getCellX();
        int ownY = lp.useTmpCoords ? lp.getTmpCellY() : lp.getCellY();
        for (int i = 0; i < getChildCount(); i++) {
            View other = getChildAt(i);
            if (other == widget || other.getVisibility() == GONE) continue;
            CellLayoutLayoutParams o = (CellLayoutLayoutParams) other.getLayoutParams();
            int x = o.useTmpCoords ? o.getTmpCellX() : o.getCellX();
            int y = o.useTmpCoords ? o.getTmpCellY() : o.getCellY();
            boolean toRight = x >= ownX + lp.cellHSpan, toLeft = x + o.cellHSpan <= ownX;
            boolean under = y >= ownY + lp.cellVSpan, over = y + o.cellVSpan <= ownY;
            if (invertLayoutHorizontally()) {
                x = mCountX - x - o.cellHSpan;
                boolean swap = toRight;
                toRight = toLeft;
                toLeft = swap;
            }
            int left = x * (mCellWidth + mBorderSpace.x);
            int top = y * (mCellHeight + mBorderSpace.y);
            int right = left + o.cellHSpan * mCellWidth + (o.cellHSpan - 1) * mBorderSpace.x;
            int bottom = top + o.cellVSpan * mCellHeight + (o.cellVSpan - 1) * mBorderSpace.y;
            int cutX = toRight ? lp.x + lp.width - left : toLeft ? right - lp.x : 0;
            int cutY = under ? lp.y + lp.height - top : over ? bottom - lp.y : 0;
            boolean hitsX = lp.x < right && lp.x + lp.width > left;
            boolean hitsY = lp.y < bottom && lp.y + lp.height > top;
            if (!hitsX || !hitsY) continue;
            // Diagonal neighbour: take the smaller cut.
            if (cutX > 0 && (cutY <= 0 || cutX <= cutY)) {
                lp.width -= cutX;
                if (toLeft) lp.x = right;
            } else if (cutY > 0) {
                lp.height -= cutY;
                if (over) lp.y = bottom;
            }
        }
    }

    /**
     * Fork: how far (px) a widget may extend below this container: the page's bottom padding, or
     * the empty strip down to the hotseat. Uses layout coordinates so page swipes can't change it.
     */
    private int bottomOverhangLimit(CellLayout cl) {
        int extra = cl.getPaddingBottom();
        if (mActivity instanceof Launcher launcher && launcher.getHotseat() != null
                && getHeight() > 0 && cl.getParent() instanceof View ws
                && ws.getParent() == launcher.getHotseat().getParent()) {
            int contBottom = ws.getTop() + cl.getTop() + getTop() + getHeight();
            int gap = launcher.getHotseat().getTop() - contBottom
                    - Math.round(4 * getResources().getDisplayMetrics().density);
            extra = Math.max(extra, gap);
        }
        return extra;
    }

    private void applyNoMarginBleed(View child, CellLayoutLayoutParams lp) {
        if (!isNoMargin(child) || mContainerType != WORKSPACE
                || !(getParent() instanceof CellLayout cl)) {
            return;
        }
        // Fork: bleeding widgets need an unclipped container.
        setClipChildren(false);
        setClipToPadding(false);
        setClipToOutline(false);
        int padL = cl.getPaddingLeft() + (cl.getParent() instanceof View v ? v.getPaddingLeft() : 0);
        int padR = cl.getPaddingRight() + (cl.getParent() instanceof View v ? v.getPaddingRight() : 0);
        int cellX = lp.getCellX();
        boolean firstColumn = cellX == 0;
        boolean lastColumn = cellX + lp.cellHSpan >= mCountX;
        // In RTL the columns are mirrored: column 0 is at the right edge.
        boolean atLeft = invertLayoutHorizontally() ? lastColumn : firstColumn;
        boolean atRight = invertLayoutHorizontally() ? firstColumn : lastColumn;
        if (atLeft) {
            lp.x -= padL;
            lp.width += padL;
        }
        if (atRight) {
            lp.width += padR;
        }
        // Fork: also bleed vertically over the page's own top/bottom padding.
        int cellY = lp.getCellY();
        if (cellY == 0) {
            lp.y -= cl.getPaddingTop();
            lp.height += cl.getPaddingTop();
        }
        if (cellY + lp.cellVSpan >= mCountY) {
            int extra = bottomOverhangLimit(cl);
            lp.height += extra;
        }
    }

    // Set whether or not to invert the layout horizontally if the layout is in RTL
    // mode.
    public void setInvertIfRtl(boolean invert) {
        mInvertIfRtl = invert;
    }

    public int getCellContentHeight() {
        return Math.min(getMeasuredHeight(),
                mActivity.getDeviceProfile().getCellContentHeight(mContainerType));
    }

    public void measureChild(View child) {
        CellLayoutLayoutParams lp = (CellLayoutLayoutParams) child.getLayoutParams();
        final DeviceProfile dp = mActivity.getDeviceProfile();

        if (child instanceof NavigableAppWidgetHostView) {
            final PointF appWidgetScale = dp.getAppWidgetScale((ItemInfo) child.getTag());
            lp.setup(mCellWidth, mCellHeight, invertLayoutHorizontally(), mCountX, mCountY,
                    appWidgetScale.x, appWidgetScale.y, mBorderSpace,
                    isNoMargin(child) ? new Rect() : dp.widgetPadding);
            applyWidgetAdjust(child, lp, true);
        } else if (isChildQsb(child)) {
            lp.setup(mCellWidth, mCellHeight, invertLayoutHorizontally(), mCountX, mCountY,
                    mBorderSpace);
            // No need to add padding for Qsb, which is either Smartspace (actual or
            // preview), or
            // QsbContainerView.
        } else {
            lp.setup(mCellWidth, mCellHeight, invertLayoutHorizontally(), mCountX, mCountY,
                    mBorderSpace);
            // Center the icon/folder
            int cHeight = getCellContentHeight();
            int cellPaddingY = dp.cellYPaddingPx >= 0 && mContainerType == WORKSPACE
                    ? dp.cellYPaddingPx
                    : (int) Math.max(0, ((lp.height - cHeight) / 2f));

            // No need to add padding when cell layout border spacing is present.
            boolean noPaddingX = (dp.cellLayoutBorderSpacePx.x > 0 && mContainerType == WORKSPACE)
                    || (dp.folderCellLayoutBorderSpacePx.x > 0 && mContainerType == FOLDER)
                    || (dp.hotseatBorderSpace > 0 && mContainerType == HOTSEAT);
            int cellPaddingX = noPaddingX
                    ? 0
                    : mContainerType == WORKSPACE
                            ? dp.workspaceCellPaddingXPx
                            : (int) (dp.edgeMarginPx / 2f);
            child.setPadding(cellPaddingX, cellPaddingY, cellPaddingX, 0);
            if (child instanceof BubbleTextView && mContainerType != HOTSEAT) {
                BubbleTextView btv = (BubbleTextView) child;
                int extra = btv.getForkExtraLineHeight();
                if (extra > 0) {
                    // Fork (two-line labels): use the full width for the label, move the icon up
                    // to make room for the second line, and borrow only what is still missing
                    // from the gap to the next row.
                    int shift = Math.min(cellPaddingY, extra);
                    int sidePad = Math.round(2 * child.getResources().getDisplayMetrics().density);
                    child.setPadding(sidePad, cellPaddingY - shift, sidePad, 0);
                    lp.height += extra - shift;
                }
            }
        }
        float fit = forkWidgetFit(child, lp);
        int childWidthMeasureSpec = MeasureSpec.makeMeasureSpec(
                Math.round(lp.width / fit), MeasureSpec.EXACTLY);
        int childheightMeasureSpec = MeasureSpec.makeMeasureSpec(
                Math.round(lp.height / fit), MeasureSpec.EXACTLY);
        child.measure(childWidthMeasureSpec, childheightMeasureSpec);
    }

    /**
     * Fork: scale (at most 1) for a proportional widget. Below a comfortable size (the provider's
     * minimum, capped at 250x100dp) the widget keeps that layout and is scaled down.
     */
    private float forkWidgetFit(View child, CellLayoutLayoutParams lp) {
        if (!(child instanceof NavigableAppWidgetHostView host)
                || !(child.getTag() instanceof com.android.launcher3.model.data
                        .LauncherAppWidgetInfo w)
                || !isProportional(getContext(), w.appWidgetId)
                || host.getAppWidgetInfo() == null
                || lp.width <= 0 || lp.height <= 0) {
            return 1f;
        }
        float density = getResources().getDisplayMetrics().density;
        float comfortWidth = Math.min(host.getAppWidgetInfo().minWidth, 250 * density);
        float comfortHeight = Math.min(host.getAppWidgetInfo().minHeight, 100 * density);
        float fit = 1f;
        if (comfortWidth > lp.width) fit = lp.width / comfortWidth;
        if (comfortHeight > lp.height) fit = Math.min(fit, lp.height / comfortHeight);
        return Math.max(0.4f, fit);
    }

    /**
     * Fork: per-widget "Proporcional" choice. Kept in its own preferences: the item's options
     * column is already full (flags and the four size insets).
     */
    static boolean isProportional(android.content.Context context, int appWidgetId) {
        return context.getSharedPreferences("fork_prefs", android.content.Context.MODE_PRIVATE)
                .getBoolean("proportional_widget_" + appWidgetId, false);
    }

    static void setProportional(android.content.Context context, int appWidgetId, boolean on) {
        context.getSharedPreferences("fork_prefs", android.content.Context.MODE_PRIVATE)
                .edit().putBoolean("proportional_widget_" + appWidgetId, on).apply();
    }

    /** Fork: forgets a deleted widget's own settings, so a reused id starts clean. */
    static void forgetWidget(android.content.Context context, int appWidgetId) {
        context.getSharedPreferences("fork_prefs", android.content.Context.MODE_PRIVATE)
                .edit().remove("proportional_widget_" + appWidgetId).apply();
    }

    private boolean isChildQsb(View child) {
        return child.getId() == R.id.search_container_workspace;
    }

    public boolean invertLayoutHorizontally() {
        return mInvertIfRtl && Utilities.isRtl(getResources());
    }

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        Trace.beginSection("ShortcutAndWidgetConteiner#onLayout");
        mHasOnLayoutBeenCalled = true; // b/349929393 - is the required call to onLayout not done?
        int count = getChildCount();
        for (int i = 0; i < count; i++) {
            final View child = getChildAt(i);
            if (child.getVisibility() != GONE) {
                layoutChild(child);
            }
        }
        Trace.endSection();
    }

    /**
     * Core logic to layout a child for this ViewGroup.
     */
    public void layoutChild(View child) {
        CellLayoutLayoutParams lp = (CellLayoutLayoutParams) child.getLayoutParams();
        // Fork: a proportional widget is laid out bigger and scaled down into its box.
        float fit = forkWidgetFit(child, lp);
        int childWidth = Math.round(lp.width / fit);
        int childHeight = Math.round(lp.height / fit);
        if (child instanceof NavigableAppWidgetHostView) {
            NavigableAppWidgetHostView nahv = (NavigableAppWidgetHostView) child;

            // Scale and center the widget to fit within its cells.
            DeviceProfile profile = mActivity.getDeviceProfile();
            final PointF appWidgetScale = profile.getAppWidgetScale((ItemInfo) child.getTag());
            float scaleX = appWidgetScale.x;
            float scaleY = appWidgetScale.y;

            nahv.setForkFit(fit);
            nahv.setScaleToFit(Math.min(scaleX, scaleY) * fit);
            nahv.getTranslateDelegate().setTranslation(INDEX_WIDGET_CENTERING,
                    -(lp.width - (lp.width * scaleX)) / 2.0f - (childWidth - lp.width) / 2.0f,
                    -(lp.height - (lp.height * scaleY)) / 2.0f
                            - (childHeight - lp.height) / 2.0f);
        }

        int childLeft = lp.x;
        int childTop = lp.y;

        // We want to get the layout position of the widget, but layout() is a final
        // function in
        // ViewGroup which makes it impossible to be overridden. Overriding onLayout()
        // will have no
        // effect since it will not be called when the transition is enabled. The only
        // possible
        // solution here seems to be sending the positions when CellLayout is laying out
        // the views
        if (child instanceof LauncherAppWidgetHostView widgetView
                && widgetView.getCellChildViewPreLayoutListener() != null) {
            widgetView.getCellChildViewPreLayoutListener().notifyBoundChangeOnPreLayout(child,
                    childLeft, childTop, childLeft + childWidth, childTop + childHeight);
        }
        child.layout(childLeft, childTop, childLeft + childWidth, childTop + childHeight);
        if (mTranslationProvider != null) {
            final float tx = mTranslationProvider.getTranslationX(lp.getCellX());
            if (child instanceof Reorderable) {
                ((Reorderable) child).getTranslateDelegate()
                        .getTranslationX(INDEX_BUBBLE_ADJUSTMENT_ANIM)
                        .setValue(tx);
            } else {
                child.setTranslationX(tx);
            }
        }

        if (lp.dropped) {
            lp.dropped = false;

            final int[] cellXY = mTmpCellXY;
            getLocationOnScreen(cellXY);
            mWallpaperManager.sendWallpaperCommand(getWindowToken(),
                    WallpaperManager.COMMAND_DROP,
                    cellXY[0] + childLeft + lp.width / 2,
                    cellXY[1] + childTop + lp.height / 2, 0, null);
        }
    }

    @Override
    public boolean onInterceptTouchEvent(MotionEvent ev) {
        if (ev.getAction() == ACTION_DOWN && getAlpha() == 0) {
            // Dont let children handle touch, if we are not visible.
            return true;
        }
        return super.onInterceptTouchEvent(ev);
    }

    @Override
    public boolean shouldDelayChildPressedState() {
        return false;
    }

    @Override
    public void requestChildFocus(View child, View focused) {
        super.requestChildFocus(child, focused);
        if (child != null) {
            Rect r = new Rect();
            child.getDrawingRect(r);
            requestRectangleOnScreen(r);
        }
    }

    @Override
    public void cancelLongPress() {
        super.cancelLongPress();

        // Cancel long press for all children
        final int count = getChildCount();
        for (int i = 0; i < count; i++) {
            final View child = getChildAt(i);
            child.cancelLongPress();
        }
    }

    @Override
    public void drawFolderLeaveBehindForIcon(FolderIcon child) {
        CellLayoutLayoutParams lp = (CellLayoutLayoutParams) child.getLayoutParams();
        // While the folder is open, the position of the icon cannot change.
        lp.canReorder = false;
        if (mContainerType == HOTSEAT) {
            CellLayout cl = (CellLayout) getParent();
            cl.setFolderLeaveBehindCell(lp.getCellX(), lp.getCellY());
        }
    }

    @Override
    public void clearFolderLeaveBehind(FolderIcon child) {
        ((CellLayoutLayoutParams) child.getLayoutParams()).canReorder = true;
        if (mContainerType == HOTSEAT) {
            CellLayout cl = (CellLayout) getParent();
            cl.clearFolderLeaveBehind();
        }
    }

    void setTranslationProvider(@Nullable TranslationProvider provider) {
        mTranslationProvider = provider;
    }

    /** Returns the current {@link TranslationProvider translation provider}. */
    public @Nullable TranslationProvider getTranslationProvider() {
        return mTranslationProvider;
    }

    /** Provides translation values to apply when laying out child views. */
    public interface TranslationProvider {
        float getTranslationX(int cellX);
    }
}
