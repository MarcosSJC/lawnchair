package app.lawnchair.views

import android.content.Context
import android.util.AttributeSet
import android.view.LayoutInflater
import android.view.View
import android.view.View.GONE
import android.view.View.VISIBLE
import android.view.ViewGroup
import android.widget.ImageView
import androidx.recyclerview.widget.DefaultItemAnimator
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.android.app.animation.Interpolators
import com.android.launcher3.Launcher
import com.android.launcher3.LauncherPrefs
import com.android.launcher3.R
import com.android.launcher3.Utilities
import com.android.launcher3.Workspace
import com.android.launcher3.util.IntArray
import com.android.launcher3.util.OnboardingPrefs
import com.android.launcher3.views.ArrowTipView

class EditModePageStrip @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : RecyclerView(context, attrs, defStyleAttr) {

    private val pageStripAdapter = PageStripAdapter()
    private var workspace: Workspace<*>? = null
    private var educationTip: ArrowTipView? = null
    private val showEducationTipRunnable = Runnable { showEducationTipIfNeeded() }

    init {
        layoutManager = StackedLayoutManager()
        overScrollMode = OVER_SCROLL_NEVER
        itemAnimator = DefaultItemAnimator().apply {
            moveDuration = 200
            changeDuration = 150
            supportsChangeAnimations = true
        }
        adapter = pageStripAdapter
        ItemTouchHelper(DragCallback()).attachToRecyclerView(this)
    }

    /**
     * Lays every item at the same spot; each item is then moved under its page by translation, so
     * all of them must exist even when they would not fit in the strip's width.
     */
    private class StackedLayoutManager : LayoutManager() {
        override fun generateDefaultLayoutParams() =
            LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT)

        override fun canScrollHorizontally() = false

        override fun canScrollVertically() = false

        override fun onLayoutChildren(recycler: Recycler, state: State) {
            detachAndScrapAttachedViews(recycler)
            for (i in 0 until state.itemCount) {
                val view = recycler.getViewForPosition(i)
                addView(view)
                measureChildWithMargins(view, 0, 0)
                val lp = view.layoutParams as MarginLayoutParams
                val left = paddingLeft + lp.leftMargin
                val top = paddingTop + lp.topMargin
                layoutDecoratedWithMargins(
                    view,
                    left - lp.leftMargin,
                    top - lp.topMargin,
                    left + getDecoratedMeasuredWidth(view) - lp.leftMargin,
                    top + getDecoratedMeasuredHeight(view) - lp.topMargin,
                )
            }
        }
    }

    fun bindWorkspace(workspace: Workspace<*>) {
        this.workspace = workspace
        refreshItems()
    }

    fun showForEditMode(workspace: Workspace<*>, duration: Long) {
        cancelVisibilityAnimation()
        bindWorkspace(workspace)
        if (duration <= 0) {
            applyVisibleState()
            startTracking()
            return
        }
        val offset = stripSlideOffset()
        visibility = VISIBLE
        startTracking()
        alpha = 0f
        animate()
            .alpha(1f)
            .setDuration(duration)
            .setInterpolator(Interpolators.DECELERATE_2)
            .start()
    }

    fun maybeShowEducationTip(launcher: Launcher) {
        if (OnboardingPrefs.EDIT_MODE_PAGE_STRIP_TIP_SEEN.get(launcher)) {
            return
        }
        if (visibility != VISIBLE) {
            return
        }
        removeCallbacks(showEducationTipRunnable)
        postDelayed(showEducationTipRunnable, 150)
    }

    fun dismissEducationTip() {
        removeCallbacks(showEducationTipRunnable)
        educationTip?.close(true)
        educationTip = null
    }

    private fun showEducationTipIfNeeded() {
        if (visibility != VISIBLE || width == 0) {
            return
        }
        val launcher = context as? Launcher ?: return
        if (OnboardingPrefs.EDIT_MODE_PAGE_STRIP_TIP_SEEN.get(launcher)) {
            return
        }
        val bounds = Utilities.getViewBounds(this)
        val margin = resources.getDimensionPixelSize(R.dimen.edit_mode_page_strip_tip_margin)
        val tip =
            ArrowTipView(launcher, false).showAtLocation(
                resources.getString(R.string.edit_mode_page_strip_tip),
                bounds.centerX(),
                bounds.top - margin,
            ) ?: return
        educationTip = tip
        LauncherPrefs.get(launcher).put(OnboardingPrefs.EDIT_MODE_PAGE_STRIP_TIP_SEEN, true)
    }

    fun hideForEditMode(duration: Long) {
        dismissEducationTip()
        cancelVisibilityAnimation()
        if (duration <= 0) {
            applyHiddenState()
            return
        }
        val offset = stripSlideOffset()
        animate()
            .alpha(0f)
            .setDuration(duration)
            .setInterpolator(Interpolators.ACCELERATE)
            .withEndAction { applyHiddenState() }
            .start()
    }

    private fun cancelVisibilityAnimation() {
        animate().cancel()
    }

    private fun stripSlideOffset(): Float {
        if (height > 0) {
            return height.toFloat()
        }
        return resources.getDimension(R.dimen.edit_mode_page_strip_height)
    }

    private fun applyVisibleState() {
        visibility = VISIBLE
        alpha = 1f
    }

    private fun applyHiddenState() {
        visibility = GONE
        alpha = 1f
        translationY = 0f
    }

    fun refreshItems() {
        val ws = workspace
        if (ws == null) {
            pageStripAdapter.setItems(emptyList())
            return
        }
        val starts = ws.reorderablePageGroupStarts
        val defaultGroupIndex = ws.defaultPageGroupIndex
        val items = (0 until starts.size()).map { i ->
            PageItem(isDefault = i == defaultGroupIndex)
        }
        pageStripAdapter.setItems(items)
    }

    private var dragging = false
    private val loc = kotlin.IntArray(2)

    private val tracker = object : Runnable {
        override fun run() {
            updatePositions()
            if (visibility == VISIBLE) postOnAnimation(this)
        }
    }

    private fun startTracking() {
        removeCallbacks(tracker)
        postOnAnimation(tracker)
    }

    private fun pageCenterX(ws: Workspace<*>, page: Int): Float? {
        val v = ws.getChildAt(page) ?: return null
        v.getLocationOnScreen(loc)
        val w = v.width * v.scaleX * ws.scaleX
        return loc[0] + w / 2f
    }

    /** Keeps each icon under its page, following the pages as they scroll. */
    private fun updatePositions() {
        val ws = workspace ?: return
        if (dragging) return
        val starts = ws.reorderablePageGroupStarts
        if (starts.size() == 0) return
        // Sit just below the pages.
        val firstPage = ws.getChildAt(starts.get(0))
        if (firstPage != null) {
            firstPage.getLocationOnScreen(loc)
            val pageBottom = loc[1] + firstPage.height * firstPage.scaleY * ws.scaleY
            getLocationOnScreen(loc)
            val layoutTop = loc[1] - translationY
            translationY = pageBottom + 6 * resources.displayMetrics.density - layoutTop
        }
        getLocationOnScreen(loc)
        val stripLeft = loc[0]
        var last = 0f
        var pitch = 0f
        for (k in 0 until starts.size()) {
            val c = pageCenterX(ws, starts.get(k)) ?: return
            if (k > 0) pitch = c - last
            last = c
        }
        if (pitch == 0f) {
            val v = ws.getChildAt(starts.get(0))
            pitch = (v?.width ?: 0) * (v?.scaleX ?: 1f) * ws.scaleX
        }
        for (n in 0 until childCount) {
            val child = getChildAt(n)
            val pos = getChildAdapterPosition(child)
            if (pos == NO_POSITION) continue
            val center = if (pos < starts.size()) {
                pageCenterX(ws, starts.get(pos)) ?: continue
            } else {
                last + pitch
            }
            val base = child.left + child.width / 2f + stripLeft
            child.translationX = center - base
        }
    }

    private fun moveGroup(from: Int, to: Int): Boolean {
        val ws = workspace ?: return false
        if (!ws.moveReorderablePageGroup(from, to)) {
            return false
        }
        pageStripAdapter.moveItem(from, to)
        return true
    }

    private fun setHomeGroup(position: Int): Boolean {
        val ws = workspace ?: return false
        val oldDefaultIndex = pageStripAdapter.indexOfDefault()
        val set = ws.setDefaultPageForReorderableGroup(position)
        if (!set) {
            return false
        }
        pageStripAdapter.updateDefaultHome(oldDefaultIndex, position)
        dismissEducationTip()
        return true
    }

    private fun confirmDeletePage(group: Int) {
        val ws = workspace ?: return
        val starts = ws.reorderablePageGroupStarts
        if (group !in 0 until starts.size()) return
        val page = starts.get(group)
        if (!ws.canDeletePage(page)) {
            android.widget.Toast.makeText(
                context,
                "A primeira página mostra o Em resumo e não pode ser excluída.",
                android.widget.Toast.LENGTH_SHORT,
            ).show()
            return
        }
        val count = ws.getPageItemCount(page)
        val doDelete = {
            if (ws.deletePageFromEditMode(page)) {
                refreshItems()
            }
        }
        if (count == 0) {
            doDelete()
            return
        }
        android.app.AlertDialog.Builder(context)
            .setTitle("Excluir página?")
            .setMessage((if (count == 1) "O item desta página também será removido" else "Os $count itens desta página também serão removidos") + " da tela inicial.")
            .setPositiveButton("Excluir") { _, _ -> doDelete() }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun addPage() {
        val ws = workspace ?: return
        val index = ws.addEmptyPageFromEditMode()
        refreshItems()
        if (index >= 0) {
            ws.snapToPage(index)
        }
    }

    private fun resetDragView(view: View) {
        view.animate()
            .scaleX(1f)
            .scaleY(1f)
            .translationZ(0f)
            .setDuration(150)
            .start()
    }

    private inner class DragCallback :
        ItemTouchHelper.SimpleCallback(
            ItemTouchHelper.LEFT or ItemTouchHelper.RIGHT,
            0,
        ) {
        override fun isLongPressDragEnabled(): Boolean = true

        override fun getMovementFlags(recyclerView: RecyclerView, viewHolder: ViewHolder): Int {
            if (pageStripAdapter.isAdd(viewHolder.bindingAdapterPosition)) return 0
            return super.getMovementFlags(recyclerView, viewHolder)
        }

        override fun onMove(
            recyclerView: RecyclerView,
            viewHolder: ViewHolder,
            target: ViewHolder,
        ): Boolean {
            val from = viewHolder.bindingAdapterPosition
            val to = target.bindingAdapterPosition
            if (from == NO_POSITION || to == NO_POSITION) {
                return false
            }
            if (pageStripAdapter.isAdd(from) || pageStripAdapter.isAdd(to)) {
                return false
            }
            return moveGroup(from, to)
        }

        override fun onSwiped(viewHolder: ViewHolder, direction: Int) {
            // No-op.
        }

        override fun onSelectedChanged(viewHolder: ViewHolder?, actionState: Int) {
            val itemView = viewHolder?.itemView ?: return
            when (actionState) {
                ItemTouchHelper.ACTION_STATE_DRAG -> {
                    dragging = true
                    dismissEducationTip()
                    itemView.animate()
                        .scaleX(1.05f)
                        .scaleY(1.05f)
                        .translationZ(8f)
                        .setDuration(150)
                        .start()
                }

                else -> {
                    dragging = false
                    resetDragView(itemView)
                }
            }
        }

        override fun clearView(recyclerView: RecyclerView, viewHolder: ViewHolder) {
            super.clearView(recyclerView, viewHolder)
            resetDragView(viewHolder.itemView)
        }
    }

    private inner class PageStripAdapter : Adapter<PageStripViewHolder>() {
        private val items = mutableListOf<PageItem>()

        fun setItems(newItems: List<PageItem>) {
            items.clear()
            items.addAll(newItems)
            notifyDataSetChanged()
        }

        fun moveItem(from: Int, to: Int) {
            if (from == to || from !in items.indices || to !in items.indices) {
                return
            }
            val item = items.removeAt(from)
            items.add(to, item)
            notifyItemMoved(from, to)
            val start = minOf(from, to)
            notifyItemRangeChanged(start, maxOf(from, to) - start + 1)
        }

        fun isAdd(position: Int): Boolean = items.getOrNull(position)?.isAdd == true

        fun indexOfDefault(): Int = items.indexOfFirst { it.isDefault }

        fun updateDefaultHome(oldIndex: Int, newIndex: Int) {
            if (oldIndex in items.indices) {
                items[oldIndex] = items[oldIndex].copy(isDefault = false)
                notifyItemChanged(oldIndex)
            }
            if (newIndex in items.indices) {
                items[newIndex] = items[newIndex].copy(isDefault = true)
                notifyItemChanged(newIndex)
            }
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): PageStripViewHolder {
            val view = LayoutInflater.from(parent.context)
                .inflate(R.layout.edit_mode_page_strip_item, parent, false)
            return PageStripViewHolder(view)
        }

        override fun onBindViewHolder(holder: PageStripViewHolder, position: Int) {
            val item = items[position]
            val icon = holder.homeButton
            holder.deleteButton.visibility = if (item.isAdd || items.size <= 1) GONE else VISIBLE
            holder.deleteButton.setOnClickListener {
                val index = holder.bindingAdapterPosition
                if (index != NO_POSITION) confirmDeletePage(index)
            }
            if (item.isAdd) {
                icon.setImageResource(R.drawable.ic_page_add)
                icon.alpha = 0.6f
                icon.contentDescription = resources.getString(R.string.workspace_new_page)
                holder.itemView.setOnClickListener { addPage() }
                return
            }
            icon.setImageResource(R.drawable.ic_page_home)
            icon.alpha = if (item.isDefault) 1f else 0.4f
            icon.contentDescription = if (item.isDefault) {
                resources.getString(R.string.edit_mode_page_strip_home_selected)
            } else {
                resources.getString(R.string.edit_mode_page_strip_set_home)
            }
            holder.itemView.setOnClickListener {
                val ws = workspace ?: return@setOnClickListener
                val starts = ws.reorderablePageGroupStarts
                val index = holder.bindingAdapterPosition
                if (index in 0 until starts.size()) {
                    if (!items[index].isDefault) {
                        setHomeGroup(index)
                    }
                    ws.snapToPage(starts[index])
                }
            }
        }

        override fun getItemCount(): Int = items.size
    }

    private class PageStripViewHolder(itemView: View) : ViewHolder(itemView) {
        val homeButton: ImageView = itemView.findViewById(R.id.page_strip_home_button)
        val deleteButton: ImageView = itemView.findViewById(R.id.page_strip_delete_button)
    }

    private data class PageItem(
        val isDefault: Boolean,
        val isAdd: Boolean = false,
    )
}
