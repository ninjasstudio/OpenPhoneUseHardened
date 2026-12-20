# OpenPhoneUse Hardened

A reduced, experimental Android 12+ fork of [OpenPhoneUse](https://github.com/joungminsung/OpenPhoneUse). It supports single requests, autonomous in-app navigation and recurring background model workflows. The Android platform-only implementation replaces the upstream agent, UI and build system. Git history retains the original implementation, and this edition keeps the MIT license and launcher artwork.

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

Review the recurring cost and cadence before approving. One routine per provider can run, including while the screen is off, after the activity closes and after reboot once unlocked. The requested run window is the final 15 minutes of each interval. Android can delay runs. A new routine replaces the old one for that provider. Background jobs have no phone controls or live screen input. They reuse the approved draft each run. Check Scheduled tasks for status and the latest result. Deleting a routine cancels it and removes its local data. A provider block also deletes its routine. Activity logs and provider locks are process-local. The log holds up to 20 decisions and outcomes. Cancellation cannot recall data already transmitted.

For recurring jobs only, the API key, draft and latest result are encrypted with AES-GCM using an Android Keystore key. The schedule, provider and status are local metadata. Avoid granting any automation access to financial, password, security, purchase, permission or messaging screens. A label can be misleading, and other apps may generate their own network traffic in response to taps. The keyboard, OS, provider retention policies and target apps are outside this app’s network controls.

No remote control, custom URLs, voice, external connectors, file access, self-update or third-party runtime SDKs are included. Live provider access and billing depend on your account.

## Build and check

Use a clean checkout on Linux x86-64 with Temurin JDK 17, Python 3, curl, zip, unzip, sha256sum and ShellCheck. Android SDK archives are fetched directly from Google and checked before extraction.

```sh
shellcheck ci/*.sh ci/device/*.sh
python3 ci/scan.py
bash ci/test.sh
bash ci/sdk.sh
bash ci/build.sh
GITHUB_SHA=$(git rev-parse HEAD) python3 ci/inventory.py
python3 ci/dependencies.py
python3 ci/scan.py build/unsigned.apk build/test.apk
```

For the offline MobSF assessment, run `bash ci/mobsf.sh` with Docker access. The scanner image must be available locally or downloaded first. Use a fresh, disposable Linux host for the emulator workflow.

## Choosing an APK

On a successful main-branch push, download the **signed-android** artifact from that commit’s Actions run. Extract the ZIP and select OpenPhoneUseHardened.apk. Android 12 or later is required. The unsigned review build cannot be installed. The test APK and the instrumentation package are strictly for disposable emulators.

The default CI preview certificate is unique per run. Android will reject in-place upgrades with a different certificate. Do not delete an existing installation without first considering data loss. A maintainer can configure a stable single-entry PKCS12 keystore as the base64 Actions secret ANDROID_SIGNING_P12 and its password as ANDROID_SIGNING_PASSWORD. Keep offline backups and restrict changes to the default branch and workflow before entrusting CI with a persistent key. Neither secret belongs in source control. The separate workspace preview key is never sent to GitHub.

Verify an extracted **CI** artifact with GitHub CLI and Android Build Tools.

```sh
sha256sum -c SHA256SUMS
apksigner verify --verbose --print-certs OpenPhoneUseHardened.apk
gh attestation verify OpenPhoneUseHardened.apk --repo ninjasstudio/OpenPhoneUseHardened
gh attestation verify OpenPhoneUseHardened.apk --repo ninjasstudio/OpenPhoneUseHardened --predicate-type https://cyclonedx.org/bom
```

A push to main must pass CodeQL, Android lifecycle and MobSF gates before the tag and signing jobs run. Pull requests, scheduled audits and manual runs cannot access signing steps. Check the exact commit in commit.txt against the audit tag and the provenance. No automatic release installation or distribution is included. [Security review and limitations](SECURITY.md).
