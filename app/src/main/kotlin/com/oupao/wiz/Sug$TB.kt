package com.oupao.wiz

/**
 * Sug$TB：手电筒状态回调。
 *
 * 进程/调用方：system_server。
 * 关键点：onTorchModeChanged → Sug.onTorch。
 */
class `Sug$TB` : android.hardware.camera2.CameraManager.TorchCallback() {
    override fun onTorchModeChanged(p2: String, p3: Boolean) {
        try {
            Sug.onTorch(p2, p3)
        } catch (t: Throwable) {
        }
    }
}
