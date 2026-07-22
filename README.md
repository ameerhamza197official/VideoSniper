# VideoSniper — Universal Floating Video Downloader

A production-ready, ultra-lightweight native Android app (Kotlin) that detects active video playback across **8 platforms**, shows a draggable floating button, and saves content directly to your chosen folder — zero re-encoding, zero quality loss.

---

## Supported Platforms

| Platform | Feature | Method |
|---|---|---|
| **YouTube** | Download videos | CDN URL via accessibility node tree |
| **Instagram** | Download Reels / videos | `cdninstagram.com` / `fbcdn.net` URL detection |
| **TikTok** | Download videos | `tiktokcdn.com` URL detection |
| **Amazon Shopping** | Download product videos | CloudFront / Akamai CDN detection |
| **Chrome** | Download any video (Amazon web, etc.) | CDN URL pattern scan |
| **Facebook** | Download Reels & videos | `fbcdn.net` / `video.facebook.com` URL detection |
| **WhatsApp** | Save statuses (images + videos) | File copy from `.Statuses/` — zero network needed |
| **WhatsApp Business** | Save statuses | Same as WhatsApp |

---

## Architecture Overview

```
VideoSniperApp (Application)
│
├── MainActivity                    ← Material Design 3 settings dashboard
│   ├── Permission cards            ← Overlay + Accessibility grant flows
│   ├── Master toggle switch        ← Enable/disable entire engine
│   ├── Download folder picker      ← SAF-based (YouTube, TikTok, FB, etc.)
│   ├── WhatsApp folder picker      ← SAF fallback for .Statuses/ on restricted ROMs
│   └── RecyclerView download log   ← Capped at 50 entries
│
├── VideoSnifferService (AccessibilityService)
│   ├── Watches 11 target packages  ← Zero overhead on everything else
│   ├── 200ms per-package debounce  ← Prevents event floods
│   ├── Video path → VideoDetector  ← YouTube, Instagram, TikTok, Facebook, Amazon, Chrome
│   └── WhatsApp path → WhatsAppStatusHelper.isStatusViewerOpen()
│
├── VideoDetector (stateless)
│   ├── detectYouTube()
│   ├── detectInstagram()
│   ├── detectTikTok()
│   ├── detectAmazon()
│   ├── detectFacebook()            ← NEW: fbcdn.net HLS + Reels player detection
│   └── detectChrome()
│
├── WhatsAppStatusHelper            ← NEW: WhatsApp / WA Business status handler
│   ├── isStatusViewerOpen()        ← Detects status_progress_bar / status_video_player nodes
│   ├── findNewestStatusFile()      ← Picks most-recently-modified file in .Statuses/
│   └── copyCurrentStatus()         ← Streams file to SAF directory, no network
│
├── FloatingButtonManager (WindowManager overlay)
│   ├── showForVideo(url)           ← Mode A: stream-download with ⬇ icon
│   ├── showForWhatsAppStatus(pkg)  ← Mode B: file-copy with 💾 icon
│   ├── Draggable + snap-to-edge
│   └── Entrance / dismiss animation
│
├── DownloaderUtil (OkHttp)
│   ├── HLS (.m3u8) highest-variant picker
│   ├── DASH (.mpd) passthrough
│   ├── Direct MP4 / WebM stream
│   └── 8 MB streaming buffer → SAF write, zero temp file
│
├── PreferencesManager
│   ├── serviceEnabled
│   ├── downloadDirectoryUri        ← General download folder
│   └── whatsAppStatusDirUri        ← SAF fallback for WhatsApp .Statuses/
│
└── Supporting: DownloadLogAdapter, BootReceiver, DownloadReceiver, VideoSniperApp
```

---

## Project Structure

```
android-video-downloader/
├── app/
│   ├── build.gradle
│   ├── proguard-rules.pro
│   └── src/main/
│       ├── AndroidManifest.xml
│       ├── java/com/videosniper/downloader/
│       │   ├── VideoSniperApp.kt
│       │   ├── MainActivity.kt
│       │   ├── VideoSnifferService.kt       ← Core AccessibilityService
│       │   ├── FloatingButtonManager.kt     ← Dual-mode overlay FAB
│       │   ├── DownloaderUtil.kt            ← OkHttp streaming engine
│       │   ├── VideoDetector.kt             ← Platform URL heuristics (incl. Facebook)
│       │   ├── WhatsAppStatusHelper.kt      ← WhatsApp status copy engine (NEW)
│       │   ├── PreferencesManager.kt
│       │   ├── DownloadLogAdapter.kt
│       │   ├── DownloadLogEntry.kt
│       │   ├── DownloadReceiver.kt
│       │   └── BootReceiver.kt
│       └── res/
│           ├── layout/
│           │   ├── activity_main.xml        ← Includes WhatsApp SAF card (NEW)
│           │   ├── overlay_floating_button.xml
│           │   └── item_download_log.xml
│           ├── drawable/
│           │   ├── ic_download.xml
│           │   ├── ic_save_status.xml       ← NEW (WhatsApp mode FAB icon)
│           │   ├── ic_whatsapp.xml          ← NEW (dashboard card icon)
│           │   ├── ic_downloading.xml
│           │   ├── ic_check_circle.xml
│           │   ├── ic_error_circle.xml
│           │   ├── ic_chevron_right.xml
│           │   ├── ic_folder.xml
│           │   ├── ic_video_download.xml
│           │   └── bg_badge.xml
│           ├── values/
│           │   ├── strings.xml              ← All Facebook + WhatsApp strings added
│           │   ├── colors.xml
│           │   └── themes.xml
│           ├── values-night/themes.xml
│           └── xml/
│               ├── accessibility_service_config.xml  ← Updated: 11 packages
│               ├── backup_rules.xml
│               └── data_extraction_rules.xml
├── build.gradle
├── settings.gradle
├── gradle.properties
└── gradle/wrapper/gradle-wrapper.properties
```

---

## Setup Instructions

### 1. Open in Android Studio
- **File → Open** → select the `android-video-downloader/` folder
- Wait for Gradle sync (downloads ~200 MB of dependencies first time)

### 2. Grant Permissions (first launch)

| Step | Permission | Where |
|---|---|---|
| 1 | Draw Over Apps | Tap the Overlay card → Settings |
| 2 | Accessibility Service | Tap the A11y card → enable "VideoSniper — Video Detector" |
| 3 | Choose Download Folder | Tap "Choose Folder" → pick any directory |
| 4 (optional) | WhatsApp Statuses Folder | Only needed on custom ROMs — tap "Set WhatsApp Folder" → navigate to `.Statuses/` |

### 3. Enable & Use
1. Toggle **"Enable Sniffing Engine"** ON
2. Open any supported app and play a video / view a WhatsApp status
3. The floating button appears:
   - **⬇ icon** for videos (YouTube, TikTok, Instagram, Facebook, Amazon, Chrome)
   - **💾 icon** for WhatsApp statuses
4. Tap it — saved instantly to your folder

### 4. Build Release APK

```bash
# From the android-video-downloader/ directory:
./gradlew assembleRelease
```

Unsigned output: `app/build/outputs/apk/release/app-release-unsigned.apk`

To sign it, add your keystore to `app/build.gradle`:

```groovy
android {
    signingConfigs {
        release {
            storeFile     file("my-release-key.jks")
            storePassword "your_store_password"
            keyAlias      "your_key_alias"
            keyPassword   "your_key_password"
        }
    }
    buildTypes {
        release {
            signingConfig signingConfigs.release
            // ... existing config
        }
    }
}
```

Then run:

```bash
./gradlew assembleRelease
# Signed APK: app/build/outputs/apk/release/app-release.apk
```

---

## WhatsApp Status — How It Works

```
User opens WhatsApp → taps a contact's status → video/image plays
        ↓
VideoSnifferService detects com.whatsapp accessibility event
        ↓
WhatsAppStatusHelper.isStatusViewerOpen()
  → looks for: com.whatsapp:id/status_progress_bar
               com.whatsapp:id/status_video_player
               com.whatsapp:id/status_image
        ↓ (found)
FloatingButtonManager.showForWhatsAppStatus() — shows 💾 button
        ↓ (tapped)
WhatsAppStatusHelper.findNewestStatusFile()
  • Android ≤ 9:  /sdcard/WhatsApp/Media/.Statuses/
  • Android 10+:  /sdcard/Android/media/com.whatsapp/WhatsApp/Media/.Statuses/
  → picks the most recently modified file (the one currently on screen)
        ↓
Byte-stream copy to SAF output directory
No network request — 100% local file copy
```

**WhatsApp Business** uses the same flow, substituting `com.whatsapp.w4b` and the path
`/sdcard/Android/media/com.whatsapp.w4b/WhatsApp Business/Media/.Statuses/`.

---

## Facebook — How It Works

```
User opens Facebook → Reels tab or video post plays
        ↓
VideoSnifferService detects com.facebook.katana / com.facebook.lite event
        ↓
VideoDetector.detectFacebook()
  1. Scan node tree for fbcdn.net URLs (direct MP4 or HLS)
  2. Check for com.facebook.katana:id/video_player / reel_player being visible
        ↓ (URL found)
FloatingButtonManager.showForVideo(url) — shows ⬇ button
        ↓ (tapped)
DownloaderUtil.downloadVideo()
  → HEAD request to resolve CDN redirect
  → HLS: parse .m3u8 → pick highest-bandwidth variant
  → Stream raw bytes → SAF write
```

---

## Performance Characteristics

| Metric | Value |
|---|---|
| RAM (idle, 11 packages watched) | < 5 MB |
| CPU (idle) | ~0% — event-driven, no polling |
| CPU (active detection) | < 1% — 200ms debounce + BFS depth-8 bounded |
| Download speed | Network / storage limited (8 MB streaming buffer) |
| Battery impact | Negligible — wakes only on target-app accessibility events |

---

## Key Design Decisions

| Decision | Rationale |
|---|---|
| AccessibilityService (not VPN/proxy) | No root, no cert-pinning bypass, no system-wide packet capture |
| OkHttp (not DownloadManager) | Custom CDN headers, HLS variant selection, direct SAF write |
| SAF for all file writes | Works on all API levels; survives reboots; user controls location |
| File copy for WhatsApp | Statuses are already on-disk — zero network, instant save |
| Per-package debounce | Prevents CPU flooding when apps rapidly fire content-change events |
| AtomicBoolean / AtomicReference | Thread-safe shared state without lock overhead or deadlocks |

---

## Known Limitations

| Platform | Limitation |
|---|---|
| YouTube | `videoplayback` URLs are session-scoped and may expire in ~1 min. For persistent links, a future version should use yt-dlp via JNI. |
| Facebook | Some videos use token-scoped CDN URLs — download within ~60s of detection. Widevine DRM content is not downloadable. |
| Instagram | Same token-scoped caveat as Facebook (same Meta CDN). |
| WhatsApp | Status must be **viewed first** (tapped) — not just visible in the thumbnail list — before it appears in `.Statuses/`. |
| Amazon Prime Video | DRM (Widevine L1/L3) encrypted streams cannot be decrypted. Free product demo videos work fine. |
| DASH muxing | Video and audio tracks are separate in DASH. Future: mux with `MediaMuxer` post-download. |

---

## License

MIT — use responsibly and in accordance with each platform's Terms of Service.
