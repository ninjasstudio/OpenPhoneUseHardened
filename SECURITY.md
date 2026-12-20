# Privacy review

Baseline [763d2c36](https://github.com/joungminsung/OpenPhoneUse/tree/763d2c36ba4c10b686711c1bcc04fdbd6854a6e9). This is a focused source and dependency review. I found no affirmative evidence of deliberate tracking, malware or a compromised package in the inspected material. That cannot establish their absence. I did not install or execute the upstream application.

## Why the fork is smaller

| Upstream evidence under app/src/main | Privacy impact and change |
|---|---|
| AndroidManifest.xml and res/xml/accessibility_config.xml | All-event accessibility, screenshots, gestures, all-files access, microphone, location, photos, calendar and boot routines give broad capabilities. The fork requests INTERNET, ACCESS_NETWORK_STATE and RECEIVE_BOOT_COMPLETED for HTTPS and persistent network-constrained jobs. It provides an optional Android-bound accessibility service. It requests no accessibility event stream. Screenshot and gesture capabilities are off. |
| java/com/phoneuse/phone/Geocoder.kt and mcp/McpServer.kt | Nominatim searches and Notion integrations can involve non-model destinations. Those features and the connector stack were removed. |
| skydive/SkydiveSignaling.kt, SkydiveCommands.kt and ScreenWebRtcFactory.kt under the same Java package | Real-time communication and remote input add network paths and phone control. The fork has no WebRTC and accepts only a bounded numeric choice among previously approved labels in autonomous mode. |
| auth/LoopbackServer.kt and res/xml/network_security_config.xml | OAuth uses a local listener. Compatible servers had local HTTP exceptions. The fork has no listener, uses system trust anchors only, and disables cleartext and HTTP redirects. |
| app/build.gradle.kts and gradle/wrapper/gradle-wrapper.properties at the repository root | Upstream builds use plugins, transitive libraries and a wrapper distribution without a configured SHA-256. The fork builds directly with checked SDK archives. The original workflows and release-key loading are removed. |

These are capabilities and trust decisions. Feature-related network traffic alone does not establish tracking. A targeted source search found no obvious Firebase Analytics, AppsFlyer, package installation or DexClassLoader integration. No active exploitation was attempted.

## Dependency evidence

OSV returned empty results for the 21 Maven coordinates with explicit versions in the upstream catalog. The exact public queries and response are in audit/upstream-osv.json. BOM-managed versions, Gradle plugins, transitives, native components and the upstream APK were not independently verified. A clean advisory lookup does not authenticate packages or detect newly compromised versions.

The new app has zero external runtime libraries. CI checks GitHub Action commit IDs against OSV and verifies the SHA-256 of both SDK archives. The initial archives also matched Google's published repository checksums. The hosted runner, JDK, Android SDK, emulator packages and nested action dependencies remain trusted build inputs. Commit lookups have incomplete advisory coverage. Review upgrades and SHA changes independently.

## Boundaries

* The gate is an application-level control. Only Provider.java opens a connection. The review dialog identifies the fixed HTTPS endpoint, model and draft. Autonomous runs also authorize sending matching controls and previous taps. Scheduled runs authorize sending earlier step results to the same provider. The API key goes in the Authorization header. OS DNS resolution and TLS metadata still exist. The log records decisions and HTTP status, never bodies or headers. It is not a packet monitor.
* The accessibility permission can read private data and control apps. Labels, model advice and target apps can mislead users. Filtering and window checks cannot prove a tap is safe. Prefer leaving the service disabled. No key or live provider call is needed to test CI.
* The emulator job installs a disposable signed build, matches its UID with IPv4 and IPv6 OUTPUT rules, drops packets, prints counters and ranks destinations when kernel logging is available. The cold-start and idle checks fail on app packets. Synthetic tasks allow only loopback TCP to the mock. Kernel destination logs depend on the emulator. These checks cannot attribute DNS performed by system services or traffic caused by actions in another app.
* The source and DEX rules are regression checks. Obfuscation, malicious build changes or a compromised toolchain can evade them. CodeQL results require human triage. No check proves the app exploit-free.

## Local review checks

Tests cover default denial, wrong-provider denial, bounded approvals, cancellation, provider locks, history limits, app scope, duplicate labels, time limits and prompt-chain parsing. Source and DEX checks passed on both local builds. A test APK with an extra native library entry was rejected. ShellCheck and actionlint passed. The build normalizes ZIP timestamps and CI compares unsigned hashes across two builds on the same runner. This tests repeatability under the same toolchain. It cannot establish that the toolchain itself is trustworthy.


## Automation boundaries

The optional service can control other apps. Autonomous steps check the package, screen lock, unique allowlisted label, current window and current control list. These checks cannot authenticate the meaning of a control, prevent every race or stop target apps from communicating externally. A dishonest app can supply misleading labels. A compromised provider can choose any approved option. An empty or repeated screen stops the run. Scheduled jobs can incur recurring charges. They process approved prompts and prior responses only. Their encrypted records use the platform keystore and the device must be trusted while unlocked. Blocking a provider cancels its job and invalidates active approvals.

## Data-flow review

| Data | Collection and egress | Storage and controls |
|---|---|---|
| Accessibility | Screen.collect skips password and editable nodes. A manual shortcut shows local labels. Adding labels to a draft can expose all collected labels on approval. Agent.step sends matching labels, the goal and previously chosen labels. | Process memory. Visible clickable text can still be sensitive. Matching labels do not authenticate intent. |
| Screenshot, microphone, notification content, location and shared files | The manifest and service do not request these capabilities. No capture or upload API for these data is present. | Visible text from another app and text pasted manually can contain the same information. |
| Model request | MainActivity reviews the destination and budget. Provider uses system-trusted HTTPS, no redirects, and an authorization header. No runtime custom URL is supported. | Foreground credentials remain in memory. Gate logs a bounded set of decisions and status codes. HTTP errors do not include provider response bodies. |
| Recurring job | The approved prompt is sent again for each scheduled run. Later steps receive the prior response. There is no screen input. | Routine encrypts prompt, token and latest response with Android Keystore AES-GCM and binds ciphertext to the task ID. Provider, cadence, ID and status remain local metadata. Cancellation removes the preference records. |
| Response | Plain text display for questions. In automation the only accepted result is an in-range numeric choice among allowed labels. | Model text and target apps are untrusted. Stop cannot undo already transmitted data or completed taps. |

## Release gates

* CI records the unsigned APK and direct build tools in CycloneDX. Build-only components are excluded from runtime scope. The OSV report names inputs without supported identifiers. GitHub-hosted runners, OS packages and nested action dependencies still require trust. No Gradle wrapper or build plugins are present in the fork.
* An independent MobSF image runs without external networking. The reviewed warnings are system certificate trust and exported job and accessibility services guarded by Android signature permissions. The device test checks their protection level. New warnings or high findings block signing. Offline scanner intelligence is limited to its bundled data.
* Android instrumentation is separately packaged and signed with the disposable test key. In the test process only, it redirects the OpenAI route to a local TLS server with a temporary trust root. The emulator uses synthetic controls and a forced scheduled run. No real account, billing, real model, malicious website or user phone is involved. Automated tests invoke the same core methods as the UI. They cannot validate every OEM dialog, every model, every accessibility tree or natural scheduler timing.
* The isolated rebuild runs with an empty credential environment in a fresh network namespace on a hosted runner. The signed job rechecks an exact commit tag, matches the independently built unsigned APKs, verifies the certificate and ZIP alignment, and compares every manifest, DEX and resource entry after signing. The release has no native libraries. The GitHub attestations apply only to the exact CI-signed bytes.
