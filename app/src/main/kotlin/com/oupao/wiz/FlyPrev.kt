package com.oupao.wiz

/**
 * 名称：FlyPrev —— 设置页「扇区大小 / 图标大小」滑块的实时预览
 *
 * 进程/调用方：模块App（MainActivity 页面上的浮层 View）
 * 关键点：数字与真菜单同源（FlyFanH.fanRadiusPx / fanIconPx）；
 *         拖「扇区大小」画紫色扇形、拖「图标大小」画镂空圆线；
 *         坐标系必须用 View 自己的宽高 —— App 进程的 DisplayMetrics 不含状态栏，
 *         拿它当屏幕底边会把预览整体抬高约 135px。
 */
class FlyPrev : android.view.View {
    constructor(c: android.content.Context) : super(c) {
        super.setFocusable(false)
        super.setClickable(false)
        ensurePaints()
    }

    companion object {
        /** 扇区大小的实时值（0 = 用保存值） */
        @JvmField
        var lvScale: Int = 0
        /** 图标大小的实时值（0 = 用保存值） */
        @JvmField
        var lvIcon: Int = 0

        @JvmField
        var one: FlyPrev? = null

        private val FILL = android.graphics.Paint()
        private val STROKE = android.graphics.Paint()
        private var paintsReady: Boolean = false

        @JvmStatic
        private fun ensurePaints() {
            if (paintsReady) {
                return
            }
            paintsReady = true
            FILL.isAntiAlias = true
            FILL.style = android.graphics.Paint.Style.FILL
            FILL.color = 1299992063
            STROKE.isAntiAlias = true
            STROKE.style = android.graphics.Paint.Style.STROKE
            STROKE.color = -1719906817
        }

        @JvmStatic
        fun setLive(pct: Int) {
            lvScale = pct
            show()
        }

        @JvmStatic
        fun setLiveIcon(pct: Int) {
            lvIcon = pct
            show()
        }

        @JvmStatic
        fun clear() {
            lvScale = 0
            lvIcon = 0
            hide()
        }

        @JvmStatic
        fun hide() {
            val v0: FlyPrev?
            try {
                v0 = one
            } catch (__e_v0: Throwable) {
                return
            }
            if (v0 != null) {
                v0.visibility = 8
            }
        }

        @JvmStatic
        fun show() {
            var host: android.view.ViewGroup? = null
            try {
                val inst0 = MainActivity.inst
                if (inst0 != null && inst0.window != null) {
                    host = inst0.window.decorView as? android.view.ViewGroup
                }
            } catch (ignore: Throwable) {
            }
            if (host == null) {
                try {
                    host = MainActivity.pageBox
                } catch (__e_v0_1: Throwable) {
                    SLog.i(java.lang.String.valueOf(__e_v0_1))
                    return
                }
            }
            if (host == null) {
                return
            }
            var v1_0 = one
            if (v1_0 == null) {
                v1_0 = FlyPrev(host.context)
                one = v1_0
            }
            if (v1_0.parent !== host) {
                if (v1_0.parent is android.view.ViewGroup) {
                    (v1_0.parent as android.view.ViewGroup).removeView(v1_0)
                }
                host.addView(v1_0, android.view.ViewGroup.LayoutParams(-1, -1))
            }
            v1_0.visibility = 0
            v1_0.translationZ = 100.0f
            v1_0.elevation = 100.0f
            v1_0.bringToFront()
            v1_0.invalidate()
        }

        /** 旧的「紫色扇形」画法：从角落出发的 90° 扇形填充 + 描边 */
        @JvmStatic
        private fun sector(cv: android.graphics.Canvas, cornerX: Float, cornerY: Float, r: Float) {
            val p = android.graphics.Path()
            p.moveTo(cornerX, cornerY)
            val rf = android.graphics.RectF(cornerX - r, cornerY - r, cornerX + r, cornerY + r)
            val start = if (cornerX > 0.0f) 180.0f else -90.0f
            p.arcTo(rf, start, 90.0f)
            p.close()
            cv.drawPath(p, FILL)
            STROKE.strokeWidth = 6.0f
            cv.drawPath(p, STROKE)
        }

        /** 固定应用列表：优先读 system_server 发布的快照（App 进程读不到 /data/system 配置） */
        @JvmStatic
        private fun pinnedIcons(c: android.content.Context): Array<String> {
            val raw = java.util.ArrayList<String>()
            try {
                val snap = Cfg.ggetC(c, "fan_pins_snapshot")
                if (snap != null && snap.length > 0) {
                    raw.addAll(Pins.parse(snap))
                }
            } catch (ignore: Throwable) {
            }
            if (raw.isEmpty()) {
                try {
                    raw.addAll(Pins.parse(Cfg.fanPins()))
                } catch (ignore: Throwable) {
                }
            }
            val only = java.util.ArrayList<String>()
            for (i in raw.indices) {
                if ("@more" != FlyFan.pkgOf(raw[i])) {
                    only.add(raw[i])
                }
            }
            @Suppress("UNCHECKED_CAST")
            val capped = Pins.cap5(only, only.size) as java.util.ArrayList<String>
            return capped.toArray(arrayOf<String>())
        }
    }

    override fun onDraw(p13: android.graphics.Canvas) {
        try {
            val c = this.context
            var sc = lvScale
            if (sc == 0) {
                sc = Cfg.flyScale()
            }
            var ic = lvIcon
            if (ic == 0) {
                ic = Cfg.iconSize()
            }
            val iconMode = lvIcon != 0
            val density = c.resources.displayMetrics.density
            val rMax = FlyFanH.fanRadiusPx(c, sc)

            // 用 View 自己的宽高当"屏幕"，并直接在本地坐标里画（不做 translate）
            val vw = this.width
            val vh = this.height
            if (vw <= 0 || vh <= 0) {
                return
            }

            if (iconMode) {
                val ps = pinnedIcons(c)
                val n = if (ps == null) 0 else ps.size
                val total = n + 1          // 真菜单里「更多应用」也占一格
                val dia = FlyFanH.fanIconPx(c, ic)   // 图标直径只与图标大小有关，与扇区大小无关
                val sw = Math.max(2.0f, 2.0f * density)
                SLog.i(
                    "FlyPrev: 圆线 n=" + n + "/" + total + " scale=" + sc + "% icon=" + ic +
                        "% r=" + rMax.toInt() + " dia=" + dia.toInt() + " view=" + vw + "x" + vh
                )
                STROKE.strokeWidth = sw
                // 真菜单第 0 格是「更多」→ 固定应用占第 1..n 格
                val sides = intArrayOf(if (Cfg.flyLeft()) 1 else 0, if (Cfg.flyRight()) 2 else 0)
                for (k in sides.indices) {
                    val side = sides[k]
                    if (side == 0) {
                        continue
                    }
                    for (i in 0 until n) {
                        val slot = i + 1
                        val a = Math.toRadians(FlyFan.ang(slot, total).toDouble())
                        val dx = (Math.cos(a) * rMax.toDouble()).toFloat()
                        val dy = (Math.sin(a) * rMax.toDouble()).toFloat()
                        val x = if (side == 1) dx else vw.toFloat() - dx
                        val y = vh.toFloat() - dy
                        p13.drawCircle(x, y, dia / 2.0f, STROKE)
                    }
                }
            } else {
                SLog.i("FlyPrev: 扇形 scale=" + sc + "% r=" + rMax.toInt() + " view=" + vw + "x" + vh)
                if (Cfg.flyLeft()) {
                    sector(p13, 0.0f, vh.toFloat(), rMax)
                }
                if (Cfg.flyRight()) {
                    sector(p13, vw.toFloat(), vh.toFloat(), rMax)
                }
            }
        } catch (t: Throwable) {
            SLog.i("FlyPrev: " + t)
        }
    }
}
