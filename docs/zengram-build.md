# Building Zengram for Android

`.github/workflows/android.yml` builds the APK on every push to `main` and
keeps it in the run's artifacts. Secrets it needs:

| Secret | What it is |
| --- | --- |
| `ZENGRAM_API_ID`, `ZENGRAM_API_HASH` | from https://my.telegram.org |
| `ZENGRAM_KEYSTORE` | the signing key (PKCS12, alias `zengram`), in base64 |
| `ZENGRAM_KEYSTORE_PASSWORD` | its password |

Locally: Android SDK 36, NDK 27.2.12479018, CMake 3.22.1, JDK 17, all
submodules, then

    ZENGRAM_API_ID=... ZENGRAM_API_HASH=... ./gradlew :TMessagesProj_AppStandalone:assembleAfatStandalone

The version of Zengram is `ZENGRAM_VERSION_*` in `gradle.properties`, the
version of Telegram inside is `APP_VERSION_*` there. Zengram's own code is in
`org.telegram.zengram`; changes in Telegram's files are kept small, so that new
versions of Telegram are easy to merge.

Push messages need a Firebase project: put its `google-services.json` in
`TMessagesProj` and `TMessagesProj_AppStandalone` and set
`KeepAlive.HAS_FIREBASE`. Until then a foreground service keeps the connection.

A release: write `docs/releases/<version>.md`, run "Release draft" with the
number of the finished build, look at the draft and publish it. The file must be
called `Zengram-android.apk`: the site and the app link to it.
