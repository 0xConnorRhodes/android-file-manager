# android-file-manager

A dual-pane Android file manager with local and SFTP storage, share and open-with handling, and a built-in audio player.

Two side-by-side panes over local storage or SFTP servers: browse, cut/copy/paste, rename, delete, create folders, and transfer between storages. Breadcrumbs above each pane jump to any ancestor folder. A selection toolbar covers cut, copy, share, delete, rename, and open-with for multi-selection. Tapping a file routes by type: APKs go to the installer, audio and text stay in-app (a player bar and a text viewer), everything else opens externally, with an "Open with" sheet listing every handler plus "Open as…" reinterpretation for when the default route is wrong. Junk handlers that match every type but show nothing (wallet and deeplink trampolines) are filtered from the candidate list.

SFTP connections are set up once in an in-app wizard (host, port, password or a loaded OpenSSH private key) and stored on the device; secrets are encrypted with the Android Keystore before they hit disk. Servers, usernames, and keys are yours to enter; the app ships with none and needs no account.

A diagnostics toggle (off by default) appends connection outcomes as JSON lines to a file in the app's private storage for manual retrieval. Nothing leaves the device; the app has no telemetry endpoint and no network client beyond your own SFTP servers.

## Build

JDK 17, Android Gradle Plugin 8.7.3, compileSdk 35, Kotlin 2.0.21 + Compose. With a local SDK:

    ./gradlew :app:assembleDebug

Or with Nix, which pins the JDK and the SDK pieces:

    nix-shell --run './gradlew :app:assembleDebug'

APK out: `app/build/outputs/apk/debug/app-debug.apk`. Install it with `adb install`.

The version lives in `version.properties` (`versionCode` / `versionName`), which is deliberately untracked: it changes every release and must not dirty the tree. Fresh checkouts build as version 1, which is fine for local use; the maintainer's release flow stamps the version before each build.

There is no machine-local build config: nothing private is needed to build the app.

## Tests

    ./gradlew :app:testDebugUnitTest

JVM unit tests cover path handling, open routing, share and intent construction, the transfer engine, and the diagnostics gate; Robolectric backs the tests that touch real `android.*` classes.

## E2E

`scripts/android-e2e/file_manager/` holds scenario scripts driven over adb and uiautomator (lib.sh is vendored at `scripts/android-e2e/lib.sh`). The SFTP scenarios run against a local paramiko fixture server (`assets/sftp_server.py`) serving a synthetic tree on 127.0.0.1:2222; the app connects to it from the emulator via 10.0.2.2. `handlers/` builds a set of throwaway handler apps used by the open-with scenarios. Assets are generated tones, not media files.

## Licence

MIT. See [LICENSE](LICENSE).
