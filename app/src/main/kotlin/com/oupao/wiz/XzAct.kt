package com.oupao.wiz

import android.app.Activity
import android.app.ActivityOptions
import android.content.Intent
import android.os.Bundle

/**
 * 名称：自测 Activity（用 startActivityForResult 打开一个链接）
 *
 * 进程/调用方：模块 App（仅自测，需先开 persist.oupao_ocr.xz_allow_self）
 * 关键点：真实 Activity + startActivityForResult 才能复现「带 resultTo」的启动路径；
 *   mode=pending 时改用 PendingIntent 发起，模拟不进 ATMS 公开入口的启动。
 *
 * 为什么需要它：微信/QQ 的「用浏览器打开」实测是**带 resultTo** 发的
 * （日志 `com.tencent.mobileqq -> mark.via ... act=VIEW`），
 * 而普通 `Context.startActivity` / `am start` 都不带。
 * 只有真正的 Activity + startActivityForResult 才能复现那条路径。
 *
 * 用法（需先开自测属性）：
 * ```
 * setprop persist.oupao_ocr.xz_allow_self 1
 * adb shell am start -n com.oupao.wiz/.XzAct --es url "https://www.coolapk.com/feed/74633413"
 * ```
 */
class XzAct : Activity() {
    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        try {
            if ("1" != Cfg.getProp("persist.oupao_ocr.xz_allow_self", "0")) {
                SLog.i("XzAct: 未开启 xz_allow_self，直接退出")
                finish()
                return
            }
            var url = intent.getStringExtra("url")
            if (url.isNullOrEmpty()) url = "https://www.coolapk.com/feed/74633413"
            val t = Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url))
            val b = ActivityOptions.makeBasic().toBundle()

            // mode=pending：用 PendingIntent 发起，模拟「不进 ATMS 公开入口」的启动路径
            // （微信实测就是这种：只有 ActivityStarter 层有记录）
            if ("pending" == intent.getStringExtra("mode")) {
                SLog.i("XzAct: PendingIntent 模式 url=$url")
                val pi = android.app.PendingIntent.getActivity(
                    this, 0, t,
                    android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE
                )
                pi.send(this, 0, null, null, null, null, b)
                finish()
                return
            }

            SLog.i("XzAct: startActivityForResult url=$url")
            @Suppress("DEPRECATION")
            startActivityForResult(t, 1234, b)
            finish()
        } catch (e: Throwable) {
            SLog.e("XzAct 失败", e)
            finish()
        }
    }
}
