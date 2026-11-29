package com.oupao.wiz

import android.view.View
import android.view.ViewGroup
import android.widget.ScrollView
import android.widget.TextView

/**
 * 名称：PinIdx —— 固定应用页的字母索引条（点击跳到对应分组）
 *
 * 进程/调用方：system_server（Pins 页右侧索引）
 * 关键点：卡片树里按 TextView 文本找分组标题（大小写不敏感），
 *         "★" 表示回到顶部；滚动距离靠逐级累加 View.top 算，只对 ScrollView 直接生效。
 */
class PinIdx(private var letter: String?, private var card: View?) : View.OnClickListener {

    companion object {

        /** 深度优先在视图树里找文本等于 p7 的 TextView */
        private fun find(p6: View?, p7: String?): View? {
            try {
                if (p6 is TextView) {
                    if (p6.text.toString().equals(p7, ignoreCase = true)) {
                        return p6
                    }
                }
            } catch (e: Throwable) {
                return null
            }
            if (p6 is ViewGroup) {
                val v1 = p6.childCount
                var v2 = 0
                while (v2 < v1) {
                    val v4_1 = find(p6.getChildAt(v2), p7)
                    if (v4_1 == null) {
                        v2++
                    } else {
                        return v4_1
                    }
                }
            }
            return null
        }

        /** 点索引：带震动反馈，然后滚到该分组；"★" 滚到卡片顶部 */
        @JvmStatic
        fun go(p2: View?, p3: String?) {
            try {
                if (p2 != null && p3 != null) {
                    vib(p2)
                    if ("\u2605" != p3) {
                        val v0_2 = find(p2, p3)
                        SLog.v("go " + p3 + " -> " + v0_2)
                        if (v0_2 != null) {
                            jump(v0_2)
                        }
                    } else {
                        jump(p2)
                        return
                    }
                }
            } catch (e: Throwable) {
                return
            }
        }

        /** 同 go，但不震动（供已自带反馈的入口调用） */
        @JvmStatic
        fun goQ(p2: View?, p3: String?) {
            try {
                if (p2 != null && p3 != null) {
                    if ("\u2605" != p3) {
                        val v0_2 = find(p2, p3)
                        SLog.v("go " + p3 + " -> " + v0_2)
                        if (v0_2 != null) {
                            jump(v0_2)
                        }
                    } else {
                        jump(p2)
                        return
                    }
                }
            } catch (e: Throwable) {
                return
            }
        }

        /** 向上累加 top 直到遇到 ScrollView，再一次性平滑滚过去 */
        @JvmStatic
        fun jump(p6: View?) {
            var v0 = 0
            var v1: View? = p6
            while (v1 != null) {
                val v2_2 = v1.parent
                if (v2_2 == null) {
                    break
                }
                if (v2_2 !is ScrollView) {
                    v0 += v1.top
                    v1 = v2_2 as View
                } else {
                    SLog.v("jump y=" + v0)
                    v2_2.smoothScrollTo(0, v0)
                    break
                }
            }
        }

        /** 震动反馈：SDK<26 用老 API，26+ 用带振幅的单次震动（振幅取系统触感设置） */
        @JvmStatic
        fun vib(p7: View?) {
            try {
                if (Cfg.pinVib()) {
                    val v0_1 = p7?.context
                    if (v0_1 != null) {
                        val v0_2 = v0_1.getSystemService("vibrator")
                        if (v0_2 is android.os.Vibrator) {
                            if (Sys.sdk() < 26) {
                                v0_2.vibrate(16L)
                            } else {
                                v0_2.vibrate(
                                    android.os.VibrationEffect.createOneShot(16L, Cfg.sysHapticAmp())
                                )
                                SLog.v("ok")
                            }
                        }
                    }
                }
            } catch (e: Throwable) {
                return
            }
        }
    }

    override fun onClick(p5: View) {
        val v0: String? = try {
            letter
        } catch (e: Throwable) {
            return
        }
        if (v0 != null) {
            SLog.v("click " + v0)
            val v1 = card
            if (v1 != null) {
                go(v1, v0)
            }
        }
    }
}
