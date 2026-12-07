# Goru Browser (Android)

Goru Browser is an Android WebView browser with up to 10 isolated tabs.

## Download the APK

Every push to `main` starts the **Build Android APK** workflow. Open the repository's [Actions page](https://github.com/gp0501304-sys/WhiteTabsBrowser/actions), choose the latest successful run, and download the `WhiteTabsBrowser-debug-apk` artifact. Extract the ZIP and install `app-debug.apk` on Android. You may need to allow your browser or file manager to install unknown apps.

## Features

- Up to 10 tabs, each assigned its own AndroidX WebKit profile.
- Per-tab JavaScript editor supporting multiple named scripts.
- Individual ON/OFF switch for every script.
- Run enabled scripts manually or autorun enabled scripts after page loads.
- Per-tab and clear-all browsing-data controls.
- Compact address and navigation toolbar.

## Compatibility

Separate cookies and site storage require Android System WebView / Chrome WebView support for AndroidX WebKit multi-profile. The app checks for this feature and does not silently fall back to shared profiles.
