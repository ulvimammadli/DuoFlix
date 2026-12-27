package com.blue.dualsub

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView

// ---------------------------------------------------------------------------------------------
// Poster cards (grid + horizontal rows)
// ---------------------------------------------------------------------------------------------

class VideoCardAdapter(
    private val ctx: Context,
    private val cardW: Int, // px
    private val prefs: Prefs,
    private val onOpen: (VideoItem) -> Unit
) : RecyclerView.Adapter<VideoCardAdapter.VH>() {

    var items: List<VideoItem> = emptyList()
        set(value) {
            field = value
            notifyDataSetChanged()
        }

    class VH(
        val root: LinearLayout,
        val thumb: ImageView,
        val placeholder: ImageView,
        val dur: TextView,
        val track: View,
        val fill: View,
        val title: TextView,
        val meta: TextView
    ) : RecyclerView.ViewHolder(root)

    override fun getItemCount() = items.size

    private val entered = HashSet<String>()

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val r = ctx.dp(10).toFloat()
        val thumbH = cardW * 9 / 16

        val frame = FrameLayout(ctx)
        frame.background = Ui.rounded(Ui.SURFACE2, r)
        Ui.clipRounded(frame, r)

        val ph = Ui.icon(ctx, R.drawable.ic_video, Ui.TEXT3)
        frame.addView(ph, FrameLayout.LayoutParams(ctx.dp(36), ctx.dp(36), Gravity.CENTER))

        val thumb = ImageView(ctx)
        thumb.scaleType = ImageView.ScaleType.CENTER_CROP
        frame.addView(thumb, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))

        val dur = Ui.label(ctx, "", 12f, Ui.TEXT, Ui.medium)
        dur.background = Ui.rounded(0xB3000000.toInt(), ctx.dp(4).toFloat())
        dur.setPadding(ctx.dp(6), ctx.dp(3), ctx.dp(6), ctx.dp(3))
        dur.visibility = View.GONE
        frame.addView(dur, FrameLayout.LayoutParams(Ui.WRAP, Ui.WRAP, Gravity.END or Gravity.BOTTOM).apply {
            setMargins(0, 0, ctx.dp(8), ctx.dp(10))
        })

        val track = FrameLayout(ctx)
        track.setBackgroundColor(0x66FFFFFF)
        track.visibility = View.GONE
        val fill = View(ctx)
        fill.setBackgroundColor(Ui.ACCENT)
        track.addView(fill, FrameLayout.LayoutParams(0, Ui.MATCH))
        frame.addView(track, FrameLayout.LayoutParams(Ui.MATCH, ctx.dp(4), Gravity.BOTTOM))

        val ring = View(ctx)
        ring.background = Ui.rounded(0, r, ctx.dp(3), Color.WHITE)
        ring.alpha = 0f
        frame.addView(ring, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))

        val title = Ui.label(ctx, "", 15f, Ui.TEXT2, Ui.medium)
        title.maxLines = 2
        title.ellipsize = TextUtils.TruncateAt.END
        title.setPadding(ctx.dp(2), ctx.dp(10), ctx.dp(2), 0)

        val meta = Ui.label(ctx, "", 12.5f, Ui.TEXT3)
        meta.maxLines = 1
        meta.setPadding(ctx.dp(2), ctx.dp(3), ctx.dp(2), 0)

        val root = LinearLayout(ctx)
        root.orientation = LinearLayout.VERTICAL
        root.isClickable = true
        root.layoutParams = RecyclerView.LayoutParams(cardW, Ui.WRAP).apply {
            setMargins(ctx.dp(8), ctx.dp(8), ctx.dp(8), ctx.dp(8))
        }
        root.addView(frame, LinearLayout.LayoutParams(cardW, thumbH))
        root.addView(title, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP))
        root.addView(meta, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP))

        val fx = Ui.FocusFx { f ->
            ring.alpha = f
            title.setTextColor(Ui.blend(Ui.TEXT2, Ui.TEXT, f))
        }
        Ui.scaleOnFocus(root, 1.07f) { f -> fx.to(f) }
        return VH(root, thumb, ph, dur, track, fill, title, meta)
    }

    override fun onBindViewHolder(h: VH, position: Int) {
        val item = items[position]
        h.title.text = Fmt.pretty(item.name)
        h.thumb.tag = item.path
        h.thumb.setImageDrawable(null)
        h.placeholder.visibility = View.VISIBLE
        h.root.setOnClickListener { onOpen(item) }
        bindMeta(h, item)
        // cards rise and fade in one after another the first time they appear
        if (entered.add(item.path) && position < 16) {
            h.root.alpha = 0f
            h.root.translationY = ctx.dp(30).toFloat()
            h.root.animate().alpha(1f).translationY(0f)
                .setStartDelay(position * 40L).setDuration(380).setInterpolator(Ui.EASE).start()
        } else {
            h.root.alpha = 1f
            h.root.translationY = 0f
        }
        if (!prefs.thumbs()) return
        var immediate = true // already in memory: no fade, so refreshing the list does not flicker
        Thumbs.load(item, cardW) { bmp ->
            if (h.thumb.tag == item.path) {
                if (bmp != null) {
                    h.thumb.animate().cancel()
                    h.thumb.setImageBitmap(bmp)
                    if (immediate) {
                        h.thumb.alpha = 1f
                    } else {
                        h.thumb.alpha = 0f
                        h.thumb.animate().alpha(1f).setDuration(180).start()
                    }
                    h.placeholder.visibility = View.GONE
                }
                bindMeta(h, item)
            }
        }
        immediate = false
    }

    private fun bindMeta(h: VH, item: VideoItem) {
        val d = Meta.duration(item.path)
        if (d > 0) {
            h.dur.text = Fmt.time(d)
            h.dur.visibility = View.VISIBLE
        } else {
            h.dur.visibility = View.GONE
        }
        val p = prefs.progress(item.path, d)
        if (p > 0.01f && p < 0.97f) {
            h.track.visibility = View.VISIBLE
            val lp = h.fill.layoutParams
            lp.width = (cardW * p).toInt()
            h.fill.layoutParams = lp
        } else {
            h.track.visibility = View.GONE
        }
        h.meta.text = Fmt.size(item.size) + if (d > 0) "  ·  " + Fmt.time(d) else ""
    }
}

/** Horizontal, unclipped row so focus scaling is not cut off. */
fun horizontalRow(ctx: Context, adapter: RecyclerView.Adapter<*>): RecyclerView {
    val rv = RecyclerView(ctx)
    rv.layoutManager = LinearLayoutManager(ctx, LinearLayoutManager.HORIZONTAL, false)
    rv.adapter = adapter
    rv.clipChildren = false
    rv.clipToPadding = false
    rv.itemAnimator = null
    rv.overScrollMode = View.OVER_SCROLL_NEVER
    rv.setPadding(ctx.dp(40), ctx.dp(6), ctx.dp(40), ctx.dp(6))
    return rv
}

// ---------------------------------------------------------------------------------------------
// Folder browser rows
// ---------------------------------------------------------------------------------------------

/** kind: 0 = folder, 1 = video, 2 = subtitle without a video, 3 = storage volume */
class Row(
    val kind: Int,
    val file: java.io.File,
    val label: String,
    val meta: String,
    val second: String,
    val size: Long,
    val modified: Long
)

class RowAdapter(private val ctx: Context, private val onOpen: (Row) -> Unit) :
    RecyclerView.Adapter<RowAdapter.VH>() {

    var rows: List<Row> = emptyList()
        set(value) {
            field = value
            notifyDataSetChanged()
        }

    class VH(
        val root: LinearLayout,
        val icon: ImageView,
        val title: TextView,
        val second: TextView,
        val meta: TextView
    ) : RecyclerView.ViewHolder(root) {
        var iconTint = Ui.TEXT2
        var fx: Ui.FocusFx? = null
    }

    override fun getItemCount() = rows.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val r = ctx.dp(12).toFloat()
        val root = LinearLayout(ctx)
        root.orientation = LinearLayout.HORIZONTAL
        root.gravity = Gravity.CENTER_VERTICAL
        root.minimumHeight = ctx.dp(70)
        root.setPadding(ctx.dp(20), ctx.dp(8), ctx.dp(24), ctx.dp(8))
        root.isClickable = true
        root.layoutParams = RecyclerView.LayoutParams(Ui.MATCH, Ui.WRAP).apply {
            setMargins(0, ctx.dp(3), 0, ctx.dp(3))
        }

        val icon = Ui.icon(ctx, R.drawable.ic_folder, Ui.TEXT2)
        root.addView(icon, LinearLayout.LayoutParams(ctx.dp(30), ctx.dp(30)))

        val col = LinearLayout(ctx)
        col.orientation = LinearLayout.VERTICAL
        col.setPadding(ctx.dp(18), 0, ctx.dp(12), 0)
        val title = Ui.label(ctx, "", 19f, Ui.TEXT, Ui.medium)
        title.maxLines = 1
        title.ellipsize = TextUtils.TruncateAt.MIDDLE
        val second = Ui.label(ctx, "", 14f, Ui.TEXT3)
        second.maxLines = 1
        second.ellipsize = TextUtils.TruncateAt.END
        second.setPadding(0, ctx.dp(4), 0, 0)
        col.addView(title)
        col.addView(second)
        root.addView(col, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))

        val meta = Ui.label(ctx, "", 15f, Ui.TEXT2)
        meta.maxLines = 1
        root.addView(meta)

        val vh = VH(root, icon, title, second, meta)
        val focusedBg = Ui.rounded(Ui.FOCUS_BG, r)
        focusedBg.alpha = 0
        root.background = focusedBg
        val dark = 0xFF55555F.toInt()
        val fx = Ui.FocusFx { f ->
            focusedBg.alpha = (255 * f).toInt()
            title.setTextColor(Ui.blend(Ui.TEXT, Ui.ON_FOCUS, f))
            second.setTextColor(Ui.blend(Ui.TEXT3, dark, f))
            meta.setTextColor(Ui.blend(Ui.TEXT2, dark, f))
            icon.setColorFilter(Ui.blend(vh.iconTint, Ui.ON_FOCUS, f))
        }
        vh.fx = fx
        Ui.scaleOnFocus(root, 1.0f) { f -> fx.to(f) }
        return vh
    }

    override fun onBindViewHolder(h: VH, position: Int) {
        val row = rows[position]
        h.title.text = row.label
        h.meta.text = row.meta
        h.second.text = row.second
        h.second.visibility = if (row.second.isEmpty()) View.GONE else View.VISIBLE
        when (row.kind) {
            0 -> { h.icon.setImageResource(R.drawable.ic_folder); h.iconTint = Ui.AMBER }
            1 -> { h.icon.setImageResource(R.drawable.ic_video); h.iconTint = Ui.TEXT }
            2 -> { h.icon.setImageResource(R.drawable.ic_subtitles); h.iconTint = Ui.TEXT3 }
            else -> { h.icon.setImageResource(R.drawable.ic_usb); h.iconTint = Ui.TEAL }
        }
        val usable = row.kind != 2
        h.root.isFocusable = usable
        h.root.isClickable = usable
        h.root.alpha = if (usable) 1f else 0.55f
        h.fx?.snap(h.root.isFocused)
        h.root.setOnClickListener { if (usable) onOpen(row) }
    }
}

// ---------------------------------------------------------------------------------------------
// Empty state + storage card
// ---------------------------------------------------------------------------------------------

class EmptyState(ctx: Context, iconRes: Int) : LinearLayout(ctx) {
    val titleView = Ui.label(ctx, "", 26f, Ui.TEXT, Ui.light)
    val subView = Ui.label(ctx, "", 17f, Ui.TEXT2)

    init {
        orientation = VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        addView(Ui.icon(ctx, iconRes, Ui.TEXT3), LayoutParams(ctx.dp(64), ctx.dp(64)))
        titleView.gravity = Gravity.CENTER
        titleView.setPadding(0, ctx.dp(18), 0, 0)
        subView.gravity = Gravity.CENTER
        subView.setPadding(0, ctx.dp(8), 0, 0)
        addView(titleView, LayoutParams(ctx.dp(620), Ui.WRAP))
        addView(subView, LayoutParams(ctx.dp(560), Ui.WRAP))
    }

    fun set(title: String, sub: String) {
        titleView.text = title
        subView.text = sub
        subView.visibility = if (sub.isEmpty()) View.GONE else View.VISIBLE
    }
}

object Cards {
    fun storage(ctx: Context, s: StorageInfo, widthPx: Int, onClick: () -> Unit): View {
        val r = ctx.dp(14).toFloat()
        val root = FrameLayout(ctx)
        root.background = Ui.rounded(Ui.SURFACE2, r)
        root.isClickable = true
        root.setOnClickListener { onClick() }

        val col = LinearLayout(ctx)
        col.orientation = LinearLayout.VERTICAL
        col.setPadding(ctx.dp(22), ctx.dp(20), ctx.dp(22), ctx.dp(20))

        val top = LinearLayout(ctx)
        top.orientation = LinearLayout.HORIZONTAL
        top.gravity = Gravity.CENTER_VERTICAL
        top.addView(
            Ui.icon(ctx, if (s.removable) R.drawable.ic_usb else R.drawable.ic_folder, if (s.removable) Ui.TEAL else Ui.AMBER),
            LinearLayout.LayoutParams(ctx.dp(30), ctx.dp(30))
        )
        val name = Ui.label(ctx, s.name, 20f, Ui.TEXT, Ui.medium)
        name.maxLines = 1
        name.ellipsize = TextUtils.TruncateAt.END
        name.setPadding(ctx.dp(14), 0, 0, 0)
        top.addView(name, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        col.addView(top, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP))

        val barW = widthPx - ctx.dp(44)
        val track = FrameLayout(ctx)
        track.background = Ui.rounded(0x33FFFFFF, ctx.dp(3).toFloat())
        val used = if (s.total > 0) ((s.total - s.free).toFloat() / s.total).coerceIn(0f, 1f) else 0f
        val fill = View(ctx)
        fill.background = Ui.rounded(if (s.removable) Ui.TEAL else Ui.AMBER, ctx.dp(3).toFloat())
        track.addView(fill, FrameLayout.LayoutParams((barW * used).toInt(), Ui.MATCH))
        col.addView(track, LinearLayout.LayoutParams(Ui.MATCH, ctx.dp(6)).apply { topMargin = ctx.dp(18) })

        val info = Ui.label(
            ctx,
            if (s.total > 0) "${Fmt.size(s.free)} free of ${Fmt.size(s.total)}" else "Size unknown",
            14f, Ui.TEXT2
        )
        info.setPadding(0, ctx.dp(10), 0, 0)
        col.addView(info)
        root.addView(col, FrameLayout.LayoutParams(Ui.MATCH, Ui.WRAP))

        val ring = View(ctx)
        ring.background = Ui.rounded(0, r, ctx.dp(3), Color.WHITE)
        ring.alpha = 0f
        root.addView(ring, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
        val fx = Ui.FocusFx { f -> ring.alpha = f }
        Ui.scaleOnFocus(root, 1.06f) { f -> fx.to(f) }
        root.layoutParams = LinearLayout.LayoutParams(widthPx, Ui.WRAP).apply {
            setMargins(ctx.dp(8), ctx.dp(8), ctx.dp(8), ctx.dp(8))
        }
        return root
    }
}

// ---------------------------------------------------------------------------------------------
// Navigation rail (icons only when collapsed, labels when it has focus)
// ---------------------------------------------------------------------------------------------

class Rail(
    ctx: Context,
    entries: List<Pair<Int, String>>,
    private val onFocused: (Int) -> Unit,
    private val onClick: (Int) -> Unit
) : FrameLayout(ctx) {

    private val collapsedW = ctx.dp(88)
    private val expandedW = ctx.dp(300)
    private val itemViews = ArrayList<LinearLayout>()
    private val iconViews = ArrayList<ImageView>()
    private val labelViews = ArrayList<TextView>()
    private val brand: TextView
    private var selected = 0
    private var focusedIdx = -1
    private val focusFrac = FloatArray(16)
    private val selDraw = ArrayList<GradientDrawable>()
    private val focDraw = ArrayList<GradientDrawable>()
    private var frac = 0f
    private var target = 0f
    private var anim: ValueAnimator? = null

    init {
        background = GradientDrawable(
            GradientDrawable.Orientation.LEFT_RIGHT,
            intArrayOf(0xFF0B0B0F.toInt(), 0xF50B0B0F.toInt(), 0x000B0B0F)
        )
        clipChildren = true

        brand = Ui.label(ctx, "DUOFLIX", 15f, Ui.ACCENT, Ui.medium)
        brand.letterSpacing = 0.2f
        brand.alpha = 0f
        addView(brand, LayoutParams(Ui.WRAP, Ui.WRAP, Gravity.TOP or Gravity.START).apply {
            topMargin = ctx.dp(36)
            leftMargin = ctx.dp(34)
        })

        val col = LinearLayout(ctx)
        col.orientation = LinearLayout.VERTICAL
        col.gravity = Gravity.CENTER_VERTICAL
        col.setPadding(ctx.dp(12), 0, ctx.dp(12), 0)
        addView(col, LayoutParams(Ui.MATCH, Ui.MATCH))

        for ((i, e) in entries.withIndex()) {
            val item = LinearLayout(ctx)
            item.orientation = LinearLayout.HORIZONTAL
            item.gravity = Gravity.CENTER_VERTICAL
            item.setPadding(ctx.dp(18), 0, ctx.dp(18), 0)
            item.isClickable = true
            item.isFocusable = true
            val icon = Ui.icon(ctx, e.first, Ui.TEXT3)
            item.addView(icon, LinearLayout.LayoutParams(ctx.dp(28), ctx.dp(28)))
            val label = Ui.label(ctx, e.second, 20f, Ui.TEXT2, Ui.medium)
            label.maxLines = 1
            label.alpha = 0f
            label.setPadding(ctx.dp(18), 0, 0, 0)
            item.addView(label, LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP))
            item.setOnClickListener { onClick(i) }
            val sd = Ui.rounded(0x1FFFFFFF, ctx.dp(14).toFloat())
            val fd = Ui.rounded(Ui.FOCUS_BG, ctx.dp(14).toFloat())
            item.background = android.graphics.drawable.LayerDrawable(arrayOf(sd, fd))
            selDraw.add(sd)
            focDraw.add(fd)
            val fx = Ui.FocusFx { f ->
                focusFrac[i] = f
                style(i)
            }
            item.setOnFocusChangeListener { _, has ->
                if (has) focusedIdx = i else if (focusedIdx == i) focusedIdx = -1
                fx.to(has)
                if (has) onFocused(i)
            }
            col.addView(item, LinearLayout.LayoutParams(Ui.MATCH, ctx.dp(58)).apply {
                topMargin = ctx.dp(4)
                bottomMargin = ctx.dp(4)
            })
            itemViews.add(item)
            iconViews.add(icon)
            labelViews.add(label)
            style(i)
        }
    }

    fun itemView(i: Int): View = itemViews[i]

    fun setSelected(i: Int) {
        selected = i
        for (k in itemViews.indices) style(k)
    }

    private fun style(i: Int) {
        val f = focusFrac[i]
        val sel = selected == i
        selDraw[i].alpha = if (sel) 255 else 0
        focDraw[i].alpha = (255 * f).toInt()
        iconViews[i].setColorFilter(Ui.blend(if (sel) Ui.TEXT else Ui.TEXT3, Ui.ON_FOCUS, f))
        labelViews[i].setTextColor(Ui.blend(if (sel) Ui.TEXT else Ui.TEXT2, Ui.ON_FOCUS, f))
    }

    fun setExpanded(expand: Boolean) {
        val t = if (expand) 1f else 0f
        if (t == target) return
        target = t
        anim?.cancel()
        anim = ValueAnimator.ofFloat(frac, t).apply {
            duration = 260
            interpolator = Ui.EASE
            addUpdateListener {
                frac = it.animatedValue as Float
                applyFrac()
            }
            start()
        }
    }

    private fun applyFrac() {
        val lp = layoutParams
        lp.width = (collapsedW + (expandedW - collapsedW) * frac).toInt()
        layoutParams = lp
        val la = ((frac - 0.25f) / 0.75f).coerceIn(0f, 1f)
        for (l in labelViews) l.alpha = la
        brand.alpha = frac
    }
}
