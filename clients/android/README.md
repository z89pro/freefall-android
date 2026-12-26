# Freefall for Android

Android companion and standalone **voice-first** client for [Freefall](https://github.com/walidboulanouar/freefall) (`platform: "android"`), speaking the shared [Freefall client-brain protocol v1](../../protocol/freefall-protocol.v1.json) over WebSocket **or** running standalone with your own API key, a named custom OpenAI-compatible provider, or an ultra-small local offline model.

## App Tabs

| Tab | What it does | Network needed? |
|---|---|---|
| **Agent** | Voice-first hub with **2-stage pipeline pill**, big **Tap to Speak** hero button (with optional **Hands-Free Loop**), quick-command chips, status hero card, mode selector (`Dry-run` / `Background` / `Drive` / `Guide`), collapsible permissions checklist, **Offline Demo**, and Emergency **Stop**. | Optional |
| **Setup** | 3 clean sub-tabs: **Cloud API** (built-in platforms, **Named Custom Providers**, **Auto-Fetch & Ping Model Dropdown**, Host Brain), **Offline & HF** (**Hugging Face link downloader**, curated **< 500 MB** tiny task models, local Ollama/llama.cpp loopback), and **Voice STT** (Android offline vs local Whisper/Sherpa-ONNX). | Only when calling/fetching online APIs or HF |

## 2-Stage Voice-to-Action Architecture

```text
Stage 1: Speech Recognition (Voice STT)
  • Android On-Device SpeechRecognizer (0 MB extra, EXTRA_PREFER_OFFLINE, optional Hands-Free Loop)
  • Local Whisper / Sherpa-ONNX Server (127.0.0.1:8178/v1/audio/transcriptions — loopback-only)
        ↓
Stage 2: Fast Planning & Safety Gate
  • Built-in InstantCommandParser (0 MB extra RAM, <5 ms, English + Hinglish)
  • Tiny Local Model (<500 MB via Ollama / llama.cpp / PocketPal) OR Cloud API / Custom Provider / Host Brain
  • CommandGuard + AxPrivacyFilter (never reads password fields or descendants)
```

> **Note on PixelBoard / Gboard Rambler:** PixelBoard / Gboard Rambler relies on Google's proprietary Gboard binary and cannot be legally embedded inside an open-source MIT app. **Android Offline SpeechRecognizer**, **Sherpa-ONNX**, and **whisper.cpp** are the open-source on-device equivalents supported here.

## Auto Model Fetch, Ping/Health Dropdown & Custom Providers

In **Setup → Cloud API** (and **Offline & HF** for local runtimes):
- **Auto-Fetch & Ping**: Saving or pasting a key (or opening a configured provider) fetches available models automatically from `/models` (Gemini `generateContent` filter, OpenAI/OpenRouter/Custom `/models`, Anthropic `/models`, Ollama `/api/tags` fallback), pings the top candidates concurrently, and **auto-selects the fastest `ACTIVE` latest model**.
- **Dropdown on every platform**: Every row shows a status dot (**ACTIVE** green / **INACTIVE** red / **UNCHECKED** grey), `ping ms`, `Fastest` / `Latest` pill, optional redacted error note, and a one-tap **Ping** icon button. A collapsed **Type model ID** toggle remains available as a fallback.
- **Named Custom Providers**: Tap **+ Add Custom** to save multiple named OpenAI-compatible endpoints (e.g., **Groq**, **DeepSeek**, **Together AI**, or self-hosted `/v1`). Each profile gets its own encrypted Android Keystore key slot (`custom:<id>`), its own Fetch & Ping model dropdown, and shows its **Name · Model** on the `Agent` tab pipeline pill.

| Built-in Provider | Default Model | Default Endpoint | Key Header |
|---|---|---|---|
| **Google Gemini** | `gemini-2.5-flash` | `https://generativelanguage.googleapis.com/v1beta` | `x-goog-api-key` |
| **OpenAI** | `gpt-4.1-mini` | `https://api.openai.com/v1` | `Authorization: Bearer` |
| **Anthropic Claude** | `claude-sonnet-4-20250514` | `https://api.anthropic.com/v1` | `x-api-key` |
| **OpenRouter** | `google/gemini-2.5-flash` | `https://openrouter.ai/api/v1` | `Authorization: Bearer` |

## Curated Tiny Offline Task Models (< 500 MB)

| Model | Size | Median Latency | Best For |
|---|---|---|---|
| **LFM2 350M Tool** | 229 MB | ~301 ms | Fastest text-to-tool execution |
| **Udgam 384M Chat** | 237 MB | — | Compact app actions / JSON / shell |
| **FunctionGemma 270M** *(gated)* | 253 MB | ~371 ms | Google tool-calling specialist (requires HF token) |
| **Gemma 3 270M** | 292 MB | — | Ultra-light general assistant |
| **Qwen2.5-0.5B Instruct** | 398 MB | — | Universal GGUF baseline |
| **Qwen3 0.6B** | 440 MB | ~490 ms | Hindi / Hinglish / 100+ languages |
| *Gemma 4 E2B (optional)* | *2.58 GB* | *—* | *6–8 GB+ RAM vision/audio only* |

Model weights are **never bundled inside the APK** so it stays compact and fast. Use **Setup → Offline & HF** to download files into app storage (`filesDir/models/`) and copy the path for Termux `llama-server` or PocketPal AI.

### Hugging Face Downloader Security Rules
- Only `https://` URLs targeting `huggingface.co`, `hf.co`, and official HF CDN redirect hosts are allowed (`http://` and arbitrary hosts are rejected).
- Filenames are sanitized against path traversal.
- Optional HF tokens (stored in Android Keystore under `hf:token`) are sent only in `Authorization: Bearer` headers and redacted from all error messages.
- Downloads stream to `.part` files with HTTP `Range` resume, free-space check, and cooperative cancellation.

## Instant Offline Commands (0 MB Extra RAM)

Built-in `InstantCommandParser` executes everyday commands offline in `<5 ms` with zero LLM weights (English + Hinglish): `scroll down`, `scroll up`, `go back` / `peeche jao`, `go home`, `recent apps`, `tap #N`, `type <text>`, and `read screen`.

## Safety Modes & Privacy Guarantees

- Starts in **`dry-run`** mode by default (`Dry-run`, `Background`, `Drive` with explicit consent, `Guide`).
- **Consent before the first frame/request** via `ConsentDisclosureDialog` naming the exact host/provider.
- **Fail-closed confirmations** via `ConfirmRequestDialog` (auto-deny on dismiss, timeout, or headless `setInteractiveUi(false)`).
- **No password reading**: `FreefallAccessibilityService` and `AxPrivacyFilter` skip password/sensitive nodes and all descendants.
- **Android Keystore encryption**: API keys and optional HF tokens use 256-bit AES/GCM and are never hardcoded, logged, or echoed in errors.
- **Loopback-only local STT**: `Local Whisper / Sherpa-ONNX` refuses non-loopback endpoints so audio never leaves the phone.
- **Emergency Stop**: Main screen, persistent notification, and optional floating pill immediately cancel commands, stop the mic loop/TTS, and end capture.

## Building, Installing & Testing

Requires Java 21, Gradle 8.8+, and Android SDK Platform 35 (`ANDROID_HOME=/opt/android-sdk`).

```bash
cd clients/android

# Run JVM unit tests
ANDROID_HOME=/opt/android-sdk JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 gradle --no-daemon :app:testDebugUnitTest

# Build debug APK
ANDROID_HOME=/opt/android-sdk JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 gradle --no-daemon :app:assembleDebug

# Install onto a connected device or emulator
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

### Connecting to a Host Brain via USB
```bash
python3 scripts/fake_brain.py
adb reverse tcp:8765 tcp:8765
```
Open **Setup → Cloud API → Host Brain**, verify `ws://127.0.0.1:8765/v1/session` (or `ws://10.0.2.2:8765/v1/session` on an emulator), and tap **Save & Connect Host Brain**.

## Credits & License

This Android client builds on the original upstream **[Freefall](https://github.com/walidboulanouar/freefall)** repository by **walidboulanouar** — including Freefall's protocol v1 specification, brain architecture, and safety model — released under the **MIT License**.

- Upstream repository: https://github.com/walidboulanouar/freefall
- License: **MIT License** (see the repository root `LICENSE` file)
