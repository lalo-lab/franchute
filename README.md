# Franchute

Profesor de francés con IA que funciona **sin internet** en Android (Gemma 4 con llama.cpp, Whisper/Parakeet, Supertonic, wav2vec2 de fonemas).

## Instalar
1. En el celular abre **https://github.com/lalo-lab/franchute/releases/latest** y toca **franchute.apk**.
2. Ábrelo y permite «instalar apps de esta fuente» si Android lo pide.
3. Al abrir la app por primera vez baja los modelos (~4 GB, mejor con Wi-Fi). Después funciona sin internet.

Las versiones nuevas aparecen solas al abrir la app («Versión nueva → Actualizar»).

## Compilar
`.\build.ps1` (Windows, JDK 21, Android SDK/NDK). Publicar: `.\publicar.ps1 "qué cambió"`.
