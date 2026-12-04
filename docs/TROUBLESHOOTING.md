# Troubleshooting — read this first if the build fails

## The error you saw

```
property 'mainManifest' specifies file
  ...\workspace-01a1c197-...\ARIA\app\src\main\AndroidManifest.xml
which doesn't exist
```

This is **not** a code problem and **not** a phone problem. It means Gradle
started building a project whose `app/src/` folder was missing. Two causes:

1. **The wrong folder was opened.** If you open the folder *above* the project
   (or an exported/downloaded bundle), Android Studio looks for
   `…/app/src/main/AndroidManifest.xml` relative to *that* folder. The path in
   your error contained a `workspace-…` folder name, which is not part of the
   project — a sign Studio was pointed at a container folder instead of `ARIA`.
2. **The extracted copy was incomplete.** Files can be dropped by some unzip
   tools, macOS Archive Utility quirks, or a partial download.

**Rule: open the folder that contains `settings.gradle.kts`.**
That folder is called `ARIA` and it directly contains:

```
settings.gradle.kts   build.gradle.kts   gradle.properties   gradlew   app/
```

---

## Fix, step by step

1. Delete the broken copy you have (and, in Android Studio,
   *File ▸ Close Project*).
2. Extract **`ARIA-phase1.zip`** to a short, plain path — e.g.
   `C:\Users\Parsa\AndroidProjects\ARIA`.
   Avoid OneDrive/Dropbox-synced folders and paths with unusual characters.
3. Confirm the folder is complete before opening it. Open
   `ARIA\FILE_MANIFEST.txt` — it lists every file with a checksum.
   The important ones must be present:
   - `app\src\main\AndroidManifest.xml`
   - `app\src\main\java\com\example\aria\MainActivity.kt` (+ 16 more `.kt` files)
   - `gradle\libs.versions.toml`, `gradle\wrapper\gradle-wrapper.jar`
   - `settings.gradle.kts`, `gradlew`, `gradlew.bat`
4. In Android Studio: *File ▸ Open* → select the **`ARIA`** folder itself →
   *Open*. When asked, choose **"Trust project"**.
5. Wait for *Gradle sync* to finish (bottom bar). If a banner offers to install
   an SDK Platform or Build Tools, click **Install**.

Then press ▶ (Run).

---

## Other messages you might see, and what they mean

| Message | Meaning | What to do |
|---|---|---|
| `SDK location not found` | Studio doesn't know where the Android SDK is | Click the offered link, or *File ▸ Settings ▸ Languages & Frameworks ▸ Android SDK* → set the path |
| `Unsupported class file major version` / `Unsupported Java` | Project needs JDK 17+ | *File ▸ Settings ▸ Build, Execution, Deployment ▸ Build Tools ▸ Gradle → Gradle JDK* → choose **JetBrains Runtime 17** (or 21) |
| `Could not resolve …` / dependency download errors | No/blocked network during first sync | Check your internet, proxy, or VPN; then *File ▸ Sync Project with Gradle Files* |
| `Plugin [id 'com.android.application', version '8.7.3'] was not found` | Offline mode is on | Turn off *Gradle ▸ Offline mode* in the Gradle panel |
| `No connected devices` | Phone not authorised | Replug USB, accept **Allow USB debugging**, check `adb devices` |
| `INSTALL_FAILED_UPDATE_INCOMPATIBLE` / signature mismatch | An older ARIA build with a different key is installed | Uninstall the old ARIA app on the phone, then run again |
| `Deprecated Gradle features … incompatible with Gradle 10` | Harmless warning from Android Studio's own Gradle wrapper version | Ignore it; it is not an error |

---

## Speech recognition is unreliable on some Samsung devices

### Confirmed finding (owner-tested, 2026-11-11)

On the **Samsung Galaxy A56 (Android 17)**, ARIA's speech recognition fails
while Google's **Hey Google / Voice Match** hotword detection is enabled, works
when it is disabled, and fails again when the feature is re-enabled. The owner
reproduced both states. The **Samsung Galaxy A51 (Android 13)** is unaffected
with the feature either on or off.

Evidence from the two devices:

- Voice Recorder captures good audio on both phones, a control showing that the
  microphone and basic recording path are healthy.
- ARIA's recognizer-reported RMS max was about **10.0** in successful sessions
  and **2.4–4.6** in failing sessions.
- The active input was logged as **BUILTIN_MIC** in both successful and failing
  sessions; no Bluetooth microphone was needed for the failure split.
- Toggling Hey Google off/on on the A56 reversibly changes the result.

The confirmed trigger is the always-on hotword feature on this A56 / Android 17
combination. The working explanation is that hotword capture degrades the audio
that reaches ARIA's recognition session. The Voice Recorder control and the
built-in-mic logs do **not** support a defective microphone diagnosis. This is a
device/OS-specific finding, not a claim that every Samsung phone is affected.

### V1.1 on-device recognition

V1.1 prefers the explicit on-device recognizer on API 31+ when Android reports it
available. In the Phase 2 A56 comparison with Hey Google **ON**, the system recognizer
measured **9/25 (36%)** and on-device recognition **9/10 (90%)**; the A51 measured 100%
with both. On the on-device path, the Hey Google toggle workaround is no longer needed
for this observed issue. Confirm the selected path in the debuggable `ARIA_STT`
`START_LISTENING` line (`path=on-device` or `path=system`). The historical toggle
workaround remains relevant if the system path is selected. Phase 7 owner device
verification is still **PENDING**; see `PROJECT_STATUS.md`.

### Historical workaround for the system-recognizer path

If the system recognizer is selected, on the A56 disable hotword detection in the Google app:

**Google app → profile picture → Settings → Google Assistant → Hey Google &
Voice Match → turn off “Hey Google”.**

The settings labels can vary slightly with Google app versions; the setting to
turn off is the **Hey Google** hotword toggle.

### Audio-focus experiment status

An earlier experiment added a public transient-exclusive audio-focus request
before recognition. It was reverted from the current source and was never
verified as a fix; the historical patch is preserved as commit `027fe1e`. Do not
assume it resolves the Voice Match interaction. The toggle above remains the
workaround for the system-recognizer path; it is not needed on the on-device path
for the observed V1.1 Phase 2 result.

---

## "Just let me see it running"

You don't need to build anything to try Phase 1. Copy
`artifacts/aria-phase1-debug.apk` to the phone (USB, Drive, Telegram — anything),
tap it, and allow *Install unknown apps* for that source. That APK is the exact
build that passed the tests.

---

## Notes specific to this project

- **`local.properties` is intentionally not included.** It stores the SDK path of
  whatever machine built the project; Android Studio creates it for you. If it is
  ever wrong you'll see `SDK location not found` — fix it via the SDK settings
  screen, or create the file by hand with one line:
  `sdk.dir=C\:\\Users\\Parsa\\AppData\\Local\\Android\\Sdk`
- **Gradle 8.9 is pinned** by the wrapper, so the project builds the same way on
  every machine. Do not "upgrade Gradle" unless a phase asks for it.
- **`minSdk 26`** (Android 8.0). Your phone almost certainly qualifies; if it is
  older, the install will refuse and I'd need to lower `minSdk`.
