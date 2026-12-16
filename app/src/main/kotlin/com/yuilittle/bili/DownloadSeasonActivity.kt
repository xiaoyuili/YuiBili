package com.yuilittle.bili

import android.app.Activity
import android.app.Dialog
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.Window
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

/**
 * 离线合集详情列表页：
 * - 展示合集信息（封面、合集名、分集数量与总真实磁盘占用）；
 * - 支持排序（默认/从旧到新/从新到旧）；
 * - 支持全选/取消全选批量删除（二次确认）以及长按条目的选项弹窗（重命名 / 删除，二次确认）；
 * - 侧滑/系统返回在批量管理状态下先退出批量管理；
 * - 单条样式与主页单视频/单音频一致：封面内嵌时长、标题、下载日期与大小；点击直接进入离线播放。
 */
class DownloadSeasonActivity : Activity() {

    private var groupId: String = ""
    private val kind get() = DownloadUiShared.groupKind(groupId)
    private var mediaType: Int = DownloadManager.TYPE_VIDEO
    private var sortOrder = DownloadManager.SeasonSortOrder.DEFAULT

    private var selectionMode = false
    private val selectedTaskIds = HashSet<Long>()

    private val tablet by lazy { LayoutMode.isTablet }
    private var columns = 0
    private var coverHeight = 1
    private lateinit var titleText: TextView
    private lateinit var selectAllBtn: TextView
    private lateinit var manageBtn: TextView
    private lateinit var headerCover: ImageView
    private lateinit var headerTitle: TextView
    private lateinit var headerMeta: TextView
    private lateinit var sortChipText: TextView
    private lateinit var sortChip: LinearLayout
    private var sortIconView: SortOrderIconView? = null
    private lateinit var listContainer: LinearLayout
    private lateinit var batchBar: LinearLayout
    private lateinit var batchCountText: TextView
    private lateinit var batchDeleteBtn: TextView

    private var currentTasks: List<DownloadManager.Task> = emptyList()

    private val listener: (List<DownloadManager.Task>) -> Unit = { all ->
        runOnUiThread { refresh(all) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Theme.init(this)
        Ds.applySystemBars(this)
        LayoutMode.applyScreenOrientation(this)
        window.setBackgroundDrawable(ColorDrawable(Ds.colors.bg))
        DownloadManager.init(this)

        groupId = intent.getStringExtra(EXTRA_GROUP_ID).orEmpty()
        mediaType = intent.getIntExtra(EXTRA_MEDIA_TYPE, DownloadManager.TYPE_VIDEO)
        if (groupId.isBlank()) {
            Toast.makeText(this, "分组信息缺失", Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        setContentView(buildUi())
        refresh(DownloadManager.snapshot())
    }

    override fun onStart() {
        super.onStart()
        DownloadManager.addListener(listener)
        refresh(DownloadManager.snapshot())
    }

    override fun onStop() {
        DownloadManager.removeListener(listener)
        super.onStop()
    }

    private fun buildUi(): View {
        val c = Ds.colors
        val root = FrameLayout(this).apply { setBackgroundColor(c.bg) }
        val col = if (tablet) object : LinearLayout(this) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val available = MeasureSpec.getSize(widthMeasureSpec).coerceAtMost(dp(860))
                val gridWidth = available - 2 * dp(20) + dp(12)
                val scale = resources.configuration.fontScale.coerceIn(1f, 1.25f)
                val count = (gridWidth / (dp(194) * scale)).toInt().coerceIn(1, 4)
                coverHeight = ((gridWidth / count - dp(12) - 2 * dp(2)) * 9 / 16).coerceAtLeast(1)
                if (columns != count) {
                    columns = count
                    renderRows()
                }
                super.onMeasure(MeasureSpec.makeMeasureSpec(available, MeasureSpec.EXACTLY), heightMeasureSpec)
            }
        } else LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL

        // ── 顶栏 ──
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(Ds.Space.sm), dp(Ds.Space.sm), dp(Ds.Space.lg), dp(Ds.Space.sm))
        }
        topBar.addView(Ds.backIcon(this, c.text) { handleBack() }, LinearLayout.LayoutParams(dp(40), dp(40)))
        titleText = TextView(this).apply {
            text = (if (mediaType == DownloadManager.TYPE_AUDIO) "音频" else "视频") + kind.label
            textSize = 18f
            typeface = Ds.display(bold = true)
            setTextColor(c.text)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        if (!tablet) topBar.addView(titleText, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
            leftMargin = dp(4)
        })

        selectAllBtn = TextView(this).apply {
            text = "全选"
            textSize = 12.5f
            typeface = Ds.body(bold = true)
            setTextColor(c.accent)
            background = Ds.pill(this@DownloadSeasonActivity, c.accentSoft)
            setPadding(dp(12), dp(6), dp(12), dp(6))
            visibility = View.GONE
            isClickable = true
            Ds.bindPressFeedback(this, 0.94f)
            setOnClickListener { toggleSelectAll() }
        }
        if (!tablet) topBar.addView(selectAllBtn, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            rightMargin = dp(8)
        })

        manageBtn = TextView(this).apply {
            text = "批量管理"
            textSize = 12.5f
            typeface = Ds.body(bold = true)
            setTextColor(c.muted)
            background = Ds.pill(this@DownloadSeasonActivity, c.surfaceRaised, c.lineSoft)
            setPadding(dp(12), dp(6), dp(12), dp(6))
            isClickable = true
            Ds.bindPressFeedback(this, 0.94f)
            setOnClickListener { toggleSelectionMode(!selectionMode) }
        }
        buildSortChip()
        if (tablet) {
            addTabletHeader(col, topBar)
        } else {
            addPhoneHeader(col, topBar)
        }
        val side = dp(if (tablet) 20 else 14)
        listContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(side, dp(if (tablet) 12 else 6), side, if (tablet) dp(8) else dp(88))
        }
        val scroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(listContainer)
        }
        col.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        root.addView(col, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER_HORIZONTAL))
        addBatchBar(root, col)
        return root
    }

    private fun addTabletHeader(col: LinearLayout, topBar: LinearLayout) {
        val c = Ds.colors
        topBar.setPadding(dp(10), dp(10), dp(20), dp(10))
        headerTitle = titleText
        headerMeta = TextView(this).apply {
            textSize = 12f
            setTextColor(c.muted)
            fontFeatureSettings = "tnum"
        }
        val info = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(headerTitle)
            addView(headerMeta, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(2) })
        }
        topBar.addView(info, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(6) })
        val actions = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL or Gravity.END
            addView(sortChip, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(8) })
            addView(selectAllBtn, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(8) })
            addView(manageBtn)
        }
        val header = object : LinearLayout(this) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val width = MeasureSpec.getSize(widthMeasureSpec)
                val scale = resources.configuration.fontScale.coerceAtLeast(1f)
                val inline = width >= dp(620) * scale
                val host = if (inline) topBar else this
                if (actions.parent !== host) {
                    (actions.parent as? LinearLayout)?.removeView(actions)
                    host.addView(actions, LinearLayout.LayoutParams(if (inline) -2 else -1, -2).apply {
                        marginStart = dp(16)
                        if (!inline) {
                            marginEnd = dp(20)
                            bottomMargin = dp(10)
                        }
                    })
                    headerTitle.maxLines = if (inline) 1 else 2
                }
                sortChipText.visibility = if (width < dp(300) * scale) GONE else VISIBLE
                sortChip.contentDescription = sortChipText.text
                super.onMeasure(widthMeasureSpec, heightMeasureSpec)
            }
        }
        header.orientation = LinearLayout.VERTICAL
        header.addView(topBar)
        col.addView(header)
        col.addView(View(this).apply { setBackgroundColor(c.lineSoft) }, LinearLayout.LayoutParams(-1, Ds.hairline(this)))
    }

    private fun addPhoneHeader(col: LinearLayout, topBar: LinearLayout) {
        val c = Ds.colors
        topBar.addView(manageBtn)
        col.addView(topBar, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        col.addView(View(this).apply { setBackgroundColor(c.lineSoft) },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, Ds.hairline(this)))

        // ── 合集头卡 + 排序条 ──
        val headerCard = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = Ds.card(this@DownloadSeasonActivity, c.surface, c.lineSoft, Ds.Radius.card)
            setPadding(dp(12), dp(12), dp(12), dp(12))
        }
        val coverHost = FrameLayout(this).apply {
            setBackgroundColor(c.cover)
            Ds.clipRounded(this, Ds.Radius.chip)
        }
        headerCover = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        coverHost.addView(headerCover, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        val wide = LayoutMode.isWideScreen(this)
        headerCard.addView(coverHost, if (wide) LinearLayout.LayoutParams(dp(128), dp(76))
            else LinearLayout.LayoutParams(dp(92), dp(58)))

        val headerInfo = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
        }
        headerTitle = TextView(this).apply {
            textSize = if (wide) 17f else 15f
            typeface = Ds.display(bold = true)
            setTextColor(c.text)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }
        headerMeta = TextView(this).apply {
            textSize = 12f
            fontFeatureSettings = "tnum"
            setTextColor(c.muted)
        }
        headerInfo.addView(headerTitle)
        headerInfo.addView(headerMeta, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(5)
        })
        headerCard.addView(headerInfo, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
            leftMargin = dp(12)
        })
        col.addView(headerCard, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            leftMargin = dp(14); rightMargin = dp(14); topMargin = dp(12)
        })

        // 排序工具条
        val toolbar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(10), dp(16), dp(6))
        }
        toolbar.addView(TextView(this).apply {
            text = "${kind.itemLabel}列表"
            textSize = 13f
            typeface = Ds.body(bold = true)
            setTextColor(c.muted)
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

        toolbar.addView(sortChip)
        col.addView(toolbar)
    }

    private fun buildSortChip() {
        val sortBtn = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = sortChipBackground(sortOrder)
            setPadding(dp(10), dp(5), dp(10), dp(5))
            isClickable = true
            Ds.bindPressFeedback(this, 0.94f)
            setOnClickListener { showSortSheet() }
        }
        sortChip = sortBtn
        val sortIcon = Ds.sortOrderIcon(this, sortOrder, sortTint(sortOrder)) as SortOrderIconView
        sortIconView = sortIcon
        sortBtn.addView(sortIcon,
            LinearLayout.LayoutParams(dp(13), dp(13)).apply { rightMargin = dp(4) })
        sortChipText = TextView(this).apply {
            text = sortOrder.seasonLabel()
            textSize = 12f
            typeface = Ds.body(bold = true)
            setTextColor(sortTint(sortOrder))
        }
        sortBtn.addView(sortChipText)
    }

    private fun addBatchBar(root: FrameLayout, col: LinearLayout) {
        val c = Ds.colors
        batchBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(c.surface)
            setPadding(dp(16), dp(10), dp(16), dp(14))
            visibility = View.GONE
            elevation = dp(8).toFloat()
        }
        batchCountText = TextView(this).apply {
            text = "已选 0 项"
            textSize = 14f
            typeface = Ds.body(bold = true)
            setTextColor(c.text)
        }
        batchBar.addView(batchCountText, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        batchDeleteBtn = TextView(this).apply {
            text = "删除所选"
            textSize = 13.5f
            typeface = Ds.body(bold = true)
            setTextColor(Color.WHITE)
            background = Ds.pill(this@DownloadSeasonActivity, c.danger)
            setPadding(dp(20), dp(9), dp(20), dp(9))
            isClickable = true
            Ds.bindPressFeedback(this, 0.95f)
            setOnClickListener { confirmDeleteSelected() }
        }
        batchBar.addView(batchDeleteBtn)
        if (tablet) col.addView(batchBar, LinearLayout.LayoutParams(-1, -2))
        else root.addView(batchBar, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
    }

    private fun refresh(all: List<DownloadManager.Task> = DownloadManager.snapshot()) {
        val raw = all.filter { it.groupId == groupId && it.type == mediaType }
        currentTasks = DownloadManager.sortTasks(raw, sortOrder)

        val validIds = currentTasks.mapTo(HashSet()) { it.id }
        selectedTaskIds.retainAll(validIds)

        if (currentTasks.isEmpty()) {
            finish()
            return
        }

        val first = raw.first()
        headerTitle.text = first.groupTitle.ifBlank { first.title }
        val meta = DownloadUiShared.groupMeta(raw)
        if (tablet) {
            val media = if (mediaType == DownloadManager.TYPE_AUDIO) "音频" else "视频"
            headerMeta.text = "$media${kind.label} · $meta"
        } else {
            headerMeta.text = meta
            DownloadUiShared.loadCoverUrl(headerCover, first.groupCoverUrl.ifBlank { first.coverUrl }, first.coverPath)
        }

        renderRows()
        updateSelectionChrome()
    }

    private fun renderRows() {
        listContainer.removeAllViews()

        if (tablet) {
            if (columns == 0) return
            for (start in currentTasks.indices step columns) {
                val row = LinearLayout(this).apply { isBaselineAligned = false }
                repeat(columns) { column ->
                    val task = currentTasks.getOrNull(start + column)
                    val tile = if (task == null) View(this) else DownloadUiShared.tabletTile(
                        this, task, null, { coverHeight }, selectionMode, task.id in selectedTaskIds,
                        click = { if (selectionMode) toggleTaskSelected(task.id) else openTask(task) },
                        options = { showTaskOptions(task) }
                    )
                    row.addView(tile, LinearLayout.LayoutParams(0, -1, 1f).apply {
                        if (column > 0) marginStart = dp(12)
                    })
                }
                listContainer.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })
            }
            return
        }
        val rowHeight = LinearLayout.LayoutParams.WRAP_CONTENT

        for (task in currentTasks) {
            val isSelected = task.id in selectedTaskIds
            val contentView = DownloadUiShared.buildSingleTaskCardContent(
                context = this,
                task = task,
                selectionMode = selectionMode,
                isSelected = isSelected,
                onToggleSelect = { toggleTaskSelected(task.id) },
                onActionClick = { handleTaskAction(task) },
                onBodyClick = { openTask(task) },
                onLongClick = { showTaskOptions(task) }
            )
            listContainer.addView(contentView, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, rowHeight).apply {
                bottomMargin = dp(10)
            })
        }
    }

    private fun handleBack() {
        if (selectionMode) {
            toggleSelectionMode(false)
            return
        }
        finish()
    }

    @Suppress("DEPRECATION")
    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        handleBack()
    }

    private fun showTaskOptions(task: DownloadManager.Task) {
        DownloadUiShared.showEntryLongPressMenu(
            context = this,
            title = task.title,
            onRename = {
                DownloadUiShared.showRenameDialog(
                    context = this,
                    dialogTitle = "重命名${kind.itemLabel}",
                    currentName = task.title
                ) { nextName ->
                    DownloadManager.rename(task.id, nextName)
                    Toast.makeText(this, "已重命名", Toast.LENGTH_SHORT).show()
                }
            },
            onDelete = { confirmDeleteSingle(task) }
        )
    }

    private fun toggleSelectionMode(enable: Boolean) {
        selectionMode = enable
        if (!enable) selectedTaskIds.clear()
        renderRows()
        updateSelectionChrome()
    }

    private fun toggleTaskSelected(id: Long) {
        if (id in selectedTaskIds) selectedTaskIds.remove(id) else selectedTaskIds.add(id)
        renderRows()
        updateSelectionChrome()
    }

    private fun toggleSelectAll() {
        val allSelected = currentTasks.isNotEmpty() && currentTasks.all { it.id in selectedTaskIds }
        if (allSelected) selectedTaskIds.clear()
        else currentTasks.forEach { selectedTaskIds.add(it.id) }
        renderRows()
        updateSelectionChrome()
    }

    private fun updateSelectionChrome() {
        val c = Ds.colors
        val count = selectedTaskIds.size
        if (selectionMode) {
            manageBtn.text = "完成"
            manageBtn.setTextColor(c.onAccent)
            manageBtn.background = Ds.pill(this, c.accent)
            selectAllBtn.visibility = View.VISIBLE
            val allSelected = currentTasks.isNotEmpty() && count == currentTasks.size
            selectAllBtn.text = if (allSelected) "取消全选" else "全选"
            batchBar.visibility = View.VISIBLE
            batchCountText.text = "已选 $count 项"
            batchDeleteBtn.alpha = if (count > 0) 1f else 0.45f
            batchDeleteBtn.isEnabled = count > 0
        } else {
            manageBtn.text = "批量管理"
            manageBtn.setTextColor(c.muted)
            manageBtn.background = Ds.pill(this, c.surfaceRaised, c.lineSoft)
            selectAllBtn.visibility = View.GONE
            batchBar.visibility = View.GONE
        }
    }

    private fun confirmDeleteSingle(task: DownloadManager.Task) {
        DownloadUiShared.showConfirmDeleteDialog(
            this,
            "确认删除${kind.itemLabel}",
            "确定要删除「${task.title}」的下载文件吗？删除后无法恢复。",
            listOf(task.id)
        ) {
            DownloadManager.delete(task.id)
            Toast.makeText(this, "已删除", Toast.LENGTH_SHORT).show()
        }
    }

    private fun confirmDeleteSelected() {
        if (selectedTaskIds.isEmpty()) return
        val ids = selectedTaskIds.toList()
        DownloadUiShared.showConfirmDeleteDialog(
            this,
            "确认批量删除",
            "确定要删除所选 ${ids.size} 项的下载文件吗？删除后无法恢复。",
            ids
        ) {
            DownloadManager.deleteMany(ids)
            selectedTaskIds.clear()
            selectionMode = false
            Toast.makeText(this, "已删除 ${ids.size} 项", Toast.LENGTH_SHORT).show()
        }
    }

    private fun showSortSheet() {
        val options = listOf(
            DownloadManager.SeasonSortOrder.DEFAULT to "默认排序",
            DownloadManager.SeasonSortOrder.OLDEST_FIRST to "发布时间从旧到新",
            DownloadManager.SeasonSortOrder.NEWEST_FIRST to "发布时间从新到旧"
        )
        val c = Ds.colors
        val dialog = Dialog(this)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        dialog.setCanceledOnTouchOutside(true)
        dialog.window?.attributes?.gravity = Gravity.BOTTOM

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = Ds.card(this@DownloadSeasonActivity, c.surface, c.lineSoft, Ds.Radius.dialog)
            setPadding(dp(18), dp(18), dp(18), dp(14))
        }
        root.addView(TextView(this).apply {
            text = "${kind.itemLabel}排序"
            textSize = 16f
            typeface = Ds.display(bold = true)
            setTextColor(c.text)
        }, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(10)
        })
        options.forEach { (order, label) ->
            val selected = sortOrder == order
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(50)
                setPadding(dp(12), dp(6), dp(12), dp(6))
                background = Ds.card(
                    this@DownloadSeasonActivity,
                    if (selected) c.accentSoft else Color.TRANSPARENT,
                    null,
                    Ds.Radius.control,
                    0
                )
                isClickable = true
                setOnClickListener {
                    sortOrder = order
                    sortChipText.text = sortLabel(order)
                    sortChipText.setTextColor(sortTint(order))
                    sortIconView?.update(order, sortTint(order))
                    sortChip.background = sortChipBackground(order)
                    refresh()
                    dialog.dismiss()
                }
            }
            row.addView(TextView(this).apply {
                text = label
                textSize = 14f
                typeface = Ds.body(bold = selected)
                setTextColor(if (selected) c.accent else c.text)
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            if (selected) {
                row.addView(Ds.checkIcon(this, c.accent), LinearLayout.LayoutParams(dp(16), dp(16)))
            }
            root.addView(row)
        }
        dialog.setContentView(root)
        dialog.show()
        LayoutMode.applyDialogWidth(dialog, this, maxTabletDp = 460, phoneMarginDp = 24)
    }

    private fun sortLabel(order: DownloadManager.SeasonSortOrder): String = order.seasonLabel()

    private fun sortTint(order: DownloadManager.SeasonSortOrder): Int =
        if (order == DownloadManager.SeasonSortOrder.DEFAULT) Ds.colors.muted else Ds.colors.accent

    private fun sortChipBackground(order: DownloadManager.SeasonSortOrder) =
        if (order == DownloadManager.SeasonSortOrder.DEFAULT) {
            Ds.pill(this, Ds.colors.surfaceRaised, Ds.colors.lineSoft)
        } else {
            Ds.pill(this, Ds.colors.accentSoft, Ds.colors.accent)
        }

    private fun handleTaskAction(task: DownloadManager.Task) = DownloadUiShared.taskAction(this, task)

    private fun openTask(task: DownloadManager.Task) {
        when (task.state) {
            DownloadManager.STATE_COMPLETED -> {
                if (!task.playable()) {
                    Toast.makeText(this, "本地文件已丢失，可重新下载", Toast.LENGTH_SHORT).show()
                    return
                }
                if (task.type == DownloadManager.TYPE_AUDIO) {
                    AudioPlayerActivity.open(this, task.id, sortOrder.name)
                } else {
                    startActivity(Intent(this, VideoDetailActivity::class.java).apply {
                        putExtra(VideoDetailActivity.EXTRA_LOCAL_TASK_ID, task.id)
                        putExtra(VideoDetailActivity.EXTRA_LOCAL_SORT_ORDER, sortOrder.name)
                    })
                }
            }
            DownloadManager.STATE_RUNNING, DownloadManager.STATE_QUEUED -> {
                Toast.makeText(this, "正在下载中，完成后即可离线播放", Toast.LENGTH_SHORT).show()
            }
            DownloadManager.STATE_PAUSED, DownloadManager.STATE_FAILED -> handleTaskAction(task)
        }
    }

    companion object {
        const val EXTRA_GROUP_ID = "group_id"
        const val EXTRA_MEDIA_TYPE = "media_type"
    }
}
