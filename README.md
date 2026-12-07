# WhiteTabs Browser (Android source project)

A clean-white Android WebView browser prototype with up to 10 tabs. Each tab is assigned a distinct AndroidX WebKit multi-profile profile, so cookies and site storage are isolated between tabs. The per-tab **Clear** action asks for confirmation, destroys that tab's WebView, deletes and recreates only that profile, then reloads the current URL.

## Important compatibility note

True cookie isolation requires Android System WebView / Chrome WebView support for `WebViewFeature.MULTI_PROFILE`. The app checks this at startup and refuses to fall back to shared cookies if the feature is unavailable. Update Android System WebView and Chrome on the phone if the app reports that multi-profile is unsupported.

## Build APK

The project is configured to build automatically with GitHub Actions. Open the **Actions** tab in this repository, select the latest **Build Android APK** run, and download the `WhiteTabsBrowser-debug-apk` artifact. Extract the ZIP on your Android phone and install `app-debug.apk`. You may need to allow your browser or file manager to install unknown apps.

## Included

- 10-tab maximum
- Independent named WebView profile for each tab
- Separate cookies and website storage per tab
- Per-tab one-click clear with confirmation
- Address/search bar, back, forward, reload, new tab, close tab
- Remembers tab URLs and active tab across app restarts

## Security / privacy

The browser uses HTTPS for search defaults and does not request location, contacts, microphone, camera, or storage permissions. Websites may still request permissions through WebView; this prototype does not grant those permissions. Downloads, file uploads, pop-up windows, and advanced browser features are not implemented yet.
