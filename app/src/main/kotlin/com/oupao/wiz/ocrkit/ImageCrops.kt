package com.oupao.wiz.ocrkit

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Rect
import android.util.Log
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.UUID
import java.util.regex.Pattern

/** Finds and crops pictures visible on screen for the original picker's save action. */
internal object ImageCrops {
    private val NODE = Pattern.compile(
        "<node[^>]*class=\"([A-Za-z0-9_.]+ImageView|android\\.widget\\.VideoView)\"[^>]*bounds=\"\\[(\\d+),(\\d+)\\]\\[(\\d+),(\\d+)\\]\"")
    /** Custom-drawn picture widgets (e.g. 微博) surface only as android.view.View. */
    private val PLAIN_VIEW = Pattern.compile(
        "<node[^>]*class=\"android\\.view\\.View\"[^>]*bounds=\"\\[(\\d+),(\\d+)\\]\\[(\\d+),(\\d+)\\]\"")
    private const val MAX_NODES = 6

    /** Reads hierarchy and validates all candidate bounds before any screenshot bitmap is decoded. */
    fun detect(context: Context, screenWidth: Int, screenHeight: Int,
        includePlainViews: Boolean = false,
        hierarchy: () -> String?): List<Rect> {
        if (screenWidth <= 0 || screenHeight <= 0) return emptyList()
        val rects = ArrayList<Rect>()
        try {
            val xml = hierarchy() ?: return rects
            val matcher = NODE.matcher(xml)
            val minSize = Math.round(64 * context.resources.displayMetrics.density)
            while (matcher.find() && rects.size < MAX_NODES) {
                val left = Integer.parseInt(matcher.group(2)!!)
                val top = Integer.parseInt(matcher.group(3)!!)
                val right = Integer.parseInt(matcher.group(4)!!)
                val bottom = Integer.parseInt(matcher.group(5)!!)
                if (right <= left || bottom <= top || right - left < minSize || bottom - top < minSize) {
                    continue
                }
                if (top <= 0 && bottom >= screenHeight) continue
                val rect = Rect(Math.max(0, left), Math.max(0, top),
                    Math.min(screenWidth, right), Math.min(screenHeight, bottom))
                if (rect.width() >= minSize && rect.height() >= minSize && !rect.isEmpty) {
                    rects.add(rect)
                }
            }
            if (includePlainViews || rects.isEmpty()) {
                // 微博 draws its picture cards in plain Views; take large non-fullscreen ones.
                val plain = PLAIN_VIEW.matcher(xml)
                val minPlain = minSize * 2
                while (plain.find() && rects.size < MAX_NODES) {
                    val left = Integer.parseInt(plain.group(1)!!)
                    val top = Integer.parseInt(plain.group(2)!!)
                    val right = Integer.parseInt(plain.group(3)!!)
                    val bottom = Integer.parseInt(plain.group(4)!!)
                    val width = right - left
                    val height = bottom - top
                    if (width < minPlain || height < minPlain) continue
                    if (top <= 0 && bottom >= screenHeight) continue
                    // Status bar / top tab strip is a full-width plain view, never a picture.
                    if (top <= 0 && height < screenHeight / 5) continue
                    val rect = Rect(Math.max(0, left), Math.max(0, top),
                        Math.min(screenWidth, right), Math.min(screenHeight, bottom))
                    if (!rect.isEmpty) rects.add(rect)
                }
            }
        } catch (cancelled: InterruptedException) {
            Thread.currentThread().interrupt()
            throw cancelled
        } catch (error: Throwable) {
            Log.w(OcrConst.TAG, "Image region detection skipped", error)
            rects.clear()
        }
        // Smallest first: a nested picture view must win over the card wrapping text + picture.
        rects.sortBy { it.width().toLong() * it.height() }
        return rects
    }

    /** Masks the four corners with transparency; the source is left untouched. */
    private fun roundCorners(source: Bitmap): Bitmap {
        val width = source.width
        val height = source.height
        if (width <= 2 || height <= 2) return source
        // Match the usual app corner radius instead of masking a large bite out of the crop.
        val radius = Math.min(Math.min(width, height) / 12f, 24f)
        val output = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(output)
        val path = android.graphics.Path().apply {
            addRoundRect(android.graphics.RectF(0f, 0f, width.toFloat(), height.toFloat()),
                radius, radius, android.graphics.Path.Direction.CW)
        }
        canvas.clipPath(path)
        canvas.drawBitmap(source, 0f, 0f, android.graphics.Paint(
            android.graphics.Paint.ANTI_ALIAS_FLAG))
        return output
    }

    /** Encodes only prevalidated, in-bounds regions and removes every partial file on failure. */
    fun createCrops(screen: Bitmap, rects: List<Rect>, directory: File): List<Crop> {
        val crops = ArrayList<Crop>()
        val created = ArrayList<String>()
        try {
            for (candidate in rects) {
                checkInterrupted()
                val rect = Rect(candidate)
                if (!rect.intersect(0, 0, screen.width, screen.height) || rect.isEmpty) continue
                val name = UUID.randomUUID().toString() + ".png"
                val file = File(directory, name)
                created.add(name)
                var part: Bitmap? = null
                var written = false
                try {
                    part = Bitmap.createBitmap(screen, rect.left, rect.top,
                        rect.width(), rect.height())
                    // UI images are drawn with rounded corners; keep the saved copy rounded so the
                    // page background behind the corners is not captured as part of the image.
                    val rounded = roundCorners(part!!)
                    if (rounded !== part) {
                        part!!.recycle()
                        part = rounded
                    }
                    FileOutputStream(file).use { output ->
                        if (!part!!.compress(Bitmap.CompressFormat.PNG, 100, output)) {
                            throw IOException("图片裁剪压缩失败")
                        }
                    }
                    written = true
                    crops.add(Crop(name, rect))
                } finally {
                    // Android may return the source bitmap for a full-screen crop.
                    if (part != null && part !== screen && !part!!.isRecycled) part!!.recycle()
                    if (!written && file.exists()) file.delete()
                }
            }
        } catch (cancelled: InterruptedException) {
            deleteCreated(directory, created)
            Thread.currentThread().interrupt()
            throw cancelled
        } catch (error: Throwable) {
            deleteCreated(directory, created)
            crops.clear()
            Log.w(OcrConst.TAG, "Image crop encoding skipped", error)
        }
        return crops
    }

    private fun checkInterrupted() {
        if (Thread.currentThread().isInterrupted) throw InterruptedException("Image crop cancelled")
    }

    private fun deleteCreated(directory: File, names: List<String>) {
        for (name in names) {
            val file = File(directory, name)
            if (file.exists() && !file.delete()) {
                Log.w(OcrConst.TAG, "Could not remove failed crop $name")
            }
        }
    }

    class Crop(@JvmField val name: String, @JvmField val rect: Rect)
}
