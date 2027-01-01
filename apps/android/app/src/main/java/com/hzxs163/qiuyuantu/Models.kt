package com.hzxs163.qiuyuantu

import org.json.JSONArray
import org.json.JSONObject

data class Author(val name: String?)

data class ImageItem(val url: String, val livePhotoUrl: String?)

data class FormatItem(val label: String, val url: String?, val filesize: Long?)

data class ParseResult(
    val source: String,
    val title: String,
    val author: Author?,
    val duration: Double?,
    val width: Int?,
    val height: Int?,
    val videoUrl: String?,
    val coverUrl: String?,
    val musicUrl: String?,
    val images: List<ImageItem>,
    val formats: List<FormatItem>,
    val sig: Map<String, String>,
) {
    val hasVideo: Boolean get() = !videoUrl.isNullOrBlank()
    val bestFormat: FormatItem? get() = formats.firstOrNull()
}

data class JobState(
    val id: String,
    val status: String,
    val progress: Int?,
    val message: String?,
    val filename: String?,
    val filesize: Long?,
    val sourceId: String?,
)

private fun JSONObject.optStringOrNull(key: String): String? {
    val v = optString(key, "")
    return if (v.isEmpty()) null else v
}

fun parseResult(json: JSONObject): ParseResult {
    val data = json.getJSONObject("data")
    val sigJson = data.optJSONObject("sig") ?: JSONObject()
    val sig = mutableMapOf<String, String>()
    sigJson.keys().forEach { k -> sig[k] = sigJson.getString(k) }

    val authorObj = data.optJSONObject("author")
    val author = if (authorObj != null) Author(authorObj.optStringOrNull("name")) else null

    val images = mutableListOf<ImageItem>()
    val imagesArr = data.optJSONArray("images")
    if (imagesArr != null) {
        for (i in 0 until imagesArr.length()) {
            val o = imagesArr.getJSONObject(i)
            images.add(ImageItem(o.optString("url", ""), o.optStringOrNull("live_photo_url")))
        }
    }

    val formats = mutableListOf<FormatItem>()
    val formatsArr = data.optJSONArray("formats")
    if (formatsArr != null) {
        for (i in 0 until formatsArr.length()) {
            val o = formatsArr.getJSONObject(i)
            formats.add(
                FormatItem(
                    o.optString("label", "格式"),
                    o.optStringOrNull("url"),
                    if (o.has("filesize") && !o.isNull("filesize")) o.getLong("filesize") else null,
                )
            )
        }
    }

    return ParseResult(
        source = data.optString("source", ""),
        title = data.optStringOrNull("title") ?: "（无标题）",
        author = author,
        duration = if (data.has("duration") && !data.isNull("duration")) data.optDouble("duration") else null,
        width = if (data.has("width") && !data.isNull("width")) data.optInt("width") else null,
        height = if (data.has("height") && !data.isNull("height")) data.optInt("height") else null,
        videoUrl = data.optStringOrNull("video_url"),
        coverUrl = data.optStringOrNull("cover_url"),
        musicUrl = data.optStringOrNull("music_url"),
        images = images,
        formats = formats,
        sig = sig,
    )
}

fun jobState(json: JSONObject): JobState {
    val data = if (json.has("data") && !json.isNull("data")) json.getJSONObject("data") else json
    return JobState(
        id = data.optString("id", ""),
        status = data.optString("status", ""),
        progress = if (data.has("progress") && !data.isNull("progress")) data.optInt("progress") else null,
        message = data.optStringOrNull("message"),
        filename = data.optStringOrNull("filename"),
        filesize = if (data.has("filesize") && !data.isNull("filesize")) data.optLong("filesize") else null,
        sourceId = data.optStringOrNull("source_id"),
    )
}
