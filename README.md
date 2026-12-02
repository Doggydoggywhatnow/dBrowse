# dBrowse

A small Android app that lets you **remove browsers, including the ones built into the OS** (for
example Vanadium on GrapheneOS, or Chrome on stock Android). Works on GrapheneOS and stock Android 11+.

Android does not let an ordinary app uninstall system apps. dBrowse gets the needed access through
[Shizuku](https://shizuku.rikka.app/), which runs a tiny helper with the same rights as `adb shell`.
No root is required.

## How removal works

| Browser type | What dBrowse does |
| --- | --- |
| System / built-in | Asks the Shizuku helper to run `pm uninstall --user <you> <package>`. Only your user is affected; the app stays on the read-only system partition, so it is **reversible** (Restore tab, or a factory reset). If the system refuses (some builds answer "only root can delete system app for a particular user"), dBrowse shows the exact output and offers **Disable instead** (`pm disable-user`): the app stops running and can't open links, and **Enable** on the Restore tab turns it back on. Disabling is not removal: the app and its data stay on the device. |
| User-installed | Opens Android's normal uninstall dialog. |
| Shizuku not available | Shows a **Copy adb command** button so you can run the same command from a computer. |

### Safety rules

- The active **WebView provider** (on GrapheneOS: `app.vanadium.webview`) can never be removed; doing so breaks other apps.
- dBrowse, Shizuku and essential system components are refused, both in the UI and inside the privileged helper.
- Removing your **last** browser needs an explicit acknowledgement.
- Every removal needs a confirmation dialog; touches are ignored while another window overlays the app (tapjacking protection).

## Privacy and security

- **No `INTERNET` permission.** The app cannot send data anywhere. No analytics, ads, accounts or tracking.
- **Does not request `QUERY_ALL_PACKAGES`.** A narrow `<queries>` entry means it only sees apps that open web links.
- The only stored data is the list of browsers you removed (for the Restore tab), in app-private storage, excluded from all backups and device transfers (`allowBackup=false`).
- The privileged helper exposes a fixed set of `pm` operations (uninstall, install-existing, disable-user, enable, list packages), validates package names, runs fixed argument vectors (never a shell string) with a timeout, and is only reachable by this app.
- Release builds are minified, log nothing, and omit Google's dependency-metadata blob. Gradle dependencies are pinned with checksums (`gradle/verification-metadata.xml`) and the Gradle wrapper is checksum-pinned.

## Using it

1. Install and start **Shizuku**. On GrapheneOS: Settings → Developer options → enable *Wireless debugging*, then in Shizuku choose *Start via Wireless debugging*. Shizuku must be restarted after each reboot.
2. Open dBrowse and tap **Grant access** in the Shizuku card.
3. Tap **Remove** on a browser and confirm. Use the **Restore** tab to bring back or re-enable anything.

## Building

Requires JDK 17+ and the Android SDK (platform 36).

```bash
./gradlew :app:testDebugUnitTest :app:lintRelease :app:assembleRelease
```

The APK is written to `app/build/outputs/apk/release/app-release.apk`.

### Signing

Without a keystore the release APK is signed with the debug key (fine for trying it out, but you
cannot update it later with a differently signed build). To sign with your own key:

```bash
keytool -genkeypair -keystore dbrowse-release.jks -alias dbrowse -keyalg RSA -keysize 4096 -validity 10000
cp keystore.properties.example keystore.properties   # then fill in the values
```

`keystore.properties` and `*.jks` are git-ignored. CI can use the environment variables
`DBROWSE_KEYSTORE_FILE`, `DBROWSE_KEYSTORE_PASSWORD`, `DBROWSE_KEY_ALIAS` and `DBROWSE_KEY_PASSWORD`.
Keep the same key for every release so updates install over the previous version.

### Tests

`./gradlew :app:testDebugUnitTest` runs unit tests for the policy and helper logic (including real
process spawning with a fake `pm`) and a headless Robolectric UI test that launches the activity.
Robolectric downloads an Android framework jar on first run; set `ROBOLECTRIC_DEPENDENCY_DIR` to a
folder containing it for offline runs.

> Note: the removal path itself (Shizuku + `pm`) can only be exercised on a real device.

## License

Public domain (see `LICENSE`). Uses the Apache-2.0 licensed [Shizuku API](https://github.com/RikkaApps/Shizuku-API).
