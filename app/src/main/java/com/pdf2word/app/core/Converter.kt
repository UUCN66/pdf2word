package com.pdf2word.app.core

import android.content.Context
import android.net.Uri
import java.io.File

/**
 * 转换任务：逐页渲染 -> 裁边 -> 压缩 -> 落临时文件 -> 组装 DOCX。
 * 全程单线程，逐页释放位图。
 */
class Converter(
    private val ctx: Context,
    private val source: PdfSource,
    private val jobs: List<Job>,
    private val options: Options,
    private val outUri: Uri,
    private val callback: Callback
) : Runnable {

    data class Job(val pageIndex: Int, val rotation: Int)

    /**
     * dpi：清晰度；paperWmm/paperHmm：纸张短边/长边（纵向时的宽高）；
     * landscape：横向；marginTb/marginLr：上下 / 左右页边距（mm）；maxKb：单页图片上限。
     */
    data class Options(
        val dpi: Int,
        val paperWmm: Float,
        val paperHmm: Float,
        val landscape: Boolean,
        val marginTb: Int,
        val marginLr: Int,
        val maxKb: Int
    )

    interface Callback {
        fun onProgress(done: Int, total: Int, stage: String)
        fun onSuccess(pageCount: Int, imageBytes: Long)
        fun onFailure(error: Throwable)
        fun onCancelled()
    }

    @Volatile
    var cancelled: Boolean = false

    override fun run() {
        val workDir = File(ctx.cacheDir, "p2w_work")
        try {
            if (workDir.exists()) workDir.deleteRecursively()
            workDir.mkdirs()

            val pageWmm = if (options.landscape) options.paperHmm else options.paperWmm
            val pageHmm = if (options.landscape) options.paperWmm else options.paperHmm

            // 四周各留 0.5~1mm 余量，避免取整后被 Word 挤到下一页
            val contentWmm = pageWmm - 2f * options.marginLr - 1f
            val contentHmm = pageHmm - 2f * options.marginTb - 2f
            if (contentWmm < 30f || contentHmm < 30f) {
                throw IllegalArgumentException("版面可用区域不足 30mm，请减小页边距")
            }

            val boxW = Math.max(64, (contentWmm / 25.4f * options.dpi).toInt())
            val boxH = Math.max(64, (contentHmm / 25.4f * options.dpi).toInt())
            val targetBytes = options.maxKb * 1024

            val images = ArrayList<DocxBuilder.PageImage>(jobs.size)
            var totalBytes = 0L

            for ((i, job) in jobs.withIndex()) {
                if (cancelled) {
                    callback.onCancelled()
                    return
                }
                callback.onProgress(i, jobs.size, "第 ${job.pageIndex + 1} 页 · 渲染")

                var bmp = renderSafely(job.pageIndex)

                if (((job.rotation % 360) + 360) % 360 != 0) {
                    val rotated = PagePipeline.rotate(bmp, job.rotation)
                    if (rotated !== bmp) bmp.recycle()
                    bmp = rotated
                }

                callback.onProgress(i, jobs.size, "第 ${job.pageIndex + 1} 页 · 裁白边")
                val content = PagePipeline.findContent(bmp)
                val cropped = PagePipeline.crop(bmp, content)
                if (cropped !== bmp) {
                    bmp.recycle()
                    bmp = cropped
                }

                val textPage = PagePipeline.isTextPage(bmp)

                val fitted = PagePipeline.fit(bmp, boxW, boxH)
                if (fitted !== bmp) {
                    bmp.recycle()
                    bmp = fitted
                }

                if (cancelled) {
                    bmp.recycle()
                    callback.onCancelled()
                    return
                }

                callback.onProgress(i, jobs.size, "第 ${job.pageIndex + 1} 页 · 压缩")
                val encoded = PagePipeline.compressJpeg(bmp, targetBytes, textPage)
                bmp.recycle()

                val file = File(workDir, "page_$i.jpg")
                file.writeBytes(encoded.bytes)
                totalBytes += encoded.bytes.size.toLong()
                images.add(DocxBuilder.PageImage(file, encoded.width, encoded.height))
            }

            if (cancelled) {
                callback.onCancelled()
                return
            }

            callback.onProgress(jobs.size, jobs.size, "正在写入 Word 文档")

            val twipsPerMm = 1440f / 25.4f
            val builder = DocxBuilder(
                pageWTwips = Math.round(pageWmm * twipsPerMm),
                pageHTwips = Math.round(pageHmm * twipsPerMm),
                marginTop = Math.round(options.marginTb * twipsPerMm),
                marginBottom = Math.round(options.marginTb * twipsPerMm),
                marginLeft = Math.round(options.marginLr * twipsPerMm),
                marginRight = Math.round(options.marginLr * twipsPerMm),
                maxWEmu = Math.round(contentWmm * 36000f).toLong(),
                maxHEmu = Math.round(contentHmm * 36000f).toLong(),
                landscape = options.landscape
            )

            val stream = ctx.contentResolver.openOutputStream(outUri, "wt")
                ?: throw IllegalStateException("无法写入目标文件")

            stream.buffered(64 * 1024).use { out ->
                builder.build(out, images)
                out.flush()
            }

            callback.onSuccess(jobs.size, totalBytes)
        } catch (t: Throwable) {
            callback.onFailure(t)
        } finally {
            try {
                workDir.deleteRecursively()
            } catch (ignored: Throwable) {
            }
        }
    }

    /** 500DPI 的整页位图可能非常大；内存吃紧时降一档重试，避免直接崩掉。 */
    private fun renderSafely(index: Int): android.graphics.Bitmap {
        return try {
            source.render(index, options.dpi)
        } catch (e: OutOfMemoryError) {
            System.gc()
            source.render(index, Math.max(150, (options.dpi * 0.6f).toInt()))
        }
    }
}
