# Rust on Android

## Decision

The phone is the security boundary. A model can suggest one index. Android must check the actual screen and execute a permitted action. A schedule can invoke the same request engine without any screen access.

| Approach considered | Fit for this app |
| --- | --- |
| [Rust activity](https://docs.rs/crate/android-activity/latest) | NativeActivity and GameActivity support a Rust event loop. The hard parts here are Android services, secure text inputs and platform dialogs. A custom rendering surface would still need platform integration for those. |
| [Tauri mobile](https://v2.tauri.app/develop/plugins/develop-mobile/) | Appropriate for a shared web UI. It adds WebView and plugin interfaces alongside Android service code. This fork deliberately excludes WebView and JavaScript bridges from an app handling keys, prompts and accessibility actions. |
| [UniFFI](https://mozilla.github.io/uniffi-rs/latest/) | Generated typed Kotlin bindings are attractive for multiple clients or a growing object API. They add a generator and more integration work. Revisit if multiple clients need to share the domain model. |
| Rust cdylib with Kotlin Android adapters | Selected. Platform widgets keep the SDK-based build small and preserve accessibility semantics. Compose would add AndroidX, compiler plugin and dependency management to the existing direct build. |

The [Rust Android targets](https://doc.rust-lang.org/rustc/platform-support/android.html) link directly with API 31 Clang drivers from the pinned NDK. The build checks [16 KB ZIP and 64-bit ELF alignment](https://developer.android.com/guide/practices/page-sizes). The [JNI interface](https://developer.android.com/ndk/guides/jni-tips) is one synchronous byte-array call. UTF-8 JSON avoids modified UTF-8 and retaining JVM references across threads. The tradeoff is serialization overhead and runtime protocol checks. The host test exercises the same Kotlin declaration and Rust export with CheckJNI.

## A call, from review to receipt

1. Kotlin collects a draft, mode, destination and optional app scope. Rust validates the plan and supplies the review summary. The Android key field stays outside the plan.
2. A positive confirmation starts a bounded Rust run or saves an encrypted periodic task. Each scheduled execution starts a fresh run. The service checks the schedule ID to reject superseded jobs.
3. Rust prepares the route and request body. Android configures a single HTTPS connection. Just before opening the output stream, Begin spends one permit and records the actual outgoing prompt. Blocking deletes the provider's runs under the same Rust mutex. Nothing holds that mutex across network I/O.
4. Finish pairs the provider result with the pending call even when concurrent runs complete out of order. Android posts a main-thread notification after each state change. The active history filter and open detail view read the current Rust state. Updates are per call and response, without token streaming.
5. Phone tasks check a second snapshot before clicking. The history distinguishes the model's answer from Android accepting or declining a click. A successful accessibility action does not prove the task succeeded. Returning to the foreground, using the shortcut, changing packages, failing a screen check or reaching a limit stops automation.
6. A clear drops history while approvals remain separate. A late result cannot reinsert a cleared item. Optional encrypted snapshots use one serialized writer. Interrupted requests never resume from disk. Process death before a write completes can lose the latest change.

## Live media and Astra

The [WebRTC session guide](https://developers.openai.com/api/docs/guides/voice-webrtc) defines the offer, answer and media protocol. The Android service runs only after the user chooses voice or voice plus screen, confirms the destination and grants runtime permissions. Its pending grant is process-local. The service starts a foreground notification before initializing WebRTC. A fresh MediaProjection grant is required for each screen call.

The Android peer gathers ICE candidates, opens the oai-events channel and offers audio plus an optional send-only H.264 track. Rust checks the offered scope and constructs one POST to /v1/live/sessions. Provider attaches the user's key. A 201 response must include a matching SDP answer. WebRTC negotiates the encrypted media path. No extra session.start event is sent. On session.started the app unmutes outgoing audio and starts the approved projection. The screen stream is scaled to at most 1280 pixels on its long edge and targets up to ten frames per second.

The [live conversation protocol](https://developers.openai.com/api/docs/guides/live-conversations) supplies input and output transcript fragments. Rust appends each speaker's fragments separately up to 128 KiB per speaker per call. Android coalesces redraws. The two text fields preserve speech within each speaker, without a synchronized replay timeline. [Responses delegation](https://developers.openai.com/api/docs/guides/live-delegation) is configured for gpt-6.3-astra with no tools. The model can receive selected frames. Only a separate approved phone task can request a tap.

For direct Astra tasks, /v1/responses receives the reviewed input with storage disabled, low reasoning effort and a 4,096-token output budget. The parser accepts completed assistant text and ignores reasoning items. Refusals, tool requests and incomplete responses cannot drive automation. The existing encrypted OpenAI routine stores its Astra selection alongside the draft. A missing field defaults to the original model.

## What to carry forward from Skydive and Astra

[OpenAI's Skydive guide](https://developers.openai.com/codex/features/skydive) describes desktop interaction on macOS and Windows with live screen context, typed or spoken instructions, annotations, interruption and user takeover. The [upstream Android port](https://github.com/ninjasstudio/OpenPhoneUseHardened/blob/763d2c36/docs/SKYDIVE.md) explicitly describes its connection as unofficial. Its session controller and chat code track progress, actions and replies. This rewrite adopts visible progress, action receipts and cancellation. It does not impersonate a desktop client, enable remote input, or connect to a private Skydive endpoint.

[GPT-6.3 Astra](https://developers.openai.com/api/docs/models/gpt-6.3-astra) supports streaming, structured outputs and function calling. The [model guide](https://developers.openai.com/api/docs/guides/latest-model) describes audio input, video-file analysis and persistent reasoning. Those capabilities do not imply a public Android Skydive session API. For a future model upgrade, evaluate an explicitly selected model on recorded synthetic screens, including duplicate labels, misleading instructions and changed windows. Require a new review before changing destinations, model costs, data sent or permissions. Existing schedules retain their approved models.

The [public computer-use guide](https://developers.openai.com/api/docs/guides/tools-computer-use) recommends isolation, action limits, human confirmation and checking actual results. A future steerable session should cancel outstanding choices when the goal changes, display the revised scope, and require fresh consent. Screen content and model output must never expand privileges. For now the user approves labels up front. Only use this preview where **every occurrence** of an approved label is safe.
