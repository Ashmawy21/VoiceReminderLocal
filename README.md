# VoiceReminderLocal (Phase 1 — v1.0.0-phase1)

> **GitHub Repository:** https://github.com/Ashmawy21/VoiceReminderLocal

A clean, modular, **100% local/on-device Android voice reminder app** built with **Kotlin + Jetpack Compose**, designed for **Egyptian Arabic, Modern Standard Arabic (MSA), English, and mixed code-switching** — with **zero runtime cloud APIs or external LLM calls**.

---

## Core Philosophy: 100% Local Runtime
- **Zero cloud APIs at runtime:** Speech capture, natural-language date/time parsing, Room storage, and `AlarmManager` scheduling all execute locally on the phone.
- **Lightweight APK + One-Time Model Provisioning:** Multi-megabyte speech weights are never hard-bundled in `assets/`. Instead, the built-in **Offline Model Manager** (`Settings → Offline Models`) lets you download and verify the multilingual Whisper ONNX model once over Wi-Fi into internal storage (`filesDir/models/`), with an automatic **Android On-Device Offline SpeechRecognizer** fallback until downloaded.
- **Untimed Reminders Respected:** If you don't mention a time (e.g., *"فكرني أكلم أحمد"*), the app never invents a fake clock time — it saves the item as an **Untimed Quick Note** with an optional pinned ongoing notification and a 1-tap **Add Time** button.

---

## Architecture (Clean Architecture + MVVM + SOLID)

```
VoiceReminderLocal/
├── domain/                     # Pure Kotlin JVM module (ZERO Android dependencies)
│   ├── model/                  # Immutable Reminder, ParsedReminderDraft, RecurrenceRule, ReminderMode, ModelStatus
│   ├── result/                 # Sealed AppResult<T> & ReminderError (no silent catches)
│   ├── repository/             # ReminderRepository & PreferencesRepository interfaces
│   ├── strategy/               # SpeechRecognitionStrategy & IntentParserStrategy (Strategy Pattern)
│   ├── adapter/                # AlarmSchedulerAdapter (Adapter Pattern)
│   ├── modelmanager/           # LocalModelManager interface
│   ├── parser/                 # RuleBasedSmartParserStrategy + ArabicNumberNormalizer + Phase2SlmParserStub
│   └── usecase/                # Single-responsibility UseCases (Create, Update, Delete, Complete, Snooze, Parse, RescheduleAll, SyncOfflineModels, TogglePin)
│
└── app/                        # Android Application module (Kotlin + Jetpack Compose + Material 3)
    ├── data/
    │   ├── local/db/           # Room Database, ReminderDao, ReminderEntity, ReminderMapper
    │   ├── repository/         # ReminderRepositoryImpl & SharedPrefsPreferencesRepository (Repository Pattern)
    │   ├── modelmanager/       # LocalModelManagerImpl (storage check, progress, SHA-256/integrity verify, cleanup)
    │   └── stt/                # WhisperOnnxSpeechStrategy, AndroidOnDeviceSpeechStrategy, CompositeSpeechRecognitionStrategy
    ├── platform/
    │   ├── alarm/              # AndroidAlarmSchedulerAdapter (setExactAndAllowWhileIdle + graceful inexact fallback + NotificationChannels)
    │   ├── receiver/           # ReminderAlarmReceiver, ReminderActionReceiver (Done/Snooze/Unpin), SystemRescheduleReceiver (BOOT/TIME/TIMEZONE)
    │   └── permission/         # PermissionAndBatteryHelper (Android 12–15+ permissions & OEM battery exemption)
    ├── presentation/           # MVVM ViewModels (StateFlow) + Jetpack Compose screens (Home, VoiceCaptureSheet, Settings)
    └── di/                     # AppContainer (manual Dependency Inversion graph for easy Phase 2 strategy swapping)
```

---

## Phase 1 Implemented Features (`v1.0.0-phase1`)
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
- **Offline Model Manager:** One-time download with free-space verification, live progress, integrity checks, and atomic cleanup.

---

## Phase 2 / v2 Roadmap (Planned)
- Plug in an on-device quantized SLM (MediaPipe LLM / Gemma / Llama.cpp) via `Phase2SlmParserStub` implementing `IntentParserStrategy`.
- Full end-to-end Whisper/Sherpa-ONNX local acoustic decoder + voice activity detection (VAD).
- Home screen widget & quick-tile voice capture.
- Encrypted local backup/export (JSON/SQLite).

---

## Offline Arabic / Egyptian Voice Model Setup
1. Open the app → tap the **Offline Status Badge** or go to **Settings**.
2. Connect to Wi-Fi and tap **Download Once** under **Offline Arabic / Egyptian Voice Model**.
3. The app checks available storage, downloads the quantized Whisper multilingual ONNX model into internal app storage, verifies it, and switches automatically to local mode.
4. Until downloaded, the app works immediately using Android's built-in on-device offline `SpeechRecognizer` (`EXTRA_PREFER_OFFLINE`).

---

## Build & Test Commands
```bash
# Run all pure-Kotlin domain & app unit tests
./gradlew test

# Build the installable debug APK
./gradlew assembleDebug
```
Output APK path:
```
app/build/outputs/apk/debug/app-debug.apk
```
