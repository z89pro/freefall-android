# Freefall for Android

Android companion and standalone client for [Freefall](../../README.md) (`platform: "android"`), speaking the shared [Freefall client-brain protocol v1](../../protocol/freefall-protocol.v1.json) over WebSocket (`ws://` for loopback/LAN user brains, `wss://` for remote brains), **or** running standalone with your own API key or a local loopback model.

## App Tabs

| Tab | What it does | Network needed? |
|---|---|---|
| **Agent** | Live status hero card, quick-command chips (`Scroll down`, `Go back`, `Go home`, `Read screen`, `Search settings`), mode selector (`Dry-run` / `Background` / `Drive` / `Guide`), collapsible permissions checklist, activity feed, push-to-talk & text composer, **Offline Demo**, and Emergency **Stop**. | Optional |
| **API Key** | Dedicated setup tab for **Direct API Key** (no PC), **Offline Local Model (Low RAM)**, **Host Brain (WebSocket)**, and **Try Offline Demo**. | Only when testing/calling a cloud API |
| **Creator** | 6 offline tools: **Hook** scorer, **Caption** linter (with 125-char truncation preview), **Humanize** (slop/artifact stripper), **Beats** timer (165 WPM), **Swipe** outlier ranker, and 100-pt **Audit** profile rubric. | **100% offline** |
| **Styles** | Searchable catalog of **116 visual styles** (100 Lemo-Opuscar film styles + 16 animation styles) with suite/category filters, topic prompt builder, Copy Prompt, and Send to Agent. | **100% offline** (video rendering runs on host brain) |

## Standalone Modes (No PC Required)

### 1. Direct API Key Mode
Open the **API Key** tab, choose **Direct API Key**, pick a platform, paste your key, and tap **Save & Test Key**:

| Provider | Default Model | Default Endpoint | Key Header |
|---|---|---|---|
| **Google Gemini** | `gemini-2.5-flash` | `https://generativelanguage.googleapis.com/v1beta` | `x-goog-api-key` |
| **OpenAI** | `gpt-4.1-mini` | `https://api.openai.com/v1` | `Authorization: Bearer` |
| **Anthropic Claude** | `claude-sonnet-4-20250514` | `https://api.anthropic.com/v1` | `x-api-key` |
| **OpenRouter** | `google/gemini-2.5-flash` | `https://openrouter.ai/api/v1` | `Authorization: Bearer` |
| **Custom OpenAI-compatible** | configurable | user HTTPS `/v1` URL | `Authorization: Bearer` |

API keys are encrypted on-device with **AES/GCM via Android Keystore** (`AndroidKeystoreApiKeyStore`), never logged, never bundled in the APK, and sent only to the selected provider's HTTPS endpoint after consent.

### 2. Offline Local Model (Low RAM, No API Key)
Select **Offline Local Model** in the **API Key** tab to connect to a local loopback server on the phone (no API key required):
- **Ollama** (`http://127.0.0.1:11434/v1`)
- **llama.cpp / PocketPal** (`http://127.0.0.1:8080/v1`)

RAM-tiered presets help pick a model that fits your device:
- **4 GB RAM (Ultra-Low):** `gemma3:1b` (~720 MB Q4)
- **6 GB RAM (Multilingual / Hinglish):** `qwen3:1.7b` (~1.1 GB Q4)
- **6 GB RAM (Fastest):** `smollm2:1.7b` (~1.1 GB Q4)
- **6–8 GB RAM (Vision + Agent):** `gemma4:e2b` (~2.6–3.0 GB)
- **8–12 GB RAM (Stronger):** `llama3.2:3b` (~2.2 GB) / `phi4-mini` (~2.7 GB)

Enable **Low-RAM Mode (AX text only)** to skip JPEG screenshot payloads and send compact Accessibility-tree text only. Model weights are **not** bundled inside the APK so it stays lightweight and fast.

### 3. Instant Offline Commands (0 MB Extra RAM)
Built-in `InstantCommandParser` handles everyday actions offline in `<5 ms` with **0 MB extra RAM** and no LLM required (English + Hinglish):
- `scroll down` / `scroll up`
- `go back` / `back` / `peeche jao`
- `go home` / `home`
- `recent apps` / `app switch`
- `tap #N` / `click #N`
- `type <text>`
- `read screen`

## Safety Modes

The client starts in **`dry-run`** mode by default:

| Mode | Behavior |
|---|---|
| **Dry-run** *(default)* | Plans and shows proposed actions without touching UI or injecting input. |
| **Background** | Acts only through `AccessibilityNodeInfo.performAction` (`click`, `set_text`, `focus`, `scroll`, `back`, `home`) inside the active/target app. No synthetic touch gestures. |
| **Drive** | Uses `AccessibilityService.dispatchGesture` for tap/swipe/gesture actions. Requires explicit user consent and an enabled Accessibility Service. |
| **Guide** | Explains and highlights only. The client refuses every acting command locally, even if the brain sends one. |

## Architecture

```text
clients/android/app/src/main/java/dev/freefall/android/
├── FreefallApplication.kt         # Application entry point & notification channels
├── MainActivity.kt                # Single-activity host wiring permissions, services, Keystore, CreatorStudio, UI
├── protocol/                      # Protocol v1 JSON envelopes, 13-byte >BdI media header, OwnerProof HMAC-SHA256
├── core/                          # AgentSettings, CommandGuard, AxPrivacyFilter, FrameChangeGate, InstantCommandParser
├── direct/                        # ConnectionMode, DirectProvider, AndroidKeystoreApiKeyStore, DirectProviderClient
├── creator/                       # Offline HookScorer, BeatTimer, CaptionLinter, TextHumanizer, SwipeRanker, ProfileRubric, StyleCatalog
├── session/                       # FreefallSessionClient (WebSocket + Direct API + local loopback + offline demo)
├── capture/                       # ScreenCaptureService + MediaProjectionCaptureBackend
├── accessibility/                 # FreefallAccessibilityService + AccessibilityBridge
├── voice/                         # VoiceInputManager + SpokenReplyManager (off by default)
├── overlay/                       # Optional floating companion pill + Stop button
└── ui/                            # Material 3 Compose UI (Agent, API Key, Creator, Styles + SettingsSheet + dialogs)
```

## Privacy & Safety Guarantees

- **Consent before the first frame/request**: Displays `ConsentDisclosureDialog` naming the connected brain host or direct provider endpoint before sending any screen frame or prompt.
- **Fail-closed confirmations**: `confirm.request` prompts auto-deny on dismiss, timeout, or when no interactive UI is active (`setInteractiveUi(false)`).
- **No password reading**: Both `FreefallAccessibilityService` and `AxPrivacyFilter` skip password/sensitive input nodes **and all of their descendants**.
- **Single-use MediaProjection (Android 14+)**: Registers `MediaProjection.Callback`, stops immediately if revoked, and releases resources cleanly.
- **Emergency Stop**: Prominent Stop button in the app bar, persistent capture notification, and optional floating overlay immediately cancels commands, stops speech/listening, and ends capture.
- **Encrypted on-device keys**: API keys live only in `AndroidKeystoreApiKeyStore` (AES/GCM) — never hardcoded, never logged, never exposed in error messages or consent summaries.

## Connecting to a Host Brain via ADB

When running the Freefall brain on your development computer (`ws://127.0.0.1:8765/v1/session`), forward the port over USB:

```bash
# On your computer, start a brain (example: scripted fake demo brain, no API key needed)
python3 scripts/fake_brain.py

# Forward device localhost:8765 -> computer localhost:8765
adb reverse tcp:8765 tcp:8765

# Verify active reverse rules
adb reverse --list
```

In the Android app:
1. Open the **API Key** tab → select **Host Brain**.
2. Confirm the URL is `ws://127.0.0.1:8765/v1/session` (or `ws://10.0.2.2:8765/v1/session` on an Android Emulator without `adb reverse`).
3. Tap **Save & Connect**.
4. Accept the consent disclosure when prompted before the first screen frame is sent.

## Building, Installing & Testing

Requires Java 21, Gradle 8.8+, and Android SDK Platform 35 (`ANDROID_HOME=/opt/android-sdk`).

```bash
cd clients/android

# Run JVM unit tests (protocol, safety, privacy, Creator Studio, Direct API, InstantCommandParser, session client)
ANDROID_HOME=/opt/android-sdk JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 gradle --no-daemon :app:testDebugUnitTest

# Build debug APK
ANDROID_HOME=/opt/android-sdk JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 gradle --no-daemon :app:assembleDebug

# Install onto a connected device or emulator
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

### Offline Demo Walkthrough (No PC or API Key Needed)
1. Launch **Freefall** on your phone/emulator.
2. On the **Agent** tab, tap **Offline Demo** (or open the **API Key** tab → **Try Offline Demo**).
3. Tap quick-command chips (`Scroll down`, `Go back`, `Read screen`) or type a prompt in the composer to see instant dry-run plans and 0-RAM command parsing.
4. Switch to the **Creator** tab to score a hook, preview the 125-char caption cutoff, humanize slop text, time script beats, rank swipe outliers, or run the 100-pt profile rubric — all 100% offline.
5. Switch to the **Styles** tab to search/filter all 116 styles, enter a topic, preview the generated prompt, and tap **Send to Agent**.
