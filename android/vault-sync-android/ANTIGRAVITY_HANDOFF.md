# ANTIGRAVITY HANDOFF SPECIFICATION (`agy` / Local Dev Environment Tasks)

> **Scope:** Everything that can be implemented purely in Kotlin/Compose/AndroidX without an Android SDK toolchain, NDK compiler, GitHub access, or physical device has **already been implemented** in this codebase (encryption, explicit `X-Vault-Data-Type` + `X-Ciphertext-SHA256` verification, Gallery quality compression + EXIF stripping + 1 MB chunking, DNS domain sniffer VPN firewall, Per-App rules, T9 dialer, vCard `.vcf` & iCalendar `.ics` codecs, Messenger SMS + isolated AI chats, One UI floating island bar, auto-lock, and `.zkcal.json` bootstrap export).
>
> Below are **ONLY the tasks that genuinely require your local machine, Android SDK/NDK, GitHub repositories, or a real Android device**, ready to execute step-by-step with **Antigravity CLI (`agy`)**.

---

## Task 1 — Gradle Build, SDK Verification & Missing Launcher Icons
**Why it must run locally:** No Android SDK (`compileSdk 35`), Gradle daemon, or Maven Central access exists inside the generation sandbox.

1. Run inside `vault-sync-android/`:
   ```bash
   ./gradlew assembleDebug testDebugUnitTest
   ```
2. Fix any minor Kotlin/Compose API signature warnings against `compileSdk 35` / `compose-bom:2024.10.01`.
3. Generate adaptive launcher icons (`mipmap-anydpi-v26/ic_launcher.xml` + foreground/background vectors) and reference them in `AndroidManifest.xml`.
4. Add `gradlew` / `gradlew.bat` wrapper binaries (`gradle wrapper --gradle-version 8.9`).

---

## Task 2 — Connect & Align Real GitHub Repositories (`jklqw/Drive`, `jklqw/MEMOIR`, `SyncBoard`, `calendar-vault`)
**Why it must run locally:** GitHub repos are private/external and not readable from the sandbox.

### 2.1 `jklqw/Drive` Server Implementation
Implement the exact Blob API contract documented in `AGENT_INTEGRATION_GUIDE.md` Section 4:
- `PUT /api/v1/blobs/:blobId`:
  - Read headers: `X-Vault-Data-Type`, `X-Blob-Kind` (`record|manifest|chunk`), `X-Ciphertext-SHA256`, optional `X-Chunk-Index`, `X-Chunk-Total`, optional `If-Match`.
  - **Mandatory integrity check:** Compute `SHA256(rawRequestBody)`. If it does not equal `X-Ciphertext-SHA256`, reject with `HTTP 422 Unprocessable Entity` (`HASH_MISMATCH`).
  - Persist `dataType`, `blobKind`, `ciphertextSha256`, `etag`, `sizeBytes`, `updatedAt` in DB/sidecar metadata so Drive can show per-type storage usage (`gallery`, `calendar`, `sms`, `aichat`, `memoir`, `syncboard`, `contacts`, `calls`, `bookmarks`) without decrypting anything.
  - Return `ETag` and `X-Server-Signature` (`ECDSA-P256`).
- `GET /api/v1/blobs/:blobId`:
  - Echo `ETag`, `X-Vault-Data-Type`, `X-Ciphertext-SHA256`, and `X-Server-Signature`.
- `GET /api/v1/blobs?prefix=<p>&dataType=<optional>`:
  - Return JSON array including `blobId`, `dataType`, `blobKind`, `ciphertextSha256`, `etag`, `updatedAt`, `sizeBytes`.

### 2.2 `jklqw/MEMOIR` & `SyncBoard` Crypto Alignment
- Verify whether `jklqw/MEMOIR` uses **Argon2id** or **PBKDF2-SHA256**:
  - If `MEMOIR` uses Argon2id, add a zero-tracker JNI Argon2id binding (e.g., `com.lambdapioneer.argon2kt:argon2kt` or native `libargon2` compiled via Android NDK) and implement `MasterKdfProvider` in `core/crypto/ZeroKnowledgeCrypto.kt` with the exact same `(m, t, p)` parameters used by `MEMOIR` and `calendar-vault`.
- Update `calendar-vault/src/adapters/httpDriveAdapter.ts` to send `X-Vault-Data-Type`, `X-Blob-Kind`, and `X-Ciphertext-SHA256` on `PUT` and verify `X-Ciphertext-SHA256` on `GET` so Web and Android share identical server validation.

### 2.3 Website AI Gateway Wiring
- Expose `POST /api/v1/ai/chat` on your website backend (matching Section 4.2 of `AGENT_INTEGRATION_GUIDE.md`) and sign responses with `X-Server-Signature`.

---

## Task 3 — Streaming Hardware Video Transcoding & Large Video (>40 MB) Chunking
**Why it must run locally:** Pure Android `BitmapFactory` handles photo resizing & EXIF stripping cleanly, whereas compressing large MP4/HEVC videos (for `HIGH`/`BALANCED`/`DATA_SAVER` quality presets) requires **AndroidX Media3 Transformer** (hardware `MediaCodec`) or streaming chunk reads from `FileInputStream`.

1. Add `androidx.media3:media3-transformer` (pure AndroidX, 0 trackers) to `app/build.gradle.kts`.
2. In `modules/gallery/GalleryMediaProcessor.kt`, add a `processVideo()` branch that:
   - For `ORIGINAL`: streams chunks directly from `ContentResolver.openInputStream(uri)` in 1 MB windows (avoiding loading >40 MB videos into RAM) and computes incremental SHA-256 + per-chunk AES-256-GCM encryption.
   - For `HIGH` (1080p), `BALANCED` (720p), `DATA_SAVER` (480p): transcodes via `Media3 Transformer` before streaming into 1 MB encrypted chunks.
3. Add a full-screen zoomable Gallery Lightbox / Video Player (reassembling encrypted chunks from Drive on demand into a temporary in-memory `MediaDataSource`).

---

## Task 4 — Optional Deep Open-Source Component Adoption (Fossify Suite / Silence / NetGuard)
We already implemented pure-Kotlin versions of T9 matching, vCard `.vcf`, iCalendar `.ics`, DNS query sniffing, and Per-App firewall allowlisting directly in this project. If you want full carrier-grade replacements for stock OS apps, Antigravity can pull specific Apache-2.0 / GPL-3.0 modules locally from these trusted open-source repos:

| Feature Area | Recommended Open-Source Reference | Specific Capability to Port Locally |
|---|---|---|
| **In-Call Audio / Bluetooth / Dual-SIM UI** | `FossifyOrg/Phone` | Full `CallAudioState` routing (Speaker / Earpiece / Bluetooth / Mute / Hold / DTMF keypad during live call) inside `VaultInCallService.kt` |
| **MMS Binary Parsing & Group SMS** | `FossifyOrg/Messages` or `SilenceIM/Silence` | Full PDU/MMS attachment extraction (`MmsWapPushReceiver.kt`) + Signal-style Axolotl/Double-Ratchet key exchange over SMS (upgrading our static-secret `[ZK1]` scheme to Forward-Secret ratchet) |
| **Full Gallery Viewer & Subsampling** | `FossifyOrg/Gallery` | `SubsamplingScaleImageView` + EXIF orientation matrix rotation (`androidx.exifinterface:exifinterface`) before Bitmap scaling |
| **Local Forwarding VPN (Optional Selective Proxy)** | `M66B/NetGuard` | Native C (`tun2socks` / `netguard.c` via NDK) ONLY if you later want `ALL_APPS` mode to *forward* allowed traffic through the VPN instead of `excludeRoute` / `addDisallowedApplication` |

*(Note on licensing: `FossifyOrg/*` and `M66B/NetGuard` are GPL-3.0; if keeping this app personal/private or GPL-3.0, direct porting is fine. For closed-source distribution, re-implement cleanly from specs.)*

---

## Task 5 — Production Keystore, TLS SPKI Pinning & Live Tracker Audit on Physical Device
**Why it must run locally:** Requires your production server certificate, private signing key, and a physical Android device/emulator.

1. Extract your server's real TLS SPKI SHA-256 pin:
   ```bash
   openssl x509 -in fullchain.pem -pubkey -noout      | openssl pkey -pubin -outform der      | openssl dgst -sha256 -binary      | openssl enc -base64
   ```
2. Generate ECDSA-P256 server signing keypair:
   ```bash
   openssl ecparam -name prime256v1 -genkey -noout -out server_priv.pem
   openssl ec -in server_priv.pem -pubout -outform DER | base64 -w0
   ```
3. Paste the SPKI pin into `app/src/main/res/xml/network_security_config.xml` and default `AllowedServerConfig.kt`.
4. Build release APK (`./gradlew assembleRelease`) and run:
   - **Static Tracker Scan:** `exodus-standalone` / ClassyShark3xodus -> verify **0 trackers, 0 telemetry SDKs**.
   - **Dynamic Network Audit:** Install **PCAPdroid** (non-root VPN capture) or run `tcpdump` on a test Wi-Fi hotspot -> verify **0 packets** in offline mode, and **100% of packets exclusively to your allowlisted server IP** during Drive sync & AI chat.
   - **Integrity Fault Injection Test:** Flip 1 byte of a blob on the Drive server -> run Sync on Android -> verify client raises `CORRUPT_BLOB` / `MANIFEST_HASH_MISMATCH` and refuses to decrypt or overwrite local data.

---

## UI Overhaul Sync Note (Phases 1–3 Completed)
- **Completed & Git-committed:**
  1. Phase 1: Bottom Morphing Island (`FloatingIslandBar.kt`), 3-level `VaultNavState`, IME auto-hide, swipe-down to Overview, and `BackHandler` integration.
  2. Phase 2: Google-style top-right Account Avatar (`TopAccountBar.kt`), Multi-Server Account Switcher (`AccountMenuDialog.kt` + `AccountProfileStore.kt`), and dedicated `SettingsScreen.kt` (Firewall, DNS Log, Server/AI Policy, Auto-Lock, Gallery Privacy).
  3. Phase 3: Editable Overview Dashboard (`OverviewScreen.kt`, `OverviewGadgetModels.kt`, `DashboardPrefsStore.kt`) with 10 live gadgets (`Clock & Calendar`, `Vault Storage`, `Resource & Firewall Monitor`, `Gallery Spotlight`, `Sync Status`, `Calls & Messages Pulse`, `Quick Note`, `AI Quick Prompt`, `Security Shield`, `Pinned Bookmarks`), 2-column Bento grid, Edit Mode (`1×1`/`2×1`/`2×2`), Gadget Catalog, and Privacy Blur mask.
- **Local Verification:** Run `./gradlew assembleDebug testDebugUnitTest` — new unit tests in `CoreCodecsTest.kt` cover `VaultNavState`, `AccountProfileLogic`, and `OverviewDashboardConfig`.
- **Next Pending UI Phases:** Phase 4 (Drive File Manager), Phase 5 (Messages / `FossifyOrg/Messages` patterns), Phase 6 (Phone / `FossifyOrg/Phone` patterns), Phase 7 (Workspace Hub), Phase 8 (Theme Polish & Audit).

### UI Overhaul Sync Note (Phases 4–6 Completed)
- **Phase 4 (Drive File Manager):** Added encrypted folder CRUD (`kind="drive_folder"` inside `syncboard` namespace), breadcrumbs, List/Grid toggle, sort/filter, multi-select Move/Rename/Export/Delete (tombstone), inline preview, 3-column Gallery lightbox, and transfer log (`DriveFileModels.kt`, `ui/screens/drive/*`).
- **Phase 5 (Messages / `FossifyOrg/Messages` patterns):** Modularized `MessengerScreen.kt` (76 KB -> `ui/screens/messages/*`), added English/Persian one-tap OTP extractor, Pin/Archive/Unread + swipe gestures, Dual-SIM `SubscriptionManager` selector in `SmsVaultManager`, scheduled SMS queue, in-thread search, and dedicated AI quick-start hub.
- **Phase 6 (Phone / `FossifyOrg/Phone` patterns):** Modularized `PhoneScreen.kt` (`ui/screens/phone/*`), added consecutive call collapsing `(count)`, `All|Missed|In|Out` filters, alphabetical contacts with star favorites, `Favs` 2-column speed-dial tab, and Contact Detail Dialog with direct Call & SMS jump.
- **Next Pending UI Phases:** Phase 7 (Workspace Hub: Notes, SyncBoard, Calendar, Bookmarks) & Phase 8 (Theme Modes Light/Dark/AMOLED, Final Polish & Audit).

### UI Overhaul Sync Note (Phases 7–8 Completed — ALL 8 PHASES DONE)
- **Phase 7 (Workspace Hub):** Upgraded `NotesScreen.kt` + `WorkspaceModels.kt` with interactive 7-column Calendar Month Grid + Day Agenda + `.ics` export, SyncBoard inline Markdown Preview, Memoir mood chips, and tag-filtered Bookmarks with one-tap URL copy.
- **Phase 8 (Theme Modes & Final Audit):** Upgraded `Theme.kt` with `VaultThemeMode` (`AMOLED`, `DARK`, `LIGHT`) persisted via `AllowedServerConfig.themeMode` and selectable in `SettingsScreen.kt`. Added unit tests for all 8 phases in `CoreCodecsTest.kt`.
- **Ready for local Gradle build:** Run `./gradlew assembleDebug testDebugUnitTest` on your machine.

### UI Overhaul Sync Note (Phases 9–10 Completed)
- **Phase 9 (Hardware Telemetry & Sensors):** Added `core/sensors/SystemTelemetryCollector.kt` (CPU per-core cpufreq + sparkline, GPU renderer/sysfs + Choreographer FPS/frame-time, Battery/Thermal, live TrafficStats Network Speed) and `core/sensors/DeviceSensorHub.kt` (Compass with wrap-safe low-pass azimuth, Gyroscope + interactive Bubble Level, Accelerometer/Light/Barometer/Proximity).
- **Phase 10 (Touch Drag & Resize Bento Grid):** Replaced button-based reordering with `ui/screens/overview/DraggableBentoGrid.kt` — long-press any widget or drag top grip in Edit mode to reorder by hand, and drag the bottom-right corner handle with live ghost outline snapping between `1×1`, `2×1`, `1×2`, and `2×2`.
- **Next Pending UI Phases:** Phase 11 (Full Samsung One UI Phone App) & Phase 12 (Remove Separate AI Part from Messages).

### UI Overhaul Sync Note (Phases 11–12 Completed — ALL 12 PHASES DONE)
- **Phase 11 (Full Samsung One UI Phone App):** Bottom island uses exact Samsung order (`Keypad | Recents | Contacts`). Added `PhoneKeypadOneUi.kt` (T9 bar, `+ Add to contacts` saving encrypted via `ContactsSyncCollector.addLocalContact`, Speed Dial 2–9 long-press), `PhoneRecentsOneUi.kt` (date-grouped cards, inline expandable `Call | Message | Copy | Info` drawer, swipe right-to-call / left-to-SMS), and `PhoneContactsOneUi.kt` (`My profile` + `Favorites` card + expandable rows + right-edge interactive A–Z quick scrubber).
- **Phase 12 (Unified Messages Without Separate AI Section):** Removed the separate `AI` tab, quick-model bar, `AI` row badges, and split `AI Models` / `Contacts` headers. Bottom island is now `All | Unread | Archive` with all contacts and model threads unified seamlessly in one chronological inbox.

### Android Home Launcher Sync Note (Phases 13–15 Completed)
- **Phase 13 (Home Launcher & Dual-Mode Lock):** Registered `CATEGORY_HOME` + `QUERY_ALL_PACKAGES` in `AndroidManifest.xml`, enabled `windowShowWallpaper="true"` + `VaultThemeMode.WALLPAPER` frosted glass palette, added `ROLE_HOME` onboarding/settings control, dynamic `FLAG_SECURE` toggling, and Dual-Mode Lock (`QuickUnlockDialog`) so everyday apps & hardware widgets remain usable while encrypted vault data stays locked.
- **Phase 14 (LauncherApps Engine & App Drawer):** Added `InstalledAppsRepository.kt` (multi-profile `LauncherApps`, live install/remove listener, LRU `ImageBitmap` cache, App Shortcuts, local launch stats) and `AppDrawerScreen.kt` (4/5-col grid, A–Z scrubber, search-to-launch, Long-Press Pin/Firewall/Info/Uninstall).
- **Phase 15 (Multi-Page Home, Pinned Apps & Folders):** Upgraded `OverviewScreen.kt` to a `HorizontalPager` combining Page 0 (Draggable Bento Dashboard) with customizable App Pages (`HomeAppPagesView.kt`) featuring pinned apps, One UI 2×2 folder previews, folder modals, and a quick App Drawer button + swipe-up gesture on `FloatingIslandBar`.
- **Next Pending Launcher Phases:** Phase 16 (Universal Spotlight Search & Gestures), Phase 17 (Encrypted Hidden Apps & App Lock), Phase 18 (`AppWidgetHost` & Encrypted Layout Backup).

### Android Home Launcher Sync Note (Phases 16–18 Completed — ALL 18 PHASES DONE)
- **Phase 16 (Zero-Knowledge Spotlight & Gestures):** Added `UniversalSearchEngine.kt` (safe arithmetic calculator, domain/URL launcher, quick system commands, vault-gated encrypted search) and `LauncherSearchSheet.kt`, wired to the top bar search icon, swipe-down header gesture (`SEARCH | NOTIFICATIONS`), and double-tap header gesture (`LOCK_VAULT | SEARCH | NONE`).
- **Phase 17 (Launcher Privacy Suite):** Added `LauncherPrivacyModels.kt` + `LauncherPrivacyStore.kt` (Stealth Hidden Apps that vanish when Vault is locked, Per-App Vault Lock gating via `QuickUnlockDialog`) and optional RAM-only `VaultNotificationListenerService` for local Notification Dots & latest title preview on long-press.
- **Phase 18 (`AppWidgetHost` & Encrypted Layout Backup):** Added `VaultAppWidgetManager.kt` + `AndroidWidgetsHostSection.kt` to host real Android system/third-party widgets directly on Overview with Edit-mode height resizing & removal, plus `LauncherBackupCodec.kt` encrypting the full launcher layout (`launcher_layout_v1`) into `EncryptedVaultDb` for Drive sync & `.zkcal.json` restore.
- **Local Verification:** Run `./gradlew assembleDebug testDebugUnitTest` and test setting VaultSync as Default Home App (`Settings -> Default Home Launcher`).

### Android Home Launcher Pro Sync Note (Phases 19–21 Completed — ALL 21 PHASES DONE)
- **Phase 19 (Drag-and-Drop Home Grid & Pinch-In Page Manager):** Added direct Organize-mode finger drag on `HomeAppPagesView.kt` (drop on center of another app -> auto-creates One UI Folder; drop on folder -> moves inside; drop on edge -> live animated reorder) plus 2-finger Pinch-In & page-dot tap opening `HomePageManagerDialog.kt` (jump, rename, reorder, add/delete pages).
- **Phase 20 (Custom Icon Shapes, Wallpaper Scrim Slider & Hybrid Dock):** Added `LauncherIconShape` (`Squircle | Circle | Rounded | Leaf`) applied everywhere, dynamic `wallpaperScrimAlpha` slider in `VaultSyncTheme` + `SettingsScreen`, and `VaultDockMode.HYBRID_DOCK` in `FloatingIslandBar.kt` (4 customizable app icons + `VS` Vault switcher + App Drawer + horizontal swipe toggle), all backed up encrypted in `LauncherBackupCodec`.
- **Phase 21 (Deep Static Call-Site Audit & Unit Tests):** Verified all Kotlin files, XML manifests, and Compose call-site parameter bindings; added unit tests in `CoreCodecsTest.kt`.

### Android Home Launcher Ultra Sync Note (Phases 22–24 Completed — ALL 24 PHASES DONE)
- **Phase 22 (Material You Dynamic Accents & Now Bar):** Added 6 Accent Presets including Android 12+ `DYNAMIC_WALLPAPER` Material You extraction (`Theme.kt`), plus `NowBarPill.kt` + `LiveMediaController` showing live calls, Pomodoro focus countdowns, playing music (with animated equalizer & transport controls), and active Vault sync above the Bottom Island.
- **Phase 23 (Smart App Categories & 20 Built-in Bento Gadgets):** Added 100% local `AppCategoryEngine` category pills (`All | Social | Media | Work | Tools | Games | System`) in `AppDrawerScreen`, built-in Focus/Pomodoro engine, native Torch/Audio/Ringer controls (`DeviceQuickControls`), and 3 new Bento widgets (`FOCUS_TIMER`, `MEDIA_PLAYER`, `QUICK_CONTROLS`).
- **Phase 24 (One UI Edge Quick Panel & Glassmorphic Polish):** Added `EdgeQuickPanelOverlay` (pull from right edge for Quick Apps, Torch/VPN/Focus/Audio/Volume Slider, and zero-disk volatile RAM Clipboard), glassmorphic gradient strokes, and ambient accent aura.

### Ultra V2 Sync Note (Phases 25–28 Completed — ALL 28 PHASES DONE)
- **Biometric / Passkey & Screen-Off Lock:** `BiometricPasskeyStore` wraps the passphrase inside `AndroidKeyStore` AES-256-GCM; `MainActivity` locks only on `ACTION_SCREEN_OFF` and auto-unlocks seamlessly on `ACTION_USER_PRESENT` (after unlocking phone with fingerprint/passkey).
- **Hybrid Dock Fix:** Pinning an app immediately switches to `HYBRID_DOCK`, refreshes via `dockVersionNonce`, and supports long-press unpin directly on the dock.
- **UI Streamlining:** Top Account Bar now appears exclusively in Drive (`SamsungMyFilesView`). Bottom bar is `Phone | Messages | Calendar | Drive` (with Notes/Memoir/Board/Links as Calendar sub-tabs). Clock removed from default dashboard; CPU/GPU/RAM/Compass/Gyro are compact 1×1 with all small sensors unified in `SENSOR_SUITE`.
- **Smart App Drawer & Action Sheet:** `ModernAppActionSheet` replaces old text dialogs; `SmartAppOrganizer` powers `Brands`, `Huffman` (real binary Huffman prefix tree), `26 A–Z`, and `Grid` modes.
- **Samsung My Files & Local Storage:** Drive now opens into a Samsung One UI 7 My Files hub with direct browsing of `/storage/emulated/0`, `FileProvider` viewing, and 1-tap `Encrypt → Vault`.
