package com.oupao.wiz

import com.oupao.wiz.ocr.BuildConfig

/**
 * MainActivity：模块设置主界面。
 *
 * 进程/调用方：模块 App（唯一前台 Activity 宿主）。
 * 关键点：承载各设置页/子页导航（navTo）、页面切换动画与诊断入口；静态成员放 companion 以保持 JVM 签名。
 */
class MainActivity : androidx.activity.ComponentActivity() {

    private var root: android.widget.LinearLayout? = null

    companion object {
        @JvmField var aFrom: Array<android.view.View?>? = null
        @JvmField var aNext: Int = 0
        @JvmField var aOn: Boolean = false
        @JvmField var aPend: Runnable? = null
        @JvmField var aTo: Array<android.view.View?>? = null
        @JvmField var aW: Float = 0f
        @JvmField var backCb: Any? = null
        @JvmField var bg0: android.view.View? = null
        @JvmField var bg1: android.view.View? = null
        @JvmField var bg10: android.view.View? = null
        @JvmField var bg11: android.view.View? = null
        @JvmField var bg12: android.view.View? = null
        @JvmField var bg13: android.view.View? = null
        @JvmField var bg2: android.view.View? = null
        @JvmField var bg3: android.view.View? = null
        @JvmField var bg4: android.view.View? = null
        @JvmField var bg5: android.view.View? = null
        @JvmField var bg6: android.view.View? = null
        @JvmField var bg7: android.view.View? = null
        @JvmField var bg8: android.view.View? = null
        @JvmField var bg9: android.view.View? = null
        @JvmField var bgList: Array<android.view.View?>? = null
        @JvmField var cur: Int = 0
        @JvmField var diagRx: Boolean = false
        @JvmField var inst: MainActivity? = null
        @JvmField var logCard: android.widget.LinearLayout? = null
        @JvmField var navReq: Int = 0
        @JvmField var pageBox: android.widget.FrameLayout? = null
        @JvmField var pageLog: android.widget.LinearLayout? = null
        @JvmField var logCenter: LogCenter? = null
        @JvmField var pageSug: android.widget.LinearLayout? = null
        @JvmField var pg0: android.widget.LinearLayout? = null
        @JvmField var pg3: android.widget.LinearLayout? = null
        @JvmField var pg7: android.widget.LinearLayout? = null
        @JvmField var pgList: Array<android.view.View?>? = null
        @JvmField var pgPins: android.widget.LinearLayout? = null
        /** pins（固定应用/更多应用，第 9 页）是否已构建：懒构建用，避免冷启动全量枚举应用拖慢首帧 */
        @JvmField var pinsBuilt: Boolean = false
        @JvmField var pgSv: Array<android.widget.ScrollView?>? = null
        @JvmField var posBubble: android.widget.TextView? = null
        @JvmField var posOverlay: android.widget.FrameLayout? = null
        /** 编辑器当前挂在哪个容器上（可能是 MainActivity.pageBox，也可能是 PageActivity 的 decorView） */
        @JvmField var posHost: android.view.ViewGroup? = null
        /** 位置编辑器是否打开着：切方向会旋转重建界面，重建后要自动把编辑器再打开 */
        @JvmField var posEditWanted: Boolean = false
        /** 为编辑另一个方向而强制请求的屏幕方向（0=横屏 1=竖屏）；-1 = 没锁 */
        @JvmField var posReqOrientation: Int = -1
        /** 打开编辑器时所在的页面：切方向会 recreate，重建后要切回这一页 */
        @JvmField var posPage: Int = -1
        /** 退出编辑器时会放开方向锁，可能再触发一次 recreate；重建后要回到这一页（一次性） */
        @JvmField var retPage: Int = -1
        @JvmField var rdDraw: android.graphics.drawable.Drawable? = null
        @JvmField var sAic: android.widget.LinearLayout? = null
        @JvmField var sDiag: android.widget.LinearLayout? = null
        @JvmField var sGame: android.widget.LinearLayout? = null
        @JvmField var sK: android.widget.TextView? = null
        @JvmField var sL: android.widget.TextView? = null
        @JvmField var sLog: android.widget.LinearLayout? = null
        @JvmField var sM: android.widget.LinearLayout? = null
        @JvmField var sMsg: android.widget.LinearLayout? = null
        @JvmField var sMus: Array<String?>? = null
        @JvmField var sQ: android.widget.LinearLayout? = null
        @JvmField var sSub: android.widget.TextView? = null
        @JvmField var sSv: android.widget.ScrollView? = null
        @JvmField var sTitle: android.widget.TextView? = null
        @JvmField var sTool: android.view.View? = null
        @JvmField var sU: android.widget.TextView? = null
        @JvmField var sVib: android.widget.LinearLayout? = null
        @JvmField var sbH: Int = 0
        @JvmField var scrim: android.view.View? = null
        @JvmField var sugCardQq: android.widget.LinearLayout? = null
        @JvmField var sugCardWx: android.widget.LinearLayout? = null
        // 「生效应用」名单页（复用 page 6 这个子页槽位；sugFrom: 0=气泡 1=屏蔽横幅）
        @JvmField var pgSugTitle: android.widget.TextView? = null
        @JvmField var sugAppCard: android.widget.LinearLayout? = null
        @JvmField var sugSearch: android.widget.EditText? = null
        @JvmField var sugFrom: Int = 0
        @JvmField var sugFromList: Boolean = false
        @JvmField var svPos: IntArray? = null

        /** 编辑器打开期间独享返回：只关闭编辑器，不退出模块界面。 */
        @JvmField var posBackCb: Any? = null
        /** 位置编辑器返回回调注册在哪个 Activity 上（可能是 PageActivity） */
        @JvmField var posBackAct: android.app.Activity? = null

        /** 给「临时开启屏幕常亮」那一行加 › 箭头，点行进第 7 页（屏幕常亮页）。 */
        @JvmStatic fun addKeepArrow(p8: android.widget.LinearLayout, p9: android.content.Context) {
            try {
                val v0 = p8.childCount
                var v1 = 0
                while (v1 < v0) {
                    val v2 = p8.getChildAt(v1)
                    v1 = v1 + 1
                    if (v2 !is android.widget.LinearLayout) continue
                    val v3 = v2
                    if (v3.childCount < 2) continue
                    var v4 = v3.getChildAt(0)
                    if (v4 is android.widget.LinearLayout) {
                        val v4g = v4
                        if (v4g.childCount < 1) continue
                        v4 = v4g.getChildAt(0)
                    }
                    if (v4 !is android.widget.TextView) continue
                    val v5 = v4.text
                    if (v5 == null || !v5.toString().startsWith("\u4e34\u65f6\u5f00\u542f\u5c4f\u5e55\u5e38\u4eae")) continue
                    val v6 = com.oupao.wiz.Ui.t(p9, "\u203a", 26.0f, com.oupao.wiz.Ui.textSub(), true)
                    v6.layoutParams = android.widget.LinearLayout.LayoutParams(-2, -2)
                    v3.addView(v6, v3.childCount - 1)
                    v3.setOnClickListener(com.oupao.wiz.`MA$PH`(7))
                    return
                }
            } catch (__e_v0: Throwable) {
                return
            }
            return
        }

        /** 纯导航行（无开关）：标题 + 说明，右侧箭头由 [addNavArrow] 补上。 */
        @JvmStatic fun mkNavRow(p9: android.widget.LinearLayout, p11: String) {
            try {
                val v0_1 = p9.context
                val v1_1 = android.widget.LinearLayout(v0_1)
                v1_1.orientation = 0
                v1_1.gravity = 16
                v1_1.setPadding(
                    com.oupao.wiz.Ui.dp(v0_1, 20), com.oupao.wiz.Ui.dp(v0_1, 14),
                    com.oupao.wiz.Ui.dp(v0_1, 20), com.oupao.wiz.Ui.dp(v0_1, 14)
                )
                com.oupao.wiz.Ui.ripple(v1_1)
                val v2_1 = p11.indexOf('|')
                val v3_1: android.view.View = if (v2_1 >= 0) {
                    com.oupao.wiz.Ui.two(v0_1, p11.substring(0, v2_1), p11.substring(v2_1 + 1))
                } else {
                    com.oupao.wiz.Ui.t(v0_1, p11, 17.0f, com.oupao.wiz.Ui.textMain(), true)
                }
                v3_1.layoutParams = android.widget.LinearLayout.LayoutParams(0, -2, 1.0f)
                v1_1.addView(v3_1)
                // 占位尾元素：addNavArrow 会把「›」插在最后一个子视图之前
                val v4_1 = android.view.View(v0_1)
                v4_1.layoutParams = android.widget.LinearLayout.LayoutParams(0, 1)
                v1_1.addView(v4_1)
                p9.addView(v1_1)
            } catch (__e_v0: Throwable) {
                return
            }
            return
        }

        @JvmStatic fun addNavArrow(p8: android.widget.LinearLayout, p9: android.content.Context, p10: Int) {
            var v0_1 = 0
            try {
                v0_1 = p8.childCount - 1
            } catch (__e_v0: Throwable) {
                return
            }
            if (v0_1 >= 0) {
                val v0_2 = p8.getChildAt(v0_1)
                if (v0_2 is android.widget.LinearLayout) {
                    val v0_3 = v0_2
                    val v1_1 = v0_3.childCount - 1
                    if (v1_1 >= 0) {
                        v0_3.addView(
                            com.oupao.wiz.Ui.t(p9, "\u203a", 26.0f, com.oupao.wiz.Ui.textSub(), true),
                            v1_1
                        )
                        v0_3.setOnClickListener(com.oupao.wiz.`MA$PG`(p10))
                    }
                }
            }
            return
        }

        @JvmStatic fun animCancel() {
            try {
                com.oupao.wiz.MainActivity.logSt("animEnd")
                com.oupao.wiz.MainActivity.toolSync(com.oupao.wiz.MainActivity.cur)
            } catch (__e_v0: Throwable) {
                return
            }
            if (com.oupao.wiz.MainActivity.aOn) {
                com.oupao.wiz.MainActivity.aOn = false
                val v0_4 = com.oupao.wiz.MainActivity.aFrom
                val v1 = com.oupao.wiz.MainActivity.aTo
                if (v0_4 != null && v1 != null) {
                    com.oupao.wiz.MainActivity.fadeTo(v0_4, 0f, 1.0f)
                    com.oupao.wiz.MainActivity.fadeTo(v1, 0f, 1.0f)
                    com.oupao.wiz.MainActivity.scrimTo(0f)
                    com.oupao.wiz.MainActivity.aNext = com.oupao.wiz.MainActivity.cur
                    val v2_4 = android.os.Handler(android.os.Looper.getMainLooper())
                    val v3_5 = com.oupao.wiz.`MA$BC`()
                    v2_4.postDelayed(v3_5, 700)
                    com.oupao.wiz.MainActivity.aPend = v3_5
                }
            }
            return
        }

        @JvmStatic fun animClean() {
            try {
                com.oupao.wiz.MainActivity.aOn = false
                com.oupao.wiz.MainActivity.show(com.oupao.wiz.MainActivity.cur)
                com.oupao.wiz.MainActivity.settleTf(com.oupao.wiz.MainActivity.aFrom)
                com.oupao.wiz.MainActivity.settleTf(com.oupao.wiz.MainActivity.aTo)
                com.oupao.wiz.MainActivity.aPend = null
                return
            } catch (__e_v0: Throwable) {
                return
            }
        }

        @JvmStatic fun animEnd() {
            try {
                if (!com.oupao.wiz.MainActivity.posOn()) {
                    run {
                        if (!com.oupao.wiz.MainActivity.aOn) {
                            com.oupao.wiz.MainActivity.backAnim()
                        } else {
                            com.oupao.wiz.MainActivity.aOn = false
                            val v0_4 = com.oupao.wiz.MainActivity.aFrom
                            val v1_0 = com.oupao.wiz.MainActivity.aTo
                            if (v0_4 == null || v1_0 == null) {
                            } else {
                                com.oupao.wiz.MainActivity.fadeTo(v0_4, com.oupao.wiz.MainActivity.aW, 1.0f)
                                com.oupao.wiz.MainActivity.fadeTo(v1_0, 0f, 1.0f)
                                com.oupao.wiz.MainActivity.scrimTo(0f)
                                val v2_2 = android.os.Handler(android.os.Looper.getMainLooper())
                                val v3_5 = com.oupao.wiz.`MA$BN`()
                                v2_2.postDelayed(v3_5, 700)
                                com.oupao.wiz.MainActivity.aPend = v3_5
                            }
                        }
                        return
                    }
                } else {
                    com.oupao.wiz.MainActivity.closePosEditor()
                    return
                }
            } catch (__e_v0: Throwable) {
                com.oupao.wiz.MainActivity.backAnim()
                return
            }
        }

        @JvmStatic fun animProg(p2: android.window.BackEvent) {
            try {
                com.oupao.wiz.MainActivity.animProgF(p2.progress)
                return
            } catch (__e_v0: Throwable) {
                return
            }
        }

        @JvmStatic fun animProgF(p7: Float) {
            try {
                if (!com.oupao.wiz.MainActivity.posOn()) {
                    run {
                        if (com.oupao.wiz.MainActivity.aOn) {
                            com.oupao.wiz.MainActivity.killPend()
                            val v2 = com.oupao.wiz.MainActivity.aFrom
                            if (v2 != null && com.oupao.wiz.MainActivity.aTo != null) {
                                com.oupao.wiz.MainActivity.setTx(v2, p7 * com.oupao.wiz.MainActivity.aW)
                                com.oupao.wiz.MainActivity.setAl(v2, 1.0f)
                                com.oupao.wiz.MainActivity.scrim!!.alpha = (1.0f - p7) * 0.3f
                            }
                        }
                        return
                    }
                } else {
                    return
                }
            } catch (__e_v0: Throwable) {
                return
            }
        }

        @JvmStatic fun animStart(p7: android.window.BackEvent) {
            try {
                if (!com.oupao.wiz.MainActivity.posOn()) {
                    if (com.oupao.wiz.MainActivity.sSv != null) {
                        com.oupao.wiz.MainActivity.saveScroll(com.oupao.wiz.MainActivity.cur)
                    }
                    com.oupao.wiz.MainActivity.navEnd()
                    com.oupao.wiz.MainActivity.killPend()
                    com.oupao.wiz.MainActivity.aOn = false
                    val v0_1 = com.oupao.wiz.MainActivity.cur
                    val v1_0 = com.oupao.wiz.MainActivity.backTarget(v0_1)
                    if (v1_0 >= 0) {
                        val v2_0 = com.oupao.wiz.MainActivity.viewsOf(v0_1)
                        val v3 = com.oupao.wiz.MainActivity.viewsOf(v1_0)
                        com.oupao.wiz.MainActivity.aFrom = v2_0
                        com.oupao.wiz.MainActivity.aTo = v3
                        com.oupao.wiz.MainActivity.aNext = v1_0
                        com.oupao.wiz.MainActivity.logSt("animStart")
                        com.oupao.wiz.MainActivity.aW =
                            com.oupao.wiz.Cfg.ctx!!.resources.displayMetrics.widthPixels.toFloat() * 1.0f
                        com.oupao.wiz.MainActivity.setVs(v3, 0)
                        com.oupao.wiz.MainActivity.setTx(v3, 0f)
                        com.oupao.wiz.MainActivity.setAl(v3, 1.0f)
                        com.oupao.wiz.MainActivity.setTx(v2_0, 0f)
                        com.oupao.wiz.MainActivity.setAl(v2_0, 1.0f)
                        com.oupao.wiz.MainActivity.frontTo(v3)
                        com.oupao.wiz.MainActivity.scrimAt(v2_0)
                        com.oupao.wiz.MainActivity.roundTo(v2_0, true)
                        com.oupao.wiz.MainActivity.aOn = true
                        val v0_3 = android.os.Handler(android.os.Looper.getMainLooper())
                        val v1_3 = com.oupao.wiz.`MA$BN`()
                        v0_3.postDelayed(v1_3, 900)
                        com.oupao.wiz.MainActivity.aPend = v1_3
                    }
                    return
                } else {
                    return
                }
            } catch (__e_v0: Throwable) {
                return
            }
        }

        @JvmStatic fun animTo(p8: Array<android.view.View?>, p9: Float, p10: Float, p11: Float) {
            val v0 = p8.size
            var v1 = 0
            while (v1 < v0) {
                val v2 = p8[v1]
                if (v2 != null) {
                    val v4_6 = v2.animate().translationX(p9).alpha(p10).scaleX(p11).scaleY(p11)
                        .setDuration(400)
                        .setInterpolator(android.view.animation.PathInterpolator(0.4f, 0f, 0.2f, 1.0f))
                    v4_6.withEndAction(com.oupao.wiz.`MA$BN`())
                    v4_6.start()
                }
                v1++
            }
            return
        }

        @JvmStatic fun applySugPage() {
            // page 6 = 「消息气泡 / 屏蔽悬浮通知」子页：sugFrom 0=消息气泡，1=屏蔽悬浮通知
            try {
                // sugFrom: 0=消息气泡 1=屏蔽悬浮通知 3=信息气泡（2 被别的页面占用）
                val vF = com.oupao.wiz.MainActivity.sugFrom
                val v1_1: String = if (vF == 0) com.oupao.wiz.Cfg.K_BUBBLE_APPS
                    else if (vF == 1) com.oupao.wiz.Cfg.K_NOHU_APPS
                    else com.oupao.wiz.Cfg.K_SUG_INFO_APPS
                val v2_1: String = if (vF == 0) "\u6d88\u606f\u6c14\u6ce1"
                    else if (vF == 1) "\u5c4f\u853d\u60ac\u6d6e\u901a\u77e5"
                    else "\u4fe1\u606f\u6c14\u6ce1"
                val v3_1 = com.oupao.wiz.MainActivity.pgSugTitle
                if (v3_1 != null) {
                    v3_1.text = v2_1
                }
                // 开关留在「消息提醒」页，子页只放「生效应用」名单（用户要求）
                val v5_1 = com.oupao.wiz.MainActivity.inst
                val v4_1 = com.oupao.wiz.MainActivity.sugAppCard
                if (v4_1 != null && v5_1 != null) {
                    com.oupao.wiz.AppPick.buildList(
                        v5_1, v4_1, v1_1,
                        com.oupao.wiz.MainActivity.sugSearch, null
                    )
                }
            } catch (__e_v0: Throwable) {
                return
            }
            return
        }

        @JvmStatic fun backAnim() {
            // 弹窗打开期间（以及刚关闭的手势尾巴）不允许走旧的整页返回
            try {
                if (com.oupao.wiz.CouiShell.popupBlocksPageBack()) {
                    return
                }
            } catch (ignore: Throwable) {
            }
            try {
                if (!com.oupao.wiz.MainActivity.posOn()) {
                    if (com.oupao.wiz.MainActivity.cur != com.oupao.wiz.MainActivity.aNext) {
                        com.oupao.wiz.MainActivity.navEnd()
                    }
                    com.oupao.wiz.MainActivity.logSt("backAnim")
                    val v1_0 = com.oupao.wiz.MainActivity.backTarget(com.oupao.wiz.MainActivity.aNext)
                    if (v1_0 < 0) {
                        com.oupao.wiz.SLog.i("finish")
                        val v0_1 = com.oupao.wiz.MainActivity.inst
                        if (v0_1 == null) {
                            com.oupao.wiz.SLog.i("finish-skip inst=null")
                        } else {
                            v0_1.finish()
                            com.oupao.wiz.SLog.i("finish-called")
                        }
                    } else {
                        com.oupao.wiz.MainActivity.backTo(v1_0)
                    }
                    return
                } else {
                    com.oupao.wiz.MainActivity.closePosEditor()
                    return
                }
            } catch (__e_v0: Throwable) {
                return
            }
        }

        @JvmStatic fun backTarget(p2: Int): Int {
            // 页面编号已前移（原 11/12/13 -> 10/11/12，原第 10 页删除）
            // 返回 <0 表示"退出到桌面"；根页面必须先判定
            if (p2 == 14 || p2 == 0 || p2 == 5) return -1
            if (p2 == 15) return 1          // 轻量打开二级页 → 回 Flyme式UI 页
            if (p2 == 3) return 2
            if (p2 == 7) return 2
            if (p2 == 6) return 12              // 菜单页（原 13）
            if (p2 == 9) {
                return 8
            }
            if (com.oupao.wiz.MainActivity.cur == 8) return 14
            // The COUI host's three roots exit on back; subpages still return to 14.
            if (p2 == 1 || p2 == 2 || p2 == 4) return 14
            if (p2 == 8) return 14
            if (p2 == 10 || p2 == 11 || p2 == 12 || p2 == 13) return 14
            // 主页(0) 以及其它未知页：退出到桌面
            return -1
        }

        @JvmStatic fun backTo(p1: Int) {
            com.oupao.wiz.MainActivity.slide(p1, false)
            return
        }

        @JvmStatic fun buildAicMsgCard(p9: android.content.Context) {
            try {
                val v8 = com.oupao.wiz.Ui.card(p9)
                com.oupao.wiz.MainActivity.sAic = v8
                val v0_10 = com.oupao.wiz.Ui.t(p9, "Aicy\u5efa\u8bae", 18.0f, com.oupao.wiz.Ui.textMain(), true)
                val v7_0 = android.widget.LinearLayout(p9)
                v7_0.orientation = 0
                v7_0.gravity = 16
                v7_0.setPadding(
                    com.oupao.wiz.Ui.dp(p9, 20), com.oupao.wiz.Ui.dp(p9, 13),
                    com.oupao.wiz.Ui.dp(p9, 20), com.oupao.wiz.Ui.dp(p9, 13)
                )
                v0_10.layoutParams = android.widget.LinearLayout.LayoutParams(0, -2, 1.0f)
                v7_0.addView(v0_10)
                v7_0.addView(com.oupao.wiz.Ui.t(p9, "\u203a", 28.0f, com.oupao.wiz.Ui.textSub(), true))
                com.oupao.wiz.Ui.ripple(v7_0)
                v7_0.setOnClickListener(com.oupao.wiz.`MainActivity$C4`())
                v8.addView(v7_0)
                val v0_6 = com.oupao.wiz.Ui.t(p9, "\u6d88\u606f\u63d0\u9192", 18.0f, com.oupao.wiz.Ui.textMain(), true)
                val v7_2 = android.widget.LinearLayout(p9)
                v7_2.orientation = 0
                v7_2.gravity = 16
                v7_2.setPadding(
                    com.oupao.wiz.Ui.dp(p9, 20), com.oupao.wiz.Ui.dp(p9, 13),
                    com.oupao.wiz.Ui.dp(p9, 20), com.oupao.wiz.Ui.dp(p9, 13)
                )
                v0_6.layoutParams = android.widget.LinearLayout.LayoutParams(0, -2, 1.0f)
                v7_2.addView(v0_6)
                v7_2.addView(com.oupao.wiz.Ui.t(p9, "\u203a", 28.0f, com.oupao.wiz.Ui.textSub(), true))
                com.oupao.wiz.Ui.ripple(v7_2)
                com.oupao.wiz.Ui.navRow2(v7_2, 2)
                v8.addView(v7_2)
                return
            } catch (__e_v0: Throwable) {
                return
            }
        }

        @JvmStatic fun buildDiagCard(p5: android.content.Context, p6: android.widget.LinearLayout) {
            val v0 = com.oupao.wiz.Ui.card(p5)
            p6.addView(v0)
            v0.addView(
                com.oupao.wiz.MainActivity.mkPick(
                    p5, "\u8bca\u65ad", "\u8fd0\u884c\u72b6\u6001 / \u65e5\u5fd7 / \u81ea\u68c0", "",
                    com.oupao.wiz.`MainActivity$C6`()
                )
            )
            // 隐藏桌面图标：独立卡片
            val vHide = com.oupao.wiz.Ui.card(p5)
            p6.addView(vHide)
            com.oupao.wiz.Ui.row(
                vHide, "oupao_hide_icon",
                "\u9690\u85cf\u684c\u9762\u56fe\u6807|\u684c\u9762\u4e0d\u518d\u663e\u793a\u672c\u6a21\u5757\u56fe\u6807\uff0cLSPosed \u91cc\u7684\u300c\u6253\u5f00\u300d\u7167\u5e38\u53ef\u7528"
            )
            return
        }

        @JvmStatic fun buildLog() {
            val v0 = com.oupao.wiz.MainActivity.logCard
            if (v0 != null) {
                v0.removeAllViews()
                val v1 = v0.context
                if (v1 != null) {
                    var v4 = 1
                    if (com.oupao.wiz.Cfg.getInt("oupao_dbg", 0) != 1) {
                        if (com.oupao.wiz.Cfg.getInt("oupao_log_quiet", 0) == 1) {
                            v4 = 2
                        }
                    } else {
                        v4 = 0
                    }
                    var v7_0 = ""
                    if (v4 == 0) {
                        v7_0 = "\u2713"
                    }
                    v0.addView(
                        com.oupao.wiz.MainActivity.mkPick(
                            v1, "\u65e5\u5fd7\uff1a\u8be6\u7ec6",
                            "\u8bb0\u5f55\u5168\u90e8\u8fc7\u7a0b\u65e5\u5fd7\uff08\u8c03\u8bd5\u7528\uff09",
                            v7_0, com.oupao.wiz.`MA$LG`(0)
                        )
                    )
                    var v7_1 = ""
                    if (v4 == 1) {
                        v7_1 = "\u2713"
                    }
                    v0.addView(
                        com.oupao.wiz.MainActivity.mkPick(
                            v1, "\u65e5\u5fd7\uff1a\u5e38\u89c4",
                            "\u9ed8\u8ba4\uff0c\u8bb0\u5e38\u89c4\u4fe1\u606f",
                            v7_1, com.oupao.wiz.`MA$LG`(1)
                        )
                    )
                    var v7_2 = ""
                    if (v4 == 2) {
                        v7_2 = "\u2713"
                    }
                    v0.addView(
                        com.oupao.wiz.MainActivity.mkPick(
                            v1, "\u65e5\u5fd7\uff1a\u5173\u95ed",
                            "\u4e0d\u8bb0\u5f55\u4efb\u4f55\u65e5\u5fd7",
                            v7_2, com.oupao.wiz.`MA$LG`(2)
                        )
                    )
                }
            }
            return
        }

        @JvmStatic fun buildMusic() {
            var v0: android.widget.LinearLayout? = null
            try {
                v0 = com.oupao.wiz.MainActivity.sQ
            } catch (__e_v0: Throwable) {
                return
            }
            if (v0 != null) {
                v0.removeAllViews()
                v0.background = null
                v0.showDividers = 0
                val v10_10 = v0.layoutParams as android.view.ViewGroup.MarginLayoutParams
                v10_10.setMargins(0, v10_10.topMargin, 0, 0)
                v0.layoutParams = v10_10
                val v1 = v0.context
                val v5 = com.oupao.wiz.Ui.card(v1)
                val v9_1 = v5.layoutParams as android.view.ViewGroup.MarginLayoutParams
                v9_1.setMargins(
                    com.oupao.wiz.Ui.dp(v1, 18), 0, com.oupao.wiz.Ui.dp(v1, 18), 0
                )
                v5.layoutParams = v9_1
                val v9_2 = com.oupao.wiz.Ui.card(v1)
                val v10_3 = com.oupao.wiz.MainActivity.mkMusRow(
                    v1, "\u81ea\u5b9a\u4e49\u5305\u540d",
                    "\u9009\u62e9\u5e94\u7528\u6dfb\u52a0 \u00b7 \u957f\u6309\u6b64\u884c\u6062\u590d\u5185\u7f6e\u5e94\u7528",
                    false
                )
                // 原实现传 null；用 Class.cast(null) 保留 null 语义且通过 Kotlin 非空检查
                v10_3.setOnClickListener(com.oupao.wiz.`MA$MC`(android.app.Dialog::class.java.cast(null)))
                v10_3.setOnLongClickListener(com.oupao.wiz.`MA$MR`(android.app.Dialog::class.java.cast(null)))
                v9_2.addView(v10_3)
                v0.addView(v9_2)
                val v2 = com.oupao.wiz.MainActivity.scanMusic()
                val v3 = com.oupao.wiz.Cfg.getStr("oupao_music_pkg", "")
                var v4: String? = com.oupao.wiz.Cfg.getStr("oupao_music_custom", "")
                if (v4 == null) {
                    v4 = ""
                }
                val v6 = com.oupao.wiz.Ui.card(v1)
                if (v2 != null) {
                    val v7 = v2.size
                    var v8 = 0
                    while (v8 < v7) {
                        val v9_9 = v2[v8] ?: continue
                        val v10_8 = v9_9.indexOf("|")
                        if (v10_8 > 0) {
                            val v11_7 = v9_9.substring(0, v10_8)
                            val v13 = com.oupao.wiz.MainActivity.mkMusRow(
                                v1, v9_9.substring(v10_8 + 1), v11_7, v11_7 == v3
                            )
                            val v12_4 = v4!!.contains(v11_7)
                            v13.setOnClickListener(com.oupao.wiz.`MA$P`(v11_7))
                            v13.setOnLongClickListener(com.oupao.wiz.`MA$MQ`(v11_7))
                            if (!v12_4) {
                                v5.addView(v13)
                            } else {
                                v6.addView(v13)
                            }
                        }
                        v8++
                    }
                }
                if (v5.childCount > 0) {
                    v0.addView(v5, 0)
                }
                if (v6.childCount > 0) {
                    v0.addView(v6)
                }
            }
            return
        }

        @JvmStatic fun closePosEditor() {
            try {
                // 退出编辑器后放开方向锁，可能马上再 recreate 一次
                if (com.oupao.wiz.MainActivity.posEditWanted) {
                    com.oupao.wiz.MainActivity.retPage = com.oupao.wiz.MainActivity.cur
                }
            } catch (ignore: Throwable) {
            }
            try {
                unregPosBack(null)
            } catch (ignore: Throwable) {
            }
            com.oupao.wiz.MainActivity.detachPosOverlay()
            com.oupao.wiz.MainActivity.posEditWanted = false
            com.oupao.wiz.MainActivity.posPage = -1
            com.oupao.wiz.MainActivity.restoreOrientation()
            return
        }

        @JvmStatic fun regPosBack(a: android.app.Activity?) {
            if (a == null || android.os.Build.VERSION.SDK_INT < 33) return
            try {
                unregPosBack(null)
                val cb = object : android.window.OnBackInvokedCallback {
                    override fun onBackInvoked() {
                        closePosEditor()
                    }
                }
                a.onBackInvokedDispatcher.registerOnBackInvokedCallback(
                    android.window.OnBackInvokedDispatcher.PRIORITY_OVERLAY, cb
                )
                posBackCb = cb
                posBackAct = a
            } catch (ignore: Throwable) {
            }
        }

        @JvmStatic fun unregPosBack(a: android.app.Activity?) {
            try {
                val cb = posBackCb
                // a 为空或与注册者不同时，按注册时记下的 Activity 解绑（编辑器可能在 PageActivity 上）
                val act = a ?: posBackAct
                if (cb != null && act != null &&
                    (a == null || a === posBackAct)
                ) {
                    act.onBackInvokedDispatcher.unregisterOnBackInvokedCallback(
                        cb as android.window.OnBackInvokedCallback
                    )
                }
            } catch (ignore: Throwable) {
            }
            posBackCb = null
            posBackAct = null
        }

        @JvmStatic fun detachPosOverlay() {
            var v0_0: android.widget.FrameLayout? = null
            try {
                v0_0 = com.oupao.wiz.MainActivity.posOverlay
            } catch (__e_v0: Throwable) {
                return
            }
            if (v0_0 != null) {
                // 可能在 pageBox，也可能在 PageActivity 的 decorView：按实际父容器移除
                val v1 = v0_0.parent
                if (v1 is android.view.ViewGroup) {
                    v1.removeView(v0_0)
                }
            }
            com.oupao.wiz.MainActivity.posOverlay = null
            com.oupao.wiz.MainActivity.posHost = null
            com.oupao.wiz.MainActivity.posBubble = null
            try {
                unregPosBack(null)
            } catch (ignore: Throwable) {
            }
            return
        }

        /** 编辑器里切方向：强制把界面转到另一个方向 */
        @JvmStatic fun switchPosDir() {
            try {
                // 子页里编辑时转的是 PageActivity，不是后台上存在的 MainActivity
                val a = com.oupao.wiz.PageActivity.top ?: com.oupao.wiz.MainActivity.inst
                if (a == null) {
                    return
                }
                val land = com.oupao.wiz.BubPos.land(a)
                com.oupao.wiz.MainActivity.posEditWanted = true
                // 1 = SCREEN_ORIENTATION_PORTRAIT, 0 = SCREEN_ORIENTATION_LANDSCAPE
                com.oupao.wiz.MainActivity.posReqOrientation = if (land) 1 else 0
                com.oupao.wiz.SLog.i("Pos: switch dir -> " + if (land) "portrait" else "landscape")
                a.requestedOrientation = com.oupao.wiz.MainActivity.posReqOrientation
            } catch (__e_v0: Throwable) {
                return
            }
            return
        }

        /** 退出编辑器时放开方向锁，恢复系统/用户的旋转策略 */
        @JvmStatic fun restoreOrientation() {
            try {
                if (com.oupao.wiz.MainActivity.posReqOrientation != -1) {
                    com.oupao.wiz.MainActivity.posReqOrientation = -1
                    val a = com.oupao.wiz.PageActivity.top ?: com.oupao.wiz.MainActivity.inst
                    if (a != null) {
                        a.requestedOrientation = -1   // SCREEN_ORIENTATION_UNSPECIFIED
                    }
                }
            } catch (__e_v0: Throwable) {
                return
            }
            return
        }

        @JvmStatic fun dlog(p4: String) {
            var v0_0: android.content.Context? = null
            try {
                v0_0 = com.oupao.wiz.Cfg.ctx
            } catch (__e_v3: Throwable) {
                return
            }
            if (v0_0 != null) {
                val v0_2 = v0_0.getExternalFilesDir(null)
                if (v0_2 != null) {
                    try {
                        val v0_1 = java.io.FileWriter(java.io.File(v0_2, "desk.log"), true)
                        v0_1.write(p4)
                        v0_1.write("\n")
                        v0_1.close()
                    } catch (__e_io: Throwable) {
                    }
                }
            }
            return
        }

        @JvmStatic fun fadeTo(p6: Array<android.view.View?>, p7: Float, p8: Float) {
            val v0 = p6.size
            var v1 = 0
            while (v1 < v0) {
                val v2 = p6[v1]
                if (v2 != null) {
                    v2.animate().translationX(p7).alpha(p8).setDuration(400).start()
                }
                v1++
            }
            return
        }

        @JvmStatic fun finishNow() {
            var v0_1: MainActivity? = null
            try {
                v0_1 = com.oupao.wiz.MainActivity.inst
            } catch (__e_v1: Throwable) {
                return
            }
            if (v0_1 != null) {
                v0_1.finishAndRemoveTask()
            }
            return
        }

        /** 根页面返回：明确回桌面，不依赖系统默认的“上一个任务”。 */
        @JvmStatic fun exitToHome() {
            var v0_1: MainActivity? = null
            try {
                v0_1 = com.oupao.wiz.MainActivity.inst
            } catch (__e_v1: Throwable) {
                return
            }
            if (v0_1 == null) {
                return
            }
            try {
                val home = android.content.Intent(android.content.Intent.ACTION_MAIN)
                home.addCategory(android.content.Intent.CATEGORY_HOME)
                home.flags = android.content.Intent.FLAG_ACTIVITY_NEW_TASK
                v0_1.startActivity(home)
            } catch (ignore: Throwable) {
            }
            try {
                v0_1.finishAndRemoveTask()
            } catch (ignore: Throwable) {
            }
            return
        }

        @JvmStatic fun frontTo(p3: Array<android.view.View?>) {
            var v0 = 0
            var v1 = 0
            try {
                v0 = p3.size
                v1 = 0
            } catch (__e_v0: Throwable) {
                return
            }
            while (v1 < v0) {
                val v2 = p3[v1]
                if (v2 != null) {
                    v2.bringToFront()
                }
                v1++
            }
            return
        }

        @JvmStatic fun initBgs() {
            try {
                val v0_1 = arrayOfNulls<android.view.View>(14)
                v0_1[0] = com.oupao.wiz.MainActivity.bg0
                v0_1[1] = com.oupao.wiz.MainActivity.bg1
                v0_1[2] = com.oupao.wiz.MainActivity.bg2
                v0_1[3] = com.oupao.wiz.MainActivity.bg3
                v0_1[4] = com.oupao.wiz.MainActivity.bg4
                v0_1[5] = com.oupao.wiz.MainActivity.bg5
                v0_1[6] = com.oupao.wiz.MainActivity.bg6
                v0_1[7] = com.oupao.wiz.MainActivity.bg7
                v0_1[8] = com.oupao.wiz.MainActivity.bg8
                v0_1[9] = com.oupao.wiz.MainActivity.bg9
                // 原第 10 页（pgApps）已删除：bg10 不再对应任何页，bg11..bg13 前移一位
                v0_1[10] = com.oupao.wiz.MainActivity.bg11
                v0_1[11] = com.oupao.wiz.MainActivity.bg12
                v0_1[12] = com.oupao.wiz.MainActivity.bg13
                v0_1[13] = null
                com.oupao.wiz.MainActivity.bgList = v0_1
                return
            } catch (__e_v0: Throwable) {
                return
            }
        }

        @JvmStatic fun initPages() {
            try {
                val v0_1 = arrayOfNulls<android.view.View>(14)
                v0_1[0] = com.oupao.wiz.MainActivity.pg0
                v0_1[1] = null // Compose-owned page (1 · Flyme 小窗)
                v0_1[2] = null // Compose-owned page (2 · Aicy 建议)
                v0_1[3] = com.oupao.wiz.MainActivity.pg3 // legacy page 3 (选择音乐 App)
                v0_1[4] = null // Compose-owned page (CouiShell/Pages.kt)
                v0_1[5] = com.oupao.wiz.MainActivity.pageLog
                v0_1[6] = com.oupao.wiz.MainActivity.pageSug
                v0_1[7] = com.oupao.wiz.MainActivity.pg7
                v0_1[8] = null // Compose-owned page (CouiShell/Pages.kt)
                v0_1[9] = com.oupao.wiz.MainActivity.pgPins
                v0_1[10] = null // Compose-owned page (CouiShell/Pages.kt)
                v0_1[11] = null // Compose-owned page (CouiShell/Pages.kt)
                v0_1[12] = null // Compose-owned page (CouiShell/Pages.kt)
                v0_1[13] = null // Compose-owned page (CouiShell/Pages.kt)
                com.oupao.wiz.MainActivity.pgList = v0_1
                return
            } catch (__e_v0: Throwable) {
                return
            }
        }

        @JvmStatic fun killPend() {
            val v0 = com.oupao.wiz.MainActivity.aPend
            if (v0 != null) {
                com.oupao.wiz.MainActivity.aPend = null
                android.os.Handler(android.os.Looper.getMainLooper()).removeCallbacks(v0)
            }
            return
        }

        @JvmStatic fun logSt(p3: String) {
            val v1_2: Int
            val v0_1 = StringBuilder()
            v0_1.append(p3)
            v0_1.append(" cur=")
            v0_1.append(com.oupao.wiz.MainActivity.cur)
            v0_1.append(" next=")
            v0_1.append(com.oupao.wiz.MainActivity.aNext)
            v0_1.append(" pend=")
            v1_2 = if (com.oupao.wiz.MainActivity.aPend == null) 0 else 1
            v0_1.append(v1_2)
            com.oupao.wiz.SLog.i(v0_1.toString())
            return
        }

        @JvmStatic fun mkArrow(p5: android.content.Context): android.widget.TextView {
            val v0_1 = com.oupao.wiz.Ui.t(p5, "\u2190", 20.0f, com.oupao.wiz.Ui.textMain(), false)
            com.oupao.wiz.Ui.pad(v0_1, 18, 0, 0, 0)
            v0_1.setOnClickListener(com.oupao.wiz.`MainActivity$C5`())
            return v0_1
        }

        @JvmStatic fun mkMaster(p7: android.content.Context, p8: String, p9: String): android.widget.LinearLayout {
            var v3_6 = 0
            val v0 = com.oupao.wiz.Ui.card(p7)
            val v1_1 = android.widget.LinearLayout(p7)
            v1_1.orientation = 0
            v1_1.gravity = 16
            v1_1.setPadding(
                com.oupao.wiz.Ui.dp(p7, 20), com.oupao.wiz.Ui.dp(p7, 14),
                com.oupao.wiz.Ui.dp(p7, 20), com.oupao.wiz.Ui.dp(p7, 14)
            )
            val v2_2 = com.oupao.wiz.Ui.t(p7, p9, 17.0f, com.oupao.wiz.Ui.textMain(), true)
            v2_2.layoutParams = android.widget.LinearLayout.LayoutParams(0, -2, 1.0f)
            v1_1.addView(v2_2)
            val v2_4 = android.widget.Switch(p7)
            v3_6 = if (com.oupao.wiz.Cfg.masterChecked(p8) != true) 0 else 1
            v2_4.isChecked = v3_6 != 0
            // 原实现传入 (MainActivity) p7；在 Kotlin 里强转保留同一语义
            v2_4.setOnCheckedChangeListener(
                com.oupao.wiz.`MainActivity$C1`(p7 as com.oupao.wiz.MainActivity, p8)
            )
            v2_4.thumbTintList = com.oupao.wiz.Ui.csl(-13335809, -1)
            v2_4.trackTintList = com.oupao.wiz.Ui.csl(1026851583, -1447445)
            val v3_14 = android.widget.LinearLayout.LayoutParams(-2, -2)
            v3_14.setMargins(com.oupao.wiz.Ui.dp(p7, 12), 0, 0, 0)
            v2_4.layoutParams = v3_14
            v1_1.addView(v2_4)
            v1_1.setOnClickListener(com.oupao.wiz.`Ui$C1`(v2_4))
            v0.addView(v1_1)
            return v0
        }

        @JvmStatic fun mkMusRow(
            p9: android.content.Context, p10: String, p11: String, p12: Boolean
        ): android.widget.LinearLayout {
            val v5_0: Int
            val v0_1 = android.widget.LinearLayout(p9)
            v0_1.orientation = 0
            v0_1.gravity = 16
            v0_1.setPadding(
                com.oupao.wiz.Ui.dp(p9, 20), com.oupao.wiz.Ui.dp(p9, 14),
                com.oupao.wiz.Ui.dp(p9, 20), com.oupao.wiz.Ui.dp(p9, 14)
            )
            com.oupao.wiz.Ui.ripple(v0_1)
            val v3_1 = android.widget.LinearLayout(p9)
            v3_1.orientation = 1
            v5_0 = if (!p12) com.oupao.wiz.Ui.textMain() else -13335809
            v3_1.addView(com.oupao.wiz.Ui.t(p9, p10, 16.0f, v5_0, false))
            val v4_4 = com.oupao.wiz.Ui.t(p9, p11, 13.0f, com.oupao.wiz.Ui.textSub(), false)
            val v5_3 = android.widget.LinearLayout.LayoutParams(-2, -2)
            v5_3.setMargins(0, com.oupao.wiz.Ui.dp(p9, 3), 0, 0)
            v4_4.layoutParams = v5_3
            v3_1.addView(v4_4)
            v3_1.layoutParams = android.widget.LinearLayout.LayoutParams(0, -2, 1.0f)
            v0_1.addView(v3_1)
            if (p12) {
                val v4_8 = com.oupao.wiz.Ui.t(p9, "\u2713", 18.0f, -13335809, false)
                com.oupao.wiz.Ui.pad(v4_8, 18, 0, 0, 0)
                v0_1.addView(v4_8)
            }
            return v0_1
        }

        @JvmStatic fun mkPick(
            p9: android.content.Context, p10: String, p11: String, p12: String,
            p13: android.view.View.OnClickListener
        ): android.widget.LinearLayout {
            val v0_1 = android.widget.LinearLayout(p9)
            v0_1.orientation = 0
            v0_1.gravity = 16
            v0_1.setPadding(
                com.oupao.wiz.Ui.dp(p9, 20), com.oupao.wiz.Ui.dp(p9, 14),
                com.oupao.wiz.Ui.dp(p9, 20), com.oupao.wiz.Ui.dp(p9, 14)
            )
            val v3_1 = android.widget.LinearLayout(p9)
            v3_1.orientation = 1
            v3_1.layoutParams = android.widget.LinearLayout.LayoutParams(0, -2, 1.0f)
            v3_1.addView(com.oupao.wiz.Ui.t(p9, p10, 16.0f, com.oupao.wiz.Ui.textMain(), false))
            val v4_6 = com.oupao.wiz.Ui.t(p9, p11, 13.0f, com.oupao.wiz.Ui.textSub(), false)
            val v5_4 = android.widget.LinearLayout.LayoutParams(-2, -2)
            v5_4.setMargins(0, com.oupao.wiz.Ui.dp(p9, 3), 0, 0)
            v4_6.layoutParams = v5_4
            v3_1.addView(v4_6)
            v0_1.addView(v3_1)
            if (p12.isNotEmpty()) {
                val v4_9 = com.oupao.wiz.Ui.t(p9, p12, 18.0f, -13335809, false)
                com.oupao.wiz.Ui.pad(v4_9, 18, 0, 0, 0)
                v0_1.addView(v4_9)
            }
            com.oupao.wiz.Ui.ripple(v0_1)
            v0_1.setOnClickListener(p13)
            return v0_1
        }

        @JvmStatic fun mkPosBtn(p5: android.content.Context, p6: String, p7: Int): android.widget.TextView {
            val v0_1 = com.oupao.wiz.Ui.t(p5, p6, 15.0f, -1, false)
            v0_1.gravity = 17
            com.oupao.wiz.Ui.pad(v0_1, 20, 10, 20, 10)
            val bg = if (p7 == 1) 0xFF3482FF.toInt() else 0x33FFFFFF
            v0_1.background = com.oupao.wiz.Ui.bg(bg, com.oupao.wiz.Ui.dp(p5, 22).toFloat())
            v0_1.elevation = com.oupao.wiz.Ui.dp(p5, 4).toFloat()
            v0_1.setOnClickListener(com.oupao.wiz.`MA$PB`(p7))
            return v0_1
        }

        @JvmStatic fun movePage(p7: android.view.ViewGroup, p8: android.view.View) {
            if (p7 != null && p8 != null) {
                var v0 = 0
                var v1 = 0
                var v2 = 0
                var v3 = 0
                val v4_4 = p8.layoutParams
                if (v4_4 is android.view.ViewGroup.MarginLayoutParams) {
                    val v4_0 = v4_4
                    v0 = v4_0.leftMargin
                    v1 = v4_0.topMargin
                    v2 = v4_0.rightMargin
                    v3 = v4_0.bottomMargin
                }
                val v4_1 = p8.parent
                if (v4_1 != null) {
                    (v4_1 as android.view.ViewGroup).removeView(p8)
                }
                if (p7 !is android.widget.FrameLayout) {
                    val v6_2 = android.widget.LinearLayout.LayoutParams(-1, -2)
                    v6_2.setMargins(v0, v1, v2, v3)
                    p7.addView(p8, v6_2)
                } else {
                    val v6_4 = android.widget.FrameLayout.LayoutParams(-1, -2)
                    v6_4.setMargins(v0, v1, v2, v3)
                    p7.addView(p8, v6_4)
                }
            }
            return
        }

        /** 1820fix: 切页/返回时把所有页面背景层重置为 pageBg。 */
        private fun resetPageBgs() {
            try {
                if (com.oupao.wiz.MainActivity.pageBox != null) {
                    com.oupao.wiz.MainActivity.pageBox!!.setBackgroundColor(com.oupao.wiz.Ui.pageBg())
                }
                if (com.oupao.wiz.MainActivity.bg0 != null) {
                    com.oupao.wiz.MainActivity.bg0!!.setBackgroundColor(com.oupao.wiz.Ui.pageBg())
                }
                if (com.oupao.wiz.MainActivity.bg1 != null) {
                    com.oupao.wiz.MainActivity.bg1!!.setBackgroundColor(com.oupao.wiz.Ui.pageBg())
                }
                if (com.oupao.wiz.MainActivity.bg2 != null) {
                    com.oupao.wiz.MainActivity.bg2!!.setBackgroundColor(com.oupao.wiz.Ui.pageBg())
                }
                if (com.oupao.wiz.MainActivity.bg3 != null) {
                    com.oupao.wiz.MainActivity.bg3!!.setBackgroundColor(com.oupao.wiz.Ui.pageBg())
                }
                if (com.oupao.wiz.MainActivity.bg4 != null) {
                    com.oupao.wiz.MainActivity.bg4!!.setBackgroundColor(com.oupao.wiz.Ui.pageBg())
                }
                if (com.oupao.wiz.MainActivity.bg5 != null) {
                    com.oupao.wiz.MainActivity.bg5!!.setBackgroundColor(com.oupao.wiz.Ui.pageBg())
                }
                if (com.oupao.wiz.MainActivity.bg6 != null) {
                    com.oupao.wiz.MainActivity.bg6!!.setBackgroundColor(com.oupao.wiz.Ui.pageBg())
                }
                if (com.oupao.wiz.MainActivity.bg7 != null) {
                    com.oupao.wiz.MainActivity.bg7!!.setBackgroundColor(com.oupao.wiz.Ui.pageBg())
                }
                if (com.oupao.wiz.MainActivity.bg8 != null) {
                    com.oupao.wiz.MainActivity.bg8!!.setBackgroundColor(com.oupao.wiz.Ui.pageBg())
                }
                if (com.oupao.wiz.MainActivity.bg9 != null) {
                    com.oupao.wiz.MainActivity.bg9!!.setBackgroundColor(com.oupao.wiz.Ui.pageBg())
                }
                if (com.oupao.wiz.MainActivity.bg10 != null) {
                    com.oupao.wiz.MainActivity.bg10!!.setBackgroundColor(com.oupao.wiz.Ui.pageBg())
                }
                if (com.oupao.wiz.MainActivity.bg11 != null) {
                    com.oupao.wiz.MainActivity.bg11!!.setBackgroundColor(com.oupao.wiz.Ui.pageBg())
                }
                if (com.oupao.wiz.MainActivity.bg12 != null) {
                    com.oupao.wiz.MainActivity.bg12!!.setBackgroundColor(com.oupao.wiz.Ui.pageBg())
                }
                if (com.oupao.wiz.MainActivity.bg13 != null) {
                    com.oupao.wiz.MainActivity.bg13!!.setBackgroundColor(com.oupao.wiz.Ui.pageBg())
                }
            } catch (ignore: Throwable) {
            }
        }

        @JvmStatic fun navEnd() {
            // 1820fix: 切页/返回时把所有页面背景层重置为 pageBg
            try {
                com.oupao.wiz.MainActivity.resetPageBgs()
            } catch (ignore: Throwable) {
            }
            try {
                if (com.oupao.wiz.MainActivity.sSv != null) {
                    com.oupao.wiz.MainActivity.saveScroll(com.oupao.wiz.MainActivity.cur)
                }
            } catch (__e_v0: Throwable) {
                return
            }
            com.oupao.wiz.MainActivity.logSt("navEnd")
            if (com.oupao.wiz.MainActivity.aPend != null) {
                com.oupao.wiz.MainActivity.aPend = null
                com.oupao.wiz.MainActivity.show(com.oupao.wiz.MainActivity.aNext)
                com.oupao.wiz.MainActivity.settleTf(com.oupao.wiz.MainActivity.aFrom)
                com.oupao.wiz.MainActivity.settleTf(com.oupao.wiz.MainActivity.aTo)
            }
            return
        }

        @JvmStatic fun navTo(p1: Int) {
            // 1820fix: 切页/返回时把所有页面背景层重置为 pageBg
            try {
                com.oupao.wiz.MainActivity.resetPageBgs()
            } catch (ignore: Throwable) {
            }
            // Compose-owned pages have no legacy View array, so slide() would no-op
            if (com.oupao.wiz.CouiShell.isSubPage(p1)) {
                com.oupao.wiz.CouiShell.openSubPage(p1)
                return
            }
            if (com.oupao.wiz.CouiShell.ownsPage(p1)) {
                com.oupao.wiz.MainActivity.show(p1)
                return
            }
            com.oupao.wiz.MainActivity.slide(p1, true)
            return
        }

        @JvmStatic fun navToSug(p3: Int) {
            // 1820fix: 切页/返回时把所有页面背景层重置为 pageBg
            try {
                com.oupao.wiz.MainActivity.resetPageBgs()
            } catch (ignore: Throwable) {
            }
            try {
                com.oupao.wiz.MainActivity.sugFrom = p3
            } catch (__e_v0: Throwable) {
                return
            }
            if (p3 != 2) {
                com.oupao.wiz.MainActivity.navTo(6)
                com.oupao.wiz.MainActivity.applySugPage()
                return
            } else {
                com.oupao.wiz.MainActivity.navTo(12)
                return
            }
        }

        @JvmStatic fun openPage(): Int {
            val v0_0: Int
            try {
                v0_0 = com.oupao.wiz.MainActivity.navReq
            } catch (__e_v0: Throwable) {
                return 0
            }
            return if (v0_0 < 0) {
                14
            } else {
                v0_0
            }
        }

        @JvmStatic fun openPosEditor() {
            // 4089 起设置子页跑在独立 PageActivity 里，MainActivity.pageBox 在后台不可见；
            // 编辑器必须挂到当前前台 Activity 的根容器，否则点了没反应、要返回一次才露面。
            val top = com.oupao.wiz.PageActivity.top
            val v0: android.view.ViewGroup?
            try {
                v0 = if (top != null) {
                    (top.window?.decorView as? android.view.ViewGroup)
                        ?: com.oupao.wiz.MainActivity.pageBox
                } else {
                    com.oupao.wiz.MainActivity.pageBox
                }
            } catch (__e_v0: Throwable) {
                return
            }
            if (v0 != null) {
                com.oupao.wiz.MainActivity.detachPosOverlay()
                com.oupao.wiz.MainActivity.posEditWanted = true
                com.oupao.wiz.MainActivity.posPage = com.oupao.wiz.MainActivity.cur
                com.oupao.wiz.MainActivity.posHost = v0
                com.oupao.wiz.SLog.i("Pos: open editor pageBoxH=" + v0.height + " top=" + (top != null))
                val v1 = v0.context
                val v2_1 = android.widget.FrameLayout(v1)
                // 与模块界面一致的柔和暗色遮罩
                v2_1.setBackgroundColor(0xFF14151A.toInt())
                v2_1.isClickable = true
                v0.addView(v2_1, android.widget.FrameLayout.LayoutParams(-1, -1))
                com.oupao.wiz.MainActivity.posOverlay = v2_1
                try {
                    com.oupao.wiz.MainActivity.regPosBack(top ?: com.oupao.wiz.MainActivity.inst)
                } catch (ignore: Throwable) {
                }
                val v3_8 = android.widget.TextView(v1)
                val bubbleBg = android.graphics.drawable.GradientDrawable()
                bubbleBg.shape = android.graphics.drawable.GradientDrawable.OVAL
                bubbleBg.setColor(0xFFF2F6FF.toInt())
                bubbleBg.setStroke(com.oupao.wiz.Ui.dp(v1, 2), 0xFF3482FF.toInt())
                v3_8.background = bubbleBg
                v3_8.elevation = com.oupao.wiz.Ui.dp(v1, 10).toFloat()
                v3_8.text = "\u25CF"
                v3_8.setTextColor(0xFF3482FF.toInt())
                v3_8.textSize = 18.0f
                v3_8.gravity = 17
                val v4_10 = intArrayOf(-1, -1)
                com.oupao.wiz.MainActivity.posInit(v4_10)
                val v5_24 = IntArray(2)
                v2_1.getLocationOnScreen(v5_24)
                val v6_9: Int
                val v7_1: Int
                if (v4_10[0] >= 0 && v4_10[1] >= 0) {
                    // 有保存值：存的是屏幕绝对坐标，减掉 overlay 的屏幕原点即得预览边距
                    v6_9 = v4_10[0] - v5_24[0]
                    v7_1 = v4_10[1] - v5_24[1]
                } else {
                    // 没保存过：默认位置必须和气泡默认**完全一致**
                    val sc = com.oupao.wiz.BubPos.screen(v1)
                    v6_9 = com.oupao.wiz.Ui.dp(v1, 12) - v5_24[0]
                    v7_1 = sc[1] - com.oupao.wiz.Ui.dp(v1, 142) - v5_24[1]
                    com.oupao.wiz.SLog.i(
                        "Pos: default screen=" + sc[0] + "x" + sc[1]
                            + " overlayOrg=" + v5_24[0] + "," + v5_24[1]
                            + " boxH=" + v0.height
                    )
                }
                var v6_9m = v6_9
                var v7_1m = v7_1
                if (v6_9m < 0) v6_9m = 0
                if (v7_1m < 0) v7_1m = 0
                com.oupao.wiz.SLog.i(
                    "Pos: editor init " + v6_9m + "," + v7_1m
                        + " saved=" + com.oupao.wiz.BubPos.raw(v1)
                        + " overlayOrg=" + v5_24[0] + "," + v5_24[1]
                        + " boxH=" + v0.height
                )
                val v4_12 = android.widget.FrameLayout.LayoutParams(
                    com.oupao.wiz.Ui.dp(v1, 46), com.oupao.wiz.Ui.dp(v1, 46)
                )
                v4_12.leftMargin = v6_9m
                v4_12.topMargin = v7_1m
                v3_8.setOnTouchListener(com.oupao.wiz.PosDrag())
                v2_1.addView(v3_8, v4_12)
                com.oupao.wiz.MainActivity.posBubble = v3_8
                // 实测预览气泡的屏幕落点
                val pv = v3_8
                pv.postDelayed(
                    object : java.lang.Runnable {
                        override fun run() {
                            try {
                                val p = IntArray(2)
                                pv.getLocationOnScreen(p)
                                com.oupao.wiz.SLog.i("Pos: preview screen=" + p[0] + "," + p[1])
                            } catch (ignore: Throwable) {
                            }
                        }
                    }, 300
                )
                val vTitle = com.oupao.wiz.Ui.t(
                    v1,
                    "\u6c14\u6ce1\u4f4d\u7f6e \u00b7 " + if (com.oupao.wiz.BubPos.land(v1)) "\u6a2a\u5c4f" else "\u7ad6\u5c4f",
                    22.0f, -1, true
                )
                vTitle.gravity = 17
                val vTlp = android.widget.FrameLayout.LayoutParams(-1, -2)
                vTlp.gravity = 49
                vTlp.topMargin = com.oupao.wiz.Ui.dp(v1, 108)
                v2_1.addView(vTitle, vTlp)
                val v3_14 = com.oupao.wiz.MainActivity.mkPosBtn(v1, "\u53d6\u6d88", 3)
                val v4_19 = android.widget.FrameLayout.LayoutParams(-2, -2)
                v4_19.gravity = 51
                v4_19.topMargin = com.oupao.wiz.Ui.dp(v1, 36)
                v4_19.leftMargin = com.oupao.wiz.Ui.dp(v1, 24)
                v2_1.addView(v3_14, v4_19)
                val v3_2 = com.oupao.wiz.MainActivity.mkPosBtn(v1, "\u91cd\u7f6e", 2)
                val v4_2 = android.widget.FrameLayout.LayoutParams(-2, -2)
                v4_2.gravity = 49
                v4_2.topMargin = com.oupao.wiz.Ui.dp(v1, 36)
                com.oupao.wiz.Ui.dp(v1, 24)
                v2_1.addView(v3_2, v4_2)
                val v3_5 = com.oupao.wiz.MainActivity.mkPosBtn(v1, "\u4fdd\u5b58", 1)
                val v4_5 = android.widget.FrameLayout.LayoutParams(-2, -2)
                v4_5.gravity = 53
                v4_5.topMargin = com.oupao.wiz.Ui.dp(v1, 36)
                v4_5.rightMargin = com.oupao.wiz.Ui.dp(v1, 24)
                v2_1.addView(v3_5, v4_5)
                // 方向切换：编辑"另一个方向"的位置
                val curLand = com.oupao.wiz.BubPos.land(v1)
                val v3_dir = com.oupao.wiz.MainActivity.mkPosBtn(
                    v1,
                    if (curLand) "\u5207\u5230\u7ad6\u5c4f\u7f16\u8f91" else "\u5207\u5230\u6a2a\u5c4f\u7f16\u8f91",
                    4
                )
                val v4_dir = android.widget.FrameLayout.LayoutParams(-2, -2)
                v4_dir.gravity = 81
                v4_dir.bottomMargin = com.oupao.wiz.Ui.dp(v1, 36)
                v2_1.addView(v3_dir, v4_dir)
            }
            return
        }

        @JvmStatic fun pageShow(p5: Int) {
            var v0_0: android.view.View? = null
            try {
                v0_0 = com.oupao.wiz.PinUI.railView
            } catch (__e_v0: Throwable) {
                return
            }
            if (v0_0 != null) {
                var v1_2 = 8
                if (p5 == 9) {
                    v1_2 = 0
                }
                v0_0.visibility = v1_2
                val v3_3 = v0_0.parent
                if (v3_3 != null) {
                    (v3_3 as android.view.ViewGroup).bringChildToFront(v0_0)
                }
            }
            val v0_1 = com.oupao.wiz.MainActivity.pgSv
            if (v0_1 != null) {
                val v1_0 = v0_1.size
                var v2_0 = 0
                while (v2_0 < v1_0) {
                    val v3_2 = v0_1[v2_0]
                    if (v3_2 != null) {
                        var v4_1 = 8
                        if (v2_0 == p5) {
                            v4_1 = 0
                        }
                        v3_2.visibility = v4_1
                    }
                    v2_0++
                }
            }
            val v0_2 = com.oupao.wiz.MainActivity.bgList
            if (v0_2 != null) {
                val v1_1 = v0_2.size
                var v2_1 = 0
                while (v2_1 < v1_1) {
                    val v3_1 = v0_2[v2_1]
                    if (v3_1 != null) {
                        var v4_0 = 8
                        if (v2_1 == p5) {
                            v4_0 = 0
                        }
                        v3_1.visibility = v4_0
                    }
                    v2_1++
                }
            }
            return
        }

        @JvmStatic fun polishPage(p5: android.widget.LinearLayout) {
            try {
                if (p5 != null) {
                    com.oupao.wiz.Ui.pad(p5, 0, 10, 0, 24)
                    val v0_2 = p5.getChildAt(1)
                    if (v0_2 != null) {
                        val v1_0 = v0_2.layoutParams
                        if (v1_0 != null) {
                            val vtmp4 = com.oupao.wiz.Ui.dp(p5.context, 24)
                            if (v1_0 is android.widget.LinearLayout.LayoutParams) {
                                val v1_2 = v1_0
                                v1_2.topMargin = vtmp4
                                v0_2.layoutParams = v1_2
                            }
                        }
                    }
                }
            } catch (__e___ex: Throwable) {
                return
            }
            return
        }

        @JvmStatic fun polishPages() {
            var v0: Array<android.view.View?>? = null
            try {
                v0 = com.oupao.wiz.MainActivity.pgList
            } catch (__e_v0: Throwable) {
                return
            }
            if (v0 != null) {
                val v1 = v0.size
                var v2 = 0
                while (v2 < v1) {
                    val v3_0 = v0[v2]
                    if (v3_0 != null) {
                        com.oupao.wiz.MainActivity.polishPage(v3_0 as android.widget.LinearLayout)
                    }
                    v2++
                }
            }
            return
        }

        @JvmStatic fun posInit(p4: IntArray) {
            try {
                // 按当前方向取对应的那份
                val xy = com.oupao.wiz.BubPos.parse(com.oupao.wiz.BubPos.raw(com.oupao.wiz.Cfg.ctx))
                if (xy != null) {
                    p4[0] = xy[0]
                    p4[1] = xy[1]
                }
            } catch (__e_v0: Throwable) {
                return
            }
            return
        }

        @JvmStatic fun posOn(): Boolean {
            var v0_0: android.widget.FrameLayout? = null
            try {
                v0_0 = com.oupao.wiz.MainActivity.posOverlay
            } catch (__e_v0: Throwable) {
                return false
            }
            if (v0_0 != null) {
                val v1 = com.oupao.wiz.MainActivity.pageBox
                if (v1 != null && v0_0.parent === v1) {
                    return true
                }
            }
            return false
        }

        @JvmStatic fun postScroll(p4: Int) {
            var v0: android.widget.ScrollView? = null
            try {
                v0 = com.oupao.wiz.MainActivity.sSv
            } catch (__e___ex: Throwable) {
                return
            }
            if (v0 != null) {
                v0.postDelayed(com.oupao.wiz.`MA$RS`(p4), 1500)
            }
            return
        }

        @JvmStatic fun prepDirs() {
            var v0_2: java.io.File? = null
            try {
                val v0_3 = java.io.File("/data/data/" + BuildConfig.APPLICATION_ID + "/files")
                v0_3.mkdirs()
                val v1_4 = java.io.File("/storage/emulated/0/Android/data/" + BuildConfig.APPLICATION_ID + "/files/cfg")
                v1_4.mkdirs()
                v0_3.setReadable(true, false)
                v0_3.setWritable(true, false)
                v1_4.setReadable(true, false)
                v1_4.setWritable(true, false)
                // 4519：修配置目录/系统侧文件属主。
                //   原来这一步在 /data/system/oupao_ocr.log 的 setWritable 之后，App 进程改不了
                //   那个文件会抛异常 → 直接 return → fixPerms 从来没跑过。
                //   su 可能弹授权/失败，**必须放后台线程**，不能卡住主线程。
                try {
                    Thread({
                        runCatching { com.oupao.wiz.Cfg.fixPerms() }
                    }, "Oupao-FixPerms").also { it.isDaemon = true }.start()
                } catch (ignore: Throwable) {
                }
                v0_2 = java.io.File("/data/system/oupao_ocr.log")
            } catch (__e_v0: Throwable) {
                return
            }
            if (!v0_2!!.exists()) {
                try {
                    v0_2.createNewFile()
                } catch (__e_io: Throwable) {
                }
            }
            v0_2.setReadable(true, false)
            v0_2.setWritable(true, false)
            com.oupao.wiz.Cfg.fixPerms()
            // 3288：App 进程能删自己私有目录里的历史死键文件
            com.oupao.wiz.LegacyPurge.run()
            return
        }

        @JvmStatic fun reMusic() {
            com.oupao.wiz.MainActivity.sMus = null
            com.oupao.wiz.MainActivity.buildMusic()
            return
        }

        @JvmStatic fun regBack(p4: android.app.Activity) {
            var v1_2: Any? = null
            var v0_0 = 0
            try {
                com.oupao.wiz.MainActivity.unregBack(p4)
                v0_0 = com.oupao.wiz.Sys.sdk()
            } catch (__e_v0: Throwable) {
                return
            }
            if (v0_0 >= 34) {
                v1_2 = com.oupao.wiz.`MA$BA`()
                p4.onBackInvokedDispatcher.registerOnBackInvokedCallback(
                    0, v1_2 as android.window.OnBackInvokedCallback
                )
                com.oupao.wiz.MainActivity.backCb = v1_2
            } else {
                if (v0_0 >= 33) {
                    v1_2 = com.oupao.wiz.`MA$B`()
                } else {
                }
            }
            return
        }

        @JvmStatic fun resetPos() {
            var v0_2: android.widget.FrameLayout? = null
            try {
                v0_2 = com.oupao.wiz.MainActivity.pageBox
                val c = if (v0_2 != null) v0_2.context else com.oupao.wiz.Cfg.ctx
                // 只重置"当前方向"那一份，另一个方向保持不动
                val posKey = com.oupao.wiz.BubPos.key(c)
                com.oupao.wiz.Cfg.saveStr(posKey, "-1,-1")
                com.oupao.wiz.SLog.i("Pos: reset[" + posKey + "]")
                com.oupao.wiz.Cfg.push()
                com.oupao.wiz.MainActivity.closePosEditor()
                if (v0_2 != null) {
                    android.widget.Toast.makeText(
                        c!!, com.oupao.wiz.BubPos.label(c) + "\u5df2\u6062\u590d\u9ed8\u8ba4", 0
                    ).show()
                }
            } catch (__e_v0: Throwable) {
                return
            }
            return
        }

        @JvmStatic fun restoreScroll(p3: Int) {
            var v0_0: IntArray? = null
            try {
                v0_0 = com.oupao.wiz.MainActivity.svPos
            } catch (__e___ex: Throwable) {
                return
            }
            if (v0_0 != null && p3 < v0_0.size) {
                val v2 = com.oupao.wiz.MainActivity.sSv
                if (v2 != null) {
                    v2.scrollTo(0, v0_0[p3])
                    v2.scrollY
                }
            }
            return
        }

        @JvmStatic fun roundTo(p4: Array<android.view.View?>, p5: Boolean) {
            val v0 = p4.size
            var v1 = 0
            while (v1 < v0) {
                val v2 = p4[v1]
                if (v2 != null) {
                    if (p5 && com.oupao.wiz.MainActivity.rdDraw != null) {
                        v2.background = com.oupao.wiz.MainActivity.rdDraw
                        v2.clipToOutline = true
                    } else {
                        v2.clipToOutline = false
                        v2.setBackgroundColor(com.oupao.wiz.Ui.pageBg())
                    }
                }
                v1++   // 1820fix: 自增必须在循环尾
            }
            return
        }

        @JvmStatic fun savePos() {
            var v0: android.widget.TextView? = null
            try {
                v0 = com.oupao.wiz.MainActivity.posBubble
            } catch (__e_v0: Throwable) {
                return
            }
            if (v0 != null) {
                val v1_3 = v0.layoutParams
                if (v1_3 is android.widget.FrameLayout.LayoutParams) {
                    val v1_7 = v1_3
                    val v2_5 = v1_7.leftMargin
                    val v3_2 = v1_7.topMargin
                    val v4_0 = IntArray(2)
                    (v0.parent as android.view.View).getLocationOnScreen(v4_0)
                    val v2_0 = v2_5 + v4_0[0]
                    val v3_0 = v3_2 + v4_0[1]
                    val v1_1 = StringBuilder()
                    v1_1.append(v2_0)
                    // 原实现是 StringBuilder->append(C) 追加字符 ','（0x2c=44）
                    v1_1.append(',')
                    v1_1.append(v3_0)
                    // 竖屏/横屏各存一份，只写"当前方向"那个键
                    val posKey = com.oupao.wiz.BubPos.key(v0.context)
                    com.oupao.wiz.Cfg.saveStr(posKey, v1_1.toString())
                    com.oupao.wiz.SLog.i(
                        "Pos: save[" + posKey + "] raw=" + v1_1.toString()
                            + " lm=" + v2_5 + " tm=" + v3_2 + " org=" + v4_0[0] + "," + v4_0[1]
                            + " readback=" + com.oupao.wiz.Cfg.getStrFresh(posKey, "")
                    )
                    com.oupao.wiz.Cfg.push()
                    com.oupao.wiz.SLog.i("Pos: push sent")
                    com.oupao.wiz.MainActivity.closePosEditor()
                    val v1_4 = com.oupao.wiz.MainActivity.pageBox
                    if (v1_4 != null) {
                        android.widget.Toast.makeText(
                            v1_4.context,
                            com.oupao.wiz.BubPos.label(v0.context) + "\u5df2\u4fdd\u5b58", 0
                        ).show()
                    }
                } else {
                    com.oupao.wiz.SLog.i("Pos: save skipped lp=" + v1_3)
                }
            } else {
                com.oupao.wiz.SLog.i("Pos: save skipped posBubble=null")
            }
            return
        }

        @JvmStatic fun saveScroll(p3: Int) {
            var v0: IntArray? = null
            try {
                v0 = com.oupao.wiz.MainActivity.svPos
            } catch (__e___ex: Throwable) {
                return
            }
            if (v0 != null && p3 < v0.size) {
                val v1_1 = com.oupao.wiz.MainActivity.sSv
                if (v1_1 != null) {
                    v0[p3] = v1_1.scrollY
                }
            }
            return
        }

        @JvmStatic fun scanMusic(): Array<String?>? {
            var v0 = com.oupao.wiz.MainActivity.sMus
            if (v0 == null) {
                v0 = com.oupao.wiz.MainActivity.scanMusicNow()
                com.oupao.wiz.MainActivity.sMus = v0
            }
            return v0
        }

        @JvmStatic fun scanMusicNow(): Array<String?> {
            var v6_5: Array<String?>?
            var v0: android.content.Context? = null
            try {
                v0 = com.oupao.wiz.Cfg.ctx
            } catch (__e_v0: Throwable) {
                return arrayOf()
            }
            if (v0 == null) {
                v6_5 = arrayOf()
            } else {
                val v1 = v0.packageManager
                val v2_1 = java.util.ArrayList<String>()
                val v3_1 = java.util.ArrayList<String>()
                com.oupao.wiz.Mus.scanCand(v1, v2_1, v3_1)
                com.oupao.wiz.Mus.scanLabel(v1, v2_1, v3_1)
                val v4_1 = java.util.ArrayList<String?>()
                val v5 = v2_1.size
                var v6_0 = 0
                while (v6_0 < v5) {
                    val v7_1 = v2_1[v6_0] as String?
                    if (v7_1 != null && v1.getLaunchIntentForPackage(v7_1) != null) {
                        val v8_2 = java.lang.String.valueOf(v3_1[v6_0])
                        val v9_1 = StringBuilder()
                        v9_1.append(v7_1)
                        v9_1.append("|")
                        v9_1.append(v8_2)
                        v4_1.add(v9_1.toString())
                    }
                    v6_0++
                }
                v6_5 = v4_1.toArray(arrayOfNulls<String>(0))
            }
            @Suppress("UNCHECKED_CAST")
            return v6_5 as Array<String?>
        }

        @JvmStatic fun scrimAt(p4: Array<android.view.View?>) {
            var v0: android.view.View? = null
            try {
                v0 = com.oupao.wiz.MainActivity.scrim
            } catch (__e_v0: Throwable) {
                return
            }
            if (v0 != null) {
                var v1 = 0
                val v2 = p4.size
                if (v2 != 0) {
                    v0.alpha = 0f
                    v0.visibility = 0
                    v0.bringToFront()
                    while (v1 < v2) {
                        val v3_0 = p4[v1]
                        if (v3_0 != null) {
                            v3_0.bringToFront()
                        }
                        v1++
                    }
                }
            }
            return
        }

        @JvmStatic fun scrimTo(p3: Float) {
            var v0: android.view.View? = null
            try {
                v0 = com.oupao.wiz.MainActivity.scrim
            } catch (__e_v0: Throwable) {
                return
            }
            if (v0 != null) {
                v0.animate().alpha(p3).setDuration(400).start()
            }
            return
        }

        @JvmStatic fun setAl(p4: Array<android.view.View?>, p5: Float) {
            val v0 = p4.size
            var v1 = 0
            while (v1 < v0) {
                val v2 = p4[v1]
                if (v2 != null) {
                    v2.animate().cancel()
                    v2.alpha = p5
                }
                v1++
            }
            return
        }

        @JvmStatic fun setSc(p4: Array<android.view.View?>, p5: Float) {
            val v0 = p4.size
            var v1 = 0
            while (v1 < v0) {
                val v2 = p4[v1]
                if (v2 != null) {
                    v2.animate().cancel()
                    v2.scaleX = p5
                    v2.scaleY = p5
                }
                v1++
            }
            return
        }

        @JvmStatic fun setTx(p4: Array<android.view.View?>, p5: Float) {
            val v0 = p4.size
            var v1 = 0
            while (v1 < v0) {
                val v2 = p4[v1]
                if (v2 != null) {
                    v2.animate().cancel()
                    v2.translationX = p5
                }
                v1++
            }
            return
        }

        @JvmStatic fun setVs(p3: Array<android.view.View?>, p4: Int) {
            val v0 = p3.size
            var v1 = 0
            while (v1 < v0) {
                val v2 = p3[v1]
                if (v2 != null) {
                    v2.visibility = p4
                }
                v1++
            }
            return
        }

        @JvmStatic fun settleTf(p4: Array<android.view.View?>?) {
            if (p4 == null) return
            val v0 = p4.size
            var v1 = 0
            while (v1 < v0) {
                val v2 = p4[v1]
                if (v2 != null) {
                    v2.animate().cancel()
                    v2.translationX = 0f
                    v2.alpha = 1.0f
                    v2.scaleX = 1.0f
                    v2.scaleY = 1.0f
                    v2.clipToOutline = false
                    v2.setBackgroundColor(com.oupao.wiz.Ui.pageBg())
                }
                v1++
            }
            return
        }

        /**
         * 懒构建「固定应用 / 更多应用」页（第 9 页）。
         *
         * 冷启动时不再在 onCreate 里同步构建它：该页的 PinUI.pick/cardGrid → labelOf 会对每个
         * 固定项调用 Pins.apps()，进而全量 queryIntentActivities + loadLabel（打开每个 APK 资源），
         * 应用多/大包多时会阻塞主线程十几秒。改为首次进入第 9 页/desk 模式时才构建。
         */
        @JvmStatic fun ensurePins() {
            if (pinsBuilt) return
            if (pgPins == null) return
            try {
                com.oupao.wiz.Pins.build()
                pinsBuilt = true
            } catch (t: Throwable) {
                com.oupao.wiz.SLog.e("ensurePins build", t)
            }
        }

        @JvmStatic fun show(p7: Int) {
            // 诊断：谁把它切到这一页的
            try {
                val st = Thread.currentThread().stackTrace
                val sb = StringBuilder("show(" + p7 + ") cur=" + com.oupao.wiz.MainActivity.cur + " from")
                var k = 3
                while (k < st.size && k < 9) {
                    sb.append(" < ").append(st[k].methodName)
                    k++
                }
                com.oupao.wiz.SLog.i(sb.toString())
            } catch (ignore: Throwable) {
            }
            // 固定应用页懒构建：进第 9 页前确保已构建（首次会做一次全量应用枚举）
            if (p7 == 9) {
                try { com.oupao.wiz.MainActivity.ensurePins() } catch (ignore: Throwable) {}
            }
            // 子页各自是一个独立的 PageActivity
            if (com.oupao.wiz.CouiShell.isSubPage(p7)) {
                com.oupao.wiz.MainActivity.show(14)   // 14 = 功能目录
                return
            }
            if (com.oupao.wiz.CouiShell.ownsPage(p7)) {
                com.oupao.wiz.MainActivity.killPend()
                com.oupao.wiz.MainActivity.aOn = false
                com.oupao.wiz.MainActivity.aNext = p7
                com.oupao.wiz.MainActivity.cur = p7
                val sv = com.oupao.wiz.MainActivity.pgSv
                if (sv != null) {
                    for (v in sv) {
                        if (v != null) {
                            v.animate().cancel()
                            v.visibility = 8
                            v.translationX = 0f
                            v.alpha = 1.0f
                            v.scaleX = 1.0f
                            v.scaleY = 1.0f
                            v.clipToOutline = false
                        }
                    }
                }
                com.oupao.wiz.CouiShell.sync()
                com.oupao.wiz.CouiShell.onLogVisibility(p7 == 5, logCenter)
                // Do not call pageShow() here: it would re-show the legacy View page
                try {
                    com.oupao.wiz.PinUI.rail(pageBox!!.context, null)
                } catch (ignore: Throwable) {
                }
                return
            }
            try {
                com.oupao.wiz.MainActivity.toolSync(p7)
                com.oupao.wiz.MainActivity.cur = p7
                com.oupao.wiz.CouiShell.sync()
                com.oupao.wiz.CouiShell.onLogVisibility(p7 == 5, logCenter)
                com.oupao.wiz.MainActivity.postScroll(p7)
                com.oupao.wiz.MainActivity.pageShow(p7)
                com.oupao.wiz.MainActivity.scrimAt(com.oupao.wiz.MainActivity.viewsOf(p7))
                com.oupao.wiz.MainActivity.restoreScroll(p7)
                // 索引条：只有「固定应用」(9) 和「更多应用」(10) 两页需要
                try {
                    val page = if (p7 == 9) com.oupao.wiz.MainActivity.pgPins else null
                    val c = if (com.oupao.wiz.MainActivity.pageBox == null) {
                        null
                    } else {
                        com.oupao.wiz.MainActivity.pageBox!!.context
                    }
                    if (c != null) {
                        com.oupao.wiz.PinUI.rail(c, page)
                        com.oupao.wiz.SLog.i("Rail: page=" + p7 + " rail=" + if (page != null) 1 else 0)
                    }
                } catch (ignore: Throwable) {
                }
                return
            } catch (__e_v0: Throwable) {
                return
            }
        }

        @JvmStatic fun slide(p10: Int, p11: Boolean) {
            if (p10 == 9) {
                try { com.oupao.wiz.MainActivity.ensurePins() } catch (ignore: Throwable) {}
            }
            var v0 = 0
            try {
                if (com.oupao.wiz.MainActivity.sSv != null) {
                    com.oupao.wiz.MainActivity.saveScroll(com.oupao.wiz.MainActivity.cur)
                }
            } catch (__e_v0: Throwable) {
                com.oupao.wiz.Cfg.dbg("slide-ex")
                com.oupao.wiz.MainActivity.show(p10)
                return
            }
            com.oupao.wiz.MainActivity.restoreScroll(p10)
            if (p10 == 0) {
                com.oupao.wiz.MainActivity.toolSync(0)
            }
            v0 = com.oupao.wiz.MainActivity.aNext
            com.oupao.wiz.MainActivity.aNext = p10
            com.oupao.wiz.MainActivity.logSt("slide")
            if (v0 != p10 || com.oupao.wiz.MainActivity.aPend == null) {
                if (v0 != com.oupao.wiz.MainActivity.cur) {
                    com.oupao.wiz.MainActivity.aNext = v0
                    com.oupao.wiz.MainActivity.navEnd()
                    com.oupao.wiz.MainActivity.aNext = p10
                }
                if (v0 == p10) {
                    com.oupao.wiz.MainActivity.show(p10)
                } else {
                    val v1_0 = com.oupao.wiz.MainActivity.viewsOf(v0)
                    val v2 = com.oupao.wiz.MainActivity.viewsOf(p10)
                    com.oupao.wiz.MainActivity.aFrom = v1_0
                    com.oupao.wiz.MainActivity.aTo = v2
                    if (v1_0.isEmpty() || v2.isEmpty()) {
                        com.oupao.wiz.MainActivity.show(p10)
                        return
                    } else {
                        val v3_10 = com.oupao.wiz.Cfg.ctx!!.resources.displayMetrics.widthPixels.toFloat()
                        com.oupao.wiz.MainActivity.setVs(v2, 0)
                        if (!p11) {
                            com.oupao.wiz.MainActivity.setTx(v1_0, 0f)
                            com.oupao.wiz.MainActivity.setAl(v1_0, 1.0f)
                            com.oupao.wiz.MainActivity.setSc(v1_0, 1.0f)
                            com.oupao.wiz.MainActivity.setTx(v2, 0f)
                            com.oupao.wiz.MainActivity.setAl(v2, 1.0f)
                            com.oupao.wiz.MainActivity.setSc(v2, 1.0f)
                            com.oupao.wiz.MainActivity.frontTo(v2)
                            com.oupao.wiz.MainActivity.scrimAt(v1_0)
                            com.oupao.wiz.MainActivity.roundTo(v1_0, true)
                            com.oupao.wiz.MainActivity.scrim!!.alpha = 0.3f
                            com.oupao.wiz.MainActivity.scrimTo(0f)
                            com.oupao.wiz.MainActivity.animTo(v1_0, v3_10, 1.0f, 1.0f)
                        } else {
                            com.oupao.wiz.MainActivity.setTx(v1_0, 0f)
                            com.oupao.wiz.MainActivity.setAl(v1_0, 1.0f)
                            com.oupao.wiz.MainActivity.setSc(v1_0, 1.0f)
                            com.oupao.wiz.MainActivity.setTx(v2, v3_10)
                            com.oupao.wiz.MainActivity.setAl(v2, 1.0f)
                            com.oupao.wiz.MainActivity.setSc(v2, 1.0f)
                            com.oupao.wiz.MainActivity.scrimAt(v2)
                            com.oupao.wiz.MainActivity.roundTo(v2, true)
                            com.oupao.wiz.MainActivity.animTo(v2, 0f, 1.0f, 1.0f)
                            com.oupao.wiz.MainActivity.scrimTo(0.3f)
                        }
                        val v6_5 = android.os.Handler(android.os.Looper.getMainLooper())
                        val v7_3 = com.oupao.wiz.`MA$BN`()
                        v6_5.postDelayed(v7_3, 600)
                        com.oupao.wiz.MainActivity.aPend = v7_3
                    }
                }
                return
            } else {
                return
            }
        }

        @JvmStatic fun sugTop(p4: android.widget.LinearLayout, p5: Int) {
            try {
                if (p4 != null) {
                    val v0_1 = p4.layoutParams
                    if (v0_1 != null) {
                        val v2 = com.oupao.wiz.Ui.dp(p4.context, p5)
                        if (v0_1 is android.widget.LinearLayout.LayoutParams) {
                            val v0_0 = v0_1
                            v0_0.topMargin = v2
                            p4.layoutParams = v0_0
                        }
                    }
                }
            } catch (__e_v0: Throwable) {
                return
            }
            return
        }

        @JvmStatic fun toolSync(p2: Int) {
            var v0: android.view.View? = null
            try {
                v0 = com.oupao.wiz.MainActivity.sTool
            } catch (__e___ex: Throwable) {
                return
            }
            if (v0 == null) {
                return
            } else {
                var v1 = 8
                if (p2 == 0) {
                    v1 = 0
                }
                v0.visibility = v1
                return
            }
        }

        @JvmStatic fun unregBack(p4: android.app.Activity) {
            var v0_0: Any? = null
            try {
                v0_0 = com.oupao.wiz.MainActivity.backCb
            } catch (__e_v0: Throwable) {
                return
            }
            if (v0_0 != null) {
                val v1 = p4.onBackInvokedDispatcher
                if (v1 != null) {
                    v1.unregisterOnBackInvokedCallback(v0_0 as android.window.OnBackInvokedCallback)
                }
                com.oupao.wiz.MainActivity.backCb = null
            }
            return
        }

        @JvmStatic fun viewsOf(p6: Int): Array<android.view.View?> {
            val v1 = arrayOfNulls<android.view.View>(0)
            val v2 = com.oupao.wiz.MainActivity.pgList
            if (v2 == null || p6 < 0 || p6 >= v2.size) {
                return v1
            } else {
                val v3_2 = arrayOfNulls<android.view.View>(2)
                val v4_0 = com.oupao.wiz.MainActivity.bgList
                if (v4_0 != null) {
                    v3_2[0] = v4_0[p6]
                }
                val v4_1 = com.oupao.wiz.MainActivity.pgSv
                if (v4_1 != null) {
                    v3_2[1] = v4_1[p6]
                }
                return v3_2
            }
        }

        @JvmStatic fun wrapPage(p7: android.view.View, p8: Int) {
            try {
                if (p7 != null) {
                    val v0_0 = p7.parent
                    if (v0_0 != null && v0_0 is android.view.ViewGroup) {
                        val v0_4 = v0_0
                        val v2 = v0_4.indexOfChild(p7)
                        v0_4.removeView(p7)
                        val v3_1 = android.widget.ScrollView(p7.context)
                        v3_1.isFillViewport = false
                        v3_1.setBackgroundColor(com.oupao.wiz.Ui.pageBg())
                        v3_1.visibility = 8
                        v3_1.addView(p7, android.widget.FrameLayout.LayoutParams(-1, -2))
                        v0_4.addView(v3_1, v2, android.widget.FrameLayout.LayoutParams(-1, -1))
                        if (p8 != 5) {
                            // 4.0-4324：desk 模式已移除，底部统一 108dp 留白
                            val v1_2 = 108
                            v3_1.setPadding(0, 0, 0, com.oupao.wiz.Ui.dp(p7.context, v1_2))
                        }
                        val v0_1 = com.oupao.wiz.MainActivity.pgSv
                        if (v0_1 != null) {
                            v0_1[p8] = v3_1
                        }
                    }
                }
            } catch (__e_v0_2: Throwable) {
                com.oupao.wiz.SLog.i(__e_v0_2.toString())
                return
            }
            return
        }

        @JvmStatic fun wrapPages() {
            var v0_0: Array<android.view.View?>? = null
            try {
                v0_0 = com.oupao.wiz.MainActivity.pgList
            } catch (__e_v0_1: Throwable) {
                com.oupao.wiz.SLog.i(__e_v0_1.toString())
                return
            }
            if (v0_0 != null) {
                val v1 = v0_0.size
                var v2 = 0
                while (v2 < v1) {
                    val v3 = v0_0[v2]
                    if (v3 != null) {
                        com.oupao.wiz.MainActivity.wrapPage(v3, v2)
                    }
                    v2++
                }
            }
            return
        }
    } // companion object

    // ---------- 实例方法 ----------

    override fun dispatchTouchEvent(p2: android.view.MotionEvent): Boolean {
        return super.dispatchTouchEvent(p2)
    }

    /** 系统暗色档位/模式变化时，实时刷新界面颜色 */
    override fun onConfigurationChanged(cfg: android.content.res.Configuration) {
        super.onConfigurationChanged(cfg)
        try {
            com.oupao.wiz.Ui.nightFlag = if (cfg.uiMode and 48 == 32) 1 else 0
            com.oupao.wiz.Ui.appCtx = this
        } catch (ignore: Throwable) {
        }
        try {
            recreate()     // 重建界面，让所有颜色按新档位重新计算
        } catch (ignore: Throwable) {
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (!com.oupao.wiz.MainActivity.posOn()) {
            com.oupao.wiz.MainActivity.backAnim()
            return
        } else {
            com.oupao.wiz.MainActivity.closePosEditor()
            return
        }
    }

    override fun onCreate(p13: android.os.Bundle?) {
        // 深链：别的进程带 oupao_page=<页 id> 进来
        try {
            val it0 = intent
            if (it0 != null) {
                val pg = it0.getIntExtra("oupao_page", 0)
                if (pg > 0) {
                    com.oupao.wiz.CouiShell.openPage(pg)
                }
            }
        } catch (ignore: Throwable) {
        }
        // 让系统主题跟随日夜
        try {
            if (com.oupao.wiz.Ui.night()) {
                setTheme(android.R.style.Theme_DeviceDefault_NoActionBar)
            }
        } catch (ignore: Throwable) {
        }
        try {
            com.oupao.wiz.Ui.appCtx = this
        } catch (ignore: Throwable) {
        }
        // 「移除应用启动遮罩」一次性纠正为关闭
        try {
            com.oupao.wiz.Cfg.resetNoSplashOnce()
        } catch (ignore: Throwable) {
        }
        // 3116：旧版本升级后一次性把所有功能开关改为关闭
        try {
            com.oupao.wiz.Cfg.applyDefaultsOffOnce()
        } catch (ignore: Throwable) {
        }
        // 3140：通知收纳两个 key 复位成关闭
        try {
            com.oupao.wiz.Cfg.resetNotifBoxOffOnce()
        } catch (ignore: Throwable) {
        }
        // 4420：每次打开模块界面都自动检查一次更新（开源仓库 Releases）
        try {
            com.oupao.wiz.Update.autoCheck(this)
        } catch (ignore: Throwable) {
        }
        // 4433：提前拉本次版本的更新日志，弹窗直接用缓存
        try {
            com.oupao.wiz.Update.prefetchChangelog()
        } catch (ignore: Throwable) {
        }
        // 4439：更新面板由 CouiShell 的 UpdatePanel 弹（COUI 悬浮 Dialog）
        // 4439：下载进度要发通知，进界面时补一次通知权限（Android 13+ 运行时权限）
        try {
            com.oupao.wiz.Update.permissionRequester = {
                if (android.os.Build.VERSION.SDK_INT >= 33 &&
                    checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) !=
                    android.content.pm.PackageManager.PERMISSION_GRANTED
                ) {
                    requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 4439)
                }
            }
            com.oupao.wiz.Update.ensureNotifyPermission()
        } catch (ignore: Throwable) {
        }
        // 每次打开模块都按配置同步一次桌面图标
        try {
            com.oupao.wiz.Cfg.applyHideIconState(com.oupao.wiz.Cfg.hideIcon())
        } catch (ignore: Throwable) {
        }

        // 监听系统暗色档位设置，实时重建界面
        try {
            val obs = object : android.database.ContentObserver(
                android.os.Handler(android.os.Looper.getMainLooper())
            ) {
                override fun onChange(self: Boolean) {
                    try {
                        recreate()
                    } catch (ignore: Throwable) {
                    }
                }
            }
            val cr = contentResolver
            cr.registerContentObserver(
                android.provider.Settings.Global.getUriFor("DarkMode_BackgroundMaxL"), false, obs
            )
            cr.registerContentObserver(
                android.provider.Settings.Global.getUriFor("DarkMode_DialogBgMaxL"), false, obs
            )
            cr.registerContentObserver(
                android.provider.Settings.System.getUriFor("DarkMode_style_key"), false, obs
            )
        } catch (ignore: Throwable) {
        }
        try {
            com.oupao.wiz.Ui.nightFlag = if (resources.configuration.uiMode and 48 == 32) 1 else 0
        } catch (ignore: Throwable) {
        }
        com.oupao.wiz.Tm.reset()
        com.oupao.wiz.Tm.mark()
        com.oupao.wiz.MainActivity.prepDirs()
        com.oupao.wiz.Tm.log("oc.dirs")
        com.oupao.wiz.Cfg.setCtx(this)
        // 1820fix: 窗口底色跟随主题
        try {
            window.setBackgroundDrawable(
                android.graphics.drawable.ColorDrawable(com.oupao.wiz.Ui.pageBg())
            )
        } catch (ignore: Throwable) {
        }
        try {
            com.oupao.wiz.Cfg.inv()   // 打开菜单管理页：清缓存，重新读最新配置
        } catch (ignore: Throwable) {
        }
        try {
            com.oupao.wiz.Cfg.ctx = applicationContext   // App 进程的 Context
        } catch (ignore: Throwable) {
        }
        com.oupao.wiz.Cfg.pushLater()
        com.oupao.wiz.Tm.log("oc.push")
        super.onCreate(p13)
        val v0_6 = this.intent
        if (v0_6 != null && v0_6.getBooleanExtra("diag", false)) {
            com.oupao.wiz.Diag.showDiag(this)
        }
        val v0_9 = this.intent
        if (v0_9 != null) {
            var v2_34 = 0
            com.oupao.wiz.MainActivity.navReq = v0_9.getIntExtra("oupao_nav", -1)
            // 4.0-4324：小窗模式（desk）已彻底移除，不再读 oupao_desk / oupao_pins
            // 「呼出方式」切换的悬浮提示
            try {
                val vToast = v0_9.getStringExtra("oupao_toast")
                if (vToast != null && vToast.length > 0) {
                    val vT = vToast
                    android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(
                        object : Runnable {
                            override fun run() {
                                try {
                                    android.widget.Toast.makeText(
                                        com.oupao.wiz.MainActivity.inst,
                                        vT, android.widget.Toast.LENGTH_SHORT
                                    ).show()
                                } catch (ignore: Throwable) {
                                }
                            }
                        }, 350L
                    )
                }
            } catch (ignore: Throwable) {
            }
            val v1_17 = StringBuilder()
            v1_17.append("onCreate nav=")
            v1_17.append(com.oupao.wiz.MainActivity.navReq)
            com.oupao.wiz.MainActivity.dlog(v1_17.toString())
        }
        val v1_19 = this.actionBar
        if (v1_19 != null) {
            v1_19.hide()
        }
        val v1_20 = this.window
        v1_20.statusBarColor = com.oupao.wiz.Ui.pageBg()
        v1_20.decorView.systemUiVisibility = 8192
        val v0_14 = android.widget.LinearLayout(this)
        v0_14.orientation = 1
        v0_14.setBackgroundColor(com.oupao.wiz.Ui.pageBg())
        this.root = v0_14
        com.oupao.wiz.MainActivity.sSv = null
        val v1_27 = v0_14
        val v2_54 = IntArray(16)
        com.oupao.wiz.MainActivity.svPos = v2_54
        val v3_64 = arrayOfNulls<android.widget.ScrollView>(16)
        com.oupao.wiz.MainActivity.pgSv = v3_64
        this.setContentView(v0_14)
        runCatching { Class.forName("androidx.lifecycle.ViewTreeLifecycleOwner").getMethod("set", android.view.View::class.java, Class.forName("androidx.lifecycle.LifecycleOwner")).invoke(null, window.decorView, this) }
        runCatching { Class.forName("androidx.savedstate.ViewTreeSavedStateRegistryOwner").getMethod("set", android.view.View::class.java, Class.forName("androidx.savedstate.SavedStateRegistryOwner")).invoke(null, window.decorView, this) }
        this.window.decorView
        val v6_57 = android.widget.TextView(this)
        v6_57.text = "\ud83d\udd27"
        v6_57.gravity = 17
        v6_57.textSize = 16.0f
        val v8_19 = android.widget.FrameLayout.LayoutParams(
            com.oupao.wiz.Ui.dp(this, 20), com.oupao.wiz.Ui.dp(this, 20)
        )
        v8_19.gravity = 53
        v8_19.rightMargin = com.oupao.wiz.Ui.dp(this, 24)
        v8_19.topMargin = com.oupao.wiz.Ui.dp(this, 78)
        v6_57.layoutParams = v8_19
        v6_57.background = null
        v6_57.setOnClickListener(com.oupao.wiz.`MainActivity$C6`())
        com.oupao.wiz.MainActivity.sTool = v6_57
        val v2_12 = this.window
        v2_12.statusBarColor = 0
        // 4074：状态栏图标跟随系统三档暗色
        v2_12.decorView.systemUiVisibility = if (com.oupao.wiz.Dark.isNight()) 1280 else 9472
        val v2_15 = this.resources
        // 顶部安全高度
        var v2_sbTop = 0
        try {
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                val im = this.windowManager.currentWindowMetrics.windowInsets
                v2_sbTop = im.getInsets(android.view.WindowInsets.Type.systemBars()).top
            }
        } catch (ignore: Throwable) {
        }
        com.oupao.wiz.MainActivity.sbH = if (v2_sbTop > 0) {
            v2_sbTop
        } else {
            v2_15.getDimensionPixelSize(v2_15.getIdentifier("status_bar_height", "dimen", "android"))
        }
        // 真正的 edge-to-edge
        try {
            val w = this.window
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                w.setDecorFitsSystemWindows(false)
            } else {
                w.decorView.systemUiVisibility = (
                    9472 or android.view.View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                    )
            }
            if (android.os.Build.VERSION.SDK_INT >= 28) {
                val lp = w.attributes
                lp.layoutInDisplayCutoutMode =
                    android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                w.attributes = lp
            }
        } catch (ignore: Throwable) {
        }
        com.oupao.wiz.MainActivity.rdDraw = com.oupao.wiz.Ui.bg(
            com.oupao.wiz.Ui.pageBg(), com.oupao.wiz.Ui.dp(this, 42).toFloat()
        )
        val v2_20 = com.oupao.wiz.Ui.t(this, "\u6b27\u6ce1\u5c0f\u7a97\u4f18\u5316", 26.0f, com.oupao.wiz.Ui.textMain(), true)
        com.oupao.wiz.Ui.pad(v2_20, 18, 20, 18, 0)
        com.oupao.wiz.MainActivity.sTitle = v2_20
        val v2_22 = com.oupao.wiz.Ui.t(this, "\u4f5c\u8005\uff1a\u559b\u96ea v3.0", 13.0f, com.oupao.wiz.Ui.textSub(), false)
        com.oupao.wiz.Ui.pad(v2_22, 18, 6, 18, 10)
        com.oupao.wiz.MainActivity.sSub = v2_22
        val v2_23 = com.oupao.wiz.Ui.card(this)
        com.oupao.wiz.MainActivity.sLog = v2_23
        val v3_24 = com.oupao.wiz.Ui.t(this, "\u65e5\u5fd7\uff1a/data/system/oupao_ocr.log", 12.0f, com.oupao.wiz.Ui.textSub(), false)
        com.oupao.wiz.Ui.pad(v3_24, 20, 4, 20, 0)
        v2_23.addView(v3_24)
        val v2_25 = com.oupao.wiz.Ui.t(this, "Flyme\u5c0f\u7a97", 22.0f, com.oupao.wiz.Ui.textMain(), true)
        com.oupao.wiz.Ui.pad(v2_25, 8, 4, 18, 4)
        com.oupao.wiz.MainActivity.sL = v2_25
        val v2_27 = com.oupao.wiz.Ui.card(this)
        com.oupao.wiz.MainActivity.sM = v2_27
        val v3_30 = android.widget.LinearLayout(this)
        v3_30.orientation = 0
        v3_30.gravity = 16
        v3_30.setPadding(
            com.oupao.wiz.Ui.dp(this, 20), com.oupao.wiz.Ui.dp(this, 13),
            com.oupao.wiz.Ui.dp(this, 20), com.oupao.wiz.Ui.dp(this, 13)
        )
        val v4_46 = com.oupao.wiz.Ui.t(this, "Flyme\u5c0f\u7a97", 18.0f, com.oupao.wiz.Ui.textMain(), true)
        v4_46.layoutParams = android.widget.LinearLayout.LayoutParams(0, -2, 1.0f)
        v3_30.addView(v4_46)
        v3_30.addView(com.oupao.wiz.Ui.t(this, "\u203a", 28.0f, com.oupao.wiz.Ui.textSub(), true))
        com.oupao.wiz.Ui.ripple(v3_30)
        v3_30.setOnClickListener(com.oupao.wiz.`MainActivity$C3`())
        v2_27.addView(v3_30)
        val v3_32 = android.widget.LinearLayout(this)
        v3_32.orientation = 0
        v3_32.gravity = 16
        v3_32.setPadding(
            com.oupao.wiz.Ui.dp(this, 20), com.oupao.wiz.Ui.dp(this, 13),
            com.oupao.wiz.Ui.dp(this, 20), com.oupao.wiz.Ui.dp(this, 13)
        )
        val v4_56 = com.oupao.wiz.Ui.t(this, "Flyme\u83dc\u5355", 18.0f, com.oupao.wiz.Ui.textMain(), true)
        v4_56.layoutParams = android.widget.LinearLayout.LayoutParams(0, -2, 1.0f)
        v3_32.addView(v4_56)
        v3_32.addView(com.oupao.wiz.Ui.t(this, "\u203a", 28.0f, com.oupao.wiz.Ui.textSub(), true))
        com.oupao.wiz.Ui.ripple(v3_32)
        v3_32.setOnClickListener(com.oupao.wiz.FlyE())
        v2_27.addView(v3_32)
        val v3_34 = android.widget.LinearLayout(this)
        v3_34.orientation = 0
        v3_34.gravity = 16
        v3_34.setPadding(
            com.oupao.wiz.Ui.dp(this, 20), com.oupao.wiz.Ui.dp(this, 13),
            com.oupao.wiz.Ui.dp(this, 20), com.oupao.wiz.Ui.dp(this, 13)
        )
        val v4_66 = com.oupao.wiz.Ui.t(this, "FlymeUI", 18.0f, com.oupao.wiz.Ui.textMain(), true)
        v4_66.layoutParams = android.widget.LinearLayout.LayoutParams(0, -2, 1.0f)
        v3_34.addView(v4_66)
        v3_34.addView(com.oupao.wiz.Ui.t(this, "\u203a", 28.0f, com.oupao.wiz.Ui.textSub(), true))
        com.oupao.wiz.Ui.ripple(v3_34)
        v3_34.setOnClickListener(com.oupao.wiz.FlyUIE())
        v2_27.addView(v3_34)
        val v3_36 = android.widget.LinearLayout(this)
        v3_36.orientation = 0
        v3_36.gravity = 16
        v3_36.setPadding(
            com.oupao.wiz.Ui.dp(this, 20), com.oupao.wiz.Ui.dp(this, 13),
            com.oupao.wiz.Ui.dp(this, 20), com.oupao.wiz.Ui.dp(this, 13)
        )
        val v2_30 = com.oupao.wiz.Ui.card(this)
        com.oupao.wiz.MainActivity.sGame = v2_30
        val v3_38 = android.widget.LinearLayout(this)
        v3_38.orientation = 0
        v3_38.gravity = 16
        v3_38.setPadding(
            com.oupao.wiz.Ui.dp(this, 20), com.oupao.wiz.Ui.dp(this, 13),
            com.oupao.wiz.Ui.dp(this, 20), com.oupao.wiz.Ui.dp(this, 13)
        )
        val v4_80 = com.oupao.wiz.Ui.t(this, "\u6e38\u620f\u6a21\u5f0f", 18.0f, com.oupao.wiz.Ui.textMain(), true)
        v4_80.layoutParams = android.widget.LinearLayout.LayoutParams(0, -2, 1.0f)
        v3_38.addView(v4_80)
        v3_38.addView(com.oupao.wiz.Ui.t(this, "\u203a", 28.0f, com.oupao.wiz.Ui.textSub(), true))
        com.oupao.wiz.Ui.ripple(v3_38)
        v3_38.setOnClickListener(com.oupao.wiz.GameE())
        v2_30.addView(v3_38)
        val v9_0 = com.oupao.wiz.Ui.card(this)
        com.oupao.wiz.MainActivity.sVib = v9_0
        val v3_40 = android.widget.LinearLayout(this)
        v3_40.orientation = 0
        v3_40.gravity = 16
        v3_40.setPadding(
            com.oupao.wiz.Ui.dp(this, 20), com.oupao.wiz.Ui.dp(this, 13),
            com.oupao.wiz.Ui.dp(this, 20), com.oupao.wiz.Ui.dp(this, 13)
        )
        val v4_90 = com.oupao.wiz.Ui.t(this, "\u632f\u52a8\u6548\u679c", 18.0f, com.oupao.wiz.Ui.textMain(), true)
        v4_90.layoutParams = android.widget.LinearLayout.LayoutParams(0, -2, 1.0f)
        v3_40.addView(v4_90)
        v3_40.addView(com.oupao.wiz.Ui.t(this, "\u203a", 28.0f, com.oupao.wiz.Ui.textSub(), true))
        com.oupao.wiz.Ui.ripple(v3_40)
        v3_40.setOnClickListener(com.oupao.wiz.`MA$V`())
        v9_0.addView(v3_40)
        val v3_42 = android.widget.LinearLayout(this)
        v3_42.orientation = 0
        v3_42.gravity = 16
        v3_42.setPadding(
            com.oupao.wiz.Ui.dp(this, 20), com.oupao.wiz.Ui.dp(this, 13),
            com.oupao.wiz.Ui.dp(this, 20), com.oupao.wiz.Ui.dp(this, 13)
        )
        val v4_100 = com.oupao.wiz.Ui.t(this, "\u8bca\u65ad\u4e0e\u65e5\u5fd7", 18.0f, com.oupao.wiz.Ui.textMain(), true)
        v4_100.layoutParams = android.widget.LinearLayout.LayoutParams(0, -2, 1.0f)
        v3_42.addView(v4_100)
        v3_42.addView(com.oupao.wiz.Ui.t(this, "\u203a", 28.0f, com.oupao.wiz.Ui.textSub(), true))
        com.oupao.wiz.Ui.ripple(v3_42)
        v3_42.setOnClickListener(com.oupao.wiz.`MA$LGX`())
        val v9_1 = com.oupao.wiz.Ui.card(this)
        com.oupao.wiz.MainActivity.sDiag = v9_1
        v9_1.addView(v3_42)
        val v2_43 = com.oupao.wiz.Ui.t(this, "\u2190", 20.0f, -15000801, false)
        com.oupao.wiz.Ui.pad(v2_43, 18, 0, 0, 0)
        v2_43.setOnClickListener(com.oupao.wiz.`MainActivity$C5`())
        com.oupao.wiz.MainActivity.sK = v2_43
        val v2_45 = com.oupao.wiz.Ui.t(this, "\u9009\u62e9\u97f3\u4e50 App", 22.0f, com.oupao.wiz.Ui.textMain(), true)
        com.oupao.wiz.Ui.pad(v2_45, 8, 4, 18, 4)
        com.oupao.wiz.MainActivity.sU = v2_45
        v1_27.addView(v2_45)
        com.oupao.wiz.MainActivity.sQ = com.oupao.wiz.Ui.card(this)
        val v0_12 = android.widget.FrameLayout(this)
        com.oupao.wiz.MainActivity.pageBox = v0_12
        val v1_23 = android.widget.FrameLayout.LayoutParams(-1, -1)
        val v4_126 = android.view.View(this)
        v4_126.setBackgroundColor(com.oupao.wiz.Ui.pageBg())
        v0_12.addView(v4_126, 0, v1_23)
        com.oupao.wiz.MainActivity.bg0 = v4_126
        val v4_128 = android.view.View(this)
        v4_128.setBackgroundColor(com.oupao.wiz.Ui.pageBg())
        v0_12.addView(v4_128, 0, v1_23)
        com.oupao.wiz.MainActivity.bg1 = v4_128
        val v4_130 = android.view.View(this)
        v4_130.setBackgroundColor(com.oupao.wiz.Ui.pageBg())
        v0_12.addView(v4_130, 0, v1_23)
        com.oupao.wiz.MainActivity.bg2 = v4_130
        val v4_132 = android.view.View(this)
        v4_132.setBackgroundColor(com.oupao.wiz.Ui.pageBg())
        v0_12.addView(v4_132, 0, v1_23)
        com.oupao.wiz.MainActivity.bg3 = v4_132
        val v4_134 = android.view.View(this)
        v4_134.setBackgroundColor(com.oupao.wiz.Ui.pageBg())
        v0_12.addView(v4_134, 0, v1_23)
        com.oupao.wiz.MainActivity.bg4 = v4_134
        val v4_136 = android.view.View(this)
        v4_136.setBackgroundColor(com.oupao.wiz.Ui.pageBg())
        v0_12.addView(v4_136, 0, v1_23)
        com.oupao.wiz.MainActivity.bg5 = v4_136
        val v4_138 = android.view.View(this)
        v4_138.setBackgroundColor(com.oupao.wiz.Ui.pageBg())
        v0_12.addView(v4_138, 0, v1_23)
        com.oupao.wiz.MainActivity.bg6 = v4_138
        val v4_140 = android.view.View(this)
        v4_140.setBackgroundColor(com.oupao.wiz.Ui.pageBg())
        v0_12.addView(v4_140, 0, v1_23)
        com.oupao.wiz.MainActivity.bg7 = v4_140
        val v4_142 = android.view.View(this)
        v4_142.setBackgroundColor(com.oupao.wiz.Ui.pageBg())
        v0_12.addView(v4_142, 0, v1_23)
        com.oupao.wiz.MainActivity.bg8 = v4_142
        val v4_144 = android.view.View(this)
        v4_144.setBackgroundColor(com.oupao.wiz.Ui.pageBg())
        v0_12.addView(v4_144, 0, v1_23)
        com.oupao.wiz.MainActivity.bg9 = v4_144
        val v4_146 = android.view.View(this)
        v4_146.setBackgroundColor(com.oupao.wiz.Ui.pageBg())
        v0_12.addView(v4_146, 0, v1_23)
        com.oupao.wiz.MainActivity.bg10 = v4_146
        val v4_148 = android.view.View(this)
        v4_148.setBackgroundColor(com.oupao.wiz.Ui.pageBg())
        v0_12.addView(v4_148, 0, v1_23)
        com.oupao.wiz.MainActivity.bg11 = v4_148
        val v4_150 = android.view.View(this)
        v4_150.setBackgroundColor(com.oupao.wiz.Ui.pageBg())
        v0_12.addView(v4_150, 0, v1_23)
        com.oupao.wiz.MainActivity.bg12 = v4_150
        val v4_152 = android.widget.LinearLayout(this)
        v4_152.orientation = 1
        com.oupao.wiz.MainActivity.pg0 = v4_152
        v0_12.addView(v4_152, android.widget.FrameLayout.LayoutParams(-1, -2))
        com.oupao.wiz.Ui.pad(v4_152, 0, 10, 0, 0)
        v4_152.addView(com.oupao.wiz.MainActivity.sTitle!!, android.widget.LinearLayout.LayoutParams(-1, -2))
        val v5_116 = android.widget.LinearLayout.LayoutParams(-1, -2)
        v5_116.bottomMargin = com.oupao.wiz.Ui.dp(this, 26)
        v4_152.addView(com.oupao.wiz.MainActivity.sSub!!, v5_116)
        val v4_154 = android.view.View(this)
        v4_154.setBackgroundColor(-16777216)
        v4_154.alpha = 0f
        v0_12.addView(v4_154, v1_23)
        com.oupao.wiz.MainActivity.scrim = v4_154
        v0_12.postDelayed(com.oupao.wiz.`MA$PZ`(), 800)
        val v3_62 = android.widget.LinearLayout(this)
        v3_62.orientation = 1
        com.oupao.wiz.MainActivity.pg3 = v3_62
        val v4_160 = android.widget.LinearLayout(this)
        v4_160.orientation = 1
        com.oupao.wiz.MainActivity.pageLog = v4_160
        val v4_162 = android.widget.LinearLayout(this)
        v4_162.orientation = 1
        com.oupao.wiz.MainActivity.pageSug = v4_162
        val v4_164 = android.widget.LinearLayout(this)
        v4_164.orientation = 1
        com.oupao.wiz.MainActivity.pg7 = v4_164
        com.oupao.wiz.Ui.pad(v4_164, 0, 0, 0, 0)
        com.oupao.wiz.MainActivity.buildAicMsgCard(this)
        com.oupao.wiz.MainActivity.movePage(com.oupao.wiz.MainActivity.pg0!!, com.oupao.wiz.MainActivity.sM!!)
        com.oupao.wiz.MainActivity.movePage(com.oupao.wiz.MainActivity.pg0!!, com.oupao.wiz.MainActivity.sAic!!)
        com.oupao.wiz.MainActivity.movePage(com.oupao.wiz.MainActivity.pg0!!, com.oupao.wiz.MainActivity.sGame!!)
        com.oupao.wiz.MainActivity.movePage(com.oupao.wiz.MainActivity.pg0!!, com.oupao.wiz.MainActivity.sVib!!)
        com.oupao.wiz.MainActivity.movePage(com.oupao.wiz.MainActivity.pg0!!, com.oupao.wiz.MainActivity.sDiag!!)
        val v4_170 = com.oupao.wiz.MainActivity.pageBox
        val v6_53 = com.oupao.wiz.MainActivity.pageLog
        val v5_138 = com.oupao.wiz.Ui.t(this, "\u8bca\u65ad\u4e0e\u65e5\u5fd7", 22.0f, com.oupao.wiz.Ui.textMain(), true)
        com.oupao.wiz.Ui.pad(v5_138, 8, 4, 18, 4)
        v6_53!!.addView(v5_138)
        val v1_37 = android.widget.LinearLayout(this)
        v1_37.orientation = 0
        v1_37.gravity = 16
        v1_37.setPadding(0, com.oupao.wiz.MainActivity.sbH, 0, 0)
        v1_37.addView(com.oupao.wiz.MainActivity.mkArrow(this))
        com.oupao.wiz.MainActivity.movePage(v1_37, v5_138)
        v6_53.addView(v1_37, 0)
        val v5_140 = com.oupao.wiz.Ui.card(this)
        com.oupao.wiz.MainActivity.logCard = v5_140
        v6_53.addView(v5_140)
        com.oupao.wiz.MainActivity.buildLog()
        com.oupao.wiz.MainActivity.buildDiagCard(this, v6_53)
        val v6_55 = com.oupao.wiz.MainActivity.pg3
        com.oupao.wiz.MainActivity.movePage(v6_55!!, com.oupao.wiz.MainActivity.sU!!)
        com.oupao.wiz.MainActivity.movePage(v6_55, com.oupao.wiz.MainActivity.sQ!!)
        v4_170!!.addView(com.oupao.wiz.MainActivity.pg3, android.widget.FrameLayout.LayoutParams(-1, -2))
        v4_170.addView(com.oupao.wiz.MainActivity.pageLog, android.widget.FrameLayout.LayoutParams(-1, -2))
        v4_170.addView(com.oupao.wiz.MainActivity.pageSug, android.widget.FrameLayout.LayoutParams(-1, -2))
        v4_170.addView(com.oupao.wiz.MainActivity.pg7, android.widget.FrameLayout.LayoutParams(-1, -2))
        val v5_156 = android.widget.LinearLayout(this)
        v5_156.orientation = 1
        com.oupao.wiz.MainActivity.pgPins = v5_156
        // 新 Activity 重建时容器是全新对象：重置懒构建标志，否则会复用旧标志导致空页
        com.oupao.wiz.MainActivity.pinsBuilt = false
        v4_170.addView(v5_156, android.widget.FrameLayout.LayoutParams(-1, -2))
        val v6_85 = com.oupao.wiz.MainActivity.pageSug
        val v5_160 = com.oupao.wiz.Ui.t(this, "\u6c14\u6ce1\u751f\u6548\u5e94\u7528", 22.0f, com.oupao.wiz.Ui.textMain(), true)
        com.oupao.wiz.Ui.pad(v5_160, 8, 4, 18, 4)
        com.oupao.wiz.MainActivity.pgSugTitle = v5_160
        v6_85!!.addView(v5_160)
        val v1_41 = android.widget.LinearLayout(this)
        v1_41.orientation = 0
        v1_41.gravity = 16
        v1_41.setPadding(0, com.oupao.wiz.MainActivity.sbH, 0, 0)
        v1_41.addView(com.oupao.wiz.MainActivity.mkArrow(this))
        com.oupao.wiz.MainActivity.movePage(v1_41, v5_160)
        val v2_74 = android.widget.LinearLayout.LayoutParams(-1, -2)
        v2_74.topMargin = com.oupao.wiz.Ui.dp(this, 0)
        v6_85.addView(v1_41, v2_74)
        // 搜索框（模块风格：圆角输入框，输入即过滤应用列表）
        val v5_159 = android.widget.EditText(this)
        v5_159.hint = "\u641c\u7d22\u5e94\u7528"
        v5_159.isSingleLine = true
        // ★ 必须显式设置 inputType：new EditText() 默认 TYPE_NULL
        v5_159.inputType = android.text.InputType.TYPE_CLASS_TEXT
        v5_159.textSize = 15.0f
        v5_159.setTextColor(com.oupao.wiz.Ui.textMain())
        v5_159.setHintTextColor(com.oupao.wiz.Ui.textSub())
        v5_159.background = com.oupao.wiz.Ui.bg(
            if (com.oupao.wiz.Ui.night()) 0x33FFFFFF else 0x12000000,
            com.oupao.wiz.Ui.dp(this, 12).toFloat()
        )
        com.oupao.wiz.Ui.pad(v5_159, 14, 10, 14, 10)
        val v2_75 = android.widget.LinearLayout.LayoutParams(-1, -2)
        v2_75.leftMargin = com.oupao.wiz.Ui.dp(this, 16)
        v2_75.rightMargin = com.oupao.wiz.Ui.dp(this, 16)
        v2_75.bottomMargin = com.oupao.wiz.Ui.dp(this, 8)
        v6_85.addView(v5_159, v2_75)
        com.oupao.wiz.MainActivity.sugSearch = v5_159
        val v5_161 = com.oupao.wiz.Ui.card(this)
        v6_85.addView(v5_161)
        com.oupao.wiz.MainActivity.sugAppCard = v5_161
        this.root!!.addView(v0_12, android.widget.LinearLayout.LayoutParams(-1, -1))
        com.oupao.wiz.MainActivity.sL!!.visibility = 0
        com.oupao.wiz.MainActivity.sU!!.visibility = 0
        com.oupao.wiz.MainActivity.sQ!!.visibility = 0
        (com.oupao.wiz.MainActivity.sM!!.layoutParams as android.view.ViewGroup.MarginLayoutParams).topMargin = 0
        val v6_7 = com.oupao.wiz.MainActivity.sTitle
        v6_7!!.setPadding(
            v6_7.paddingLeft, v6_7.paddingTop + com.oupao.wiz.MainActivity.sbH,
            v6_7.paddingRight, v6_7.paddingBottom
        )
        val v6_9 = android.widget.LinearLayout(this)
        v6_9.orientation = 0
        v6_9.gravity = 16
        v6_9.setPadding(0, com.oupao.wiz.MainActivity.sbH, 0, 0)
        v6_9.addView(com.oupao.wiz.MainActivity.sK!!)
        com.oupao.wiz.MainActivity.movePage(v6_9, com.oupao.wiz.MainActivity.sL!!)
        val v6_11 = android.widget.LinearLayout(this)
        v6_11.orientation = 0
        v6_11.gravity = 16
        v6_11.setPadding(0, com.oupao.wiz.MainActivity.sbH, 0, 0)
        v6_11.addView(com.oupao.wiz.MainActivity.mkArrow(this))
        val v6_13 = android.widget.LinearLayout(this)
        v6_13.orientation = 0
        v6_13.gravity = 16
        v6_13.setPadding(0, com.oupao.wiz.MainActivity.sbH, 0, 0)
        v6_13.addView(com.oupao.wiz.MainActivity.mkArrow(this))
        com.oupao.wiz.MainActivity.movePage(v6_13, com.oupao.wiz.MainActivity.sU!!)
        com.oupao.wiz.MainActivity.pg3!!.addView(v6_13, 0)
        val v6_14 = com.oupao.wiz.MainActivity.pg7
        val v5_16 = com.oupao.wiz.Ui.t(this, "\u5c4f\u5e55\u5e38\u4eae", 22.0f, com.oupao.wiz.Ui.textMain(), true)
        com.oupao.wiz.Ui.pad(v5_16, 8, 4, 18, 4)
        v6_14!!.addView(v5_16)
        val v1_5 = android.widget.LinearLayout(this)
        v1_5.orientation = 0
        v1_5.gravity = 16
        v1_5.setPadding(0, com.oupao.wiz.MainActivity.sbH, 0, 0)
        v1_5.addView(com.oupao.wiz.MainActivity.mkArrow(this))
        com.oupao.wiz.MainActivity.movePage(v1_5, v5_16)
        val v2_10 = android.widget.LinearLayout.LayoutParams(-1, -2)
        v2_10.topMargin = com.oupao.wiz.Ui.dp(this, 0)
        // 与其他子页一致：返回栏插到最上面（含状态栏高度），标题紧随其后
        v6_14.addView(v1_5, 0, v2_10)
        val v5_17 = com.oupao.wiz.Ui.card(this)
        v6_14.addView(v5_17)
        com.oupao.wiz.Ui.row(
            v5_17, "oupao_sug_keep",
            "\u4e34\u65f6\u5f00\u542f\u5168\u5c40\u5c4f\u5e55\u5e38\u4eae|\u70b9\u51fb\u534a\u6697\u7684\u5c4f\u5e55\u65f6\uff0c\u5efa\u8bae\u4e34\u65f6\u5f00\u542f\u5c4f\u5e55\u5e38\u4eae\uff0c\u606f\u5c4f\u540e\u6062\u590d"
        )
        // 功能页已全部由 CouiShell + Pages.kt 用 Compose 渲染
        // 固定应用页改为懒构建（ensurePins）：冷启动不再全量枚举应用，首帧更快
        com.oupao.wiz.MainActivity.initPages()
        com.oupao.wiz.MainActivity.wrapPages()
        com.oupao.wiz.MainActivity.initBgs()
        // 索引条 rail 随固定应用页懒构建，由 show(9) 负责挂载
        com.oupao.wiz.MainActivity.polishPages()
        com.oupao.wiz.MainActivity.logCenter = LogCenter(applicationContext)
        v4_170.addView(com.oupao.wiz.CouiShell.create(this), android.widget.FrameLayout.LayoutParams(-1, -1))
        com.oupao.wiz.`MA$W`.start()
        val v2_13 = com.oupao.wiz.MainActivity.openPage()
        if (v2_13 != 5) {
            if (v2_13 == 3) {
                com.oupao.wiz.MainActivity.buildMusic()
            }
        } else {
            com.oupao.wiz.MainActivity.buildLog()
        }
        com.oupao.wiz.MainActivity.show(v2_13)
        // 退出编辑器放开方向锁引起的重建：把页面切回去（一次性）
        if (com.oupao.wiz.MainActivity.retPage >= 0 &&
            com.oupao.wiz.MainActivity.retPage != v2_13
        ) {
            com.oupao.wiz.MainActivity.show(com.oupao.wiz.MainActivity.retPage)
        }
        com.oupao.wiz.MainActivity.retPage = -1
        com.oupao.wiz.MainActivity.inst = this
        com.oupao.wiz.MainActivity.regBack(this)
        // 编辑器里切过方向 → 界面已按新方向重建，这里自动把编辑器再打开
        if (com.oupao.wiz.MainActivity.posEditWanted) {
            val pb = com.oupao.wiz.MainActivity.pageBox
            if (pb != null) {
                // 延后一点，等 pageBox 量出高度
                pb.postDelayed(
                    object : Runnable {
                        override fun run() {
                            try {
                                // 先把页面切回切方向前那一页
                                val p = com.oupao.wiz.MainActivity.posPage
                                if (p >= 0 && p != com.oupao.wiz.MainActivity.cur) {
                                    com.oupao.wiz.MainActivity.show(p)
                                }
                                com.oupao.wiz.MainActivity.openPosEditor()
                            } catch (ignore: Throwable) {
                            }
                        }
                    }, 200
                )
            }
        }
        return
    }

    override fun onDestroy() {
        try {
            com.oupao.wiz.MainActivity.unregBack(this)
        } catch (__e_v0: Throwable) {
        }
        // 真退出（不是旋转重建）时把方向锁和"要重开编辑器"的标记清掉
        try {
            if (isFinishing) {
                com.oupao.wiz.MainActivity.posEditWanted = false
                com.oupao.wiz.MainActivity.posReqOrientation = -1
            }
        } catch (ignore: Throwable) {
        }
        com.oupao.wiz.MainActivity.diagRx = false
        if (com.oupao.wiz.MainActivity.inst === this) {
            // 诊断接收器 / 日志监听只在 Activity 销毁时注销（onLogVisibility 只 attach 不 detach）
            try {
                logCenter?.detach()
            } catch (ignore: Throwable) {
            }
            com.oupao.wiz.MainActivity.inst = null
        }
        super.onDestroy()
        return
    }

    override fun onNewIntent(p3: android.content.Intent) {
        var v2_4 = 0
        var v1_1: java.lang.StringBuilder? = null
        var v2_3: String? = null
        super.onNewIntent(p3)
        this.intent = p3
        try {
            // 4.0-4324：desk 模式已移除，只记 nav
            v1_1 = java.lang.StringBuilder()
            v1_1.append("onNewIntent nav=")
            v1_1.append(p3.getIntExtra("oupao_nav", -1))
            v2_3 = null
        } catch (__e_v3: Throwable) {
            return
        }
        v2_4 = -1
        com.oupao.wiz.MainActivity.dlog(v1_1.toString())
        run {
            val v0_3 = p3.getIntExtra("oupao_nav", -1)
            // 关键：先把切页动画的状态复位
            try {
                com.oupao.wiz.MainActivity.killPend()
                com.oupao.wiz.MainActivity.aPend = null
                com.oupao.wiz.MainActivity.aNext = com.oupao.wiz.MainActivity.cur
            } catch (ignore: Throwable) {
            }
            if (v0_3 < 0) {
                if (com.oupao.wiz.MainActivity.cur == 9) {
                    com.oupao.wiz.MainActivity.navTo(0)
                }
            } else {
                com.oupao.wiz.MainActivity.navTo(v0_3)
            }
        }
        return
    }

    override fun onResume() {
        var v0 = 0
        com.oupao.wiz.MainActivity.inst = this
        super.onResume()
        com.oupao.wiz.CouiShell.onLogVisibility(cur == 5, logCenter)
        try {
            v0 = com.oupao.wiz.MainActivity.navReq
        } catch (__e_v0: Throwable) {
            return
        }
        if (v0 != -1) {
            com.oupao.wiz.MainActivity.navReq = -1
            if (v0 != com.oupao.wiz.MainActivity.cur) {
                // 同 onNewIntent：复位切页动画状态，避免从残留的 aNext 页滑过来
                try {
                    com.oupao.wiz.MainActivity.killPend()
                    com.oupao.wiz.MainActivity.aPend = null
                    com.oupao.wiz.MainActivity.aNext = com.oupao.wiz.MainActivity.cur
                } catch (ignore: Throwable) {
                }
                com.oupao.wiz.MainActivity.navTo(v0)
            }
        }
        return
    }
}
