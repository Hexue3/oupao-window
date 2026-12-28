package com.oupao.wiz.ocrkit

import android.content.res.AssetManager
import android.graphics.Bitmap
import android.system.Os
import java.io.IOException

/**
 * CPU-only PP-OCR bridge (native library `liboupao_screen_ocr.so`, JNI symbol
 * Java_com_oupao_wiz_ocrkit_NativeOcr_recognize). Caller owns the Bitmap until this call
 * actually returns; use OcrEngine rather than calling this directly.
 */
object NativeOcr {
    init {
        // libomp may initialize during dlopen, before JNI_OnLoad or any constructor.
        // Setting the environment here is the only point guaranteed to precede it.
        Os.setenv("KMP_AFFINITY", "disabled", true)
        Os.setenv("KMP_INIT_AT_FORK", "FALSE", true)
        System.loadLibrary("oupao_screen_ocr")
    }

    /** Forces class init (System.loadLibrary) and reports that the native library loaded. */
    fun isLoaded(): Boolean = true

    /**
     * Returns a JSON array in the original bitmap's pixel coordinates.
     * deadlineNanos uses System.nanoTime(); a Java timeout does not cancel native execution.
     * Symbol geometry is an estimate from CTC alignment, marked as such in the JSON.
     */
    @JvmStatic
    @Throws(IOException::class)
    external fun recognize(bitmap: Bitmap, assets: AssetManager, deadlineNanos: Long): String
}
