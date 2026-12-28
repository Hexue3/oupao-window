package com.oupao.wiz.ocrkit

import android.graphics.Bitmap
import android.graphics.ColorSpace
import android.graphics.PixelFormat
import android.hardware.HardwareBuffer
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.view.Display
import java.lang.reflect.InvocationHandler
import java.lang.reflect.Proxy
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit

/**
 * Android 17（ColorOS 17）无 su 快速抓屏：直接反射系统自己的
 * `android.window.ScreenCapture.capture(ScreenCaptureParams, Executor, OutcomeReceiver)`。
 *
 * 移植自 oupao-screenocr `Capture.tryAndroid17()` / `resultToBitmap()`（只保留这一条路径，
 * 不搬 Ref/Sys/Ctx/SLog，也不搬 OplusScreenCapture / 老 Android 的候选）。
 * 和 su screencap 的分工：本函数是「快」的那条，返回 null（API 不存在、权限不够、超时、
 * 回调报错、转位图失败）时调用方照常走 `OupaoScreenOcr.capture(app)` 的 su 兜底。
 *
 * 接入点（留给 OupaoScreenOcr，未改动其源码）：`OupaoScreenOcr.scan()` 里
 * `val file = capture(app)` 之前，
 *
 *     val fast = FastCapture.fastBitmap()
 *     if (fast != null) { ...（这一帧已经是 ARGB_8888 软件位图，可直接喂 OcrEngine；要复用
 *                          decode(file)/frameBitmap，就把它压成 frame.png）}
 *
 * 反射链（都按「类名 + 方法形状」找，找不到/调不动只当失败，不抛异常）：
 *   android.window.ScreenCapture.capture(ScreenCaptureParams, java.util.concurrent.Executor,
 *                                        android.os.OutcomeReceiver)
 *   android.window.ScreenCapture$ScreenCaptureParams$Builder(int displayId).build()
 *     setPixelFormat(int) / setCaptureMode(int) / setIncludeSystemOverlays(boolean)
 *     setPreserveDisplayColors(boolean) / setProtectedContentPolicy(int) / setSecureContentPolicy(int)
 *   android.os.OutcomeReceiver.onResult(ScreenCaptureResult) / onError(Throwable)（用 Proxy 实现）
 *   ScreenCaptureResult.getBitmap()/getImage() 或 getHardwareBuffer() + getColorSpace()
 *     → Bitmap.wrapHardwareBuffer(buf, colorSpace) → copy(ARGB_8888, false) → recycle/close
 *
 * 不含 excludeLayers：源 `tryAndroid17()` 用的就是默认捕获范围（不设任何图层清单，
 * 靠 `setIncludeSystemOverlays(true)` 连系统浮层一起抓），这里保持同一条调用形状；
 * 这台 ROM 的 ScreenCapture 只暴露了 `capture(ScreenCaptureParams, Executor, OutcomeReceiver)`，
 * 没有 `captureLayers`/`LayerCaptureArgs` 那条按图层排除的 API（见 handbar-3603 记忆），
 * 应用进程也拿不到别的 App 窗口的 SurfaceControl 句柄去组成排除清单。
 */
object FastCapture {

    /** 最近一次 [fastBitmap] 失败的原因（成功为 null）。不打印日志，调用方想记就记。 */
    @Volatile
    var lastError: String? = null
        private set

    /**
     * 抓一帧整屏。**阻塞**，必须在工作线程调用（最多等 [timeoutMs] 毫秒）。
     * 成功返回 ARGB_8888 软件位图（OCR 不接受 HARDWARE 位图）；任何异常/超时/报错返回 null。
     */
    fun fastBitmap(timeoutMs: Long = 3000L): Bitmap? {
        lastError = null
        return runCatching { capture(timeoutMs) }
            .onFailure { lastError = "exception: $it" }
            .getOrNull()
    }

    private fun capture(timeoutMs: Long): Bitmap? {
        val sc = cls("android.window.ScreenCapture")
            ?: return fail("没有 android.window.ScreenCapture")
        val paramsCls = cls("android.window.ScreenCapture\$ScreenCaptureParams")
            ?: return fail("没有 ScreenCaptureParams")
        val builderCls = cls("android.window.ScreenCapture\$ScreenCaptureParams\$Builder")
            ?: return fail("没有 ScreenCaptureParams.Builder")
        val outcomeCls = cls("android.os.OutcomeReceiver")
            ?: return fail("没有 OutcomeReceiver")

        val builder = runCatching {
            builderCls.getConstructor(Int::class.javaPrimitiveType)
                .newInstance(Display.DEFAULT_DISPLAY)
        }.getOrNull() ?: return fail("ScreenCaptureParams.Builder(displayId) 构造失败")

        // 参数逐个按名字设；某个方法在这版 ROM 上不存在就跳过（其余照设）。
        set(builder, "setPixelFormat", PixelFormat.RGBA_8888)
        set(builder, "setCaptureMode", 0) // CAPTURE_MODE_NONE
        set(builder, "setIncludeSystemOverlays", true)
        set(builder, "setPreserveDisplayColors", false)
        set(builder, "setProtectedContentPolicy", 0) // REDACT
        set(builder, "setSecureContentPolicy", 0) // REDACT

        val params = runCatching { builderCls.getMethod("build").invoke(builder) }.getOrNull()
            ?: return fail("Builder.build() 失败")

        val latch = CountDownLatch(1)
        val out = arrayOfNulls<Bitmap>(1)
        val reason = arrayOfNulls<String>(1)
        val receiver = Proxy.newProxyInstance(
            outcomeCls.classLoader,
            arrayOf(outcomeCls),
            InvocationHandler { proxy, method, args ->
                when (method.name) {
                    "onResult" -> {
                        // HardwareBuffer 只在回调里有效：转换就在回调线程上做完再 countDown。
                        val r = args?.getOrNull(0)
                        out[0] = runCatching { toBitmap(r) }.getOrNull()
                        if (out[0] == null) reason[0] = "结果转位图失败 ${r?.javaClass?.name}"
                        latch.countDown()
                        null
                    }
                    "onError" -> {
                        reason[0] = "onError(${args?.getOrNull(0)})"
                        latch.countDown()
                        null
                    }
                    "hashCode" -> System.identityHashCode(proxy)
                    "equals" -> proxy === args?.getOrNull(0)
                    "toString" -> "oupao-fast-capture"
                    else -> null
                }
            }
        )

        val method = runCatching {
            sc.getMethod("capture", paramsCls, Executor::class.java, outcomeCls)
        }.getOrNull() ?: return fail("找不到 ScreenCapture.capture(params, executor, receiver)")

        runCatching { method.invoke(null, params, callbackExecutor(), receiver) }
            .getOrElse { return fail("capture() 调用失败: $it") }

        if (!latch.await(timeoutMs.coerceAtLeast(1L), TimeUnit.MILLISECONDS)) {
            return fail("超时 ${timeoutMs}ms")
        }
        return out[0] ?: fail(reason[0] ?: "没有结果")
    }

    /** 截图回调跑在一条后台 HandlerThread 上，不占调用方线程，也不占系统投递的 Binder 线程。 */
    private val executorLock = Any()

    @Volatile
    private var callback: Executor? = null

    private fun callbackExecutor(): Executor {
        callback?.let { return it }
        synchronized(executorLock) {
            callback?.let { return it }
            val thread = HandlerThread("oupao-fast-capture", Process.THREAD_PRIORITY_BACKGROUND)
            thread.start()
            val handler = Handler(thread.looper)
            val ex = Executor { task -> handler.post(task) }
            callback = ex
            return ex
        }
    }

    /**
     * 回调结果 → ARGB_8888 软件位图。
     * 有的结果直接带 Bitmap（getBitmap/getImage），否则拿 HardwareBuffer + ColorSpace 包一层再 copy。
     */
    private fun toBitmap(r: Any?): Bitmap? {
        if (r == null) return null
        if (r is Bitmap) return r
        for (name in arrayOf("getBitmap", "getImage")) {
            val v = call(r, name)
            if (v is Bitmap) return v
        }
        val hw = call(r, "getHardwareBuffer") as? HardwareBuffer ?: return null
        val cs = call(r, "getColorSpace") as? ColorSpace
        val wrapped = runCatching { Bitmap.wrapHardwareBuffer(hw, cs) }.getOrNull()
        val copied = wrapped?.let {
            runCatching { it.copy(Bitmap.Config.ARGB_8888, false) }.getOrNull()
        }
        if (wrapped != null && !wrapped.isRecycled) runCatching { wrapped.recycle() }
        runCatching { hw.close() }
        return copied
    }

    private fun fail(reason: String): Bitmap? {
        lastError = reason
        return null
    }

    private fun cls(name: String): Class<*>? = runCatching { Class.forName(name) }.getOrNull()

    /** 按名字 + 参数个数调无参/单参方法（Builder 的 setter 用）。 */
    private fun set(target: Any, name: String, value: Any) {
        val m = target.javaClass.methods.firstOrNull {
            it.name == name && it.parameterTypes.size == 1
        } ?: return
        runCatching {
            m.isAccessible = true
            m.invoke(target, value)
        }
    }

    /** 按名字 + 参数个数调无参方法（getter 用）。 */
    private fun call(target: Any, name: String): Any? {
        val m = target.javaClass.methods.firstOrNull {
            it.name == name && it.parameterTypes.isEmpty()
        } ?: return null
        return runCatching {
            m.isAccessible = true
            m.invoke(target)
        }.getOrNull()
    }
}
