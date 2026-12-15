package com.zbit.app.net

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

/**
 * Busca el primer videoId real en YouTube sin requerir una clave adicional de YouTube Data API.
 */
class YouTubeSearchClient {

    private val client = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .build()

    private val videoIdRegex = Regex(""""videoId":"([a-zA-Z0-9_-]{11})"""")

    suspend fun searchFirstVideoId(query: String): String? = withContext(Dispatchers.IO) {
        val cleanQuery = query.trim()
        if (cleanQuery.isBlank()) return@withContext null

        val url = "https://www.youtube.com/results".toHttpUrl()
            .newBuilder()
            .addQueryParameter("search_query", cleanQuery)
            .addQueryParameter("hl", "es-419")
            .addQueryParameter("gl", "AR")
            .build()

        val request = Request.Builder()
            .url(url)
            .header(
                "User-Agent",
                "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"
            )
            .header("Accept-Language", "es-AR,es;q=0.9,en;q=0.8")
            .header("Cookie", "CONSENT=YES+cb.20240101-01-p0.es+FX+999")
            .get()
            .build()

        runCatching {
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@withContext null
                val html = response.body?.string().orEmpty()
                videoIdRegex.find(html)?.groupValues?.getOrNull(1)
            }
        }.getOrNull()
    }
}
