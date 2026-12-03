package com.oupao.wiz

/**
 * 全屏"接盘"窗口的 View：菜单展开期间由它吃掉整个屏幕的触摸。
 *
 * 除了原本的"点空白处收起菜单"，2724 起还多一个职责：
 * **吞掉菜单刚弹出那一瞬间落下来的点击**。
 *
 * 因为 ColorOS 底部 77px 拦截带里的点击是由桌面 consumer 重放给下层 App 的，
 * 这个重放可能在菜单弹出之后才落地 —— 不接住的话会穿透点到 App 的底部区域
 * （用户实测：QQ 主界面底部 tap 栏会被点掉一下）。所以这里有 [GRACE_MS] 的静默期：
 * 那段时间内收到的触摸只吞不处理，既不会穿透、也不会把刚弹出的菜单点掉。
 */
class FlyCat(ctx: android.content.Context) : android.view.View(ctx) {

    companion object {
        /** 菜单刚弹出后的静默期（ms）：只吞事件，不做任何动作 */
        private const val GRACE_MS = 500L
    }

    init {
        setWillNotDraw(false)
        isFocusable = true
        isFocusableInTouchMode = true
    }

    override fun onKeyDown(keyCode: Int, event: android.view.KeyEvent): Boolean {
        return try {
            if (keyCode != 4) {
                super.onKeyDown(keyCode, event)
            } else {
                FlyH.close()
                true
            }
        } catch (t: Throwable) {
            true
        }
    }

    override fun onTouchEvent(e: android.view.MotionEvent): Boolean {
        val action = try {
            e.actionMasked
        } catch (t: Throwable) {
            return true
        }
        // 静默期：只吞不处理（挡掉"菜单刚弹出时穿透进来的那一下"）
        val since = android.os.SystemClock.uptimeMillis() - FlyH.shownAt
        if (since < GRACE_MS) return true
        when (action) {
            0 -> FlyH.pressDown(e.rawX, e.rawY)
            1 -> { FlyH.pressUp(); FlyH.tap(e.rawX, e.rawY) }
            else -> FlyH.pressUp()
        }
        return true
    }
}
