# OpenPhoneUse Hardened

A reduced, experimental Android 12+ fork of [OpenPhoneUse](https://github.com/joungminsung/OpenPhoneUse). It supports live voice and optional screen sharing, single requests, autonomous in-app navigation and recurring background workflows. Rust owns approvals, request construction, workflows, automation decisions and searchable history. Kotlin provides native Android views, services, Keystore and HTTPS. See [architecture and research](ARCHITECTURE.md). Git history retains the original implementation, and this edition keeps the MIT license and launcher artwork.

## Talk to OpenAI and share a screen

1. On **Run**, choose **Voice only** or **Voice + screen**. Review what will be shared and enter your own OpenAI API key. This uses metered API access. A ChatGPT subscription alone does not supply a key or guarantee model access.
2. Allow the microphone and notifications. For screen sharing, approve the Android capture dialog each time. Prefer sharing a single app when offered. Hide private information and notifications before sharing. No accessibility service or camera permission is needed.
3. Once the status says **Live**, ask a question out loud. GPT-Live 1.2 speaks back using an AI-generated voice and can delegate complex questions to GPT-6.3 Astra. Shared images may be sampled for delegation. Ask about the currently visible content and verify important details. Live mode has no tap or device-control tools.
4. To end both microphone and screen sharing, use **Stop** in the app or the foreground notification. Turning the display off, stopping Android screen sharing, or reaching five minutes also ends the call. A call can continue while another app is open. Start a new call to change the sharing scope.

Use headphones to reduce echo. Screen sharing requires a compatible H.264 encoder. If unavailable, start a new voice-only call. A network that blocks WebRTC may prevent connection even when text requests work.

## Use GPT-6.3 Astra for text

Choose **Review · gpt-6.3-astra** after entering a prompt and selecting any text task mode. Review the endpoint and cost implications before approving. Astra uses the Responses API. Existing schedules keep their approved model. Scheduling Astra replaces any existing OpenAI schedule, and blocking OpenAI also covers Astra and live calls.

## Browse live history

Open **History** during a request to see the prompt and its status. Tap an entry for the complete prompt, response and, for a phone task, the tap outcome. Entries update on dispatch, completion, failure or cancellation. During a live session, the call detail updates with separate speech transcripts for you and the assistant. The app does not record audio or video files. Transcripts can be incomplete or inaccurate. The search field filters as you type, including text beyond the preview. Press the keyboard Search key to remember a query. Tap a saved query to reuse it.

The newest 50 calls (up to 2 MiB of prompt and response text) and 10 submitted searches stay in the app process by default. **Save history encrypted on this device** includes current and future entries. Turning it off deletes the saved copy and keeps the in-memory list. **Clear calls and searches** removes both copies. Clearing history leaves scheduled jobs and their independent latest results intact. Blocking or deleting a routine leaves existing history intact. Use **Tasks → Stop all runs, delete schedules and clear** to remove both.

History may contain sensitive text, prior step outputs and approved app labels. Credentials from the key field, HTTP headers and raw error bodies are excluded. Secrets pasted into a prompt or returned in a response can still appear. History is local and is never automatically attached to new requests.

## Choose a mode

**Ask once** sends the reviewed draft to OpenAI or Gemini. Each approval permits one request. The key stays in memory for that request.

**Autonomous phone task** runs while you use another app.

1. Enable the optional accessibility service and assign the accessibility button in Android Settings. Open a non-sensitive app and press the shortcut to capture its package and clickable labels locally.
2. Enter your goal. Select Autonomous phone task and list the exact control labels the model may tap, one per line. Include labels on later screens. For example, on a tutorial you could allow Next and Finish. Only allow actions that would be safe anywhere in that app.
3. Review the package, labels, model, destination and request budget. Enter the provider key and start. The assistant moves to the background. At each step the model gets the goal, previously tapped labels and matching unique options. It can return a numeric selection or stop. No key is saved for this mode.
4. Use the shortcut again or reopen the assistant to stop. The run ends after eight requests or taps, three minutes, a repeated control list, a changed screen during inference, an unexpected package, or a locked display at a step check. Android system packages beginning with com.android. are excluded. Some vendor apps use other package names. Disable accessibility when finished.

A manual tap is also available under Phone controls. Confirm the unique label, return to the same screen and press the shortcut within 60 seconds of capture. Adding all captured labels to the draft is optional and will send them if that draft is approved.

**Background hourly or daily** schedules a model workflow with Android JobScheduler. Enter one to eight prompts separated by a line containing only three hyphens. Each later prompt receives the previous response as untrusted text. Here is a two-step example.

```text
Suggest a five-minute vocabulary exercise.
---
Turn the exercise into three quiz questions.
```

Review the recurring cost and cadence before approving. One routine per provider can run, including while the screen is off, after the activity closes and after reboot once unlocked. Android can delay runs. A new routine replaces the old one for that provider. Background jobs have no phone controls or live screen input. They reuse the approved draft each run. Check Tasks for status and the latest result. Deleting a routine cancels it and removes its local data. A provider block also deletes its routine. Activity logs and provider locks are process-local. The log holds up to 20 decisions and outcomes. Cancellation cannot recall data already transmitted.

For recurring jobs, the API key, draft and latest result are encrypted with AES-GCM using an Android Keystore key. The schedule, provider and status are local metadata. Avoid granting any automation access to financial, password, security, purchase, permission or messaging screens. A label can be misleading, and other apps may generate their own network traffic in response to taps. The keyboard, OS, provider retention policies and target apps are outside this app’s network controls.

No remote control, custom URLs, external connectors, general file access, self-update or analytics SDKs are included. Live provider access and billing depend on your account.

## Build and check

Use a clean Linux x86-64 checkout with rustup, a host C compiler, binutils, JDK 21, Python 3.11+, curl, zip, unzip, sha256sum and ShellCheck. The Rust release is pinned in rust-toolchain.toml. The build downloads checked Kotlin, Android SDK, NDK and WebRTC artifacts. The first Cargo build fetches the locked crates.

```sh
shellcheck ci/*.sh
python3 ci/scan.py
python3 ci/dependencies.py
bash ci/kotlin.sh
bash ci/webrtc.sh
bash ci/test.sh
rustup target add aarch64-linux-android armv7-linux-androideabi i686-linux-android x86_64-linux-android
bash ci/sdk.sh
bash ci/ndk.sh
export ANDROID_NDK_HOME="$PWD/build/android-ndk-r28c"
bash ci/build.sh
python3 ci/scan.py build/unsigned.apk build/test.apk
```

Run `cargo test --locked` for the Rust tests alone. The full host suite includes formatting, Clippy and a Kotlin/JNI request and response test. No provider credentials are needed.

The build produces an aligned unsigned APK and a short-lived test-signed APK. Never distribute the test key or use it for updates. Sign the unsigned APK separately with an offline key you control. No release key is used in Actions. The package stays com.phoneuse.hardened. Existing v1 job IDs, preferences, encrypted routine format and Keystore alias are preserved.

GitHub Actions runs on pushes, pull requests, manual dispatch and weekly. It runs CodeQL for Rust, Kotlin and Actions, checks dependencies, tests the core and bridge, verifies Rust and WebRTC libraries across four ABIs and scans DEX, compares unsigned builds, and checks navigation, live review cancellation and outbound traffic on a headless Android 15 emulator. A separate offline test APK negotiates a local WebRTC offer with the Rust engine and stops before signaling. The Android job uploads the unsigned build and checksum after its checks succeed. Review every job before signing. See [security boundaries](SECURITY.md).
