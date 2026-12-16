package com.yuilittle.bili

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.widget.BaseAdapter
import android.widget.CheckBox
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 视频详情页进入的下载页：
 * - 单视频模式：展示封面/标题/UP主/时长等信息；提供「封面保存相册」「单音频下载」「选画质视频下载」。
 * - 单个、分集、合集或收藏夹独立保留下载选项。
 * - 合集模式：顶部展示已选集数、全选/取消全选、排序（默认/从旧到新/从新到旧）、画质选择与「仅下载音频」开关；
 *   下方逐项展示封面（内嵌时长）、标题、发布时间与勾选框，底部确认统一入队。
 */
class DownloadPickerActivity : Activity() {

    private data class Launch(val item: VideoItem, val acceptedQns: List<Int>, val favorite: FavoritePlayback?)

    private lateinit var item: VideoItem
    private lateinit var qualities: List<DownloadQuality>
    private var selectedQuality: DownloadQuality? = null

    private class Group(val label: String, val id: String, val season: UgcSeason, var quality: DownloadQuality?) {
        val entries = season.episodes.mapIndexed(::IndexedEpisode).distinctBy { it.key }
        val selected = entries.filterNot { it.episode.charge }.mapTo(hashSetOf()) { it.key }
        var order = DownloadManager.SeasonSortOrder.DEFAULT
        var audio = false
        var firstRow: Int? = null
    }

    private val groups = mutableListOf<Group>()
    private lateinit var group: Group
    private val selectedEpisodes get() = group.selected
    private var sortOrder: DownloadManager.SeasonSortOrder
        get() = group.order
        set(value) { group.order = value }
    private var audioOnlyInSeason: Boolean
        get() = group.audio
        set(value) { group.audio = value }
    private val tabs = mutableListOf<TextView>()
    private lateinit var host: FrameLayout
    private lateinit var singlePage: ScrollView
    private lateinit var seasonPage: LinearLayout

    // 合集模式控件
    private lateinit var seasonCountLabel: TextView
    private lateinit var seasonSelectAllBtn: TextView
    private lateinit var seasonSortLabel: TextView
    private lateinit var seasonSortChip: LinearLayout
    private var seasonSortIcon: SortOrderIconView? = null
    private lateinit var seasonQualityValue: TextView
    private lateinit var seasonQualityRow: LinearLayout
    private lateinit var seasonAudioSwitch: Switch
    private lateinit var seasonListView: ListView
    private lateinit var seasonConfirmBtn: TextView

    private var displayedEpisodes: List<IndexedEpisode> = emptyList()
    private var savingCover = false
    private val resolving = hashSetOf<String>()
    private val detailBatches = ArrayDeque<DetailBatch>()
    private val detailRequests = mutableMapOf<Int, BiliRequest>()

    private class DetailBatch(val source: Group, val quality: DownloadQuality?, val entries: List<IndexedEpisode>) {
        var next = 0
        val resolved = arrayOfNulls<IndexedEpisode>(entries.size)
    }

    private class IndexedEpisode(
        val originalIndex: Int,
        val episode: UgcEpisode
    ) {
        val key = if (episode.cid > 0) "cid-${episode.cid}" else episode.bvid.ifBlank { "av-${episode.aid}" }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Theme.init(this)
        Ds.applySystemBars(this)
        LayoutMode.applyScreenOrientation(this)
        window.setBackgroundDrawable(ColorDrawable(Ds.colors.bg))
        if (!DownloadManager.init(this)) {
            Toast.makeText(this, "暂时无法读取下载记录，原文件已保留，请稍后重试", Toast.LENGTH_LONG).show()
            finish()
            return
        }

        val launch = intent.getStringExtra(EXTRA_KEY)?.let { key ->
            LaunchPayloads.read(this, key, ::decodeLaunch)
        }
        if (launch == null || (launch.item.bvid.isBlank() && launch.item.aid <= 0L)) {
            Toast.makeText(this, "视频信息缺失", Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        item = launch.item
        qualities = availableDownloadQualities(launch.acceptedQns)
        selectedQuality = qualities.firstOrNull { !it.needsVip && it.qn == BiliPlayUrl.QUALITY_1080 }
            ?: qualities.firstOrNull { !it.needsVip }
            ?: qualities.firstOrNull()

        val parts = item.partSeason ?: item.season?.takeIf { it.isMultiPage }
        parts?.takeIf { it.episodes.isNotEmpty() }?.let { season ->
            val normalized = season.copy(isMultiPage = true, title = season.title.ifBlank { item.title },
                cover = season.cover.ifBlank { item.cover }, episodes = season.episodes.map { ep ->
                ep.copy(bvid = item.bvid, aid = item.aid, charge = item.charge || ep.charge,
                    publishedAt = ep.publishedAt.takeIf { it > 0 } ?: item.publishedAt,
                    cover = ep.cover.ifBlank { season.cover.ifBlank { item.cover } })
            })
            groups += Group("分集", "parts-${item.bvid.ifBlank { item.aid.toString() }}", normalized, selectedQuality)
            val index = normalized.episodes.indexOfFirst { it.cid > 0 && it.cid == item.cid }
            if (index >= 0) {
                val ep = normalized.episodes[index]
                item = item.copy(title = "P${index + 1} · ${ep.title.ifBlank { season.title }}",
                    duration = ep.duration.takeIf { it > 0 } ?: item.duration, cover = ep.cover, charge = ep.charge)
            }
        }
        val fav = launch.favorite?.takeIf { it.entries.isNotEmpty() }
        if (fav != null) {
            groups += Group("收藏夹", "fav-${fav.folderId}",
                UgcSeason(fav.folderId, fav.folderName, fav.entries.first().cover, fav.entries), selectedQuality)
        } else {
            item.season?.takeIf { !it.isMultiPage && it != parts && it.episodes.isNotEmpty() }?.let {
                groups += Group("合集", "season-${it.id}", it, selectedQuality)
            }
        }

        setContentView(buildUi())
    }

    private val tabletSplit get() = LayoutMode.isTablet && resources.configuration.screenWidthDp >= 800
    private val tabletEdge get() = if (resources.configuration.screenWidthDp >= 600) Ds.Space.xl else Ds.Space.lg

    private fun buildUi(): View {
        val hasSeason = groups.isNotEmpty()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Ds.colors.bg)
        }

        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(Ds.Space.sm), dp(Ds.Space.sm), dp(Ds.Space.lg), dp(Ds.Space.sm))
        }
        val backSize = dp(if (LayoutMode.isTablet) Ds.Space.huge else 40)
        if (LayoutMode.isTablet) topBar.setPadding(dp(tabletEdge - 12), dp(6), dp(tabletEdge), dp(6))
        topBar.addView(Ds.backIcon(this, Ds.colors.text) { finish() }, LinearLayout.LayoutParams(backSize, backSize))
        topBar.addView(TextView(this).apply {
            text = "下载"
            textSize = 19f
            typeface = Ds.display(bold = true)
            setTextColor(Ds.colors.text)
            setPadding(dp(4), 0, 0, 0)
        })
        topBar.addView(View(this), LinearLayout.LayoutParams(0, 0, 1f))

        root.addView(topBar, LinearLayout.LayoutParams(-1, -2))
        if (hasSeason) {
            val switcher = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = Ds.pill(this@DownloadPickerActivity, Ds.colors.surfaceRaised, Ds.colors.line)
                setPadding(dp(3), dp(3), dp(3), dp(3))
            }
            (listOf("单个") + groups.map { it.label }).forEachIndexed { index, label ->
                val tab = TextView(this).apply {
                    text = label
                    textSize = 13f
                    typeface = Ds.body(true)
                    gravity = Gravity.CENTER
                    if (LayoutMode.isTablet) {
                        minimumHeight = dp(Ds.Space.huge)
                        minimumWidth = dp(64)
                        isSingleLine = true
                        textSize = 14f
                    }
                    val pad = dp(if (resources.configuration.screenWidthDp < 360) 8 else 13)
                    setPadding(pad, dp(8), pad, dp(8))
                    isFocusable = true
                    Ds.bindPressFeedback(this, 0.94f)
                    setOnClickListener { switchMode(index) }
                }
                tabs += tab
                switcher.addView(tab)
            }
            if (LayoutMode.isTablet) {
                switcher.measure(0, 0)
                topBar.measure(0, 0)
            }
            if (LayoutMode.isTablet && topBar.measuredWidth + switcher.measuredWidth > dp(resources.configuration.screenWidthDp)) {
                root.addView(android.widget.HorizontalScrollView(this).apply {
                    addView(switcher)
                }, LinearLayout.LayoutParams(-2, -2).apply {
                    gravity = Gravity.CENTER_HORIZONTAL
                    bottomMargin = dp(Ds.Space.sm)
                })
            } else topBar.addView(switcher)
        }
        root.addView(View(this).apply { setBackgroundColor(Ds.colors.lineSoft) },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, Ds.hairline(this)))

        host = FrameLayout(this)
        singlePage = buildSingleVideoPage()
        host.addView(singlePage, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))

        if (hasSeason) switchMode(0)

        // 平板宽屏铺满整幅容器，单视频与合集各自采用专属双栏布局（告别窄居中单列）
        root.addView(host, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        return root
    }

    private fun switchMode(index: Int) {
        if (tabs[index].isSelected) return
        tabs.forEachIndexed { i, tab ->
            tab.isSelected = i == index
            tab.setTextColor(if (tab.isSelected) Ds.colors.onAccent else Ds.colors.muted)
            tab.background = if (tab.isSelected) Ds.pill(this, Ds.colors.accent) else null
        }
        if (::seasonPage.isInitialized && seasonPage.parent != null) {
            group.firstRow = seasonListView.firstVisiblePosition
            host.removeView(seasonPage)
        }
        singlePage.visibility = if (index == 0) View.VISIBLE else View.GONE
        if (index == 0) return
        val next = groups[index - 1]
        if (!::group.isInitialized || next !== group) {
            group = next
            seasonPage = buildSeasonPage(group.season)
        }
        host.addView(seasonPage)
    }

    // ── 单视频下载页 ─────────────────────────────────────────

    private fun buildSingleVideoPage(): ScrollView {
        val scroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            isFillViewport = true
        }
        val isWide = tabletSplit
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            if (LayoutMode.isTablet) {
                setPadding(dp(tabletEdge), dp(Ds.Space.lg), dp(tabletEdge), dp(Ds.Space.xl))
            } else {
                setPadding(dp(16), dp(14), dp(16), dp(28))
            }
        }

        // 1. 封面与音频快捷保存卡
        val mediaCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = Ds.card(this@DownloadPickerActivity, Ds.colors.surface, Ds.colors.lineSoft, Ds.Radius.card)
            setPadding(dp(16), dp(4), dp(16), dp(4))
        }
        mediaCard.addView(actionItemRow(
            title = "下载封面",
            subtitle = "将当前视频高清封面保存到相册",
            iconKind = KIND_IMAGE
        ) {
            val coverUrl = item.cover
            if (coverUrl.isBlank()) {
                Toast.makeText(this, "当前视频暂无封面", Toast.LENGTH_SHORT).show()
            } else {
                if (savingCover) return@actionItemRow
                savingCover = true
                Toast.makeText(this, "正在保存封面…", Toast.LENGTH_SHORT).show()
                ImagePreviewDialog.downloadImageToGallery(this, coverUrl) { msg ->
                    savingCover = false
                    Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
                }
            }
        })
        mediaCard.addView(divider())
        mediaCard.addView(actionItemRow(
            title = "下载音频",
            subtitle = "提取纯音频并加入下载管理开始下载",
            iconKind = KIND_AUDIO
        ) {
            if (item.charge) {
                Toast.makeText(this, "充电专属视频暂不支持下载", Toast.LENGTH_SHORT).show()
                return@actionItemRow
            }
            enqueueCurrent(null)
        })

        // 2. 视频画质选择与下载卡
        val videoCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = Ds.card(this@DownloadPickerActivity, Ds.colors.surface, Ds.colors.lineSoft, Ds.Radius.card)
            setPadding(dp(16), dp(14), dp(16), dp(16))
        }
        val qualityNameText = TextView(this).apply {
            text = selectedQuality?.let { qLabel(it) } ?: "自动"
            textSize = 14f
            typeface = Ds.body(bold = true)
            setTextColor(Ds.colors.accent)
        }
        val qualityPickerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = Ds.card(this@DownloadPickerActivity, Ds.colors.surfaceRaised, Ds.colors.lineSoft, Ds.Radius.control)
            setPadding(dp(14), dp(13), dp(14), dp(13))
            isClickable = true
            Ds.bindPressFeedback(this, 0.98f)
        }
        qualityPickerRow.addView(TextView(this).apply {
            text = "视频画质"
            textSize = 14f
            typeface = Ds.body(bold = true)
            setTextColor(Ds.colors.text)
        }, if (LayoutMode.isTablet) LinearLayout.LayoutParams(-2, -2) else LinearLayout.LayoutParams(0, -2, 1f))
        if (LayoutMode.isTablet) {
            qualityPickerRow.minimumHeight = dp(52)
            qualityPickerRow.isFocusable = true
            qualityNameText.gravity = Gravity.END
            qualityPickerRow.addView(qualityNameText, LinearLayout.LayoutParams(0, -2, 1f).apply {
                marginStart = dp(Ds.Space.sm)
            })
        } else qualityPickerRow.addView(qualityNameText)
        qualityPickerRow.addView(Ds.chevronRightIcon(this, Ds.colors.muted),
            LinearLayout.LayoutParams(dp(14), dp(14)).apply { leftMargin = dp(6) })

        val downloadVideoBtn = TextView(this).apply {
            text = "下载视频 · ${selectedQuality?.label ?: "自动"}"
            textSize = 15f
            typeface = Ds.body(bold = true)
            gravity = Gravity.CENTER
            setTextColor(Ds.colors.onAccent)
            background = Ds.pill(this@DownloadPickerActivity, Ds.colors.accent)
            Ds.bindPressFeedback(this, 0.97f)
            setOnClickListener {
                val q = selectedQuality ?: return@setOnClickListener
                if (item.charge) {
                    Toast.makeText(this@DownloadPickerActivity, "充电专属视频暂不支持下载", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                if (q.needsVip && !BiliSessionStore.isBigVip()) {
                    Toast.makeText(this@DownloadPickerActivity, "${q.label} 需要大会员权限", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                enqueueCurrent(q)
            }
        }

        qualityPickerRow.setOnClickListener {
            if (qualities.isEmpty()) return@setOnClickListener
            showQualitySheet(qualities, selectedQuality) { q ->
                selectedQuality = q
                qualityNameText.text = qLabel(q)
                downloadVideoBtn.text = "下载视频 · ${q.label}"
            }
        }

        videoCard.addView(qualityPickerRow, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        videoCard.addView(downloadVideoBtn, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(48)).apply {
            topMargin = dp(14)
        })

        if (isWide) {
            // 平板宽屏双栏：左侧 16:10 大封面信息预览卡，右侧「视频下载 + 快捷保存」完整控制台
            val splitRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.TOP
            }
            val leftCol = buildTabletVideoHeroCard()
            splitRow.addView(leftCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 0.44f).apply {
                rightMargin = dp(20)
            })
            val rightCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            rightCol.addView(sectionLabel("视频下载", topMargin = 0))
            rightCol.addView(videoCard)
            rightCol.addView(sectionLabel("快捷保存", topMargin = dp(18)))
            rightCol.addView(mediaCard)
            splitRow.addView(rightCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 0.56f))
            content.addView(splitRow, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        } else {
            content.addView(buildVideoInfoCard())
            content.addView(sectionLabel("快捷保存", topMargin = dp(20)))
            content.addView(mediaCard)
            content.addView(sectionLabel("视频下载", topMargin = dp(20)))
            content.addView(videoCard)
        }

        scroll.addView(LayoutMode.wrapCenteredForTablet(this, content, maxDp = 1160, horizontalPaddingDp = 0))
        return scroll
    }

    /** 平板宽屏单视频页左侧大封面预览信息卡。 */
    private fun buildTabletVideoHeroCard(): View {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = Ds.card(this@DownloadPickerActivity, Ds.colors.surface, Ds.colors.lineSoft, Ds.Radius.card)
            setPadding(dp(16), dp(16), dp(16), dp(18))
        }
        val coverHost = FrameLayout(this).apply {
            setBackgroundColor(Ds.colors.cover)
            Ds.clipRounded(this, Ds.Radius.control)
        }
        val img = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        coverHost.addView(img, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        if (item.duration > 0) {
            coverHost.addView(durationBadgeView(formatDuration(item.duration)), FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.END).apply {
                rightMargin = dp(8); bottomMargin = dp(8)
            })
        }
        val coverUrl = item.cover
        if (coverUrl.isNotBlank()) {
            CoverLoader.load(img, coverUrl + "@640w_400h.webp")
            coverHost.isFocusable = true
            coverHost.contentDescription = "预览封面"
            Ds.bindPressFeedback(coverHost)
            coverHost.setOnClickListener { ImagePreviewDialog.show(this, listOf(coverUrl), 0) }
        }
        val previewW = ((LayoutMode.centeredMaxWidthPx(this, 1160) - dp(68)) * 0.44f - dp(32)).toInt().coerceAtLeast(dp(220))
        val previewH = (previewW * 9f / 16f).toInt().coerceIn(dp(150), dp(260))
        card.addView(coverHost, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, previewH))

        card.addView(TextView(this).apply {
            text = item.title
            textSize = 16.5f
            typeface = Ds.display(bold = true)
            setTextColor(Ds.colors.text)
            maxLines = 3
            ellipsize = TextUtils.TruncateAt.END
            setLineSpacing(dp(3).toFloat(), 1f)
        }, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(14)
        })
        card.addView(TextView(this).apply {
            text = item.owner.ifBlank { "哔哩哔哩用户" }
            textSize = 13.5f
            typeface = Ds.body(bold = true)
            setTextColor(Ds.colors.muted)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(8)
        })
        val meta = buildList {
            if (item.duration > 0) add("时长 ${formatDuration(item.duration)}")
            if (item.publishedAt > 0L) add("发布 ${formatDate(item.publishedAt)}")
        }
        if (meta.isNotEmpty()) {
            card.addView(TextView(this).apply {
                text = meta.joinToString(" · ")
                textSize = 12f
                fontFeatureSettings = "tnum"
                setTextColor(Ds.colors.subtle)
            }, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(6)
            })
        }
        return card
    }

    private fun buildVideoInfoCard(): View {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = Ds.card(this@DownloadPickerActivity, Ds.colors.surface, Ds.colors.lineSoft, Ds.Radius.card)
            setPadding(dp(12), dp(12), dp(12), dp(12))
        }
        val coverHost = FrameLayout(this).apply {
            setBackgroundColor(Ds.colors.cover)
            Ds.clipRounded(this, Ds.Radius.chip)
        }
        val img = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        coverHost.addView(img, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        if (item.duration > 0) {
            coverHost.addView(durationBadgeView(formatDuration(item.duration)), FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.END).apply {
                rightMargin = dp(5); bottomMargin = dp(5)
            })
        }
        val coverUrl = item.cover
        if (coverUrl.isNotBlank()) CoverLoader.load(img, coverUrl + "@480w_300h.webp")
        val smallCover = LayoutMode.isTablet && resources.configuration.screenWidthDp < 420
        card.addView(coverHost, if (smallCover) LinearLayout.LayoutParams(dp(88), dp(55))
            else LinearLayout.LayoutParams(dp(120), dp(74)))
        if (coverUrl.isNotBlank()) {
            coverHost.isFocusable = true
            coverHost.contentDescription = "预览封面"
            Ds.bindPressFeedback(coverHost)
            coverHost.setOnClickListener {
                ImagePreviewDialog.show(this, listOf(coverUrl), 0)
            }
        }

        val info = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
        }
        info.addView(TextView(this).apply {
            text = item.title
            textSize = if (LayoutMode.isTablet) 16f else 15f
            typeface = Ds.display(bold = true)
            setTextColor(Ds.colors.text)
            maxLines = if (LayoutMode.isTablet) 3 else 2
            ellipsize = TextUtils.TruncateAt.END
            setLineSpacing(dp(2).toFloat(), 1f)
        })
        info.addView(TextView(this).apply {
            text = item.owner.ifBlank { "哔哩哔哩用户" }
            textSize = 12.5f
            setTextColor(Ds.colors.muted)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(5)
        })
        val meta = buildList {
            if (item.duration > 0) add(formatDuration(item.duration))
            if (item.publishedAt > 0L) add(formatDate(item.publishedAt))
        }
        if (meta.isNotEmpty()) {
            info.addView(TextView(this).apply {
                text = meta.joinToString(" · ")
                textSize = 11.5f
                fontFeatureSettings = "tnum"
                setTextColor(Ds.colors.subtle)
            }, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(4)
            })
        }
        card.addView(info, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
            leftMargin = dp(12)
        })
        return card
    }

    private fun actionItemRow(
        title: String,
        subtitle: String,
        iconKind: Int,
        onClick: () -> Unit
    ): View = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(0, dp(12), 0, dp(12))

        val texts = LinearLayout(this@DownloadPickerActivity).apply {
            orientation = LinearLayout.VERTICAL
        }
        texts.addView(TextView(this@DownloadPickerActivity).apply {
            text = title
            textSize = 14.5f
            typeface = Ds.body(bold = true)
            setTextColor(Ds.colors.text)
        })
        texts.addView(TextView(this@DownloadPickerActivity).apply {
            text = subtitle
            textSize = 12f
            setTextColor(Ds.colors.muted)
        }, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(2)
        })
        addView(texts, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
            rightMargin = dp(12)
        })

        addView(ActionGlyph(this@DownloadPickerActivity, iconKind).apply {
            background = Ds.pill(this@DownloadPickerActivity, Ds.colors.accentSoft)
            isClickable = true
            contentDescription = if (iconKind == KIND_IMAGE) "保存封面到相册" else "下载音频"
            Ds.bindPressFeedback(this, 0.92f)
            setOnClickListener { onClick() }
        }, LinearLayout.LayoutParams(dp(36), dp(36)))
    }

    private fun dpf(value: Float): Float = value * resources.displayMetrics.density

    /**
     * 右侧圆形图标：与播放页 ActionIconView 同批 1.6dp 圆角线条，仅在图形右下角加一个小下箭头表示「下载」。
     * KIND_IMAGE=相框+山形，KIND_AUDIO=音符。
     */
    private inner class ActionGlyph(context: Context, private val kind: Int) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Ds.colors.accent
            strokeWidth = dpf(1.5f)
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }

        private val path = Path()

        override fun onDraw(canvas: Canvas) {
            val cx = width / 2f
            // 图形整体上移，给底部下箭头留位
            val cy = height / 2f - dpf(1.5f)
            val s = dpf(1f)
            when (kind) {
                KIND_IMAGE -> {
                    canvas.drawRoundRect(
                        cx - 6f * s, cy - 4.6f * s, cx + 6f * s, cy + 4.6f * s,
                        1.5f * s, 1.5f * s, paint
                    )
                    val peaks = path.apply {
                        rewind()
                        moveTo(cx - 4.8f * s, cy + 2.2f * s)
                        lineTo(cx - 1.6f * s, cy - 1.4f * s)
                        lineTo(cx + 1.0f * s, cy + 1.4f * s)
                        lineTo(cx + 3.0f * s, cy - 0.4f * s)
                        lineTo(cx + 5.0f * s, cy + 2.6f * s)
                    }
                    canvas.drawPath(peaks, paint)
                }
                else -> {
                    // 音符：符头 + 符干 + 符尾横梁
                    paint.style = Paint.Style.FILL
                    canvas.drawCircle(cx - 3.2f * s, cy + 3.4f * s, 2.2f * s, paint)
                    paint.style = Paint.Style.STROKE
                    canvas.drawLine(cx - 1.0f * s, cy + 3.4f * s, cx - 1.0f * s, cy - 4.2f * s, paint)
                    canvas.drawLine(cx - 1.0f * s, cy - 4.2f * s, cx + 4.6f * s, cy - 5.4f * s, paint)
                    canvas.drawLine(cx + 4.6f * s, cy - 5.4f * s, cx + 4.6f * s, cy - 1.0f * s, paint)
                    paint.style = Paint.Style.FILL
                    canvas.drawCircle(cx + 4.6f * s, cy + 0.2f * s, 2.2f * s, paint)
                }
            }
            // 右下角小下箭头：箭头尾部短横，与图形本身区分开
            paint.style = Paint.Style.STROKE
            canvas.drawLine(cx + 4.6f * s, cy + 7.4f * s, cx + 4.6f * s, cy + 11.0f * s, paint)
            val arrow = path.apply {
                rewind()
                moveTo(cx + 3.0f * s, cy + 9.6f * s)
                lineTo(cx + 4.6f * s, cy + 11.4f * s)
                lineTo(cx + 6.2f * s, cy + 9.6f * s)
            }
            canvas.drawPath(arrow, paint)
        }
    }

    // ── 合集下载页 ──────────────────────────────────────────

    private fun buildSeasonPage(season: UgcSeason): LinearLayout {
        val config = resources.configuration
        val tablet = LayoutMode.isTablet
        val isWide = if (tablet) tabletSplit else config.screenHeightDp < 440 && config.screenWidthDp >= 600
        val paneWidth = when {
            tablet -> (config.screenWidthDp / 3).coerceIn(352, 400)
            config.screenWidthDp < 720 -> 292
            else -> 320
        }
        val edge = if (isWide) Ds.Space.lg else tabletEdge
        val listWidth = config.screenWidthDp - edge * 2 - (if (isWide) paneWidth + 1 else 0)
        val gap = Ds.Space.md
        val minCard = 344 + (160 * (config.fontScale - 1f).coerceAtLeast(0f)).toInt()
        val columns = when {
            tablet -> ((listWidth + gap) / (minCard + gap)).coerceIn(1, 3)
            isWide -> ((config.screenWidthDp - paneWidth - 32) / 310).coerceIn(1, 3)
            else -> 1
        }
        val stackOptions = tablet && (isWide || listWidth < 440 * config.fontScale)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }

        // 顶部设置与操作控制区（简洁紧凑卡片）
        val controlCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = Ds.card(this@DownloadPickerActivity, Ds.colors.surface, Ds.colors.lineSoft, Ds.Radius.card)
            setPadding(dp(14), dp(12), dp(14), dp(10))
        }

        // 第 1 行：合集标题 + 集数
        controlCard.addView(TextView(this).apply {
            text = season.title.ifBlank { item.title }
            textSize = if (tablet) 16f else 14.5f
            typeface = Ds.display(bold = true)
            setTextColor(Ds.colors.text)
            maxLines = if (tablet) 2 else 1
            ellipsize = TextUtils.TruncateAt.END
        })

        // 第 2 行：已选 xx/xx 集 | 排序胶囊 | 全选/取消全选按钮
        val topActionRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(10), 0, dp(8))
        }
        seasonCountLabel = TextView(this).apply {
            textSize = 13f
            typeface = Ds.body(bold = true)
            fontFeatureSettings = "tnum"
            setTextColor(Ds.colors.text)
        }
        topActionRow.addView(seasonCountLabel, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

        // 排序按钮
        val sortBtn = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = sortChipBackground(sortOrder)
            setPadding(dp(10), dp(5), dp(10), dp(5))
            isClickable = true
            Ds.bindPressFeedback(this, 0.94f)
        }
        seasonSortChip = sortBtn
        seasonSortLabel = TextView(this).apply {
            text = sortLabel(sortOrder)
            textSize = 12f
            typeface = Ds.body(bold = true)
            setTextColor(sortTint(sortOrder))
        }
        val sortIcon = Ds.sortOrderIcon(this, sortOrder, sortTint(sortOrder)) as SortOrderIconView
        seasonSortIcon = sortIcon
        sortBtn.addView(sortIcon,
            LinearLayout.LayoutParams(dp(13), dp(13)).apply { rightMargin = dp(4) })
        sortBtn.addView(seasonSortLabel)
        sortBtn.setOnClickListener { showSeasonSortSheet() }
        topActionRow.addView(sortBtn, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            rightMargin = dp(8)
        })

        seasonSelectAllBtn = TextView(this).apply {
            textSize = 12f
            typeface = Ds.body(bold = true)
            setTextColor(Ds.colors.accent)
            background = Ds.pill(this@DownloadPickerActivity, Ds.colors.accentSoft)
            setPadding(dp(12), dp(5), dp(12), dp(5))
            isClickable = true
            Ds.bindPressFeedback(this, 0.94f)
            setOnClickListener { toggleSeasonSelectAll() }
        }
        topActionRow.addView(seasonSelectAllBtn)
        if (tablet) {
            topActionRow.setPadding(0, dp(Ds.Space.sm), 0, dp(Ds.Space.sm))
            sortBtn.isFocusable = true
            sortBtn.minimumHeight = dp(44)
            seasonSelectAllBtn.isFocusable = true
            seasonSelectAllBtn.gravity = Gravity.CENTER
            seasonSelectAllBtn.minHeight = dp(44)
            if ((if (isWide) paneWidth else listWidth) < 320 * config.fontScale) {
                topActionRow.removeView(seasonCountLabel)
                controlCard.addView(seasonCountLabel, LinearLayout.LayoutParams(-1, -2).apply {
                    topMargin = dp(Ds.Space.sm)
                })
            }
        }
        controlCard.addView(topActionRow)

        controlCard.addView(divider(0, 0))

        // 第 3 行：画质选择（左侧） + 仅下载音频（右侧开关）
        val optionsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            if (stackOptions) orientation = LinearLayout.VERTICAL
            setPadding(0, dp(10), 0, dp(2))
        }
        seasonQualityRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            Ds.bindPressFeedback(this, 0.96f)
            setOnClickListener {
                if (audioOnlyInSeason || qualities.isEmpty()) return@setOnClickListener
                showQualitySheet(qualities, group.quality) { q ->
                    group.quality = q
                    seasonQualityValue.text = qLabel(q)
                }
            }
        }
        seasonQualityRow.addView(TextView(this).apply {
            text = "画质："
            textSize = 13f
            setTextColor(Ds.colors.muted)
        })
        seasonQualityValue = TextView(this).apply {
            text = group.quality?.let { qLabel(it) } ?: "自动"
            textSize = 13f
            typeface = Ds.body(bold = true)
            setTextColor(Ds.colors.text)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        seasonQualityRow.addView(seasonQualityValue, LinearLayout.LayoutParams(
            0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        seasonQualityRow.addView(Ds.chevronRightIcon(this, Ds.colors.muted),
            LinearLayout.LayoutParams(dp(12), dp(12)).apply { leftMargin = dp(4); rightMargin = dp(12) })

        if (tablet) {
            seasonQualityRow.minimumHeight = dp(Ds.Space.huge)
            seasonQualityRow.isFocusable = true
            seasonQualityRow.background = Ds.card(this, Ds.colors.surfaceRaised, null, Ds.Radius.control)
            seasonQualityRow.setPadding(dp(Ds.Space.md), dp(Ds.Space.sm), 0, dp(Ds.Space.sm))
            seasonQualityValue.maxLines = 2
            seasonQualityValue.setTextColor(Ds.colors.accent)
        }
        optionsRow.addView(seasonQualityRow, if (stackOptions) LinearLayout.LayoutParams(-1, -2)
            else LinearLayout.LayoutParams(0, -2, 1f))

        if (!tablet) optionsRow.addView(TextView(this).apply {
            text = "仅音频"
            textSize = 13f
            typeface = Ds.body(bold = true)
            setTextColor(Ds.colors.text)
        }, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            rightMargin = dp(6)
        })
        seasonAudioSwitch = Switch(this).apply {
            contentDescription = "仅音频"
            isChecked = audioOnlyInSeason
            buttonTintList = switchTint()
            trackTintList = switchTint()
            if (tablet) {
                text = "仅音频"
                textSize = 14f
                typeface = Ds.body(true)
                setTextColor(Ds.colors.text)
                switchPadding = dp(Ds.Space.sm)
                minimumHeight = dp(Ds.Space.huge)
                if (!stackOptions) setPadding(dp(Ds.Space.lg), 0, 0, 0)
            } else {
                scaleX = 0.88f
                scaleY = 0.88f
            }
            setOnCheckedChangeListener { _, checked ->
                audioOnlyInSeason = checked
                seasonQualityRow.isEnabled = !checked
                seasonQualityRow.alpha = if (checked) 0.4f else 1f
                refreshSeasonSummary()
            }
        }
        seasonQualityRow.isEnabled = !audioOnlyInSeason
        seasonQualityRow.alpha = if (audioOnlyInSeason) 0.4f else 1f
        if (stackOptions) optionsRow.addView(seasonAudioSwitch, LinearLayout.LayoutParams(-1, -2))
        else optionsRow.addView(seasonAudioSwitch)
        controlCard.addView(optionsRow)

        seasonConfirmBtn = TextView(this).apply {
            textSize = 15f
            typeface = Ds.body(bold = true)
            gravity = Gravity.CENTER
            setTextColor(Ds.colors.onAccent)
            background = Ds.pill(this@DownloadPickerActivity, Ds.colors.accent)
            Ds.bindPressFeedback(this, 0.97f)
            setOnClickListener { enqueueSelectedSeasonEpisodes(season) }
        }

        // 合集分集列表（平板 2 列网格、手机单列，均支持 ViewHolder 高效复用）
        seasonListView = ListView(this).apply {
            divider = null
            dividerHeight = 0
            clipToPadding = false
            if (tablet) setPadding(dp(edge), dp(if (isWide) edge else gap), dp(edge), 0)
            else setPadding(dp(Ds.Space.md), dp(Ds.Space.sm), dp(Ds.Space.md), 0)
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            setSelector(android.R.color.transparent)
        }
        seasonListView.adapter = SeasonEpisodeAdapter(cols = columns)

        if (isWide) {
            root.orientation = LinearLayout.HORIZONTAL
            val leftPane = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundColor(Ds.colors.surface)
                val inset = dp(if (tablet) edge else 12)
                setPadding(inset, inset, inset, inset)
            }
            val heroCoverHost = FrameLayout(this).apply {
                setBackgroundColor(Ds.colors.cover)
                Ds.clipRounded(this, Ds.Radius.control)
            }
            val heroCover = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
            heroCoverHost.addView(heroCover, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
            if (config.screenHeightDp >= 520 && season.cover.isNotBlank()) {
                CoverLoader.load(heroCover, season.cover + "@480w_300h.webp")
                leftPane.addView(heroCoverHost, LinearLayout.LayoutParams(-1, dp(148)).apply { bottomMargin = dp(12) })
            }
            leftPane.addView(controlCard, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            leftPane.addView(View(this), LinearLayout.LayoutParams(1, 0, 1f))
            leftPane.addView(seasonConfirmBtn, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(48)).apply { topMargin = dp(14) })

            root.addView(ScrollView(this).apply {
                isFillViewport = true
                addView(leftPane)
            }, LinearLayout.LayoutParams(dp(paneWidth), LinearLayout.LayoutParams.MATCH_PARENT))
            root.addView(View(this).apply { setBackgroundColor(Ds.colors.lineSoft) },
                LinearLayout.LayoutParams(Ds.hairline(this), LinearLayout.LayoutParams.MATCH_PARENT))
            root.addView(seasonListView, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f))
        } else {
            val controls = if (tablet) object : ScrollView(this) {
                override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                    // 短窗口也要给列表和确认按钮留出空间。
                    val limit = MeasureSpec.getSize(heightMeasureSpec) / 2
                    super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(limit, MeasureSpec.AT_MOST))
                }
            }.apply { addView(controlCard) } else controlCard
            root.addView(controls, LinearLayout.LayoutParams(-1, -2).apply {
                leftMargin = dp(if (tablet) edge else 14)
                rightMargin = leftMargin
                topMargin = dp(if (tablet) Ds.Space.lg else 12)
            })
            root.addView(seasonListView, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))

            val bottomBar = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundColor(Ds.colors.surface)
                val inset = dp(if (tablet) edge else 16)
                setPadding(inset, dp(8), inset, dp(12))
            }
            bottomBar.addView(seasonConfirmBtn, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(48)))
            root.addView(bottomBar, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        }

        refreshSeasonEpisodesList()
        val current = displayedEpisodes.indexOfFirst { it.episode.cid > 0 && it.episode.cid == item.cid }
        seasonListView.setSelection(group.firstRow ?: (current / columns - 1).coerceAtLeast(0))
        return root
    }

    private fun refreshSeasonEpisodesList() {
        val entries = group.entries
        displayedEpisodes = if (group.season.isMultiPage) {
            if (sortOrder == DownloadManager.SeasonSortOrder.NEWEST_FIRST) entries.asReversed() else entries
        } else {
            val byEpisode = entries.associateBy { it.episode }
            DownloadManager.sortEpisodes(entries.map { it.episode }, sortOrder).map { byEpisode.getValue(it) }
        }
        (seasonListView.adapter as? BaseAdapter)?.notifyDataSetChanged()
        refreshSeasonSummary()
    }

    private fun toggleSeasonSelectAll() {
        val downloadables = displayedEpisodes.filter { !it.episode.charge }
        val allSelected = downloadables.isNotEmpty() && downloadables.all { it.key in selectedEpisodes }
        if (allSelected) {
            downloadables.forEach { selectedEpisodes.remove(it.key) }
        } else {
            downloadables.forEach { selectedEpisodes.add(it.key) }
        }
        (seasonListView.adapter as? BaseAdapter)?.notifyDataSetChanged()
        refreshSeasonSummary()
    }

    private fun refreshSeasonSummary() {
        val total = displayedEpisodes.size
        val downloadables = displayedEpisodes.filter { !it.episode.charge }
        val selectedCount = downloadables.count { it.key in selectedEpisodes }
        seasonCountLabel.text = "已选 $selectedCount / $total 集"
        val allSelected = downloadables.isNotEmpty() && selectedCount == downloadables.size
        seasonSelectAllBtn.text = if (allSelected) "取消全选" else "全选"
        val modeLabel = if (audioOnlyInSeason) "音频" else "视频"
        seasonConfirmBtn.text = if (selectedCount == 0) "请选择要下载的分集" else "下载已选 $selectedCount 集（$modeLabel）"
        seasonConfirmBtn.isEnabled = selectedCount > 0
        seasonConfirmBtn.alpha = if (selectedCount == 0) 0.5f else 1f
    }

    private fun enqueueCurrent(q: DownloadQuality?) {
        val parts = groups.firstOrNull { it.season.isMultiPage }
        val current = parts?.entries?.firstOrNull { it.episode.cid == item.cid }
        val added = if (parts != null && current != null) {
            enqueueEpisodes(parts, listOf(current), q)
        } else {
            DownloadManager.enqueueMediaBatch(this, listOf(DownloadManager.MediaEntry(item)), q)
        }
        val message = when {
            item.cid <= 0 || item.bvid.isBlank() -> "分集信息缺失"
            added == 0 -> "下载管理中已有该任务"
            q == null -> "已加入音频下载队列"
            else -> "已加入视频下载：${q.label}"
        }
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    private fun enqueueSelectedSeasonEpisodes(season: UgcSeason) {
        val chosen = displayedEpisodes.filter { !it.episode.charge && it.key in selectedEpisodes }
        if (chosen.isEmpty()) {
            Toast.makeText(this, "请先选择要下载的分集", Toast.LENGTH_SHORT).show()
            return
        }
        val q = if (audioOnlyInSeason) null else (group.quality ?: return)
        if (q != null && q.needsVip && !BiliSessionStore.isBigVip()) {
            Toast.makeText(this, "${q.label} 需要大会员权限", Toast.LENGTH_SHORT).show()
            return
        }
        val (ready, missing) = chosen.partition { it.episode.cid > 0L }
        val added = enqueueEpisodes(group, ready, q)
        // 多 P 详情只给出默认分集 cid，不能用它替代其他 P。
        val unresolved = missing.filter { !season.isMultiPage && resolving.add("${group.id}:${it.key}:${q?.qn}") }
        unresolved.chunked(12).forEach { detailBatches.addLast(DetailBatch(group, q, it)) }
        pumpDetails()
        val pending = unresolved.size
        val modeLabel = if (audioOnlyInSeason) "音频" else "视频"
        val message = when {
            pending > 0 -> "已加入 $added 个$modeLabel，正在获取 $pending 个视频信息"
            added > 0 -> "已加入 $added 个${modeLabel}到下载队列"
            else -> "没有可新增的下载任务"
        }
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    private fun enqueueEpisodes(source: Group, entries: List<IndexedEpisode>, q: DownloadQuality?): Int {
        val season = source.season
        val fallbackOwner = if (source.id.startsWith("fav-")) "" else item.owner
        val media = entries.map { entry ->
            val ep = entry.episode
            val video = item.copy(
                bvid = ep.bvid, aid = ep.aid, cid = ep.cid, title = ep.title, duration = ep.duration,
                publishedAt = ep.publishedAt, owner = ep.owner.ifBlank { fallbackOwner },
                charge = ep.charge, season = null, partSeason = null, cover = ep.cover.ifBlank { season.cover }
            )
            DownloadManager.MediaEntry(video, entry.originalIndex + 1)
        }
        return DownloadManager.enqueueMediaBatch(this, media, q, source.id, season.title.ifBlank { item.title }, season.cover)
    }

    // fetchDetail 回调在主线程。切换分组、画质或再次点击也共用这三个请求名额。
    private fun pumpDetails() {
        val batch = detailBatches.firstOrNull() ?: return
        while (detailRequests.size < 3 && batch.next < batch.entries.size) {
            val index = batch.next++
            val entry = batch.entries[index]
            val ep = entry.episode
            detailRequests[index] = BiliApi.fetchDetail(ep.bvid, ep.aid) { detail, _, _ ->
                detailRequests.remove(index)
                if (isFinishing || isDestroyed) return@fetchDetail
                if (detail != null && detail.cid > 0 && detail.bvid.isNotBlank() && !detail.charge) {
                    batch.resolved[index] = IndexedEpisode(entry.originalIndex, ep.copy(
                        cid = detail.cid, aid = detail.aid, bvid = detail.bvid,
                        cover = ep.cover.ifBlank { detail.cover }, owner = ep.owner.ifBlank { detail.owner },
                        duration = detail.duration, publishedAt = detail.publishedAt
                    ))
                }
                if (detailRequests.isEmpty() && batch.next == batch.entries.size) {
                    detailBatches.removeFirst()
                    batch.entries.forEach { resolving.remove("${batch.source.id}:${it.key}:${batch.quality?.qn}") }
                    val resolved = batch.resolved.filterNotNull()
                    enqueueEpisodes(batch.source, resolved, batch.quality)
                    val failed = batch.entries.size - resolved.size
                    if (failed > 0) Toast.makeText(this, "$failed 个视频获取分集信息失败", Toast.LENGTH_SHORT).show()
                }
                pumpDetails()
            }
        }
    }

    override fun onDestroy() {
        detailRequests.values.forEach { it.cancel() }
        detailRequests.clear()
        detailBatches.clear()
        resolving.clear()
        super.onDestroy()
    }

    private fun showSeasonSortSheet() {
        val options = if (group.season.isMultiPage) listOf(
            DownloadManager.SeasonSortOrder.DEFAULT to "按分集正序",
            DownloadManager.SeasonSortOrder.NEWEST_FIRST to "按分集倒序"
        ) else listOf(
            DownloadManager.SeasonSortOrder.DEFAULT to "默认排序",
            DownloadManager.SeasonSortOrder.OLDEST_FIRST to "发布时间从旧到新",
            DownloadManager.SeasonSortOrder.NEWEST_FIRST to "发布时间从新到旧"
        )
        val dialog = Dialog(this)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        dialog.setCanceledOnTouchOutside(true)
        dialog.window?.attributes?.gravity = Gravity.BOTTOM

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = Ds.card(this@DownloadPickerActivity, Ds.colors.surface, Ds.colors.lineSoft, Ds.Radius.dialog)
            setPadding(dp(18), dp(18), dp(18), dp(14))
        }
        root.addView(TextView(this).apply {
            text = "${group.label}排序"
            textSize = 16f
            typeface = Ds.display(bold = true)
            setTextColor(Ds.colors.text)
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
                    this@DownloadPickerActivity,
                    if (selected) Ds.colors.accentSoft else Color.TRANSPARENT,
                    null,
                    Ds.Radius.control,
                    0
                )
                isFocusable = true
                Ds.bindPressFeedback(this)
                setOnClickListener {
                    sortOrder = order
                    seasonSortLabel.text = sortLabel(order)
                    seasonSortLabel.setTextColor(sortTint(order))
                    seasonSortIcon?.update(order, sortTint(order))
                    seasonSortChip.background = sortChipBackground(order)
                    refreshSeasonEpisodesList()
                    seasonListView.setSelection(0)
                    dialog.dismiss()
                }
            }
            row.addView(TextView(this).apply {
                text = label
                textSize = 14f
                typeface = Ds.body(bold = selected)
                setTextColor(if (selected) Ds.colors.accent else Ds.colors.text)
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            if (selected) {
                row.addView(Ds.checkIcon(this, Ds.colors.accent), LinearLayout.LayoutParams(dp(16), dp(16)))
            }
            root.addView(row)
        }
        dialog.setContentView(root)
        dialog.show()
        LayoutMode.applyDialogWidth(dialog, this, maxTabletDp = 460, phoneMarginDp = 24)
    }

    private fun sortLabel(order: DownloadManager.SeasonSortOrder): String = when {
        !group.season.isMultiPage -> order.seasonLabel()
        order == DownloadManager.SeasonSortOrder.NEWEST_FIRST -> "倒序"
        else -> "正序"
    }

    private fun sortTint(order: DownloadManager.SeasonSortOrder): Int =
        if (order == DownloadManager.SeasonSortOrder.DEFAULT) Ds.colors.muted else Ds.colors.accent

    private fun sortChipBackground(order: DownloadManager.SeasonSortOrder) =
        if (order == DownloadManager.SeasonSortOrder.DEFAULT) {
            Ds.pill(this, Ds.colors.surfaceRaised, Ds.colors.lineSoft)
        } else {
            Ds.pill(this, Ds.colors.accentSoft, Ds.colors.accent)
        }

    private inner class SeasonEpisodeAdapter(private val cols: Int = 1) : BaseAdapter() {
        override fun getCount(): Int = (displayedEpisodes.size + cols - 1) / cols
        override fun getItem(position: Int): IndexedEpisode = displayedEpisodes[position * cols]
        override fun getItemId(position: Int): Long = position.toLong()

        private fun createEpisodeCard(): Pair<LinearLayout, EpisodeHolder> {
            val card = LinearLayout(this@DownloadPickerActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = Ds.card(
                    this@DownloadPickerActivity,
                    Ds.colors.surface,
                    Ds.colors.lineSoft,
                    Ds.Radius.card
                )
                setPadding(dp(8), dp(8), dp(8), dp(8))
                isFocusable = true
                Ds.bindPressFeedback(this, 0.98f)
            }
            val thumbHost = FrameLayout(this@DownloadPickerActivity).apply {
                setBackgroundColor(Ds.colors.cover)
            }
            Ds.clipRounded(thumbHost, Ds.Radius.hairline)
            val thumb = ImageView(this@DownloadPickerActivity).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
            }
            val durationBadge = durationBadgeView("")
            thumbHost.addView(thumb, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
            thumbHost.addView(durationBadge, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.END).apply {
                rightMargin = dp(4); bottomMargin = dp(4)
            })
            val compact = group.season.isMultiPage || resources.configuration.screenWidthDp < 720 ||
                (LayoutMode.isTablet && cols > 1)
            card.addView(thumbHost, LinearLayout.LayoutParams(
                dp(if (compact) 76 else 92), dp(if (compact) 48 else 56)))

            val textCol = LinearLayout(this@DownloadPickerActivity).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val titleTv = TextView(this@DownloadPickerActivity).apply {
                textSize = if (LayoutMode.isTablet) 14.5f else 13.5f
                typeface = Ds.body(bold = true)
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
                setLineSpacing(dp(2).toFloat(), 1f)
            }
            val metaTv = TextView(this@DownloadPickerActivity).apply {
                textSize = 11.5f
                fontFeatureSettings = "tnum"
                setTextColor(Ds.colors.muted)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }
            textCol.addView(titleTv)
            textCol.addView(metaTv, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(4)
            })
            card.addView(textCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                leftMargin = dp(10); rightMargin = dp(6)
            })

            val checkBox = CheckBox(this@DownloadPickerActivity).apply {
                isClickable = false
                isFocusable = false
                buttonTintList = ColorStateList(
                    arrayOf(
                        intArrayOf(-android.R.attr.state_checked),
                        intArrayOf(android.R.attr.state_checked)
                    ),
                    intArrayOf(Ds.colors.muted, Ds.colors.accent)
                )
            }
            card.addView(checkBox, LinearLayout.LayoutParams(dp(34), dp(34)))
            return card to EpisodeHolder(card, thumb, durationBadge, titleTv, metaTv, checkBox)
        }

        private fun bindEpisodeHolder(holder: EpisodeHolder, entry: IndexedEpisode?) {
            if (entry == null) {
                holder.card.visibility = View.INVISIBLE
                holder.card.isClickable = false
                holder.boundCover = null
                CoverLoader.clear(holder.thumb)
                return
            }
            holder.card.visibility = View.VISIBLE
            holder.card.isClickable = true
            val ep = entry.episode
            val isChecked = !ep.charge && entry.key in selectedEpisodes

            val coverUrl = ep.cover.ifBlank { group.season.cover }
            if (holder.boundCover != coverUrl) {
                CoverLoader.clear(holder.thumb)
                holder.boundCover = coverUrl
                if (coverUrl.isNotBlank()) CoverLoader.load(holder.thumb, coverUrl + "@320w_200h.webp")
            }
            if (ep.duration > 0) {
                holder.durationBadge.text = formatDuration(ep.duration)
                holder.durationBadge.visibility = View.VISIBLE
            } else {
                holder.durationBadge.visibility = View.GONE
            }

            val current = ep.cid > 0 && ep.cid == item.cid
            holder.titleTv.text = ep.title
            holder.titleTv.setTextColor(when {
                ep.charge -> Ds.colors.muted
                current -> Ds.colors.accent
                else -> Ds.colors.text
            })
            val pub = if (ep.publishedAt > 0L) formatDate(ep.publishedAt) else "P${entry.originalIndex + 1}"
            holder.metaTv.text = buildString {
                if (current) append("当前 · ")
                if (group.season.isMultiPage) append("P${entry.originalIndex + 1}")
                else append("第 ${entry.originalIndex + 1} 集")
                if (!group.season.isMultiPage && ep.publishedAt > 0L) append(" · ").append(pub)
                if (ep.charge) append(" · 充电专属")
            }

            holder.card.contentDescription = "${holder.metaTv.text}，${ep.title}，${if (isChecked) "已选" else "未选"}"
            holder.checkBox.isEnabled = !ep.charge
            holder.checkBox.isChecked = isChecked
            holder.card.background = if (isChecked) {
                Ds.card(this@DownloadPickerActivity, Ds.colors.accentSoft, Ds.colors.accent, Ds.Radius.card)
            } else {
                Ds.card(this@DownloadPickerActivity, Ds.colors.surface, Ds.colors.lineSoft, Ds.Radius.card)
            }
            holder.card.setOnClickListener {
                if (ep.charge) {
                    Toast.makeText(this@DownloadPickerActivity, "充电专属分集暂不支持下载", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                if (entry.key in selectedEpisodes) selectedEpisodes.remove(entry.key)
                else selectedEpisodes.add(entry.key)
                notifyDataSetChanged()
                refreshSeasonSummary()
            }
        }

        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
            val row: LinearLayout
            val holders: List<EpisodeHolder>
            if (convertView == null) {
                row = LinearLayout(this@DownloadPickerActivity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    setPadding(0, 0, 0, dp(if (LayoutMode.isTablet) Ds.Space.md else if (cols > 1) 10 else 8))
                }
                val list = ArrayList<EpisodeHolder>(cols)
                for (c in 0 until cols) {
                    val (card, holder) = createEpisodeCard()
                    row.addView(card, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        if (LayoutMode.isTablet) height = LinearLayout.LayoutParams.MATCH_PARENT
                        if (c < cols - 1) rightMargin = dp(if (LayoutMode.isTablet) Ds.Space.md else 10)
                    })
                    list.add(holder)
                }
                holders = list
                row.tag = holders
            } else {
                row = convertView as LinearLayout
                @Suppress("UNCHECKED_CAST")
                holders = row.tag as List<EpisodeHolder>
            }
            val base = position * cols
            for (c in 0 until cols) {
                bindEpisodeHolder(holders[c], displayedEpisodes.getOrNull(base + c))
            }
            return row
        }
    }

    private class EpisodeHolder(
        val card: LinearLayout,
        val thumb: ImageView,
        val durationBadge: TextView,
        val titleTv: TextView,
        val metaTv: TextView,
        val checkBox: CheckBox,
        var boundCover: String? = null
    )

    // ── 画质选择弹窗 & 辅助 ──────────────────────────────────

    private fun showQualitySheet(
        list: List<DownloadQuality>,
        current: DownloadQuality?,
        onPick: (DownloadQuality) -> Unit
    ) {
        val dialog = Dialog(this)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        dialog.setCanceledOnTouchOutside(true)
        if (!LayoutMode.isTablet) dialog.window?.attributes?.gravity = Gravity.BOTTOM

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = Ds.card(this@DownloadPickerActivity, Ds.colors.surface, Ds.colors.lineSoft, Ds.Radius.dialog)
            setPadding(dp(18), dp(18), dp(18), dp(12))
        }
        root.addView(TextView(this).apply {
            text = "选择画质"
            textSize = 16f
            typeface = Ds.display(bold = true)
            setTextColor(Ds.colors.text)
        }, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(10)
        })
        list.forEach { q ->
            val selected = q == current
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(50)
                setPadding(dp(12), dp(6), dp(12), dp(6))
                background = Ds.card(
                    this@DownloadPickerActivity,
                    if (selected) Ds.colors.accentSoft else Color.TRANSPARENT,
                    null,
                    Ds.Radius.control,
                    0
                )
                isFocusable = true
                Ds.bindPressFeedback(this)
                setOnClickListener {
                    onPick(q)
                    dialog.dismiss()
                }
            }
            row.addView(TextView(this).apply {
                text = qLabel(q)
                textSize = 14f
                typeface = Ds.body(bold = selected)
                setTextColor(if (selected) Ds.colors.accent else Ds.colors.text)
                maxLines = if (LayoutMode.isTablet) 2 else 1
                ellipsize = TextUtils.TruncateAt.END
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            if (q.needsVip) {
                row.addView(TextView(this).apply {
                    text = "大会员"
                    textSize = 10.5f
                    typeface = Ds.body(bold = true)
                    setTextColor(Ds.colors.accent)
                    background = Ds.pill(this@DownloadPickerActivity, Ds.colors.accentSoft)
                    setPadding(dp(8), dp(3), dp(8), dp(3))
                }, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    rightMargin = dp(8)
                })
            }
            if (selected) {
                row.addView(Ds.checkIcon(this, Ds.colors.accent), LinearLayout.LayoutParams(dp(16), dp(16)))
            }
            root.addView(row)
        }
        dialog.setContentView(if (LayoutMode.isTablet) ScrollView(this).apply { addView(root) } else root)
        dialog.show()
        LayoutMode.applyDialogWidth(dialog, this, maxTabletDp = 460, phoneMarginDp = 24)
    }

    private fun durationBadgeView(text: String): TextView = TextView(this).apply {
        this.text = text
        textSize = 10f
        typeface = Ds.body(bold = true)
        fontFeatureSettings = "tnum"
        setTextColor(Ds.colors.onAccent)
        background = Ds.card(this@DownloadPickerActivity, Ds.colors.scrim, null, 4, 0)
        setPadding(dp(5), dp(1), dp(5), dp(1))
    }

    private fun sectionLabel(text: String, topMargin: Int): TextView = TextView(this).apply {
        this.text = text
        textSize = 12.5f
        typeface = Ds.body(bold = true)
        setTextColor(Ds.colors.muted)
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            this.topMargin = topMargin
            bottomMargin = dp(8)
        }
    }

    private fun divider(leftInset: Int = 0, rightInset: Int = 0): View = View(this).apply {
        setBackgroundColor(Ds.colors.lineSoft)
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, Ds.hairline(this@DownloadPickerActivity)
        ).apply {
            leftMargin = leftInset
            rightMargin = rightInset
        }
    }

    private fun switchTint(): ColorStateList = ColorStateList(
        arrayOf(
            intArrayOf(-android.R.attr.state_checked),
            intArrayOf(android.R.attr.state_checked)
        ),
        intArrayOf(Ds.colors.line, Ds.colors.accent)
    )

    private fun qLabel(q: DownloadQuality): String =
        if (q.note.isBlank()) q.label else "${q.label} · ${q.note}"

    private fun formatDate(epochSeconds: Long): String {
        if (epochSeconds <= 0L) return ""
        return SimpleDateFormat("yyyy-MM-dd", Locale.CHINA).format(Date(epochSeconds * 1000L))
    }

    private fun availableDownloadQualities(acceptedQns: List<Int>): List<DownloadQuality> {
        val all = BiliApi.downloadQualities()
        val accepted = acceptedQns.toSet()
        return if (accepted.isEmpty()) all else all.filter { it.qn in accepted }.ifEmpty { all }
    }

    companion object {
        private const val KIND_IMAGE = 0
        private const val KIND_AUDIO = 1
        private const val EXTRA_KEY = "download_key"

        internal fun intent(context: Context, item: VideoItem, acceptedQns: List<Int>, favorite: FavoritePlayback? = null): Intent {
            val launch = Launch(item, acceptedQns.toList(), favorite)
            val key = LaunchPayloads.put(context, launch) { payload ->
                JSONObject().apply {
                    put("item", itemToJson(payload.item))
                    put("qualities", JSONArray(payload.acceptedQns))
                    payload.favorite?.let { put("favorite", FavoritePlaybackLauncher.toJson(it)) }
                }.toString()
            }
            return Intent(context, DownloadPickerActivity::class.java).putExtra(EXTRA_KEY, key)
        }

        private fun decodeLaunch(raw: String): Launch {
            val json = JSONObject(raw)
            val qualities = json.getJSONArray("qualities")
            return Launch(
                parseVideoItem(json.getJSONObject("item")),
                List(qualities.length()) { qualities.getInt(it) },
                json.optJSONObject("favorite")?.let(FavoritePlaybackLauncher::fromJson)
            )
        }

        private fun itemToJson(item: VideoItem): JSONObject = JSONObject().apply {
            put("bvid", item.bvid)
            put("title", item.title)
            put("owner", item.owner)
            put("cover", item.cover)
            put("views", item.views)
            put("duration", item.duration)
            put("description", item.description)
            put("publishedAt", item.publishedAt)
            put("cid", item.cid)
            put("aid", item.aid)
            put("ownerMid", item.ownerMid)
            put("ownerAvatar", item.ownerAvatar)
            put("replyCount", item.replyCount)
            put("likes", item.likes)
            put("liked", item.liked)
            put("following", item.following)
            put("charge", item.charge)
            fun writeSeason(key: String, s: UgcSeason) {
                put(key, JSONObject().apply {
                    put("id", s.id)
                    put("title", s.title)
                    put("cover", s.cover)
                    put("isMultiPage", s.isMultiPage)
                    put("episodes", s.episodes.toEpisodeJson())
                })
            }
            item.season?.let { writeSeason("season", it) }
            item.partSeason?.let {
                if (it == item.season) put("sameParts", true) else writeSeason("partSeason", it)
            }
        }

        private fun parseVideoItem(o: JSONObject): VideoItem {
            fun readSeason(key: String) = o.optJSONObject(key)?.let { s ->
                UgcSeason(
                    id = s.optLong("id"), title = s.optString("title"), cover = s.optString("cover"),
                    episodes = s.getJSONArray("episodes").readEpisodes(), isMultiPage = s.optBoolean("isMultiPage")
                )
            }
            val season = readSeason("season")
            return VideoItem(
                partSeason = if (o.optBoolean("sameParts")) season else readSeason("partSeason"),
                bvid = o.optString("bvid"), title = o.optString("title"), owner = o.optString("owner"),
                cover = o.optString("cover"), views = o.optLong("views"), duration = o.optInt("duration"),
                description = o.optString("description"), publishedAt = o.optLong("publishedAt"),
                cid = o.optLong("cid"), aid = o.optLong("aid"), ownerMid = o.optLong("ownerMid"),
                ownerAvatar = o.optString("ownerAvatar"), replyCount = o.optLong("replyCount"),
                likes = o.optLong("likes"), liked = o.optBoolean("liked"),
                following = o.optBoolean("following"), season = season, charge = o.optBoolean("charge")
            )
        }
    }
}
