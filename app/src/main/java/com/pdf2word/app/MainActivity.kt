package com.pdf2word.app

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Typeface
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
import com.pdf2word.app.core.SameDirOutput
import com.pdf2word.app.ui.DropdownField
import com.pdf2word.app.ui.NumberField
import com.pdf2word.app.ui.SettingsRow

/**
 * 单流程：选 PDF -> 直接转换全部页面 -> 完成。
 * 输出默认落在源 PDF 同一目录；系统不允许时退回保存对话框。
 */
class MainActivity : Activity() {

    companion object {
        private const val REQ_PICK = 1001
        private const val REQ_SAVE = 1002
        private const val MIME_PDF = "application/pdf"
        private const val MIME_DOCX = SameDirOutput.MIME_DOCX

        private val DPI_OPTIONS = intArrayOf(200, 300, 500)
        private val SIZE_OPTIONS = intArrayOf(150, 300, 500)
        private val PAPER_NAMES = arrayOf("A4", "A3")
        private val PAPER_W = floatArrayOf(210f, 297f)
        private val PAPER_H = floatArrayOf(297f, 420f)
    }

    private lateinit var screenHome: View
    private lateinit var screenProgress: View
    private lateinit var screenDone: View

    private lateinit var btnMain: Button
    private lateinit var tvFileInfo: TextView
    private lateinit var panelSettings: LinearLayout
    private lateinit var marginTb: NumberField
    private lateinit var marginLr: NumberField

    private lateinit var pb: ProgressBar
    private lateinit var tvProgressNum: TextView
    private lateinit var tvProgressStage: TextView
    private lateinit var tvDoneStats: TextView
    private lateinit var btnCancel: Button

    private var source: PdfSource? = null
    private var sourceUri: Uri? = null
    private var pageCount = 0
    private var fileName = ""

    private var resultUri: Uri? = null
    private var pendingUri: Uri? = null
    private var converter: Converter? = null

    private var dpiIndex = 1
    private var paperIndex = 0
    private var landscape = false
    private var sizeIndex = 1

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
        title.setTypeface(null, Typeface.BOLD)
        title.setPadding(0, dp(12), 0, dp(4))
        panelSettings.addView(title)

        val dpi = DropdownField(this, listOf("200 DPI", "300 DPI", "500 DPI"), dpiIndex) {
            dpiIndex = it
        }
        panelSettings.addView(SettingsRow.build(this, getString(R.string.label_dpi), dpi))

        val paper = DropdownField(this, PAPER_NAMES.toList(), paperIndex) { paperIndex = it }
        panelSettings.addView(SettingsRow.build(this, getString(R.string.label_paper), paper))

        val orient = DropdownField(
            this,
            listOf(getString(R.string.opt_portrait), getString(R.string.opt_landscape)),
            0
        ) { landscape = it == 1 }
        panelSettings.addView(SettingsRow.build(this, getString(R.string.label_orientation), orient))

        marginTb = NumberField(this, 22, getString(R.string.unit_mm))
        panelSettings.addView(SettingsRow.build(this, getString(R.string.label_margin_tb), marginTb))

        marginLr = NumberField(this, 22, getString(R.string.unit_mm))
        panelSettings.addView(SettingsRow.build(this, getString(R.string.label_margin_lr), marginLr))

        val size = DropdownField(this, listOf("150 KB", "300 KB", "500 KB"), sizeIndex) {
            sizeIndex = it
        }
        panelSettings.addView(SettingsRow.build(this, getString(R.string.label_size), size))
    }

    private fun wire() {
        btnMain.setOnClickListener {
            if (source == null) pickPdf() else beginConvert()
        }
        tvFileInfo.setOnClickListener { pickPdf() }
        // 点首页图标 → 关于本软件
        findViewById<View>(R.id.imgLogo).setOnClickListener { showAbout() }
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
        intent.putExtra(Intent.EXTRA_MIME_TYPES, arrayOf(MIME_PDF))
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        try {
            startActivityForResult(intent, REQ_PICK)
        } catch (t: Throwable) {
            toast(getString(R.string.err_open))
        }
    }

    /** 有些文件管理器不理会 MIME 过滤，这里再兜一次，非 PDF 直接拒绝。 */
    private fun isPdf(uri: Uri): Boolean {
        val name = queryDisplayName(uri)
        if (name != null && name.lowercase().endsWith(".pdf")) return true
        val mime = try {
            contentResolver.getType(uri)
        } catch (t: Throwable) {
            null
        }
        return mime == MIME_PDF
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
            sourceUri = uri
            pageCount = s.pageCount
            fileName = queryDisplayName(uri) ?: "文档.pdf"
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

    private fun queryDisplayName(uri: Uri): String? {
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
        return null
    }

    private fun baseName(): String {
        val n = fileName
        var base = n
        if (base.lowercase().endsWith(".pdf")) base = base.substring(0, base.length - 4)
        return if (base.isBlank()) "文档" else base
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

    private fun beginConvert() {
        val srcUri = sourceUri ?: return
        val tb = marginTb.value(22)
        val lr = marginLr.value(22)

        val pw = PAPER_W[paperIndex]
        val ph = PAPER_H[paperIndex]
        val contentW = (if (landscape) ph else pw) - 2f * lr - 1f
        val contentH = (if (landscape) pw else ph) - 2f * tb - 2f
        if (contentW < 30f || contentH < 30f) {
            toast(getString(R.string.err_margin))
            return
        }

        val target = SameDirOutput.resolve(this, srcUri, baseName())
        if (target != null) {
            pendingUri = target.uri
            startConvert(target.uri, target.where)
        } else {
            askSaveLocation(srcUri)
        }
    }

    /** 系统不允许写同目录时的退路：保存对话框直接开在源文件所在目录。 */
    private fun askSaveLocation(srcUri: Uri) {
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT)
        intent.addCategory(Intent.CATEGORY_OPENABLE)
        intent.type = MIME_DOCX
        intent.putExtra(Intent.EXTRA_TITLE, baseName() + ".docx")
        SameDirOutput.parentUriOf(srcUri)?.let {
            intent.putExtra("android.provider.extra.INITIAL_URI", it)
        }
        try {
            startActivityForResult(intent, REQ_SAVE)
        } catch (t: Throwable) {
            toast(getString(R.string.err_generic))
        }
    }

    private fun startConvert(outUri: Uri, where: String) {
        val src = source ?: return
        val total = src.pageCount
        if (total <= 0) {
            toast(getString(R.string.err_open))
            return
        }

        // 默认导出全部页面：不做页数 / 页码筛选
        val jobs = ArrayList<Converter.Job>(total)
        for (i in 0 until total) jobs.add(Converter.Job(i, 0))

        val options = Converter.Options(
            dpi = DPI_OPTIONS[dpiIndex],
            paperWmm = PAPER_W[paperIndex],
            paperHmm = PAPER_H[paperIndex],
            landscape = landscape,
            marginTb = marginTb.value(22),
            marginLr = marginLr.value(22),
            maxKb = SIZE_OPTIONS[sizeIndex]
        )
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

            override fun onSuccess(pages: Int, imageBytes: Long) {
                runOnUiThread {
                    if (!alive()) return@runOnUiThread
                    pendingUri?.let {
                        SameDirOutput.publish(this@MainActivity, it)
                        pendingUri = null
                    }
                    show(screenDone)
                    val finalSize = uriSize(outUri).takeIf { it > 0 } ?: imageBytes
                    val paper = PAPER_NAMES[paperIndex]
                    val orient =
                        getString(if (landscape) R.string.opt_landscape else R.string.opt_portrait)
                    tvDoneStats.text = getString(
                        R.string.done_stats,
                        pages,
                        fmt(finalSize),
                        paper,
                        orient,
                        DPI_OPTIONS[dpiIndex]
                    )
                    if (where.isNotEmpty()) toast(getString(R.string.saved_to, where))
                }
            }

            override fun onFailure(error: Throwable) {
                runOnUiThread {
                    if (!alive()) return@runOnUiThread
                    pendingUri?.let {
                        SameDirOutput.discard(this@MainActivity, it)
                        pendingUri = null
                    }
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
                    pendingUri?.let {
                        SameDirOutput.discard(this@MainActivity, it)
                        pendingUri = null
                    }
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

    // ---------------------------------------------------------------- 关于

    /** 点首页图标弹出：软件功能说明 + 版本信息。 */
    private fun showAbout() {
        val view = layoutInflater.inflate(R.layout.dialog_about, null)
        view.findViewById<TextView>(R.id.tvAboutVersion).text =
            getString(R.string.about_version, versionName())
        val dlg = AlertDialog.Builder(this)
            .setView(view)
            .setPositiveButton(R.string.about_ok, null)
            .create()
        // 按钮跟随品牌绿，避免落到主题的水泥灰
        dlg.setOnShowListener {
            dlg.getButton(AlertDialog.BUTTON_POSITIVE)?.setTextColor(getColor(R.color.brand))
        }
        dlg.show()
    }

    /** 读安装包的 versionName，避免文案与工程版本号脱节。 */
    private fun versionName(): String = try {
        packageManager.getPackageInfo(packageName, 0).versionName ?: "1.0"
    } catch (t: Throwable) {
        "1.0"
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
        sourceUri = null
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        when (requestCode) {
            REQ_PICK -> {
                if (!isPdf(uri)) {
                    toast(getString(R.string.err_not_pdf))
                    return
                }
                loadPdf(uri)
            }
            REQ_SAVE -> startConvert(uri, "")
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
