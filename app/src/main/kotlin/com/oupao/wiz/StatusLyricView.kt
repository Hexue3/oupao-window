package com.oupao.wiz

import android.animation.Animator
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.os.SystemClock
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import kotlin.math.ceil

/**
 * 名称：StatusLyricView —— 状态栏里那一行歌词的绘制控件
 *
 * 只做显示，不读配置、不碰通知。
 *
 * 整句放得下就静止；放不下就用 TextView 自己的横向滚动（scrollTo）
 * 从头滚到尾并停在结尾。用 scrollTo 而不是平移 View：
 * TextView 的布局始终是整句宽度，滚动只移动视口，尾部一定能露出来。
 */
internal class StatusLyricView(context: Context) : FrameLayout(context) {

    private val tv = TextView(context)
    private var anim: ValueAnimator? = null
    private var current = ""
    private var runText = ""
    private var runViewport = -1
    private var runDone = false
    private var retry = 0
    private var fadeLengthPx = -1

    /** 最近几句的「每字毫秒数」；滚动起点与速度都按演唱节奏推算 */
    private val recentRate = ArrayDeque<Float>()
    private var lastShownAt = 0L
    private var lastChars = 0
    private var lastPos = -1L
    /** 句子文本 → 实测演唱时长(ms)。副歌反复时直接用上次的真实时长 */
    private val knownMs = object : LinkedHashMap<String, Long>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Long>?): Boolean =
            size > 48
    }

    init {
        clipChildren = true
        clipToPadding = true
        isFocusable = false
        isClickable = false
        tv.isSingleLine = true
        tv.setHorizontallyScrolling(true)
        tv.ellipsize = null
        tv.includeFontPadding = false
        tv.gravity = Gravity.CENTER_VERTICAL
        tv.setTextColor(Color.WHITE)
        tv.setPadding(dp(4), 0, dp(4), 0)
        addView(tv, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    private var lastWeight = -1
    private var lastBaseTf: Typeface? = null

    /**
     * 沿用时钟的颜色和字体族，歌词单独设置字号、字重和水平淡出。
     *
     * 字重：ColorOS 的 SysFont/SysSans 是可变字体，fonts.xml 把 100~900 全指向同一个 ttf，
     * 导致 `Typeface.create(tf, weight, false)` 返回的都是默认 400 的同一 Typeface（对象相等、不重绘）。
     * 这里直接给 TextView 设置 `'wght'` 可变轴（TextView 内部同步给 mTextPaint，measureText 宽度自动一致），
     * 非可变字体的机器同时保留 `Typeface.create` 粗细兜底。
     */
    fun applyStyle(color: Int, textSizePx: Float, typeface: Typeface?, weight: Int, fadeDp: Int) {
        if (tv.currentTextColor != color) tv.setTextColor(color)
        val w = weight.coerceIn(100, 900)
        val sizeChanged = textSizePx > 0f && tv.textSize != textSizePx
        if (sizeChanged) tv.setTextSize(TypedValue.COMPLEX_UNIT_PX, textSizePx)

        val baseTf = typeface ?: Typeface.DEFAULT
        val targetBold = w >= 600
        val fontChanged = lastBaseTf !== baseTf || tv.typeface?.isBold != targetBold
        if (fontChanged) {
            tv.typeface = Typeface.create(baseTf, if (targetBold) Typeface.BOLD else Typeface.NORMAL)
            lastBaseTf = baseTf
        }
        val weightChanged = w != lastWeight
        if (weightChanged || sizeChanged) {
            runCatching { tv.fontVariationSettings = "'wght' $w" }
            lastWeight = w
        }

        // 由 TextView 根据两侧剩余内容调节淡出强度，首尾到位时不遮字。
        val length = dp(fadeDp)
        if (fadeLengthPx != length) {
            fadeLengthPx = length
            tv.setFadingEdgeLength(length)
            tv.isHorizontalFadingEdgeEnabled = length > 0
            tv.invalidate()
        }
        if ((sizeChanged || fontChanged || weightChanged) && current.isNotEmpty()) {
            runViewport = -1
            startScroll(force = false)
        }
    }

    fun setLine(next: String, animate: Boolean, posMs: Long = -1L) {
        if (next == current) return
        val now = SystemClock.uptimeMillis()
        if (lastShownAt > 0L && lastChars > 0) {
            // 优先用播放进度差（不受暂停/开头空拍影响）；拿不到再退回墙钟
            val byPos = if (posMs >= 0L && lastPos >= 0L) posMs - lastPos else -1L
            val d = if (byPos > 0L) byPos else now - lastShownAt
            if (d in 500L..20000L) {
                // 按歌词文本记住这句的真实演唱时长，副歌反复时可直接复用
                knownMs[current] = d
                val r = d.toFloat() / lastChars
                if (r in 40f..600f) {
                    recentRate.addLast(r)
                    if (recentRate.size > 5) recentRate.removeFirst()
                }
            }
        }
        lastShownAt = now
        lastPos = posMs
        lastChars = next.length.coerceAtLeast(1)
        val had = current.isNotEmpty()
        current = next
        runText = ""
        runDone = false
        stopScroll()
        tv.animate().cancel()
        if (!had) {
            // 第一次出现：立刻显示，不做 180ms 淡入/位移（用户反馈歌词出现偏慢）
            tv.text = next
            tv.alpha = 1f
            tv.translationY = 0f
            startScroll(force = true)
            return
        }
        if (!animate) {
            tv.text = next
            tv.alpha = 0f
            tv.translationY = dp(3).toFloat()
            tv.animate().alpha(1f).translationY(0f).setDuration(90L).start()
            startScroll(force = true)
            return
        }
        // 旧句上移淡出 → 新句从下方淡入
        tv.animate().alpha(0f).translationY(-dp(3).toFloat()).setDuration(120L)
            .withEndAction {
                tv.text = next
                tv.translationY = dp(3).toFloat()
                tv.animate().alpha(1f).translationY(0f).setDuration(160L).start()
                startScroll(force = true)
            }.start()
    }

    fun clearNow() {
        current = ""
        runText = ""
        runDone = false
        stopScroll()
        tv.animate().cancel()
        tv.text = ""
        tv.alpha = 1f
        tv.translationY = 0f
        visibility = View.GONE
    }

    // ---------------- 横向滚动 ----------------

    private fun startScroll(force: Boolean) {
        if (current.isEmpty()) return
        if (width <= 0) {
            if (retry < 4) {
                retry++
                postDelayed({ startScroll(force) }, 150L)
            }
            return
        }
        retry = 0
        tv.post {
            val text = current
            val viewport = tv.width - tv.paddingLeft - tv.paddingRight
            if (viewport <= 1) return@post
            val textW = ceil(tv.paint.measureText(text)).toInt()

            if (textW <= viewport) {
                stopScroll()
                runText = text
                runViewport = viewport
                runDone = false
                return@post
            }

            val same = text == runText && viewport == runViewport
            if (!force && same && (anim != null || runDone)) return@post

            stopScroll()
            runText = text
            runViewport = viewport
            runDone = false

            val max = textW - viewport          // 滚到结尾时尾部贴住右边缘

            // 唱到「当前能显示的第 K-2 个字」时开始滚（即显示的倒数第 3 个字），
            // 但不早于第 3 个字：前半句慢或句子开头有停顿时，不会提前滚。
            // 音源只给整句文本、没有逐字时间，速度只能按最近几句的 ms/字 估。
            // 后半句常比前半句唱得快，所以这里偏「追赶」：时长收紧到 0.7 倍，
            // 并用加速曲线（越到后面越快），宁可略早停在结尾，也不掉队。
            val n = text.length.coerceAtLeast(1)
            val mpcAvg = if (recentRate.isNotEmpty()) recentRate.average().toFloat() else 170f
            // 这句若在本轮播放里出现过，直接用实测时长折算每字时长
            val perChar = knownMs[text]?.let { it.toFloat() / n } ?: mpcAvg
            val visible = visibleChars(text, viewport)
            val earliest = 3.coerceAtMost(n)
            val triggerIdx = (visible - 2).coerceAtLeast(earliest).coerceIn(0, n)
            val startDelay = (triggerIdx * perChar).toLong().coerceIn(80L, 6000L)
            val scrollMs = ((n - triggerIdx) * perChar * 0.70f).toLong().coerceIn(300L, 2500L)

            val a = ValueAnimator.ofInt(0, max)
            a.duration = scrollMs
            a.startDelay = startDelay
            a.interpolator = android.view.animation.AccelerateInterpolator()
            a.addUpdateListener { va -> tv.scrollTo(va.animatedValue as Int, 0) }
            a.addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (anim === animation) {
                        anim = null
                        runDone = true
                    }
                }
            })
            anim = a
            a.start()
        }
    }

    /** 当前宽度下能完整显示的字符数（二分，按实际字体量宽） */
    private fun visibleChars(text: String, viewport: Int): Int {
        var lo = 1
        var hi = text.length
        var best = 1
        while (lo <= hi) {
            val mid = (lo + hi) / 2
            if (tv.paint.measureText(text, 0, mid) <= viewport) {
                best = mid
                lo = mid + 1
            } else {
                hi = mid - 1
            }
        }
        return best
    }

    private fun stopScroll() {
        anim?.cancel()
        anim = null
        tv.scrollTo(0, 0)
    }

    override fun onDetachedFromWindow() {
        stopScroll()
        super.onDetachedFromWindow()
    }

    private fun dp(v: Int): Int =
        (v * resources.displayMetrics.density + 0.5f).toInt()
}
