## SmartVision v1.0

AI-powered Android accessibility app for visually impaired users.

### Features
- 🔍 Object Detection (YOLOv5 — real-time, offline)
- 👤 Face Recognition (local embeddings, offline, no training needed)
- 🗺️ GPS Navigation (turn-by-turn voice directions)
- 📖 Text Detection / OCR (ML Kit, offline)
- 🌄 Scene Summarization (Gemini AI)
- 💰 Currency Detection (Gemini AI)
- 📷 Barcode Scanner (ML Kit + Open Food Facts, offline)
- 🎨 Color Identifier (Gemini AI)
- 🆘 SOS Emergency Alert
- 🌐 English / Hindi language toggle

### Requirements
- Android 8.0 (API 26) or higher
- Camera and microphone permissions
- Internet for Gemini AI modes (Scene Summary, Currency, Color)

### Installation
1. Download `SmartVision-v1.0.apk` below
2. On your phone: Settings → Security → Enable "Install unknown apps"
3. Open the downloaded APK and tap Install

### Setup
- Get a free Gemini API key at [aistudio.google.com](https://aistudio.google.com) and add it in the app's Settings (if you build from source)
- Add your Google Directions API key in `app/build.gradle` for GPS Navigation

Download Here :
https://github.com/Its-Endless/SmartVision/releases/latest
