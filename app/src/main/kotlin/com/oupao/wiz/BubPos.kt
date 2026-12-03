package com.oupao.wiz

/**
 * 名称：BubPos —— 通知气泡位置的读写（竖屏/横屏各存一份）
 *
 * 进程/调用方：system_server（气泡摆放）与 模块App（位置编辑器）
 * 关键点：坐标是屏幕绝对像素 "x,y"，与 MainActivity.savePos 的 getLocationOnScreen 同坐标系；
 *         按方向分键是因为两个方向屏幕尺寸差一倍，同一像素值换向必然出屏；
 *         Display.getRealMetrics 在 system_server 里可能返回自然方向尺寸，不能用来判方向。
 *
 * 键：
 *   oupao_bub_pos       竖屏（历史键，向后兼容，老用户不用重新设）
 *   oupao_bub_pos_land  横屏（新增）
 */
class BubPos {
    companion object {
        @JvmField
        val KEY_PORT: String = "oupao_bub_pos"

        @JvmField
        val KEY_LAND: String = "oupao_bub_pos_land"

        /**
         * 原始真实像素尺寸。
         * 注意：system_server 里 Display.getRealMetrics() 有时返回的是【物理自然方向】的尺寸
         * （竖屏时也给 2640x1216），所以**不能**用它来判断方向。
         */
        @JvmStatic
        fun rawScreen(c: android.content.Context?): IntArray {
            val r = IntArray(2)
            if (c == null) {
                return r
            }
            try {
                val wm = c.getSystemService("window") as? android.view.WindowManager
                if (wm != null) {
                    val d = wm.defaultDisplay
                    if (d != null) {
                        val dm = android.util.DisplayMetrics()
                        d.getRealMetrics(dm)
                        r[0] = dm.widthPixels
                        r[1] = dm.heightPixels
                        if (r[0] > 0 && r[1] > 0) {
                            return r
                        }
                    }
                }
            } catch (ignore: Throwable) {
            }
            try {
                val dm2 = c.resources.displayMetrics
                r[0] = dm2.widthPixels
                r[1] = dm2.heightPixels
            } catch (ignore: Throwable) {
            }
            return r
        }

        /**
         * 当前是否横屏。
         * 优先用 Configuration.orientation（跟随显示配置），其次 Display.getRotation()，
         * 最后才退回宽高比较 —— 单用宽高会被上面的"自然方向尺寸"坑到。
         */
        @JvmStatic
        fun land(c: android.content.Context?): Boolean {
            if (c == null) {
                return false
            }
            try {
                val o = c.resources.configuration.orientation
                if (o == android.content.res.Configuration.ORIENTATION_LANDSCAPE) {
                    return true
                }
                if (o == android.content.res.Configuration.ORIENTATION_PORTRAIT) {
                    return false
                }
            } catch (ignore: Throwable) {
            }
            try {
                val wm = c.getSystemService("window") as? android.view.WindowManager
                if (wm != null) {
                    val d = wm.defaultDisplay
                    if (d != null) {
                        val r = d.rotation
                        if (r == 1 || r == 3) {
                            return true
                        }
                        if (r == 0) {
                            return false
                        }
                    }
                }
            } catch (ignore: Throwable) {
            }
            val s = rawScreen(c)
            return s[0] > s[1]
        }

        /** 当前方向的屏幕尺寸（用 land() 把宽高校正过来，供 clamp 用） */
        @JvmStatic
        fun screen(c: android.content.Context?): IntArray {
            val r = rawScreen(c)
            try {
                val l = land(c)
                if (l && r[0] < r[1]) {
                    val t = r[0]
                    r[0] = r[1]
                    r[1] = t
                } else if (!l && r[0] > r[1]) {
                    val t = r[0]
                    r[0] = r[1]
                    r[1] = t
                }
            } catch (ignore: Throwable) {
            }
            return r
        }

        /** 当前方向该用哪个键 */
        @JvmStatic
        fun key(c: android.content.Context?): String {
            return if (land(c)) KEY_LAND else KEY_PORT
        }

        /** 当前方向的中文名，给编辑器标题用 */
        @JvmStatic
        fun label(c: android.content.Context?): String {
            return if (land(c)) "横屏位置" else "竖屏位置"
        }

        /** 当前方向已保存的原始值（绕过 Cfg 缓存，App / system_server 两边都能读） */
        @JvmStatic
        fun raw(c: android.content.Context?): String {
            try {
                return Cfg.getStrFresh(key(c), "")
            } catch (t: Throwable) {
                return ""
            }
        }

        /** 解析 "x,y"；非法（含旧的 "-1,-1"）返回 null */
        @JvmStatic
        fun parse(v: String?): IntArray? {
            try {
                if (v == null) {
                    return null
                }
                val i = v.indexOf(',')
                if (i <= 0) {
                    return null
                }
                val x = v.substring(0, i).trim().toInt()
                val y = v.substring(i + 1).trim().toInt()
                if (x < 0 || y < 0) {
                    return null
                }
                val r = IntArray(2)
                r[0] = x
                r[1] = y
                return r
            } catch (t: Throwable) {
                return null
            }
        }

        /** 把坐标收进当前屏幕可见范围（size = 气泡边长 px），防止另一个方向的旧值把气泡甩到屏幕外 */
        @JvmStatic
        fun clamp(c: android.content.Context?, xy: IntArray?, size: Int): IntArray? {
            if (c == null || xy == null) {
                return xy
            }
            val s = screen(c)
            var maxX = s[0] - size
            var maxY = s[1] - size
            if (maxX < 0) {
                maxX = 0
            }
            if (maxY < 0) {
                maxY = 0
            }
            val r = IntArray(2)
            r[0] = Math.min(Math.max(xy[0], 0), maxX)
            r[1] = Math.min(Math.max(xy[1], 0), maxY)
            return r
        }
    }
}
