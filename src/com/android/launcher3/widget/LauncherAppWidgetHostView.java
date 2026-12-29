/*
 * Copyright (C) 2009 The Android Open Source Project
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

package com.android.launcher3.widget;

import static com.android.launcher3.Utilities.ATLEAST_Q;

import android.appwidget.AppWidgetProviderInfo;
import android.content.Context;
import android.graphics.Rect;
import android.os.Handler;
import android.os.Parcelable;
import android.os.SystemClock;
import android.os.Trace;
import android.util.Log;
import android.util.SparseArray;
import android.util.SparseBooleanArray;
import android.util.SparseIntArray;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.AdapterView;
import android.widget.Advanceable;
import android.widget.RemoteViews;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.android.launcher3.CheckLongPressHelper;
import com.android.launcher3.Flags;
import com.android.launcher3.R;
import com.android.launcher3.Utilities;
import com.android.launcher3.model.data.ItemInfo;
import com.android.launcher3.util.Themes;
import com.android.launcher3.views.ActivityContext;
import com.android.launcher3.views.BaseDragLayer;
import com.android.launcher3.views.BaseDragLayer.TouchCompleteListener;

/**
 * {@inheritDoc}
 */
public class LauncherAppWidgetHostView extends BaseLauncherAppWidgetHostView
        implements TouchCompleteListener, View.OnLongClickListener {

    private static final String TAG = "LauncherAppWidgetHostView";

    // Related to the auto-advancing of widgets
    private static final long ADVANCE_INTERVAL = 20000;
    private static final long ADVANCE_STAGGER = 250;

    private @Nullable CellChildViewPreLayoutListener mCellChildViewPreLayoutListener;

    // Maintains a list of widget ids which are supposed to be auto advanced.
    private static final SparseBooleanArray sAutoAdvanceWidgetIds = new SparseBooleanArray();
    // Maximum duration for which updates can be deferred.
    private static final long UPDATE_LOCK_TIMEOUT_MILLIS = 1000;

    private static final String TRACE_METHOD_NAME = "appwidget load-widget ";

    private static final Integer NO_LAYOUT_ID = Integer.valueOf(0);

    private final CheckLongPressHelper mLongPressHelper;
    protected final ActivityContext mActivityContext;

    private boolean mIsScrollable;
    private boolean mIsAttachedToWindow;
    private boolean mIsAutoAdvanceRegistered;
    private Runnable mAutoAdvanceRunnable;

    private long mDeferUpdatesUntilMillis = 0;
    private RemoteViews mLastRemoteViews;
    private boolean mReapplyOnResumeUpdates = false;

    private boolean mTrackingWidgetUpdate = false;

    private int mFocusRectOutsets = 0;

    public LauncherAppWidgetHostView(Context context) {
        super(context);
        mActivityContext = ActivityContext.lookupContext(context);
        mLongPressHelper = new CheckLongPressHelper(this, this);
        setAccessibilityDelegate(mActivityContext.getAccessibilityDelegate());
        setBackgroundResource(R.drawable.widget_internal_focus_bg);
        if (Flags.enableFocusOutline()) {
            setDefaultFocusHighlightEnabled(false);
            mFocusRectOutsets = context.getResources().getDimensionPixelSize(
                    R.dimen.focus_rect_widget_outsets);
        }

        if (Themes.getAttrBoolean(context, R.attr.isWorkspaceDarkText)) {
            setOnLightBackground(true);
        }
    }

    @Override
    public void setColorResources(@Nullable SparseIntArray colors) {
        if (colors == null || colors.size() == 0) {
            resetColorResources();
            return;
        }

        // LC-Note: Fix widget idmap theming issue
        if (Utilities.ATLEAST_U) {
            // LC-Note: Yes, this exists, don't get fool by your language processor.
            // Since Android 13 Initial
            RemoteViews.ColorResources colorResources = RemoteViews.ColorResources.create(getContext(), colors);
            if (colorResources == null) {
                resetColorResources();
                return;
            }
            // LC-Note: Yes, this super also exists.
            // Since Android 14 Initial
            super.setColorResources(colorResources);
        } else {
            // LC-Note: Fall back for Android 12 impl
            super.setColorResources(colors);
        }
    }

    @Override
    public boolean onLongClick(View view) {
        if (mIsScrollable) {
            mActivityContext.getDragLayer().requestDisallowInterceptTouchEvent(false);
        }
        view.performLongClick();
        return true;
    }

    @Override
    public void setAppWidget(int appWidgetId, AppWidgetProviderInfo info) {
        super.setAppWidget(appWidgetId, info);
        if (!mTrackingWidgetUpdate && appWidgetId != -1) {
            mTrackingWidgetUpdate = true;
            Log.i(TAG, "App widget created with id: " + appWidgetId);
            if (ATLEAST_Q) {
                Trace.beginAsyncSection(TRACE_METHOD_NAME + info.provider, appWidgetId);
            }
        }
    }

    @Override
    public void updateAppWidget(RemoteViews remoteViews) {
        if (mTrackingWidgetUpdate && remoteViews != null) {
            Log.i(TAG, "App widget with id: " + getAppWidgetId() + " loaded");
            if (ATLEAST_Q) {
                Trace.endAsyncSection(
                    TRACE_METHOD_NAME + getAppWidgetInfo().provider, getAppWidgetId());
            }
            mTrackingWidgetUpdate = false;
        }
        mLastRemoteViews = remoteViews;
        mReapplyOnResumeUpdates = isDeferringUpdates();
        if (mReapplyOnResumeUpdates) {
            return;
        }

        super.updateAppWidget(remoteViews);

        // The provider info or the views might have changed.
        checkIfAutoAdvance();
        // Fork: a RemoteViews update can bring the widget's own background back.
        post(this::forkApplyGlass);
    }

    // ---------------------------------------------------------------------------------------
    // Fork: "glass widgets". The widget's own background is made transparent and the launcher
    // draws a translucent glass panel (soft light fill, bright rim) behind its content.

    private static final String FORK_PREFS = "fork_prefs";
    private final android.graphics.Paint mGlassFill =
            new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
    private final android.graphics.Paint mGlassRim =
            new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
    private final android.graphics.RectF mGlassRect = new android.graphics.RectF();
    private final Rect mGlassBounds = new Rect();
    private final Rect mGlassShaderBounds = new Rect();
    private final android.graphics.Paint mGlassBlurPaint =
            new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
    private final android.graphics.Paint mGlassTint =
            new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
    private final android.graphics.Matrix mGlassMatrix = new android.graphics.Matrix();
    private final int[] mGlassPos = new int[2];
    @Nullable private android.graphics.Bitmap mGlassBlurBitmap;
    private boolean mGlassActive;

    /**
     * Where the top-left of this widget sits on screen when its home page is at rest (pages
     * scroll sideways, but the wallpaper behind them stays put).
     */
    private void forkRestScreenPosition(int[] out) {
        int x = 0, y = 0;
        View v = this;
        while (v.getParent() instanceof View p && !(p instanceof com.android.launcher3.CellLayout)) {
            x += v.getLeft() - p.getScrollX();
            y += v.getTop() - p.getScrollY();
            v = p;
        }
        if (v.getParent() instanceof com.android.launcher3.CellLayout cl
                && cl.getParent() instanceof com.android.launcher3.Workspace<?> ws) {
            x += v.getLeft() + cl.getLeft() - ws.getScrollForPage(ws.indexOfChild(cl));
            y += v.getTop() + cl.getTop();
            int[] wsPos = new int[2];
            ws.getLocationOnScreen(wsPos);
            out[0] = wsPos[0] + x;
            out[1] = wsPos[1] + y;
            return;
        }
        getLocationOnScreen(out);
    }
    @Nullable private View mGlassClearedView;

    /** Whether glass is turned off for this one widget. */
    public static boolean isGlassOffForWidget(Context context, int appWidgetId) {
        return context.getSharedPreferences(FORK_PREFS, Context.MODE_PRIVATE)
                .getBoolean("glass_off_widget_" + appWidgetId, false);
    }

    public static void setGlassOffForWidget(Context context, int appWidgetId, boolean off) {
        context.getSharedPreferences(FORK_PREFS, Context.MODE_PRIVATE)
                .edit().putBoolean("glass_off_widget_" + appWidgetId, off).apply();
    }

    /** Whether the global "glass widgets" setting is on. */
    public static boolean isGlassWidgetsOn(Context context) {
        return app.lawnchair.preferences.PreferenceManager.getInstance(context)
                .getForkGlassWidgets().get();
    }

    private boolean forkGlassWanted() {
        if (getAppWidgetId() == -1 || getChildCount() == 0) return false;
        // Only real widget content (inflated from RemoteViews) carries this tag; loading,
        // error and launcher-made views (e.g. At a Glance) are left alone.
        if (getChildAt(0).getTag(android.R.id.widget_frame) == null) return false;
        return isGlassWidgetsOn(getContext())
                && !isGlassOffForWidget(getContext(), getAppWidgetId());
    }

    /** Re-evaluates and applies (or removes) the glass look. */
    public void forkApplyGlass() {
        boolean wanted = forkGlassWanted();
        View bg = wanted ? RoundedCornerEnforcement.findBackground(this) : null;
        if (bg == this) bg = null;
        if (mGlassClearedView != null && mGlassClearedView != bg) {
            forkSetBackgroundVisible(mGlassClearedView, true);
            mGlassClearedView = null;
        }
        if (bg != null) {
            forkSetBackgroundVisible(bg, false);
            mGlassClearedView = bg;
        }
        if (wanted != mGlassActive) {
            mGlassActive = wanted;
        }
        forkApplyTextShadows(this, wanted);
        invalidate();
    }

    /** Texts that got a glass shadow from us, so it can be taken away again. */
    private final java.util.Set<android.widget.TextView> mGlassShadowed =
            java.util.Collections.newSetFromMap(new java.util.WeakHashMap<>());

    /**
     * With the widget's own background gone, its texts sit on the wallpaper: give them the same
     * lift as the home-screen labels (dark shadow under light text, light glow around dark text).
     */
    private void forkApplyTextShadows(View v, boolean on) {
        if (v instanceof android.widget.TextView tv) {
            if (on) {
                int c = tv.getCurrentTextColor();
                float d = getResources().getDisplayMetrics().density;
                boolean darkText = androidx.core.graphics.ColorUtils.calculateLuminance(c) < 0.4;
                if (darkText) {
                    tv.setShadowLayer(4 * d, 0, 0, 0xE6FFFFFF);
                } else {
                    tv.setShadowLayer(3 * d, 0, 0.75f * d, 0xE6000000);
                }
                mGlassShadowed.add(tv);
            } else if (mGlassShadowed.remove(tv)) {
                tv.setShadowLayer(0, 0, 0, 0);
            }
        } else if (v instanceof ViewGroup vg) {
            for (int i = 0; i < vg.getChildCount(); i++) {
                forkApplyTextShadows(vg.getChildAt(i), on);
            }
        }
    }

    private static void forkSetBackgroundVisible(View v, boolean visible) {
        int alpha = visible ? 255 : 0;
        android.graphics.drawable.Drawable d = v.getBackground();
        if (d != null && d.getAlpha() != alpha) {
            d.mutate().setAlpha(alpha);
        }
        // Widgets that mark an image as their background (android:id/background).
        if (v.getId() == android.R.id.background && v instanceof android.widget.ImageView iv
                && iv.getImageAlpha() != alpha) {
            iv.setImageAlpha(alpha);
        }
    }

    @Override
    protected void dispatchDraw(android.graphics.Canvas canvas) {
        if (mGlassActive) {
            forkDrawGlass(canvas);
        }
        super.dispatchDraw(canvas);
    }

    private void forkDrawGlass(android.graphics.Canvas canvas) {
        View bg = mGlassClearedView;
        if (bg != null && bg.getWidth() > 0 && bg.getHeight() > 0) {
            RoundedCornerEnforcement.computeRoundedRectangle(this, bg, mGlassBounds);
        } else {
            mGlassBounds.set(0, 0, getWidth(), getHeight());
        }
        if (mGlassBounds.isEmpty()) return;
        float d = getResources().getDisplayMetrics().density;
        float rim = 1.2f * d;
        if (!mGlassBounds.equals(mGlassShaderBounds)) {
            mGlassShaderBounds.set(mGlassBounds);
            // Soft light fill, a little brighter at the top, like frosted glass catching light.
            mGlassFill.setShader(new android.graphics.LinearGradient(
                    0, mGlassBounds.top, 0, mGlassBounds.bottom,
                    new int[] { 0x26FFFFFF, 0x0AFFFFFF, 0x00FFFFFF },
                    new float[] { 0f, 0.45f, 1f }, android.graphics.Shader.TileMode.CLAMP));
            // Bright rim, strongest at the top-left and bottom-right edges.
            mGlassRim.setStyle(android.graphics.Paint.Style.STROKE);
            mGlassRim.setStrokeWidth(rim);
            mGlassRim.setShader(new android.graphics.LinearGradient(
                    mGlassBounds.left, mGlassBounds.top, mGlassBounds.right, mGlassBounds.bottom,
                    new int[] { 0xA6FFFFFF, 0x26FFFFFF, 0x1AFFFFFF, 0x73FFFFFF },
                    new float[] { 0f, 0.35f, 0.65f, 1f }, android.graphics.Shader.TileMode.CLAMP));
        }
        float radius = getEnforcedCornerRadius() > 0 ? getEnforcedCornerRadius() : 20 * d;
        mGlassRect.set(mGlassBounds);
        // Frosted wallpaper behind the widget, lined up with the real wallpaper on screen.
        android.graphics.Bitmap blur = ForkGlassWallpaper.get(getContext(), this);
        if (blur != null) {
            if (mGlassBlurPaint.getShader() == null || mGlassBlurBitmap != blur) {
                mGlassBlurBitmap = blur;
                mGlassBlurPaint.setShader(new android.graphics.BitmapShader(blur,
                        android.graphics.Shader.TileMode.CLAMP,
                        android.graphics.Shader.TileMode.CLAMP));
                mGlassBlurPaint.setFilterBitmap(true);
            }
            Rect screen = ForkGlassWallpaper.screenBounds(getContext());
            float s = Math.max(screen.width() / (float) blur.getWidth(),
                    screen.height() / (float) blur.getHeight());
            float offX = (blur.getWidth() * s - screen.width()) / 2f;
            float offY = (blur.getHeight() * s - screen.height()) / 2f;
            forkRestScreenPosition(mGlassPos);
            mGlassMatrix.setScale(s, s);
            mGlassMatrix.postTranslate(-offX - mGlassPos[0], -offY - mGlassPos[1]);
            mGlassBlurPaint.getShader().setLocalMatrix(mGlassMatrix);
            canvas.drawRoundRect(mGlassRect, radius, radius, mGlassBlurPaint);
        }
        // Tint matching the widgets' text: dark glass in night mode (light text), light otherwise.
        boolean night = (getResources().getConfiguration().uiMode
                & android.content.res.Configuration.UI_MODE_NIGHT_MASK)
                == android.content.res.Configuration.UI_MODE_NIGHT_YES;
        mGlassTint.setColor(night ? 0x40101418 : 0x59F4F6F8);
        canvas.drawRoundRect(mGlassRect, radius, radius, mGlassTint);
        canvas.drawRoundRect(mGlassRect, radius, radius, mGlassFill);
        mGlassRect.inset(rim / 2, rim / 2);
        canvas.drawRoundRect(mGlassRect, radius, radius, mGlassRim);
    }

    @Override
    public void onViewAdded(View child) {
        super.onViewAdded(child);
        mReapplyOnResumeUpdates |= isDeferringUpdates();
    }

    @Override
    public void onViewRemoved(View child) {
        super.onViewRemoved(child);
        mReapplyOnResumeUpdates |= isDeferringUpdates();
    }

    private boolean checkScrollableRecursively(ViewGroup viewGroup) {
        if (viewGroup instanceof AdapterView) {
            return true;
        } else {
            for (int i = 0; i < viewGroup.getChildCount(); i++) {
                View child = viewGroup.getChildAt(i);
                if (child instanceof ViewGroup) {
                    if (checkScrollableRecursively((ViewGroup) child)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private boolean isTaggedAsScrollable() {
        // TODO: Introduce new api in AppWidgetHostView to indicate whether the widget is
        // scrollable.
        for (int i = 0; i < this.getChildCount(); i++) {
            View child = this.getChildAt(i);
            final Integer layoutId = (Integer) child.getTag(android.R.id.widget_frame);
            if (layoutId != null) {
                // The layout id is only set to 0 when RemoteViews is created from
                // DrawInstructions.
                return NO_LAYOUT_ID.equals(layoutId);
            }
        }
        return false;
    }

    /**
     * Returns true if the application of {@link RemoteViews} through {@link #updateAppWidget} are
     * currently being deferred.
     * @see #beginDeferringUpdates()
     */
    private boolean isDeferringUpdates() {
        return SystemClock.uptimeMillis() < mDeferUpdatesUntilMillis;
    }

    /**
     * Begin deferring the application of any {@link RemoteViews} updates made through
     * {@link #updateAppWidget} until {@link #endDeferringUpdates()} has been called or the next
     * {@link #updateAppWidget} call after {@link #UPDATE_LOCK_TIMEOUT_MILLIS} have elapsed.
     */
    public void beginDeferringUpdates() {
        mDeferUpdatesUntilMillis = SystemClock.uptimeMillis() + UPDATE_LOCK_TIMEOUT_MILLIS;
    }

    /**
     * Stop deferring the application of {@link RemoteViews} updates made through
     * {@link #updateAppWidget} and apply any deferred updates.
     */
    public void endDeferringUpdates() {
        mDeferUpdatesUntilMillis = 0;
        if (mReapplyOnResumeUpdates) {
            updateAppWidget(mLastRemoteViews);
        }
    }

    @Override
    public boolean onInterceptTouchEvent(MotionEvent ev) {
        if (ev.getAction() == MotionEvent.ACTION_DOWN) {
            BaseDragLayer<?> dragLayer = mActivityContext.getDragLayer();
            if (mIsScrollable) {
                dragLayer.requestDisallowInterceptTouchEvent(true);
            }
            dragLayer.setTouchCompleteListener(this);
        }
        mLongPressHelper.onTouchEvent(ev);
        return mLongPressHelper.hasPerformedLongPress();
    }

    @Override
    public boolean onTouchEvent(MotionEvent ev) {
        mLongPressHelper.onTouchEvent(ev);
        // We want to keep receiving though events to be able to cancel long press on ACTION_UP
        return true;
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        mIsAttachedToWindow = true;
        checkIfAutoAdvance();
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();

        // We can't directly use isAttachedToWindow() here, as this is called before the internal
        // state is updated. So isAttachedToWindow() will return true until next frame.
        mIsAttachedToWindow = false;
        checkIfAutoAdvance();
    }

    @Override
    public void cancelLongPress() {
        super.cancelLongPress();
        mLongPressHelper.cancelLongPress();
    }

    @Override
    public void getFocusedRect(Rect r) {
        super.getFocusedRect(r);
        // Outset to a larger rect for drawing a padding between focus outline and widget
        r.inset(mFocusRectOutsets, mFocusRectOutsets);
    }

    @Override
    public void onTouchComplete() {
        if (!mLongPressHelper.hasPerformedLongPress()) {
            // If a long press has been performed, we don't want to clear the record of that since
            // we still may be receiving a touch up which we want to intercept
            mLongPressHelper.cancelLongPress();
        }
    }

    @Override
    protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        super.onLayout(changed, left, top, right, bottom);
        mIsScrollable = isTaggedAsScrollable() || checkScrollableRecursively(this);
        forkApplyGlass();
    }

    /**
     * Set the pre-layout listener
     * @param listener The listener to be notified when {@code CellLayout} is to layout this view
     */
    public void setCellChildViewPreLayoutListener(
            @NonNull CellChildViewPreLayoutListener listener) {
        mCellChildViewPreLayoutListener = listener;
    }

    /** @return The current cell layout listener */
    @Nullable
    public CellChildViewPreLayoutListener getCellChildViewPreLayoutListener() {
        return mCellChildViewPreLayoutListener;
    }

    /** Clear the listener for the pre-layout in CellLayout */
    public void clearCellChildViewPreLayoutListener() {
        mCellChildViewPreLayoutListener = null;
    }

    @Override
    public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
        super.onInitializeAccessibilityNodeInfo(info);
        info.setClassName(getClass().getName());
    }

    @Override
    protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        maybeRegisterAutoAdvance();
    }

    private void checkIfAutoAdvance() {
        boolean isAutoAdvance = false;
        Advanceable target = getAdvanceable();
        if (target != null) {
            isAutoAdvance = true;
            target.fyiWillBeAdvancedByHostKThx();
        }

        boolean wasAutoAdvance = sAutoAdvanceWidgetIds.indexOfKey(getAppWidgetId()) >= 0;
        if (isAutoAdvance != wasAutoAdvance) {
            if (isAutoAdvance) {
                sAutoAdvanceWidgetIds.put(getAppWidgetId(), true);
            } else {
                sAutoAdvanceWidgetIds.delete(getAppWidgetId());
            }
            maybeRegisterAutoAdvance();
        }
    }

    private Advanceable getAdvanceable() {
        AppWidgetProviderInfo info = getAppWidgetInfo();
        if (info == null || info.autoAdvanceViewId == NO_ID || !mIsAttachedToWindow) {
            return null;
        }
        View v = findViewById(info.autoAdvanceViewId);
        return (v instanceof Advanceable) ? (Advanceable) v : null;
    }

    private void maybeRegisterAutoAdvance() {
        Handler handler = getHandler();
        boolean shouldRegisterAutoAdvance = getWindowVisibility() == VISIBLE && handler != null
                && (sAutoAdvanceWidgetIds.indexOfKey(getAppWidgetId()) >= 0);
        if (shouldRegisterAutoAdvance != mIsAutoAdvanceRegistered) {
            mIsAutoAdvanceRegistered = shouldRegisterAutoAdvance;
            if (mAutoAdvanceRunnable == null) {
                mAutoAdvanceRunnable = this::runAutoAdvance;
            }

            handler.removeCallbacks(mAutoAdvanceRunnable);
            scheduleNextAdvance();
        }
    }

    private void scheduleNextAdvance() {
        if (!mIsAutoAdvanceRegistered) {
            return;
        }
        long now = SystemClock.uptimeMillis();
        long advanceTime = now + (ADVANCE_INTERVAL - (now % ADVANCE_INTERVAL)) +
                ADVANCE_STAGGER * sAutoAdvanceWidgetIds.indexOfKey(getAppWidgetId());
        Handler handler = getHandler();
        if (handler != null) {
            handler.postAtTime(mAutoAdvanceRunnable, advanceTime);
        }
    }

    private void runAutoAdvance() {
        Advanceable target = getAdvanceable();
        if (target != null) {
            target.advance();
        }
        scheduleNextAdvance();
    }

    @Override
    protected boolean shouldAllowDirectClick() {
        if (getTag() instanceof ItemInfo item) {
            return item.spanX == 1 && item.spanY == 1;
        }
        return false;
    }

    @Override
    public void onColorsChanged(SparseIntArray colors) {
        post(() -> setColorResources(colors));
    }

    /**
     * Listener interface to be called when {@code CellLayout} is about to layout this child view
     */
    public interface CellChildViewPreLayoutListener {
        /**
         * Notify the bound changes to this view on pre-layout
         * @param v The view which the listener is set for
         * @param left The new left coordinate of this view
         * @param top The new top coordinate of this view
         * @param right The new right coordinate of this view
         * @param bottom The new bottom coordinate of this view
         */
        void notifyBoundChangeOnPreLayout(View v, int left, int top, int right, int bottom);
    }

    @Override
    protected void dispatchRestoreInstanceState(SparseArray<Parcelable> container) {
        try {
            super.dispatchRestoreInstanceState(container);
        } catch (Exception e) {
            Log.i(TAG, "Exception: " + e);
        }
    }
}
