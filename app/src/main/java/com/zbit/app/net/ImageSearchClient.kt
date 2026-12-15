package com.zbit.app.net

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

data class HudImageResult(
    val title: String,
    val summary: String,
    val bitmap: Bitmap
)

/**
 * Obtiene una imagen real y un breve resumen desde la API pública de Wikipedia (sin API key)
 * para mostrarla en la ventanita HUD de Z-BIT.
 */
class ImageSearchClient {

    private val client = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .build()

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    suspend fun searchImage(query: String): HudImageResult? = withContext(Dispatchers.IO) {
        val clean = query.trim()
        if (clean.isBlank()) return@withContext null

        fetchFromWiki("es", clean) ?: fetchFromWiki("en", clean)
    }

    private fun fetchFromWiki(lang: String, query: String): HudImageResult? {
        val searchUrl = "https://$lang.wikipedia.org/w/api.php" +
            "?action=opensearch&search=${URLEncoder.encode(query, "UTF-8")}&limit=3&format=json"

        val titles = runCatching {
            val req = Request.Builder()
                .url(searchUrl)
                .header("User-Agent", "ZBitAndroidBot/1.4")
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@runCatching emptyList()
                val raw = resp.body?.string().orEmpty()
                // opensearch devuelve [query, [titles], ...]
                val arrMatch = Regex("""\[.*?,\[(.*?)\]""").find(raw)?.groupValues?.getOrNull(1).orEmpty()
                Regex(""""([^"]+)"""").findAll(arrMatch).map { it.groupValues[1] }.toList()
            }
        }.getOrDefault(emptyList())

        val candidates = (listOf(query) + titles).distinct()
        for (title in candidates) {
            val encodedTitle = URLEncoder.encode(title.replace(" ", "_"), "UTF-8")
            val summaryUrl = "https://$lang.wikipedia.org/api/rest_v1/page/summary/$encodedTitle"
            val result = runCatching {
                val req = Request.Builder()
                    .url(summaryUrl)
                    .header("User-Agent", "ZBitAndroidBot/1.4")
                    .build()
                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@use null
                    val obj = json.parseToJsonElement(resp.body?.string().orEmpty()).jsonObject
                    val imgUrl = obj["thumbnail"]?.jsonObject?.get("source")?.jsonPrimitive?.content
                        ?: return@use null
                    val pageTitle = obj["title"]?.jsonPrimitive?.content ?: title
                    val extract = obj["extract"]?.jsonPrimitive?.content.orEmpty()
                        .split(Regex("(?<=[.!?])\\s+"))
                        .firstOrNull()
                        .orEmpty()
                    val bmp = downloadBitmap(imgUrl) ?: return@use null
                    HudImageResult(pageTitle, extract, bmp)
                }
            }.getOrNull()
            if (result != null) return result
        }
        return null
    }

    private fun downloadBitmap(url: String): Bitmap? {
        return runCatching {
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", "ZBitAndroidBot/1.4")
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val bytes = resp.body?.bytes() ?: return@use null
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            }
        }.getOrNull()
    }
}
