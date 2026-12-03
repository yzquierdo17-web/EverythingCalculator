# Everything Calculator for Android

The full Everything Calculator as a native Android app. It works offline (fonts load from the web when you're online and fall back to the system font otherwise).

## What's in the app
- All 20 calculator tabs, bundled inside the app (`app/src/main/assets/index.html`)
- **Floating calculator**: tap **Float** on the Scientific tab or the home-screen widget. A draggable bubble stays over other apps; tap it to open a compact calculator and again to hide it. Turn it off from its notification.
- **Home-screen widget** with one-tap buttons for Scientific, Graph, Convert, Algebra, Precision and Float
- **App shortcuts**: long-press the app icon for Graph, Convert, Precision lab and Worksheets
- Light and dark mode follow your phone; the back button moves between tabs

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
