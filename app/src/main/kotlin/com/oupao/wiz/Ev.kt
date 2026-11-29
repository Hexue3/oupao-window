package com.oupao.wiz

/** Ev（广播事件分发） */
object Ev {
    @JvmField
    var cCfg: Int = 0

    @JvmField
    var cClone: Int = 0

    @JvmField
    var cClose: Int = 0

    @JvmField
    var cDiag: Int = 0

    @JvmField
    var cTool: Int = 0

    @JvmField
    var cUrl: Int = 0

    @JvmStatic
    fun actions(): Array<String> {
        val v0_1 = arrayOfNulls<String>(12)
        v0_1[0] = "com.oupao.wiz.CFG"
        v0_1[1] = "com.oupao.wiz.URL"
        v0_1[2] = "com.oupao.wiz.DIAG_REQ"
        v0_1[3] = "com.oupao.wiz.CLOSE"
        v0_1[4] = "com.oupao.wiz.CLONE"
        v0_1[5] = "com.oupao.wiz.TOOL"
        v0_1[6] = "com.oupao.wiz.PIN"
        v0_1[7] = "com.oupao.wiz.MODE"
        v0_1[8] = "com.oupao.wiz.SHOWMORE"
        v0_1[9] = "com.oupao.wiz.SOFT_REBOOT"
        v0_1[10] = "com.oupao.wiz.ZOOM"
        v0_1[11] = "com.oupao.wiz.MINI"
        @Suppress("UNCHECKED_CAST")
        return v0_1 as Array<String>
    }

    @JvmStatic
    fun dispatch(p2: String?, p3: android.content.Intent) {
        if (p2 != null) {
            // verbose：CFG 广播在用户每次切开关时都来一条，且 Cfg.apply 末尾已有
            // 汇总日志（"Cfg: 收到广播 ..."），这条属于重复信息。
            SLog.v(StringBuilder().append("Ev: ").append(p2).toString())
            if ("com.oupao.wiz.MINI" == p2) {
                // 3242 调试通道：把当前小窗转成迷你窗（走 ROM 自己的 maySwitchStateToMini）。
                //   adb shell am broadcast -a com.oupao.wiz.MINI
                try {
                    SLog.i("Ev: MINI -> 转迷你窗")
                    Hooks.miniRetry(0)
                } catch (t: Throwable) {
                    SLog.e("Ev: MINI 失败", t)
                }
                return
            }
            if ("com.oupao.wiz.ZOOM" == p2) {
                // 3241 调试通道：按包名**按顺序快速开小窗**（走的就是扇形菜单那条 FlyH.go）。
                //   adb shell am broadcast -a com.oupao.wiz.ZOOM \
                //       --es pkgs "com.android.settings,com.android.documentsui" --ei gap 120
                // 只用于真机验证「限制小窗数量 / 全屏→小窗过渡」，不影响正常使用。
                try {
                    val ps = p3.getStringExtra("pkgs")
                    var gap = p3.getIntExtra("gap", 250)
                    if (gap < 0) {
                        gap = 0
                    }
                    if (ps != null) {
                        val arr = ps.split(",".toRegex()).toTypedArray()
                        val cx = Cfg.sysContext()
                        val h = Hooks.main()
                        if (cx != null && h != null) {
                            for (i in arr.indices) {
                                val pk = arr[i].trim()
                                if (pk.length == 0) {
                                    continue
                                }
                                val delay = i.toLong() * gap
                                h.postDelayed({
                                    try {
                                        val it = cx.packageManager.getLaunchIntentForPackage(pk)
                                        if (it == null) {
                                            SLog.i("Ev: ZOOM 无启动 Intent " + pk)
                                            return@postDelayed
                                        }
                                        SLog.i("Ev: ZOOM 开小窗 " + pk)
                                        FlyH.go(it, pk)
                                    } catch (t: Throwable) {
                                        SLog.e("Ev: ZOOM 失败 " + pk, t)
                                    }
                                }, delay)
                            }
                        }
                    }
                } catch (t: Throwable) {
                    SLog.e("Ev: ZOOM 处理失败", t)
                }
                return
            }
            if ("com.oupao.wiz.SHOWMORE" == p2) {
                // App 进程请求「以面板形式立刻打开更多应用」→ 只有 system_server 能弹面板
                try {
                    if (android.os.Process.myUid() == 1000) {
                        MorePanel.show()
                        SLog.i("Ev: SHOWMORE -> 面板已弹出")
                    }
                } catch (t: Throwable) {
                    SLog.e("Ev: SHOWMORE 失败", t)
                }
                return
            }
            if ("com.oupao.wiz.CFG" == p2) {
                // 2848：App 侧把广播里的固定应用**同步写进自己那份私有副本**。
                //   否则 App 在拿不到 Global 时会回退到过期副本，再经 PIN 分支写回 Global
                //   → 面板重开就「复原成旧数据」（实测：同一份 len=129 被反复写回）。
                try {
                    val ks = arrayOf("oupao_fly_pins", "oupao_idx_pins")
                    for (k in ks) {
                        val v = p3.getStringExtra(k)
                        if (v != null && v.isNotEmpty()) {
                            Cfg.saveStr(k, v)
                        }
                    }
                } catch (ignore: Throwable) {
                }
                // 2856：**不能 return** —— 后面还有原有的 CFG 处理（气泡/开关状态刷新等），
                //   提前 return 会把它们全部截断。
            }
            if ("com.oupao.wiz.PINS_CHANGED" == p2) {
                // 2845：固定应用变了 → 三处界面统一重建
                try {
                    IdxBar.invalidate()
                } catch (ignore: Throwable) {
                }
                try {
                    MorePanel.refreshDelayed()
                } catch (ignore: Throwable) {
                }
                try {
                    if (MainActivity.pinsBuilt) {
                        Pins.build()
                        SLog.i("Ev: 固定应用变了 -> 已重建小窗版更多应用页")
                    }
                } catch (ignore: Throwable) {
                }
                SLog.i("Ev: PINS_CHANGED 三处刷新")
                return
            }
            // 4.0-4307：小窗模式已移除，MODE 广播（切换呼出方式）不再处理
            if ("com.oupao.wiz.PIN" == p2) {
                // 面板加减固定应用：由收到广播的进程（App）执行，和菜单管理页同一套逻辑
                val tag = p3.getStringExtra("tag")
                val op = p3.getStringExtra("op")
                if (tag != null) {
                    // 2846：按广播里带的 pinsKey 写**对应那一套**（三套互不影响）
                    var pinsKey = p3.getStringExtra("pinsKey")
                    if (pinsKey == null || pinsKey.isEmpty()) {
                        pinsKey = "oupao_fly_pins"
                    }
                    val cur = Cfg.pinsOf(pinsKey)
                    val next = if ("del" == op) Pins.del(cur, tag) else Pins.withAdd(cur, tag)
                    if (next != cur) {
                        Cfg.writePinsKey(pinsKey, next)
                        try {
                            // 只在列表真的变了、且固定应用页已构建时才重建（懒构建后它可能还没建）
                            if (MainActivity.pinsBuilt) Pins.build()
                        } catch (ignore: Throwable) {
                        }
                    }
                    SLog.i("Ev: PIN " + op + " " + tag)
                }
                return
            }
            if ("com.oupao.wiz.CLONE" != p2) {
                if ("com.oupao.wiz.TOOL" != p2) {
                    if ("com.oupao.wiz.CLOSE" != p2) {
                        if ("com.oupao.wiz.URL" != p2) {
                            if ("com.oupao.wiz.DIAG_REQ" != p2) {
                                cCfg = cCfg + 1
                                Cfg.apply(p3)
                            } else {
                                cDiag = cDiag + 1
                                Diag.onReq(p3)
                                return
                            }
                        } else {
                            cUrl = cUrl + 1
                            Sug.onWebUrl(p3.getStringExtra("url"))
                            return
                        }
                    } else {
                        cClose = cClose + 1
                        SLog.i("FlyClose: 收到 CLOSE 广播")
                        Hooks.doClose()
                        return
                    }
                } else {
                    cTool = cTool + 1
                    Tools.fireFrom(p3)
                    return
                }
            } else {
                cClone = cClone + 1
                CloneK.handle(p3)
                return
            }
        }
        return
    }

    @JvmStatic
    fun it(p2: String): android.content.Intent {
        return android.content.Intent(p2).setPackage("android")
    }

    @JvmStatic
    fun send(p1: android.content.Intent) {
        val v0 = Cfg.ctx
        if (v0 != null) {
            v0.sendBroadcast(p1)
        }
        return
    }

    @JvmStatic
    fun stat(): String {
        return StringBuilder().append("Ev: CFG=").append(cCfg).append(" URL=").append(cUrl)
            .append(" CLONE=").append(cClone).append(" TOOL=").append(cTool)
            .append(" CLOSE=").append(cClose).append(" DIAG=").append(cDiag).toString()
    }
}
