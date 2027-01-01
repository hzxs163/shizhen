package com.hzxs163.qiuyuantu

import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.text.InputType
import android.os.Bundle
import android.os.Environment
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.GridLayout
import android.widget.ArrayAdapter
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import android.widget.VideoView
import androidx.appcompat.app.AppCompatActivity
import androidx.documentfile.provider.DocumentFile
import com.bumptech.glide.Glide
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private lateinit var input: EditText
    private lateinit var status: TextView
    private lateinit var progress: ProgressBar
    private lateinit var resultBox: LinearLayout
    private lateinit var topPanel: LinearLayout
    private lateinit var scrollResult: ScrollView
    private lateinit var historyBox: LinearLayout
    private lateinit var historyList: LinearLayout
    private lateinit var historyEmpty: TextView

    private var current: ParseResult? = null
    private var job: Job? = null

    private val prefs by lazy { getPreferences(Context.MODE_PRIVATE) }

    private val defaultDir: File
        get() = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        input = findViewById(R.id.input)
        status = findViewById(R.id.status)
        progress = findViewById(R.id.progress)
        resultBox = findViewById(R.id.result)
        topPanel = findViewById(R.id.topPanel)
        scrollResult = findViewById(R.id.scrollResult)
        historyBox = findViewById(R.id.historyBox)
        historyList = findViewById(R.id.historyList)
        historyEmpty = findViewById(R.id.historyEmpty)

        // 加载自定义 API 地址，默认官方
        Api.setBase(prefs.getString("api_base", "https://ynvan.com") ?: "https://ynvan.com")

        findViewById<Button>(R.id.parseBtn).setOnClickListener {
            val url = input.text.toString().trim()
            if (url.isEmpty()) {
                toast("先粘贴分享链接")
                return@setOnClickListener
            }
            hideKeyboard()
            parse(url)
        }

        // 粘贴按钮：读取剪贴板填入输入框并自动解析
        findViewById<Button>(R.id.clearBtn).setOnClickListener {
            val clip = clipboardText()
            if (clip.isNullOrBlank()) {
                toast("剪贴板为空")
            } else {
                fillAndParse(clip.toString())
            }
        }

        // 启动时自动把剪贴板内容填进输入框，像链接才解析
        val auto = clipboardText()
        if (!auto.isNullOrBlank()) fillAndParse(auto.toString(), auto = true)

        // 右上角设置（齿轮图标）
        findViewById<ImageButton>(R.id.settingsBtn).setOnClickListener { openSettings() }

        // 底部标签页
        findViewById<Button>(R.id.tabParse).setOnClickListener { switchTab(true) }
        findViewById<Button>(R.id.tabHistory).setOnClickListener { switchTab(false) }

        intent?.data?.toString()?.let { openUrl ->
            if (openUrl.isNotBlank()) {
                input.setText(openUrl)
                parse(openUrl)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        renderHistory()
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQUEST_PICK_DIR && resultCode == Activity.RESULT_OK) {
            data?.data?.let { uri ->
                contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
                prefs.edit().putString("tree_uri", uri.toString()).apply()
                toast("已选择存放目录")
            }
        }
    }

    private fun clipboardText(): CharSequence? {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clip: ClipData? = cm.primaryClip
        return if (clip != null && clip.itemCount > 0) clip.getItemAt(0).coerceToText(this) else null
    }

    // ---------- 设置 ----------

    private fun openSettings() {
        val ctx = this
        val wrap = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(40, 16, 40, 0)
        }

        val apiLabel = TextView(ctx).apply { text = "API 地址"; textSize = 13f }
        val apiInput = EditText(ctx).apply {
            setText(Api.BASE)
            hint = "https://ynvan.com"
            inputType = InputType.TYPE_TEXT_VARIATION_URI
        }
        val dirLabel = TextView(ctx).apply { text = "存放目录"; textSize = 13f }
        val dirInput = EditText(ctx).apply {
            setText(currentSaveDirDisplay())
            hint = "目录路径，或点「选择目录」"
        }
        val pick = Button(ctx).apply { text = "选择目录" }

        wrap.addView(apiLabel)
        wrap.addView(apiInput)
        wrap.addView(dirLabel)
        wrap.addView(dirInput)
        wrap.addView(pick)

        val dialog = AlertDialog.Builder(ctx)
            .setTitle("设置")
            .setView(wrap)
            .setPositiveButton("保存") { _, _ ->
                Api.setBase(apiInput.text.toString())
                prefs.edit()
                    .putString("api_base", Api.BASE)
                    .putString("save_dir", dirInput.text.toString().trim())
                    .apply()
                toast("已保存设置")
            }
            .setNegativeButton("取消", null)
            .create()

        pick.setOnClickListener {
            dialog.dismiss()
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), REQUEST_PICK_DIR)
        }
        dialog.show()
    }

    private fun currentSaveDirDisplay(): String {
        val tree = prefs.getString("tree_uri", null)
        if (!tree.isNullOrBlank()) return tree
        return prefs.getString("save_dir", defaultDir.absolutePath) ?: defaultDir.absolutePath
    }

    // ---------- 标签页 ----------

    private fun switchTab(isParse: Boolean) {
        scrollResult.visibility = if (isParse) View.VISIBLE else View.GONE
        historyBox.visibility = if (isParse) View.GONE else View.VISIBLE
        // 下载记录页隐藏顶部的输入框、粘贴和解析按钮
        topPanel.visibility = if (isParse) View.VISIBLE else View.GONE
        if (!isParse) renderHistory()
    }

    // ---------- 下载记录 ----------

    private data class HistoryItem(val filename: String, val where: String, val size: Long, val time: Long)

    private fun historyItems(): MutableList<HistoryItem> {
        val out = mutableListOf<HistoryItem>()
        val raw = prefs.getString("history", "[]") ?: "[]"
        val arr = JSONArray(raw)
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            out.add(
                HistoryItem(
                    o.optString("filename", ""),
                    o.optString("where", ""),
                    o.optLong("size", 0),
                    o.optLong("time", 0),
                )
            )
        }
        return out
    }

    private fun saveHistory(items: List<HistoryItem>) {
        val arr = JSONArray()
        items.take(200).forEach { it ->
            arr.put(JSONObject().apply {
                put("filename", it.filename)
                put("where", it.where)
                put("size", it.size)
                put("time", it.time)
            })
        }
        prefs.edit().putString("history", arr.toString()).apply()
    }

    private fun addHistory(filename: String, where: String, size: Long) {
        val items = historyItems().toMutableList()
        items.add(0, HistoryItem(filename, where, size, System.currentTimeMillis()))
        saveHistory(items)
    }

    private fun removeHistoryAt(index: Int) {
        val items = historyItems().toMutableList()
        if (index in items.indices) {
            items.removeAt(index)
            saveHistory(items)
        }
    }

    private fun renderHistory() {
        historyList.removeAllViews()
        val items = historyItems()
        historyEmpty.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
        val fmt = SimpleDateFormat("MM-dd HH:mm", Locale.getDefault())
        items.forEachIndexed { i, it ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = 8 }
            }
            val label = TextView(this).apply {
                text = "${it.filename}\n${fmt.format(Date(it.time))} · ${(it.size / 1024 / 1024)} MB\n${it.where}"
                textSize = 13f
                layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
            }
            val del = Button(this).apply {
                text = "删除"
                layoutParams = LinearLayout.LayoutParams(-2, -2)
            }
            del.setOnClickListener {
                removeHistoryAt(i)
                renderHistory()
            }
            row.addView(label)
            row.addView(del)
            historyList.addView(row)
        }
    }

    // ---------- 解析与渲染 ----------

    private fun parse(url: String) {
        job?.cancel()
        job = CoroutineScope(Dispatchers.Main).launch {
            setBusy(true)
            try {
                val r = Api.parse(url)
                current = r
                render(r)
            } catch (e: Exception) {
                status.text = "解析失败：${e.message ?: e.javaClass.simpleName}"
            } finally {
                setBusy(false)
            }
        }
    }

    private fun render(r: ParseResult) {
        status.text = "解析成功"
        resultBox.removeAllViews()

        addText("来源", r.source)
        addText("标题", r.title)
        r.author?.name?.let { addText("作者", it) }

        // 时长和尺寸放在同一行
        val meta = mutableListOf<String>()
        r.duration?.let { meta.add("时长 %.1f 秒".format(it)) }
        if (r.width != null && r.height != null) meta.add("尺寸 ${r.width} × ${r.height}")
        if (meta.isNotEmpty()) addText("信息", meta.joinToString(" · "))

        r.images.forEachIndexed { i, img ->
            val iv = ImageView(this).apply {
                layoutParams = LinearLayout.LayoutParams(-1, 240)
                setPadding(0, 8, 0, 0)
                scaleType = ImageView.ScaleType.CENTER_CROP
            }
            resultBox.addView(iv)
            val thumb = Api.signedProxyUrl(img.url, r.sig)
            Glide.with(this).load(thumb).into(iv)

            addButton("下载图片 ${i + 1}") {
                downloadFile(
                    Api.signedProxyUrl(img.url, r.sig, download = true),
                    "img_${i + 1}.jpg"
                )
            }
            img.livePhotoUrl?.let { live ->
                addButton("下载实况视频 ${i + 1}") {
                    val base = safeName(r.title, "mp4").substringBeforeLast('.')
                    downloadFile(
                        Api.signedProxyUrl(live, r.sig, download = true),
                        "实况_${i + 1}_$base.mp4"
                    )
                }
            }
        }

        if (r.hasVideo) {
            // 封面缩略图 + 点按全屏播放
            r.coverUrl?.let { cover ->
                val iv = ImageView(this).apply {
                    layoutParams = LinearLayout.LayoutParams(-1, 200)
                    setPadding(0, 8, 0, 0)
                    scaleType = ImageView.ScaleType.CENTER_CROP
                }
                resultBox.addView(iv)
                Glide.with(this).load(Api.signedProxyUrl(cover, r.sig)).into(iv)
                iv.setOnClickListener { playFullscreen(Api.signedProxyUrl(r.videoUrl!!, r.sig)) }
            }

            addButton("播放视频") { playFullscreen(Api.signedProxyUrl(r.videoUrl!!, r.sig)) }

            // 三个转换按钮放在同一行
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = 8 }
            }
            listOf("转 GIF" to "gif", "转 实况照片" to "livephoto", "转 动态照片" to "motionphoto").forEach { (label, format) ->
                val b = Button(this).apply {
                    text = label
                    layoutParams = LinearLayout.LayoutParams(0, -2, 1f).apply {
                        marginEnd = 8
                    }
                }
                b.setOnClickListener {
                    if (format == "gif") showGifOptions() else startConvert(format)
                }
                row.addView(b)
            }
            resultBox.addView(row)
        }

        // 清晰度按钮两列排布，一行放两个
        if (r.formats.isNotEmpty()) {
            val grid = GridLayout(this).apply {
                columnCount = 2
                layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = 8 }
            }
            r.formats.forEach { f ->
                val b = Button(this).apply {
                    text = "下载 ${f.label}" +
                        (f.filesize?.let { "（${(it / 1024 / 1024)} MB）" } ?: "")
                    layoutParams = GridLayout.LayoutParams().apply {
                        width = 0
                        height = -2
                        columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f)
                        setMargins(0, 0, 8, 8)
                    }
                }
                b.setOnClickListener {
                    f.url?.let {
                        downloadFile(
                            Api.signedProxyUrl(it, r.sig, download = true),
                            safeName(r.title, "mp4")
                        )
                    }
                }
                grid.addView(b)
            }
            resultBox.addView(grid)
        }

        r.musicUrl?.let {
            addButton("下载音乐") {
                downloadFile(
                    Api.signedProxyUrl(it, r.sig, download = true),
                    safeName(r.title, "mp3")
                )
            }
        }
    }

    /** 填入输入框并解析。auto 为启动自动填充时，仅在像链接时才解析。 */
    private fun fillAndParse(text: String, auto: Boolean = false) {
        val url = text.trim()
        input.setText(url)
        hideKeyboard()
        if (!auto || looksLikeUrl(url)) {
            parse(url)
        } else if (auto) {
            toast("剪贴板不是链接")
        }
    }

    private fun looksLikeUrl(s: String): Boolean =
        s.contains("http://") || s.contains("https://")

    private fun hideKeyboard() {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        imm.hideSoftInputFromWindow(input.windowToken, 0)
        input.clearFocus()
    }

    /** 全屏播放视频。 */
    private fun playFullscreen(url: String) {
        val dialog = Dialog(this, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        val vv = VideoView(this)
        dialog.setContentView(vv)
        dialog.setOnDismissListener { vv.stopPlayback() }
        vv.setVideoURI(Uri.parse(url))
        vv.setOnPreparedListener { it.start() }
        vv.setOnCompletionListener { dialog.dismiss() }
        dialog.show()
    }

    private fun startConvert(
        format: String,
        start: Double? = null,
        end: Double? = null,
        fps: Int? = null,
        width: Int? = null,
    ) {
        val r = current ?: return
        if (!r.hasVideo) {
            toast("当前结果没有视频，无法转换")
            return
        }
        job = CoroutineScope(Dispatchers.Main).launch {
            setBusy(true)
            status.text = "提交转换…"
            try {
                val sourceId = Api.prepare(r.videoUrl!!, r.sig, r.title)
                val jobId = Api.convert(sourceId, format, start, end, fps, width)
                pollJob(jobId)
            } catch (e: Exception) {
                status.text = "转换失败：${e.message ?: e.javaClass.simpleName}"
            } finally {
                setBusy(false)
            }
        }
    }

    /** 转 GIF 前选时长 / 帧率 / 宽度，控制产物体积。 */
    /** 转 GIF 前选时间区域 / 帧率 / 宽度，控制产物体积。 */
    private fun showGifOptions() {
        val ctx = this
        val wrap = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(40, 16, 40, 0)
        }

        fun label(t: String) = TextView(ctx).apply { text = t; textSize = 13f }
        fun field(def: String): EditText = EditText(ctx).apply { setText(def) }

        val startInput = field("0:00")
        val endInput = field("0:10")
        val fpses = listOf("12 fps", "15 fps", "24 fps", "30 fps")
        val fpsSpin = Spinner(ctx).apply {
            adapter = ArrayAdapter(ctx, android.R.layout.simple_spinner_dropdown_item, fpses)
        }
        val widths = listOf("原始尺寸", "480 px", "720 px", "1080 px")
        val widthSpin = Spinner(ctx).apply {
            adapter = ArrayAdapter(ctx, android.R.layout.simple_spinner_dropdown_item, widths)
        }

        wrap.addView(label("开始时间（如 2:12）"))
        wrap.addView(startInput)
        wrap.addView(label("结束时间（如 2:18）"))
        wrap.addView(endInput)
        wrap.addView(label("帧率"))
        wrap.addView(fpsSpin)
        wrap.addView(label("宽度"))
        wrap.addView(widthSpin)

        AlertDialog.Builder(ctx)
            .setTitle("转 GIF")
            .setView(wrap)
            .setPositiveButton("开始转换") { _, _ ->
                val start = parseTime(startInput.text.toString())
                val end = parseTime(endInput.text.toString())
                if (start == null || end == null || start >= end) {
                    toast("时间区域无效：开始要小于结束")
                    return@setPositiveButton
                }
                val fps = fpses[fpsSpin.selectedItemPosition].removeSuffix(" fps").toIntOrNull()
                val width = when (widthSpin.selectedItemPosition) {
                    0 -> null
                    1 -> 480
                    2 -> 720
                    else -> 1080
                }
                startConvert("gif", start, end, fps, width)
            }
            .setNegativeButton("取消", null)
            .show()
    }

    /** 解析 m:ss / h:mm:ss / 纯秒。 */
    private fun parseTime(s: String): Double? {
        val t = s.trim()
        if (t.isEmpty()) return null
        return if (t.contains(':')) {
            val parts = t.split(':').mapNotNull { it.toDoubleOrNull() }
            when (parts.size) {
                2 -> parts[0] * 60 + parts[1]
                3 -> parts[0] * 3600 + parts[1] * 60 + parts[2]
                else -> null
            }
        } else {
            t.toDoubleOrNull()
        }
    }

    private suspend fun pollJob(jobId: String) = withContext(Dispatchers.IO) {
        while (isActive) {
            val st = Api.jobStatus(jobId)
            when (st.status) {
                "done" -> {
                    withContext(Dispatchers.Main) {
                        status.text = "转换完成"
                        val name = safeName(current?.title ?: "result", extOf(st.filename ?: "result.bin"))
                        addButton("下载结果（${st.filename ?: "file"}）") {
                            downloadFile(Api.jobFileUrl(jobId), name)
                        }
                        addButton("预览结果") { openUrl(Api.jobPreviewUrl(jobId)) }
                    }
                    return@withContext
                }
                "error" -> {
                    withContext(Dispatchers.Main) {
                        status.text = "转换失败：${st.message ?: "未知错误"}"
                    }
                    return@withContext
                }
                else -> {
                    val p = st.progress
                    withContext(Dispatchers.Main) {
                        status.text = if (p != null) "转换中… $p%" else "转换中…"
                    }
                    delay(1500)
                }
            }
        }
    }

    /** 打开输出流：优先用 SAF 选的目录，其次用设置里的路径。 */
    private fun openDownloadStream(filename: String): OutputStream? {
        val treeUriStr = prefs.getString("tree_uri", null)
        if (!treeUriStr.isNullOrBlank()) {
            val tree = Uri.parse(treeUriStr)
            val root = DocumentFile.fromTreeUri(this, tree) ?: return null
            val df = root.findFile(filename) ?: root.createFile(mimeFor(filename), filename)
            return df?.let { contentResolver.openOutputStream(it.uri) }
        }
        val dir = File(prefs.getString("save_dir", defaultDir.absolutePath) ?: defaultDir.absolutePath)
        if (!dir.exists() && !dir.mkdirs()) return null
        return File(dir, filename).outputStream()
    }

    /** 按扩展名给 SAF 创建文件用正确的 MIME，避免提供方改掉扩展名。 */
    private fun mimeFor(filename: String): String {
        val ext = extOf(filename).lowercase()
        return when (ext) {
            "mp4" -> "video/mp4"
            "gif" -> "image/gif"
            "jpg", "jpeg" -> "image/jpeg"
            "png" -> "image/png"
            "mov" -> "video/quicktime"
            "mp3" -> "audio/mpeg"
            "webp" -> "image/webp"
            else -> "application/octet-stream"
        }
    }

    /** 同名文件存在时加时间戳，避免覆盖。 */
    private fun uniqueFilename(filename: String): String {
        val treeUriStr = prefs.getString("tree_uri", null)
        val exists = if (!treeUriStr.isNullOrBlank()) {
            val root = DocumentFile.fromTreeUri(this, Uri.parse(treeUriStr))
            root?.findFile(filename) != null
        } else {
            val dir = File(prefs.getString("save_dir", defaultDir.absolutePath) ?: defaultDir.absolutePath)
            File(dir, filename).exists()
        }
        if (!exists) return filename
        val i = filename.lastIndexOf('.')
        val base = if (i > 0) filename.substring(0, i) else filename
        val ext = if (i > 0) filename.substring(i) else ""
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(Date())
        return "${base}_$stamp$ext"
    }

    /** Download with an in-app progress row. */
    private fun downloadFile(url: String, filename: String) {
        val name = uniqueFilename(filename)
        val stream = openDownloadStream(name)
        if (stream == null) {
            toast("无法打开存放目录，请到设置里重新选择")
            return
        }

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = 4 }
            setPadding(0, 0, 0, 4)
        }
        val label = TextView(this).apply {
            text = name
            textSize = 12f
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        }
        val bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = 8 }
            max = 100
        }
        val pct = TextView(this).apply { textSize = 12f }
        row.addView(label)
        row.addView(bar)
        row.addView(pct)
        resultBox.addView(row)

        CoroutineScope(Dispatchers.Main).launch {
            try {
                val size = Api.downloadTo(url, stream) { done, total ->
                    val p = if (total > 0) (done * 100 / total).toInt() else -1
                    runOnUiThread {
                        bar.progress = p.coerceAtLeast(0)
                        pct.text = if (total > 0) "$p%" else "%.1f MB".format(done / 1024.0 / 1024.0)
                    }
                }
                pct.text = "完成"
                addHistory(name, currentSaveDirDisplay(), size)
                toast("已保存：$name")
            } catch (e: Exception) {
                runOnUiThread {
                    pct.text = "失败"
                    toast("下载失败：${e.message ?: e.javaClass.simpleName}")
                }
            }
        }
    }

    private fun openUrl(url: String) {
        val i = Intent(Intent.ACTION_VIEW, Uri.parse(url))
        startActivity(i)
    }

    private fun addText(label: String, value: String) {
        resultBox.addView(TextView(this).apply {
            text = "$label：$value"
            textSize = 15f
            setPadding(0, 8, 0, 0)
        })
    }

    private fun addButton(text: String, onClick: () -> Unit) {
        resultBox.addView(Button(this).apply {
            this.text = text
            setOnClickListener { onClick() }
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = 8 }
        })
    }

    private fun setBusy(busy: Boolean) {
        progress.visibility = if (busy) View.VISIBLE else View.GONE
        findViewById<Button>(R.id.parseBtn).isEnabled = !busy
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    /** 用标题生成安全的文件名：先去掉开头的 # 和空白，只取第一个 # 号前的部分，非法字符替换为下划线，过长截断。 */
    private fun safeName(title: String, ext: String): String {
        val base0 = title
            .trim()
            .trimStart { it == '#' || it.isWhitespace() }
            .substringBefore('#')
            .trim()
        val cleaned = base0
            .replace(Regex("[\\\\/:*?\"<>|\\s]+"), "_")
            .take(60)
            .trimEnd('_', '.')
        val base = if (cleaned.isEmpty()) "video" else cleaned
        return "$base.$ext"
    }

    private fun extOf(filename: String): String {
        val i = filename.lastIndexOf('.')
        return if (i > 0 && i < filename.length - 1) filename.substring(i + 1) else "bin"
    }

    companion object {
        private const val REQUEST_PICK_DIR = 42
    }
}
