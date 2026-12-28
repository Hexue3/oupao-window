package com.oupao.wiz.ocrkit

import android.content.Context
import android.content.res.AssetManager
import android.graphics.Bitmap
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Serial wrapper around NativeOcr: one recognition at a time (AtomicBoolean busy), a 15 s
 * native deadline and the same 32 MP / 16384 px guard the native kernel enforces.
 * Returns the raw JSON array string from NativeOcr; every failure (busy, bad bitmap, native
 * error, timeout) returns null instead of crashing the process.
 */
object OcrEngine {
    const val TIMEOUT_SECONDS = 15L
    const val MAX_PIXELS = 32L * 1024L * 1024L
    private const val MAX_EDGE = 16384
    private val busy = AtomicBoolean()
    private val worker = ThreadPoolExecutor(
        0, 1, 30L, TimeUnit.SECONDS, ArrayBlockingQueue(1),
        { task -> Thread(task, "OupaoOcr-native").apply { isDaemon = true } }
    )

    /** True while a native recognition still occupies the single worker. */
    val isBusy: Boolean get() = busy.get()

    /** True when liboupao_screen_ocr.so loads and the three OCR assets are packaged. */
    fun available(context: Context): Boolean {
        return try {
            val assets = context.applicationContext?.assets ?: context.assets
            if (!NativeOcr.isLoaded()) {
                false
            } else {
                assets.open("ocr/det.ort").close()
                assets.open("ocr/rec.ort").close()
                assets.open("ocr/dict.txt").close()
                true
            }
        } catch (error: Throwable) {
            Log.w(OcrConst.TAG, "OCR unavailable: " + error.javaClass.simpleName)
            false
        }
    }

    /**
     * Convenience entry for the screen-OCR flow: recognizes [bitmap] with the app's
     * AssetManager and parses the JSON into OcrResult. Blocking - call on Dispatchers.IO.
     * Returns null when the engine is busy, unavailable, or recognition/parsing failed.
     */
    fun recognize(context: Context, bitmap: Bitmap): OcrResult? {
        val assets = context.applicationContext?.assets ?: context.assets
        val raw = recognize(bitmap, assets) ?: return null
        return OcrJson.parse(raw)
    }

    /**
     * Recognizes a software Bitmap on a worker thread (never call from the main thread).
     * The caller keeps ownership of [bitmap]: it is copied to a mutable ARGB_8888 bitmap
     * before native code runs. Returns the native JSON array string, or null on any failure.
     */
    fun recognize(bitmap: Bitmap, assets: AssetManager): String? {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            Log.w(OcrConst.TAG, "OCR refused on main thread")
            return null
        }
        if (bitmap.isRecycled) return null
        val width = bitmap.width
        val height = bitmap.height
        if (width <= 0 || height <= 0 || width > MAX_EDGE || height > MAX_EDGE ||
            width.toLong() * height > MAX_PIXELS
        ) {
            Log.w(OcrConst.TAG, "OCR bitmap rejected: " + width + "x" + height)
            return null
        }
        if (!busy.compareAndSet(false, true)) {
            Log.w(OcrConst.TAG, "OCR busy: dropping request")
            return null
        }
        var pending: Bitmap? = null
        try {
            val copy = bitmap.copy(Bitmap.Config.ARGB_8888, true)
                ?: throw IllegalStateException("Bitmap copy returned null")
            pending = copy
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(TIMEOUT_SECONDS)
            val task = worker.submit<String?> {
                try {
                    val started = SystemClock.elapsedRealtime()
                    val result = NativeOcr.recognize(copy, assets, deadline)
                    Log.i(OcrConst.TAG,
                        "OCR native " + (SystemClock.elapsedRealtime() - started) +
                            "ms bytes=" + result.length)
                    result
                } catch (error: Throwable) {
                    Log.e(OcrConst.TAG, "OCR native failed", error)
                    null
                } finally {
                    if (!copy.isRecycled) copy.recycle()
                    busy.set(false)
                }
            }
            // Ownership of the copy moves to the worker task, which recycles it in finally.
            pending = null
            return try {
                task.get(TIMEOUT_SECONDS, TimeUnit.SECONDS)
            } catch (timeout: TimeoutException) {
                // A Future timeout does not stop native code: the worker keeps the copy and
                // the busy guard until the native call returns. Never recycle from here.
                Log.w(OcrConst.TAG, "OCR timed out after " + TIMEOUT_SECONDS + "s")
                null
            } catch (interrupted: InterruptedException) {
                Thread.currentThread().interrupt()
                null
            }
        } catch (error: Throwable) {
            // Submission failed (e.g. rejected): release the copy and the busy guard here.
            val held = pending
            if (held != null) {
                if (!held.isRecycled) held.recycle()
                busy.set(false)
            }
            Log.e(OcrConst.TAG, "OCR request failed", error)
            return null
        }
    }
}
