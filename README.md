# VoiceReminderLocal (Phase 1 — v1.2.0-phase1)

> **GitHub Repository:** https://github.com/Ashmawy21/VoiceReminderLocal

A clean, modular, **100% local/on-device Android voice reminder app** built with **Kotlin + Jetpack Compose**, designed for **Egyptian Arabic, Modern Standard Arabic (MSA), English, and mixed code-switching** — with **zero runtime cloud APIs or external LLM calls**.

---

## Core Philosophy: 100% Local & Independent of Phone Speech Services
- **Zero cloud APIs at runtime:** Audio recording (`AudioRecord`), Whisper speech-to-text (`Sherpa-ONNX v2.0.3`), natural-language date/time parsing, Room storage, and `AlarmManager` scheduling all execute completely inside the app.
- **No Xiaomi / Google speech-pack dependency:** Uses a standalone **Whisper Large-v3 Turbo int8** engine (`encoder + decoder + tokens`) via Sherpa-ONNX with statically linked ONNX Runtime (`arm64-v8a`), so Arabic & English recognition works on any phone even when OEM offline language packs are missing.
- **Lightweight APK + One-Time Model Provisioning:** The ~989 MB quantized Whisper Large-v3 Turbo bundle is never hard-bundled in `assets/`. Instead, the built-in **Offline Model Manager** (`Settings → Offline Models`) downloads all 3 files once over Wi-Fi into internal storage (`filesDir/models/sherpa-whisper-turbo-int8/`) with resumable retries, storage checks (1.8 GB free headroom), and integrity verification.
- **Untimed Reminders Respected:** If you don't mention a time (e.g., *"فكرني أكلم أحمد"*), the app never invents a fake clock time — it saves the item as an **Untimed Quick Note** with an optional pinned ongoing notification and a 1-tap **Add Time** button.

---

## Architecture (Clean Architecture + MVVM + SOLID)

```
VoiceReminderLocal/
├── domain/                     # Pure Kotlin JVM module (ZERO Android dependencies)
│   ├── model/                  # Immutable Reminder, ParsedReminderDraft, RecurrenceRule, ReminderMode, ModelStatus, ModelFileSpec
│   ├── result/                 # Sealed AppResult<T> & ReminderError (no silent catches)
│   ├── repository/             # ReminderRepository & PreferencesRepository interfaces
│   ├── strategy/               # SpeechRecognitionStrategy & IntentParserStrategy (Strategy Pattern)
│   ├── adapter/                # AlarmSchedulerAdapter (Adapter Pattern)
│   ├── modelmanager/           # LocalModelManager interface
│   ├── parser/                 # RuleBasedSmartParserStrategy + ArabicNumberNormalizer + WhisperTranscriptCleaner + VoiceActivityTracker + Phase2SlmParserStub
│   └── usecase/                # Single-responsibility UseCases (Create, Update, Delete, Complete, Snooze, Parse, RescheduleAll, SyncOfflineModels, TogglePin)
│
└── app/                        # Android Application module (Kotlin + Jetpack Compose + Material 3)
    ├── libs/                   # Auto-fetched Sherpa-ONNX v2.0.3 static-link AAR (git-ignored)
    ├── data/
    │   ├── local/db/           # Room Database, ReminderDao, ReminderEntity, ReminderMapper
    │   ├── repository/         # ReminderRepositoryImpl & SharedPrefsPreferencesRepository (Repository Pattern)
    │   ├── modelmanager/       # LocalModelManagerImpl (3-file resumable bundle, redirect-safe download, token verification)
    │   └── stt/                # WhisperOnnxSpeechStrategy (AudioRecord + Sherpa-ONNX OfflineRecognizer), AndroidOnDeviceSpeechStrategy (optional), CompositeSpeechRecognitionStrategy
    ├── platform/
    │   ├── alarm/              # AndroidAlarmSchedulerAdapter (setExactAndAllowWhileIdle + graceful inexact fallback + NotificationChannels)
    │   ├── receiver/           # ReminderAlarmReceiver, ReminderActionReceiver (Done/Snooze/Unpin), SystemRescheduleReceiver (BOOT/TIME/TIMEZONE)
    │   └── permission/         # PermissionAndBatteryHelper (Android 12–15+ permissions & OEM battery exemption)
    ├── presentation/           # MVVM ViewModels (StateFlow) + Jetpack Compose screens (Home, VoiceCaptureSheet, Settings)
    └── di/                     # AppContainer (manual Dependency Inversion graph for easy Phase 2 strategy swapping)
```

---

## Phase 1 Implemented Features (`v1.1.0-phase1`)
- **Standalone Built-in Whisper Engine (`Sherpa-ONNX v2.0.3`):**
  - Captures audio directly via Android `AudioRecord` (16 kHz mono PCM) — zero dependency on Xiaomi/Google `SpeechRecognizer`
  - Auto-stop after 2s trailing silence, 8s no-speech timeout, and 28s safety cap (`VoiceActivityTracker`)
  - Language selector chips inside the capture sheet: **Auto (عربي / EN)** (restricted via `language_candidates = "ar,en"`), **عربي**, and **English**
  - Whisper artifact sanitizer (`WhisperTranscriptCleaner`) strips `[BLANK_AUDIO]`, `(music)`, and `<|...|>` tokens
- **Smart Arabic / Egyptian / English Local NLP Parser (`RuleBasedSmartParserStrategy`):**
  - Untimed notes (`UNTIMED_NOTE`) when no time is stated
  - Explicit clock times (`الساعة 5 بالليل`, `الساعة 9 الصبح`, `الساعة 6 ونص`, `الساعة 5 إلا ربع`, `17:30`, `at 8 pm`)
  - Relative durations (`بعد 10 دقايق`, `بعد ربع ساعة`, `بعد نص ساعة`, `بعد ساعتين`, `in 45 minutes`)
  - Day references (`النهاردة`, `بكرة`, `بعد بكرة`, `يوم الخميس الجاي`, `أول الأسبوع الجاي`, `tomorrow morning`)
  - Implicit periods (`الصبح`, `الظهر`, `العصر`, `المغرب`, `بالليل`)
  - Pre-alerts (`قبلها بـ 10 دقايق`, `قبلها بربع ساعة`, `قبلها بنص ساعة`, `قبلها بساعة`, + configurable default)
  - Recurrence (`كل ساعة`, `كل يوم`, `يوميا`, `كل أسبوع`, `كل جمعة`)
  - Past-time rollover detection & past-pre-alert skipping
- **Reliable Local Alarms & Notifications:**
  - `setExactAndAllowWhileIdle` with automatic fallback if `SCHEDULE_EXACT_ALARM` is denied
  - Automatic rescheduling on `BOOT_COMPLETED`, `TIME_SET`, and `TIMEZONE_CHANGED`
  - High-priority alarm channel with **Done**, **Snooze 10m**, and **Snooze 30m** actions
  - Ongoing pinned quick-notification channel for untimed notes
  - OEM Battery Optimization check & 1-tap exemption shortcut (MIUI/HyperOS, OneUI, stock Android)
- **Resumable 3-File Offline Model Manager:** One-time Wi-Fi download (~153 MB total: encoder, decoder, vocabulary) with free-space verification, redirect handling, live per-part progress, token verification, and legacy single-file cleanup.

---

## Phase 2 / v2 Roadmap (Planned)
- Plug in an on-device quantized SLM (MediaPipe LLM / Gemma / Llama.cpp) via `Phase2SlmParserStub` implementing `IntentParserStrategy`.
- Streaming partial transcription & optional Whisper Small model selector.
- Home screen widget & quick-tile voice capture.
- Encrypted local backup/export (JSON/SQLite).

---

## Offline Arabic / Egyptian Voice Model Setup
1. Open the app → tap **Open Model Setup** (or the **Offline Status Badge** / **Settings**).
2. Connect to Wi-Fi and tap **Download Once (~153 MB)** under **Offline Arabic / Egyptian Voice Model**.
3. The app checks available storage, downloads all 3 files of **Whisper Base Multilingual (int8)** (`base-encoder.int8.onnx`, `base-decoder.int8.onnx`, `base-tokens.txt`), verifies them locally, and switches immediately to 100% standalone mode.
4. On the capture sheet, choose **Auto (عربي / EN)**, **عربي**, or **English**, tap **Listen**, speak, and tap **Stop** (or pause for ~2 seconds) to transcribe locally.

---

## Build & Test Commands
```bash
# Run all pure-Kotlin domain & app unit tests
./gradlew test

# Build the installable debug APK (auto-downloads Sherpa-ONNX v2.0.3 AAR if missing)
./gradlew assembleDebug
```
Output APK path:
```
app/build/outputs/apk/debug/app-debug.apk
```
