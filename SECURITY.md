# Privacy review

Baseline [763d2c36](https://github.com/joungminsung/OpenPhoneUse/tree/763d2c36ba4c10b686711c1bcc04fdbd6854a6e9). This is a focused source and dependency review. I found no affirmative evidence of deliberate tracking, malware or a compromised package in the inspected material. That cannot establish their absence. I did not install or execute the upstream application.

## Why the fork is smaller

| Upstream evidence under app/src/main | Privacy impact and change |
|---|---|
| AndroidManifest.xml and res/xml/accessibility_config.xml | All-event accessibility, screenshots, gestures, all-files access, microphone, location, photos, calendar and boot routines give broad capabilities. The fork requests INTERNET, ACCESS_NETWORK_STATE and RECEIVE_BOOT_COMPLETED for HTTPS and persistent network-constrained jobs. It provides an optional Android-bound accessibility service. Accessibility receives no event stream, screenshots or gestures. Live screen sharing uses a separate Android MediaProjection grant. |
| java/com/phoneuse/phone/Geocoder.kt and mcp/McpServer.kt | Nominatim searches and Notion integrations can involve non-model destinations. Those features and the connector stack were removed. |
| skydive/SkydiveSignaling.kt, SkydiveCommands.kt and ScreenWebRtcFactory.kt under the same Java package | Real-time communication and remote input add network paths and phone control. The new WebRTC session supports voice and optional screen sharing with no control channel. A separate phone task accepts only a bounded numeric choice among previously approved labels in autonomous mode. |
| auth/LoopbackServer.kt and res/xml/network_security_config.xml | OAuth uses a local listener. Compatible servers had local HTTP exceptions. The fork has no OAuth listener, uses system trust anchors only, and disables cleartext and HTTP redirects. |
| app/build.gradle.kts and gradle/wrapper/gradle-wrapper.properties at the repository root | Upstream builds use plugins, transitive libraries and a wrapper distribution without a configured SHA-256. The fork builds directly with checked SDK archives. The original workflows and release-key loading are removed. |

These are capabilities and trust decisions. Feature-related network traffic alone does not establish tracking. A targeted source search found no obvious Firebase Analytics, AppsFlyer, package installation or DexClassLoader integration. No active exploitation was attempted.

## Dependency evidence

OSV returned empty results for the 21 Maven coordinates with explicit versions in the upstream catalog. The exact public queries and response are in audit/upstream-osv.json. BOM-managed versions, Gradle plugins, transitives, native components and the upstream APK were not independently verified. A clean advisory lookup does not authenticate packages or detect newly compromised versions.

The Rust rewrite includes Rust and WebRTC native libraries per ABI and a shrunk Kotlin standard library. The Android WebRTC archive is pinned in ci/webrtc.sha256. See [third-party notices](THIRD_PARTY_NOTICES.txt). CI checks locked crates, Kotlin and WebRTC artifacts and GitHub Action commits against OSV. Cargo verifies locked package checksums. Scripts check the SHA-256 of Kotlin, SDK and NDK downloads. The initial archives also matched Google's published repository checksums. The hosted runner, JDK, Android SDK, emulator packages and nested action dependencies remain trusted build inputs. Commit lookups have incomplete advisory coverage. Review upgrades and SHA changes independently.

## Boundaries

* The gate is an application-level control. Provider.kt owns HTTPS, including WebRTC signaling. Media packets follow the negotiated WebRTC connection. The review dialog identifies the fixed HTTPS endpoint, model and draft. Autonomous runs also authorize sending matching controls and previous taps. Scheduled runs authorize sending earlier step results to the same provider. The API key goes in the Authorization header. OS DNS resolution and TLS metadata still exist. The network activity log records decisions and HTTP status. The separate call history stores prompts and response text, including labels and previous outputs, in process memory by default. Opt-in persistence encrypts history and recent query text under a distinct associated-data identifier with the existing Android Keystore key. Neither history nor network activity records the Authorization header. A provider can still echo sensitive data in a successful response. It is not a packet monitor.
* The accessibility permission can read private data and control apps. Labels, model advice and target apps can mislead users. Filtering and window checks cannot prove a tap is safe. Prefer leaving the service disabled. No key or live provider call is needed to test CI.
* The emulator job installs a disposable signed build, matches its UID with IPv4 and IPv6 OUTPUT rules, drops packets, prints counters and ranks destinations when kernel logging is available. It fails on observed app packets during startup and offline navigation. This does not capture system-mediated DNS, traffic generated by other apps, later user flows or device-specific behavior.
* The source, native import, ABI, APK and DEX rules are regression checks. Obfuscation, malicious build changes or a compromised toolchain can evade them. CodeQL results require human triage. No check proves the app exploit-free.

## Live privacy boundary

Live mode adds microphone, audio settings, notification and foreground service permissions. Only the non-exported LiveService handles microphone and media projection. The app requires a visible notification channel, a fresh screen grant when sharing and an unlocked interactive device. It never requests camera access. No live media is attached to a scheduled run. The WebRTC library handles encrypted media, native sockets and ICE networking. The HTTPS URL checks do not constrain WebRTC packet destinations. Negotiation can expose IP addresses and network metadata to OpenAI.

This is a personal bring-your-own-key client. The API key is entered into a secure dialog and stays in memory for signaling. Never compile a shared API key into an APK. An app operated for other users should move session creation and key handling to its own authenticated backend. Provider billing, abuse monitoring and retention policies apply even when storage is disabled. A five-minute timer limits call duration, not total cost. Stopping cannot recall previous frames or guarantee immediate cancellation of backend work.

Voice transcripts can contain private information. They follow the same history settings as text responses. A clear during a call removes its entry without ending media transmission. Use Stop to end sharing. The app retains no raw media or SDP in history. WebRTC device support, capture quality, displayed content, echo, audio routing and stop behavior should be verified with a disposable test device and account.

## Verification limits

Rust tests cover approval reuse, cancellation, provider locks, workflow limits, duplicate labels, changed displays, timers and the history lifecycle. The host bridge test loads the actual native code and exercises a simulated response. The APK scanner checks Rust JNI names, dependencies and selected forbidden imports. It compares WebRTC binaries and the compiler input JAR with the pinned archive. The SDK has its own native loader and logging code. Its reviewed classes are excluded from the app-only restricted API scan. Native code can still use indirect calls or system calls. Source and binary checks are regression tests, not a sandbox. Comparing unsigned hashes on one runner checks repeatability under the same toolchain.

## Automation boundaries

The optional service can control other apps. Autonomous steps check the package, screen lock, unique allowlisted label, current window and current control list. These checks cannot authenticate the meaning of a control, prevent every race or stop target apps from communicating externally. A dishonest app can supply misleading labels. A compromised provider can choose any approved option. An empty or repeated screen stops the run. Scheduled jobs can incur recurring charges. They process approved prompts and prior responses only. Their encrypted records use the platform keystore and the device must be trusted while unlocked. Blocking a provider cancels its job and invalidates active approvals.

The emulator check navigates a fresh installation with traffic blocked. It does not exercise real providers, accessibility taps, scheduled execution, upgrades or encrypted storage recovery. Verify those on a disposable device before relying on these controls.
