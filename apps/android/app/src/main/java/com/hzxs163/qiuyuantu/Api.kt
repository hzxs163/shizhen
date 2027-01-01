package com.hzxs163.qiuyuantu

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

object Api {
    /** API 地址，可在设置里改成自部署实例。 */
    var BASE = "https://ynvan.com"
        private set

    fun setBase(url: String) {
        BASE = url.trim().trimEnd('/').ifEmpty { "https://ynvan.com" }
    }

    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private val JSON = "application/json; charset=utf-8".toMediaType()

    suspend fun parse(url: String): ParseResult = withContext(Dispatchers.IO) {
        val encoded = URLEncoder.encode(url, "UTF-8")
        val req = Request.Builder().url("$BASE/api/parse?url=$encoded").get().build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw ApiException("HTTP ${resp.code}")
            val body = resp.body?.string() ?: throw ApiException("空响应")
            val json = JSONObject(body)
            val code = json.optInt("code", 0)
            if (code != 200) {
                throw ApiException(json.optString("message", "解析失败 code=$code"))
            }
            parseResult(json)
        }
    }

    fun signedProxyUrl(url: String, sig: Map<String, String>, filename: String? = null, download: Boolean = false): String {
        val sb = StringBuilder("$BASE/api/proxy?url=${URLEncoder.encode(url, "UTF-8")}")
        sig[url]?.let { sb.append("&sig=").append(URLEncoder.encode(it, "UTF-8")) }
        filename?.let { sb.append("&filename=").append(URLEncoder.encode(it, "UTF-8")) }
        if (download) sb.append("&download=1")
        return sb.toString()
    }

    suspend fun prepare(pageUrl: String, sig: Map<String, String>, title: String): String = withContext(Dispatchers.IO) {
        val payload = JSONObject().apply {
            put("page_url", pageUrl)
            put("title", title)
            sig[pageUrl]?.let { put("sig", it) }
        }
        val req = Request.Builder()
            .url("$BASE/api/prepare")
            .post(payload.toString().toRequestBody(JSON))
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw ApiException("HTTP ${resp.code}")
            val body = resp.body?.string() ?: throw ApiException("空响应")
            val json = JSONObject(body)
            val data = if (json.has("data") && !json.isNull("data")) json.getJSONObject("data") else json
            var sourceId = data.optString("source_id", "")
            val job = data.optJSONObject("job")
            val jobId = job?.optString("id", "") ?: ""
            if (sourceId.isEmpty()) sourceId = job?.optString("source_id", "") ?: ""

            // ready=false 时等准备任务完成，source_id 可能在任务结果里才出现
            if (!data.optBoolean("ready", true) && jobId.isNotEmpty()) {
                while (true) {
                    val st = jobStatus(jobId)
                    if (!st.sourceId.isNullOrEmpty()) sourceId = st.sourceId!!
                    when (st.status) {
                        "done" -> break
                        "error" -> throw ApiException(st.message ?: "准备失败")
                        else -> delay(1500)
                    }
                }
            }
            if (sourceId.isEmpty()) {
                val msg = data.optString("message", "").ifEmpty { data.optString("detail", "") }
                throw ApiException(msg.ifEmpty { "准备任务未返回 source_id" })
            }
            return@withContext sourceId
        }
    }

    suspend fun convert(
        sourceId: String,
        format: String,
        start: Double? = null,
        end: Double? = null,
        fps: Int? = null,
        width: Int? = null,
    ): String = withContext(Dispatchers.IO) {
        val payload = JSONObject().apply {
            put("source_id", sourceId)
            put("format", format)
            start?.let { put("start", it) }
            end?.let { put("end", it) }
            fps?.let { put("fps", it) }
            width?.let { put("width", it) }
        }
        val req = Request.Builder()
            .url("$BASE/api/convert")
            .post(payload.toString().toRequestBody(JSON))
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw ApiException("HTTP ${resp.code}")
            val body = resp.body?.string() ?: throw ApiException("空响应")
            val json = JSONObject(body)
            val data = if (json.has("data") && !json.isNull("data")) json.getJSONObject("data") else json
            val id = data.optString("id", "")
            if (id.isNotEmpty()) return@withContext id
            throw ApiException(data.optString("message", "提交转换失败"))
        }
    }

    suspend fun jobStatus(id: String): JobState = withContext(Dispatchers.IO) {
        val req = Request.Builder().url("$BASE/api/jobs/$id").get().build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw ApiException("HTTP ${resp.code}")
            val body = resp.body?.string() ?: throw ApiException("空响应")
            jobState(JSONObject(body))
        }
    }

    fun jobFileUrl(id: String, download: Boolean = true): String {
        return if (download) "$BASE/api/jobs/$id/file?download=1" else "$BASE/api/jobs/$id/file"
    }

    fun jobPreviewUrl(id: String): String = "$BASE/api/jobs/$id/preview"

    /** Stream a URL into an open stream, reporting progress as (downloaded, total). Returns bytes written. */
    suspend fun downloadTo(url: String, out: java.io.OutputStream, onProgress: (Long, Long) -> Unit): Long =
        withContext(Dispatchers.IO) {
            val req = Request.Builder().url(url).get().build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) throw ApiException("HTTP ${resp.code}")
                val body = resp.body ?: throw ApiException("空响应")
                val total = body.contentLength()
                body.byteStream().use { input ->
                    out.use { output ->
                        val buf = ByteArray(8192)
                        var done = 0L
                        while (true) {
                            val n = input.read(buf)
                            if (n == -1) break
                            done += n
                            output.write(buf, 0, n)
                            onProgress(done, total)
                        }
                        done
                    }
                }
            }
        }

    private fun Response.toError(): ApiException =
        ApiException("HTTP $code ${body?.string()?.take(200)}")
}

class ApiException(message: String) : Exception(message)
