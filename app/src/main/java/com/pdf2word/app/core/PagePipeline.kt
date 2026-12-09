package com.pdf2word.app.core

import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.Rect
import java.io.ByteArrayOutputStream

/**
 * 单页图像流水线：裁白边 -> 限幅缩放 -> 二分辨压缩。
 * 顺序不可调换：先裁后压，否则白边会吃掉码率。
 */
object PagePipeline {

    private const val WHITE_TOLERANCE = 247

    /** 扫描出内容包围盒（四周白边裁掉），留极小安全边。 */
    fun findContent(bmp: Bitmap): Rect {
        val w = bmp.width
        val h = bmp.height
        val row = IntArray(w)
        var top = -1
        var bottom = -1
        var left = w
        var right = -1

        for (y in 0 until h) {
            bmp.getPixels(row, 0, w, 0, y, w, 1)
            var first = -1
            var last = -1
            for (x in 0 until w) {
                val c = row[x]
                val r = (c ushr 16) and 0xFF
                val g = (c ushr 8) and 0xFF
                val b = c and 0xFF
                if (r < WHITE_TOLERANCE || g < WHITE_TOLERANCE || b < WHITE_TOLERANCE) {
                    if (first < 0) first = x
                    last = x
                }
            }
            if (first >= 0) {
                if (top < 0) top = y
                bottom = y
                if (first < left) left = first
                if (last > right) right = last
            }
        }

        if (top < 0 || right < 0) return Rect(0, 0, w, h)

        val pad = Math.max(2, (w * 0.005f).toInt())
        return Rect(
            Math.max(0, left - pad),
            Math.max(0, top - pad),
            Math.min(w, right + 1 + pad),
            Math.min(h, bottom + 1 + pad)
        )
    }

    fun crop(bmp: Bitmap, r: Rect): Bitmap {
        if (r.left == 0 && r.top == 0 && r.right >= bmp.width && r.bottom >= bmp.height) return bmp
        val w = Math.min(r.width(), bmp.width - r.left)
        val h = Math.min(r.height(), bmp.height - r.top)
        if (w <= 0 || h <= 0) return bmp
        return Bitmap.createBitmap(bmp, r.left, r.top, w, h)
    }

    /** 等比缩放到内容框内，绝不拉伸；放大上限 1.3 倍，避免稀疏页面被放虚。 */
    fun fit(bmp: Bitmap, boxW: Int, boxH: Int, maxScale: Float = 1.30f): Bitmap {
        if (bmp.width <= 0 || bmp.height <= 0) return bmp
        val s = Math.min(boxW.toFloat() / bmp.width, boxH.toFloat() / bmp.height)
        val use = Math.min(s, maxScale)
        if (use > 0.995f && use < 1.005f) return bmp
        val nw = Math.max(1, Math.round(bmp.width * use))
        val nh = Math.max(1, Math.round(bmp.height * use))
        return Bitmap.createScaledBitmap(bmp, nw, nh, true)
    }

    fun rotate(bmp: Bitmap, deg: Int): Bitmap {
        val d = ((deg % 360) + 360) % 360
        if (d == 0) return bmp
        val m = Matrix()
        m.postRotate(d.toFloat())
        return Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
    }

    /** 白像素占比高 => 纯文字页，可以用更激进的量化。 */
    fun isTextPage(bmp: Bitmap): Boolean {
        val w = bmp.width
        val h = bmp.height
        if (w <= 0 || h <= 0) return false
        val step = 16
        val row = IntArray(w)
        var white = 0L
        var total = 0L
        var y = 0
        while (y < h) {
            bmp.getPixels(row, 0, w, 0, y, w, 1)
            var x = 0
            while (x < w) {
                total++
                val c = row[x]
                val r = (c ushr 16) and 0xFF
                val g = (c ushr 8) and 0xFF
                val b = c and 0xFF
                if (r > 236 && g > 236 && b > 236) white++
                x += step
            }
            y += step
        }
        return total > 0 && white.toDouble() / total > 0.86
    }

    data class Encoded(val bytes: ByteArray, val width: Int, val height: Int)

    /**
     * 二分质量压到 targetBytes 以内；仍超限则逐级降采样（每次 0.82），最多 4 轮。
     */
    fun compressJpeg(bmp: Bitmap, targetBytes: Int, textPage: Boolean): Encoded {
        val minQ = 26
        val maxQ = if (textPage) 74 else 90
        var src = bmp
        var round = 0

        while (round < 4) {
            var lo = minQ
            var hi = maxQ
            var best: ByteArray? = null
            while (lo <= hi) {
                val mid = (lo + hi) / 2
                val bytes = encode(src, mid)
                if (bytes.size <= targetBytes) {
                    best = bytes
                    lo = mid + 1
                } else {
                    hi = mid - 1
                }
            }
            if (best != null) {
                val w = src.width
                val h = src.height
                if (src !== bmp) src.recycle()
                return Encoded(best, w, h)
            }

            val nw = Math.max(1, Math.round(src.width * 0.82f))
            val nh = Math.max(1, Math.round(src.height * 0.82f))
            val next = Bitmap.createScaledBitmap(src, nw, nh, true)
            if (src !== bmp) src.recycle()
            src = next
            round++
        }

        val w = src.width
        val h = src.height
        val fallback = encode(src, minQ)
        if (src !== bmp) src.recycle()
        return Encoded(fallback, w, h)
    }

    private fun encode(bmp: Bitmap, quality: Int): ByteArray {
        val bos = ByteArrayOutputStream(256 * 1024)
        bmp.compress(Bitmap.CompressFormat.JPEG, quality, bos)
        return bos.toByteArray()
    }
}
