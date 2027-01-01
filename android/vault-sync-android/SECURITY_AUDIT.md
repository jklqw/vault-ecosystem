# Security, Integrity & Zero-Tracker Verification Guide

## 1. Zero-Tracker Static Audit (Exodus Privacy / ClassyShark3xodus)
- `app/build.gradle.kts` imports **only** `androidx.*` and `org.jetbrains.kotlinx:kotlinx-coroutines-android`.
- Zero Play Services, zero Firebase, zero Analytics, zero Crashlytics, zero Ads, zero third-party networking SDKs.
- `android:allowBackup="false"`, `backup_rules.xml`, `data_extraction_rules.xml`, and `FLAG_SECURE` prevent OS cloud backup and screen capture of decrypted contents.

## 2. End-to-End Integrity & Data-Type Verification
1. **Phone-side encryption first:** Plaintext never leaves `ZeroKnowledgeCrypto`.
2. **Explicit `X-Vault-Data-Type`:** Server knows the module category (`gallery`, `calendar`, `contacts`, `sms`, `aichat`, `calls`, `bookmarks`, `memoir`, `syncboard`) for storage management without learning any content.
3. **Triple Integrity Check:**
   - Upload: client sends `X-Ciphertext-SHA256 = SHA256(wireBytes)`; server verifies before persisting (`422` on mismatch).
   - Download: client verifies `SHA256(downloadedBytes) == X-Ciphertext-SHA256` AND against encrypted `manifest.enc` entry hash before decrypting.
   - Decryption: AES-256-GCM 128-bit auth tag + AAD (`v1|<namespace>|<id>`) + `envelope.ciphertextSha256` verification.

## 3. Live Network & DNS Firewall Verification (PCAPdroid / NetGuard)
- Enable **VaultSync VpnService Firewall** (tab **Drive**).
- Blocked UDP:53 DNS lookups are parsed via `IpPacketParser` (RFC 1035) and logged with the exact blocked domain name in `TrafficAuditLog`.
- Outbound Drive & Website AI sockets bypass the local TUN sink **only** after `VaultFirewallVpnService.protectIfAllowed()` confirms IP allowlist match, followed by TLS SPKI SHA-256 pinning and `X-Server-Signature` verification.

## 4. Android Home Launcher Privacy Guarantees
- `QUERY_ALL_PACKAGES` is used exclusively on-device inside `InstalledAppsRepository` to render the App Drawer and never leaves the phone.
- `VaultNotificationListenerService` is strictly opt-in and RAM-only (`MutableStateFlow`); notification titles are never persisted to SQLite, SharedPreferences, or transmitted over any network.
- Dual-Mode Lock dynamically enables `FLAG_SECURE` whenever the Vault is unlocked and hides all Stealth Hidden Apps and encrypted Vault records from Spotlight Search and App Drawer whenever the Vault is locked.
