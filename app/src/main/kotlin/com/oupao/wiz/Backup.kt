package com.oupao.wiz

import com.oupao.wiz.ocr.BuildConfig

import android.content.Context
import android.net.Uri
import org.json.JSONObject

/**
 * 4517：模块配置的备份 / 恢复。
 *
 * 文件格式（JSON）：
 * ```json
 * { "app": "oupao-config", "version": "4.0-4517", "time": 1733..., "cfg": { "键": "值", ... } }
 * ```
 * 值统一按字符串存（prefs 里的布尔是 1/0，字符串原样），
 * 恢复时由 [Cfg.restoreSnapshot] 按键类型走 save / saveStr。
 *
 * 读写走 SAF（调用方传入用户选中的 Uri），不依赖任何存储权限。
 */
object Backup {

    private const val MAGIC = "oupao-config"

    /** 生成备份 JSON（主线程可调用，量很小） */
    fun exportJson(): String {
        val cfg = Cfg.snapshot()
        val root = JSONObject()
        root.put("app", MAGIC)
        root.put("version", BuildConfig.VERSION_NAME)
        root.put("time", System.currentTimeMillis())
        val o = JSONObject()
        for ((k, v) in cfg) o.put(k, v)
        root.put("cfg", o)
        return root.toString(2)
    }

    /** 写备份到 SAF Uri，返回写入的配置项数 */
    fun write(ctx: Context, uri: Uri): Int {
        val json = exportJson()
        val out = ctx.contentResolver.openOutputStream(uri, "wt")
            ?: throw IllegalStateException("无法写入所选文件")
        out.use { it.write(json.toByteArray(Charsets.UTF_8)) }
        return Cfg.snapshot().size
    }

    /** 从 SAF Uri 读备份并覆盖配置，返回给用户看的结论文案 */
    fun read(ctx: Context, uri: Uri): String {
        val input = ctx.contentResolver.openInputStream(uri)
            ?: throw IllegalStateException("无法读取所选文件")
        val text = input.use { it.readBytes().toString(Charsets.UTF_8) }
        val root = runCatching { JSONObject(text) }
            .getOrElse { throw IllegalStateException("文件不是有效的 JSON") }
        if (root.optString("app") != MAGIC) throw IllegalStateException("不是本模块导出的配置文件")
        val cfg = root.optJSONObject("cfg") ?: throw IllegalStateException("配置文件里没有配置项")
        val map = LinkedHashMap<String, String>()
        for (k in cfg.keys()) map[k] = cfg.optString(k)
        if (map.isEmpty()) throw IllegalStateException("配置文件里没有配置项")
        return Cfg.restoreSnapshot(map)
    }
}
