#!/usr/bin/env bash
set -euo pipefail

MODELS_DIR="app/src/main/assets/models"
mkdir -p "$MODELS_DIR"

echo "==> 1/3 Descargando Silero VAD..."
curl -fL "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/silero_vad.onnx"   -o "$MODELS_DIR/silero_vad.onnx"

echo "==> 2/3 Descargando Whisper Tiny (Multilingüe / Español)..."
curl -fL "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-whisper-tiny.tar.bz2"   -o "$MODELS_DIR/whisper-tiny.tar.bz2"
tar -xjf "$MODELS_DIR/whisper-tiny.tar.bz2" -C "$MODELS_DIR"
rm -f "$MODELS_DIR/whisper-tiny.tar.bz2"
mv "$MODELS_DIR/sherpa-onnx-whisper-tiny" "$MODELS_DIR/whisper-tiny"

echo "==> 3/3 Descargando Piper TTS Español (es_ES-glados-medium)..."
rm -rf "$MODELS_DIR/piper-es" "$MODELS_DIR/vits-piper-es_ES-glados-medium"
curl -fL "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/vits-piper-es_ES-glados-medium.tar.bz2" -o "$MODELS_DIR/piper-es.tar.bz2"
tar -xjf "$MODELS_DIR/piper-es.tar.bz2" -C "$MODELS_DIR"
rm -f "$MODELS_DIR/piper-es.tar.bz2"
mv "$MODELS_DIR/vits-piper-es_ES-glados-medium" "$MODELS_DIR/piper-es"

echo "==> Modelos listos en $MODELS_DIR"
ls -lh "$MODELS_DIR"
