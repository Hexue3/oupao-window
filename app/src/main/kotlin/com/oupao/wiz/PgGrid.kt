package com.oupao.wiz

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Path
import android.graphics.drawable.Drawable
import android.text.TextUtils
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/**
 * 名称：应用页 4 列图标网格的构建器
 *
 * 进程/调用方：模块 App（设置页构建图标格子）
 * 关键点：按调用顺序逐格填；每满 4 格自动换行，[reset] 时给末行补空 View，
 *   保证每行宽高一致、卡片高度稳定；角标码 10000=新增 10001=确认 其它=移除。
 */
class PgGrid {

    companion object {

        @JvmField
        var gcol: Int = 0

        @JvmField
        var grow: LinearLayout? = null

        @JvmField
        var lastBadge: View? = null

        @JvmField
        var lastCell: View? = null

        @JvmField
        var lastLetter: String? = null

        private var pendingEmoji: String? = null

        @JvmStatic
        fun cell(p10: Context, p11: LinearLayout, p12: String?, p13: String?, p14: Drawable?, p15: Int) {
            try {
                if (gcol == 0) {
                    val v1_3 = LinearLayout(p10)
                    v1_3.orientation = LinearLayout.HORIZONTAL
                    v1_3.gravity = 0
                    grow = v1_3
                    if (p11.childCount <= 0) {
                        p11.addView(v1_3)
                    } else {
                        val v2_2 = LinearLayout.LayoutParams(-2, -2)
                        v2_2.topMargin = Ui.dp(p10, 14)
                        p11.addView(v1_3, v2_2)
                    }
                }
            } catch (e: Throwable) {
                SLog.e(e.toString())
                return
            }
            val v1_2 = grow!!
            v1_2.clipChildren = false
            // 每 4 格换一行：gcol 在 0..3 循环，归零时清掉当前行引用
            val v0_5 = (gcol + 1) % 4
            gcol = v0_5
            if (v0_5 == 0) {
                grow = null
            }
            val v2_4 = LinearLayout(p10)
            v2_4.orientation = LinearLayout.VERTICAL
            v2_4.gravity = 17
            v2_4.clipChildren = false
            val v3_7 = FrameLayout(p10)
            v3_7.clipChildren = false
            val v4_2: View
            if (p14 == null) {
                val tv = TextView(p10)
                v4_2 = tv
                tv.gravity = 17
                tv.textSize = 26.0f
                val v6_5 = FrameLayout.LayoutParams(Ui.dp(p10, 34), Ui.dp(p10, 34))
                v6_5.gravity = 81
                tv.layoutParams = v6_5
                val v5_22 = pendingEmoji
                if (v5_22 != null) {
                    tv.text = v5_22
                    pendingEmoji = null
                }
                tv.background = Ui.oval(-2829100)
            } else {
                val iv = ImageView(p10)
                v4_2 = iv
                val v5_27 = Ui.dp(p10, 34)
                val v6_7 = Bitmap.createBitmap(v5_27, v5_27, Bitmap.Config.ARGB_8888)
                val v8_12 = Canvas(v6_7)
                val v0_8 = Path()
                v0_8.addCircle(
                    v5_27.toFloat() * 0.5f,
                    v5_27.toFloat() * 0.5f,
                    v5_27.toFloat() * 0.5f,
                    Path.Direction.CW
                )
                v8_12.clipPath(v0_8)
                p14.setBounds(0, 0, v5_27, v5_27)
                p14.draw(v8_12)
                iv.setImageBitmap(v6_7)
                val v6_9 = FrameLayout.LayoutParams(v5_27, v5_27)
                v6_9.gravity = 81
                iv.layoutParams = v6_9
            }
            var v7_1: TextView? = null
            val v6_0 = FrameLayout.LayoutParams(Ui.dp(p10, 18), Ui.dp(p10, 18))
            v6_0.gravity = 53
            if (p15 != 0) {
                val v5_6: String
                val v0_1: Int
                when (p15) {
                    10000 -> {
                        v5_6 = "+"
                        v0_1 = -13318311
                    }

                    10001 -> {
                        v5_6 = "\u2713"
                        v0_1 = -7434605
                    }

                    else -> {
                        v5_6 = "\u2212"
                        v0_1 = -50384
                    }
                }
                val badge = TextView(p10)
                v7_1 = badge
                badge.gravity = 17
                badge.textSize = 9.0f
                badge.setTextColor(Ui.adaptText(-1))
                badge.text = v5_6
                badge.background = Ui.oval(v0_1)
                lastBadge = badge
                badge.elevation = Ui.dp(p10, 6).toFloat()
            }
            v3_7.addView(v4_2)
            if (v7_1 != null) {
                v3_7.addView(v7_1, v6_0)
            }
            v2_4.addView(v3_7, LinearLayout.LayoutParams(Ui.dp(p10, 42), Ui.dp(p10, 42)))
            val v8_7 = Ui.t(p10, p12, 12.0f, -12303292, false)
            v8_7.gravity = 17
            // 3161：名称固定两行高度（单行的也占两行位）。
            // 之前这里没有固定高度，1 行/2 行的名字会让每个格子的高度不一样，
            // 同一屏两次打开时卡片高度、区块间距就跟着变（用户报的"间距有时不一致"）。
            v8_7.maxLines = 2
            v8_7.ellipsize = TextUtils.TruncateAt.END
            v2_4.addView(v8_7, LinearLayout.LayoutParams(-1, Ui.dp(p10, 32)))
            v1_2.addView(
                v2_4,
                LinearLayout.LayoutParams(
                    (p10.resources.displayMetrics.widthPixels - Ui.dp(p10, 68)) / 4,
                    -2
                )
            )
            lastCell = v2_4
            v2_4.tag = p13
        }

        @JvmStatic
        fun reset() {
            val v0_0 = grow
            if (v0_0 != null) {
                // 3162：修正条件写反了（原来是 `== null` 才补位，等于永远 NPE/不补）。
                // 最后一行不满 4 格时补空 View，保证每行宽度/高度一致，
                // 否则卡片高度会随最后一行内容变化 → 区块间距忽大忽小。
                var v1 = gcol
                if (v1 != 0) {
                    val v2 = v0_0.context
                    while (v1 < 4) {
                        v0_0.addView(View(v2), LinearLayout.LayoutParams(0, -2, 1.0f))
                        v1++
                    }
                }
            }
            gcol = 0
            grow = null
            lastBadge = null
            lastCell = null
        }

        @JvmStatic
        fun setEmoji(p1: String?) {
            pendingEmoji = p1
        }
    }
}
