package com.hzxs163.qiuyuantu

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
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
import java.io.File
import java.io.OutputStream

class MainActivity : AppCompatActivity() {

    private lateinit var input: EditText
    private lateinit var status: TextView
    private lateinit var progress: ProgressBar
    private lateinit var resultBox: LinearLayout
    private lateinit var saveDir: EditText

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
        saveDir = findViewById(R.id.saveDir)

        saveDir.setText(prefs.getString("save_dir", defaultDir.absolutePath) ?: defaultDir.absolutePath)

        findViewById<Button>(R.id.parseBtn).setOnClickListener {
            val url = input.text.toString().trim()
            if (url.isEmpty()) {
                toast("先粘贴分享链接")
                return@setOnClickListener
            }
            parse(url)
        }

        // 粘贴按钮：读取剪贴板填入输入框
        findViewById<Button>(R.id.clearBtn).setOnClickListener {
            val clip = clipboardText()
            if (clip.isNullOrBlank()) {
                toast("剪贴板为空")
            } else {
                input.setText(clip.trim())
                toast("已粘贴剪贴板内容")
            }
        }

        // 启动时自动把剪贴板内容填进输入框
        val auto = clipboardText()
        if (!auto.isNullOrBlank()) input.setText(auto.trim())

        findViewById<Button>(R.id.saveDirBtn).setOnClickListener {
            val dir = saveDir.text.toString().trim()
            if (dir.isEmpty()) {
                toast("目录不能为空")
                return@setOnClickListener
            }
            prefs.edit().putString("save_dir", dir).apply()
            toast("已保存存放目录")
        }

        // 点选目录：打开系统目录选择器
        saveDir.setOnClickListener { pickDirectory() }

        intent?.data?.toString()?.let { openUrl ->
            if (openUrl.isNotBlank()) {
                input.setText(openUrl)
                parse(openUrl)
            }
        }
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
                saveDir.setText(uri.toString())
                toast("已选择存放目录")
            }
        }
    }

    private fun clipboardText(): CharSequence? {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clip: ClipData? = cm.primaryClip
        return if (clip != null && clip.itemCount > 0) clip.getItemAt(0).coerceToText(this) else null
    }

    private fun pickDirectory() {
        startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), REQUEST_PICK_DIR)
    }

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
                layoutParams = LinearLayout.LayoutParams(-1, 480)
                setPadding(0, 16, 0, 0)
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
                    downloadFile(
                        Api.signedProxyUrl(live, r.sig, download = true),
                        "live_${i + 1}.mp4"
                    )
                }
            }
        }

        if (r.hasVideo) {
            val vv = VideoView(this).apply {
                layoutParams = LinearLayout.LayoutParams(-1, 480)
            }
            resultBox.addView(vv)
            vv.setVideoURI(Uri.parse(Api.signedProxyUrl(r.videoUrl!!, r.sig)))

            // 不自动播放，由用户点播放
            addButton("播放视频") { vv.start() }

            // 三个转换按钮放在同一行
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = 16 }
            }
            listOf("转 GIF", "转 实况照片", "转 动态照片").forEach { label ->
                val b = Button(this).apply {
                    text = label
                    layoutParams = LinearLayout.LayoutParams(0, -2, 1f).apply {
                        marginEnd = 12
                    }
                }
                b.setOnClickListener { startConvert(label.removePrefix("转 ").trim()) }
                row.addView(b)
            }
            resultBox.addView(row)
        }

        r.formats.forEachIndexed { i, f ->
            addButton("下载 ${f.label}" + (f.filesize?.let { "（${(it / 1024 / 1024)} MB）" } ?: "")) {
                f.url?.let {
                    downloadFile(
                        Api.signedProxyUrl(it, r.sig, download = true),
                        "video_${i + 1}.mp4"
                    )
                }
            }
        }

        r.musicUrl?.let {
            addButton("下载音乐") {
                downloadFile(Api.signedProxyUrl(it, r.sig, download = true), "music.mp3")
            }
        }
    }

    private fun startConvert(format: String) {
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
                val jobId = Api.convert(sourceId, format)
                pollJob(jobId)
            } catch (e: Exception) {
                status.text = "转换失败：${e.message ?: e.javaClass.simpleName}"
            } finally {
                setBusy(false)
            }
        }
    }

    private suspend fun pollJob(jobId: String) = withContext(Dispatchers.IO) {
        while (isActive) {
            val st = Api.jobStatus(jobId)
            when (st.status) {
                "done" -> {
                    withContext(Dispatchers.Main) {
                        status.text = "转换完成"
                        addButton("下载结果（${st.filename ?: "file"}）") {
                            downloadFile(Api.jobFileUrl(jobId), st.filename ?: "result.bin")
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

    /** 打开输出流：优先用 SAF 选的目录，其次用输入框里的路径。 */
    private fun openDownloadStream(filename: String): OutputStream? = try {
        val treeUriStr = prefs.getString("tree_uri", null)
        if (!treeUriStr.isNullOrBlank()) {
            val tree = Uri.parse(treeUriStr)
            val root = DocumentFile.fromTreeUri(this, tree) ?: return null
            val df = root.findFile(filename) ?: root.createFile("application/octet-stream", filename)
            df ?: return null
            contentResolver.openOutputStream(df.uri)
        } else {
            val dir = File(saveDir.text.toString().trim())
            if (!dir.exists() && !dir.mkdirs()) return null
            File(dir, filename).outputStream()
        }
    } catch (e: Exception) {
        null
    }

    /** Download with an in-app progress row. */
    private fun downloadFile(url: String, filename: String) {
        val stream = openDownloadStream(filename)
        if (stream == null) {
            toast("无法打开存放目录，请重新选择")
            return
        }

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = 8 }
        }
        val name = TextView(this).apply {
            text = filename
            textSize = 13f
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        }
        val bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = 12 }
            max = 100
        }
        val pct = TextView(this).apply { textSize = 12f }
        row.addView(name)
        row.addView(bar)
        row.addView(pct)
        resultBox.addView(row)

        CoroutineScope(Dispatchers.Main).launch {
            try {
                Api.downloadTo(url, stream) { done, total ->
                    val p = if (total > 0) (done * 100 / total).toInt() else -1
                    bar.progress = p.coerceAtLeast(0)
                    pct.text = if (total > 0) "$p%" else "%.1f MB".format(done / 1024.0 / 1024.0)
                }
                pct.text = "完成"
                toast("已保存：$filename")
            } catch (e: Exception) {
                pct.text = "失败"
                toast("下载失败：${e.message ?: e.javaClass.simpleName}")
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
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = 16 }
        })
    }

    private fun setBusy(busy: Boolean) {
        progress.visibility = if (busy) View.VISIBLE else View.GONE
        findViewById<Button>(R.id.parseBtn).isEnabled = !busy
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    companion object {
        private const val REQUEST_PICK_DIR = 42
    }
}
