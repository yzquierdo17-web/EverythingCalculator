# Everything Calculator for Android

The full Everything Calculator as a native Android app. It works offline (fonts load from the web when you're online and fall back to the system font otherwise).

## What's in the app
- All 20 calculator tabs, bundled inside the app (`app/src/main/assets/index.html`)
- **Floating calculator**: tap **Float** on the Scientific tab or the home-screen widget. A draggable bubble stays over other apps; tap it to open a compact calculator and again to hide it. Turn it off from its notification.
- **Home-screen widget** with one-tap buttons for Scientific, Graph, Convert, Algebra, Precision and Float
- **App shortcuts**: long-press the app icon for Graph, Convert, Precision lab and Worksheets
- **Quick Settings tiles**: add *Calculator* and *Floating calc* from the edit menu of your notification shade
- **Camera maths**: tap **Scan** on the Scientific tab and photograph a written sum or a receipt. Text is read on the phone (Google ML Kit), nothing is uploaded
- **Live exchange rates** on the Finance tab (ExchangeRate-API, refreshed hourly)
- **Voice input**: tap the microphone in the search bar and ask, e.g. “18 percent of 240”
- **Haptic key clicks**: turn on *Vibrate on key press* in Settings
- Light and dark mode follow your phone; the back button moves between tabs

## Results broadcast (for launchers and notch apps)
Every time you press = the app sends the broadcast `com.everything.calculator.RESULT` with the extras `expression` and `result` (both strings). A launcher such as Horizon can register a receiver for it at runtime to show the latest result in its notch:

```kotlin
val filter = IntentFilter("com.everything.calculator.RESULT")
ContextCompat.registerReceiver(context, object : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        showInNotch(i.getStringExtra("expression"), i.getStringExtra("result"))
    }
}, filter, ContextCompat.RECEIVER_EXPORTED)
```

## Updates
- **App updates:** every push to `main` builds a signed APK and publishes it as a GitHub release (v1.N). The app checks for new releases when it opens (each time you open or return to it, at most every 30 minutes, or tap **Check for updates** in Settings) and offers a one-tap download and install.
- **Calculator updates without reinstalling:** the app also downloads the newest `app/src/main/assets/index.html` from this repository and uses it the next time it opens. Each page carries a `calc-build` number; the higher number wins, so a newer APK always beats an older download.
- **Signing:** releases are signed with the permanent key stored in the `SIGNING_KEYSTORE` and `SIGNING_PASSWORD` repository secrets, so each version installs over the last and keeps your data. Without those secrets the build still runs but skips publishing a release.

## Build an APK with GitHub (no computer setup)
1. Create a new repository on GitHub and upload everything in this folder (keep the `.github` folder).
2. Open the **Actions** tab. The **Build APK** workflow runs on every push (or press **Run workflow**).
3. When it finishes, open the run and download **EverythingCalculator-apk**. Unzip it and install `app-release.apk` on your phone (allow installs from your browser or file manager when asked).

## Build with Android Studio
Open this folder in Android Studio (Ladybug or newer), let it sync, then **Run** on your phone or use **Build > Build APK(s)**.

## Updating the calculator
Replace `app/src/main/assets/index.html` with the newest version of the page and rebuild.

## Before publishing to the Play Store
The release build is signed with the debug key so it installs directly. Create your own signing key in Android Studio (**Build > Generate Signed App Bundle**) before publishing.
