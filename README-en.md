# ByeDPI Smart

[Русский](README.md)

**ByeDPI Smart** is an Android DPI-bypass app with **intelligent automatic
selection of ByeDPI configurations** for a stable and fast YouTube
experience. It is an enhanced version of
[ByeByeDPI](https://github.com/romanvht/ByeByeDPI): the original engine and
VpnService are kept intact, adding measurable metrics, automatic strategy
selection, per-network profiles and adaptive runtime monitoring.

> The app is **not a VPN**: all traffic is handled locally, nothing is
> sent to remote servers, traffic is not encrypted, your IP is not
> hidden and HTTPS is never decrypted.

## Features

- **Automatic selection** among 57 ByeDPI strategies: connection
  latency, TTFB, throughput and stability are measured; the winner is
  applied automatically (see `docs/ALGORITHM.md`).
- **Network adaptation**: profiles for Wi-Fi and cellular; on connect a
  verified configuration is applied; on degradation the app falls back
  to a previously working one and re-optimizes as a last resort
  (hysteresis + battery guard).
- **Playback-friendly monitoring**: YouTube reachability probes through
  the active tunnel; configuration switches are postponed while a
  stream is downloading.
- **Traffic budget**: hard cap of the automatic test - ≤15 MB (full,
  Wi-Fi) / ≤4 MB (lite, default on cellular).
- Full **manual mode** (raw ByeDPI command-line arguments), per-app
  filtering (white/black list), local proxy mode.
- Jetpack Compose + Material 3, **Russian and English**, light and
  dark themes, dynamic color (Android 12+).
- **Privacy**: everything is local; no analytics, telemetry or ads;
  no root, no user certificates; browsing history is never stored.

## Building the APK

### Option 0 - fully automated publishing and APK download

The `scripts/publish-to-github.ps1` script does everything for you: it
creates a private repository, uploads all project files through the Git
Data API (no git needed), lets CI run, waits for the build and downloads
APK artifacts into `ByeDPI-Smart/artifacts/`.

It needs a GitHub token with the `repo` scope (classic PAT), read only
from the environment variable - never logged or sent anywhere else:

```powershell
# run on your own machine (PowerShell 5.1+)
$env:GITHUB_TOKEN = "<your token>"
.\scripts\publish-to-github.ps1
```

You can review the script before running: it talks only to
`api.github.com`, reads project files and downloads artifacts.

### Option 1 - GitHub Actions (manual, nothing to install)

1. Create a GitHub repository and upload the contents of the
   `ByeDPI-Smart` folder via the web UI (no git needed). You do NOT need
   to upload files one by one: in Chrome/Edge you can drag the whole
   `ByeDPI-Smart` folder onto the *Add file → Upload files* page - the
   directory structure is preserved.
2. The **Build APK** workflow starts automatically.
3. Download the artifacts: `apk-debug-universal` (installable debug
   APK), `apk-debug-abi`, `apk-release-universal-unsigned`,
   `gradle-wrapper-jar` (the wrapper jar for local builds).

### Option 2 - locally

Requires **JDK 17** and the **Android SDK** (Platform 36, Build-Tools,
**NDK 27.1.12297006**, **CMake 3.22.1**). No WSL needed. The easiest
path is installing Android Studio; otherwise use commandline-tools:

```
sdkmanager "platforms;android-36" "build-tools;36.0.0" \
           "ndk;27.1.12297006" "cmake;3.22.1"
```

```bash
scripts/fetch-deps.sh        # Windows: scripts\fetch-deps.bat
gradlew assembleDebug        # Windows: gradlew.bat assembleDebug
# APK: app/build/outputs/apk/debug/
```

> `gradle/wrapper/gradle-wrapper.jar` is a binary file and is not
> committed. Either take it from the CI artifact `gradle-wrapper-jar`,
> or use a locally installed Gradle 8.14.3: `gradle assembleDebug`.

### Signing the release APK

```bash
keytool -genkey -v -keystore byedpi-smart.jks -keyalg RSA -keysize 2048 \
        -validity 10000 -alias byedpi-smart
gradlew assembleRelease
$ANDROID_HOME/build-tools/36.0.0/apksigner sign \
        --ks byedpi-smart.jks --out ByeDPISmart-release.apk \
        app/build/outputs/apk/release/app-universal-release-unsigned.apk
```

Debug APKs are signed automatically and can be installed right away.

## Running the tests

```bash
gradlew test
```

Coverage details: `docs/TEST_REPORT.md`.

## Usage

1. Install the APK, open the app, press **Connect** and grant the VPN
   permission.
2. With the **Auto** mode on (default) an optimization run starts on
   connect; the progress is visible on the home screen and in the
   notification (with a Stop button).
3. The winner is applied automatically and remembered for the current
   network. Home-screen metrics are real measurements through the
   active tunnel.
4. **Manual mode**: turn Auto off and enter ByeDPI arguments in the
   settings (or apply any row from the Results screen).
5. Enable the "light test" to save cellular traffic.

## License

GPL-3.0 (see `LICENSE`). This is a derivative of
[ByeByeDPI](https://github.com/romanvht/ByeByeDPI) (GPL-3.0); native
components are MIT/BSD with attribution (`THIRD_PARTY_NOTICE.md`,
`docs/PROVENANCE.md`).
