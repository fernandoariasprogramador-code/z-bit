package com.zbit.app.brain

import android.content.Context
import android.os.BatteryManager
import com.zbit.app.model.Emotion
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class LocalRouteResult(
    val emotion: Emotion,
    val replyText: String
)

class LocalRouter(private val context: Context) {

    fun tryHandle(transcript: String): LocalRouteResult? {
        val text = transcript.lowercase(Locale("es", "AR")).trim()
        if (text.isBlank()) return null

        return when {
            text.contains("qué hora") || text.contains("que hora") -> {
                val time = SimpleDateFormat("HH:mm", Locale("es", "AR")).format(Date())
                LocalRouteResult(Emotion.HAPPY, "Son las $time.")
            }
            text.contains("batería") || text.contains("bateria") -> {
                val pct = getBatteryPercent()
                val emo = if (pct < 20) Emotion.SURPRISED else Emotion.HAPPY
                LocalRouteResult(emo, "Tengo $pct por ciento de batería.")
            }
            text.contains("dormite") || text.contains("a dormir") || text.contains("descansa") -> {
                LocalRouteResult(Emotion.SLEEPY, "Bueno, me pongo a descansar un rato.")
            }
            text.contains("guiña") || text.contains("guiñame") || text.contains("guiño") -> {
                LocalRouteResult(Emotion.WINK, "Ahí va un guiño táctico.")
            }
            text.contains("callate") || text.contains("silencio") -> {
                LocalRouteResult(Emotion.NEUTRAL, "Ok, silencio.")
            }
            text == "hola" || text == "hola z-bit" || text == "hola zbit" -> {
                LocalRouteResult(Emotion.WINK, "¡Hola! Acá Z-BIT listo para charlar.")
            }
            else -> null
        }
    }

    fun getBatteryPercent(): Int {
        val bm = context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
        return bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)?.coerceIn(0, 100) ?: 100
    }

    fun needsVisualContext(transcript: String): Boolean {
        val t = transcript.lowercase(Locale("es", "AR"))
        val triggers = listOf(
            "qué ves", "que ves", "qué tengo", "que tengo",
            "mirá", "mira esto", "cómo me queda", "como me queda",
            "quién soy", "quien soy", "qué hay", "que hay", "mostrame"
        )
        return triggers.any { t.contains(it) }
    }
}
