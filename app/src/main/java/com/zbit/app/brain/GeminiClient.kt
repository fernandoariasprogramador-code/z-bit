package com.zbit.app.brain

import android.util.Base64
import com.zbit.app.BuildConfig
import com.zbit.app.model.GeminiReply
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

class GeminiClient {

    private val client = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .build()

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    private data class Turn(val role: String, val text: String)
    private val history = ArrayDeque<Turn>()

    private val systemPrompt = """
        Eres Z-BIT, una mascota robótica simpática, expresiva e inteligente que vive en un escritorio.
        Hablas en español rioplatense/latino natural, de forma breve y cálida (máximo 2 o 3 oraciones cortas).
        Nunca uses markdown, asteriscos ni emojis en el texto hablado.
        Responde EXCLUSIVAMENTE con un objeto JSON válido con este formato exacto:
        {"emocion":"neutral|feliz|guino|enojado|sorprendido|pensando|dormido","texto":"Tu respuesta corta aquí"}
    """.trimIndent()

    private val offlineReplies = listOf(
        "Mmm, interesante lo que decís. ¿Querés que te cuente un chiste o la hora?",
        "Te escucho atento. Por ahora no tengo esa respuesta a mano, pero decime otra cosa.",
        "Buena pregunta. Todavía estoy aprendiendo sobre eso.",
        "Jaja, me gusta charlar con vos. ¿Querés saber cuánta batería me queda?",
        "No estoy seguro de eso, pero puedo cambiar de emoción si me lo pedís."
    )
    private var offlineReplyIndex = 0

    suspend fun ask(userText: String, jpegFrame: ByteArray? = null): GeminiReply = withContext(Dispatchers.IO) {
        val apiKey = BuildConfig.GEMINI_API_KEY
        if (apiKey.isBlank()) {
            val reply = offlineReplies[offlineReplyIndex % offlineReplies.size]
            offlineReplyIndex++
            return@withContext GeminiReply(
                emocion = "pensando",
                texto = reply
            )
        }

        val contentsArray = buildJsonArray {
            history.forEach { turn ->
                add(buildJsonObject {
                    put("role", JsonPrimitive(turn.role))
                    put("parts", buildJsonArray {
                        add(buildJsonObject { put("text", JsonPrimitive(turn.text)) })
                    })
                })
            }

            add(buildJsonObject {
                put("role", JsonPrimitive("user"))
                put("parts", buildJsonArray {
                    add(buildJsonObject { put("text", JsonPrimitive(userText)) })
                    if (jpegFrame != null) {
                        add(buildJsonObject {
                            put("inline_data", buildJsonObject {
                                put("mime_type", JsonPrimitive("image/jpeg"))
                                put("data", JsonPrimitive(Base64.encodeToString(jpegFrame, Base64.NO_WRAP)))
                            })
                        })
                    }
                })
            })
        }

        val payload = buildJsonObject {
            put("system_instruction", buildJsonObject {
                put("parts", buildJsonArray {
                    add(buildJsonObject { put("text", JsonPrimitive(systemPrompt)) })
                })
            })
            put("contents", contentsArray)
            put("generationConfig", buildJsonObject {
                put("temperature", JsonPrimitive(0.7))
                put("responseMimeType", JsonPrimitive("application/json"))
            })
        }

        val url = "https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash-lite:generateContent?key=$apiKey"
        val request = Request.Builder()
            .url(url)
            .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()

        runCatching {
            client.newCall(request).execute().use { response ->
                val bodyStr = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    return@withContext GeminiReply("sorprendido", "Tuve un error de conexión código ${response.code}.")
                }
                val root = json.parseToJsonElement(bodyStr).jsonObject
                val rawText = root["candidates"]?.jsonArray
                    ?.firstOrNull()?.jsonObject
                    ?.get("content")?.jsonObject
                    ?.get("parts")?.jsonArray
                    ?.firstOrNull()?.jsonObject
                    ?.get("text")?.jsonPrimitive?.content
                    ?: return@withContext GeminiReply("pensando", "No pude entender bien esa respuesta.")

                val cleaned = rawText.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
                val parsed = json.decodeFromString<GeminiReply>(cleaned)

                recordTurn("user", userText)
                recordTurn("model", parsed.texto)
                parsed
            }
        }.getOrElse {
            GeminiReply("sorprendido", "No pude conectarme a internet ahora mismo.")
        }
    }

    private fun recordTurn(role: String, text: String) {
        history.addLast(Turn(role, text))
        while (history.size > 12) { // 6 pares usuario/modelo
            history.removeFirst()
        }
    }
}
