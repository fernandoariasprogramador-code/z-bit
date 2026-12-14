# Z-BIT // CORE-OS

Mascota robótica virtual nativa para Android (Kotlin + Jetpack Compose), diseñada para correr en orientación **vertical fija (`portrait`)** en un **Motorola Moto G8** (Snapdragon 665, 4 GB RAM), en pantalla completa inmersiva y sin necesidad de una PC ni servidor externo.

## Descarga directa de la última APK

- **[Descargar última APK (`app-debug.apk`)](https://github.com/fernandoariasprogramador-code/z-bit/releases/latest/download/app-debug.apk)**
- Alternativa (ejecuciones manuales / artefactos): [GitHub Actions — Build Z-BIT Android APK](https://github.com/fernandoariasprogramador-code/z-bit/actions/workflows/build-apk.yml)

> La descarga directa se actualiza automáticamente en la etiqueta **`latest`** de GitHub Releases cada vez que se ejecuta el workflow en `main`. Si el repositorio es privado, asegúrate de tener sesión iniciada en GitHub antes de abrir el enlace.

---

## Qué incluye este proyecto

### 1. Interfaz HUD y Expresiones (`Jetpack Compose Canvas`)
- Fondo oscuro azul-negro (`#040A10`) con grilla táctica cian, marco HUD superior con barras de señal y nivel real de batería (con indicador de alerta ≤ 15 %).
- Footer minimalista en fuente monoespaciada:
  `Z-BIT // CORE-OS · [MOTOR] · [MODO] · FACE: [LOCK/SCAN]`
- **9 emociones:** `NEUTRAL`, `HAPPY`, `WINK` (guiño en ojo derecho), `ANGRY`, `SURPRISED`, `THINKING`, `LISTENING` (halo pulsante), `SLEEPY` y `DIZZY` (al sacudir el celular durante 3 s).
- Parpadeo automático aleatorio cada **2.5 a 5.5 s** y reloj sincronizado a VSync (`withFrameMillis`) para mantener **60 FPS fluidos**.
- Seguimiento ocular suave (*spring*) con rango amplio: **11.5 % del ancho** en ojos y **~26 px** en pupilas.
- Interacciones físicas: caricia horizontal en la frente (`WINK`), toque para interrumpir el habla o guiñar en silencio, y `ShakeDetector` por acelerómetro.

### 2. Visión Local y Foto Bajo Demanda (`CameraX` + `ML Kit`)
- Cámara frontal (`DEFAULT_FRONT_CAMERA`) con `ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST`.
- **Corrección crítica de buffers YUV:** primero se ejecuta `ML Kit Face Detection` sobre el `InputImage` intacto; recién después se genera el JPEG liviano (máx. 512 px) usando `buffer.duplicate().apply { rewind() }` en los planos Y/U/V para no corromper ni vaciar el frame que analiza ML Kit.
- Eje X espejado, rango amplificado (~`1.4x`), indicador `FACE: LOCK` / `FACE: SCAN` y retorno suave de los ojos al centro tras **2.5 s** sin rostro.

### 3. Audio Natural en Motorola y Motor Offline (`Sherpa-ONNX` + `TTS`)
- **Perfil de audio limpio (sin voz metálica/enlatada):**
  - Se usa `AudioManager.MODE_NORMAL` + `AudioAttributes.USAGE_MEDIA` (`CONTENT_TYPE_SPEECH`) en `AudioTrack` y en `TextToSpeech` (nunca `MODE_IN_COMMUNICATION` ni `USAGE_VOICE_COMMUNICATION`).
  - Micrófono con `MediaRecorder.AudioSource.MIC` y **compuerta anti-eco** mientras habla (+ **350 ms** de cola) para evitar que Z-BIT se escuche a sí mismo.
- **Respaldo natural:** si los modelos `.onnx` no están en `assets/models/`, la app cae sin crashear a `TextToSpeech` nativo en español (`es-AR`, `pitch = 1.05f`, `speechRate = 1.02f`). Con Piper TTS la velocidad está fijada en `1.0f`.
- Cálculo de RMS en tiempo real para sincronizar la apertura y onda de la boca.

### 4. Cerebro en 2 Niveles (*Offline-First* + Gemini Opcional)
- **Nivel 1 — `LocalRouter` (0 ms, sin internet):**
  - Normaliza el texto transcrito (quita tildes, `¿¡?!` y puntuación de Whisper).
  - Resuelve localmente: saludos, hora actual, fecha, porcentaje real de batería, chistes, emociones por voz (*guiñame, enojate, ponete feliz, sorprendete, dormite, despertate, pensá, callate*) y preguntas básicas (*cómo estás, quién sos, qué podés hacer, gracias*).
- **Operación sin `GEMINI_API_KEY`:**
  - `GEMINI_API_KEY` se escapa de forma segura en `app/build.gradle.kts` (`safeGeminiKey`).
  - Si la clave no está configurada, **la app compila y funciona en modo `OFFLINE`** con respuestas locales amigables (nunca le dice al usuario que falta configurar la clave).
- **Nivel 2 — `GeminiClient` (opcional):**
  - Si existe `GEMINI_API_KEY`, conecta a `gemini-2.5-flash-lite` con historial de 6 turnos, JSON estructurado y envío del último JPEG solo ante preguntas visuales (*"qué ves"*, *"qué tengo"*, *"mirá esto"*).

### 5. Simulador Web (`preview/preview.html`)
Archivo HTML/JS autónomo para probar en Chrome las 9 emociones, el seguimiento ocular, caricias, sacudida (`DIZZY`), voz de prueba, micrófono real y el footer dinámico `Z-BIT // CORE-OS · [MOTOR] · [MODO] · FACE: [LOCK/SCAN]`.

---

## Compilación automática en GitHub Actions

1. (Opcional) Configura tu clave de Google AI Studio en **Settings → Secrets and variables → Actions → New repository secret** con el nombre `GEMINI_API_KEY`.
2. Ve a **Actions → Build Z-BIT Android APK** (o haz `push` a `main`). Puedes elegir `download_models = true` (incluye Silero VAD, Whisper Tiny `int8` y Piper `es_ES-glados-medium`) o `false` (APK liviana usando TTS nativo de Android).
3. Al finalizar, descarga la APK desde el **[enlace directo de la última release](https://github.com/fernandoariasprogramador-code/z-bit/releases/latest/download/app-debug.apk)** o desde el artefacto `z-bit-debug-apk` del workflow.
