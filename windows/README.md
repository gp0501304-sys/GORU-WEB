# GORU WEB for Windows

The Windows edition uses Microsoft Edge WebView2, a lightweight Chromium-based browser engine. It does not bundle the full Google Chrome browser.

## Current starter features
- Windows 10 and Windows 11 (64-bit)
- Chromium-based rendering through WebView2
- Up to 100 open tabs
- Separate WebView2 user-data folder for each tab profile
- Address/search bar, back, forward, refresh, and new tab
- Per-tab JavaScript manager: add/edit/delete, enable/disable, run selected or enabled scripts, and optional autorun after page load
- AUTO+ multi-point desktop clicker: screen-coordinate capture, per-point delay, repeat/stop, JSON import/export
- Per-tab script storage in the user's local application data
- Self-contained .NET publish and Inno Setup installer workflow

The installer includes Microsoft's WebView2 Evergreen Runtime bootstrapper. The runtime is installed by the setup process if needed.

## Build
Run the **GORU WEB Windows Build** workflow from GitHub Actions, or locally on Windows:

```powershell
dotnet publish windows/GoruWeb.Windows/GoruWeb.Windows.csproj -c Release -r win-x64 --self-contained true -p:PublishSingleFile=true -p:IncludeNativeLibrariesForSelfExtract=true -o publish
```

This is the initial Windows desktop port. Android-only tools and Firebase/admin workflows are not included in this starter build.
