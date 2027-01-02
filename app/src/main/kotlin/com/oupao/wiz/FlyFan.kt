package com.oupao.wiz

/**
 * 自绘扇形菜单。原 com.oupao.wiz.FlyFan。
 */
class FlyFan(c: android.content.Context) : android.view.View(c) {

    /** 每个 item 的包名（"@more" 表示"更多"） */
    @JvmField
    var pkgs: Array<String>? = null

    /** 1 = 左角，2 = 右角 */
    @JvmField
    var side = 2

    @JvmField
    var rMin = 0f

    @JvmField
    var rMax = 0f

    @JvmField
    var iconPx = 0f

    /** 0~1 呼出进度 */
    @JvmField
    var p = 1.0f

    /** 当前选中的下标，-1 = 无 */
    @JvmField
    var sel = -1

    /** 2791：每个图标的最终缩放倍数 */
    @JvmField
    var iconScale: FloatArray? = null

    /** 3418：每个图标的不透明度（0~1） */
    @JvmField
    var iconAlpha: FloatArray? = null

    /** 3418：背景压暗强度 0~1 */
    @JvmField
    var dim = 1.0f

    /** 3418：半径收缩倍率 */
    @JvmField
    var rMul = 1.0f

    /** 3419：每颗图标各自的半径 */
    @JvmField
    var iconR: FloatArray? = null

    /** 三环：内环 / 外环（静态绘制，不参与主环的展开动画） */
    @JvmField
    var innerPkgs: Array<String>? = null
    @JvmField
    var outerPkgs: Array<String>? = null
    @JvmField
    var innerR = 0f
    @JvmField
    var outerR = 0f

    /** 三环合并进 pkgs 后，每项所属环的「项数 / 环内下标 / 目标半径」 */
    @JvmField
    var ringN: IntArray? = null
    @JvmField
    var ringIdx: IntArray? = null
    @JvmField
    var targetR: FloatArray? = null

    /** 高级布局：pkgs 每一项所属的环（0=主 1=内 2=外），供单个气泡覆盖定位 */
    @JvmField
    var itemRings: IntArray? = null

    /** 长按更多展开后：只允许选中内/外环的「更多」气泡，其它图标不可选 */
    @JvmField
    var overlayOnly = false
    /** 展开更多后底层菜单的渐隐程度 0..1（动画） */
    @JvmField
    var moreFade = 0f

    /** 全局缩放 */
    @JvmField
    var gscale = 1.0f



    private var tDownX = 0f
    private var tDownY = 0f
    private var tLastX = 0f
    private var tLastY = 0f

    init {
        ensurePaints()
        setWillNotDraw(false)
    }

    companion object {
        private val DOT = android.graphics.Paint()
        private val TXT = android.graphics.Paint()
        private val SHADER = android.graphics.Paint()
        private val TMP = android.graphics.RectF()
        private val BMP = java.util.HashMap<String, android.graphics.Bitmap>()
        private val ICONS = java.util.HashMap<String, android.graphics.drawable.Drawable>()
        private val MORE_BG = android.graphics.Paint()
        private val MORE_DOT = android.graphics.Paint()
        /** 4003：暗色模式下扇形菜单的柔和深色底 */
        private val FANBG = android.graphics.Paint()
        private var paintsReady = false

        /** 3419：图标尺寸随半径缩放的形状下限 */
        const val ICON_SCALE_MIN = 0.72f

        private fun ensurePaints() {
            if (paintsReady) return
            paintsReady = true
            TXT.isAntiAlias = true
            TXT.color = -0x1
            DOT.isAntiAlias = true
            DOT.style = android.graphics.Paint.Style.FILL
            DOT.color = 0x66ffffff.toInt()
            SHADER.isAntiAlias = true
            SHADER.isFilterBitmap = true
            MORE_BG.isAntiAlias = true
            MORE_BG.style = android.graphics.Paint.Style.FILL
            MORE_BG.color = -13335809
            FANBG.isAntiAlias = true
            MORE_DOT.isAntiAlias = true
            MORE_DOT.style = android.graphics.Paint.Style.FILL
            MORE_DOT.color = -0x1
            TXT.textAlign = android.graphics.Paint.Align.CENTER
            TXT.textSize = 28.0f
        }

        /** 屏幕角点（像素） */
        private fun cxOf(c: android.content.Context, side: Int): Float =
            if (side == 1) 0.0f else c.resources.displayMetrics.widthPixels.toFloat()

        private fun cyOf(c: android.content.Context): Float =
            c.resources.displayMetrics.heightPixels.toFloat()

        /** 扇形张角/起始角（设置页可配；默认 8°~82°，即 span=74°、朝向居中） */
        @JvmField
        var arcStartDeg: Float = 8.0f
        @JvmField
        var arcSpanDeg: Float = 74.0f

        /** 「屏幕试看」窗存活期间为 true：试看窗按高级参数绘制（关闭试看立即复位） */
        @Volatile
        @JvmStatic
        var forceAdvPreview = false

        /** 第 i 个图标的方向角（0 = 水平指向屏幕内侧，90 = 正上方） */
        @JvmStatic
        fun ang(i: Int, n: Int): Float =
            if (n <= 1) arcStartDeg + arcSpanDeg * 0.5f
            else arcStartDeg + i.toFloat() * (arcSpanDeg / (n - 1).toFloat())

        /** 第 i 个图标中心（按给定半径） */
        @JvmStatic
        fun centerOf(c: android.content.Context, side: Int, i: Int, n: Int, r: Float, out: FloatArray) {
            val a = Math.toRadians(ang(i, n).toDouble())
            val dx = (Math.cos(a) * r.toDouble()).toFloat()
            val dy = (Math.sin(a) * r.toDouble()).toFloat()
            val pad = 12.0f * c.resources.displayMetrics.density
            val cx = cxOf(c, side)
            val cy = cyOf(c) - pad
            out[0] = if (side == 1) cx + pad + dx else cx - pad - dx
            out[1] = cy - dy
        }

        /** 半径 → 图标尺寸倍率（含下限；绘制和命中必须用同一个值） */
        @JvmStatic
        fun iconScaleOf(r: Float, rMax: Float): Float {
            var s = if (rMax > 0.0f) r / rMax else 1.0f
            if (s < ICON_SCALE_MIN) s = ICON_SCALE_MIN
            if (s > 1.0f) s = 1.0f
            return s
        }

        /** 暗色图标（实现在 Dark.icon，分身图标合成时也用同一套） */
        @JvmStatic
        fun darkIcon(d: android.graphics.drawable.Drawable): android.graphics.drawable.Drawable =
            com.oupao.wiz.Dark.icon(d) ?: d

        /** 4002：暗色判断 */
        private fun darkMode(): Boolean = Dark.isNight()

        /** 兼容旧调用（预览用） */
        @JvmStatic
        fun drawFan(cv: android.graphics.Canvas, ctx: android.content.Context, side: Int, ps: Array<String>?, rMin: Float, rMax: Float, iconPx: Float, p: Float, sel: Int) {
            drawFan(cv, ctx, side, ps, rMin, rMax, iconPx, p, sel, null, 1.0f)
        }

        @JvmStatic
        fun drawFan(cv: android.graphics.Canvas, ctx: android.content.Context, side: Int, ps: Array<String>?, rMin: Float, rMax: Float, iconPx: Float, p: Float, sel: Int, scales: FloatArray?, gscale: Float) {
            drawFan(cv, ctx, side, ps, rMin, rMax, iconPx, p, sel, scales, gscale, null, 1.0f, 1.0f, null, null, null)
        }

        /** 3418：带动效参数的完整版（真菜单用） */
        @JvmStatic
        fun drawFan(cv: android.graphics.Canvas, ctx: android.content.Context, side: Int, ps: Array<String>?, rMin: Float, rMax: Float, iconPx: Float, p: Float, sel: Int, scales: FloatArray?, gscale: Float, alphas: FloatArray?, dim: Float, rMul: Float, rs: FloatArray?, ringN: IntArray?, ringIdx: IntArray?, targetRs: FloatArray? = null, itemRings: IntArray? = null, fixedPoseKey: String? = null, fullRMax: Float = rMax) {
            if (ps == null || ps.isEmpty() || p <= 0.02f) return
            ensurePaints()
            val n = ps.size
            val rShared = (rMin + (rMax - rMin) * p) * rMul
            val basePx = Math.max(24, (iconPx.toInt() + 15) / 16 * 16)
            val pt = FloatArray(2)
            val adv = if (forceAdvPreview || FanAdv.enabled()) FanAdv.loadSnapshot() else null
            val dimFactor = if (adv != null) (adv.dimPct / 25f) else 1f
            val dimUse = (dim * dimFactor).coerceIn(0f, 1f)
            if (dimUse > 0.001f) {
                val a = (dimUse * 0.25f * 255.0f).toInt()
                cv.drawColor(a shl 24 or 0x000000)
            }
            for (i in 0 until n) {
                val ia = if (alphas != null && i < alphas.size) alphas[i] else 1.0f
                if (ia <= 0.004f) continue
                var r = if (rs != null && i < rs.size) rs[i] * rMul else rShared
                if (r <= 0.5f) continue
                val ri = if (ringIdx != null && i < ringIdx.size) ringIdx[i] else i
                val rn = if (ringN != null && i < ringN.size) ringN[i] else n
                var sMul = 1.0f
                val scale: Float
                if (adv != null) {
                    val ringId = if (fixedPoseKey == "moreIn") 1 else if (fixedPoseKey == "moreOut") 2
                        else (if (itemRings != null && i < itemRings.size) itemRings[i] else 0)
                    val poseKey = fixedPoseKey ?: ("$ringId:$ri")
                    val tFull = if (targetRs != null && i < targetRs.size && targetRs[i] > 0f) targetRs[i] else r
                    FanAdv.computePos(ctx, side, poseKey, ringId, ri, rn, r, tFull, fullRMax, adv, pt)
                    // 目标半径比例系数与单气泡/环大小倍率合并
                    val ratio = if (tFull > 0f) r / tFull else 1f
                    scale = iconScaleOf(r, rMax)
                    sMul = FanAdv.sizeMultiplier(ringId, poseKey, adv)
                } else {
                    scale = iconScaleOf(r, rMax)
                    centerOf(ctx, side, ri, rn, r, pt)
                }
                val isz = iconPx * scale * sMul
                val cell = isz / 2.0f
                val on = i == sel
                val bmp = ensureBmp(ctx, ps[i], side, basePx)
                val m = if (scales != null && i < scales.size) scales[i] else if (on) 1.28f else 1.0f
                val half = cell * m * gscale
                if (bmp == null) {
                    if ("@more" == pkgOf(ps[i])) {
                        drawMore(cv, pt[0], pt[1], half, ia)
                    } else {
                        cv.drawCircle(pt[0], pt[1], half, DOT)
                        TXT.textSize = Math.max(20.0f, half * 1.1f)
                        cv.drawText("?", pt[0], pt[1] + half * 0.38f, TXT)
                    }
                    continue
                }
                drawBmp(cv, bmp, pt[0], pt[1], half, ia)
            }
        }

        /** 「更多应用」：蓝底圆 + 三个白点 */
        private fun drawMore(cv: android.graphics.Canvas, cx: Float, cy: Float, half: Float, alpha: Float) {
            val d = half * 2.0f
            var dot = d * 0.125f
            if (dot < 6.0f) dot = 6.0f
            var gap = (d - 3.0f * dot) / 4.0f
            if (gap < 4.0f) gap = 4.0f
            // 4443：三点「更多」按钮跟随系统暗色。亮色=蓝底白点，暗色=菜单深色底白点，
            // 与 FANBG(Dark.menuColor()) 保持同一套观感，避免暗色下突兀的亮蓝圆。
            MORE_BG.color = if (runCatching { Dark.isNight() }.getOrDefault(false))
                Dark.cardColor() else -13335809
            val oldBg = MORE_BG.alpha
            val oldDot = MORE_DOT.alpha
            MORE_BG.alpha = (oldBg * alpha).toInt()
            MORE_DOT.alpha = (oldDot * alpha).toInt()
            cv.drawCircle(cx, cy, half, MORE_BG)
            val total = 3.0f * dot + 2.0f * gap
            var x = cx - total / 2.0f + dot / 2.0f
            for (i in 0..2) {
                cv.drawCircle(x, cy, dot / 2.0f, MORE_DOT)
                x += dot + gap
            }
            MORE_BG.alpha = oldBg
            MORE_DOT.alpha = oldDot
        }

        /** 3792：取（或生成并缓存）一颗图标的圆形位图 */
        @JvmStatic
        fun ensureBmp(ctx: android.content.Context, entry: String?, side: Int, size: Int): android.graphics.Bitmap? {
            if (entry == null || size <= 0) return null
            val dk = darkMode()
            val key = "$entry@$size@$side" + if (dk) "@D" else "@L"
            val cached = BMP[key]
            if (cached != null) return cached
            var d = iconOf(ctx, entry, side) ?: return null
            if (dk) d = darkIcon(d)
            var bmp: android.graphics.Bitmap? = null
            try {
                // 4.0-4322：工具类分身支付项（tool#wechat_paycode@998）的角标已经画在位图里，
                //   必须**原样使用**；否则会再走 circleFitIcon 裁圆，角标又被裁掉。
                val toolClone = entry.startsWith("tool#") &&
                    com.oupao.wiz.Pay.uidOf(entry.substring(5)) > 0
                if ((userOf(entry) > 0 || toolClone) && d is android.graphics.drawable.BitmapDrawable) {
                    val src = d.bitmap
                    if (src != null) bmp = android.graphics.Bitmap.createScaledBitmap(src, size, size, true)
                }
                if (bmp == null) {
                    bmp = Sug.circleFitIcon(d, size)
                    if (bmp == null) bmp = circleClip(d, size)
                }
                if (bmp != null) {
                    BMP[key] = bmp
                    if (BMP.size > 160) BMP.clear()
                }
            } catch (t: Throwable) {
                SLog.e("FlyFan: 图标位图异常", t)
            }
            return bmp
        }

        /** 把圆形位图缩放到目标矩形画出去 */
        private fun drawBmp(cv: android.graphics.Canvas, bmp: android.graphics.Bitmap, cx: Float, cy: Float, half: Float, alpha: Float) {
            TMP.set(cx - half, cy - half, cx + half, cy + half)
            val old = SHADER.alpha
            SHADER.alpha = (old * alpha).toInt()
            cv.drawBitmap(bmp, null, TMP, SHADER)
            SHADER.alpha = old
        }

        /** 兜底裁圆 */
        private fun circleClip(d: android.graphics.drawable.Drawable?, size: Int): android.graphics.Bitmap? = try {
            if (d == null || size <= 0) {
                null
            } else {
                val out = android.graphics.Bitmap.createBitmap(size, size, android.graphics.Bitmap.Config.ARGB_8888)
                val c = android.graphics.Canvas(out)
                val path = android.graphics.Path()
                val r = size.toFloat() / 2.0f
                path.addCircle(r, r, r, android.graphics.Path.Direction.CW)
                c.clipPath(path)
                d.setBounds(0, 0, size, size)
                d.draw(c)
                if (Sug.opaque(out) < 2) null else out
            }
        } catch (t: Throwable) {
            null
        }

        @JvmStatic
        fun pkgOf(entry: String?): String? {
            if (entry == null) return null
            val i = entry.indexOf('#')
            return if (i < 0) entry else entry.substring(0, i)
        }

        private fun iconOf(ctx: android.content.Context, entry: String?, side: Int): android.graphics.drawable.Drawable? {
            if (entry == null) return null
            if (entry.startsWith("tool#")) {
                val td0 = ICONS[entry]
                if (td0 != null) return td0
                val alias = entry.substring(5)
                val td = try {
                    // 4.0-4318：分身支付项 → 图标右下角带分身角标
                    if (Pay.uidOf(alias) > 0) Pay.icon(ctx, alias, 336)
                    else Tools.drawable(ctx, entry)
                } catch (t: Throwable) {
                    null
                }
                if (td != null) ICONS[entry] = td
                SLog.i("FlyFan: 工具图标 $entry -> ${td != null}")
                return td
            }
            val pkg = pkgOf(entry) ?: return null
            if ("@more" == pkg) return null
            val entryUser = userOf(entry)
            val badgeLeft = side == 1
            val dk = darkMode()
            // 4246：分身图标在 iconOf 里就合成了（含暗色处理），缓存键必须带日夜
            val cacheKey = if (entryUser > 0) "$pkg#$entryUser" + (if (badgeLeft) "L" else "R") + (if (dk) "D" else "N") else pkg
            val cached = ICONS[cacheKey]
            if (cached != null) return cached
            if (entryUser > 0) {
                val sz = 336
                try {
                    val bmp = Sug.cloneIconCircle(pkg, entryUser, sz, badgeLeft, dk)
                    if (bmp != null) {
                        val d = android.graphics.drawable.BitmapDrawable(ctx.resources, bmp)
                        ICONS[cacheKey] = d
                        SLog.i("FlyFan: 分身图标 pkg=$pkg user=$entryUser left=$badgeLeft ok=true")
                        return d
                    }
                    SLog.i("FlyFan: 分身图标合成失败 pkg=$pkg user=$entryUser")
                } catch (t: Throwable) {
                    SLog.e("FlyFan: 分身角标异常", t)
                }
            }
            return try {
                val d = ctx.packageManager.getApplicationIcon(pkg)
                ICONS[cacheKey] = d
                d
            } catch (t: Throwable) {
                null
            }
        }

        /** entry 里的分身用户号 */
        private fun userOf(entry: String?): Int = try {
            if (entry == null) {
                0
            } else {
                val segs = entry.split("#").toTypedArray()
                if (segs.size < 3) 0 else segs[2].trim().toInt()
            }
        } catch (t: Throwable) {
            0
        }
    }

    private fun rDraw(): Float = rMin + (rMax - rMin) * p

    /** 4002：与设置界面一致的暗色判断 */
    private fun darkMode(): Boolean = Dark.isNight()

    override fun onDraw(cv: android.graphics.Canvas) {
        val dk = darkMode()
        DOT.color = if (dk) 0x2EFFFFFF.toInt() else 0x66FFFFFF.toInt()
        TXT.color = if (dk) -0x1 else 0xE6000000.toInt()
        if (dk && pkgs != null && p > 0.01f) {
            val bgx = if (side == 1) 0.0f else cv.width.toFloat()
            val bgy = cv.height.toFloat()
            val bgr = (rMin + (rMax - rMin) * p) * rMul + iconPx * 0.75f
            FANBG.shader = android.graphics.RadialGradient(bgx, bgy, bgr, Dark.menuColor(), 0x001A1A1A, android.graphics.Shader.TileMode.CLAMP)
            cv.drawCircle(bgx, bgy, bgr, FANBG)
        }
        // 主环：sel 可能是内/外环的编码下标（>=1000），主环只认自己的范围
        val mainSel = if (!overlayOnly && pkgs != null && sel in 0 until pkgs!!.size) sel else -1
        // 环级放大系数按「目标半径」算（不随回弹的瞬时半径变化，避免主环图标忽大忽小）
        var mainScales = iconScale
        if (iconScale != null && targetR != null && iconScale!!.size == targetR!!.size && rMax > 0f && !FanAdv.enabled()) {
            val sz = iconScale!!.size
            val out = FloatArray(sz)
            for (i in 0 until sz) {
                val ratio = targetR!![i] / rMax
                val rf = when {
                    ratio < 0.999f -> 1.15f
                    ratio > 1.001f -> Math.min(1.18f, 1.0f + (ratio - 1.0f) * 0.45f)
                    else -> 1.0f
                }
                out[i] = iconScale!![i] * rf
            }
            mainScales = out
        }
        // 长按展开「更多」入口后：底层菜单渐隐
        val mainAlpha = if (overlayOnly && iconAlpha != null) {
            val sz = iconAlpha!!.size
            val k = 1.0f - 0.8f * moreFade
            val out = FloatArray(sz)
            for (i in 0 until sz) out[i] = iconAlpha!![i] * k
            out
        } else iconAlpha
        drawFan(cv, context, side, pkgs, rMin, rMax, iconPx, p, mainSel, mainScales, gscale, mainAlpha, dim, rMul, iconR, ringN, ringIdx, targetR, itemRings, null)
        // 长按展开的内/外环「更多」气泡：跟随菜单进度 p 一起展开/回收
        if (innerPkgs != null || outerPkgs != null) {
            val prog = if (p < 0f) 0f else (if (p > 1f) 1f else p)
            var soft = prog / 0.62f
            if (soft > 1f) soft = 1f
            soft *= soft
            val sc = 0.55f + 0.45f * prog
            innerPkgs?.let { ip ->
                if (ip.isNotEmpty() && innerR > 0f) {
                    val s = FloatArray(ip.size) { sc }
                    if (sel == 1000 && s.isNotEmpty()) s[0] = sc * 1.28f
                    val a = FloatArray(ip.size) { soft }
                    drawFan(cv, context, side, ip, rMin, innerR, iconPx, prog, -1, s, gscale, a, 0.0f, rMul, null, null, null, null, null, "moreIn", rMax)
                }
            }
            outerPkgs?.let { op ->
                if (op.isNotEmpty() && outerR > 0f) {
                    val s = FloatArray(op.size) { sc }
                    if (sel == 2000 && s.isNotEmpty()) s[0] = sc * 1.28f
                    val a = FloatArray(op.size) { soft }
                    drawFan(cv, context, side, op, rMin, outerR, iconPx, prog, -1, s, gscale, a, 0.0f, rMul, null, null, null, null, null, "moreOut", rMax)
                }
            }
        }
    }

    /** 手指位置 → 选中下标 */
    fun hit(x: Float, y: Float): Int = hit(x, y, false)

    /** 停留判定专用：忽略「还没冒出来」的透明度门槛 */
    fun hitHover(x: Float, y: Float): Int = hit(x, y, true)

    private fun hit(x: Float, y: Float, ignoreAlpha: Boolean): Int {
        val c = context
        val pt = FloatArray(2)
        val adv = if (FanAdv.enabled()) FanAdv.loadSnapshot() else null
        var best = -1
        var bestD = Float.MAX_VALUE
        fun check(ps: Array<String>?, rBase: Float, useIconR: Boolean, off: Int, useRing: Boolean, ringId: Int, fixedPoseKey: String?) {
            if (ps == null || ps.isEmpty()) return
            val n = ps.size
            val rShared = rDraw()
            for (i in 0 until n) {
                if (!ignoreAlpha && useIconR && iconAlpha != null && i < iconAlpha!!.size && iconAlpha!![i] < 0.12f) continue
                val r = if (useIconR) (if (iconR != null && i < iconR!!.size) iconR!![i] else rShared) else rBase
                if (r <= 0.5f) continue
                val ri = if (useRing && ringIdx != null && i < ringIdx!!.size) ringIdx!![i] else i
                val rn = if (useRing && ringN != null && i < ringN!!.size) ringN!![i] else n
                val sMul: Float
                if (adv != null) {
                    val rk = itemRings?.getOrNull(i) ?: ringId
                    val poseKey = fixedPoseKey ?: ("$rk:$ri")
                    val tFull = if (useIconR) (targetR?.getOrNull(i)?.takeIf { it > 0f } ?: r) else r
                    FanAdv.computePos(c, side, poseKey, rk, ri, rn, r, tFull, rMax, adv, pt)
                    sMul = FanAdv.sizeMultiplier(rk, poseKey, adv)
                } else {
                    centerOf(c, side, ri, rn, r, pt)
                    sMul = 1f
                }
                val scale = iconScaleOf(r, rMax)
                val limit = Math.max(iconPx * scale * sMul * 0.85f, 56.0f)
                val limit2 = limit * limit
                val dx = x - pt[0]
                val dy = y - pt[1]
                val d2 = dx * dx + dy * dy
                if (d2 < limit2 && d2 < bestD) {
                    bestD = d2
                    best = off + i
                }
            }
        }
        if (!overlayOnly) check(pkgs, 0f, true, 0, true, 0, null)
        check(innerPkgs, innerR, false, 1000, false, 1, "moreIn")
        check(outerPkgs, outerR, false, 2000, false, 2, "moreOut")
        return best
    }

    override fun onTouchEvent(e: android.view.MotionEvent): Boolean {
        if (!FlyFanH.staying()) return false
        val a = e.actionMasked
        if (a == android.view.MotionEvent.ACTION_DOWN) {
            tDownX = e.x
            tDownY = e.y
            tLastX = tDownX
            tLastY = tDownY
            if (FlyFanH.subFanActive()) FlyFanH.subMove(tDownX, tDownY)
            return true
        }
        if (a == android.view.MotionEvent.ACTION_MOVE) {
            tLastX = e.x
            tLastY = e.y
            if (FlyFanH.subFanActive()) {
                FlyFanH.subMove(tLastX, tLastY)
            } else {
                FlyFanH.hoverMove(tLastX, tLastY)
            }
            return true
        }
        if (a == android.view.MotionEvent.ACTION_UP) {
            val up = tDownY - e.y
            val side = Math.abs(e.x - tDownX)
            if (!FlyFanH.subFanActive() && up >= 60.0f && up > side * 1.5f) {
                SLog.i("FlyFan: 上滑 → 收起停留中的菜单")
                FlyFanH.hide()
                return true
            }
            FlyFanH.tap(e.x, e.y)
            return true
        }
        if (a == android.view.MotionEvent.ACTION_CANCEL) {
            if (FlyFanH.subFanActive()) return true
            val up = tDownY - tLastY
            val side = Math.abs(tLastX - tDownX)
            if (up >= 40.0f && up > side * 1.2f) {
                SLog.i("FlyFan: 系统手势接管(CANCEL 上滑 " + up.toInt() + "px) → 收起")
                FlyFanH.hide()
            }
            return true
        }
        return true
    }
}
