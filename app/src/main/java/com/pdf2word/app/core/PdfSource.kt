package com.pdf2word.app.core

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import java.io.Closeable

/**
 * PdfRenderer 的薄封装：同一时刻只打开一页，可复用同一份文件描述符。
 * 不做任何预扫描，页数取渲染器自身计数，避免大文档在 UI 线程卡顿。
 */
class PdfSource(pfd: ParcelFileDescriptor) : Closeable {

    companion object {
        /** 单页位图像素上限：A4@500DPI 约 2420 万，A3@500 会被压到约 2500 万。 */
        private const val MAX_PIXELS = 25_000_000.0
    }

    private val renderer = PdfRenderer(pfd)

    val pageCount: Int get() = renderer.pageCount

    /** 按指定 DPI 渲染整页，白底；超过像素上限时等比降采样，防止大纸张炸内存。 */
    @Synchronized
    fun render(index: Int, dpi: Int): Bitmap {
        val page = renderer.openPage(index)
        try {
            var scale = dpi / 72f
            val px = (page.width * scale).toDouble() * (page.height * scale).toDouble()
            if (px > MAX_PIXELS) {
                scale *= Math.sqrt(MAX_PIXELS / px).toFloat()
            }
            val w = Math.max(1, Math.round(page.width * scale))
            val h = Math.max(1, Math.round(page.height * scale))
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            bmp.eraseColor(Color.WHITE)
            val m = Matrix()
            m.setScale(scale, scale)
            page.render(bmp, null, m, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            return bmp
        } finally {
            page.close()
        }
    }

    /** 渲染缩略图，宽度固定为 targetW。 */
    @Synchronized
    fun renderThumb(index: Int, targetW: Int): Bitmap {
        val page = renderer.openPage(index)
        try {
            val scale = targetW.toFloat() / page.width
            val w = Math.max(1, targetW)
            val h = Math.max(1, Math.round(page.height * scale))
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            bmp.eraseColor(Color.WHITE)
            val m = Matrix()
            m.setScale(scale, scale)
            page.render(bmp, null, m, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            return bmp
        } finally {
            page.close()
        }
    }

    override fun close() {
        try {
            renderer.close()
        } catch (ignored: Throwable) {
        }
    }
}
