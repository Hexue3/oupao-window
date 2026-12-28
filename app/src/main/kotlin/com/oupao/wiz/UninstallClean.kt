package com.oupao.wiz

import com.oupao.wiz.ocr.BuildConfig

import android.content.Context
import android.provider.Settings
import android.util.Log
import java.io.File

/**
 * 名称：UninstallClean —— 模块 App 被卸载时的本地残留清理
 *
 * 进程/调用方：system_server（Rx 收到 ACTION_PACKAGE_REMOVED，data=package:包名）
 * 关键点：配置不在 App 私有目录（卸载会清），而在 /data/system/oupao_cfg、Settings 的 oupao_* 键、
 *         persist.oupao.* 属性里 —— 卸载 App 不会动它们，重装后旧配置会「复活」。
 *         所以在卸载那一刻（模块还挂在 system_server 里）一次性清干净：
 *         文件 / Settings 键 / 属性 三样都清，不留残留。
 *         清完把 [dead] 置位 —— 模块还在内存里，不挡住写的话下一轮刷新又会把文件写回来。
 */
object UninstallClean {

    /** 已卸载：Cfg 写文件 / SLog 落盘 / Settings 写入 一律停手（模块随下次重启自然消失） */
    @JvmField
    @Volatile
    var dead = false

    /** 诊断日志走 android.util.Log：此时 SLog 已经停写 */
    private const val TAG = "OupaoClean"

    @JvmStatic
    fun onPackageRemoved(ctx: Context?, pkg: String?) {
        if (pkg != BuildConfig.APPLICATION_ID) return
        dead = true
        Log.i(TAG, "卸载清理开始 pkg=" + pkg)
        val a = runCatching { cleanFiles() }.getOrElse { Log.i(TAG, "cleanFiles 异常 " + it); -1 }
        val b = runCatching { cleanSettings(ctx) }.getOrElse { Log.i(TAG, "cleanSettings 异常 " + it); -1 }
        val c = runCatching { cleanProps() }.getOrElse { Log.i(TAG, "cleanProps 异常 " + it); -1 }
        Log.i(TAG, "卸载清理完成 files=" + a + " settings=" + b + " props=" + c)
    }

    /** /data/system 下所有 oupao* 文件/目录：oupao_cfg、oupao.log*、oupao_diag、oupao_contacts、图标缓存… */
    private fun cleanFiles(): Int {
        val dir = File("/data/system")
        var n = 0
        for (f in dir.listFiles() ?: return 0) {
            if (!f.name.startsWith("oupao_ocr")) continue
            if (deleteTree(f)) n++
        }
        return n
    }

    private fun deleteTree(f: File): Boolean {
        if (f.isDirectory) f.listFiles()?.forEach { deleteTree(it) }
        return runCatching { f.delete() }.getOrDefault(false)
    }

    /**
     * Settings.Global / Secure / System 里所有 oupao_* 键（含旧版遗留的 oupao_cfg_*）。
     * 必须真的 delete 行 —— putString(name, null) 只会把值写成 null，行还在（settings list 仍能看到）。
     * SettingsProvider 支持按 `content://settings/<ns>/<name>` 这个 URI 删单行。
     */
    private fun cleanSettings(ctx: Context?): Int {
        if (ctx == null) {
            Log.i(TAG, "cleanSettings: ctx=null")
            return 0
        }
        val cr = ctx.contentResolver
        var n = 0
        for (ns in 0..2) {
            val uri = when (ns) {
                0 -> Settings.Global.CONTENT_URI
                1 -> Settings.Secure.CONTENT_URI
                else -> Settings.System.CONTENT_URI
            }
            val names = ArrayList<String>()
            try {
                cr.query(uri, arrayOf("name"), null, null, null)?.use { c ->
                    while (c.moveToNext()) {
                        val name = c.getString(0) ?: continue
                        if (name.startsWith("oupao_ocr_")) names.add(name)
                    }
                }
            } catch (t: Throwable) {
                Log.i(TAG, "cleanSettings query ns=" + ns + " 异常 " + t)
            }
            Log.i(TAG, "cleanSettings ns=" + ns + " 命中 " + names.size)
            for (name in names) {
                try {
                    val row = when (ns) {
                        0 -> Settings.Global.getUriFor(name)
                        1 -> Settings.Secure.getUriFor(name)
                        else -> Settings.System.getUriFor(name)
                    }
                    if (cr.delete(row, null, null) > 0) n++
                } catch (t: Throwable) {
                    Log.i(TAG, "cleanSettings 删除失败 " + name + " " + t)
                }
            }
        }
        return n
    }

    /** persist.oupao.* / sys.oupao.* 属性：优先 resetprop -d 真删，没有就 SystemProperties.set 置空 */
    private fun cleanProps(): Int {
        var n = 0
        val out = runCatching {
            val p = Runtime.getRuntime().exec(arrayOf("getprop"))
            val t = p.inputStream.bufferedReader().use { it.readText() }
            p.waitFor()
            t
        }.getOrDefault("")
        val re = Regex("\\[(?:persist|sys)\\.oupao_ocr\\.[^\\]]+\\]")
        for (m in re.findAll(out)) {
            val name = m.value.trim('[', ']')
            val ok = runCatching {
                val rp = File("/data/adb/ksu/bin/resetprop")
                if (rp.exists()) {
                    Runtime.getRuntime().exec(arrayOf(rp.absolutePath, "-d", name)).waitFor() == 0
                } else {
                    val c = Class.forName("android.os.SystemProperties")
                    val set = c.getDeclaredMethod("set", String::class.java, String::class.java)
                    set.isAccessible = true
                    set.invoke(null, name, "")
                    true
                }
            }.getOrDefault(false)
            if (ok) n++
        }
        return n
    }
}
