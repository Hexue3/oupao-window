package com.oupao.wiz

class FlyBar {
    companion object {
        private var lastC: android.view.ViewGroup? = null
        private var lastS: Int = 0

        @JvmField
        var origBg: android.graphics.drawable.Drawable? = null

        private var refs: java.util.ArrayList<*>? = null
        private var missLogged: Boolean = false

        @JvmStatic
        fun apply(p10: android.view.View?) {
            try {
                if (p10 == null) return
                val v1 = p10.rootView ?: return
                var v3_0: Any? = Rt.get(v1, "mFloatIconListAnimationLayout")
                // C16 兼容：这个字段不一定挂在 root 上，也可能整棵树里只能按类名找
                if (v3_0 !is android.view.View && v1 !== p10) {
                    v3_0 = Rt.get(p10, "mFloatIconListAnimationLayout")
                }
                if (v3_0 !is android.view.View) {
                    v3_0 = findIconList(v1)
                }
                if (v3_0 !is android.view.View) {
                    v3_0 = findIconList(p10)
                }
                if (v3_0 !is android.view.View) {
                    logMissOnce(v1, p10)
                    return
                }
                val v3_1 = v3_0
                val v4_0 = v3_1.parent
                if (v4_0 !is android.view.ViewGroup) return
                val v4_1 = v4_0
                remember(v4_1)

                var v6 = 0
                if (!Cfg.flyUi() || !Cfg.flyUiBar()) {
                    // :cond_7a 开关关 → 还原
                    lastS = 0
                    lastC = null
                    v3_1.visibility = 0
                    exitBar(v4_1)
                    v6 = -1
                } else {
                    var v5_2: Any? = Rt.get(v3_1, "mState")
                    if (v5_2 !is Int) {
                        v5_2 = Rt.get(v1, "mState")
                    }
                    if (v5_2 !is Int) {
                        v5_2 = Rt.get(p10, "mState")
                    }
                    if (v5_2 is Int) {
                        v6 = v5_2
                    }
                    val enter: Boolean
                    if (v6 and 1 != 0) {
                        enter = true                     // :goto_61 ENTER
                    } else if (v6 and 2 != 0) {
                        enter = false                    // :goto_6e EXIT
                    } else {
                        if (lastC === v4_1) return   // :cond_48
                        var v8_2 = 0
                        var v5_5: Any? = Rt.get(v1, "mCurrentMode")
                        if (v5_5 !is Int) {
                            v5_5 = Rt.get(p10, "mCurrentMode")
                        }
                        if (v5_5 !is Int) {
                            v5_5 = Rt.get(v3_1, "mCurrentMode")
                        }
                        if (v5_5 is Int) {
                            v8_2 = v5_5
                        }
                        enter = v8_2 == 4
                    }
                    if (enter) {
                        lastS = 1
                        lastC = v4_1
                        v3_1.visibility = 4
                        enterBar(v4_1)
                    } else {
                        lastS = 0
                        lastC = v4_1
                        v3_1.visibility = 0
                        exitBar(v4_1)
                    }
                }
                SLog.i("FlyBar ST=$v6 -> $lastS")
            } catch (_: Throwable) {
            }
        }

        /** C16 兼容：按类名在 View 树里找 FloatIconListAnimationLayout（字段名/挂点可能不同） */
        private fun findIconList(p0: android.view.View?): android.view.View? {
            try {
                if (p0 == null) return null
                if (p0.javaClass.name.endsWith("FloatIconListAnimationLayout")) return p0
                if (p0 !is android.view.ViewGroup) return null
                val v1 = p0
                val v2 = v1.childCount
                var v3 = 0
                while (v3 < v2 && v3 < 64) {
                    val v4 = findIconList(v1.getChildAt(v3))
                    if (v4 != null) return v4
                    v3++
                }
            } catch (_: Throwable) {
            }
            return null
        }

        private fun logMissOnce(p0: android.view.View?, p1: android.view.View?) {
            if (missLogged) return
            missLogged = true
            try {
                SLog.i(
                    "FlyBar miss iconList root=" +
                        (if (p0 == null) "null" else p0.javaClass.name) + " self=" +
                        (if (p1 == null) "null" else p1.javaClass.name)
                )
            } catch (_: Throwable) {
            }
        }

        @JvmStatic
        fun enterBar(p3: android.view.ViewGroup?) {
            try {
                if (p3 != null) {
                    if (origBg == null) {
                        origBg = p3.background
                    }
                    p3.background = null
                    FlyLine.add(p3)
                }
            } catch (_: Throwable) {
                return
            }
        }

        @JvmStatic
        fun exitBar(p2: android.view.ViewGroup?) {
            try {
                if (p2 != null) {
                    FlyLine.remove(p2)
                    val v0 = origBg
                    if (v0 != null) {
                        p2.background = v0
                    }
                }
            } catch (_: Throwable) {
                return
            }
        }

        @JvmStatic
        fun install(p7: ClassLoader?) {
            var v0_2: Class<*>? = null
            var isC16 = false
            try {
                SLog.i("FlyBar install ENTER")
                v0_2 = Rt.cls(p7, "com.android.server.wm.floathandle.FloatHandleView")
                // 4122：C16（SystemUI 16.00.14）的浮动柄在 com.oplus.zoom.ui.floathandle 包。
                // C17 类找不到时走 C16 分支 —— 两套 ROM 只会命中其一。
                if (v0_2 == null) {
                    v0_2 = Rt.cls(p7, "com.oplus.zoom.ui.floathandle.FloatHandleView")
                    if (v0_2 != null) isC16 = true
                }
            } catch (e: Throwable) {
                SLog.e("FlyBar install EX", e)
                return
            }
            if (v0_2 != null) {
                SLog.i("FlyBar FloatHandleView FOUND c16=$isC16")
            }
            if (isC16) {
                // C16：没有图标列表 UI，贴边(MODE_HALF=4)就是浮标半推出屏外。
                // hook updateIconStyle（每次浮标内容/模式变化都走）由 FlyBar$C16
                // 隐浮标 + 在容器上画 FlyLine 竖线。
                if (v0_2 != null) {
                    val v1_u = Rt.methodByName(v0_2, "updateIconStyle", 2)
                    if (v1_u != null) {
                        if (XBridge.hookMethod(v1_u, `FlyBar$C16`()) != null) {
                            SLog.i("FlyBar C16 updateIconStyle = OK")
                        } else {
                            SLog.i("FlyBar C16 updateIconStyle = NULL")
                        }
                    }
                    val v1_r = Rt.methodByName(v0_2, "refreshFloatHandleView", 2)
                    if (v1_r != null) {
                        if (XBridge.hookMethod(v1_r, `FlyBar$C16`()) != null) {
                            SLog.i("FlyBar C16 refresh = OK")
                        } else {
                            SLog.i("FlyBar C16 refresh = NULL")
                        }
                    }
                    val v1_g = Rt.methodByName(v0_2, "getView", 0)
                    if (v1_g != null) {
                        XBridge.hookMethod(v1_g, `FlyBar$C16`())
                        SLog.i("FlyBar C16 getView = OK")
                    }
                }
                return
            }
            if (v0_2 != null) {
                val v1_3 = Rt.methodByName(v0_2, "updateForMultiIconReduce", 2)
                if (v1_3 != null) {
                    XBridge.hookMethod(v1_3, `FlyBar$C10`())
                    SLog.i("FlyBar HOOK reduce = OK")
                }
            }
            if (v0_2 != null) {
                val v1_6 = Rt.methodByName(v0_2, "setCurrentMode", 1)
                if (v1_6 != null) {
                    XBridge.hookMethod(v1_6, `FlyBar$C11`())
                    SLog.i("FlyBar HOOK mode = OK")
                }
            }
            if (v0_2 != null) {
                val v1_9 = Rt.methodByName(v0_2, "refreshFloatHandleView", 2)
                if (v1_9 != null) {
                    val v3_0: String
                    v3_0 = if (XBridge.hookMethod(v1_9, `FlyBar$C3`()) == null) {
                        "FlyBar HOOK refresh = NULL"
                    } else {
                        "FlyBar HOOK refresh = OK"
                    }
                    SLog.i(v3_0)
                }
            }
            val v0_4 = Rt.cls(p7, "com.android.server.wm.floathandle.FloatIconListAnimationLayout")
            if (v0_4 != null) {
                val v1_12 = Rt.methodByName(v0_4, "animateToStacking", 0)
                if (v1_12 != null) {
                    val v3_1: String
                    v3_1 = if (XBridge.hookMethod(v1_12, `FlyBar$C1`()) == null) {
                        "FlyBar HOOK stacking = NULL"
                    } else {
                        "FlyBar HOOK stacking = OK"
                    }
                    SLog.i(v3_1)
                }
                val v1_14 = Rt.methodByName(v0_4, "animateToExpand", 0)
                if (v1_14 != null) {
                    val v3_2: String
                    v3_2 = if (XBridge.hookMethod(v1_14, `FlyBar$C2`()) == null) {
                        "FlyBar HOOK expand = NULL"
                    } else {
                        "FlyBar HOOK expand = OK"
                    }
                    SLog.i(v3_2)
                }
            }
        }

        @JvmStatic
        fun refreshAll() {
            val v0: java.util.ArrayList<*>? = try {
                refs
            } catch (_: Throwable) {
                return
            }
            if (v0 != null) {
                var v1 = 0
                while (v1 < v0.size) {
                    val v4_0 = (v0[v1] as java.lang.ref.WeakReference<*>).get()
                    if (v4_0 != null) {
                        apply(v4_0 as android.view.ViewGroup)
                    }
                    v1++
                }
            }
        }

        private fun remember(p5: android.view.ViewGroup?) {
            // 2906fix：原来写成「refs 非空就换成新空表」，导致列表永远只有一个元素
            // → refreshAll() 只处理最后一个容器，多个窗口/实例下开关只有最后一个生效。
            // 顺带把可能死循环的 while 换成倒序遍历 + 去重 + 清弱引用。
            try {
                if (p5 == null) {
                    return
                }
                if (refs == null) {
                    refs = java.util.ArrayList<Any?>()
                }
                @Suppress("UNCHECKED_CAST")
                val list = refs as java.util.ArrayList<Any?>
                for (i in list.size - 1 downTo 0) {
                    val o = (list[i] as java.lang.ref.WeakReference<*>).get()
                    if (o == null) {
                        list.removeAt(i)
                        continue
                    }
                    if (o === p5) {
                        return
                    }
                }
                list.add(java.lang.ref.WeakReference(p5))
            } catch (_: Throwable) {
            }
        }

        @JvmStatic
        fun sync(p1: android.view.View?) {
            apply(p1)
        }
    }
}
