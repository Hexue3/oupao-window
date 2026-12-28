package com.oupao.wiz

import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent

/** WMS 菜单入口与 monitor 共用原始手势身份；ROM 回注在 IMS 入 native 前关联。 */
object CornerInput {

    internal const val REPLAY_EDGE = 0x40000000
    private const val HISTORY_MS = 10000L

    private val displayMethod by lazy {
        runCatching { android.view.InputEvent::class.java.getMethod("getDisplayId") }.getOrNull()
    }

    private fun displayOf(e: MotionEvent): Int =
        runCatching { (displayMethod?.invoke(e) as? Int) ?: -1 }.getOrDefault(-1)

    private class Stream(e: MotionEvent, val side: Int, val slop: Float, val density: Float) {
        val device = e.deviceId
        val display = displayOf(e)
        val source = e.source
        val down = e.downTime
        val downEvent = e.eventTime
        val x = e.rawX
        val y = e.rawY
        val pointers = pointerBits(e)
        var claimed = false
        var ended = false
        var at = SystemClock.uptimeMillis()
        var replayDown: Long? = null
        var replayBlocked = false
        var suppressed = 0

        fun matches(e: MotionEvent): Boolean =
            device == e.deviceId && source == e.source && pointers == pointerBits(e)
    }

    private val streams = ArrayDeque<Stream>()

    private fun pointerBits(e: MotionEvent): Long {
        var bits = 0L
        for (i in 0 until e.pointerCount) bits = bits or (1L shl e.getPointerId(i))
        return bits
    }

    /** 两个通道可重复观察同一事件，认领始终在异步菜单投递之前完成。 */
    @Synchronized
    internal fun observe(e: MotionEvent, monitor: Boolean = false) {
        // 只处理本屏触屏事件；重放事件与非触摸（鼠标/笔）直接跳过。
        if (!e.isFromSource(InputDevice.SOURCE_TOUCHSCREEN) ||
            e.edgeFlags and REPLAY_EDGE != 0) return
        // 4467：WMS 旁听能收到整屏触摸（角区手势就靠它）。底部上滑期间 ROM 会把
        // 放大态迷你窗的 scale 压回原生值，这里在每个事件同步钉回放大尺寸。
        runCatching { MiniUI.pin() }
        val now = SystemClock.uptimeMillis()
        while (streams.isNotEmpty() && now - streams.first().at > HISTORY_MS) streams.removeFirst()
        var stream = streams.lastOrNull { it.down == e.downTime && it.matches(e) }
        if (e.actionMasked == MotionEvent.ACTION_DOWN && stream == null) {
            if (e.pointerCount != 1 || e.getToolType(0) != MotionEvent.TOOL_TYPE_FINGER ||
                CornerGesture.blockedNow() || FlyFanH.staying() || CornerGesture.ocrBusy()) return
            if (displayOf(e) != 0) return   // 只在 DOWN 时查一次显示屏（反射不便宜）
            val c = Cfg.sysContext() ?: return
            val dm = c.resources.displayMetrics
            val side = FlyGeom.side(e.rawX, e.rawY, dm.widthPixels.toFloat(),
                dm.heightPixels.toFloat(), FlyS.radiusNow().toFloat(), FlyS.lrNow())
            if (side == FlyGeom.SIDE_NONE) return
            stream = Stream(e, side, android.view.ViewConfiguration.get(c).scaledTouchSlop.toFloat(), dm.density)
            if (streams.size >= 6) streams.removeFirst()
            streams.addLast(stream)
        }
        val s = stream ?: return
        s.at = now
        if (e.actionMasked == MotionEvent.ACTION_MOVE && !s.ended && !s.claimed &&
            !CornerGesture.blockedNow() && !CornerGesture.ocrBusy()) {
            val upward = s.y - e.rawY
            val vertical = upward >= FlyGeom.upwardThreshold(s.slop, s.density) &&
                upward >= kotlin.math.abs(e.rawX - s.x) * 2f
            if (FlyGeom.claimed(s.side, s.x, s.y, e.rawX, e.rawY, s.slop, s.density) || vertical) {
                s.claimed = true
                SLog.i("CornerInput: claim dev=${s.device} display=${s.display} down=${s.down} event=${e.eventTime}")
            }
        }
        if (e.actionMasked == MotionEvent.ACTION_UP ||
            (e.actionMasked == MotionEvent.ACTION_CANCEL && !monitor)) {
            if (!s.ended) SLog.i("CornerInput: end a=${e.actionMasked} dev=${s.device} down=${s.down} claimed=${s.claimed} replay=${s.suppressed}")
            s.ended = true
        }
    }

    /** 已匹配 DOWN 后才关联回注尾事件；原流结束后保留短历史供缓存重放完成。 */
    @Synchronized
    internal fun suppressReplay(e: MotionEvent): Boolean {
        if (e.edgeFlags and REPLAY_EDGE == 0) return false
        val now = SystemClock.uptimeMillis()
        val s = streams.lastOrNull {
            now - it.at <= HISTORY_MS && it.matches(e) &&
                if (e.actionMasked == MotionEvent.ACTION_DOWN) {
                    // 该 ROM injector 保留 DOWN eventTime 并将 downTime 减一；不是仅按时间差去重。
                    e.eventTime == it.downEvent && e.downTime == it.down - 1L
                } else it.replayDown == e.downTime
        } ?: return false
        if (e.actionMasked == MotionEvent.ACTION_DOWN) {
            s.replayDown = e.downTime
            s.replayBlocked = s.claimed
            SLog.i("CornerInput: replay DOWN claimed=${s.claimed} dev=${s.device} down=${s.down} injected=${e.downTime} event=${e.eventTime}")
        }
        // 一旦拦下回放 DOWN，尾事件必须一并拦下；不将半条回放交给 native。
        if (!s.replayBlocked) return false
        s.suppressed++
        if (s.suppressed == 1) SLog.i("CornerInput: suppress replay dev=${s.device} display=${s.display} down=${s.down} injected=${e.downTime} event=${e.eventTime}")
        return true
    }

    @JvmStatic
    fun post(e: MotionEvent) {
        try {
            observe(e)
            CornerGesture.post(e.actionMasked, e.rawX, e.rawY)
        } catch (t: Throwable) {
            SLog.e("CornerInput: post 失败", t)
        }
    }
}
