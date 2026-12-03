package com.oupao.wiz

/**
 * 名称：FlyLine —— 贴边态（mode=4）画在浮标容器上的竖直指示线
 *
 * 进程/调用方：SystemUI（FlyBar$C16 / FlyBar 在浮标容器里增删）
 * 关键点：宽 4dp、高 40dp 的圆角白色竖条，靠 gravity 贴左(21)/贴右(19)；
 *         只能加在 ViewGroup 上，add 前先 remove 保证只有一个；
 *         sideOf 优先读 rootView 的 mCurrentSide，读不到才按屏幕左右半区推断。
 */
class FlyLine(ctx: android.content.Context) : android.view.View(ctx) {
    companion object {
        /** 只在 parent 里保留一条竖线（先清旧的再加） */
        @JvmStatic
        fun add(parent: android.view.ViewGroup?) {
            try {
                if (parent == null) return
                remove(parent)
                val ctx = parent.context ?: return
                val side = sideOf(parent)
                val bg = android.graphics.drawable.GradientDrawable().apply {
                    setColor(-1)
                    cornerRadius = 2f
                }
                val line = FlyLine(ctx).apply { background = bg }
                val lp = android.widget.FrameLayout.LayoutParams(Ui.dp(ctx, 4), Ui.dp(ctx, 40))
                lp.gravity = if (side != 0) 19 else 21
                parent.addView(line, lp)
                probe(parent, side)
            } catch (t: Throwable) {
            }
        }

        /** 诊断探针：打印容器/根视图的位置与贴边状态，只在调试时看日志用 */
        internal fun probe(parent: android.view.ViewGroup, side: Int) {
            try {
                SLog.i("FlyLine side=$side w=${parent.width} h=${parent.height}")
                val loc = IntArray(2)
                parent.getLocationOnScreen(loc)
                SLog.i("FlyLine loc=${loc[0]},${loc[1]} dm=" +
                        parent.context.resources.displayMetrics.widthPixels)
                val root = parent.rootView
                SLog.i("FlyLine root=${root.javaClass.name} mode=" +
                        "${Rt.get(root, "mCurrentMode")} side=${Rt.get(root, "mCurrentSide")}")
            } catch (t: Throwable) {
            }
        }

        /** 移除 parent 下所有 FlyLine（边删边遍历，删完不前进下标） */
        @JvmStatic
        fun remove(parent: android.view.ViewGroup?) {
            try {
                if (parent == null) return
                var i = 0
                while (i < parent.childCount) {
                    val child = parent.getChildAt(i)
                    if (child !is FlyLine) i++ else parent.removeView(child)
                }
            } catch (t: Throwable) {
            }
        }

        /** 0=左 1=右：优先取根视图的 mCurrentSide，取不到按容器中心与屏幕中线比较 */
        @JvmStatic
        fun sideOf(parent: android.view.ViewGroup): Int {
            val root = try {
                parent.rootView
            } catch (t: Throwable) {
                return 1
            }
            if (root != null) {
                val s = Rt.get(root, "mCurrentSide")
                if (s is Int && s in 0..1) return s
            }
            val loc = IntArray(2)
            parent.getLocationOnScreen(loc)
            return if (loc[0] + parent.width / 2 >=
                    parent.context.resources.displayMetrics.widthPixels / 2) 1 else 0
        }
    }
}
