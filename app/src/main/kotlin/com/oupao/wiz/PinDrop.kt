package com.oupao.wiz

import android.view.DragEvent
import android.view.View
import android.view.ViewGroup
import java.util.ArrayList
import java.util.HashMap

/**
 * 名称：PinDrop —— 固定应用页的拖拽排序接收器（系统 DragEvent 版）
 *
 * 进程/调用方：system_server（Pins 页的格子/行 View）
 * 关键点：面板跑在 system_server，拖拽阴影 Surface 由同一进程的 WindowManager 管理；
 *         在 ACTION_DROP 里同步 remove/add View 会让阴影 Surface 提前 release → NPE → 重启。
 *         所以 DROP 只记录「谁拖到谁」，等 ACTION_DRAG_ENDED 再 postDelayed 重排。
 *
 * 小窗的网格结构（PgGrid）：
 *     卡片 LinearLayout
 *       └─ 行 LinearLayout（每行 4 个）  ← PgGrid.grow
 *            └─ 格子 LinearLayout（带 tag）  ← 拖拽绑在这里
 */
class PinDrop : View.OnDragListener {

    companion object {

        /** 待处理的拖拽结果（ACTION_DROP 记录，ACTION_DRAG_ENDED 执行） */
        private var pendFrom: String? = null
        private var pendTo: String? = null
        private var pendSrc: View? = null

        /** 拖拽结束时再等一帧（60ms），确保阴影 Surface 彻底回收后才动 View */
        @JvmStatic
        fun applyOrder(from: String?, to: String?, anyCell: View?) {
            try {
                if (from == null || to == null || from == to) {
                    return
                }
                val order = Pins.swapOrder(from, to)
                Pins.save(Pins.join(order))
                reorderViews(order, anyCell)
            } catch (t: Throwable) {
                SLog.e("PinDrop: 重排异常", t)
            }
        }

        /** 按新的 tag 顺序，把已有的格子 view 重新放回各行（不新建、不销毁）。 */
        private fun reorderViews(order: ArrayList<String>?, anyCell: View?) {
            try {
                if (order == null || order.size == 0 || anyCell == null) {
                    return
                }
                val anyParent = anyCell.parent
                val row0 = if (anyParent is ViewGroup) anyParent else null
                if (row0 == null) {
                    return
                }
                val rowParent = row0.parent
                val card = if (rowParent is ViewGroup) rowParent else null
                if (card == null) {
                    return
                }
                // 1) 收集所有行（按在卡片里的顺序）与每行的格子数
                val rows = ArrayList<ViewGroup>()
                val counts = ArrayList<Int>()
                val byTag = HashMap<String, View>()
                val cardCount = card.childCount
                for (i in 0 until cardCount) {
                    val cv = card.getChildAt(i)
                    if (cv !is ViewGroup) {
                        continue
                    }
                    var n = 0
                    val rc = cv.childCount
                    for (j in 0 until rc) {
                        val c = cv.getChildAt(j)
                        val t = c.tag
                        if (t is String) {
                            byTag[t] = c
                            n++
                        }
                    }
                    if (n > 0) {
                        rows.add(cv)
                        counts.add(n)
                    }
                }
                if (rows.isEmpty()) {
                    return
                }
                // 2) 按新顺序取出对应的 view
                val ordered = ArrayList<View>()
                val lps = ArrayList<ViewGroup.LayoutParams?>()
                for (i in order.indices) {
                    val v = byTag[order[i]]
                    if (v != null) {
                        ordered.add(v)
                        lps.add(v.layoutParams)
                    }
                }
                if (ordered.isEmpty()) {
                    return
                }
                // 3) 先全部摘下来
                for (i in ordered.indices) {
                    val v = ordered[i]
                    val vp = v.parent
                    if (vp is ViewGroup) {
                        vp.removeView(v)
                    }
                }
                // 4) 按原来的行容量放回去（形状不变）
                var idx = 0
                for (r in rows.indices) {
                    val n = counts[r]
                    for (k in 0 until n) {
                        if (idx >= ordered.size) {
                            break
                        }
                        val v = ordered[idx]
                        val lp = lps[idx]
                        idx++
                        try {
                            if (lp != null) {
                                rows[r].addView(v, lp)
                            } else {
                                rows[r].addView(v)
                            }
                        } catch (ignore: Throwable) {
                        }
                    }
                }
            } catch (t: Throwable) {
                SLog.e("PinDrop: reorderViews 异常", t)
            }
        }
    }

    override fun onDrag(p10: View, p11: DragEvent): Boolean {
        var action = 0
        try {
            action = p11.action
        } catch (t: Throwable) {
            return true
        }

        if (action == 5) { // ACTION_DROP：只记录，别动 View（原因见类注释）
            try {
                val local = p11.localState
                if (local is View) {
                    val src = local
                    val st = src.tag
                    val dt = p10.tag
                    if (src !== p10 && st is String && dt is String) {
                        pendFrom = st
                        pendTo = dt
                        pendSrc = src
                    }
                }
            } catch (t: Throwable) {
                pendFrom = null
                pendTo = null
                pendSrc = null
            }
        } else if (action == 4) { // ACTION_DRAG_ENDED：会话结束，安全了
            val f = pendFrom
            val t2 = pendTo
            val src = pendSrc
            pendFrom = null
            pendTo = null
            pendSrc = null
            if (f != null && t2 != null) {
                val job = Runnable {
                    try {
                        val order = Pins.swapOrder(f, t2)
                        Pins.save(Pins.join(order))
                        reorderViews(order, src)
                    } catch (t: Throwable) {
                        SLog.e("PinDrop: 重排异常", t)
                    }
                }
                // 再等一帧，确保拖拽阴影彻底回收
                try {
                    p10.postDelayed(job, 60L)
                } catch (t: Throwable) {
                    job.run()
                }
            }
        }

        if (action != 2) { // 非 ACTION_DRAG_ENTERED：恢复拖拽源不透明度
            try {
                p10.alpha = 1.0f
            } catch (ignore: Throwable) {
            }
        } else { // 进入某个格子：拖拽源变淡，提示落点
            try {
                p10.alpha = 0.35f
            } catch (ignore: Throwable) {
            }
        }
        return true
    }
}
