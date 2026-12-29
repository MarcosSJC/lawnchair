package com.android.launcher3;

import static com.android.launcher3.CellLayout.SPRING_LOADED_PROGRESS;
import static com.android.launcher3.LauncherAnimUtils.LAYOUT_HEIGHT;
import static com.android.launcher3.LauncherAnimUtils.LAYOUT_WIDTH;
import static com.android.launcher3.LauncherPrefs.RECONFIGURABLE_WIDGET_EDUCATION_TIP_SEEN;
import static com.android.launcher3.Utilities.ATLEAST_Q;
import static com.android.launcher3.logging.StatsLogManager.LauncherEvent.LAUNCHER_WIDGET_RESIZE_COMPLETED;
import static com.android.launcher3.logging.StatsLogManager.LauncherEvent.LAUNCHER_WIDGET_RESIZE_STARTED;
import static com.android.launcher3.views.BaseDragLayer.LAYOUT_X;
import static com.android.launcher3.views.BaseDragLayer.LAYOUT_Y;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.AnimatorSet;
import android.animation.LayoutTransition;
import android.animation.ObjectAnimator;
import android.animation.PropertyValuesHolder;
import android.appwidget.AppWidgetProviderInfo;
import android.content.Context;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.util.AttributeSet;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageButton;
import android.widget.ImageView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.Px;

import com.android.launcher3.LauncherConstants.ActivityCodes;
import com.android.launcher3.accessibility.DragViewStateAnnouncer;
import com.android.launcher3.celllayout.CellLayoutLayoutParams;
import com.android.launcher3.celllayout.CellPosMapper.CellPos;
import com.android.launcher3.config.FeatureFlags;
import com.android.launcher3.dragndrop.DragLayer;
import com.android.launcher3.keyboard.ViewGroupFocusHelper;
import com.android.launcher3.logging.InstanceId;
import com.android.launcher3.logging.InstanceIdSequence;
import com.android.launcher3.model.data.ItemInfo;
import com.android.launcher3.model.data.LauncherAppWidgetInfo;
import com.android.launcher3.util.PendingRequestArgs;
import com.android.launcher3.views.ArrowTipView;
import com.android.launcher3.widget.LauncherAppWidgetHostView;
import com.android.launcher3.widget.LauncherAppWidgetProviderInfo;
import com.android.launcher3.widget.PendingAppWidgetHostView;
import com.android.launcher3.widget.util.WidgetSizes;

import java.util.ArrayList;
import java.util.List;

import app.lawnchair.preferences2.PreferenceCacheExtensionsKt;
import app.lawnchair.preferences2.PreferenceManager2;
import app.lawnchair.theme.color.tokens.ColorTokens;
import app.lawnchair.theme.drawable.DrawableTokens;

public class AppWidgetResizeFrame extends AbstractFloatingView implements View.OnKeyListener {
    private static final int SNAP_DURATION_MS = 150;
    private static final float DIMMED_HANDLE_ALPHA = 0f;
    private static final float RESIZE_THRESHOLD = 0.66f;
    // LC-Note: Threshold for growing towards the screen edge once the finger has reached it.
    // Using 1 - RESIZE_THRESHOLD means the step can't be undone right after it is taken.
    private static final float EDGE_RESIZE_THRESHOLD = 1f - RESIZE_THRESHOLD;
    private static final int RESIZE_TRANSITION_DURATION_MS = 150;

    private static final String KEY_RECONFIGURABLE_WIDGET_EDUCATION_TIP_SEEN = "launcher.reconfigurable_widget_education_tip_seen";
    private static final Rect sTmpRect = new Rect();
    private static final Rect sTmpRect2 = new Rect();

    private static final int[] sDragLayerLoc = new int[2];

    private static final int HANDLE_COUNT = 4;
    private static final int INDEX_LEFT = 0;
    private static final int INDEX_TOP = 1;
    private static final int INDEX_RIGHT = 2;
    private static final int INDEX_BOTTOM = 3;
    private static final float MIN_OPACITY_FOR_CELL_LAYOUT_DURING_INVALID_RESIZE = 0.5f;

    private final Launcher mLauncher;
    private final DragViewStateAnnouncer mStateAnnouncer;
    private final FirstFrameAnimatorHelper mFirstFrameAnimatorHelper;

    private final View[] mDragHandles = new View[HANDLE_COUNT];
    private final List<Rect> mSystemGestureExclusionRects = new ArrayList<>(HANDLE_COUNT);

    private LauncherAppWidgetHostView mWidgetView;
    private CellLayout mCellLayout;
    private DragLayer mDragLayer;
    private ImageButton mReconfigureButton;
    private android.view.View mMarginButton;

    private final int mBackgroundPadding;
    private final int mTouchTargetWidth;

    private final int[] mDirectionVector = new int[2];
    private final int[] mLastDirectionVector = new int[2];

    private final IntRange mTempRange1 = new IntRange();
    private final IntRange mTempRange2 = new IntRange();

    private final IntRange mDeltaXRange = new IntRange();
    private final IntRange mBaselineX = new IntRange();

    private final IntRange mDeltaYRange = new IntRange();
    private final IntRange mBaselineY = new IntRange();

    private final InstanceId logInstanceId = new InstanceIdSequence().newInstanceId();

    private final ViewGroupFocusHelper mDragLayerRelativeCoordinateHelper;

    /**
     * In the two panel UI, it is not possible to resize a widget to cross its host
     * {@link CellLayout}'s sibling. When this happens, we gradually reduce the opacity of the
     * sibling {@link CellLayout} from 1f to
     * {@link #MIN_OPACITY_FOR_CELL_LAYOUT_DURING_INVALID_RESIZE}.
     */
    private final float mDragAcrossTwoPanelOpacityMargin;

    private boolean mLeftBorderActive;
    private boolean mRightBorderActive;
    private boolean mTopBorderActive;
    private boolean mBottomBorderActive;

    private boolean mHorizontalResizeActive;
    private boolean mVerticalResizeActive;

    // LC-Note: Whether the finger dragging the left/right handle is at that screen edge.
    private boolean mHorizontalEdgeReached;

    private int mRunningHInc;
    private int mRunningVInc;
    private int mMinHSpan;
    private int mMinVSpan;
    private int mMaxHSpan;
    private int mMaxVSpan;
    private int mDeltaX;
    private int mDeltaY;
    private int mDeltaXAddOn;
    private int mDeltaYAddOn;

    private int mTopTouchRegionAdjustment = 0;
    private int mBottomTouchRegionAdjustment = 0;

    private int[] mWidgetViewWindowPos;
    private final Rect mWidgetViewOldRect = new Rect();
    private final Rect mWidgetViewNewRect = new Rect();
    private final @Nullable LauncherAppWidgetHostView.CellChildViewPreLayoutListener
            mCellChildViewPreLayoutListener;
    private final @NonNull OnLayoutChangeListener mWidgetViewLayoutListener;

    private int mXDown, mYDown;

    public AppWidgetResizeFrame(Context context) {
        this(context, null);
    }

    public AppWidgetResizeFrame(Context context, AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public AppWidgetResizeFrame(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);

        mLauncher = Launcher.getLauncher(context);
        mStateAnnouncer = DragViewStateAnnouncer.createFor(this);

        mCellChildViewPreLayoutListener = FeatureFlags.ENABLE_WIDGET_TRANSITION_FOR_RESIZING.get()
                ? (v, left, top, right, bottom) -> {
                            if (mWidgetViewWindowPos == null) {
                                mWidgetViewWindowPos = new int[2];
                            }
                            v.getLocationInWindow(mWidgetViewWindowPos);
                            mWidgetViewOldRect.set(v.getLeft(), v.getTop(), v.getRight(),
                                    v.getBottom());
                            mWidgetViewNewRect.set(left, top, right, bottom);
                        }
                : null;

        mBackgroundPadding = getResources()
                .getDimensionPixelSize(R.dimen.resize_frame_background_padding);
        mTouchTargetWidth = 2 * mBackgroundPadding;
        mFirstFrameAnimatorHelper = new FirstFrameAnimatorHelper(this);

        for (int i = 0; i < HANDLE_COUNT; i++) {
            mSystemGestureExclusionRects.add(new Rect());
        }

        mDragAcrossTwoPanelOpacityMargin = mLauncher.getResources().getDimensionPixelSize(
                R.dimen.resize_frame_invalid_drag_across_two_panel_opacity_margin);
        mDragLayerRelativeCoordinateHelper = new ViewGroupFocusHelper(mLauncher.getDragLayer());

        mWidgetViewLayoutListener =
                (v, l, t, r, b, oldL, oldT, oldR, oldB) -> setCornerRadiusFromWidget();
    }

    @Override
    protected void onFinishInflate() {
        super.onFinishInflate();

        mDragHandles[INDEX_LEFT] = findViewById(R.id.widget_resize_left_handle);
        mDragHandles[INDEX_TOP] = findViewById(R.id.widget_resize_top_handle);
        mDragHandles[INDEX_RIGHT] = findViewById(R.id.widget_resize_right_handle);
        mDragHandles[INDEX_BOTTOM] = findViewById(R.id.widget_resize_bottom_handle);

        int workspaceAccentColor = ColorTokens.WorkspaceAccentColor.resolveColor(getContext());
        for (int i = 0; i < HANDLE_COUNT; i++) {
            ((ImageView) mDragHandles[i]).setColorFilter(workspaceAccentColor);
        }
    }

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        super.onLayout(changed, l, t, r, b);
        for (int i = 0; i < HANDLE_COUNT; i++) {
            View dragHandle = mDragHandles[i];
            mSystemGestureExclusionRects.get(i).set(dragHandle.getLeft(), dragHandle.getTop(),
                    dragHandle.getRight(), dragHandle.getBottom());
        }
        if (!ATLEAST_Q) return;
        setSystemGestureExclusionRects(mSystemGestureExclusionRects);
    }

    public static void showForWidget(LauncherAppWidgetHostView widget, CellLayout cellLayout) {
        PreferenceManager2 pref2 = PreferenceManager2.getInstance(widget.getContext());
        boolean force = PreferenceCacheExtensionsKt.firstCached(pref2.getForceWidgetResize());
        boolean unlimited = PreferenceCacheExtensionsKt.firstCached(pref2.getWidgetUnlimitedSize());

        // If widget is not added to view hierarchy, we cannot show resize frame at correct location
        if (widget.getParent() == null) {
            return;
        }
        Launcher launcher = Launcher.getLauncher(cellLayout.getContext());
        AbstractFloatingView.closeAllOpenViews(launcher);

        DragLayer dl = launcher.getDragLayer();
        AppWidgetResizeFrame frame = (AppWidgetResizeFrame) launcher.getLayoutInflater()
                .inflate(R.layout.app_widget_resize_frame, dl, false);
        frame.setupForWidget(widget, cellLayout, dl, force, unlimited);
        // Save widget item info as tag on resize frame; so that, the accessibility delegate can
        // attach actions that typically happen on widget (e.g. resize, move) also on the resize
        // frame.
        frame.setTag(widget.getTag());
        frame.setAccessibilityDelegate(launcher.getAccessibilityDelegate());
        frame.setContentDescription(launcher.asContext().getString(R.string.widget_frame_name,
                widget.getContentDescription()));
        ((DragLayer.LayoutParams) frame.getLayoutParams()).customPosition = true;

        frame.addMarginToggle(launcher, widget);
        dl.addView(frame);
        frame.mIsOpen = true;
        frame.post(() -> frame.snapToWidget(false));
    }

    private void applyFreeInsets(Rect target) {
        if (!(mWidgetView.getTag() instanceof com.android.launcher3.model.data.LauncherAppWidgetInfo)
                || !(mWidgetView.getParent() instanceof ShortcutAndWidgetContainer container)) {
            return;
        }
        final com.android.launcher3.model.data.LauncherAppWidgetInfo info =
                (com.android.launcher3.model.data.LauncherAppWidgetInfo) mWidgetView.getTag();
        Rect cell = new Rect();
        container.getCellRectNoInsets(mWidgetView, cell);
        Rect cont = new Rect();
        mDragLayer.getViewRectRelativeToSelf(container, cont);
        cell.offset(cont.left, cont.top);
        // Fork: growing past the own cells may only use space that is really free, so two
        // widgets can share the screen but never overlap.
        for (int i = 0; i < container.getChildCount(); i++) {
            View o = container.getChildAt(i);
            if (o == mWidgetView || o.getVisibility() == GONE) continue;
            CellLayoutLayoutParams olp = (CellLayoutLayoutParams) o.getLayoutParams();
            int ol = olp.x + cont.left, ot = olp.y + cont.top;
            int or = ol + olp.width, ob = ot + olp.height;
            if (target.left >= or || target.right <= ol
                    || target.top >= ob || target.bottom <= ot) {
                continue;
            }
            // Where the neighbour sits relative to the widget's own cells decides which edge
            // gives way. The tolerance keeps a few px of overhang into the next column from
            // turning a neighbour at the side into one "below".
            int tol = Math.round(8 * getResources().getDisplayMetrics().density);
            boolean toLeft = or <= cell.left + tol, toRight = ol >= cell.right - tol;
            boolean over = ob <= cell.top + tol, under = ot >= cell.bottom - tol;
            boolean beside = toLeft || toRight, stacked = over || under;
            boolean horizontal = beside;
            if (beside && stacked) {
                // Diagonal neighbour: take the smaller cut.
                int cutX = toLeft ? or - target.left : target.right - ol;
                int cutY = over ? ob - target.top : target.bottom - ot;
                horizontal = cutX <= cutY;
            }
            if (horizontal) {
                if (toLeft) target.left = Math.max(target.left, or);
                else target.right = Math.min(target.right, ol);
            } else if (stacked) {
                if (over) target.top = Math.max(target.top, ob);
                else target.bottom = Math.min(target.bottom, ot);
            }
        }
        // Keep the widget inside the page vertically so its handles stay reachable.
        int padTop = (info.hasOptionFlag(
                com.android.launcher3.model.data.LauncherAppWidgetInfo.OPTION_NO_MARGIN)
                && container.getParent() instanceof CellLayout pcl) ? pcl.getPaddingTop() : 0;
        target.top = Math.max(target.top, cont.top - padTop);
        // ... and inside the sides of the page (Margem off may use the side padding).
        boolean bleed = padTop > 0 || (info.hasOptionFlag(
                com.android.launcher3.model.data.LauncherAppWidgetInfo.OPTION_NO_MARGIN));
        CellLayout page = container.getParent() instanceof CellLayout p ? p : null;
        target.left = Math.max(target.left,
                cont.left - (bleed && page != null ? page.getPaddingLeft() : 0));
        target.right = Math.min(target.right,
                cont.right + (bleed && page != null ? page.getPaddingRight() : 0));
        // ... and never past the empty strip above the hotseat (the dock would cover it).
        if (mLauncher.getHotseat() != null) {
            Rect hs = new Rect();
            mDragLayer.getViewRectRelativeToSelf(mLauncher.getHotseat(), hs);
            int limit = hs.top - Math.round(4 * getResources().getDisplayMetrics().density);
            target.bottom = Math.min(target.bottom, Math.max(limit, cell.bottom));
        }
        // Fork: never store less than 3/5 of a cell, so a widget can't become a line.
        int minW = mCellLayout.getCellWidth() * 3 / 5, minH = mCellLayout.getCellHeight() * 3 / 5;
        if (target.width() < minW) {
            if (mLeftBorderActive) target.left = target.right - minW;
            else target.right = target.left + minW;
        }
        if (target.height() < minH) {
            if (mTopBorderActive) target.top = target.bottom - minH;
            else target.bottom = target.top + minH;
        }
        info.setInsetPx(com.android.launcher3.model.data.LauncherAppWidgetInfo.INSET_LEFT,
                target.left - cell.left);
        info.setInsetPx(com.android.launcher3.model.data.LauncherAppWidgetInfo.INSET_TOP,
                target.top - cell.top);
        info.setInsetPx(com.android.launcher3.model.data.LauncherAppWidgetInfo.INSET_RIGHT,
                cell.right - target.right);
        info.setInsetPx(com.android.launcher3.model.data.LauncherAppWidgetInfo.INSET_BOTTOM,
                cell.bottom - target.bottom);
        mLauncher.getModelWriter().updateItemInDatabase(info);
        container.setupLp(mWidgetView);
        mWidgetView.requestLayout();
    }

    /** Fork: adds the per-widget "Margem" toggle to the frame. */
    private void addMarginToggle(Launcher launcher, LauncherAppWidgetHostView widget) {
        if (!(widget.getTag() instanceof com.android.launcher3.model.data.LauncherAppWidgetInfo)
                || !(getChildAt(0) instanceof android.widget.FrameLayout root)) {
            return;
        }
        final com.android.launcher3.model.data.LauncherAppWidgetInfo info =
                (com.android.launcher3.model.data.LauncherAppWidgetInfo) widget.getTag();
        final android.widget.TextView btn = new android.widget.TextView(getContext());
        final float d = getResources().getDisplayMetrics().density;
        android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
        bg.setColor(0xCC202124);
        bg.setCornerRadius(24 * d);
        btn.setBackground(bg);
        btn.setTextColor(0xFFFFFFFF);
        btn.setTextSize(14);
        btn.setPadding((int) (16 * d), (int) (8 * d), (int) (16 * d), (int) (8 * d));
        Runnable refresh = () -> btn.setText(info.hasOptionFlag(
                com.android.launcher3.model.data.LauncherAppWidgetInfo.OPTION_NO_MARGIN)
                ? "Margem: desligada" : "Margem: ligada");
        refresh.run();
        btn.setOnClickListener(v -> {
            info.options ^= com.android.launcher3.model.data.LauncherAppWidgetInfo.OPTION_NO_MARGIN;
            launcher.getModelWriter().updateItemInDatabase(info);
            refresh.run();
            mCellLayout.getShortcutsAndWidgets().setupLp(widget);
            widget.requestLayout();
            mCellLayout.requestLayout();
            post(() -> snapToWidget(false));
        });
        android.widget.FrameLayout.LayoutParams lp = new android.widget.FrameLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
                android.view.Gravity.CENTER);
        // Fork: second toggle, to shrink the whole widget instead of squeezing its content.
        final android.widget.TextView scaleBtn = new android.widget.TextView(getContext());
        scaleBtn.setBackground(bg.getConstantState().newDrawable());
        scaleBtn.setTextColor(0xFFFFFFFF);
        scaleBtn.setTextSize(14);
        scaleBtn.setPadding(btn.getPaddingLeft(), btn.getPaddingTop(),
                btn.getPaddingRight(), btn.getPaddingBottom());
        Runnable refreshScale = () -> scaleBtn.setText(
                ShortcutAndWidgetContainer.isProportional(getContext(), info.appWidgetId)
                ? "Proporcional: ligado" : "Proporcional: desligado");
        refreshScale.run();
        scaleBtn.setOnClickListener(v -> {
            ShortcutAndWidgetContainer.setProportional(getContext(), info.appWidgetId,
                    !ShortcutAndWidgetContainer.isProportional(getContext(), info.appWidgetId));
            refreshScale.run();
            widget.requestLayout();
            mCellLayout.requestLayout();
            post(() -> snapToWidget(false));
        });

        android.widget.LinearLayout box = new android.widget.LinearLayout(getContext());
        box.setOrientation(android.widget.LinearLayout.VERTICAL);
        box.setGravity(android.view.Gravity.CENTER_HORIZONTAL);
        box.addView(btn);
        android.widget.LinearLayout.LayoutParams second =
                new android.widget.LinearLayout.LayoutParams(
                        android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
                        android.view.ViewGroup.LayoutParams.WRAP_CONTENT);
        second.topMargin = (int) (8 * d);
        box.addView(scaleBtn, second);
        // Fork: per-widget glass toggle, shown while "Widgets em vidro" is on.
        if (LauncherAppWidgetHostView.isGlassWidgetsOn(getContext())) {
            final android.widget.TextView glassBtn = new android.widget.TextView(getContext());
            glassBtn.setBackground(bg.getConstantState().newDrawable());
            glassBtn.setTextColor(0xFFFFFFFF);
            glassBtn.setTextSize(14);
            glassBtn.setPadding(btn.getPaddingLeft(), btn.getPaddingTop(),
                    btn.getPaddingRight(), btn.getPaddingBottom());
            Runnable refreshGlass = () -> glassBtn.setText(
                    LauncherAppWidgetHostView.isGlassOffForWidget(getContext(), info.appWidgetId)
                    ? "Vidro: desligado" : "Vidro: ligado");
            refreshGlass.run();
            glassBtn.setOnClickListener(v -> {
                LauncherAppWidgetHostView.setGlassOffForWidget(getContext(), info.appWidgetId,
                        !LauncherAppWidgetHostView.isGlassOffForWidget(getContext(),
                                info.appWidgetId));
                refreshGlass.run();
                widget.forkApplyGlass();
            });
            android.widget.LinearLayout.LayoutParams third =
                    new android.widget.LinearLayout.LayoutParams(
                            android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
                            android.view.ViewGroup.LayoutParams.WRAP_CONTENT);
            third.topMargin = (int) (8 * d);
            box.addView(glassBtn, third);
        }
        root.addView(box, lp);
        mMarginButton = box;
    }

    private void setCornerRadiusFromWidget() {
        if (mWidgetView != null && mWidgetView.hasEnforcedCornerRadius()) {
            float enforcedCornerRadius = mWidgetView.getEnforcedCornerRadius();
            ImageView imageView = findViewById(R.id.widget_resize_frame);
            Drawable d = imageView.getDrawable();
            if (d instanceof GradientDrawable) {
                GradientDrawable gd = (GradientDrawable) d.mutate();
                gd.setCornerRadius(enforcedCornerRadius);
            }
        }
    }

    /**
     *  Retrieves the view where accessibility actions happen.
     */
    public View getViewForAccessibility() {
        return mWidgetView;
    }

    private void setupForWidget(LauncherAppWidgetHostView widgetView, CellLayout cellLayout,
            DragLayer dragLayer, boolean force, boolean unlimited) {
        mCellLayout = cellLayout;
        mWidgetView = widgetView;
        LauncherAppWidgetProviderInfo info = (LauncherAppWidgetProviderInfo)
                widgetView.getAppWidgetInfo();
        mDragLayer = dragLayer;
        InvariantDeviceProfile idp = LauncherAppState.getIDP(cellLayout.getContext());

        int resizeMode;
        if (force) {
            resizeMode = AppWidgetProviderInfo.RESIZE_BOTH;
        } else {
            resizeMode = info.resizeMode;
        }


        if (true /* fork: always free sizing */ || unlimited) {
            mMinHSpan = 1;
            mMinVSpan = 1;
            mMaxHSpan = idp.numColumns;
            mMaxVSpan = idp.numRows;
            // If widget is resizable in any direction, make it resizable in both
            if (resizeMode != AppWidgetProviderInfo.RESIZE_NONE) {
                resizeMode = AppWidgetProviderInfo.RESIZE_BOTH;
            }
        } else {
            mMinHSpan = info.minSpanX;
            mMinVSpan = info.minSpanY;
            mMaxHSpan = info.maxSpanX;
            mMaxVSpan = info.maxSpanY;
        }

        LauncherAppWidgetInfo widgetInfoOnView = (LauncherAppWidgetInfo) mWidgetView.getTag();
        // Only show resize handles for the directions in which resizing is possible.

        // on font / display change, the dp/px size of a cell changes, which means, existing spans
        // may be invalid. User should be able to resize to the correct widget size.
        boolean isWidgetVSpanInvalid = widgetInfoOnView.spanY < mMinVSpan;
        // Lawnchair: use the (possibly overridden) resizeMode so force/unlimited resize can
        // show handles even for widgets whose provider declares limited/no resizing.
        mVerticalResizeActive = (resizeMode & AppWidgetProviderInfo.RESIZE_VERTICAL) != 0 && (
                (mMinVSpan < idp.numRows && mMaxVSpan > 1 && mMinVSpan < mMaxVSpan)
                        || isWidgetVSpanInvalid);
        if (!mVerticalResizeActive) {
            mDragHandles[INDEX_TOP].setVisibility(GONE);
            mDragHandles[INDEX_BOTTOM].setVisibility(GONE);
        }

        // on font / display change, the dp/px size of a cell changes, which means, existing spans
        // may be invalid. User should be able to resize to the correct widget size.
        boolean isWidgetHSpanInvalid = widgetInfoOnView.spanX < mMinHSpan;
        // Lawnchair: use the (possibly overridden) resizeMode so force/unlimited resize can
        // show handles even for widgets whose provider declares limited/no resizing.
        mHorizontalResizeActive =
                (resizeMode & AppWidgetProviderInfo.RESIZE_HORIZONTAL) != 0 && (
                        (mMinHSpan < idp.numColumns && mMaxHSpan > 1 && mMinHSpan < mMaxHSpan)
                                || isWidgetHSpanInvalid);
        if (!mHorizontalResizeActive) {
            mDragHandles[INDEX_LEFT].setVisibility(GONE);
            mDragHandles[INDEX_RIGHT].setVisibility(GONE);
        }

        mReconfigureButton = (ImageButton) findViewById(R.id.widget_reconfigure_button);
        if (info.isReconfigurable()) {
            mReconfigureButton.setVisibility(VISIBLE);
            mReconfigureButton.setOnClickListener(view -> {
                mLauncher.setWaitingForResult(
                        PendingRequestArgs.forWidgetInfo(
                                mWidgetView.getAppWidgetId(),
                                // Widget add handler is null since we're reconfiguring an existing
                                // widget.
                                /* widgetHandler= */ null,
                                (ItemInfo) mWidgetView.getTag()));
                mLauncher
                        .getAppWidgetHolder()
                        .startConfigActivity(
                                mLauncher,
                                mWidgetView.getAppWidgetId(),
                                ActivityCodes.REQUEST_RECONFIGURE_APPWIDGET);
            });
            if (!hasSeenReconfigurableWidgetEducationTip()) {
                post(() -> {
                    if (showReconfigurableWidgetEducationTip() != null) {
                        LauncherPrefs.get(getContext()).put(
                                RECONFIGURABLE_WIDGET_EDUCATION_TIP_SEEN, true);
                    }
                });
            }
        }

        if (FeatureFlags.ENABLE_WIDGET_TRANSITION_FOR_RESIZING.get()) {
            mWidgetView.setCellChildViewPreLayoutListener(mCellChildViewPreLayoutListener);
            mWidgetViewOldRect.set(mWidgetView.getLeft(), mWidgetView.getTop(),
                    mWidgetView.getRight(),
                    mWidgetView.getBottom());
            mWidgetViewNewRect.set(mWidgetViewOldRect);
        }

        CellLayoutLayoutParams lp = (CellLayoutLayoutParams) mWidgetView.getLayoutParams();
        ItemInfo widgetInfo = (ItemInfo) mWidgetView.getTag();
        CellPos presenterPos = mLauncher.getCellPosMapper().mapModelToPresenter(widgetInfo);
        lp.setCellX(presenterPos.cellX);
        lp.setTmpCellX(presenterPos.cellX);
        lp.setCellY(presenterPos.cellY);
        lp.setTmpCellY(presenterPos.cellY);
        lp.cellHSpan = widgetInfo.spanX;
        lp.cellVSpan = widgetInfo.spanY;
        lp.isLockedToGrid = true;

        // When we create the resize frame, we first mark all cells as unoccupied. The appropriate
        // cells (same if not resized, or different) will be marked as occupied when the resize
        // frame is dismissed.
        mCellLayout.markCellsAsUnoccupiedForView(mWidgetView);

        mLauncher.getStatsLogManager()
                .logger()
                .withInstanceId(logInstanceId)
                .withItemInfo(widgetInfo)
                .log(LAUNCHER_WIDGET_RESIZE_STARTED);

        setOnKeyListener(this);

        setCornerRadiusFromWidget();
        mWidgetView.addOnLayoutChangeListener(mWidgetViewLayoutListener);
    }

    public boolean beginResizeIfPointInRegion(int x, int y) {
        mLeftBorderActive = (x < mTouchTargetWidth) && mHorizontalResizeActive;
        mRightBorderActive = (x > getWidth() - mTouchTargetWidth) && mHorizontalResizeActive;
        mTopBorderActive = (y < mTouchTargetWidth + mTopTouchRegionAdjustment)
                && mVerticalResizeActive;
        mBottomBorderActive = (y > getHeight() - mTouchTargetWidth + mBottomTouchRegionAdjustment)
                && mVerticalResizeActive;

        boolean anyBordersActive = mLeftBorderActive || mRightBorderActive
                || mTopBorderActive || mBottomBorderActive;

        if (anyBordersActive) {
            mDragHandles[INDEX_LEFT].setAlpha(mLeftBorderActive ? 1.0f : DIMMED_HANDLE_ALPHA);
            mDragHandles[INDEX_RIGHT].setAlpha(mRightBorderActive ? 1.0f :DIMMED_HANDLE_ALPHA);
            mDragHandles[INDEX_TOP].setAlpha(mTopBorderActive ? 1.0f : DIMMED_HANDLE_ALPHA);
            mDragHandles[INDEX_BOTTOM].setAlpha(mBottomBorderActive ? 1.0f : DIMMED_HANDLE_ALPHA);
        }

        // LC-Note: Bound the widget's edge (the frame overhangs it by mBackgroundPadding) so the
        // last column stays reachable; include 0 so an overhanging frame isn't pulled inward.
        if (mLeftBorderActive) {
            mDeltaXRange.setIncludingZero(-getLeft() - mBackgroundPadding,
                    getWidth() - 2 * mTouchTargetWidth);
        } else if (mRightBorderActive) {
            mDeltaXRange.setIncludingZero(2 * mTouchTargetWidth - getWidth(),
                    mDragLayer.getWidth() - getRight() + mBackgroundPadding);
        } else {
            mDeltaXRange.set(0, 0);
        }
        mBaselineX.set(getLeft(), getRight());

        if (mTopBorderActive) {
            mDeltaYRange.set(-getTop(), getHeight() - 2 * mTouchTargetWidth);
        } else if (mBottomBorderActive) {
            mDeltaYRange.set(2 * mTouchTargetWidth - getHeight(), mDragLayer.getHeight() - getBottom());
        } else {
            mDeltaYRange.set(0, 0);
        }
        mBaselineY.set(getTop(), getBottom());

        return anyBordersActive;
    }

    /**
     *  Based on the deltas, we resize the frame.
     */
    public void visualizeResizeForDelta(int deltaX, int deltaY) {
        mDeltaX = mDeltaXRange.clamp(deltaX);
        mDeltaY = mDeltaYRange.clamp(deltaY);

        DragLayer.LayoutParams lp = (DragLayer.LayoutParams) getLayoutParams();
        mDeltaX = mDeltaXRange.clamp(deltaX);
        mBaselineX.applyDelta(mLeftBorderActive, mRightBorderActive, mDeltaX, mTempRange1);
        lp.x = mTempRange1.start;
        lp.width = mTempRange1.size();

        mDeltaY = mDeltaYRange.clamp(deltaY);
        mBaselineY.applyDelta(mTopBorderActive, mBottomBorderActive, mDeltaY, mTempRange1);
        lp.y = mTempRange1.start;
        lp.height = mTempRange1.size();

        // LC-Note: The finger can't travel past the screen edge, see getHSpanIncrement.
        int fingerX = mXDown + deltaX;
        mHorizontalEdgeReached = (mLeftBorderActive && fingerX <= mBackgroundPadding)
                || (mRightBorderActive && fingerX >= mDragLayer.getWidth() - mBackgroundPadding);

        resizeWidgetIfNeeded(false);

        // Handle invalid resize across CellLayouts in the two panel UI.
        if (mCellLayout.getParent() instanceof Workspace) {
            Workspace<?> workspace = (Workspace<?>) mCellLayout.getParent();
            CellLayout pairedCellLayout = workspace.getScreenPair(mCellLayout);
            if (pairedCellLayout != null) {
                Rect focusedCellLayoutBound = sTmpRect;
                mDragLayerRelativeCoordinateHelper.viewToRect(mCellLayout, focusedCellLayoutBound);
                Rect resizeFrameBound = sTmpRect2;
                findViewById(R.id.widget_resize_frame).getGlobalVisibleRect(resizeFrameBound);
                float progress = 1f;
                if (workspace.indexOfChild(pairedCellLayout) < workspace.indexOfChild(mCellLayout)
                        && mDeltaX < 0
                        && resizeFrameBound.left < focusedCellLayoutBound.left) {
                    // Resize from right to left.
                    progress = (mDragAcrossTwoPanelOpacityMargin + mDeltaX)
                            / mDragAcrossTwoPanelOpacityMargin;
                } else if (workspace.indexOfChild(pairedCellLayout)
                                > workspace.indexOfChild(mCellLayout)
                        && mDeltaX > 0
                        && resizeFrameBound.right > focusedCellLayoutBound.right) {
                    // Resize from left to right.
                    progress = (mDragAcrossTwoPanelOpacityMargin - mDeltaX)
                            / mDragAcrossTwoPanelOpacityMargin;
                }
                float alpha = Math.max(MIN_OPACITY_FOR_CELL_LAYOUT_DURING_INVALID_RESIZE, progress);
                float springLoadedProgress = Math.min(1f, 1f - progress);
                updateInvalidResizeEffect(mCellLayout, pairedCellLayout, alpha,
                        springLoadedProgress);
            }
        }

        requestLayout();
    }

    private static int getSpanIncrement(float deltaFrac, boolean startSide) {
        // Fork: span = cells needed to cover the dragged edge; the remainder becomes an inset.
        // Start edges (left/top) move opposite to the end edges, so they round the other way.
        // Fork (free widgets): the widget owns the cells it mostly covers; the remainder is
        // stored as an inset, so a slightly smaller or bigger widget frees or takes no cell.
        return (int) (Math.signum(deltaFrac) * Math.round(Math.abs(deltaFrac)));
    }

    /**
     * LC-Note: Like {@link #getSpanIncrement(float)}, but once the finger hits the screen edge a
     * partial step towards it counts, so the last column stays reachable.
     */
    private int getHSpanIncrement(float deltaFrac) {
        if (true) {
            return getSpanIncrement(deltaFrac, mLeftBorderActive);
        }
        if (mHorizontalEdgeReached) {
            if (mRightBorderActive && deltaFrac > EDGE_RESIZE_THRESHOLD) {
                return Math.max(1, Math.round(deltaFrac));
            }
            if (mLeftBorderActive && deltaFrac < -EDGE_RESIZE_THRESHOLD) {
                return Math.min(-1, Math.round(deltaFrac));
            }
        }
        return getSpanIncrement(deltaFrac, mLeftBorderActive);
    }

    /**
     *  Based on the current deltas, we determine if and how to resize the widget.
     */
    private void resizeWidgetIfNeeded(boolean onDismiss) {
        ViewGroup.LayoutParams wlp = mWidgetView.getLayoutParams();
        if (!(wlp instanceof CellLayoutLayoutParams)) {
            return;
        }
        DeviceProfile dp = mLauncher.getDeviceProfile();
        float xThreshold = mCellLayout.getCellWidth() + dp.cellLayoutBorderSpacePx.x;
        float yThreshold = mCellLayout.getCellHeight() + dp.cellLayoutBorderSpacePx.y;

        // LC-Note: Horizontal steps use the edge-aware increment, see getHSpanIncrement.
        // Fork: the frame sits on the inset widget, but spans are counted from the cell edges.
        int dxEff = mDeltaX;
        int dyEff = mDeltaY;
        if (mWidgetView.getTag() instanceof LauncherAppWidgetInfo wi) {
            if (mLeftBorderActive) dxEff += wi.getInsetPx(LauncherAppWidgetInfo.INSET_LEFT);
            if (mRightBorderActive) dxEff -= wi.getInsetPx(LauncherAppWidgetInfo.INSET_RIGHT);
            if (mTopBorderActive) dyEff += wi.getInsetPx(LauncherAppWidgetInfo.INSET_TOP);
            if (mBottomBorderActive) dyEff -= wi.getInsetPx(LauncherAppWidgetInfo.INSET_BOTTOM);
        }
        int hSpanInc = getHSpanIncrement((dxEff + mDeltaXAddOn) / xThreshold - mRunningHInc);
        int vSpanInc = getSpanIncrement((dyEff + mDeltaYAddOn) / yThreshold - mRunningVInc,
                mTopBorderActive);

        // Fork: closing the frame only commits what is there. The insets folded in above must
        // not be read as one more drag, or each dismiss shrinks the widget again.
        if (onDismiss) {
            hSpanInc = 0;
            vSpanInc = 0;
        }

        if (!onDismiss && (hSpanInc == 0 && vSpanInc == 0)) return;

        mDirectionVector[0] = 0;
        mDirectionVector[1] = 0;

        CellLayoutLayoutParams lp = (CellLayoutLayoutParams) wlp;

        int spanX = lp.cellHSpan;
        int spanY = lp.cellVSpan;
        int cellX = lp.useTmpCoords ? lp.getTmpCellX() : lp.getCellX();
        int cellY = lp.useTmpCoords ? lp.getTmpCellY() : lp.getCellY();

        // Fork: if the requested growth would run into another widget, take as many free
        // cells as possible instead of nothing (the rest becomes an overhang inset).
        final int baseCellX = cellX, baseCellY = cellY, baseSpanX = spanX, baseSpanY = spanY;
        int hSpanDelta;
        int vSpanDelta;
        while (true) {
            mDirectionVector[0] = 0;
            mDirectionVector[1] = 0;
            mTempRange1.set(baseCellX, baseSpanX + baseCellX);
            hSpanDelta = mTempRange1.applyDeltaAndBound(mLeftBorderActive, mRightBorderActive,
                    hSpanInc, mMinHSpan, mMaxHSpan, mCellLayout.getCountX(), mTempRange2);
            cellX = mTempRange2.start;
            spanX = mTempRange2.size();
            if (hSpanDelta != 0) {
                mDirectionVector[0] = mLeftBorderActive ? -1 : 1;
            }

            mTempRange1.set(baseCellY, baseSpanY + baseCellY);
            vSpanDelta = mTempRange1.applyDeltaAndBound(mTopBorderActive, mBottomBorderActive,
                    vSpanInc, mMinVSpan, mMaxVSpan, mCellLayout.getCountY(), mTempRange2);
            cellY = mTempRange2.start;
            spanY = mTempRange2.size();
            if (vSpanDelta != 0) {
                mDirectionVector[1] = mTopBorderActive ? -1 : 1;
            }

            boolean grows = spanX > baseSpanX || spanY > baseSpanY;
            if (!grows || mCellLayout.isRegionVacant(cellX, cellY, spanX, spanY)) {
                break;
            }
            if (spanY > baseSpanY && vSpanInc != 0) {
                vSpanInc += vSpanInc > 0 ? -1 : 1;
            } else if (spanX > baseSpanX && hSpanInc != 0) {
                hSpanInc += hSpanInc > 0 ? -1 : 1;
            } else {
                break;
            }
            if (hSpanInc == 0 && vSpanInc == 0) {
                hSpanDelta = 0;
                vSpanDelta = 0;
                cellX = baseCellX; cellY = baseCellY; spanX = baseSpanX; spanY = baseSpanY;
                break;
            }
        }

        if (!onDismiss && vSpanDelta == 0 && hSpanDelta == 0) return;

        // We always want the final commit to match the feedback, so we make sure to use the
        // last used direction vector when committing the resize / reorder.
        if (onDismiss) {
            mDirectionVector[0] = mLastDirectionVector[0];
            mDirectionVector[1] = mLastDirectionVector[1];
        } else {
            mLastDirectionVector[0] = mDirectionVector[0];
            mLastDirectionVector[1] = mDirectionVector[1];
        }

        // Fork: only take more cells when they are free; otherwise the overhang is stored as a
        // negative inset instead of pushing neighbouring widgets around.
        if ((spanX > lp.cellHSpan || spanY > lp.cellVSpan)
                && !mCellLayout.isRegionVacant(cellX, cellY, spanX, spanY)) {
            mWidgetView.requestLayout();
            return;
        }

        // We don't want to evaluate resize if a widget was pending config activity and was already
        // occupying a space on the screen. This otherwise will cause reorder algorithm evaluate a
        // different location for the widget and cause a jump.
        if (!(mWidgetView instanceof PendingAppWidgetHostView) && mCellLayout.createAreaForResize(
                cellX, cellY, spanX, spanY, mWidgetView, mDirectionVector, onDismiss)) {
            if (mStateAnnouncer != null && (lp.cellHSpan != spanX || lp.cellVSpan != spanY) ) {
                mStateAnnouncer.announce(
                        mLauncher.getString(R.string.widget_resized, spanX, spanY));
            }

            lp.setTmpCellX(cellX);
            lp.setTmpCellY(cellY);
            lp.cellHSpan = spanX;
            lp.cellVSpan = spanY;
            mRunningVInc += vSpanDelta;
            mRunningHInc += hSpanDelta;

            if (!onDismiss) {
                WidgetSizes.updateWidgetSizeRanges(mWidgetView, mLauncher, spanX, spanY);
            }
        }
        mWidgetView.requestLayout();
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();

        // We are done with resizing the widget. Save the widget size & position to LauncherModel
        resizeWidgetIfNeeded(true);
        mLauncher.getStatsLogManager()
                .logger()
                .withInstanceId(logInstanceId)
                .withItemInfo((ItemInfo) mWidgetView.getTag())
                .log(LAUNCHER_WIDGET_RESIZE_COMPLETED);
    }

    private void onTouchUp() {
        DeviceProfile dp = mLauncher.getDeviceProfile();
        int xThreshold = mCellLayout.getCellWidth() + dp.cellLayoutBorderSpacePx.x;
        int yThreshold = mCellLayout.getCellHeight() + dp.cellLayoutBorderSpacePx.y;

        mDeltaXAddOn = mRunningHInc * xThreshold;
        mDeltaYAddOn = mRunningVInc * yThreshold;
        mDeltaX = 0;
        mDeltaY = 0;
        mHorizontalEdgeReached = false; // LC-Note: Reset along with the deltas.

        // Fork: free-size resize. Remember where the user left the edges and store the
        // difference to the covering cells as per-side insets.
        final DragLayer.LayoutParams flp = (DragLayer.LayoutParams) getLayoutParams();
        final Rect target = new Rect(flp.x + mBackgroundPadding, flp.y + mBackgroundPadding,
                flp.x + flp.width - mBackgroundPadding, flp.y + flp.height - mBackgroundPadding);
        applyFreeInsets(target);
        post(() -> snapToWidget(true));
    }

    /**
     * Returns the rect of this view when the frame is snapped around the widget, with the bounds
     * relative to the {@link DragLayer}.
     */
    private void getSnappedRectRelativeToDragLayer(@NonNull Rect out) {
        float scale = mWidgetView.getScaleToFit();
        if (FeatureFlags.ENABLE_WIDGET_TRANSITION_FOR_RESIZING.get()) {
            getViewRectRelativeToDragLayer(out);
        } else {
            mDragLayer.getViewRectRelativeToSelf(mWidgetView, out);
        }

        int width = 2 * mBackgroundPadding + Math.round(scale * out.width());
        int height = 2 * mBackgroundPadding + Math.round(scale * out.height());
        int x = out.left - mBackgroundPadding;
        int y = out.top - mBackgroundPadding;

        out.left = x;
        out.top = y;
        out.right = out.left + width;
        out.bottom = out.top + height;
    }

    private void getViewRectRelativeToDragLayer(@NonNull Rect out) {
        int[] afterPos = getViewPosRelativeToDragLayer();
        out.set(afterPos[0], afterPos[1], afterPos[0] + mWidgetViewNewRect.width(),
                afterPos[1] + mWidgetViewNewRect.height());
    }

    /** Returns the relative x and y values of the widget view after the layout transition */
    private int[] getViewPosRelativeToDragLayer() {
        mDragLayer.getLocationInWindow(sDragLayerLoc);
        int x = sDragLayerLoc[0];
        int y = sDragLayerLoc[1];

        if (mWidgetViewWindowPos == null) {
            mWidgetViewWindowPos = new int[2];
            mWidgetView.getLocationInWindow(mWidgetViewWindowPos);
        }

        int leftOffset = mWidgetViewNewRect.left - mWidgetViewOldRect.left;
        int topOffset = mWidgetViewNewRect.top - mWidgetViewOldRect.top;

        return new int[] {mWidgetViewWindowPos[0] - x + leftOffset,
                mWidgetViewWindowPos[1] - y + topOffset};
    }

    private void snapToWidget(boolean animate) {
        // The widget is guaranteed to be attached to the cell layout at this point, thus setting
        // the transition here
        if (FeatureFlags.ENABLE_WIDGET_TRANSITION_FOR_RESIZING.get()
                && mWidgetView.getLayoutTransition() == null) {
            final LayoutTransition transition = new LayoutTransition();
            transition.setDuration(RESIZE_TRANSITION_DURATION_MS);
            transition.enableTransitionType(LayoutTransition.CHANGING);
            mWidgetView.setLayoutTransition(transition);
        }

        getSnappedRectRelativeToDragLayer(sTmpRect);
        int newWidth = sTmpRect.width();
        int newHeight = sTmpRect.height();
        int newX = sTmpRect.left;
        int newY = sTmpRect.top;

        // We need to make sure the frame's touchable regions lie fully within the bounds of the
        // DragLayer. We allow the actual handles to be clipped, but we shift the touch regions
        // down accordingly to provide a proper touch target.
        if (newY < 0) {
            // In this case we shift the touch region down to start at the top of the DragLayer
            mTopTouchRegionAdjustment = -newY;
        } else {
            mTopTouchRegionAdjustment = 0;
        }
        if (newY + newHeight > mDragLayer.getHeight()) {
            // In this case we shift the touch region up to end at the bottom of the DragLayer
            mBottomTouchRegionAdjustment = -(newY + newHeight - mDragLayer.getHeight());
        } else {
            mBottomTouchRegionAdjustment = 0;
        }

        final DragLayer.LayoutParams lp = (DragLayer.LayoutParams) getLayoutParams();
        final CellLayout pairedCellLayout;
        if (mCellLayout.getParent() instanceof Workspace) {
            Workspace<?> workspace = (Workspace<?>) mCellLayout.getParent();
            pairedCellLayout = workspace.getScreenPair(mCellLayout);
        } else {
            pairedCellLayout = null;
        }
        if (!animate) {
            lp.width = newWidth;
            lp.height = newHeight;
            lp.x = newX;
            lp.y = newY;
            for (int i = 0; i < HANDLE_COUNT; i++) {
                mDragHandles[i].setAlpha(1f);
            }
            if (pairedCellLayout != null) {
                updateInvalidResizeEffect(mCellLayout, pairedCellLayout, /* alpha= */ 1f,
                        /* springLoadedProgress= */ 0f);
            }
            requestLayout();
        } else {
            ObjectAnimator oa = ObjectAnimator.ofPropertyValuesHolder(lp,
                    PropertyValuesHolder.ofInt(LAYOUT_WIDTH, lp.width, newWidth),
                    PropertyValuesHolder.ofInt(LAYOUT_HEIGHT, lp.height, newHeight),
                    PropertyValuesHolder.ofInt(LAYOUT_X, lp.x, newX),
                    PropertyValuesHolder.ofInt(LAYOUT_Y, lp.y, newY));
            mFirstFrameAnimatorHelper.addTo(oa).addUpdateListener(a -> requestLayout());

            AnimatorSet set = new AnimatorSet();
            set.play(oa);
            for (int i = 0; i < HANDLE_COUNT; i++) {
                set.play(mFirstFrameAnimatorHelper.addTo(
                        ObjectAnimator.ofFloat(mDragHandles[i], ALPHA, 1f)));
            }
            if (pairedCellLayout != null) {
                updateInvalidResizeEffect(mCellLayout, pairedCellLayout, /* alpha= */ 1f,
                        /* springLoadedProgress= */ 0f, /* animatorSet= */ set);
            }
            set.setDuration(SNAP_DURATION_MS);
            set.start();
        }

        setFocusableInTouchMode(true);
        requestFocus();
    }

    @Override
    public boolean onKey(View v, int keyCode, KeyEvent event) {
        // Clear the frame and give focus to the widget host view when a directional key is pressed.
        if (shouldConsume(keyCode)) {
            close(false);
            mWidgetView.requestFocus();
            return true;
        }
        return false;
    }

    private boolean handleTouchDown(MotionEvent ev) {
        Rect hitRect = new Rect();
        int x = (int) ev.getX();
        int y = (int) ev.getY();

        getHitRect(hitRect);
        if (hitRect.contains(x, y)) {
            if (beginResizeIfPointInRegion(x - getLeft(), y - getTop())) {
                mXDown = x;
                mYDown = y;
                return true;
            }
        }
        return false;
    }

    private boolean isTouchOnReconfigureButton(MotionEvent ev) {
        int xFrame = (int) ev.getX() - getLeft();
        int yFrame = (int) ev.getY() - getTop();
        mReconfigureButton.getHitRect(sTmpRect);
        if (mReconfigureButton.getVisibility() == VISIBLE && sTmpRect.contains(xFrame, yFrame)) {
            return true;
        }
        if (mMarginButton != null) {
            mMarginButton.getHitRect(sTmpRect);
            return sTmpRect.contains(xFrame, yFrame);
        }
        return false;
    }

    @Override
    public boolean onControllerTouchEvent(MotionEvent ev) {
        int action = ev.getAction();
        int x = (int) ev.getX();
        int y = (int) ev.getY();

        switch (action) {
            case MotionEvent.ACTION_DOWN:
                return handleTouchDown(ev);
            case MotionEvent.ACTION_MOVE:
                visualizeResizeForDelta(x - mXDown, y - mYDown);
                break;
            case MotionEvent.ACTION_CANCEL:
            case MotionEvent.ACTION_UP:
                visualizeResizeForDelta(x - mXDown, y - mYDown);
                onTouchUp();
                mXDown = mYDown = 0;
                break;
        }
        return true;
    }

    @Override
    public boolean onControllerInterceptTouchEvent(MotionEvent ev) {
        if (ev.getAction() == MotionEvent.ACTION_DOWN && handleTouchDown(ev)) {
            return true;
        }
        // Keep the resize frame open but let a click on the reconfigure button fall through to the
        // button's OnClickListener.
        if (isTouchOnReconfigureButton(ev)) {
            return false;
        }
        close(false);
        return false;
    }

    @Override
    protected void handleClose(boolean animate) {
        if (FeatureFlags.ENABLE_WIDGET_TRANSITION_FOR_RESIZING.get()) {
            mWidgetView.clearCellChildViewPreLayoutListener();
            mWidgetView.setLayoutTransition(null);
        }
        mDragLayer.removeView(this);
        mWidgetView.removeOnLayoutChangeListener(mWidgetViewLayoutListener);
    }

    private void updateInvalidResizeEffect(CellLayout cellLayout, CellLayout pairedCellLayout,
            float alpha, float springLoadedProgress) {
        updateInvalidResizeEffect(cellLayout, pairedCellLayout, alpha,
                springLoadedProgress, /* animatorSet= */ null);
    }

    private void updateInvalidResizeEffect(CellLayout cellLayout, CellLayout pairedCellLayout,
            float alpha, float springLoadedProgress, @Nullable AnimatorSet animatorSet) {
        int childCount = pairedCellLayout.getChildCount();
        for (int i = 0; i < childCount; i++) {
            View child = pairedCellLayout.getChildAt(i);
            if (animatorSet != null) {
                animatorSet.play(
                        mFirstFrameAnimatorHelper.addTo(
                                ObjectAnimator.ofFloat(child, ALPHA, alpha)));
            } else {
                child.setAlpha(alpha);
            }
        }
        if (animatorSet != null) {
            animatorSet.play(mFirstFrameAnimatorHelper.addTo(
                    ObjectAnimator.ofFloat(cellLayout, SPRING_LOADED_PROGRESS,
                            springLoadedProgress)));
            animatorSet.play(mFirstFrameAnimatorHelper.addTo(
                    ObjectAnimator.ofFloat(pairedCellLayout, SPRING_LOADED_PROGRESS,
                            springLoadedProgress)));
        } else {
            cellLayout.setSpringLoadedProgress(springLoadedProgress);
            pairedCellLayout.setSpringLoadedProgress(springLoadedProgress);
        }

        boolean shouldShowCellLayoutBorder = springLoadedProgress > 0f;
        if (animatorSet != null) {
            animatorSet.addListener(new AnimatorListenerAdapter() {
                @Override
                public void onAnimationEnd(Animator animator) {
                    cellLayout.setIsDragOverlapping(shouldShowCellLayoutBorder);
                    pairedCellLayout.setIsDragOverlapping(shouldShowCellLayoutBorder);
                }
            });
        } else {
            cellLayout.setIsDragOverlapping(shouldShowCellLayoutBorder);
            pairedCellLayout.setIsDragOverlapping(shouldShowCellLayoutBorder);
        }
    }

    @Override
    protected boolean isOfType(int type) {
        return (type & TYPE_WIDGET_RESIZE_FRAME) != 0;
    }

    /**
     * A mutable class for describing the range of two int values.
     */
    private static class IntRange {

        public int start, end;

        public int clamp(int value) {
            return Utilities.boundToRange(value, start, end);
        }

        public void set(int s, int e) {
            start = s;
            end = e;
        }

        /**
         * LC-Note: Same as {@link #set(int, int)}, but widens the range to contain 0 so that
         * clamping a zero delta never moves the edge.
         */
        public void setIncludingZero(int s, int e) {
            set(Math.min(s, 0), Math.max(e, 0));
        }

        public int size() {
            return end - start;
        }

        /**
         * Moves either the start or end edge (but never both) by {@param delta} and  sets the
         * result in {@param out}
         */
        public void applyDelta(boolean moveStart, boolean moveEnd, int delta, IntRange out) {
            out.start = moveStart ? start + delta : start;
            out.end = moveEnd ? end + delta : end;
        }

        /**
         * Applies delta similar to {@link #applyDelta(boolean, boolean, int, IntRange)},
         * with extra conditions.
         * @param minSize minimum size after with the moving edge should not be shifted any further.
         *                For eg, if delta = -3 when moving the endEdge brings the size to less than
         *                minSize, only delta = -2 will applied
         * @param maxSize maximum size after with the moving edge should not be shifted any further.
         *                For eg, if delta = -3 when moving the endEdge brings the size to greater
         *                than maxSize, only delta = -2 will applied
         * @param maxEnd The maximum value to the end edge (start edge is always restricted to 0)
         * @return the amount of increase when endEdge was moves and the amount of decrease when
         * the start edge was moved.
         */
        public int applyDeltaAndBound(boolean moveStart, boolean moveEnd, int delta,
                int minSize, int maxSize, int maxEnd, IntRange out) {
            applyDelta(moveStart, moveEnd, delta, out);
            if (out.start < 0) {
                out.start = 0;
            }
            if (out.end > maxEnd) {
                out.end = maxEnd;
            }
            if (out.size() < minSize) {
                if (moveStart) {
                    out.start = out.end - minSize;
                } else if (moveEnd) {
                    out.end = out.start + minSize;
                }
            }
            if (out.size() > maxSize) {
                if (moveStart) {
                    out.start = out.end - maxSize;
                } else if (moveEnd) {
                    out.end = out.start + maxSize;
                }
            }
            return moveEnd ? out.size() - size() : size() - out.size();
        }
    }

    /**
     * Returns true only if this utility class handles the key code.
     */
    public static boolean shouldConsume(int keyCode) {
        return (keyCode == KeyEvent.KEYCODE_DPAD_LEFT || keyCode == KeyEvent.KEYCODE_DPAD_RIGHT
                || keyCode == KeyEvent.KEYCODE_DPAD_UP || keyCode == KeyEvent.KEYCODE_DPAD_DOWN
                || keyCode == KeyEvent.KEYCODE_MOVE_HOME || keyCode == KeyEvent.KEYCODE_MOVE_END
                || keyCode == KeyEvent.KEYCODE_PAGE_UP || keyCode == KeyEvent.KEYCODE_PAGE_DOWN);
    }

    @Nullable private ArrowTipView showReconfigurableWidgetEducationTip() {
        Rect rect = new Rect();
        if (!mReconfigureButton.getGlobalVisibleRect(rect)) {
            return null;
        }
        @Px int tipMargin = mLauncher.getResources()
                .getDimensionPixelSize(R.dimen.widget_reconfigure_tip_top_margin);
        return new ArrowTipView(mLauncher, /* isPointingUp= */ true)
                .showAroundRect(
                        getContext().getString(R.string.reconfigurable_widget_education_tip),
                        /* arrowXCoord= */ rect.left + mReconfigureButton.getWidth() / 2,
                        /* rect= */ rect,
                        /* margin= */ tipMargin);
    }

    private boolean hasSeenReconfigurableWidgetEducationTip() {
        return LauncherPrefs.get(getContext()).get(RECONFIGURABLE_WIDGET_EDUCATION_TIP_SEEN)
                || Utilities.isRunningInTestHarness();
    }
}
