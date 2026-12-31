package com.android.launcher3;

import static com.android.launcher3.LauncherSettings.Favorites.CONTAINER_DESKTOP;
import static com.android.launcher3.LauncherSettings.Favorites.ITEM_TYPE_APPLICATION;
import static com.android.launcher3.LauncherSettings.Favorites.ITEM_TYPE_DEEP_SHORTCUT;

import android.app.AlertDialog;
import android.content.pm.ApplicationInfo;
import android.content.pm.LauncherActivityInfo;
import android.content.pm.LauncherApps;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import com.android.launcher3.dragndrop.DragLayer;
import com.android.launcher3.folder.Folder;
import com.android.launcher3.folder.FolderIcon;
import com.android.launcher3.model.data.AppInfo;
import com.android.launcher3.model.data.ItemInfo;
import com.android.launcher3.model.data.PrivateSpaceInstallAppButtonInfo;
import com.android.launcher3.model.data.WorkspaceItemInfo;
import com.android.launcher3.pm.UserCache;
import com.android.launcher3.popup.SystemShortcut;
import com.android.launcher3.util.Themes;
import com.android.launcher3.views.BaseDragLayer;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;

import app.lawnchair.ForkDrawerActions;

/**
 * Fork: selecting several icons at once. On the home screen they can be moved together, put in a
 * folder or removed; in the app drawer they can be added to home, put in a drawer folder or hidden.
 */
public class ForkSelection {

    /** "Select" entry of the icon long-press menu. */
    public static final SystemShortcut.Factory<Launcher> SHORTCUT =
            (launcher, info, view) -> view instanceof BubbleTextView
                    && (canSelect(info) || inHomeFolder(info, view)
                            || (launcher.isInState(LauncherState.ALL_APPS)
                                    && canSelectDrawer(launcher, info)))
                    ? new SelectShortcut(launcher, info, view) : null;

    private static class SelectShortcut extends SystemShortcut<Launcher> {
        SelectShortcut(Launcher launcher, ItemInfo info, View view) {
            super(R.drawable.ic_fork_select, R.string.fork_select, launcher, info, view);
        }

        @Override
        public void onClick(View v) {
            // Selected from an open drawer folder: keep the folder open and select inside it.
            Folder folder = drawerFolderOf(mOriginalView);
            if (folder != null) {
                AbstractFloatingView.closeOpenViews(mTarget, true,
                        AbstractFloatingView.TYPE_ACTION_POPUP);
                mTarget.getForkSelection().startInFolder(folder, mItemInfo);
                return;
            }
            // Selected from an open home folder: same, to take several out at once.
            if (inHomeFolder(mItemInfo, mOriginalView)) {
                AbstractFloatingView.closeOpenViews(mTarget, true,
                        AbstractFloatingView.TYPE_ACTION_POPUP);
                mTarget.getForkSelection().startInHomeFolder(folderOf(mOriginalView), mItemInfo);
                return;
            }
            AbstractFloatingView.closeAllOpenViews(mTarget);
            mTarget.getForkSelection().start(mItemInfo);
        }
    }

    /** "Add to folder" entry of the drawer long-press menu. */
    public static final SystemShortcut.Factory<Launcher> ADD_TO_FOLDER =
            (launcher, info, view) -> view instanceof BubbleTextView
                    && launcher.isInState(LauncherState.ALL_APPS)
                    && canSelectDrawer(launcher, info)
                    ? new AddToFolderShortcut(launcher, info, view) : null;

    private static class AddToFolderShortcut extends SystemShortcut<Launcher> {
        AddToFolderShortcut(Launcher launcher, ItemInfo info, View view) {
            super(R.drawable.ic_fork_add_to_folder, R.string.fork_add_to_folder,
                    launcher, info, view);
        }

        @Override
        public void onClick(View v) {
            AbstractFloatingView.closeAllOpenViews(mTarget);
            ForkDrawerActions.pickFolder(mTarget,
                    Collections.singletonList(key((com.android.launcher3.model.data.AppInfo) mItemInfo)));
        }
    }

    /** "Remove from folder" entry of the menu of an icon inside a folder (home or drawer). */
    public static final SystemShortcut.Factory<Launcher> REMOVE_FROM_FOLDER =
            (launcher, info, view) -> view instanceof BubbleTextView
                    && (inHomeFolder(info, view) || (info instanceof AppInfo
                            && drawerFolderOf(view) != null
                            && drawerFolderOf(view).mInfo.id != ItemInfo.NO_ID))
                    ? new RemoveFromFolderShortcut(launcher, info, view) : null;

    private static class RemoveFromFolderShortcut extends SystemShortcut<Launcher> {
        RemoveFromFolderShortcut(Launcher launcher, ItemInfo info, View view) {
            super(R.drawable.ic_fork_remove_from_folder, R.string.fork_remove_from_folder,
                    launcher, info, view);
        }

        @Override
        public void onClick(View v) {
            AbstractFloatingView.closeOpenViews(mTarget, true,
                    AbstractFloatingView.TYPE_ACTION_POPUP);
            Folder folder = folderOf(mOriginalView);
            if (folder == null) return;
            if (folder.isInAppDrawer()) {
                int left = folder.mInfo.getContents().size() - 1;
                folder.close(true);
                ForkDrawerActions.removeFromFolder(mTarget, folder.mInfo.id,
                        Collections.singletonList(key((com.android.launcher3.model.data.AppInfo) mItemInfo)), left);
            } else if (mItemInfo instanceof WorkspaceItemInfo item) {
                moveOutOfFolder(mTarget, folder, Collections.singletonList(item));
            }
        }
    }

    /** Whether the icon is an app or shortcut inside an open home-screen folder. */
    private static boolean inHomeFolder(ItemInfo info, View view) {
        Folder folder = folderOf(view);
        return folder != null && !folder.isInAppDrawer() && info instanceof WorkspaceItemInfo
                && info.container == folder.mInfo.id
                && (info.itemType == ITEM_TYPE_APPLICATION
                        || info.itemType == ITEM_TYPE_DEEP_SHORTCUT);
    }

    private static Folder folderOf(View view) {
        for (Object parent = view; parent instanceof View child; parent = child.getParent()) {
            if (child instanceof Folder folder) return folder;
        }
        return null;
    }

    /**
     * Takes icons out of a home-screen folder and puts them in free cells of the home screen,
     * starting at the folder's page. Icons with no free cell anywhere stay in the folder.
     */
    static void moveOutOfFolder(Launcher launcher, Folder folder, List<WorkspaceItemInfo> items) {
        Workspace<?> workspace = launcher.getWorkspace();
        com.android.launcher3.util.IntArray order = workspace.getScreenOrder();
        if (order.size() == 0) return;
        int startScreen = folder.mInfo.container == CONTAINER_DESKTOP
                ? folder.mInfo.screenId : workspace.getScreenIdForPageIndex(
                        workspace.getCurrentPage());
        int start = Math.max(0, order.indexOf(startScreen));
        List<ItemInfo> moved = new ArrayList<>();
        int firstScreen = -1;
        int[] cell = new int[2];
        int page = 0;
        for (WorkspaceItemInfo item : items) {
            CellLayout layout = null;
            int screenId = -1;
            for (; page < order.size(); page++) {
                screenId = order.get((start + page) % order.size());
                // Negative ids are temporary pages (the empty page at the end): never save there.
                CellLayout candidate = screenId < 0 ? null : workspace.getScreenWithId(screenId);
                if (candidate != null && candidate.findCellForSpan(cell, 1, 1)) {
                    layout = candidate;
                    break;
                }
            }
            if (layout == null) break;
            // Inflate first: an icon that cannot be shown stays in the folder, in memory and in
            // the database alike.
            View icon = launcher.getItemInflater().inflateItem(item, layout);
            if (icon == null) continue;
            launcher.getModelWriter().moveItemInDatabase(item, CONTAINER_DESKTOP, screenId,
                    cell[0], cell[1]);
            workspace.addInScreen(icon, item);
            moved.add(item);
            if (firstScreen < 0) firstScreen = screenId;
        }
        if (moved.size() < items.size()) {
            Toast.makeText(launcher, "Sem espaço livre na tela inicial para todos os ícones",
                    Toast.LENGTH_SHORT).show();
        }
        if (moved.isEmpty()) return;
        folder.removeFolderContent(true, moved.toArray(new ItemInfo[0]));
        if (folder.isOpen()) folder.close(true);
        int index = workspace.getPageIndexForScreenId(firstScreen);
        if (index >= 0 && index != workspace.getCurrentPage()) workspace.snapToPage(index);
        Toast.makeText(launcher, moved.size() == 1 ? "Removido da pasta"
                : moved.size() + " ícones removidos da pasta", Toast.LENGTH_SHORT).show();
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
    /** Drawer folder the marked apps will go to, or NO_ID for a plain drawer selection. */
    private int mAddToFolder = ItemInfo.NO_ID;
    private View mBar;
    private LinearLayout mActions;
    private TextView mCount;
    /** Open drawer folder being selected from, or null. */
    private Folder mFolder;

    private static Folder drawerFolderOf(View view) {
        for (Object parent = view; parent instanceof View child; parent = child.getParent()) {
            if (child instanceof Folder folder) {
                return folder.isInAppDrawer() ? folder : null;
            }
        }
        return null;
    }

    private void startInFolder(Folder folder, ItemInfo first) {
        end();
        if (!(first instanceof AppInfo app)) return;
        mActive = true;
        mDrawer = true;
        mFolder = folder;
        mApps.put(key(app), app);
        showBar();
        refresh();
    }

    private void startInHomeFolder(Folder folder, ItemInfo first) {
        end();
        if (folder == null) return;
        mActive = true;
        mDrawer = false;
        mFolder = folder;
        mIds.add(first.id);
        showBar();
        refresh();
    }

    /** What can be marked right now (home page, home folder or drawer). */
    private boolean selectable(ItemInfo info) {
        if (mDrawer) return canSelectDrawer(mLauncher, info);
        if (mFolder != null) {
            return info instanceof WorkspaceItemInfo && info.container == mFolder.mInfo.id
                    && (info.itemType == ITEM_TYPE_APPLICATION
                            || info.itemType == ITEM_TYPE_DEEP_SHORTCUT);
        }
        return canSelect(info);
    }

    private void removeSelectedFromHomeFolder() {
        List<WorkspaceItemInfo> items = new ArrayList<>();
        for (ItemInfo info : mFolder.mInfo.getContents()) {
            if (mIds.contains(info.id) && info instanceof WorkspaceItemInfo item) items.add(item);
        }
        if (items.isEmpty()) {
            Toast.makeText(mLauncher, "Marque os ícones para remover", Toast.LENGTH_SHORT).show();
            return;
        }
        Folder folder = mFolder;
        end();
        moveOutOfFolder(mLauncher, folder, items);
    }

    public boolean isSelectingIn(Folder folder) {
        return mActive && mFolder == folder;
    }

    /** Whether a touch is on the selection card, so the open folder must not take it. */
    public boolean isOverBar(BaseDragLayer<?> dragLayer, MotionEvent ev) {
        return mActive && mBar != null && dragLayer.isEventOverView(mBar, ev);
    }

    private void removeFromFolder() {
        List<String> keys = new ArrayList<>(mApps.keySet());
        if (keys.isEmpty() || mFolder == null) {
            Toast.makeText(mLauncher, "Marque os apps para remover", Toast.LENGTH_SHORT).show();
            return;
        }
        Folder folder = mFolder;
        int folderId = folder.mInfo.id;
        int left = folder.mInfo.getContents().size() - keys.size();
        end();
        folder.close(true);
        ForkDrawerActions.removeFromFolder(mLauncher, folderId, keys, left);
    }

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

    /** Selects apps in the drawer to put them in an existing folder. */
    public void startAdding(int folderId) {
        end();
        mActive = true;
        mDrawer = true;
        mAddToFolder = folderId;
        showBar();
        refresh();
    }

    private void addToFolder() {
        List<String> keys = new ArrayList<>(mApps.keySet());
        if (keys.isEmpty()) {
            Toast.makeText(mLauncher, "Marque os apps para adicionar", Toast.LENGTH_SHORT).show();
            return;
        }
        int folderId = mAddToFolder;
        end();
        ForkDrawerActions.addToFolder(mLauncher, folderId, keys);
    }

    public void add(ItemInfo info) {
        if (!mActive) return;
        if (mDrawer) {
            if (canSelectDrawer(mLauncher, info)) {
                mApps.put(key((AppInfo) info), (AppInfo) info);
                refresh();
            }
        } else if (selectable(info) && mIds.add(info.id)) {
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
        mAddToFolder = ItemInfo.NO_ID;
        mFolder = null;
        if (mBar != null) {
            mLauncher.getDragLayer().removeView(mBar);
            mBar = null;
            mActions = null;
        }
        mLauncher.getAppsView().setForkBottomSpace(0);
        refresh();
    }

    /** A tap while selecting only marks or unmarks. Returns false outside selection mode. */
    public boolean handleClick(View v) {
        if (!mActive) return false;
        if (mDrawer) {
            // Anything that is not an app (a drawer folder, say) keeps working as usual.
            if (!(v.getTag() instanceof ItemInfo info) || !canSelectDrawer(mLauncher, info)
                    || (mFolder != null && drawerFolderOf(v) != mFolder)) {
                return false;
            }
            if (mApps.remove(key((AppInfo) info)) == null) {
                mApps.put(key((AppInfo) info), (AppInfo) info);
            }
            refresh();
            return true;
        }
        if (v.getTag() instanceof ItemInfo info && selectable(info)) {
            if (!mIds.remove(info.id)) mIds.add(info.id);
            refresh();
        }
        return true;
    }

    public void drawMark(Canvas canvas, BubbleTextView view, ItemInfo info) {
        if (!mActive || !selectable(info)) return;
        if (mFolder != null && folderOf(view) != mFolder) return;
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

    /** A folder inside the drawer itself. */
    private void makeDrawerFolder() {
        List<String> keys = new ArrayList<>(mApps.keySet());
        if (keys.size() < 2) {
            Toast.makeText(mLauncher, "Marque pelo menos 2 apps", Toast.LENGTH_SHORT).show();
            return;
        }
        if (!ForkDrawerActions.supportsFolders(mLauncher)) {
            Toast.makeText(mLauncher, "Pastas só funcionam no estilo Padrão da gaveta",
                    Toast.LENGTH_LONG).show();
            return;
        }
        EditText name = new EditText(mLauncher);
        name.setSingleLine();
        name.setText("Pasta");
        name.setSelectAllOnFocus(true);
        new AlertDialog.Builder(mLauncher, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Nome da pasta")
                .setView(name)
                .setNegativeButton("Cancelar", null)
                .setPositiveButton("Criar", (dialog, which) -> {
                    String title = name.getText().toString().trim();
                    end();
                    ForkDrawerActions.createFolder(
                            mLauncher, title.isEmpty() ? "Pasta" : title, keys);
                })
                .show();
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
                    ForkDrawerActions.hide(mLauncher, keys);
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
        if (pruneMissing() && mIds.isEmpty()) {
            end();
            return;
        }
        invalidateIcons(mLauncher.getDragLayer());
        if (mCount != null) {
            int count = mDrawer ? mApps.size() : mIds.size();
            mCount.setText(count == 1 ? "1 selecionado" : count + " selecionados");
        }
        fillActions();
    }

    /**
     * Drops marked icons that are gone (removed, uninstalled, dragged out), so the count matches
     * what the actions will act on. Returns whether any was dropped.
     */
    private boolean pruneMissing() {
        if (!mActive || mDrawer || !mHeld.isEmpty() || mIds.isEmpty()) return false;
        if (mFolder != null) {
            java.util.Set<Integer> inFolder = new java.util.HashSet<>();
            for (ItemInfo info : mFolder.mInfo.getContents()) inFolder.add(info.id);
            return mIds.removeIf(id -> !inFolder.contains(id));
        }
        return mIds.removeIf(id -> {
            View view = mLauncher.getWorkspace().getViewByItemId(id);
            return view == null || !(view.getTag() instanceof ItemInfo info) || !canSelect(info);
        });
    }

    private static void invalidateIcons(View view) {
        if (view instanceof BubbleTextView) view.invalidate();
        if (view instanceof ViewGroup group) {
            for (int i = 0; i < group.getChildCount(); i++) invalidateIcons(group.getChildAt(i));
        }
    }

    /** One button of the selection card: an outline icon with a short label under it. */
    private View action(int icon, String text, Runnable run) {
        float d = mLauncher.getResources().getDisplayMetrics().density;
        int color = Themes.getAttrColor(mLauncher, R.attr.popupTextColor);
        LinearLayout item = new LinearLayout(mLauncher);
        item.setOrientation(LinearLayout.VERTICAL);
        item.setGravity(Gravity.CENTER_HORIZONTAL);
        item.setPadding((int) (4 * d), (int) (10 * d), (int) (4 * d), (int) (6 * d));
        ImageView image = new ImageView(mLauncher);
        if (icon != 0) {
            image.setImageResource(icon);
            image.setImageTintList(ColorStateList.valueOf(color));
        }
        item.addView(image, new LinearLayout.LayoutParams((int) (24 * d), (int) (24 * d)));
        TextView label = new TextView(mLauncher);
        label.setText(text);
        label.setTextColor(color);
        label.setTextSize(12);
        label.setGravity(Gravity.CENTER);
        label.setMaxLines(2);
        label.setPadding(0, (int) (6 * d), 0, 0);
        item.addView(label);
        item.setBackground(ripple(d));
        item.setContentDescription(text);
        item.setOnClickListener(clicked -> run.run());
        return item;
    }

    private Drawable ripple(float d) {
        GradientDrawable mask = new GradientDrawable();
        mask.setColor(0xFFFFFFFF);
        mask.setCornerRadius(18 * d);
        return new RippleDrawable(ColorStateList.valueOf(0x33808080), null, mask);
    }

    /** Puts the marked apps in a folder picked from a list; cancelling keeps them marked. */
    private void addToChosenFolder() {
        if (mApps.isEmpty()) {
            Toast.makeText(mLauncher, "Marque os apps para adicionar", Toast.LENGTH_SHORT).show();
            return;
        }
        ForkDrawerActions.pickFolder(mLauncher, new ArrayList<>(mApps.keySet()), this::end);
    }

    /** A card in the style of the long-press menu: what is selected, then what to do with it. */
    private void showBar() {
        if (mBar != null) return;
        float d = mLauncher.getResources().getDisplayMetrics().density;
        int color = Themes.getAttrColor(mLauncher, R.attr.popupTextColor);
        LinearLayout bar = new LinearLayout(mLauncher);
        bar.setOrientation(LinearLayout.VERTICAL);
        bar.setClickable(true);
        bar.setPadding((int) (8 * d), (int) (6 * d), (int) (8 * d), (int) (8 * d));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Themes.getAttrColor(mLauncher, R.attr.popupColorPrimary));
        bg.setCornerRadius(28 * d);
        bar.setBackground(bg);
        // Above the open folder, which may reach the bottom of the screen.
        bar.setElevation((mFolder != null ? 32 : 8) * d);

        LinearLayout header = new LinearLayout(mLauncher);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding((int) (12 * d), 0, 0, 0);
        mCount = new TextView(mLauncher);
        mCount.setTextColor(color);
        mCount.setTextSize(15);
        mCount.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        header.addView(mCount, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        TextView cancel = new TextView(mLauncher);
        cancel.setText("Cancelar");
        cancel.setTextColor(Themes.getColorAccent(mLauncher));
        cancel.setTextSize(14);
        cancel.setPadding((int) (14 * d), (int) (10 * d), (int) (14 * d), (int) (10 * d));
        cancel.setBackground(ripple(d));
        cancel.setOnClickListener(clicked -> end());
        header.addView(cancel);
        bar.addView(header, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        mActions = new LinearLayout(mLauncher);
        mActions.setOrientation(LinearLayout.VERTICAL);
        bar.addView(mActions, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        DragLayer.LayoutParams lp = new DragLayer.LayoutParams(
                DragLayer.LayoutParams.MATCH_PARENT, DragLayer.LayoutParams.WRAP_CONTENT);
        lp.gravity = Gravity.BOTTOM;
        lp.leftMargin = (int) (12 * d);
        lp.rightMargin = (int) (12 * d);
        lp.bottomMargin = (int) (16 * d);
        // The card grows and shrinks with the buttons it shows; keep the drawer clear of it.
        bar.addOnLayoutChangeListener((v, l, t, r, b, oldL, oldT, oldR, oldB) ->
                v.post(this::keepDrawerClear));
        mLauncher.getDragLayer().addView(bar, lp);
        mBar = bar;
        fillActions();
    }

    /** The buttons depend on where the selection is and on how many icons are marked. */
    private void fillActions() {
        if (mActions == null) return;
        List<View> actions = new ArrayList<>();
        if (!mDrawer && mFolder != null) {
            actions.add(action(R.drawable.ic_fork_remove_from_folder, "Remover da pasta",
                    this::removeSelectedFromHomeFolder));
        } else if (!mDrawer) {
            actions.add(action(R.drawable.ic_fork_new_folder, "Criar pasta", this::makeFolder));
            actions.add(action(R.drawable.ic_fork_delete, "Remover", this::confirmRemove));
        } else if (mAddToFolder != ItemInfo.NO_ID) {
            actions.add(action(R.drawable.ic_fork_add_to_folder, "Adicionar à pasta",
                    this::addToFolder));
        } else {
            if (mFolder != null) {
                actions.add(action(R.drawable.ic_fork_remove_from_folder, "Remover da pasta",
                        this::removeFromFolder));
            } else {
                actions.add(action(R.drawable.ic_fork_new_folder, "Criar pasta",
                        this::makeDrawerFolder));
            }
            actions.add(action(R.drawable.ic_fork_add_to_folder, "Adicionar à pasta",
                    this::addToChosenFolder));
            actions.add(action(R.drawable.ic_fork_home, "Tela inicial", this::addToHome));
            actions.add(action(R.drawable.ic_fork_hide, "Ocultar", this::confirmHide));
            if (mApps.size() == 1) {
                addMenuActions(actions, mApps.values().iterator().next());
            } else if (mApps.size() > 1) {
                actions.add(action(R.drawable.ic_uninstall_no_shadow, "Desinstalar",
                        this::uninstallSelected));
            }
        }

        mActions.removeAllViews();
        int columns = Math.min(4, actions.size());
        LinearLayout row = null;
        for (int i = 0; i < actions.size(); i++) {
            if (i % columns == 0) {
                row = new LinearLayout(mLauncher);
                row.setWeightSum(columns);
                mActions.addView(row, new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT));
            }
            row.addView(actions.get(i), new LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.MATCH_PARENT, 1f));
        }
        if (mFolder != null) mBar.post(this::keepBarOffFolder);
    }

    /** Exactly the entries the long-press menu has for this app (info, uninstall, ...). */
    @SuppressWarnings("unchecked")
    private void addMenuActions(List<View> actions, AppInfo app) {
        View anchor = findIcon(mFolder != null ? mFolder : mLauncher.getDragLayer(), key(app));
        View view = anchor != null ? anchor : mBar;
        mLauncher.getSupportedShortcuts(app.container).forEach(factory -> {
            SystemShortcut<?> shortcut = factory.getShortcut(mLauncher, app, view);
            if (shortcut == null || shortcut instanceof SelectShortcut
                    || shortcut instanceof AddToFolderShortcut
                    || shortcut instanceof RemoveFromFolderShortcut) {
                return;
            }
            float d = mLauncher.getResources().getDisplayMetrics().density;
            int color = Themes.getAttrColor(mLauncher, R.attr.popupTextColor);
            LinearLayout item = (LinearLayout) action(0, "", () -> {
                end();
                shortcut.onClick(view);
            });
            ImageView image = (ImageView) item.getChildAt(0);
            TextView label = (TextView) item.getChildAt(1);
            shortcut.setIconAndLabelFor(image, label);
            image.setBackgroundTintList(ColorStateList.valueOf(color));
            item.setContentDescription(label.getText());
            actions.add(item);
        });
    }

    private static View findIcon(View root, String key) {
        if (root instanceof BubbleTextView && root.getTag() instanceof AppInfo app
                && key(app).equals(key)) {
            return root;
        }
        if (root instanceof ViewGroup group) {
            for (int i = 0; i < group.getChildCount(); i++) {
                View found = findIcon(group.getChildAt(i), key);
                if (found != null) return found;
            }
        }
        return null;
    }

    /** Lets the drawer scroll until its last row ends above the card. */
    private void keepDrawerClear() {
        if (mBar == null) return;
        DragLayer.LayoutParams lp = (DragLayer.LayoutParams) mBar.getLayoutParams();
        float d = mLauncher.getResources().getDisplayMetrics().density;
        int space = mDrawer && lp.gravity == Gravity.BOTTOM
                ? mLauncher.getDragLayer().getHeight() - mBar.getTop() + (int) (8 * d) : 0;
        mLauncher.getAppsView().setForkBottomSpace(space);
    }

    /** A tall card over a tall folder moves to the top of the screen instead. */
    private void keepBarOffFolder() {
        if (mBar == null || mFolder == null) return;
        int[] folder = new int[2];
        int[] bar = new int[2];
        mFolder.getLocationInWindow(folder);
        mBar.getLocationInWindow(bar);
        DragLayer.LayoutParams lp = (DragLayer.LayoutParams) mBar.getLayoutParams();
        boolean covers = lp.gravity == Gravity.BOTTOM
                && folder[1] + mFolder.getHeight() > bar[1] && folder[1] >= mBar.getHeight();
        if (covers) {
            lp.gravity = Gravity.TOP;
            lp.topMargin = lp.bottomMargin;
            mBar.setLayoutParams(lp);
        }
    }

    private void uninstallSelected() {
        List<AppInfo> apps = new ArrayList<>(mApps.values());
        end();
        int skipped = 0;
        for (AppInfo app : apps) {
            LauncherActivityInfo activity = mLauncher.getSystemService(LauncherApps.class)
                    .resolveActivity(app.intent, app.user);
            if (activity == null
                    || (activity.getApplicationInfo().flags & ApplicationInfo.FLAG_SYSTEM) != 0) {
                skipped++;
                continue;
            }
            // Android asks for confirmation app by app.
            SecondaryDropTarget.performUninstall(mLauncher, activity.getComponentName(), app);
        }
        if (skipped > 0) {
            Toast.makeText(mLauncher, skipped + " app(s) do sistema não podem ser desinstalados",
                    Toast.LENGTH_LONG).show();
        }
    }
}
