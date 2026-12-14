# Z-BIT // CORE-OS v1.4

Mascota robótica virtual nativa para Android (Kotlin + Jetpack Compose), diseñada para correr en orientación **vertical** en un **Motorola Moto G8** (Snapdragon 665, 4 GB RAM) sin necesidad de una PC prendida.

## Qué incluye este repositorio
- **Estética Z-BIT HUD:** Pantalla vertical oscura con grilla táctica cian, telemetría HUD, ojos expresivos con cejas, pupilas, guiños, sonrojo y boca sincronizada al volumen real de la voz (RMS).
- **Audio Offline con Sherpa-ONNX ($0):**
  - **Silero VAD:** Detección de voz e interrupción en vivo (*barge-in*).
  - **Whisper Tiny (ONNX):** Transcripción de voz a texto en español sin internet.
  - **Piper TTS (ONNX):** Voz neuronal en español (con respaldo automático a Android TTS si aún no cargaste los modelos).
  - **Cancelación de eco por hardware:** `AudioManager.MODE_IN_COMMUNICATION` + `AcousticEchoCanceler`.
- **Visión Local + Bajo Demanda:** CameraX + Google ML Kit para seguir tu rostro en local (gratis) y envío de foto comprimida a Gemini *solo* cuando le preguntas qué está viendo.
- **Cerebro en 2 Niveles:** Router local instantáneo (hora, batería, sueño, guiño) + **Gemini API** con respuestas JSON estructuradas.
- **Simulador Web (`preview/preview.html`):** Abre este archivo en Chrome para probar la cara, el HUD, el seguimiento ocular y la boca reactiva antes de compilar la APK.

---

## Cómo compilar la APK gratis usando GitHub (sin instalar Android Studio)

1. Crea un repositorio nuevo en GitHub llamado **`z-bit`** (puedes dejarlo Privado).
2. Sube el contenido de esta carpeta a tu repositorio:
   ```bash
   git init
   git add .
   git commit -m "feat: proyecto inicial Z-BIT"
   git branch -M main
   git remote add origin https://github.com/TU_USUARIO/z-bit.git
   git push -u origin main
   ```
3. Agrega tu clave gratuita de Google AI Studio como secreto:
   - En GitHub ve a **Settings → Secrets and variables → Actions → New repository secret**.
   - Nombre: `GEMINI_API_KEY`
   - Valor: tu API Key de Gemini.
4. Ve a la pestaña **Actions** en GitHub, abre la ejecución **Build Z-BIT Android APK** (o ejecútala manualmente con *Run workflow*).
5. Al finalizar, descarga el artefacto **`z-bit-debug-apk`**, descomprímelo e instala `app-debug.apk` en tu Motorola Moto G8.

> **Nota sobre modelos de voz:** El workflow de GitHub Actions incluye una opción (`download_models`) para descargar automáticamente Silero VAD, Whisper Tiny y Piper Español dentro de la APK. Si quieres una APK más liviana primero para probar solo el HUD, la cámara y Gemini con voz nativa de Android, puedes correr el workflow con `download_models = false`.
