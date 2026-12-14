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

    fun needsVisualContext(transcript: String): Boolean {
        val t = normalize(transcript)
        val triggers = listOf(
            "que ves", "que tengo", "mira esto", "mira",
            "como me queda", "quien soy", "que hay", "mostrame"
        )
        return triggers.any { t.contains(it) }
    }
}
