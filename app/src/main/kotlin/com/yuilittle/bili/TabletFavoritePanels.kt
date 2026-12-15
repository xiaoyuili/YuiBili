@file:Suppress("DEPRECATION")

package com.yuilittle.bili

import android.app.Activity
import android.app.Fragment
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.*
import android.widget.LinearLayout.LayoutParams as Line
import java.io.File
import kotlin.concurrent.thread

private fun EditText.watchText(change: () -> Unit) {
    addTextChangedListener(object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
        override fun afterTextChanged(s: Editable?) = change()
    })
}

private fun Context.folderInput(prompt: String) = EditText(this).apply {
    hint = prompt
    setSingleLine(true)
    textSize = 14f
    typeface = Ds.body()
    setTextColor(Ds.colors.text)
    setHintTextColor(Ds.colors.subtle)
    background = Ds.card(context, Ds.colors.surface, Ds.colors.lineSoft, Ds.Radius.control)
    val pad = dp(Ds.Space.md)
    setPadding(pad, pad, pad, pad)
}

private fun Context.folderText(label: String, size: Float = 14f) = TextView(this).apply {
    text = label
    textSize = size
    typeface = Ds.body(true)
    setTextColor(Ds.colors.text)
}

internal abstract class TabletFolderPanel(
    protected val host: Activity, private val close: () -> Unit
) : LinearLayout(host) {
    protected val session = BiliSessionStore.snapshot()
    protected val main = Handler(Looper.getMainLooper())
    private var finished = false
    private val frame = Rect()
    private val location = IntArray(2)
    private val layoutListener = ViewTreeObserver.OnGlobalLayoutListener {
        if (!current()) return@OnGlobalLayoutListener
        getWindowVisibleDisplayFrame(frame)
        getLocationOnScreen(location)
        val overlap = (location[1] + height - frame.bottom).coerceIn(0, height)
        if (paddingBottom != overlap) setPadding(paddingLeft, 0, paddingRight, overlap)
    }

    init {
        orientation = VERTICAL
        isClickable = true
        isFocusableInTouchMode = true
        setBackgroundColor(Ds.colors.bg)
        setPadding(dp(Ds.Space.lg), 0, dp(Ds.Space.lg), 0)
    }

    protected fun header(content: View) {
        val row = LinearLayout(host).apply { gravity = Gravity.CENTER_VERTICAL }
        row.addView(content, Line(0, -2, 1f))
        val button = FrameLayout(host).apply {
            contentDescription = "关闭"
            isFocusable = true
            addView(Ds.closeIcon(context), FrameLayout.LayoutParams(dp(Ds.Space.xl), dp(Ds.Space.xl), Gravity.CENTER))
            Ds.bindPressFeedback(this, 0.90f)
            setOnClickListener { finishPanel() }
        }
        row.addView(button, Line(dp(Ds.Space.huge), dp(Ds.Space.huge)).apply { marginStart = dp(Ds.Space.sm) })
        addView(row, Line(-1, -2).apply { topMargin = dp(Ds.Space.sm); bottomMargin = topMargin })
    }

    protected fun hideKeyboard() {
        if (hasFocus()) host.getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(windowToken, 0)
    }

    protected fun finishPanel(action: () -> Unit = close) {
        if (finished) return
        finished = true
        hideKeyboard()
        action()
    }

    protected fun current(): Boolean {
        if (finished || !isAttachedToWindow || host.isDestroyed || host.isFinishing) return false
        if (BiliSessionStore.isCurrent(session)) return true
        main.post { if (isAttachedToWindow) finishPanel() }
        return false
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        viewTreeObserver.addOnGlobalLayoutListener(layoutListener)
    }

    override fun onDetachedFromWindow() {
        finished = true
        viewTreeObserver.removeOnGlobalLayoutListener(layoutListener)
        main.removeCallbacksAndMessages(null)
        hideKeyboard()
        super.onDetachedFromWindow()
    }
}

internal class FavoriteEditorPanel(
    activity: Activity,
    private val folder: FavoriteFolder?,
    close: () -> Unit,
    private val saved: () -> Unit
) : TabletFolderPanel(activity, close) {
    private val name = host.folderInput("给收藏夹起个名字")
    private val intro = host.folderInput("简单描述这个收藏夹（可选）")
    private val privacy = Switch(host)
    private val preview = ImageView(host)
    private val coverHint = host.folderText("", 13f)
    private val save = host.folderText("保存", 15f)
    private var cover = folder?.cover.orEmpty()
    private var ready = folder == null
    private var uploading = false
    private var submitting = false
    private var picker: FavoriteCoverPicker? = null
    private var detailCall: okhttp3.Call? = null

    init {
        header(host.folderText(if (folder == null) "新建收藏夹" else "编辑收藏夹", 17f).apply { typeface = Ds.display() })
        val form = LinearLayout(host).apply { orientation = VERTICAL }
        val scroll = ScrollView(host).apply { addView(form, FrameLayout.LayoutParams(-1, -2)) }
        addView(scroll, Line(-1, 0, 1f))
        val coverBox = FrameLayout(host).apply {
            background = Ds.card(context, Ds.colors.cover, Ds.colors.lineSoft, Ds.Radius.control)
            Ds.clipRounded(this, Ds.Radius.control)
            isFocusable = true
            Ds.bindPressFeedback(this)
            setOnClickListener { pickCover() }
        }
        preview.scaleType = ImageView.ScaleType.CENTER_CROP
        coverBox.addView(preview, FrameLayout.LayoutParams(-1, -1))
        coverHint.gravity = Gravity.CENTER
        coverHint.setPadding(0, dp(Ds.Space.sm), 0, dp(Ds.Space.sm))
        coverBox.addView(coverHint, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        form.addView(coverBox, Line(dp(224), dp(140)))
        fun field(label: String, input: EditText) {
            form.addView(host.folderText(label), Line(-1, -2).apply { topMargin = dp(Ds.Space.lg) })
            form.addView(input, Line(-1, -2).apply { topMargin = dp(Ds.Space.sm) })
        }
        name.setText(folder?.name.orEmpty())
        name.imeOptions = EditorInfo.IME_ACTION_NEXT
        name.watchText { updateControls() }
        field("名称（必填）", name)
        intro.setSingleLine(false)
        intro.minLines = 2
        intro.maxLines = 4
        intro.gravity = Gravity.TOP or Gravity.START
        field("简介", intro)
        privacy.apply {
            text = "公开收藏夹"
            textSize = 14f
            typeface = Ds.body(true)
            setTextColor(Ds.colors.text)
            isChecked = folder?.isPublic ?: true
            val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
            thumbTintList = ColorStateList(states, intArrayOf(Ds.colors.accent, Ds.colors.muted))
            trackTintList = ColorStateList(states, intArrayOf(Ds.colors.accentSoft, Ds.colors.line))
            Ds.bindPressFeedback(this)
        }
        form.addView(privacy, Line(-1, dp(Ds.Space.huge)).apply { topMargin = dp(Ds.Space.sm) })
        form.addView(host.folderText("公开后其他人可以在你的主页看到", 12f).apply { setTextColor(Ds.colors.muted) })
        save.apply {
            gravity = Gravity.CENTER
            background = Ds.pill(context, Ds.colors.accent)
            setTextColor(Ds.colors.onAccent)
            isFocusable = true
            Ds.bindPressFeedback(this)
            setOnClickListener { if (ready) submit() else loadDetails() }
        }
        addView(save, Line(dp(112), dp(44)).apply {
            gravity = Gravity.END
            topMargin = dp(Ds.Space.sm)
            bottomMargin = dp(Ds.Space.lg)
        })
        updateControls()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (!ready && current()) loadDetails()
    }

    private fun updateControls() {
        name.isEnabled = ready && !submitting
        intro.isEnabled = name.isEnabled
        privacy.isEnabled = name.isEnabled
        save.text = when {
            detailCall != null -> "加载中…"
            !ready -> "重新加载"
            submitting -> "保存中…"
            else -> "保存"
        }
        save.isEnabled = !submitting && !uploading && detailCall == null && (!ready || name.text.isNotBlank())
        save.alpha = if (save.isEnabled) 1f else 0.45f
        coverHint.text = when {
            uploading -> "正在上传封面…"
            cover.isBlank() -> "选择封面（可选，16:10）"
            else -> "重新选择封面"
        }
        coverHint.setBackgroundColor(Ds.colors.surfaceRaised)
    }

    private fun toast(message: String) = Toast.makeText(host, message, Toast.LENGTH_SHORT).show()

    // FavoriteFolder 不含简介，详情读取成功前不允许用空简介覆盖原值。
    private fun loadDetails() {
        val id = folder?.id ?: return
        if (!current() || detailCall != null) return
        val request = BiliHttp.request("https://api.bilibili.com/x/v3/fav/folder/info?media_id=$id")
            .header("Cookie", session.cookie).build()
        val call = BiliHttp.client.newCall(request)
        detailCall = call
        updateControls()
        thread(name = "favorite-editor-info") {
            val data = runCatching {
                val root = call.execute().use(BiliHttp::json)
                check(root.getInt("code") == 0)
                root.getJSONObject("data").also { check(it.optLong("id", id) == id) }
            }.getOrNull()
            main.post {
                if (!current() || detailCall !== call) return@post
                detailCall = null
                if (data == null) {
                    toast("收藏夹信息加载失败，请重试")
                } else {
                    name.setText(data.optString("title").ifBlank { folder.name })
                    intro.setText(data.optString("intro"))
                    if (data.has("attr")) privacy.isChecked = (data.optInt("attr") and 1) == 0
                    cover = data.optString("cover", cover)
                    if (cover.startsWith("//")) cover = "https:$cover"
                    if (cover.isNotBlank()) CoverLoader.load(preview, cover)
                    ready = true
                }
                updateControls()
            }
        }
    }

    private fun pickCover() {
        if (!current() || !ready || submitting || uploading || picker != null) return
        hideKeyboard()
        val bridge = FavoriteCoverPicker()
        picker = bridge
        bridge.valid = { current() && picker === bridge }
        bridge.result = { path, error ->
            if (current() && picker === bridge) {
                picker = null
                if (error != null) toast(error)
                if (path != null) upload(File(path))
            }
        }
        runCatching { host.fragmentManager.beginTransaction().add(bridge, null).commit() }
            .onFailure { picker = null; toast("无法打开相册") }
    }

    private fun upload(file: File) {
        uploading = true
        updateControls()
        thread(name = "favorite-cover-read") {
            val bytes = runCatching { file.readBytes() }.getOrNull()
            runCatching { file.delete() }
            main.post {
                if (!current()) return@post
                if (bytes == null) {
                    uploading = false
                    updateControls()
                    toast("读取图片失败")
                    return@post
                }
                BiliApi.uploadCoverImage(bytes) { url, error ->
                    if (!current()) return@uploadCoverImage
                    uploading = false
                    if (url.isNullOrBlank()) toast(error ?: "封面上传失败") else {
                        cover = url
                        CoverLoader.clear(preview)
                        CoverLoader.load(preview, url)
                    }
                    updateControls()
                }
            }
        }
    }

    private fun submit() {
        val title = name.text.toString().trim()
        if (!current() || !ready || title.isEmpty() || submitting || uploading) return
        submitting = true
        hideKeyboard()
        updateControls()
        val description = intro.text.toString()
        val done: (Boolean, String?) -> Unit = { ok, error ->
            if (current()) {
                if (ok) {
                    toast(if (folder == null) "收藏夹已创建" else "已保存")
                    finishPanel(saved)
                } else {
                    submitting = false
                    updateControls()
                    toast(error ?: "操作失败")
                }
            }
        }
        if (folder == null) BiliApi.createFavoriteFolder(title, description, privacy.isChecked, cover, done)
        else BiliApi.editFavoriteFolder(folder.id, title, description, privacy.isChecked, cover, done)
    }

    override fun onDetachedFromWindow() {
        detailCall?.cancel()
        picker?.dismiss()
        picker = null
        CoverLoader.clear(preview)
        super.onDetachedFromWindow()
    }
}

internal class FavoriteCoverPicker : Fragment() {
    var valid: (() -> Boolean)? = null
    var result: ((String?, String?) -> Unit)? = null
    private var started = false

    override fun onStart() {
        super.onStart()
        if (valid?.invoke() != true) return dismiss()
        if (started) return
        started = true
        runCatching {
            startActivityForResult(Intent(Intent.ACTION_PICK).setType("image/*"), 1)
        }.recoverCatching {
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*"), 1)
        }.onFailure { complete(error = "无法打开相册") }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (valid?.invoke() != true || resultCode != Activity.RESULT_OK) return complete()
        if (requestCode == 1) {
            val uri = data?.data ?: return complete(error = "读取图片失败")
            runCatching {
                startActivityForResult(Intent(activity, CoverCropActivity::class.java)
                    .putExtra(CoverCropActivity.EXTRA_SOURCE_URI, uri.toString()), 2)
            }.onFailure { complete(error = "无法打开裁剪页面") }
        } else if (requestCode == 2) {
            val path = data?.getStringExtra(CoverCropActivity.EXTRA_RESULT_PATH)
            if (path == null) complete(error = "裁剪结果丢失") else complete(path)
        }
    }

    private fun complete(path: String? = null, error: String? = null) {
        result?.invoke(path, error)
        dismiss()
    }

    fun dismiss() {
        result = null
        valid = null
        fragmentManager?.beginTransaction()?.remove(this)?.commitAllowingStateLoss()
    }
}

internal class FolderSearchPanel(
    activity: Activity,
    private val folder: FavoriteFolder,
    close: () -> Unit
) : TabletFolderPanel(activity, close) {
    private val input = host.folderInput("收藏夹内搜索视频")
    private val list = ListView(host)
    private val status = host.folderText("", 13f)
    private val items = ArrayList<VideoItem>()
    private val seen = HashSet<String>()
    private var generation = 0
    private var query = ""
    private var nextPage = 1
    private var loading = false
    private var ended = true
    private var failed = false
    private val delayed = Runnable { loadPage() }
    private val rows = object : BaseAdapter() {
        override fun getCount() = items.size
        override fun getItem(position: Int) = items[position]
        override fun getItemId(position: Int) = position.toLong()
        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val row = convertView as? FolderVideoRow ?: FolderVideoRow(host)
            val video = getItem(position)
            val boundGeneration = generation
            row.bind(video)
            row.setOnClickListener {
                if (current() && generation == boundGeneration && items.getOrNull(position) === video) {
                    hideKeyboard()
                    VideoDetailActivity.open(host, video.bvid, video.aid, video.cid)
                }
            }
            return row
        }
    }

    init {
        input.imeOptions = EditorInfo.IME_ACTION_SEARCH
        input.background = null
        input.watchText { search(false) }
        input.setOnEditorActionListener { _, action, event ->
            if (action == EditorInfo.IME_ACTION_SEARCH ||
                (event?.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN)) {
                hideKeyboard()
                search(true)
                true
            } else false
        }
        val box = LinearLayout(host).apply {
            gravity = Gravity.CENTER_VERTICAL
            background = Ds.card(context, Ds.colors.surfaceRaised, Ds.colors.lineSoft, Ds.Radius.control)
            addView(Ds.searchIcon(context), Line(dp(Ds.Space.lg), dp(Ds.Space.lg)).apply { marginStart = dp(Ds.Space.md) })
            addView(input, Line(0, -2, 1f))
        }
        header(box)
        status.gravity = Gravity.CENTER
        status.setTextColor(Ds.colors.muted)
        Ds.bindPressFeedback(status)
        status.setOnClickListener { if (failed) loadPage() }
        list.apply {
            divider = null
            dividerHeight = dp(Ds.Space.sm)
            adapter = rows
            setRecyclerListener { (it as? FolderVideoRow)?.clearCover() }
            setOnScrollListener(object : AbsListView.OnScrollListener {
                override fun onScrollStateChanged(view: AbsListView, state: Int) {
                    if (state == AbsListView.OnScrollListener.SCROLL_STATE_TOUCH_SCROLL) hideKeyboard()
                }
                override fun onScroll(view: AbsListView, first: Int, visible: Int, total: Int) {
                    if (total > 0 && first + visible >= total - 3 && !failed && !ended && !loading) {
                        main.post { if (items.isNotEmpty() && !failed) loadPage() }
                    }
                }
            })
        }
        addView(list, Line(-1, 0, 1f))
        addView(status, Line(-1, dp(Ds.Space.huge)))
        showStatus("在「${folder.name}」中搜索")
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        main.post {
            if (current() && input.requestFocus()) {
                host.getSystemService(InputMethodManager::class.java)?.showSoftInput(input, InputMethodManager.SHOW_IMPLICIT)
            }
        }
    }

    private fun showStatus(message: String) {
        status.text = message
        status.isEnabled = failed
        status.visibility = if (message.isBlank()) GONE else VISIBLE
        list.visibility = if (items.isEmpty()) GONE else VISIBLE
    }

    private fun search(immediate: Boolean) {
        val text = input.text.toString().trim()
        if (text == query) {
            if (immediate && items.isEmpty()) {
                main.removeCallbacks(delayed)
                loadPage()
            }
            return
        }
        generation++
        main.removeCallbacks(delayed)
        query = text
        items.clear()
        seen.clear()
        nextPage = 1
        failed = false
        loading = false
        ended = text.isEmpty()
        rows.notifyDataSetChanged()
        list.setSelection(0)
        showStatus(if (ended) "在「${folder.name}」中搜索" else "搜索中…")
        if (!ended) main.postDelayed(delayed, if (immediate) 0L else 300L)
    }

    private fun loadPage() {
        if (!current() || loading || ended) return
        val expected = generation
        val page = nextPage
        loading = true
        failed = false
        showStatus(if (page == 1) "搜索中…" else "加载中…")
        BiliApi.fetchFavoriteVideos(folder.id, page = page, pageSize = 20, keyword = query) { videos, error, last ->
            if (!current() || expected != generation || page != nextPage) return@fetchFavoriteVideos
            loading = false
            if (error != null) {
                failed = true
                showStatus("$error，点击重试")
                return@fetchFavoriteVideos
            }
            val previous = items.size
            videos.filterTo(items) { seen.add(it.bvid) }
            nextPage++
            ended = last || (videos.isNotEmpty() && previous == items.size)
            rows.notifyDataSetChanged()
            showStatus(if (ended && items.isEmpty()) "当前收藏夹没有匹配的视频" else "")
            if (items.isEmpty() && !ended) main.post(delayed)
        }
    }

    override fun onDetachedFromWindow() {
        generation++
        for (i in 0 until list.childCount) (list.getChildAt(i) as? FolderVideoRow)?.clearCover()
        list.adapter = null
        super.onDetachedFromWindow()
    }
}

private class FolderVideoRow(context: Context) : LinearLayout(context) {
    private val image = ImageView(context)
    private val play = context.folderText("", 11f)
    private val duration = context.folderText("", 11f)
    private val title = context.folderText("", 15f)
    private val owner = context.folderText("", 12f)
    private val date = context.folderText("", 12f)

    init {
        gravity = Gravity.CENTER_VERTICAL
        background = Ds.card(context, Ds.colors.surface, Ds.colors.lineSoft, Ds.Radius.control)
        val pad = dp(Ds.Space.sm)
        setPadding(pad, pad, pad, pad)
        isFocusable = true
        Ds.bindPressFeedback(this)
        val thumbnail = FrameLayout(context).apply {
            setBackgroundColor(Ds.colors.cover)
            Ds.clipRounded(this, Ds.Radius.hairline)
        }
        image.scaleType = ImageView.ScaleType.CENTER_CROP
        thumbnail.addView(image, FrameLayout.LayoutParams(-1, -1))
        val badges = LinearLayout(context).apply {
            setBackgroundColor(Ds.colors.scrim)
            setPadding(pad, dp(Ds.Space.xs), pad, dp(Ds.Space.xs))
        }
        for (label in listOf(play, duration)) {
            label.setTextColor(Ds.colors.onAccent)
            label.setSingleLine(true)
        }
        play.ellipsize = TextUtils.TruncateAt.END
        badges.addView(play, Line(0, -2, 1f))
        badges.addView(duration, Line(-2, -2))
        thumbnail.addView(badges, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        addView(thumbnail, Line(dp(144), dp(81)))
        val info = LinearLayout(context).apply { orientation = VERTICAL }
        title.maxLines = 2
        title.ellipsize = TextUtils.TruncateAt.END
        info.addView(title, Line(-1, -2))
        for (label in listOf(owner, date)) {
            label.setSingleLine(true)
            label.ellipsize = TextUtils.TruncateAt.END
            label.typeface = Ds.body()
            label.setTextColor(Ds.colors.muted)
            info.addView(label, Line(-1, -2).apply { topMargin = dp(Ds.Space.xs) })
        }
        addView(info, Line(0, -2, 1f).apply { marginStart = dp(Ds.Space.md) })
    }

    fun clearCover() = CoverLoader.clear(image)

    fun bind(video: VideoItem) {
        clearCover()
        if (video.cover.isNotBlank()) CoverLoader.load(image, video.cover)
        play.text = "${formatViews(video.views)} 播放"
        duration.text = formatDuration(video.duration)
        title.text = video.title
        owner.text = "UP  ${video.owner}"
        date.text = formatPublishedDate(video.publishedAt)
    }
}
