# SPEC.md — Z-BIT // CORE-OS v1.4 (Mascota Robótica Vertical Android)

## 1. Hardware y Orientación
- **Dispositivo objetivo:** Motorola Moto G8 (Snapdragon 665, 4 GB RAM, cámara frontal perforada superior izquierda).
- **Orientación:** Vertical fija (`portrait`), modo inmersivo sin barras de sistema, pantalla siempre activa (`FLAG_KEEP_SCREEN_ON`).
- **Estética:** Fondo azul-negro profundo (`#040A10`) con grilla HUD cian sutil, esquinas tácticas, barra de señal/batería, pie `Z-BIT // CORE-OS v1.4`, ojos brillantes cian con cejas, iris, pupilas, sonrojo diagonal y boca dinámica sincronizada por amplitud RMS.

## 2. Arquitectura Modular
- `ui/ZBitFaceCanvas.kt`: Renderizado 60 FPS en Jetpack Compose Canvas con 9 estados emocionales (`NEUTRAL`, `HAPPY`, `WINK`, `ANGRY`, `SURPRISED`, `THINKING`, `LISTENING`, `SLEEPY`, `DIZZY`), parpadeo orgánico, seguimiento ocular con *lerp*, detección de caricias y toque para interrumpir.
- `vision/FaceTrackerManager.kt`: CameraX + ML Kit Face Detection en local para mover los ojos hacia el usuario + captura JPEG <= 512px bajo demanda.
- `audio/AudioPipeline.kt` + `audio/SherpaOnnxEngine.kt`: Audio 16 kHz Mono PCM16 con `AcousticEchoCanceler`, Silero VAD para *barge-in*, Whisper Tiny STT y Piper TTS.
- `brain/LocalRouter.kt`: Respuestas en 0 ms sin internet (hora, batería, guiño, dormir, silencio).
- `brain/GeminiClient.kt`: API de Gemini (`gemini-2.5-flash-lite`) con historial de 6 turnos, visión bajo demanda y respuesta JSON estricta `{"emocion": "...", "texto": "..."}`.
- `sensors/ShakeDetector.kt`: Acelerómetro para detectar sacudidas (`DIZZY`).
