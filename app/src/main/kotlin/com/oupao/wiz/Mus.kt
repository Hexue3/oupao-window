package com.oupao.wiz

/** Mus（音乐应用扫描/选择） */
class Mus {
    companion object {
        @JvmStatic
        fun addCustom(
            p9: android.content.pm.PackageManager,
            p10: java.util.ArrayList<String>,
            p11: java.util.ArrayList<String>
        ) {
            val v0_2: String?
            try {
                v0_2 = Cfg.getStr("oupao_music_custom", "")
            } catch (__e_v0: Throwable) {
                return
            }
            if (v0_2 != null && v0_2.length > 0) {
                val v0_1 = v0_2.split("\n".toRegex()).toTypedArray()
                val v1_1 = v0_1.size
                var v2 = 0
                while (v2 < v1_1) {
                    val v3_1 = v0_1[v2].trim()
                    if (v3_1.length > 0 && !isHid(p9, v3_1) && !p10.contains(v3_1) &&
                        p9.getLaunchIntentForPackage(v3_1) != null
                    ) {
                        p10.add(v3_1)
                        p11.add(label(p9, v3_1))
                    }
                    v2++
                }
            }
            return
        }

        @JvmStatic
        fun cand(): Array<String> {
            val v0_1 = arrayOfNulls<String>(15)
            v0_1[0] = "com.kugou.android"
            v0_1[1] = "com.netease.cloudmusic"
            v0_1[2] = "com.tencent.qqmusic"
            v0_1[3] = "cn.kuwo.player"
            v0_1[4] = "com.spotify.music"
            v0_1[5] = "com.google.android.apps.youtube.music"
            v0_1[6] = "com.ximalaya.ting.android"
            v0_1[7] = "com.tencent.karaoke"
            v0_1[8] = "com.heytap.music"
            v0_1[9] = "com.oppo.music"
            v0_1[10] = "com.miui.player"
            v0_1[11] = "com.android.music"
            v0_1[12] = "com.soundcloud.android"
            v0_1[13] = "com.apple.android.music"
            v0_1[14] = "com.ting.mp3.android"
            @Suppress("UNCHECKED_CAST")
            return v0_1 as Array<String>
        }

        @JvmStatic
        fun isHid(p3: android.content.pm.PackageManager, p4: String): Boolean {
            val v0_3: String
            val v0_4: String
            try {
                v0_3 = Cfg.getStr("oupao_music_hidden", "")
                v0_4 = Cfg.getStr("oupao_music_custom_hid", "")
            } catch (__e_v0: Throwable) {
                return false
            }
            // 两个键都算隐藏：内置隐藏 + 手动添加后被移除的
            if (MusTxt.has(v0_3, p4)) {
                return true
            }
            if (MusTxt.has(v0_4, p4)) {
                return true
            }
            return false
        }

        @JvmStatic
        fun isMusic(p2: String): Boolean {
            if (!p2.contains("音乐")) {
                if (!p2.contains("Music")) {
                    if (!p2.contains("music")) {
                        if (!p2.contains("随身听")) {
                            return false
                        } else {
                            return true
                        }
                    } else {
                        return true
                    }
                } else {
                    return true
                }
            } else {
                return true
            }
        }

        @JvmStatic
        fun label(p3: android.content.pm.PackageManager, p4: String): String {
            val v0_0: android.content.pm.ApplicationInfo
            try {
                v0_0 = p3.getApplicationInfo(p4, 0)
            } catch (__e_v0: Throwable) {
                return p4
            }
            return java.lang.String.valueOf(p3.getApplicationLabel(v0_0))
        }

        @JvmStatic
        fun pick(): String? {
            val v0_5: String?
            try {
                v0_5 = Cfg.getStr("oupao_music_pkg", "")
            } catch (__e_v0: Throwable) {
                return null
            }
            if (v0_5 != null && v0_5.length > 0) {
                return v0_5
            }
            val v0_1 = Cfg.getStr("oupao_music_list", "")
            if (v0_1 != null) {
                val v1_2 = v0_1.indexOf("|")
                if (v1_2 > 0) {
                    return v0_1.substring(0, v1_2)
                }
            }
            // 兜底：还没在音乐页点选过任何应用时，用扫到的第一个可用音乐应用。
            // （原来返回 null，使得音乐气泡建议根本不会出现）
            try {
                var ctx = Sug.ctx
                if (ctx == null) {
                    ctx = Cfg.sysContext()
                }
                if (ctx != null) {
                    val pkgs = java.util.ArrayList<String>()
                    val labels = java.util.ArrayList<String>()
                    val pm = ctx.packageManager
                    scanCand(pm, pkgs, labels)
                    scanLabel(pm, pkgs, labels)
                    for (i in pkgs.indices) {
                        val pk = java.lang.String.valueOf(pkgs[i])
                        if (pk != null && pk.length > 0 && pm.getLaunchIntentForPackage(pk) != null) {
                            return pk
                        }
                    }
                }
            } catch (ignore: Throwable) {
            }
            return null
        }

        @JvmStatic
        fun scanCand(
            p8: android.content.pm.PackageManager,
            p9: java.util.ArrayList<String>,
            p10: java.util.ArrayList<String>
        ) {
            val v0: Array<String>
            val v1: Int
            var v2: Int
            try {
                addCustom(p8, p9, p10)
                v0 = cand()
                v1 = v0.size
                v2 = 0
            } catch (__e_v0: Throwable) {
                return
            }
            while (v2 < v1) {
                val v3 = v0[v2]
                if (!isHid(p8, v3) && !p9.contains(v3) && p8.getLaunchIntentForPackage(v3) != null) {
                    p9.add(v3)
                    p10.add(label(p8, v3))
                }
                v2++
            }
            return
        }

        @JvmStatic
        fun scanLabel(
            p9: android.content.pm.PackageManager,
            p10: java.util.ArrayList<String>,
            p11: java.util.ArrayList<String>
        ) {
            val v0_1: List<*>?
            try {
                v0_1 = p9.getInstalledApplications(0)
            } catch (__e_v0: Throwable) {
                return
            }
            if (v0_1 != null) {
                val v1 = v0_1.size
                var v2 = 0
                while (v2 < v1) {
                    val v3_1 = v0_1[v2] as? android.content.pm.ApplicationInfo
                    if (v3_1 != null) {
                        val v4 = v3_1.packageName
                        if (v4 != null && !p10.contains(v4) && !isHid(p9, v4)) {
                            try {
                                val v6_1 = java.lang.String.valueOf(p9.getApplicationLabel(v3_1))
                                if (isMusic(v6_1)) {
                                    p10.add(v4)
                                    p11.add(v6_1)
                                }
                            } catch (__io: Throwable) {
                            }
                        }
                    }
                    v2++
                }
            }
            return
        }
    }
}
