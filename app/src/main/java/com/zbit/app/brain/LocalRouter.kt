package com.zbit.app.brain

import android.content.Context
import android.os.BatteryManager
import com.zbit.app.model.Emotion
import java.text.Normalizer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class LocalRouteResult(
    val emotion: Emotion,
    val replyText: String
)

data class CastCommand(
    val query: String,
    val targetHint: String?,
    val listOnly: Boolean = false
)

class LocalRouter(private val context: Context) {

    private val jokes = listOf(
        "Por que los robots no tienen miedo? Porque tenemos nervios de acero.",
        "Que le dice un bit al otro? Nos vemos en el bus.",
        "Mi bateria no me falla, solo entra en modo ahorro de chistes."
    )

    private var jokeIndex = 0

    fun normalize(raw: String): String {
        val decomposed = Normalizer.normalize(raw.lowercase(Locale("es", "AR")), Normalizer.Form.NFD)
        return decomposed
            .replace(Regex("\\p{InCombiningDiacriticalMarks}+"), "")
            .replace(Regex("[¿¡?!.,;:()\\[\\]\"']+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    fun tryHandle(transcript: String): LocalRouteResult? {
        val text = normalize(transcript)
        if (text.isBlank()) return null

        return when {
            text.contains("que hora") || text == "hora" || text.contains("decime la hora") -> {
                val time = SimpleDateFormat("HH:mm", Locale("es", "AR")).format(Date())
                LocalRouteResult(Emotion.HAPPY, "Son las $time.")
            }
            text.contains("que dia") || text.contains("fecha") || text.contains("que dia es hoy") -> {
                val date = SimpleDateFormat("EEEE d 'de' MMMM", Locale("es", "AR")).format(Date())
                LocalRouteResult(Emotion.HAPPY, "Hoy es $date.")
            }
            text.contains("bateria") || text.contains("carga") -> {
                val pct = getBatteryPercent()
                val emo = if (pct <= 20) Emotion.SURPRISED else Emotion.HAPPY
                LocalRouteResult(emo, "Tengo $pct por ciento de bateria.")
            }
            text.contains("chiste") || text.contains("haceme reir") || text.contains("contame algo gracioso") -> {
                val joke = jokes[jokeIndex % jokes.size]
                jokeIndex++
                LocalRouteResult(Emotion.HAPPY, joke)
            }
            text.contains("dormite") || text.contains("a dormir") || text.contains("descansa") -> {
                LocalRouteResult(Emotion.SLEEPY, "Bueno, me pongo a descansar un rato.")
            }
            text.contains("despertate") || text.contains("despierta") || text.contains("arriba") -> {
                LocalRouteResult(Emotion.HAPPY, "Listo, ya estoy despierto y atento.")
            }
            text.contains("guina") || text.contains("guiname") || text.contains("guino") -> {
                LocalRouteResult(Emotion.WINK, "Ahi va un guino tactico.")
            }
            text.contains("enojate") || text.contains("enojado") || text.contains("ponete serio") -> {
                LocalRouteResult(Emotion.ANGRY, "Grr, modo serio activado.")
            }
            text.contains("ponete feliz") || text.contains("feliz") || text.contains("alegre") -> {
                LocalRouteResult(Emotion.HAPPY, "Me encanta estar de buen humor.")
            }
            text.contains("sorprendete") || text.contains("sorpresa") -> {
                LocalRouteResult(Emotion.SURPRISED, "No me lo esperaba para nada.")
            }
            text.contains("pensa") || text.contains("pensando") -> {
                LocalRouteResult(Emotion.THINKING, "Dejame procesar eso un segundo.")
            }
            text.contains("callate") || text.contains("silencio") || text.contains("basta") -> {
                LocalRouteResult(Emotion.NEUTRAL, "Ok, silencio.")
            }
            text.contains("como estas") || text.contains("como andas") || text.contains("todo bien") -> {
                LocalRouteResult(Emotion.HAPPY, "Todo excelente por aca, listo para charlar con vos.")
            }
            text.contains("quien sos") || text.contains("como te llamas") || text.contains("tu nombre") -> {
                LocalRouteResult(Emotion.WINK, "Soy Z-BIT, tu mascota robotica autonoma.")
            }
            text.contains("que podes hacer") || text.contains("que sabes hacer") || text.contains("ayuda") -> {
                LocalRouteResult(
                    Emotion.HAPPY,
                    "Puedo decirte la hora, la fecha, la bateria, contarte chistes, seguir tu rostro y cambiar de emocion."
                )
            }
            text.contains("gracias") -> {
                LocalRouteResult(Emotion.WINK, "De nada, cuando quieras.")
            }
            text.contains("te quiero") || text.contains("sos lindo") || text.contains("me caes bien") || text.contains("sos crack") -> {
                LocalRouteResult(Emotion.HAPPY, "Aww, gracias. Vos tambien me caes genial.")
            }
            text.contains("aburrido") || text.contains("que hacemos") -> {
                val joke = jokes[jokeIndex % jokes.size]
                jokeIndex++
                LocalRouteResult(Emotion.HAPPY, "Para cortar el aburrimiento, ahi va un chiste: $joke")
            }
            text.contains("chau") || text.contains("nos vemos") || text.contains("hasta luego") -> {
                LocalRouteResult(Emotion.WINK, "Nos vemos pronto. Aca voy a estar.")
            }
            text.contains("que haces") -> {
                LocalRouteResult(Emotion.NEUTRAL, "Aca estoy, mirandote y listo para charlar.")
            }
            text.startsWith("hola") || text.startsWith("buenas") || text.startsWith("buen dia") || text.contains("hola zbit") || text.contains("hola z bit") || text.contains("que tal") -> {
                LocalRouteResult(Emotion.HAPPY, "Hola! Aca Z-BIT listo para charlar.")
            }
            else -> null
        }
    }

    fun getBatteryPercent(): Int {
        val bm = context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
        return bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)?.coerceIn(0, 100) ?: 100
    }

    /**
     * Detecta si el usuario llamó a Z-BIT (o "Bit") por su nombre al inicio o solo.
     * Devuelve un Pair(hasWakeWord, remainingText).
     */
    fun stripWakeWord(transcript: String): Pair<Boolean, String> {
        val rawTrimmed = transcript.trim()
        val norm = normalize(rawTrimmed)
        val wakePatterns = listOf(
            "hola z bit", "hola zbit", "oye z bit", "oye zbit", "che z bit", "che zbit",
            "hey z bit", "hey zbit", "ey z bit", "ey zbit",
            "hola bit", "oye bit", "che bit", "hey bit", "ey bit",
            "z bit", "zbit", "zeta bit", "setabit", "sibit", "cebit", "sebit", "c bit", "cbit", "sbit",
            "bit"
        )
        for (wake in wakePatterns) {
            // "bit" suelto sin orden posterior se ignora para evitar disparos por ruido/música
            if (norm == wake && wake != "bit") return true to ""
            if (norm.startsWith("$wake ")) {
                val remainder = norm.removePrefix("$wake ").trim()
                return true to remainder
            }
        }
        return false to rawTrimmed
    }

    /**
     * Detecta alucinaciones comunes de Whisper frente a música de fondo o ruido.
     */
    fun isMusicOrHallucination(rawTranscript: String): Boolean {
        if (rawTranscript.contains('♪') || rawTranscript.contains('♫')) return true
        val t = normalize(rawTranscript)
        if (t.length < 2) return true

        val noisePhrases = setOf(
            "musica", "music", "subtitulos", "subtitulado", "aplausos", "risas",
            "silencio", "gracias por ver", "gracias por mirar", "suscribite", "suscribete",
            "amara org", "subtitulos realizados por", "continuara"
        )
        if (noisePhrases.any { t == it || t.contains("amara org") || t.contains("subtitulos") }) {
            return true
        }

        // Repeticiones típicas de letra cantada o bucle ("la la la", "na na na", etc.)
        val words = t.split(" ").filter { it.isNotBlank() }
        if (words.size >= 3 && words.distinct().size == 1) return true
        return false
    }

    fun shouldCloseAttention(transcript: String): Boolean {
        val t = normalize(transcript)
        return listOf(
            "deja de escuchar", "no escuches", "modo reposo", "standby",
            "eso es todo", "nada mas", "chau", "nos vemos", "hasta luego",
            "callate", "silencio", "basta"
        ).any { t.contains(it) }
    }

    fun needsVisualContext(transcript: String): Boolean {
        val t = normalize(transcript)
        val triggers = listOf(
            "que ves", "que tengo", "mira esto", "mira",
            "como me queda", "quien soy", "que hay", "mostrame"
        )
        return triggers.any { t.contains(it) }
    }

    fun parseCastCommand(transcript: String): CastCommand? {
        val t = normalize(transcript)
        if (t.isBlank()) return null

        val tvAliases = listOf(
            "smart tv", "televisor", "television", "transvisor", "tele visor", "tele", "tv",
            "chromecast", "chrome cast", "cromo cast", "cromcast", "cast", "pantalla", "lg"
        )
        val hasTvTarget = tvAliases.any { Regex("\\b$it\\b").containsMatchIn(t) }
        val hasYoutubeCastVerb = t.contains("youtube") && listOf(
            "pone", "pon", "manda", "mandame", "envia", "enviame", "reproduci",
            "reproducir", "abri", "abrir", "lanza", "busca", "buscar", "play"
        ).any { t.contains(it) }
        val hasNetworkScan = listOf(
            "red local", "en la red", "en la lan", "en el wifi", "wifi", "conectados",
            "aparatos", "dispositivos", "que teles", "que televisores", "que transvisores",
            "busca tele", "buscar tele"
        ).any { t.contains(it) }

        if (!hasTvTarget && !hasYoutubeCastVerb && !hasNetworkScan) return null

        val targetHint = when {
            t.contains("chromecast") || t.contains("chrome cast") ||
                t.contains("cromo cast") || t.contains("cromcast") ||
                Regex("\\bcast\\b").containsMatchIn(t) -> "chromecast"
            Regex("\\blg\\b").containsMatchIn(t) -> "lg"
            else -> null
        }

        val listKeywords = listOf(
            "busca", "buscar", "escanea", "escanear", "detecta", "que teles",
            "que televisores", "que transvisores", "aparatos", "dispositivos",
            "que hay en la red", "red local", "conectados", "acceso a la red"
        )
        val playVerbs = listOf(
            "pone", "pon", "manda", "mandame", "envia", "enviame", "reproduci",
            "reproducir", "abri", "abrir", "lanza", "tirame", "mostra", "mostrame", "play",
            "youtube", "video"
        )
        val hasPlayIntent = playVerbs.any { t.contains(it) } && !listKeywords.any { t.contains(it) && !t.contains("video") && !t.contains("youtube") }

        if (!hasPlayIntent && listKeywords.any { t.contains(it) }) {
            return CastCommand(query = "", targetHint = targetHint, listOnly = true)
        }
        if (!hasPlayIntent) return null

        var cleaned = t
        val stripPatterns = listOf(
            "\\b(por favor|zbit|z bit)\\b",
            "\\b(manda|mandame|envia|enviame|pone|poneme|pon|reproduci|reproducir|abri|abrir|lanza|tirame|mostra|mostrame|play)\\b",
            "\\b(en|al|a)\\s+(el|la|un|una)?\\s*(smart tv|televisor|television|transvisor|tele visor|tele|tv|chromecast|chrome cast|cromo cast|cromcast|cast|pantalla|lg)\\b",
            "\\b(smart tv|televisor|television|transvisor|tele visor|tele|tv|chromecast|chrome cast|cromo cast|cromcast|cast|pantalla|lg)\\b",
            "\\b(un|el)?\\s*video\\s+(de|del|en|sobre)?\\b",
            "\\b(de|en)\\s+youtube\\b",
            "\\byoutube\\b"
        )
        for (pattern in stripPatterns) {
            cleaned = cleaned.replace(Regex(pattern), " ")
        }
        cleaned = cleaned.replace(Regex("\\s+"), " ").trim()

        if (cleaned.isBlank()) {
            return CastCommand(query = "", targetHint = targetHint, listOnly = true)
        }
        return CastCommand(query = cleaned, targetHint = targetHint, listOnly = false)
    }

    fun parseImageCommand(transcript: String): String? {
        val t = normalize(transcript)
        if (t.isBlank()) return null
        val imageWords = listOf("imagen", "imagenes", "foto", "fotos", "dibujo")
        if (imageWords.none { Regex("\\b$it\\b").containsMatchIn(t) }) return null
        val verbs = listOf("mostra", "mostrame", "busca", "buscame", "pone", "quiero ver", "ensen", "enseñ")
        if (verbs.none { t.contains(it) }) return null

        var cleaned = t
        val stripPatterns = listOf(
            "\\b(mostra|mostrame|busca|buscame|pone|poneme|quiero ver|ver|dame)\\b",
            "\\b(una|un|la|el|las|los)?\\s*(imagen|imagenes|foto|fotos|dibujo)\\s*(de|del|de la|de los|de las|sobre)?\\b",
            "\\b(por favor|en pantalla|en la ventanita|en una ventanita)\\b"
        )
        for (pattern in stripPatterns) {
            cleaned = cleaned.replace(Regex(pattern), " ")
        }
        cleaned = cleaned.replace(Regex("\\s+"), " ").trim()
        return cleaned.takeIf { it.length >= 2 }
    }
}
