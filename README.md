# MASTER AI • JARVIS Voice Assistant (Raihan Official 7 Edition)

![MASTER AI Banner](docs/images/master_ai_banner.jpg)

An open-source Android voice assistant built with Kotlin, Gemini Live, on-device Vosk wake-word detection, pure Android Accessibility full app control (Instagram, Telegram, WhatsApp, YouTube, Browser & all apps), ElevenLabs Custom Voice, Voice-Controlled Self Voice Switching, Flowing RGB Screen Edge Lighting, Proactive Smart Companion, Smart Notification Reader, and Smart Voice Calling.

<p align="center">
  <img src="docs/images/master_ai_character.jpg" alt="MASTER AI Character" width="260" />
  <img src="docs/images/master_ai_icon.png" alt="MASTER AI App Icon" width="180" />
</p>

## Download APK

- **MASTER AI Latest APK (v2.0.0):** [Download Jarvis-Character-Debug.apk (MASTER AI)](https://github.com/raihanpervej4/MASTER-AI/releases/latest/download/Jarvis-Character-Debug.apk)
- **MASTER AI Releases:** [raihanpervej4/MASTER-AI Releases](https://github.com/raihanpervej4/MASTER-AI/releases)
- **Jarvis-Character-Assistant Latest APK:** [Download Jarvis-Character-Debug.apk (v2.0.0)](https://github.com/raihanpervej4/Jarvis-Character-Assistant/releases/latest/download/Jarvis-Character-Debug.apk)
- **All Jarvis Releases:** [raihanpervej4/Jarvis-Character-Assistant Releases](https://github.com/raihanpervej4/Jarvis-Character-Assistant/releases)

### All JARVIS APK Builds on GitHub

| Release | Included Features | Download |
| --- | --- | --- |
| **v2.0.0 (Latest)** | **Live Camera Vision (Front/Back Camera Real-Time See & Talk)** + **Time-Based License Gate (1-Min Free Trial, Single-Use `Z......X` 10-Min Keys, Lifetime `RAIHANOFFICIAL7`, Get License Link)** + **Extra-Intense Emotional Angry Mode** + **Girlfriend Mode & Self-Talk** + **Chat Video/Photo Upload** + **Self-Singing** + **Permanent Total Memory** | [APK](https://github.com/raihanpervej4/MASTER-AI/releases/latest/download/Jarvis-Character-Debug.apk) |
| **v1.9.6** | **One-Tap Pure Angry Male Mode & Deep Girlfriend Mode (Zero ElevenLabs Needed, Instant Persona Voice Sync, Zero Butler Override)** + **Auto-Greeting on Start** + **Spontaneous Continuous Talking Like a Real Person** + **Chat Video/Photo Upload** + **Self-Singing** + **Permanent Total Memory** + **Zero Robotic Proactive Voice** | [APK](https://github.com/raihanpervej4/Jarvis-Character-Assistant/releases/download/part-8/Jarvis-Character-Debug.apk) |
| **Part 8 (v1.8.9)** | Universal Accessibility Typing & Full Instagram/Telegram/App Control (Zero API), ElevenLabs Custom Voice, Voice-Controlled Self Voice Switch, RGB Screen Edge Light, Talkative Companion, Voice Lock/Unlock & Auto-Dial Fix | [APK](https://github.com/raihanpervej4/Jarvis-Character-Assistant/releases/download/part-8/Jarvis-Character-Debug.apk) |
| **Build #10** | Smart Voice Calling + Notification Reader + Proactive Smart Companion + Battery Alerts + Instagram Voice + WhatsApp Automation + Raihan Official 7 | [APK](https://github.com/raihanpervej4/Jarvis-Character-Assistant/releases/download/build-10/Jarvis-Character-Debug.apk) |
| **Build #9** | Smart Notification Reader + Proactive Smart Companion + Battery Alerts + Instagram Voice + WhatsApp Automation + Raihan Official 7 | [APK](https://github.com/raihanpervej4/Jarvis-Character-Assistant/releases/download/build-9/Jarvis-Character-Debug.apk) |
| **Build #8** | Proactive Smart Companion + Battery Alerts + Instagram Voice + WhatsApp Automation (1st compiled build) | [APK](https://github.com/raihanpervej4/Jarvis-Character-Assistant/releases/download/build-8/Jarvis-Character-Debug.apk) |
| **Build #5** | Raihan Official 7 rebranding + Social Media Voice Commands (Telegram, YouTube, Instagram) | [APK](https://github.com/raihanpervej4/Jarvis-Character-Assistant/releases/download/build-5/Jarvis-Character-Debug.apk) |
| **Build #3** | Reference UI + Animated Character Mesh + AudioTrack Lip-Sync | [APK](https://github.com/raihanpervej4/Jarvis-Character-Assistant/releases/download/build-3/Jarvis-Character-Debug.apk) |
| **Local Dec 3** | Earlier local Lip-Sync & Avatar Debug APK build | [APK](https://github.com/raihanpervej4/Jarvis-Character-Assistant/releases/download/local-dec03-lipsync/Jarvis-Local-Dec03-Debug.apk) |

*(Note: GitHub blocks individual Git commits larger than 100 MB, so all ~102 MB `.apk` builds are hosted cleanly under GitHub Releases above.)*

## Project status

- Android application module: `app`
- Application ID: `com.jarvis.assistant`
- Minimum Android version: Android 8.0 (API 26)
- Compile and target SDK: 34
- Java/Kotlin target: 17
- Current app version: 1.9.6 (version code 152)

## Getting started

1. Open the project root in Android Studio and allow Gradle to sync.
2. Set the Android SDK path in your local `local.properties` file. The file is machine-specific and is ignored by Git.
3. Launch the app on an Android 8.0+ device or emulator.
4. Add a Gemini API key in the app's Settings and grant the requested runtime permissions.

The Gradle wrapper is included in this project. Use `gradlew.bat` on Windows or `./gradlew` on macOS/Linux.

## Build commands

```powershell
# Windows: compile and package a debug APK
.\gradlew.bat :app:assembleDebug

# Windows: compile and package a release APK
.\gradlew.bat :app:assembleRelease
```

```bash
# macOS/Linux
./gradlew :app:assembleDebug
./gradlew :app:assembleRelease
```

Build outputs are written under `app/build/outputs/` and are generated files, not source files. Release builds enable R8 and resource shrinking. `assembleRelease` intentionally refuses to package unless a dedicated keystore, its SHA-256 certificate pin, and publisher metadata are configured. Never commit keystores or passwords.

Create and protect a release key outside this repository, then supply these values only in the local shell or Gradle user properties:

```powershell
$env:JARVIS_RELEASE_STORE_FILE = 'C:\secure\jarvis-release.jks'
$env:JARVIS_RELEASE_STORE_PASSWORD = '<local secret>'
$env:JARVIS_RELEASE_KEY_ALIAS = 'jarvis-release'
$env:JARVIS_RELEASE_KEY_PASSWORD = '<local secret>'
$env:JARVIS_RELEASE_CERT_SHA256 = '<64 hex characters from keytool -list -v>'
$env:JARVIS_DEVELOPER_NAME = 'Raihan Official 7'
$env:JARVIS_COPYRIGHT_OWNER = 'Raihan Official 7'
.\gradlew.bat :app:assembleRelease
```

The certificate fingerprint must be calculated from the same key used to sign the APK. This project currently has no deployed verification backend or agreed verification API protocol. Local signer pinning and APK signatures do not provide server-side authentication, Play Integrity attestation, or rate limiting; the app identity screen reports remote verification as unavailable until that service is implemented and deployed.

## Repository layout

```text
.
├── app/                         Android application module
│   └── src/main/
│       ├── java/com/jarvis/assistant/
│       │   ├── audio/           Audio capture, playback, and voice handling
│       │   ├── automation/      Accessibility, actions, and app integrations
│       │   ├── background/      Conversation foreground service
│       │   ├── data/            Preferences, persistence, and data models
│       │   ├── network/         Gemini Live transport
│       │   ├── ui/              Activities, fragments, and adapters
│       │   ├── util/            Shared app utilities
│       │   └── vision/          Screen capture and visual task execution
│       ├── assets/              Bundled web UI and offline voice models
│       └── res/                 Android layouts, drawables, values, and config
├── docs/
│   ├── architecture/            Design notes and research
│   └── diagnostics/             User-provided issue recordings and index
├── gradle/                      Gradle wrapper configuration
├── build.gradle.kts             Root Gradle plugin declarations
├── settings.gradle.kts          Project and repository configuration
└── gradle.properties             Gradle runtime settings
```

## Documentation

- [Documentation index](docs/README.md)
- [Voice architecture research](docs/architecture/voice-architecture-research.md)
- [Voice issue recordings](docs/diagnostics/voice-videos/README.md)

## Configuration and privacy

- Keep API keys, SDK paths, signing keys, and local machine settings out of source control.
- `local.properties` is local-only; start from `local.properties.example` when setting up a new machine.
- Screen sharing and accessibility automation require explicit Android user consent and permissions.
- Bundled Vosk model assets are runtime dependencies; do not remove or rename their directories without updating the model-loading code.
