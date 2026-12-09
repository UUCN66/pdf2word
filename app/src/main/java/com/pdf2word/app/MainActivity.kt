package com.pdf2word.app

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import com.pdf2word.app.core.Converter
import com.pdf2word.app.core.PdfSource
import com.pdf2word.app.ui.ChipRow
import com.pdf2word.app.ui.SettingsRow

/**
 * 单流程：选 PDF -> 直接转换全部页面 -> 完成。
 * 不提供页数 / 页码选择，导入即全量导出。
 */
class MainActivity : Activity() {

    companion object {
        private const val REQ_PICK = 1001
        private const val REQ_SAVE = 1002
        private const val MIME_PDF = "application/pdf"
        private const val MIME_DOCX =
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document"

        private val DPI_STEPS = intArrayOf(200, 300, 400)
        private val MARGIN_STEPS = intArrayOf(0, 10, 22)
        private val SIZE_STEPS = intArrayOf(150, 300, 500)
    }

    private lateinit var screenHome: View
    private lateinit var screenProgress: View
    private lateinit var screenDone: View

    private lateinit var btnMain: Button
    private lateinit var tvFileInfo: TextView
    private lateinit var panelSettings: LinearLayout

    private lateinit var pb: ProgressBar
    private lateinit var tvProgressNum: TextView
    private lateinit var tvProgressStage: TextView
    private lateinit var tvDoneStats: TextView
    private lateinit var btnCancel: Button

    private var source: PdfSource? = null
    private var pageCount = 0
    private var fileName = ""

    private var resultUri: Uri? = null
    private var converter: Converter? = null

    private var dpiValue = 300
    private var marginValue = 22
    private var sizeValue = 300

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        screenHome = findViewById(R.id.screenHome)
        screenProgress = findViewById(R.id.screenProgress)
        screenDone = findViewById(R.id.screenDone)

        btnMain = findViewById(R.id.btnMain)
        tvFileInfo = findViewById(R.id.tvFileInfo)
        panelSettings = findViewById(R.id.panelSettings)

        pb = findViewById(R.id.pbProgress)
        tvProgressNum = findViewById(R.id.tvProgressNum)
        tvProgressStage = findViewById(R.id.tvProgressStage)
        tvDoneStats = findViewById(R.id.tvDoneStats)
        btnCancel = findViewById(R.id.btnCancel)

        buildSettings()
        wire()
        refreshFileUi()
        show(screenHome)
    }

    // ---------------------------------------------------------------- 输出设置

    private fun buildSettings() {
        panelSettings.removeAllViews()

        val title = TextView(this)
        title.text = getString(R.string.settings_title)
        title.textSize = 13f
        title.setTextColor(getColor(R.color.ink))
        title.setTypeface(null, android.graphics.Typeface.BOLD)
        title.setPadding(0, dp(12), 0, dp(4))
        panelSettings.addView(title)

        val dpiRow = ChipRow(this, listOf("200", "300", "400"), 1) { dpiValue = DPI_STEPS[it] }
        panelSettings.addView(SettingsRow.build(this, getString(R.string.label_dpi), dpiRow))

        val marginRow =
            ChipRow(this, listOf("无", "10mm", "22mm"), 2) { marginValue = MARGIN_STEPS[it] }
        panelSettings.addView(SettingsRow.build(this, getString(R.string.label_margin), marginRow))

        val sizeRow =
            ChipRow(this, listOf("150KB", "300KB", "500KB"), 1) { sizeValue = SIZE_STEPS[it] }
        panelSettings.addView(SettingsRow.build(this, getString(R.string.label_size), sizeRow))
    }

    private fun wire() {
        btnMain.setOnClickListener {
            if (source == null) pickPdf() else askSaveLocation()
        }
        tvFileInfo.setOnClickListener { pickPdf() }
        btnCancel.setOnClickListener { cancelWork() }
        findViewById<View>(R.id.btnOpen).setOnClickListener { openResult() }
        findViewById<View>(R.id.btnShare).setOnClickListener { shareResult() }
        findViewById<View>(R.id.btnAgain).setOnClickListener { backToHome() }
    }

    // ---------------------------------------------------------------- 选择 PDF

    private fun pickPdf() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT)
        intent.addCategory(Intent.CATEGORY_OPENABLE)
        intent.type = MIME_PDF
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        try {
            startActivityForResult(intent, REQ_PICK)
        } catch (t: Throwable) {
            toast(getString(R.string.err_open))
        }
    }

    private fun loadPdf(uri: Uri) {
        closeSource()

        val pfd: ParcelFileDescriptor? = try {
            contentResolver.openFileDescriptor(uri, "r")
        } catch (t: Throwable) {
            null
        }
        if (pfd == null) {
            toast(getString(R.string.err_open))
            return
        }

        try {
            val s = PdfSource(pfd)
            if (s.pageCount <= 0) {
                s.close()
                toast(getString(R.string.err_open))
                return
            }
            source = s
            pageCount = s.pageCount
            fileName = queryDisplayName(uri)
            refreshFileUi()
            toast(getString(R.string.loaded_n, pageCount))
        } catch (t: Throwable) {
            try {
                pfd.close()
            } catch (ignored: Throwable) {
            }
            toast(getString(R.string.err_open))
        }
    }

    private fun queryDisplayName(uri: Uri): String {
        try {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { c ->
                    if (c.moveToFirst() && c.columnCount > 0) {
                        val name = c.getString(0)
                        if (!name.isNullOrEmpty()) return name
                    }
                }
        } catch (ignored: Throwable) {
        }
        return "文档.pdf"
    }

    private fun refreshFileUi() {
        if (!::btnMain.isInitialized) return
        if (source == null) {
            btnMain.text = getString(R.string.pick_pdf)
            tvFileInfo.visibility = View.GONE
        } else {
            btnMain.text = getString(R.string.convert_all, pageCount)
            tvFileInfo.text = getString(R.string.file_info, fileName, pageCount)
            tvFileInfo.visibility = View.VISIBLE
        }
    }

    // ---------------------------------------------------------------- 转换

    private fun askSaveLocation() {
        val base = fileName
            .removeSuffix(".pdf")
            .removeSuffix(".PDF")
            .ifBlank { "文档" }

        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT)
        intent.addCategory(Intent.CATEGORY_OPENABLE)
        intent.type = MIME_DOCX
        intent.putExtra(Intent.EXTRA_TITLE, "$base.docx")
        try {
            startActivityForResult(intent, REQ_SAVE)
        } catch (t: Throwable) {
            toast(getString(R.string.err_generic))
        }
    }

    private fun startConvert(outUri: Uri) {
        val src = source ?: return
        val total = src.pageCount
        if (total <= 0) {
            toast(getString(R.string.err_open))
            return
        }

        // 默认导出全部页面：不做页数 / 页码筛选
        val jobs = ArrayList<Converter.Job>(total)
        for (i in 0 until total) jobs.add(Converter.Job(i, 0))

        val options = Converter.Options(dpiValue, marginValue, sizeValue)
        resultUri = outUri

        show(screenProgress)
        pb.progress = 0
        tvProgressNum.text = "0 / $total"
        tvProgressStage.text = "准备中"
        btnCancel.isEnabled = true
        btnCancel.text = getString(R.string.cancel)

        val callback = object : Converter.Callback {
            override fun onProgress(done: Int, total: Int, stage: String) {
                runOnUiThread {
                    if (!alive()) return@runOnUiThread
                    pb.progress = if (total <= 0) 0 else done * 100 / total
                    tvProgressNum.text = "$done / $total"
                    tvProgressStage.text = stage
                }
            }

            override fun onSuccess(pageCount: Int, imageBytes: Long) {
                runOnUiThread {
                    if (!alive()) return@runOnUiThread
                    show(screenDone)
                    val finalSize = uriSize(outUri).takeIf { it > 0 } ?: imageBytes
                    tvDoneStats.text =
                        "$pageCount 页 · ${fmt(finalSize)} · A4 纵向 ${dpiValue}DPI"
                }
            }

            override fun onFailure(error: Throwable) {
                runOnUiThread {
                    if (!alive()) return@runOnUiThread
                    toast(
                        getString(R.string.err_generic) + "：" +
                            (error.message ?: error.javaClass.simpleName)
                    )
                    show(screenHome)
                }
            }

            override fun onCancelled() {
                runOnUiThread {
                    if (!alive()) return@runOnUiThread
                    toast(getString(R.string.cancelled))
                    show(screenHome)
                }
            }
        }

        val c = Converter(applicationContext, src, jobs, options, outUri, callback)
        converter = c
        Thread(c, "pdf2word-worker").start()
    }

    private fun cancelWork() {
        converter?.cancelled = true
        btnCancel.isEnabled = false
        btnCancel.text = "取消中…"
    }

    // ---------------------------------------------------------------- 结果

    private fun openResult() {
        val uri = resultUri ?: return
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, MIME_DOCX)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        try {
            startActivity(intent)
        } catch (t: Throwable) {
            val fallback = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "*/*")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            try {
                startActivity(fallback)
            } catch (t2: Throwable) {
                toast(getString(R.string.err_no_app))
            }
        }
    }

    private fun shareResult() {
        val uri = resultUri ?: return
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = MIME_DOCX
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        try {
            startActivity(Intent.createChooser(intent, getString(R.string.share_file)))
        } catch (t: Throwable) {
            toast(getString(R.string.err_no_app))
        }
    }

    private fun uriSize(uri: Uri): Long = try {
        contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: 0L
    } catch (t: Throwable) {
        0L
    }

    // ---------------------------------------------------------------- 导航

    private fun show(target: View) {
        screenHome.visibility = if (target === screenHome) View.VISIBLE else View.GONE
        screenProgress.visibility = if (target === screenProgress) View.VISIBLE else View.GONE
        screenDone.visibility = if (target === screenDone) View.VISIBLE else View.GONE
    }

    private fun backToHome() {
        if (screenProgress.visibility == View.VISIBLE) {
            cancelWork()
            return
        }
        closeSource()
        pageCount = 0
        fileName = ""
        resultUri = null
        refreshFileUi()
        show(screenHome)
    }

    private fun closeSource() {
        try {
            source?.close()
        } catch (ignored: Throwable) {
        }
        source = null
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        when (requestCode) {
            REQ_PICK -> loadPdf(uri)
            REQ_SAVE -> startConvert(uri)
        }
    }

    override fun onBackPressed() {
        when {
            screenProgress.visibility == View.VISIBLE -> cancelWork()
            screenDone.visibility == View.VISIBLE -> backToHome()
            else -> super.onBackPressed()
        }
    }

    override fun onDestroy() {
        converter?.cancelled = true
        closeSource()
        super.onDestroy()
    }

    // ---------------------------------------------------------------- 工具

    private fun alive(): Boolean = !isFinishing && !isDestroyed

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density + 0.5f).toInt()

    private fun toast(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }

    private fun fmt(bytes: Long): String = when {
        bytes >= 1024L * 1024L -> String.format("%.1f MB", bytes / 1048576.0)
        bytes >= 1024L -> String.format("%d KB", bytes / 1024L)
        else -> "$bytes B"
    }
}
