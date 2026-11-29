package com.oupao.wiz

class Cap {

    companion object {
        private var sCornerLogged = false

        @JvmField
        var sHit: Int = 0

        private var sLogged = false

        /** 隐藏三点时整块顶部要藏掉的 11 个 id（原 hideTop 的列表，顺序不变） */
        private val TOP_IDS = intArrayOf(
            201458095, 201458127, 201458111, 201458191, 201458207, 201458223,
            201458031, 201458015, 201458047, 201458063, 201458079
        )

        /** hideTop 藏过的 view 的原 alpha / visibility；自由态/关闭隐藏三点时精确还原 */
        private val sTopAlpha: MutableMap<android.view.View, Float> =
            java.util.Collections.synchronizedMap(java.util.WeakHashMap<android.view.View, Float>())

        private val sTopVis: MutableMap<android.view.View, Int> =
            java.util.Collections.synchronizedMap(java.util.WeakHashMap<android.view.View, Int>())

        /** 三点整体上移量（18dp @3.5 ≈ 62px，caption 局部坐标） */
        private const val DOTS_UP_PX = 62

        /** 需要跟着一起上移的触区字段 */
        private val SHIFT_REGION_FIELDS = arrayOf(
            "mHandleButtonRegion", "mTopHandleMoveRegion"
        )

        /** 触区原始值（按 Rect 对象缓存，避免每次 offset 累加） */
        private val sRegBase: MutableMap<android.graphics.Rect, android.graphics.Rect> =
            java.util.Collections.synchronizedMap(java.util.WeakHashMap<android.graphics.Rect, android.graphics.Rect>())

        /** 该 caption 当前是否已经上移过（状态不变就不重复改触区/重建） */
        private val sDotsUp: MutableMap<Any, Boolean> =
            java.util.Collections.synchronizedMap(java.util.WeakHashMap<Any, Boolean>())

        /** 还原时必须真正可见的三点本体（ROM 记录时可能正好是 alpha=0 的动画帧） */
        private val DOTS_VISIBLE_IDS = intArrayOf(
            201458095, // mSimpleModeFrame
            201458127, // mControlView
            201458191, 201458207, 201458223 // 三个椭圆
        )

        @JvmStatic
        fun cornerOff(p6: Any?) {
            try {
                if (Cfg.cornerOff() && p6 != null) {
                    val v0_5 = Rt.callLoose(p6, "cornerParams", null)
                    if (v0_5 != null) {
                        val v1_0 = arrayOf<Any?>(0f)
                        Rt.callLoose(v0_5, "eColorA", v1_0)
                        Rt.callLoose(v0_5, "alphaMultiplier", v1_0)
                        if (!sCornerLogged) {
                            sCornerLogged = true
                            SLog.i("Cap: 已清零小窗角缩放手柄")
                        }
                    }
                }
            } catch (t: Throwable) {
            }
        }

        private fun hideOne(p2: android.view.View, p3: Int) {
            val v0 = p2.findViewById<android.view.View>(p3)
            if (v0 != null) {
                if (!sTopAlpha.containsKey(v0)) {
                    sTopAlpha[v0] = v0.alpha
                    sTopVis[v0] = v0.visibility
                }
                v0.alpha = 0f
                v0.visibility = android.view.View.INVISIBLE
                sHit = sHit + 1
            }
        }

        /** 关闭「隐藏小窗顶部三个点」时，把 hideTop 藏过的顶部 view 精确还原 */
        private fun restoreTop(p2: android.view.View) {
            for (id in TOP_IDS) {
                val v = p2.findViewById<android.view.View>(id) ?: continue
                val a = sTopAlpha.remove(v)
                val vis = sTopVis.remove(v)
                if (a != null) v.alpha = a
                if (vis != null) v.visibility = vis
            }
            // 三个椭圆可能是在 ROM 淡入过程中被记录的（alpha=0），精确还原会看不见；
            // 这里只对三点本体强制可见，按钮/背景仍按原值。
            for (id in DOTS_VISIBLE_IDS) {
                val v = p2.findViewById<android.view.View>(id)
                if (v != null) {
                    v.alpha = 1f
                    v.visibility = android.view.View.VISIBLE
                }
            }
        }

        /**
         * 三个点整体上移：只动 simple 模式的容器和它的两个命中区，
         * 改完调用 updateTouchableRegion 重建输入 Region，保证点得到。
         */
        private fun applyDotsUp(cap: android.view.View, up: Boolean) {
            val cur = sDotsUp[cap]
            val changed = cur == null || cur != up
            if (changed) {
                sDotsUp[cap] = up
            }
            // 两套顶部模式都要移：toolbar 的“…”和 simple 的三椭圆。
            setDotsUpTranslation(cap, up)
            if (changed) {
                val c = cap
                val u = up
                cap.postDelayed({ setDotsUpTranslation(c, u) }, 200L)
                cap.postDelayed({ setDotsUpTranslation(c, u) }, 600L)
            }
            if (!changed) {
                return
            }
            val mgr = Rt.get(cap, "mFlexibleCaptionViewRegionMgr") ?: return
            for (name in SHIFT_REGION_FIELDS) {
                val o = Rt.get(mgr, name)
                if (o !is android.graphics.Rect) {
                    continue
                }
                val r = o
                var base = sRegBase[r]
                if (base == null) {
                    base = android.graphics.Rect(r)
                    sRegBase[r] = base
                }
                r.set(base)
                if (up) {
                    r.offset(0, -DOTS_UP_PX)
                }
            }
            try {
                Rt.callNoArg(cap, "updateTouchableRegion")
            } catch (ignore: Throwable) {
            }
        }

        private fun setDotsUpTranslation(cap: android.view.View, up: Boolean) {
            val ty = if (up) -DOTS_UP_PX.toFloat() else 0f
            val toolbar = cap.findViewById<android.view.View>(201457999)
            val simple = cap.findViewById<android.view.View>(201458095)
            if (toolbar != null) {
                toolbar.translationY = ty
            }
            if (simple != null) {
                simple.translationY = ty
            }
        }

        @JvmStatic
        fun hideTop(p6: Any?) {
            try {
                // 闸门由调用方（applyTop）负责：功能关时只在 capClean 开时调到这里；
                // 双模式便捷也要能藏，所以这里不能再自带 capClean 判断。
                if (p6 is android.view.View) {
                    sHit = 0
                    for (id in TOP_IDS) {
                        hideOne(p6, id)
                    }
                    if (!sLogged) {
                        sLogged = true
                        SLog.i("Cap: 已隐藏小窗顶部把手/三个点")
                    }
                }
            } catch (t: Throwable) {
            }
        }

        /**
         * 顶部三点的最终决策（Flyme 小窗开启时使用）：
         *  - 功能关：完全沿用原 capClean 行为；
         *  - capClean 开（双模式无关）：整块顶部藏掉，内容完全上移；
         *  - capClean 关 + 双模式开：便捷藏三点、自由恢复系统默认（显示三点）；
         *  - capClean 关 + 双模式关：原生自己管，只恢复我们自己藏过的。
         */
        @JvmStatic
        fun applyTop(p6: Any?) {
            if (p6 !is android.view.View) {
                return
            }
            // 有些回调传入的 caption 不是真正持有顶部 view 的那个实例；
            // 找不到 id 就换用 Hooks.sCaption（实际显示三点的 caption）。
            var vCap: android.view.View? = p6
            if (vCap!!.findViewById<android.view.View>(201458095) == null &&
                vCap.findViewById<android.view.View>(201457999) == null
            ) {
                val sc = Hooks.sCaption
                if (sc is android.view.View &&
                    (sc.findViewById<android.view.View>(201458095) != null ||
                        sc.findViewById<android.view.View>(201457999) != null)
                ) {
                    vCap = sc
                }
            }
            val flyme: Boolean
            val clean: Boolean
            val dual: Boolean
            try {
                flyme = Cfg.flymeWin()
                clean = Cfg.capClean()
                dual = Cfg.dualMode()
            } catch (t: Throwable) {
                return
            }
            if (!flyme) {
                // 功能关：保持原 capClean 行为（开 → 藏；关 → 不动）
                if (sDotsUp.containsKey(vCap)) {
                    applyDotsUp(vCap!!, false)
                }
                if (clean) {
                    hideTop(vCap)
                }
                return
            }
            if (clean) {
                hideTop(vCap)
                applyDotsUp(vCap!!, false)
                return
            }
            // 功能开、隐藏三点关：便捷藏整块顶部；自由/判断不出 → 精确还原
            if (dual && HandBar.isConvenient(vCap)) {
                hideTop(vCap)
                applyDotsUp(vCap!!, false)
                return
            }
            restoreTop(vCap!!)
            applyDotsUp(vCap, true)
        }

        /**
         * 开关变化后立刻刷新当前小窗的顶部：隐藏三点 / 恢复三点 / 重算留白。
         * 必须在主线程调用（Cfg.apply 里已 post）。
         */
        @JvmStatic
        fun refreshNow() {
            val cap = Hooks.sCaption ?: return
            applyTop(cap)
            try {
                val task = Rt.get(cap, "mTask")
                if (task != null) {
                    Rt.callLoose(cap, "relayout", arrayOf<Any?>(task))
                }
            } catch (ignore: Throwable) {
            }
        }

        @JvmStatic
        fun install(p6: ClassLoader?) {
            // 段1：角手柄参数（Hook 11 → onCornerSetup）
            try {
                val c = Rt.cls(p6, "com.android.server.wm.FlexibleTaskIndicatorWindowManager")
                if (c != null) {
                    val m = Rt.methodByName(c, "setupCornerParams", 1)
                    if (m != null) {
                        XBridge.hookMethod(m, Hook(11))
                        SLog.i("Cap: setupCornerParams 已挂钩")
                    }
                }
            } catch (t: Throwable) {
                SLog.e("Cap: 角手柄挂钩异常", t)
            }

            // 段2：角参数 alpha 复位（Hook 12/13 → onCornerAlpha）
            try {
                val c = Rt.cls(
                    p6,
                    "com.android.server.wm.FlexibleTaskIndicatorWindowManager\$IndicatorParamBuilder\$CornerParams"
                )
                if (c != null) {
                    val m1 = Rt.methodByName(c, "alphaMultiplier", 1)
                    if (m1 != null) {
                        XBridge.hookMethod(m1, Hook(12))
                        SLog.i("Cap: alphaMultiplier 已挂钩")
                    }
                    val m2 = Rt.methodByName(c, "eColorA", 1)
                    if (m2 != null) {
                        XBridge.hookMethod(m2, Hook(13))
                        SLog.i("Cap: eColorA 已挂钩")
                    }
                }
            } catch (t: Throwable) {
                SLog.e("Cap: 角参数挂钩异常", t)
            }

            // 段3：顶部把手/控制层可见性（Hook 9/10/14）
            try {
                val c = Rt.cls(p6, "com.android.server.wm.FlexibleCaptionView")
                if (c != null) {
                    val m0 = Rt.methodByName(c, "updateFlexibleTaskCaptionVisible", 2)
                    if (m0 != null) {
                        XBridge.hookMethod(m0, Hook(9))
                        SLog.i("Cap: updateFlexibleTaskCaptionVisible 已挂钩")
                    }
                    val m1 = Rt.methodByName(c, "updateControlViewVisible", 1)
                    if (m1 != null) {
                        XBridge.hookMethod(m1, Hook(10))
                        SLog.i("Cap: updateControlViewVisible 已挂钩")
                        val rest = arrayOf(
                            arrayOf("updateControlEllipseAlpha", "0"), arrayOf("onLayout", "5"),
                            arrayOf("startTopBarAnimation", "0"), arrayOf("updateThreeButtonVisibility", "1"),
                            arrayOf("onAttachedToWindow", "0"), arrayOf("showCaptionViewWithAnim", "0")
                        )
                        for (r in rest) {
                            val mm = Rt.methodByName(c, r[0], r[1].toInt())
                            if (mm != null) {
                                XBridge.hookMethod(mm, Hook(9))
                                SLog.i("Cap: " + r[0] + " 已挂钩")
                            }
                        }
                    }
                    val m2 = Rt.methodByName(c, "updateCaptionViewFocusChange", 1)
                    if (m2 != null) {
                        XBridge.hookMethod(m2, Hook(14))
                        SLog.i("Cap: updateCaptionViewFocusChange 已挂钩")
                    }
                }
            } catch (t: Throwable) {
                SLog.e("Cap: 标题层挂钩异常", t)
            }

            // 段4：顶部单击（Hook 15）
            try {
                val c = Rt.cls(p6, "com.android.server.wm.FlexibleCaptionView")
                if (c != null) {
                    val m = Rt.methodByName(c, "onSingleTapUp", 2)
                    if (m != null) {
                        XBridge.hookMethod(m, Hook(15))
                        SLog.i("Cap: onSingleTapUp(顶部点击) 已挂钩")
                    }
                }
            } catch (t: Throwable) {
                SLog.e("Cap: 顶部点击挂钩异常", t)
            }

            // 段5：★关闭角落拖拽缩放的关键 hook（Hook 16 → onCornerFlag）
            try {
                val c = Rt.cls(p6, "com.android.server.wm.FlexibleCaptionViewTouchRegionMgr")
                if (c != null) {
                    val m = Rt.methodByName(c, "getFlexibleTaskActionFlag", 3)
                    if (m != null) {
                        XBridge.hookMethod(m, Hook(16))
                        SLog.i("Cap: getFlexibleTaskActionFlag(角缩放) 已挂钩")
                    }
                    // 4327：同一条链路的 BottomTouch 入口也拦一次左右边缘缩放（5/7）
                    val mb = Rt.methodByName(c, "getFlexibleTaskActionFlagBottomTouch", 3)
                    if (mb != null) {
                        XBridge.hookMethod(mb, XMH.after { p ->
                            runCatching {
                                if (!Cfg.noSideDrag()) return@after
                                val f = (p.result as? Integer)?.toInt() ?: return@after
                                if (f == 5 || f == 7) p.setResult(java.lang.Integer.valueOf(0))
                            }
                        })
                        SLog.i("Cap: getFlexibleTaskActionFlagBottomTouch 已挂钩")
                    }
                }
            } catch (t: Throwable) {
                SLog.e("Cap: 角缩放判定挂钩异常", t)
            }

            // 段6：小窗菜单（Hook 17）
            try {
                val c = Rt.cls(p6, "com.android.server.wm.FlexibleTaskController")
                if (c != null) {
                    val m = Rt.methodByName(c, "setFlexibleMenuShowing", 1)
                    if (m != null) {
                        XBridge.hookMethod(m, Hook(17))
                        SLog.i("Cap: setFlexibleMenuShowing(小窗菜单) 已挂钩")
                    }
                }
            } catch (t: Throwable) {
                SLog.e("Cap: 小窗菜单挂钩异常", t)
            }
        }
    }
}
