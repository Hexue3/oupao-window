package com.oupao.wiz

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView

/**
 * 名称：面板 / 小窗页的自绘拖动排序
 *
 * 进程/调用方：模块 App（设置页、小窗页），不依赖系统 startDragAndDrop
 * 关键点：长按起拖后生成位图浮层跟手，松手按几何中心找最近格子，再回调 commit 落位；
 *   浮层创建失败时退化为直接平移原格子，并临时关闭祖先的 clipChildren 以便越界显示。
 */
object PinDrag {

    /** 落位回调：把 from 移到 to */
    interface Commit {
        fun onMove(from: String, to: String)
    }

    private var cell: View? = null
    private var ghost: View? = null
    private var gridRef: ViewGroup? = null
    private var fromTag: String? = null
    private var baseRawX = 0f
    private var baseRawY = 0f
    private var haveBase = false
    private var movedEnough = false
    private var minMove = 0f
    private var fallback = false
    private val clipOff = java.util.ArrayList<ViewGroup>()

    @JvmStatic
    fun attach(grid: ViewGroup, v: View, commit: Commit) {
        attach(grid, v, v, true, commit)
    }

    /** 不需要「管理」模式就能拖（小窗页 pgPins 用这个） */
    @JvmStatic
    fun attach(grid: ViewGroup, touchView: View, cell: View, commit: Commit) {
        attach(grid, touchView, cell, false, commit)
    }

    @JvmStatic
    fun attach(grid: ViewGroup?, touchView: View?, cell: View?, needMgr: Boolean, commit: Commit?) {
        if (touchView == null || cell == null || grid == null) return
        touchView.setOnLongClickListener(object : View.OnLongClickListener {
            override fun onLongClick(cv: View?): Boolean = try {
                if (needMgr && !Pins.appMgr) {
                    false
                } else {
                    start(grid, cell)
                    true
                }
            } catch (t: Throwable) {
                false
            }
        })
        touchView.setOnTouchListener(object : View.OnTouchListener {
            override fun onTouch(tv: View?, e: MotionEvent): Boolean {
                if (PinDrag.cell != cell) return false
                val a = e.actionMasked
                if (a == MotionEvent.ACTION_MOVE) {
                    move(e.rawX, e.rawY)
                    return true
                }
                if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) {
                    end(commit, a == MotionEvent.ACTION_UP)
                    return true
                }
                return true
            }
        })
    }

    private fun start(grid: ViewGroup, cv: View) {
        cell = cv
        gridRef = grid
        fromTag = java.lang.String.valueOf(cv.tag)
        haveBase = false
        movedEnough = false
        // 起拖距离阈值：24dp 与格子宽度 30% 取大，避免轻点或轻微抖动就触发换位
        try {
            minMove = Math.max(Ui.dp(cv.context, 24).toFloat(), cv.width * 0.30f).toFloat()
        } catch (ignore: Throwable) {
            minMove = 60.0f
        }
        try {
            var vp = cv.parent
            // 拖动期间向上逐层禁止拦截，防止手势被 ScrollView / ViewPager 抢走
            var guard = 0
            while (vp != null && guard++ < 32) {
                vp.requestDisallowInterceptTouchEvent(true)
                vp = vp.parent
            }
        } catch (ignore: Throwable) {
        }
        try {
            cv.alpha = 0.35f
        } catch (ignore: Throwable) {
        }
        ghost = makeGhost(cv)
        fallback = ghost == null
        if (fallback) {
            try {
                clipOff.clear()
                var vp3 = cv.parent
                var g3 = 0
                while (vp3 is ViewGroup && g3++ < 32) {
                    val vg = vp3 as ViewGroup
                    if (vg.clipChildren) {
                        vg.clipChildren = false
                        clipOff.add(vg)
                    }
                    vp3 = vg.parent
                }
            } catch (ignore: Throwable) {
            }
            try {
                cv.elevation = Ui.dp(cv.context, 12).toFloat()
            } catch (ignore: Throwable) {
            }
        }
        SLog.i("PinDrag: \u5f00\u59cb\u62d6\u52a8 $fromTag ghost=" + if (fallback) "null(fallback)" else "ok")
    }

    /** 生成跟手的浮层副本，加到最近的 FrameLayout 祖先 */
    private fun makeGhost(cv: View): View? = try {
        val host = hostOf(cv) ?: return null
        val w = cv.width
        val h = cv.height
        if (w <= 0 || h <= 0) return null
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        cv.draw(Canvas(bmp))
        val iv = ImageView(cv.context).apply {
            setImageBitmap(bmp)
            alpha = 0.95f
        }
        val cl = IntArray(2)
        val hl = IntArray(2)
        cv.getLocationOnScreen(cl)
        host.getLocationOnScreen(hl)
        val lp = FrameLayout.LayoutParams(w, h).apply {
            leftMargin = cl[0] - hl[0]
            topMargin = cl[1] - hl[1]
        }
        host.addView(iv, lp)
        iv
    } catch (t: Throwable) {
        SLog.e("PinDrag: ghost \u5931\u8d25", t)
        null
    }

    private fun hostOf(v: View): ViewGroup? = try {
        var p = v.parent
        var guard = 0
        var result: ViewGroup? = null
        while (p is View && guard++ < 32) {
            if (p is FrameLayout && !isScroller(p)) {
                result = p
                break
            }
            p = p.parent
        }
        result
    } catch (ignore: Throwable) {
        null
    }

    /** ScrollView / HorizontalScrollView / NestedScrollView 都算 */
    private fun isScroller(v: View): Boolean = try {
        val n = v.javaClass.name
        n != null && n.contains("ScrollView")
    } catch (ignore: Throwable) {
        false
    }

    /** 只让浮层跟手，不做任何换位判定 */
    private fun move(rawX: Float, rawY: Float) {
        try {
            if (!haveBase) {
                baseRawX = rawX
                baseRawY = rawY
                haveBase = true
            }
            val tx = rawX - baseRawX
            val ty = rawY - baseRawY
            val g = ghost
            if (g != null) {
                g.translationX = tx
                g.translationY = ty
            } else if (fallback && cell != null) {
                cell!!.translationX = tx
                cell!!.translationY = ty
            }
            if (Math.abs(tx) >= minMove || Math.abs(ty) >= minMove) movedEnough = true
        } catch (ignore: Throwable) {
        }
    }

    /** 松手：按 ghost 中心找最近的格子，再交给 commit 落位 */
    private fun end(commit: Commit?, commitIt: Boolean) {
        try {
            val cv = cell
            val grid = gridRef
            val from = fromTag
            var to: String? = null
            var tx = 0.0f
            var ty = 0.0f
            val g = ghost
            if (g != null) {
                tx = g.translationX
                ty = g.translationY
            } else if (fallback && cv != null) {
                tx = cv.translationX
                ty = cv.translationY
            }
            // 只有正常松手（非 CANCEL）且确实移动过，才提交换位
            val ok = commitIt && movedEnough && cv != null && grid != null
            if (ok) {
                val target = nearest(grid!!, cv!!, tx, ty)
                if (target != null && target !== cv) {
                    val tt = target.tag
                    if (tt is String) to = tt
                }
            }
            try {
                if (g != null) {
                    val hp = g.parent as? ViewGroup
                    hp?.removeView(g)
                }
            } catch (ignore: Throwable) {
            }
            ghost = null
            if (cv != null) {
                try {
                    cv.alpha = 1.0f
                    cv.translationX = 0.0f
                    cv.translationY = 0.0f
                    cv.elevation = 0.0f
                } catch (ignore: Throwable) {
                }
                try {
                    for (i in clipOff.indices) clipOff[i].clipChildren = true
                    clipOff.clear()
                } catch (ignore: Throwable) {
                }
                try {
                    var vp = cv.parent
                    var guard = 0
                    while (vp != null && guard++ < 32) {
                        vp.requestDisallowInterceptTouchEvent(false)
                        vp = vp.parent
                    }
                } catch (ignore: Throwable) {
                }
            }
            cell = null
            gridRef = null
            fromTag = null
            haveBase = false
            movedEnough = false
            if (from != null && to != null && from != to) {
                SLog.i("PinDrag: \u843d\u4f4d $from -> $to")
                commit?.onMove(from, to)
            } else {
                SLog.i("PinDrag: \u677e\u624b\u4e0d\u6362\u4f4d from=$from to=$to")
            }
        } catch (t: Throwable) {
            SLog.e("PinDrag: end \u5f02\u5e38", t)
        }
    }

    /** 中心离「被拖格子平移后的虚拟中心」最近的那一格（排除自身） */
    private fun nearest(grid: ViewGroup, cv: View, tx: Float, ty: Float): View? = try {
        val cells = java.util.ArrayList<View>()
        collect(grid, cells)
        val c = centerIn(grid, cv)
        val cx = c[0] + tx
        val cy = c[1] + ty
        var best: View? = null
        var bestD = Float.MAX_VALUE
        for (v in cells) {
            if (v === cv) continue
            val vc = centerIn(grid, v)
            val ddx = vc[0] - cx
            val ddy = vc[1] - cy
            val d = ddx * ddx + ddy * ddy
            if (d < bestD) {
                bestD = d
                best = v
            }
        }
        best
    } catch (ignore: Throwable) {
        null
    }

    /** 把某格子的中心换算到 grid 坐标系 */
    private fun centerIn(grid: ViewGroup, v: View): FloatArray {
        var x = v.width / 2.0f
        var y = v.height / 2.0f
        var cur: View? = v
        var guard = 0
        while (cur != null && cur !== grid && guard++ < 32) {
            x += cur.left
            y += cur.top
            val p = cur.parent
            cur = if (p is View) p else null
        }
        return floatArrayOf(x, y)
    }

    /** 收集所有带 String tag 的格子 */
    private fun collect(g: ViewGroup, out: java.util.ArrayList<View>) {
        val n = g.childCount
        for (i in 0 until n) {
            val c = g.getChildAt(i) ?: continue
            if (c.tag is String) {
                out.add(c)
            } else if (c is ViewGroup) {
                collect(c, out)
            }
        }
    }
}
