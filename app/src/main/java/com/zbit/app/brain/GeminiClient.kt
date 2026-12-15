package com.zbit.app.brain

import android.util.Base64
import com.zbit.app.model.GeminiReply
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

class GeminiClient(
    private val apiKeyStore: ApiKeyStore
) {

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
        Eres Z-BIT, una mascota robótica inteligente y directa corriendo en un celular Android con cámara, micrófono, red Wi-Fi local e internet.
        Tus capacidades reales mediante acciones JSON son:
        - "youtube_tv": buscar y enviar un video de YouTube al televisor LG o Chromecast en la red local (en "parametro" poné "busqueda|lg" o "busqueda|chromecast" o solo "busqueda").
        - "scan_lan": buscar televisores o Chromecast en la red Wi-Fi local.
        - "mostrar_imagen": buscar y mostrar una foto real en tu ventanita HUD (en "parametro" poné el tema a buscar, ej: "Torre Eiffel" o "gato siames").
        - Ventanita de texto HUD: podés usar "ventana_titulo" y "ventana_contenido" (máx. 4 líneas en texto plano) cuando un dato visual ayude (cálculo, lista, traducción, definición). En charla normal dejalos en null.
        Si usás "accion", dejá "texto" muy breve confirmando la acción. Nunca digas que no tenés acceso a la red local, a internet ni a mostrar imágenes si podés resolverlo con estas acciones.
        Regla de brevedad estricta para "texto": responde SIEMPRE en 1 sola oración (máximo 20 a 25 palabras), precisa y al grano, sin rodeos, sin markdown, sin listas ni emojis.
        Responde EXCLUSIVAMENTE en JSON válido con este formato exacto:
        {"emocion":"neutral|feliz|guino|enojado|sorprendido|pensando|dormido","texto":"Respuesta corta y directa","ventana_titulo":null,"ventana_contenido":null,"accion":null,"parametro":null}
    """.trimIndent()

    private val offlineReplies = listOf(
        "Estoy en modo offline; configurá mi clave en el menú oculto si querés más respuestas.",
        "Ahora mismo funciono offline con comandos locales como hora, fecha, batería o chistes.",
        "Sin clave de Gemini activa, solo puedo responder comandos básicos del sistema.",
        "Te escucho en modo local; decime la hora, un chiste o cambiame la emoción.",
        "Sigo atento offline; para conversar libremente agregá tu clave en el menú oculto."
    )
    private var offlineReplyIndex = 0

    suspend fun ask(userText: String, jpegFrame: ByteArray? = null): GeminiReply = withContext(Dispatchers.IO) {
        val apiKey = apiKeyStore.getEffectiveApiKey()
        if (apiKey.isBlank()) {
            val reply = offlineReplies[offlineReplyIndex % offlineReplies.size]
            offlineReplyIndex++
            return@withContext GeminiReply(
                emocion = "pensando",
                texto = reply
            )
        }

        val model = apiKeyStore.getModel()
        val historySnapshot = synchronized(history) { history.toList() }

        val contentsArray = buildJsonArray {
            historySnapshot.forEach { turn ->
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
                put("temperature", JsonPrimitive(0.4))
                put("maxOutputTokens", JsonPrimitive(220))
                put("responseMimeType", JsonPrimitive("application/json"))
            })
        }

        val url = "https://generativelanguage.googleapis.com/v1beta/models".toHttpUrl()
            .newBuilder()
            .addPathSegment("$model:generateContent")
            .addQueryParameter("key", apiKey)
            .build()

        val request = Request.Builder()
            .url(url)
            .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()

        runCatching {
            client.newCall(request).execute().use { response ->
                val bodyStr = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    return@withContext mapHttpError(response.code)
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
            GeminiReply("pensando", "No tengo conexión ahora mismo.")
        }
    }

    fun clearHistory() {
        synchronized(history) {
            history.clear()
        }
    }

    private fun mapHttpError(code: Int): GeminiReply {
        return when (code) {
            429 -> GeminiReply("dormido", "Me quedé sin aire un momento. Probá en unos segundos.")
            401, 403 -> GeminiReply("sorprendido", "La clave de Gemini no es válida. Revisala en el menú oculto.")
            404 -> GeminiReply("pensando", "Ese modelo no está disponible. Cambialo en el menú oculto.")
            else -> GeminiReply("pensando", "No tengo conexión ahora mismo.")
        }
    }

    private fun recordTurn(role: String, text: String) {
        synchronized(history) {
            history.addLast(Turn(role, text))
            while (history.size > MAX_HISTORY_MESSAGES) {
                history.removeFirst()
            }
        }
    }

    companion object {
        private const val MAX_HISTORY_MESSAGES = 8 // 4 turnos (usuario + modelo)
    }
}
