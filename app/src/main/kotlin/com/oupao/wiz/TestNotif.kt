package com.oupao.wiz

import com.oupao.wiz.ocr.BuildConfig

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent

/**
 * 测试用的通知发送器（导出广播）。
 *
 * 为什么需要它：`adb shell cmd notification post` 发的是 `shell_cmd` 渠道、
 * 优先级太低，**根本不会进入横幅判定**，所以没法用它验证
 * 「屏蔽悬浮通知」/「简洁横幅」这类功能。这里用模块自己的包发一条
 * 高优先级（IMPORTANCE_HIGH）通知，走的是真正的横幅链路。
 *
 * 用法：
 *   adb shell am broadcast -a com.oupao.wiz.TEST_NOTIF -n com.oupao.wiz/.TestNotif
 *   adb shell am broadcast -a com.oupao.wiz.TEST_NOTIF_CANCEL -n com.oupao.wiz/.TestNotif
 *
 * 注意：模块包名不在微信/QQ 之内，所以它命中的是**全局开关 oupao_nohu_all**，
 * 正好用来验证全局屏蔽。
 */
class TestNotif : android.content.BroadcastReceiver() {

    companion object {
        private const val CHANNEL = "oupao_test"
        private const val ID = 0x0F10
    }

    override fun onReceive(c: Context?, i: Intent?) {
        if (c == null) {
            return
        }
        try {
            val nm = c.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            if (nm == null) {
                return
            }
            val act = i?.action
            if ("io.github.hexue3.oupao.ocr.TEST_NOTIF_CANCEL" == act) {
                nm.cancel(if (i == null) ID else i.getIntExtra("nid", ID))
                SLog.i("TestNotif: 已撤销测试通知")
                return
            }
            // 调试用：把两个「生效应用」名单清空（= 界面默认全关），并关掉屏蔽总开关。
            // 因为 /data/system/oupao_cfg 只有 system_server 能写，root 也写不了，
            // 所以必须借 App 进程走 Cfg.save*/push 这条正规通道。
            if ("io.github.hexue3.oupao.ocr.RESET_LISTS" == act) {
                Cfg.saveList(Cfg.K_BUBBLE_APPS, java.util.ArrayList<String>())
                Cfg.saveList(Cfg.K_NOHU_APPS, java.util.ArrayList<String>())
                Cfg.save(Cfg.K_NOHU_ALL, false)
                Cfg.save(Cfg.K_SUG_MSG, false)
                SLog.i("TestNotif: 已清空两个名单并关闭屏蔽总开关")
                return
            }
            // 调试用：开关「轻量打开」（通知点击/应用间跳转/设置页 合并后的开关）
            if ("io.github.hexue3.oupao.ocr.FLY_ON" == act || "io.github.hexue3.oupao.ocr.FLY_OFF" == act) {
                val on = "io.github.hexue3.oupao.ocr.FLY_ON" == act
                Cfg.save(Cfg.K_LIGHT_OPEN, on)
                SLog.i("TestNotif: light_open=" + on)
                return
            }

            // 3288：一次性清掉 App 私有目录里的历史死键文件（root/system_server 删不了）
            if ("io.github.hexue3.oupao.ocr.PURGE_LEGACY" == act) {
                com.oupao.wiz.LegacyPurge.run()
                SLog.i("TestNotif: LegacyPurge 已执行")
                return
            }

            // 高优先级渠道 —— 这是能弹横幅的关键
            if (android.os.Build.VERSION.SDK_INT >= 26) {
                val ch = NotificationChannel(
                    CHANNEL, "测试通知", NotificationManager.IMPORTANCE_HIGH
                )
                ch.description = "欧泡小窗优化 · 功能自测"
                ch.enableVibration(true)
                nm.createNotificationChannel(ch)
            }

            val open = Intent(c, MainActivity::class.java)
            open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            var pf = 0x04000000 // FLAG_IMMUTABLE (API28+)
            if (android.os.Build.VERSION.SDK_INT >= 23) {
                pf = pf or 0x08000000 // FLAG_UPDATE_CURRENT
            }
            val pi = PendingIntent.getActivity(c, 0, open, pf)

            val b: Notification.Builder = if (android.os.Build.VERSION.SDK_INT >= 26) {
                Notification.Builder(c, CHANNEL)
            } else {
                Notification.Builder(c)
            }
            // 自测可传文案：--es txt "长文本" / --es title "标题"
            // 自测：--es clip "文本" → 从 App 进程写剪贴板，触发模块的剪贴板链接气泡(kind=4)
            val clip = i?.getStringExtra("clip")
            if (clip != null && !clip.isEmpty()) {
                try {
                    val cm = c.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("t", clip))
                    SLog.i("TestNotif: clip 已写入 len=" + clip.length)
                } catch (t: Throwable) {
                    SLog.e("TestNotif: clip 失败", t)
                }
                SLog.flushNow()
                return
            }
            // 自测：--ei fake 5 直接跑一次非消息类气泡（kind=5），用来验证「形态合并」不影响它们
            val fake = i?.getIntExtra("fake", 0) ?: 0
            if (fake != 0) {
                // 3323：允许自测「点气泡时前台有全屏应用」这条链路：
                //   am broadcast ... --ei fake 2 --es pkg com.tencent.mm
                // 不指定 pkg 时保持原来的"自己给自己弹"行为。
                var fp = i?.getStringExtra("pkg")
                if (fp == null || fp.isEmpty()) {
                    fp = BuildConfig.APPLICATION_ID
                }
                Sug.pkg = fp
                Sug.kPkg = fp
                // 3325：模拟分身气泡 —— --ei uid 99910386（0=主应用）
                val fuid = i?.getIntExtra("uid", -1) ?: -1
                if (fuid > 0) {
                    Sug.uid = fuid
                }
                Sug.kChat = null
                Sug.kUin = null
                Sug.kType = null
                Sug.kNi = null
                Sug.kPi = null
                Sug.txt = ""
                Sug.bmp = Sug.circleFitIcon(
                    c.packageManager.getApplicationIcon(BuildConfig.APPLICATION_ID),
                    Ui.dp(c, 46)
                )
                Sug.testBypass = true
                SLog.i("TestNotif: fake 准备 kind=" + fake)
                SLog.flushNow()
                try {
                    Sug.show(fake)
                    SLog.i("TestNotif: fake 已调用 show kind=" + fake)
                } catch (t: Throwable) {
                    SLog.e("TestNotif: fake show 异常", t)
                }
                Sug.testBypass = false
                SLog.flushNow()
                return
            }
            val xt = i?.getStringExtra("txt")
            val xtt = i?.getStringExtra("title")
            b.setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle(if (xtt == null || xtt.isEmpty()) "欧泡测试通知" else xtt)
                .setContentText(if (xt == null || xt.isEmpty()) "用来验证横幅屏蔽是否生效" else xt)
                .setAutoCancel(true)
                .setContentIntent(pi)
                .setCategory(Notification.CATEGORY_MESSAGE)
            if (android.os.Build.VERSION.SDK_INT < 26) {
                b.setPriority(Notification.PRIORITY_HIGH)
            }
            nm.notify(if (i == null) ID else i.getIntExtra("nid", ID), b.build())
            SLog.i("TestNotif: 已发送测试通知")
        } catch (t: Throwable) {
            SLog.e("TestNotif: 发送失败", t)
        }
    }
}
