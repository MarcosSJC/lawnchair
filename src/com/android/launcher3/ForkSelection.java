package com.android.launcher3;

import static com.android.launcher3.LauncherSettings.Favorites.CONTAINER_DESKTOP;
import static com.android.launcher3.LauncherSettings.Favorites.ITEM_TYPE_APPLICATION;
import static com.android.launcher3.LauncherSettings.Favorites.ITEM_TYPE_DEEP_SHORTCUT;

import android.app.AlertDialog;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import com.android.launcher3.dragndrop.DragLayer;
import com.android.launcher3.folder.FolderIcon;
import com.android.launcher3.model.data.AppInfo;
import com.android.launcher3.model.data.ItemInfo;
import com.android.launcher3.model.data.PrivateSpaceInstallAppButtonInfo;
import com.android.launcher3.model.data.WorkspaceItemInfo;
import com.android.launcher3.pm.UserCache;
import com.android.launcher3.popup.SystemShortcut;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;

import app.lawnchair.ForkHideApps;

/**
 * Fork: selecting several icons at once. On the home screen they can be moved together, put in a
 * folder or removed; in the app drawer they can be added to home, put in a home folder or hidden.
 */
public class ForkSelection {

    /** "Select" entry of the icon long-press menu. */
    public static final SystemShortcut.Factory<Launcher> SHORTCUT =
            (launcher, info, view) -> view instanceof BubbleTextView
                    && (canSelect(info) || (launcher.isInState(LauncherState.ALL_APPS)
                            && canSelectDrawer(launcher, info)))
                    ? new SelectShortcut(launcher, info, view) : null;

    private static class SelectShortcut extends SystemShortcut<Launcher> {
        SelectShortcut(Launcher launcher, ItemInfo info, View view) {
            super(R.drawable.ic_fork_select, R.string.fork_select, launcher, info, view);
        }

        @Override
        public void onClick(View v) {
            AbstractFloatingView.closeAllOpenViews(mTarget);
            mTarget.getForkSelection().start(mItemInfo);
        }
    }

    /** An icon taken off its page while the group is being dragged. */
    private static class Held {
        View view;
        ItemInfo info;
        int screenId, cellX, cellY;
    }

    private final Launcher mLauncher;
    private final LinkedHashSet<Integer> mIds = new LinkedHashSet<>();
    private final List<Held> mHeld = new ArrayList<>();
    /** Drawer selection, keyed by component. */
    private final LinkedHashMap<String, AppInfo> mApps = new LinkedHashMap<>();
    private boolean mActive;
    private boolean mDrawer;
    private View mBar;
    private TextView mCount;

    public ForkSelection(Launcher launcher) {
        mLauncher = launcher;
    }

    public static boolean canSelect(ItemInfo info) {
        return info instanceof WorkspaceItemInfo && info.container == CONTAINER_DESKTOP
                && (info.itemType == ITEM_TYPE_APPLICATION
                        || info.itemType == ITEM_TYPE_DEEP_SHORTCUT);
    }

    public static boolean canSelectDrawer(Launcher launcher, ItemInfo info) {
        return info instanceof AppInfo && !(info instanceof PrivateSpaceInstallAppButtonInfo)
                && !UserCache.INSTANCE.get(launcher).getUserInfo(info.user).isPrivate();
    }

    public boolean isActive() {
        return mActive;
    }

    public boolean isSelected(ItemInfo info) {
        return mActive && !mDrawer && info != null && mIds.contains(info.id);
    }

    /** Whether the drawer (not the home screen) is being selected from. */
    public boolean isDrawer() {
        return mActive && mDrawer;
    }

    public void start(ItemInfo first) {
        end();
        mActive = true;
        mDrawer = first instanceof AppInfo;
        if (mDrawer) {
            mApps.put(key((AppInfo) first), (AppInfo) first);
        } else {
            mIds.add(first.id);
        }
        showBar();
        refresh();
    }

    public void add(ItemInfo info) {
        if (!mActive) return;
        if (mDrawer) {
            if (canSelectDrawer(mLauncher, info)) {
                mApps.put(key((AppInfo) info), (AppInfo) info);
                refresh();
            }
        } else if (canSelect(info) && mIds.add(info.id)) {
            refresh();
        }
    }

    /** Leaves the mode when the launcher goes somewhere the selection does not belong. */
    public void onStateChange(LauncherState state) {
        boolean stays = mDrawer ? state == LauncherState.ALL_APPS
                : state == LauncherState.NORMAL || state == LauncherState.SPRING_LOADED;
        if (!stays) end();
    }

    public void end() {
        if (!mActive) return;
        restoreHeld();
        mActive = false;
        mIds.clear();
        mApps.clear();
        if (mBar != null) {
            mLauncher.getDragLayer().removeView(mBar);
            mBar = null;
        }
        refresh();
    }

    /** A tap while selecting only marks or unmarks. Returns false outside selection mode. */
    public boolean handleClick(View v) {
        if (!mActive) return false;
        if (mDrawer) {
            // Anything that is not an app (a drawer folder, say) keeps working as usual.
            if (!(v.getTag() instanceof ItemInfo info) || !canSelectDrawer(mLauncher, info)) {
                return false;
            }
            if (mApps.remove(key((AppInfo) info)) == null) {
                mApps.put(key((AppInfo) info), (AppInfo) info);
            }
            refresh();
            return true;
        }
        if (v.getTag() instanceof ItemInfo info && canSelect(info)) {
            if (!mIds.remove(info.id)) mIds.add(info.id);
            refresh();
        }
        return true;
    }

    public void drawMark(Canvas canvas, BubbleTextView view, ItemInfo info) {
        if (!mActive || !(mDrawer ? canSelectDrawer(mLauncher, info) : canSelect(info))) return;
        Rect icon = new Rect();
        view.getIconBounds(icon);
        float d = view.getResources().getDisplayMetrics().density;
        float r = 11 * d;
        float cx = icon.right - r * 0.6f, cy = icon.top + r * 0.8f;
        boolean on = mDrawer ? mApps.containsKey(key((AppInfo) info)) : mIds.contains(info.id);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(on ? 0xFF1A73E8 : 0x99202124);
        canvas.drawCircle(cx, cy, r, p);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(2 * d);
        p.setColor(0xFFFFFFFF);
        canvas.drawCircle(cx, cy, r, p);
        if (on) {
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setStrokeWidth(2.5f * d);
            Path tick = new Path();
            tick.moveTo(cx - r * 0.45f, cy);
            tick.lineTo(cx - r * 0.1f, cy + r * 0.35f);
            tick.lineTo(cx + r * 0.5f, cy - r * 0.35f);
            canvas.drawPath(tick, p);
        }
    }

    // ---- group drag ----

    public boolean isGroupDragging() {
        return !mHeld.isEmpty();
    }

    /** Takes the other selected icons off their pages; only the touched one follows the finger. */
    public void onDragStart(DropTarget.DragObject d) {
        if (!mActive || d.dragInfo == null || !mIds.contains(d.dragInfo.id)) return;
        restoreHeld();
        for (View view : selectedViews()) {
            ItemInfo info = (ItemInfo) view.getTag();
            if (info.id == d.dragInfo.id) continue;
            CellLayout page = mLauncher.getWorkspace().getParentCellLayoutForView(view);
            if (page == null) continue;
            Held held = new Held();
            held.view = view;
            held.info = info;
            held.screenId = info.screenId;
            held.cellX = info.cellX;
            held.cellY = info.cellY;
            page.removeView(view);
            mHeld.add(held);
        }
        if (mBar != null) mBar.setVisibility(View.INVISIBLE);
        if (!mHeld.isEmpty() && d.dragView != null) {
            d.dragView.setForkCount(mHeld.size() + 1);
        }
    }

    /** Whether the whole group fits on the page it is being dropped on. */
    public boolean groupFits(CellLayout page) {
        if (mHeld.isEmpty()) return true;
        int free = 0;
        if (!mLauncher.isHotseatLayout(page)) {
            for (int y = 0; y < page.getCountY(); y++) {
                for (int x = 0; x < page.getCountX(); x++) {
                    if (!page.isOccupied(x, y)) free++;
                }
            }
        }
        if (free >= mHeld.size() + 1) return true;
        Toast.makeText(mLauncher, mLauncher.isHotseatLayout(page)
                ? "O grupo não pode ir para a dock"
                : "Não há espaço para todos nesta página", Toast.LENGTH_SHORT).show();
        return false;
    }

    /** The touched icon landed at target: put the others in the free cells that follow it. */
    public void onGroupDropped(CellLayout page, int screenId, int[] target, boolean sameSpot) {
        if (mHeld.isEmpty()) return;
        if (sameSpot) {
            restoreHeld();
            return;
        }
        // Nearest free cells first; on a tie, the same row and then left to right.
        List<int[]> free = new ArrayList<>();
        for (int y = 0; y < page.getCountY(); y++) {
            for (int x = 0; x < page.getCountX(); x++) {
                if (!page.isOccupied(x, y) && (x != target[0] || y != target[1])) {
                    free.add(new int[] {x, y});
                }
            }
        }
        free.sort(java.util.Comparator
                .<int[]>comparingInt(c -> (c[0] - target[0]) * (c[0] - target[0])
                        + (c[1] - target[1]) * (c[1] - target[1]))
                .thenComparingInt(c -> Math.abs(c[1] - target[1]))
                .thenComparingInt(c -> c[0]));
        for (int[] cell : free) {
            if (mHeld.isEmpty()) break;
            Held held = mHeld.remove(0);
            place(held, screenId, cell[0], cell[1]);
            mLauncher.getModelWriter().modifyItemInDatabase(held.info, CONTAINER_DESKTOP,
                    screenId, cell[0], cell[1], 1, 1);
        }
        restoreHeld();
        end();
    }

    public void onDragFinished() {
        restoreHeld();
        if (mBar != null) mBar.setVisibility(View.VISIBLE);
        refresh();
    }

    private void restoreHeld() {
        for (Held held : mHeld) {
            place(held, held.screenId, held.cellX, held.cellY);
        }
        mHeld.clear();
    }

    private void place(Held held, int screenId, int x, int y) {
        mLauncher.getWorkspace().addInScreen(
                held.view, CONTAINER_DESKTOP, screenId, x, y, 1, 1);
    }

    // ---- actions ----

    private void makeFolder() {
        List<View> views = selectedViews();
        if (views.size() < 2) {
            Toast.makeText(mLauncher, "Marque pelo menos 2 apps", Toast.LENGTH_SHORT).show();
            return;
        }
        Workspace<?> workspace = mLauncher.getWorkspace();
        // The folder takes the place of a selected icon, on the visible page if there is one.
        View anchor = views.get(0);
        CellLayout current = (CellLayout) workspace.getPageAt(workspace.getCurrentPage());
        for (View view : views) {
            if (workspace.getParentCellLayoutForView(view) == current) {
                anchor = view;
                break;
            }
        }
        ItemInfo at = (ItemInfo) anchor.getTag();
        CellLayout page = workspace.getParentCellLayoutForView(anchor);
        int screenId = at.screenId, x = at.cellX, y = at.cellY;
        List<ItemInfo> infos = new ArrayList<>();
        for (View view : views) {
            infos.add((ItemInfo) view.getTag());
            CellLayout parent = workspace.getParentCellLayoutForView(view);
            if (parent != null) parent.removeView(view);
        }
        end();
        FolderIcon folder = mLauncher.addFolder(page, CONTAINER_DESKTOP, screenId, x, y);
        for (ItemInfo info : infos) {
            info.cellX = -1;
            info.cellY = -1;
            folder.getFolder().addFolderContent(info);
        }
    }

    private void confirmRemove() {
        List<View> views = selectedViews();
        if (views.isEmpty()) return;
        new AlertDialog.Builder(mLauncher, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setMessage("Remover " + views.size() + " ícone(s) da tela inicial?"
                        + " Os apps continuam instalados.")
                .setNegativeButton("Cancelar", null)
                .setPositiveButton("Remover", (dialog, which) -> {
                    end();
                    for (View view : views) {
                        mLauncher.removeItem(view, (ItemInfo) view.getTag(), true,
                                "fork multi remove");
                    }
                })
                .show();
    }

    // ---- drawer actions ----

    private static String key(AppInfo info) {
        return info.toComponentKey().toString();
    }

    /** Free home cells as {screenId, x, y}, from the current page on. */
    private List<int[]> freeHomeCells(int needed) {
        Workspace<?> workspace = mLauncher.getWorkspace();
        int pages = workspace.getChildCount(), current = workspace.getCurrentPage();
        List<int[]> cells = new ArrayList<>();
        for (int i = 0; i < pages && cells.size() < needed; i++) {
            int screenId = workspace.getScreenIdForPageIndex((current + i) % pages);
            CellLayout page = screenId < 0 ? null : workspace.getScreenWithId(screenId);
            if (page == null) continue;
            for (int y = 0; y < page.getCountY() && cells.size() < needed; y++) {
                for (int x = 0; x < page.getCountX() && cells.size() < needed; x++) {
                    if (!page.isOccupied(x, y)) cells.add(new int[] {screenId, x, y});
                }
            }
        }
        if (cells.size() < needed) {
            Toast.makeText(mLauncher, "Não há espaço na tela inicial. Crie uma página.",
                    Toast.LENGTH_LONG).show();
        }
        return cells;
    }

    private void showHomePage(int screenId) {
        Workspace<?> workspace = mLauncher.getWorkspace();
        mLauncher.getStateManager().goToState(LauncherState.NORMAL);
        workspace.snapToPage(workspace.indexOfChild(workspace.getScreenWithId(screenId)));
    }

    private void addToHome() {
        List<AppInfo> apps = new ArrayList<>(mApps.values());
        if (apps.isEmpty()) return;
        List<int[]> cells = freeHomeCells(apps.size());
        if (cells.size() < apps.size()) return;
        end();
        Workspace<?> workspace = mLauncher.getWorkspace();
        for (int i = 0; i < apps.size(); i++) {
            int[] cell = cells.get(i);
            WorkspaceItemInfo item = apps.get(i).makeWorkspaceItem(mLauncher);
            View view = mLauncher.getItemInflater().inflateItem(
                    item, workspace.getScreenWithId(cell[0]), CONTAINER_DESKTOP);
            mLauncher.getModelWriter().addItemToDatabase(
                    item, CONTAINER_DESKTOP, cell[0], cell[1], cell[2]);
            workspace.addInScreen(view, item);
        }
        showHomePage(cells.get(0)[0]);
    }

    private void makeDrawerFolder() {
        List<AppInfo> apps = new ArrayList<>(mApps.values());
        if (apps.size() < 2) {
            Toast.makeText(mLauncher, "Marque pelo menos 2 apps", Toast.LENGTH_SHORT).show();
            return;
        }
        List<int[]> cells = freeHomeCells(1);
        if (cells.isEmpty()) return;
        end();
        int[] cell = cells.get(0);
        FolderIcon folder = mLauncher.addFolder(mLauncher.getWorkspace().getScreenWithId(cell[0]),
                CONTAINER_DESKTOP, cell[0], cell[1], cell[2]);
        for (AppInfo app : apps) {
            folder.getFolder().addFolderContent(app.makeWorkspaceItem(mLauncher));
        }
        showHomePage(cell[0]);
    }

    private void confirmHide() {
        List<String> keys = new ArrayList<>(mApps.keySet());
        if (keys.isEmpty()) return;
        new AlertDialog.Builder(mLauncher, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setMessage("Ocultar " + keys.size() + " app(s) da gaveta? Para mostrar de novo:"
                        + " Configurações da tela inicial > Gaveta de aplicativos > Aplicativos ocultos.")
                .setNegativeButton("Cancelar", null)
                .setPositiveButton("Ocultar", (dialog, which) -> {
                    end();
                    ForkHideApps.hide(mLauncher, keys);
                })
                .show();
    }

    // ---- ui ----

    private List<View> selectedViews() {
        List<View> views = new ArrayList<>();
        for (int id : mIds) {
            View view = mLauncher.getWorkspace().getViewByItemId(id);
            if (view != null && view.getTag() instanceof ItemInfo info && canSelect(info)) {
                views.add(view);
            }
        }
        return views;
    }

    private void refresh() {
        invalidateIcons(mLauncher.getDragLayer());
        if (mCount != null) mCount.setText(String.valueOf(mDrawer ? mApps.size() : mIds.size()));
    }

    private static void invalidateIcons(View view) {
        if (view instanceof BubbleTextView) view.invalidate();
        if (view instanceof ViewGroup group) {
            for (int i = 0; i < group.getChildCount(); i++) invalidateIcons(group.getChildAt(i));
        }
    }

    private TextView pill(String text, int color) {
        float d = mLauncher.getResources().getDisplayMetrics().density;
        TextView v = new TextView(mLauncher);
        v.setText(text);
        v.setTextColor(0xFFFFFFFF);
        v.setTextSize(14);
        v.setGravity(Gravity.CENTER);
        v.setMinWidth((int) (28 * d));
        v.setPadding((int) (10 * d), (int) (8 * d), (int) (10 * d), (int) (8 * d));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(color);
        bg.setCornerRadius(24 * d);
        v.setBackground(bg);
        return v;
    }

    private TextView action(String text, Runnable run) {
        TextView v = pill(text, 0xFF3C4043);
        v.setOnClickListener(clicked -> run.run());
        return v;
    }

    private void showBar() {
        if (mBar != null) return;
        float d = mLauncher.getResources().getDisplayMetrics().density;
        LinearLayout bar = new LinearLayout(mLauncher);
        bar.setGravity(Gravity.CENTER);
        bar.setClickable(true);
        bar.setPadding((int) (8 * d), (int) (10 * d), (int) (8 * d), (int) (10 * d));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xF2202124);
        bg.setCornerRadius(32 * d);
        bar.setBackground(bg);
        mCount = pill("1", 0xFF1A73E8);
        List<View> children = new ArrayList<>();
        children.add(mCount);
        if (mDrawer) {
            children.add(action("Adicionar", this::addToHome));
            children.add(action("Criar pasta", this::makeDrawerFolder));
            children.add(action("Ocultar", this::confirmHide));
        } else {
            children.add(action("Criar pasta", this::makeFolder));
            children.add(action("Remover", this::confirmRemove));
        }
        children.add(action("Cancelar", this::end));
        for (View child : children) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.setMarginStart((int) (3 * d));
            lp.setMarginEnd((int) (3 * d));
            bar.addView(child, lp);
        }
        DragLayer.LayoutParams lp = new DragLayer.LayoutParams(
                DragLayer.LayoutParams.WRAP_CONTENT, DragLayer.LayoutParams.WRAP_CONTENT);
        lp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
        lp.bottomMargin = (int) (24 * d);
        mLauncher.getDragLayer().addView(bar, lp);
        mBar = bar;
    }
}
