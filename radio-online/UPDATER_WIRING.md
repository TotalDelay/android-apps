# Self-update: what the app must add

The updater code is in `app/src/main/java/com/david/radioonline/update/`
(`Updater`, `UpdateCheck`/`UpdateInfo`, `UpdateResultReceiver`), tests in
`app/src/test/java/com/david/radioonline/update/UpdateCheckTest.kt`.
It uses no extra libraries. Four things to add:

## 1. Manifest permissions (inside `<manifest>`)

```xml
<uses-permission android:name="android.permission.INTERNET" />
<uses-permission android:name="android.permission.REQUEST_INSTALL_PACKAGES" />
```

## 2. Receiver (inside `<application>`)

```xml
<receiver
    android:name=".update.UpdateResultReceiver"
    android:exported="false" />
```

## 3. The one call in MainActivity.onCreate

```kotlin
com.david.radioonline.update.Updater.checkInBackground(this)
```

It returns at once, works on its own thread and checks at most once a day.

## 4. app/build.gradle.kts: release signing and unit tests

At the top of the file:

```kotlin
import java.util.Properties

// Release signing: key and passwords live outside the repo (made by release.sh).
val signingProps = Properties().apply {
    val f = file(System.getProperty("user.home") + "/.config/radio-online/signing.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
```

Inside `android { ... }`:

```kotlin
signingConfigs {
    if (signingProps.getProperty("storeFile") != null) {
        create("release") {
            storeFile = file(signingProps.getProperty("storeFile"))
            storePassword = signingProps.getProperty("storePassword")
            keyAlias = signingProps.getProperty("keyAlias")
            keyPassword = signingProps.getProperty("keyPassword")
        }
    }
}
buildTypes {
    release {
        isMinifyEnabled = false
        signingConfig = signingConfigs.findByName("release")
    }
}
```

In `dependencies { ... }` (for the unit tests):

```kotlin
testImplementation("junit:junit:4.13.2")
```

`versionCode = <number>` and `versionName = "<text>"` must stay as plain literal
lines in `defaultConfig`: release.sh reads them from there. Raise both for every release.

## Releasing

`./release.sh` builds the signed release APK and publishes it to the public repo
TotalDelay/radio-releases as release `v<versionName>`, with the APK and
`latest.json` attached. `./release.sh --dry-run` builds and prepares the files
without publishing. The key is `~/.config/radio-online/release.jks` (outside the
repo, never committed); keep a backup of that folder, since a new key means phones
refuse the update.

## Good to know

- Debug builds and release builds have different signatures. A phone that has a
  debug build installed (for example from Put on my phone) cannot take a release
  update; install a release build once first.
- Silent updates need Android 12 or newer (an app may then update itself without
  asking). The first time, Android still asks David once to allow this app to
  install apps, and may ask to confirm; later updates go in without asking. On
  older Android it asks for every update.
