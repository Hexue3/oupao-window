package com.oupao.wiz

/**
 * 名称：设置页各类滑条 / 选项行的构建器
 *
 * 进程/调用方：模块 App（设置页）
 * 关键点：每个方法返回一行可加入 Ui.card 的 LinearLayout；滑条统一用
 *   [SlCb] 回调（拖动时实时预览、松手才保存），取值偏移由各方法的基线决定。
 */
class Sl {
    companion object {
        /** 「窗外点击关闭」选项行：关闭此功能 / 单击关闭 / 双击关闭，点行弹选择框 */
        @JvmStatic
        fun close(p11: android.content.Context): android.widget.LinearLayout? = try {
            val v0_1 = android.widget.LinearLayout(p11)
            v0_1.orientation = 1
            v0_1.setPadding(Ui.dp(p11, 20), Ui.dp(p11, 13), Ui.dp(p11, 20), Ui.dp(p11, 13))
            val v1_1 = android.widget.LinearLayout(p11)
            v1_1.orientation = 0
            v1_1.gravity = 16
            val v2_3 = Ui.t(p11, "窗外点击关闭", 16.0f, -14935012, false)
            v2_3.layoutParams = android.widget.LinearLayout.LayoutParams(0, -2, 1.0f)
            v1_1.addView(v2_3)
            val v9_0 = arrayOf("关闭此功能", "单击关闭", "双击关闭")
            val v7 = Ui.t(p11, text(Cfg.flyClose(), 0, v9_0), 17.0f, -13335809, false)
            v1_1.addView(v7)
            v0_1.addView(v1_1)
            v0_1.addView(Ui.t(p11, "点小窗外部时怎么处理｜点击此行选择（默认双击）", 14.0f, -7434605, false))
            val v8_1 = `Sl$C`(p11, v7)
            v1_1.setOnClickListener(v8_1)
            v7.setOnClickListener(v8_1)
            v0_1.setOnClickListener(v8_1)
            val v9_2 = `Sl$G`()
            v0_1.setOnTouchListener(v9_2)
            v1_1.setOnTouchListener(v9_2)
            v7.setOnTouchListener(v9_2)
            v0_1
        } catch (_: Throwable) {
            null
        }

        /** 触发范围滑条：40~80dp（最大值 40 是相对偏移，实际值 = 40 + progress） */
        @JvmStatic
        fun range(p11: android.content.Context): android.widget.LinearLayout? = try {
            val v0_1 = android.widget.LinearLayout(p11)
            v0_1.orientation = 1
            v0_1.setPadding(Ui.dp(p11, 20), Ui.dp(p11, 13), Ui.dp(p11, 20), Ui.dp(p11, 13))
            val v1_1 = android.widget.LinearLayout(p11)
            v1_1.orientation = 0
            v1_1.gravity = 16
            val v2_11 = Ui.t(p11, "触发范围", 16.0f, -14935012, false)
            v2_11.layoutParams = android.widget.LinearLayout.LayoutParams(0, -2, 1.0f)
            v1_1.addView(v2_11)
            val v7_1 = Ui.t(p11, text(Cfg.flyRange(), 40, "dp"), 17.0f, -13335809, false)
            v1_1.addView(v7_1)
            v0_1.addView(v1_1)
            v0_1.addView(Ui.t(p11, "角上开始滑动的区域大小，越大越不容易误触", 14.0f, -7434605, false))
            val v8_3 = android.widget.SeekBar(p11)
            v8_3.max = 40
            v8_3.progress = Cfg.flyRange() - 40
            val v2_20 = SlCb("oupao_fly_range", 40, "dp")
            v2_20.tv = v7_1
            v8_3.setOnSeekBarChangeListener(v2_20)
            Ui.pad(v8_3, 0, 0, 0, 0)
            Ui.sl(v8_3, p11)
            v0_1.addView(v8_3)
            v0_1
        } catch (_: Throwable) {
            null
        }

        /**
         * 「图标大小」滑块（原来和「触发范围」挤在同一个容器里，分隔线管不到）。
         * 现在拆成独立方法，由调用方各给一张 Ui.card。
         */
        @JvmStatic
        fun icon(p11: android.content.Context): android.widget.LinearLayout? = try {
            val v0_1 = android.widget.LinearLayout(p11)
            v0_1.orientation = 1
            v0_1.setPadding(Ui.dp(p11, 20), Ui.dp(p11, 13), Ui.dp(p11, 20), Ui.dp(p11, 13))
            val v1_6 = android.widget.LinearLayout(p11)
            v1_6.orientation = 0
            v1_6.gravity = 16
            val v2_26 = Ui.t(p11, "图标大小", 16.0f, -14935012, false)
            v2_26.layoutParams = android.widget.LinearLayout.LayoutParams(0, -2, 1.0f)
            v1_6.addView(v2_26)
            val v7_0 = Ui.t(p11, text(Cfg.iconSize(), 50, "%"), 17.0f, -13335809, false)
            v1_6.addView(v7_0)
            v0_1.addView(v1_6)
            v0_1.addView(Ui.t(p11, "只改图标，不改扇区大小", 14.0f, -7434605, false))
            val v8_1 = android.widget.SeekBar(p11)
            v8_1.max = 40
            v8_1.progress = Cfg.iconSize() - 80
            val v2_6 = SlCb("oupao_icon_size", 80, "%")
            v2_6.tv = v7_0
            v8_1.setOnSeekBarChangeListener(v2_6)
            Ui.pad(v8_1, 0, 0, 0, 0)
            Ui.sl(v8_1, p11)
            v0_1.addView(v8_1)
            v0_1
        } catch (_: Throwable) {
            null
        }

        /** 扇区大小滑条：80~120%（整体缩放，图标跟着一起变） */
        @JvmStatic
        fun size(p11: android.content.Context): android.widget.LinearLayout? = try {
            val v0_1 = android.widget.LinearLayout(p11)
            v0_1.orientation = 1
            v0_1.setPadding(Ui.dp(p11, 20), Ui.dp(p11, 13), Ui.dp(p11, 20), Ui.dp(p11, 13))
            val v1_1 = android.widget.LinearLayout(p11)
            v1_1.orientation = 0
            v1_1.gravity = 16
            val v2_3 = Ui.t(p11, "扇区大小", 16.0f, -14935012, false)
            v2_3.layoutParams = android.widget.LinearLayout.LayoutParams(0, -2, 1.0f)
            v1_1.addView(v2_3)
            val v7 = Ui.t(p11, text(Cfg.flyScale(), 50, "%"), 17.0f, -13335809, false)
            v1_1.addView(v7)
            v0_1.addView(v1_1)
            v0_1.addView(Ui.t(p11, "扇形菜单的整体大小，图标跟着一起缩放", 14.0f, -7434605, false))
            val v8_1 = android.widget.SeekBar(p11)
            v8_1.max = 40
            v8_1.progress = Cfg.flyScale() - 80
            val v2_12 = SlCb("oupao_fly_scale", 80, "%")
            v2_12.tv = v7
            v8_1.setOnSeekBarChangeListener(v2_12)
            Ui.pad(v8_1, 0, 0, 0, 0)
            Ui.sl(v8_1, p11)
            v0_1.addView(v8_1)
            v0_1
        } catch (_: Throwable) {
            null
        }

        /**
         * 把当前值格式化成显示文本。
         * [p5] 是偏移基线；[p6] 为字符串数组时按 (值-基线) 取项，为单位字符串时拼「值+单位」。
         */
        @JvmStatic
        fun text(p4: Int, p5: Int, p6: Any?): String {
            if (p6 !is String) {
                var v4_1 = p4 - p5
                if (v4_1 < 0) v4_1 = 0
                val arr = p6 as Array<String>
                var v1_5 = arr.size - 1
                if (v4_1 > v1_5) v4_1 = v1_5
                return arr[v4_1]
            } else {
                if (p6 == "%") {
                    val v0_3 = StringBuilder()
                    v0_3.append(p4)
                    return v0_3.append("%").toString()
                } else {
                    val v0_7 = StringBuilder()
                    v0_7.append(p4)
                    return v0_7.append(" ").append(p6).toString()
                }
            }
        }

        /** 通用百分比滑条（0~100%），标题文案与配置键都由调用方传入 */
        @JvmStatic
        fun vib(p11: android.content.Context, p12: String, p13: String, p14: Int): android.widget.LinearLayout? = try {
            val v0_1 = android.widget.LinearLayout(p11)
            v0_1.orientation = 1
            v0_1.setPadding(Ui.dp(p11, 20), Ui.dp(p11, 13), Ui.dp(p11, 20), Ui.dp(p11, 13))
            val v1_1 = android.widget.LinearLayout(p11)
            v1_1.orientation = 0
            v1_1.gravity = 16
            val v2_2 = Ui.t(p11, p13, 16.0f, -14935012, false)
            v2_2.layoutParams = android.widget.LinearLayout.LayoutParams(0, -2, 1.0f)
            v1_1.addView(v2_2)
            val v7 = Ui.t(p11, text(p14, 0, "%"), 17.0f, -13335809, false)
            v1_1.addView(v7)
            v0_1.addView(v1_1)
            val v8_1 = android.widget.SeekBar(p11)
            v8_1.max = 100
            v8_1.progress = p14
            val v2_5 = SlCb(p12, 0, "%")
            v2_5.tv = v7
            v8_1.setOnSeekBarChangeListener(v2_5)
            Ui.pad(v8_1, 0, 0, 0, 0)
            Ui.sl(v8_1, p11)
            v0_1.addView(v8_1)
            v0_1
        } catch (_: Throwable) {
            null
        }
    }
}
