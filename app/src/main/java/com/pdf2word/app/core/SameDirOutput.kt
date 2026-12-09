package com.pdf2word.app.core

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.provider.MediaStore

/**
 * 把输出的 DOCX 直接建在源 PDF 所在目录。
 *
 * 原理：SAF 的 documentId 形如 "primary:Download/子目录/文件.pdf"，
 * 拆出目录后在 MediaStore 里按 RELATIVE_PATH 建同目录文件，
 * Android 10 起无需任何存储权限即可写入 Download / Documents 等公共目录。
 * 非本地主存储（云盘、SD 卡、特殊提供方）一律返回 null，由调用方退回系统保存对话框。
 */
object SameDirOutput {

    const val MIME_DOCX =
        "application/vnd.openxmlformats-officedocument.wordprocessingml.document"

    data class Target(val uri: Uri, val name: String, val where: String)

    /** 源文件的父目录（SAF 文档 URI），用作保存对话框的初始位置。 */
    fun parentUriOf(src: Uri): Uri? {
        return try {
            val id = DocumentsContract.getDocumentId(src)
            val cut = id.lastIndexOf('/')
            val authority = src.authority
            if (cut <= 0 || authority == null) {
                null
            } else {
                DocumentsContract.buildDocumentUri(authority, id.substring(0, cut))
            }
        } catch (t: Throwable) {
            null
        }
    }

    /** 同目录建文件；成功返回可写 URI，失败返回 null。 */
    fun resolve(ctx: Context, src: Uri, baseName: String): Target? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        return try {
            val id = DocumentsContract.getDocumentId(src)
            if (!id.startsWith("primary:")) return null
            val rel = id.substring("primary:".length).substringBeforeLast('/', "")
            if (rel.isEmpty()) return null

            val name = baseName + ".docx"
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, MIME_DOCX)
                put(MediaStore.MediaColumns.RELATIVE_PATH, rel)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val collection =
                if (rel.startsWith("Download", true) || rel.startsWith("下载", true)) {
                    MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                } else {
                    MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                }
            val uri = ctx.contentResolver.insert(collection, values) ?: return null
            Target(uri, name, rel)
        } catch (t: Throwable) {
            null
        }
    }

    /** 写完解除 pending，文件才在文件管理器里可见。 */
    fun publish(ctx: Context, uri: Uri) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        try {
            val values = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
            ctx.contentResolver.update(uri, values, null, null)
        } catch (ignored: Throwable) {
        }
    }

    /** 失败或取消时删掉半成品，避免留下 0 字节文件。 */
    fun discard(ctx: Context, uri: Uri) {
        try {
            ctx.contentResolver.delete(uri, null, null)
        } catch (ignored: Throwable) {
        }
    }
}
