# file-manager (Android)

The app installs as "File Manager" with `applicationId
com.connor.filemanager`. That id is the on-device install identity; it must
never change, or installs stop being updates. The debug signing keystore is
the machine-level one (`~/.android/debug.keystore`); a different key also
breaks install-over updates.

## Layout

```
app/src/main/java/com/connor/filemanager/
  MainActivity.kt      # single activity; StrictMode in debug; Telemetry.init
  AppViewModel.kt      # UiState, panes, selection, drawer state, transfers
  Open.kt              # external opening: routing, handler queries, Open-as
  Share.kt             # system share for selections
  ApkIcons.kt          # apk handling + icons
  data/
    Connections.kt     # SFTP connection model (StoredConnection, AuthType)
    ConnectionsRepo.kt # connections persisted via DataStore; Keystore secrets
    KeystoreCipher.kt  # Android Keystore encryption for stored credentials
    PanelLocationsRepo.kt / SortPrefsRepo.kt
    Telemetry.kt       # local-only diagnostics; off by default, file only
  fs/                  # Fs interface, LocalFs, SftpFs (sshj), Location, sort
  ops/TransferEngine.kt
  play/                # audio player (MediaEngine, focus, formatting)
  ui/                  # Compose: panels, bars, drawer, wizard, sheets, player
scripts/
  bin/run-checks       # push gate: thin pointer to the central check suite
  android-e2e/
    lib.sh             # vendored harness lib (do not edit casually; sibling
                       # repos carry copies)
    file_manager/      # scenarios 01-10 + handlers/ + assets/
    file_manager/assets/sftp_server.py  # paramiko fixture on 127.0.0.1:2222,
                       # synthetic sandbox tree under /tmp/fm-e2e/root
```

## Build

JDK 17 / AGP 8.7.3 / Gradle wrapper 8.11.1 / compileSdk 35, build-tools
35.0.0. `./gradlew :app:assembleDebug`, or `nix-shell --run './gradlew
:app:assembleDebug'` for the pinned shell. Unit tests:
`./gradlew :app:testDebugUnitTest` (Robolectric for tests touching real
`android.*` classes; `testOptions.unitTests.isIncludeAndroidResources` is
required, keep it).

- Version lives in `version.properties` (gitignored): `versionCode=N` /
  `versionName=N`, read at configure time. Fresh checkouts default to
  version 1; the release flow stamps it.
- `-Papp.sourceHash` is baked into a BuildConfig `SOURCE_HASH` canary so
  the release flow can verify the built APK matches the source it was
  invoked against. Local builds default it to "dev".
- No machine-local build config: nothing private is needed to build.
  Credentials live only on device, Keystore-encrypted (connections) or in
  the user-entered nothing-at-all sense: the app has no servers of its own.

## Release

Releases are built and published by the single general release script in
the maintainer's central home checkout
(`bin/android-release android-file-manager`); this repo carries no release
script. Install-over updates must keep: the applicationId, the signing
certificate, and a monotonic versionCode.

## E2E

Scenarios run over adb with uiautomator assertions (vendored lib.sh).
SFTP scenarios need the fixture server: `01-basics.sh` bootstraps a venv
with paramiko and starts `assets/sftp_server.py` on 127.0.0.1:2222; the
emulator reaches it at 10.0.2.2. The fixture serves a synthetic sandbox
(`/tmp/fm-e2e/root`, home = root/home/demo, user demo/testpass or the
ed25519 key the scenario generates); it creates the tree itself, so no
host data is ever exposed. `handlers/` is a tiny Gradle project that
builds throwaway VIEW-handler apps (pdfa/pdfb/imga/imgb/vid/zipx/doc) for
the open-with scenarios; install the flavors the scenarios expect.

## Checks

`scripts/bin/run-checks` is the push gate: a thin pointer to the
maintainer's central check suite (secrets scan, forbidden strings, commit
identity and message rules, never-tracked audit). It runs automatically on
every push on machines with the global pre-push hook, and on demand for a
full-history check. Learnings live in the maintainer's private notes, never
in this repo; the `learnings/**` gitignore entry and the never-track audit
enforce that.
