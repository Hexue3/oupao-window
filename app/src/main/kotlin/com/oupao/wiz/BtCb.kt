package com.oupao.wiz

/**
 * BtCb：蓝牙音频设备回调。
 *
 * 进程/调用方：system_server。
 * 关键点：新增蓝牙音频输出且非通话中时触发 Sug.onBt() 弹气泡；inCall() 用 AudioManager.mode 判断。
 */
class BtCb : android.media.AudioDeviceCallback() {
    companion object {
        @JvmStatic
        fun inCall(): Boolean {
            val ctx = try {
                Sug.ctx
            } catch (t: Throwable) {
                return false
            } ?: return false
            val am = ctx.getSystemService("audio") as? android.media.AudioManager
            return am != null && am.mode != 0
        }

        @JvmStatic
        fun isBt(type: Int): Boolean = when (type) {
            7, 8, 26, 27, 30, 23, 22, 11, 12, 3, 4 -> true
            else -> false
        }
    }

    override fun onAudioDevicesAdded(devices: Array<android.media.AudioDeviceInfo>?) {
        try {
            if (devices != null) {
                for (d in devices) {
                    if (d == null) continue
                    val type = d.type
                    SLog.i("Bt: 音频设备 type=$type")
                    if (isBt(type)) {
                        SLog.i("Bt: 检测到蓝牙音频输出设备")
                        if (!inCall()) {
                            Sug.onBt()
                            return
                        } else {
                            SLog.i("Bt: 通话中，跳过弹气泡")
                            return
                        }
                    }
                }
            }
        } catch (t: Throwable) {
        }
    }

    override fun onAudioDevicesRemoved(devices: Array<android.media.AudioDeviceInfo>?) {}
}
