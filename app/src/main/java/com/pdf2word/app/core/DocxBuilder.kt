package com.pdf2word.app.core

import java.io.File
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * 最小可用的 DOCX 写入器（零依赖，纯手写 OOXML）。
 * 每个页面 = 一个居中对齐的段落 + 一张内联图片，段落之间强制分页。
 * 纸张尺寸、方向、四边页边距由调用方给定。
 */
class DocxBuilder(
    private val pageWTwips: Int,
    private val pageHTwips: Int,
    private val marginTop: Int,
    private val marginBottom: Int,
    private val marginLeft: Int,
    private val marginRight: Int,
    private val maxWEmu: Long,
    private val maxHEmu: Long,
    private val landscape: Boolean = false
) {

    data class PageImage(val file: File, val pxW: Int, val pxH: Int)

    fun build(out: OutputStream, pages: List<PageImage>) {
        val zos = ZipOutputStream(out.buffered(64 * 1024))
        zos.putNextEntry(ZipEntry("[Content_Types].xml"))
        zos.write(contentTypes().toByteArray(Charsets.UTF_8))
        zos.closeEntry()

        zos.putNextEntry(ZipEntry("_rels/.rels"))
        zos.write(rootRels().toByteArray(Charsets.UTF_8))
        zos.closeEntry()

        zos.putNextEntry(ZipEntry("word/_rels/document.xml.rels"))
        zos.write(docRels(pages.size).toByteArray(Charsets.UTF_8))
        zos.closeEntry()

        zos.putNextEntry(ZipEntry("word/document.xml"))
        zos.write(documentXml(pages).toByteArray(Charsets.UTF_8))
        zos.closeEntry()

        pages.forEachIndexed { i, p ->
            zos.putNextEntry(ZipEntry("word/media/image${i + 1}.jpeg"))
            p.file.inputStream().use { it.copyTo(zos, 32 * 1024) }
            zos.closeEntry()
        }

        zos.finish()
        zos.flush()
    }

    private fun contentTypes(): String =
        """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">""" +
            """<Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>""" +
            """<Default Extension="xml" ContentType="application/xml"/>""" +
            """<Default Extension="jpeg" ContentType="image/jpeg"/>""" +
            """<Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/>""" +
            """</Types>"""

    private fun rootRels(): String =
        """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">""" +
            """<Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="word/document.xml"/>""" +
            """</Relationships>"""

    private fun docRels(n: Int): String {
        val sb = StringBuilder(n * 120 + 256)
        sb.append("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""")
        sb.append("""<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">""")
        for (i in 1..n) {
            sb.append("""<Relationship Id="rId$i" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/image" Target="media/image$i.jpeg"/>""")
        }
        sb.append("</Relationships>")
        return sb.toString()
    }

    private fun documentXml(pages: List<PageImage>): String {
        val sb = StringBuilder(pages.size * 1500 + 2048)
        sb.append("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""")
        sb.append(
            "<w:document" +
                " xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"" +
                " xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\"" +
                " xmlns:wp=\"http://schemas.openxmlformats.org/drawingml/2006/wordprocessingDrawing\"" +
                " xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\"" +
                " xmlns:pic=\"http://schemas.openxmlformats.org/drawingml/2006/picture\">"
        )
        sb.append("<w:body>")

        pages.forEachIndexed { i, p ->
            val size = fit(p.pxW, p.pxH)
            val cx = size[0]
            val cy = size[1]
            val id = i + 1

            sb.append("<w:p><w:pPr>")
            if (i > 0) sb.append("<w:pageBreakBefore/>")
            sb.append("""<w:spacing w:before="0" w:after="0" w:line="240" w:lineRule="auto"/>""")
            sb.append("""<w:jc w:val="center"/>""")
            // 段落标记字号压到 4pt，避免图片被行高挤到下一页
            sb.append("""<w:rPr><w:sz w:val="8"/><w:szCs w:val="8"/></w:rPr>""")
            sb.append("</w:pPr>")
            sb.append("<w:r><w:drawing>")
            sb.append("""<wp:inline distT="0" distB="0" distL="0" distR="0">""")
            sb.append("""<wp:extent cx="$cx" cy="$cy"/>""")
            sb.append("""<wp:effectExtent l="0" t="0" r="0" b="0"/>""")
            sb.append("""<wp:docPr id="$id" name="Picture $id"/>""")
            sb.append("""<wp:cNvGraphicFramePr><a:graphicFrameLocks noChangeAspect="1"/></wp:cNvGraphicFramePr>""")
            sb.append("""<a:graphic><a:graphicData uri="http://schemas.openxmlformats.org/drawingml/2006/picture">""")
            sb.append("<pic:pic>")
            sb.append("""<pic:nvPicPr><pic:cNvPr id="$id" name="image$id.jpeg"/><pic:cNvPicPr/></pic:nvPicPr>""")
            sb.append("""<pic:blipFill><a:blip r:embed="rId$id"/><a:stretch><a:fillRect/></a:stretch></pic:blipFill>""")
            sb.append("""<pic:spPr><a:xfrm><a:off x="0" y="0"/><a:ext cx="$cx" cy="$cy"/></a:xfrm>""")
            sb.append("""<a:prstGeom prst="rect"><a:avLst/></a:prstGeom></pic:spPr>""")
            sb.append("</pic:pic></a:graphicData></a:graphic></wp:inline>")
            sb.append("</w:drawing></w:r></w:p>")
        }

        sb.append("<w:sectPr>")
        sb.append("<w:pgSz w:w=\"$pageWTwips\" w:h=\"$pageHTwips\"")
        if (landscape) sb.append(" w:orient=\"landscape\"")
        sb.append("/>")
        sb.append(
            "<w:pgMar w:top=\"$marginTop\" w:right=\"$marginRight\"" +
                " w:bottom=\"$marginBottom\" w:left=\"$marginLeft\"" +
                " w:header=\"0\" w:footer=\"0\" w:gutter=\"0\"/>"
        )
        sb.append("</w:sectPr>")
        sb.append("</w:body></w:document>")
        return sb.toString()
    }

    /** 等比缩放到内容框，返回 EMU 尺寸。 */
    private fun fit(pxW: Int, pxH: Int): LongArray {
        val w = Math.max(1, pxW).toDouble()
        val h = Math.max(1, pxH).toDouble()
        val s = Math.min(maxWEmu / w, maxHEmu / h)
        return longArrayOf(
            Math.max(1L, Math.round(w * s)),
            Math.max(1L, Math.round(h * s))
        )
    }
}
