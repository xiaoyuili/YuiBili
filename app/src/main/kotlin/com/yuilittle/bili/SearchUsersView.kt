package com.yuilittle.bili

import android.app.Activity
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.AbsListView
import android.widget.BaseAdapter
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView

internal class SearchUsersView(private val activity: Activity) : FrameLayout(activity) {
    private enum class State { IDLE, LOADING, MORE, ERROR, END }

    private val users = ArrayList<SearchUser>()
    private val mids = HashSet<Long>()
    private var generation = 0L
    private var query = ""
    private var nextPage = 1
    private var state = State.IDLE
    private var columns = 1
    private val rows = UserAdapter()
    private val list = ListView(activity)
    private val center = statusLabel()
    private val footer = statusLabel()

    init {
        list.apply {
            divider = null
            dividerHeight = 0
            setSelector(android.R.color.transparent)
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            clipToPadding = false
            setPadding(0, dp(Ds.Space.sm), 0, dp(Ds.Space.xxl))
            addFooterView(footer)
            adapter = rows
            setRecyclerListener { (it as? UserRow)?.recycle() }
            setOnScrollListener(object : AbsListView.OnScrollListener {
                override fun onScrollStateChanged(view: AbsListView, scrollState: Int) = Unit

                override fun onScroll(view: AbsListView, first: Int, visible: Int, total: Int) {
                    if (state == State.MORE && view.isShown && visible > 0 && first + visible >= total - 2) {
                        loadPage()
                    }
                }
            })
            visibility = GONE
        }
        addView(list, LayoutParams(-1, -1))
        addView(center, LayoutParams(-2, -2, Gravity.CENTER))
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val width = LayoutMode.centeredMaxWidthPx(activity, maxDp = 920, parentAvailablePx = w)
        val inset = (w - width) / 2 + dp(if (LayoutMode.isTablet) Ds.Space.lg else Ds.Space.md)
        list.setPadding(inset, list.paddingTop, inset, list.paddingBottom)
        val count = when {
            !LayoutMode.isTablet -> 1
            width >= dp(700) -> 3
            else -> 2
        }
        if (columns != count) {
            val first = list.firstVisiblePosition * columns
            columns = count
            rows.notifyDataSetChanged()
            if (users.isNotEmpty()) list.setSelection(first.coerceAtMost(users.lastIndex) / columns)
        }
    }

    fun search(keyword: String) {
        clear()
        query = keyword.trim()
        if (query.isNotEmpty()) loadPage()
    }

    fun clear() {
        generation++
        query = ""
        nextPage = 1
        state = State.IDLE
        list.visibility = GONE
        center.visibility = GONE
        footer.visibility = GONE
        for (i in 0 until list.childCount) (list.getChildAt(i) as? UserRow)?.recycle()
        users.clear()
        mids.clear()
        rows.notifyDataSetChanged()
        list.setSelection(0)
    }

    private fun loadPage() {
        if (query.isEmpty() || state == State.LOADING || state == State.END) return
        val request = generation
        show(State.LOADING, "正在加载用户…")
        BiliApi.searchUsers(query, nextPage) { result, error ->
            if (request != generation || activity.isFinishing || activity.isDestroyed) return@searchUsers
            if (result == null || !error.isNullOrBlank()) {
                show(State.ERROR, "${error?.takeIf { it.isNotBlank() } ?: "加载失败"}，点击重试")
                return@searchUsers
            }
            val before = users.size
            for (user in result) {
                if (user.mid > 0 && mids.add(user.mid)) users.add(user)
            }
            if (users.size == before) {
                show(State.END, if (users.isEmpty()) "没有找到相关用户" else "没有更多用户了")
                return@searchUsers
            }
            nextPage++
            rows.notifyDataSetChanged()
            if (before == 0) list.setSelection(0)
            show(State.MORE, "加载更多")
        }
    }

    private fun statusLabel() = TextView(activity).apply {
        gravity = Gravity.CENTER
        typeface = Ds.body()
        textSize = 14f
        minimumHeight = dp(Ds.Space.huge)
        val pad = dp(Ds.Space.md)
        setPadding(pad, pad, pad, pad)
        visibility = GONE
        Ds.bindPressFeedback(this)
        setOnClickListener { if (state == State.ERROR || state == State.MORE) loadPage() }
    }

    private fun show(next: State, message: String) {
        state = next
        val empty = users.isEmpty()
        val label = if (empty) center else footer
        val action = next == State.ERROR || next == State.MORE
        label.text = message
        label.setTextColor(if (action) Ds.colors.accent else Ds.colors.muted)
        label.isClickable = action
        label.isFocusable = action
        center.visibility = if (empty) VISIBLE else GONE
        footer.visibility = if (empty) GONE else VISIBLE
        list.visibility = if (empty) GONE else VISIBLE
    }

    private inner class UserAdapter : BaseAdapter() {
        override fun getCount() = (users.size + columns - 1) / columns
        override fun getItem(position: Int) = users[position * columns]
        override fun getItemId(position: Int) = getItem(position).mid

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val row = convertView as? UserRow ?: UserRow()
            row.bind(position * columns)
            return row
        }
    }

    private inner class UserRow : LinearLayout(activity) {
        init {
            isBaselineAligned = false
            setPadding(0, 0, 0, dp(Ds.Space.sm))
        }

        fun bind(start: Int) {
            while (childCount < columns) {
                val gap = if (childCount == 0) 0 else dp(Ds.Space.sm)
                addView(UserCard(), LinearLayout.LayoutParams(0, -1, 1f).apply { marginStart = gap })
            }
            for (i in 0 until childCount) {
                val card = getChildAt(i) as UserCard
                val user = if (i < columns) users.getOrNull(start + i) else null
                if (user == null) {
                    card.recycle()
                    card.visibility = if (i < columns) INVISIBLE else GONE
                } else {
                    card.visibility = VISIBLE
                    card.bind(user)
                }
            }
        }

        fun recycle() {
            for (i in 0 until childCount) (getChildAt(i) as UserCard).recycle()
        }
    }

    private inner class UserCard : FrameLayout(activity) {
        private var bound: SearchUser? = null
        private val avatar = ImageView(activity).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = Ds.circle(Ds.colors.cover)
            Ds.clipRounded(this, Ds.Radius.round)
        }
        private val nickname = line(15f, true)
        private val signature = line(13f)
        private val stats = line(if (LayoutMode.isTablet) 11.5f else 12.5f).apply { maxLines = 2 }

        init {
            val compact = LayoutMode.isTablet
            val card = LinearLayout(activity).apply {
                gravity = Gravity.CENTER_VERTICAL
                background = Ds.card(activity)
                val pad = dp(if (compact) Ds.Space.sm else Ds.Space.md)
                setPadding(pad, pad, pad, pad)
                isFocusable = true
                Ds.bindPressFeedback(this)
                setOnClickListener {
                    bound?.let { user ->
                        SpaceActivity.open(activity, user.mid, user.name, user.avatar, user.verificationType)
                    }
                }
            }
            val edge = dp(if (compact) 40 else 52)
            card.addView(avatar, LinearLayout.LayoutParams(edge, edge))
            val info = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                addView(nickname)
                addView(signature)
                addView(stats)
            }
            card.addView(info, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(if (compact) Ds.Space.sm else Ds.Space.md) })
            addView(card, FrameLayout.LayoutParams(-1, -1))
        }

        private fun line(size: Float, bold: Boolean = false) = TextView(activity).apply {
            typeface = Ds.body(bold)
            textSize = size
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            if (!bold) setPadding(0, dp(Ds.Space.xs), 0, 0)
        }

        fun bind(user: SearchUser) {
            if (bound == user) return
            recycle()
            bound = user
            nickname.text = user.name
            nickname.setTextColor(Ds.colors.text)
            signature.text = user.sign
            signature.visibility = if (user.sign.isBlank()) GONE else VISIBLE
            signature.setTextColor(Ds.colors.muted)
            stats.text = "粉丝 ${BiliSpaceApi.formatNullableCount(user.fans)}    视频 ${BiliSpaceApi.formatNullableCount(user.videos)}"
            stats.setTextColor(Ds.colors.muted)
            AvatarVerification.bind(avatar, user.mid, user.verificationType)
            if (user.avatar.isNotBlank()) CoverLoader.load(avatar, user.avatar, thumbEdge = dp(64))
        }

        fun recycle() {
            bound = null
            CoverLoader.clear(avatar)
            AvatarVerification.bind(avatar, null, null)
        }
    }
}
