# SWIFT 3.2 — Windows PC & Multi-Phone Companion (.NET 8 / WPF)

Desktop companion application for **SWIFT 3.2** redesigned to match the Android SWIFT UI system, powered by **Google Account PKCE OAuth + Firestore Cloud Device Registry**, `0.0.0.0:57420` socket LAN Bridge, **3+ Android phone control**, and local DPAPI encrypted credential storage.

## New & Upgraded Capabilities (3.2.0)
- **Mobile-Matched SWIFT Design System & Motion (`App.xaml`, `Helpers/SwiftMotion.cs`)**: Dark OLED black + Light surface theme switch, Navigation Rail + Drawer mirror (`Home`, `Assistant`, `My SWIFT Devices`, `Library`, `Studio`, `Profile`, `Diagnostics`), living orb avatar, and cubic-bezier page/card animations.
- **Google Account Auth & Multi-Device Sync (`Services/GoogleDesktopAuthService.cs`, `Services/FirestoreSyncClient.cs`)**: Browser PKCE Google Sign-In auto-discovers your Windows PC and all Android phones signed into your SWIFT account with automatic LAN direct upgrade & Firestore Cloud Relay fallback.
- **3+ Android Multi-Phone Matrix (`Services/MultiPhoneManager.cs`)**: Connect, inspect battery/lock/queued status, wake screens, capture screenshots, launch apps, mute audio, and push SHA-256 verified files to Phone 1, Phone 2, Phone 3, or `"all phones"` in parallel with honest per-device reports.
- **60fps Holographic Voice Visualizer (`Controls/VoiceVisualizerControl.cs`)**: Reactive orbital rings & waveform states (`Idle`, `Listening`, `Processing`, `Speaking`, `Error`) with customizable themes (**Orange Holographic**, **Cyan Pulse**, **Emerald Core**, **Violet Arc**).
- **Compact Always-On-Top Floating HUD (`FloatingHudWindow.xaml`)**: Draggable top-of-screen translucent pill showing live connectivity, connected phone count, visualizer orb, and quick command execution while using other Windows apps.
- **Desktop Wallpaper Studio (`Services/DesktopWallpaperService.cs`)**: Procedural holographic wallpaper generator (`Ultron Amber Grid`, `Cyber Horizon`, `Emerald Orbital`, `Violet Core`), custom local image picker, and `Restore Original` via Win32 `SystemParametersInfoW`.
- **Offline Windows Assistant Engine (`Services/OfflineAssistantEngine.cs`)**: Real internet connectivity probe, `"Hey Swift"` / `"Hey Jarvis"` wake normalization, offline file search (`Desktop`/`Documents`/`Downloads`/`Pictures`), local app/volume/media control, Tier-3 safety approvals, optional Ollama (`127.0.0.1:11434`) support, and Windows SAPI voice readback.

## Building `SwiftCompanion.exe` & Installer on Windows
Because this cloud build container runs on Linux without the `.NET 8 Windows Desktop SDK`, compile the Windows `.exe` directly on Windows 10/11:

```powershell
cd windows-companion
.\build-and-publish.ps1
```

Outputs on Windows:
- Portable single-file EXE: `windows-companion\publish\win-x64\SwiftCompanion.exe`
- Optional Windows Installer (with Inno Setup 6): `windows-companion\dist\SwiftCompanionSetup-3.2.0.exe`

> Allow **Private networks** access in Windows Defender Firewall for ports `57420` and `57421`.
