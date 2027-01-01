package com.hzxs163.qiuyuantu

import android.app.DownloadManager
import android.content.Context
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
import com.bumptech.glide.Glide
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : AppCompatActivity() {

    private lateinit var input: EditText
    private lateinit var status: TextView
    private lateinit var progress: ProgressBar
    private lateinit var resultBox: LinearLayout
    private lateinit var dlManager: DownloadManager

    private var current: ParseResult? = null
    private var job: Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        input = findViewById(R.id.input)
        status = findViewById(R.id.status)
        progress = findViewById(R.id.progress)
        resultBox = findViewById(R.id.result)
        dlManager = getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager

        findViewById<Button>(R.id.parseBtn).setOnClickListener {
            val url = input.text.toString().trim()
            if (url.isEmpty()) {
                toast("先粘贴分享链接")
                return@setOnClickListener
            }
            parse(url)
        }

        intent?.data?.toString()?.let { openUrl ->
            if (openUrl.isNotBlank()) {
                input.setText(openUrl)
                parse(openUrl)
            }
        }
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
        r.duration?.let { addText("时长", "%.1f 秒".format(it)) }
        if (r.width != null && r.height != null) addText("尺寸", "${r.width} × ${r.height}")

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
                enqueueDownload(Api.signedProxyUrl(img.url, r.sig, download = true),
                    "img_${i + 1}.jpg")
            }
            img.livePhotoUrl?.let { live ->
                addButton("下载实况视频 ${i + 1}") {
                    enqueueDownload(Api.signedProxyUrl(live, r.sig, download = true),
                        "live_${i + 1}.mp4")
                }
            }
        }

        if (r.hasVideo) {
            val vv = VideoView(this).apply {
                layoutParams = LinearLayout.LayoutParams(-1, 480)
            }
            resultBox.addView(vv)
            vv.setVideoURI(Uri.parse(Api.signedProxyUrl(r.videoUrl!!, r.sig)))
            vv.start()

            addButton("转 GIF") { startConvert("gif") }
            addButton("转 实况照片") { startConvert("livephoto") }
            addButton("转 动态照片") { startConvert("motionphoto") }
        }

        r.formats.forEachIndexed { i, f ->
            addButton("下载 ${f.label}" + (f.filesize?.let { "（${(it / 1024 / 1024)} MB）" } ?: "")) {
                f.url?.let {
                    enqueueDownload(Api.signedProxyUrl(it, r.sig, download = true),
                        "video_${i + 1}.mp4")
                }
            }
        }

        r.musicUrl?.let { addButton("下载音乐") {
            enqueueDownload(Api.signedProxyUrl(it, r.sig, download = true), "music.mp3")
        } }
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
                            enqueueDownload(Api.jobFileUrl(jobId), st.filename ?: "result.bin")
                        }
                        addButton("预览结果") {
                            openUrl(Api.jobPreviewUrl(jobId))
                        }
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

    private fun enqueueDownload(url: String, filename: String) {
        try {
            val req = DownloadManager.Request(Uri.parse(url))
                .setTitle(filename)
                .setDescription("求原图下载")
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, filename)
                .setAllowedOverMetered(true)
                .setAllowedOverRoaming(true)
            dlManager.enqueue(req)
            toast("已开始下载：$filename")
        } catch (e: Exception) {
            toast("下载失败：${e.message ?: e.javaClass.simpleName}")
        }
    }

    private fun openUrl(url: String) {
        val i = android.content.Intent(android.content.Intent.ACTION_VIEW, Uri.parse(url))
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
}
