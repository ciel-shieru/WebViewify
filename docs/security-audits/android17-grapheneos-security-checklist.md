# Android 17 / GrapheneOS App Security & Hardening Checklist

Actionable, in‑depth hardening reference for apps targeting **Android 17 (API 37) / AOSP** and **GrapheneOS**, with **no dependency on Google Play Services (GMS)**. Each item is technical and self‑contained. Use `- [ ]` checkboxes to track work.

---

## 1. Security Architecture Foundations (inherited — respect, do not weaken)

- [ ] Keep `targetSdkVersion=37` (or the latest), `compileSdk=37`. A low `targetSdkVersion` lands your app in legacy, more permissive SELinux domains (e.g. `untrusted_app_25`/`_27`), disables platform protections, and on GrapheneOS loosens hardware‑identifier restrictions.
- [ ] Do not rely on escaping the UID‑based sandbox — each app runs as a distinct Linux UID; kernel DAC + SELinux MAC + seccomp‑bpf enforce isolation. Build *with* the sandbox, never *around* it.
- [ ] Do not assume mutable persistent trust across reboots — Verified Boot (AVB) cryptographically enforces boot/firmware/OS/APEX integrity with rollback protection. Treat post‑reboot state as fresh.
- [ ] Design for File‑Based Encryption (FBE) + Metadata Encryption: data is at rest until first unlock (BFU). Implement Direct Boot where needed (see §4).
- [ ] Use v3 (and v4 for streaming install) APK Signature Scheme; v2 fallback for older Android. Keep signing key offline (HSM/age‑encrypted); prepare an `apksigner --rotation` lineage file for future key rotation.

## 2. App Sandbox & Process Isolation

- [ ] Set `android:isolatedProcess="true"` on any `<service>` that parses untrusted content (media decoders, image parsers, network protocol parsers, WebView renderer coroutines). It runs the service under a separate UID with no permissions and only an IPC channel back — the strongest, easiest sandboxing primitive on Android (Chromium's renderer model).
- [ ] Set `android:exported="false"` on every activity/service/receiver/provider unless it must be public (Android 12+ enforces explicit `exported`).
- [ ] For implicit intents (Android 14+): pass an explicit `ComponentName` via `Intent#setComponent` / `setPackage`, or resolve via a closed picker (`ACTION_GET_CONTENT`, `ACTION_OPEN_DOCUMENT`, `ACTION_PICK`). Implicit intents to `startActivity`/`startService` without a resolved component throw `ActivityNotFoundException` on 14+.
- [ ] Restrict intent filters with `android:permission` on the component; require a signature‑level permission for cross‑app entry points.
- [ ] Always pass `PendingIntent.FLAG_IMMUTABLE` (mandatory since Android 12 if targeting ≥ S). Only use `FLAG_MUTABLE` with extreme care; never let untrusted callers mutate extra fields carrying payloads.
- [ ] Do not rely on `TaskDescription` or `ActivityManager` task ordering for security (task hijacking / overlay mitigations are a terminal‑effect, not a guarantee).

## 3. Permissions Model

- [ ] Declare only permissions you use; `tools:ignore` is not a license.
- [ ] Request runtime (dangerous) permissions at point of use; handle `shouldShowRequestPermissionRationale` and one‑time / while‑in‑use prompts.
- [ ] Prefer `ACCESS_COARSE_LOCATION` + while‑in‑use, one‑time grants, foreground‑only location (one‑time visual‑approximation prompt).
- [ ] Use granular media perms (`READ_MEDIA_IMAGES` / `READ_MEDIA_VIDEO` / `READ_MEDIA_AUDIO`, `ACCESS_MEDIA_LOCATION`, `READ_MEDIA_VISUAL_USER_SELECTED` for partial‑access thumbnail prompt on Android 14+) instead of `READ_EXTERNAL_STORAGE`.
- [ ] Declare `android:foregroundServiceType` (Android 14+ — required and strictly enforced) with the narrowest type (`camera`, `microphone`, `location`, `mediaPlayback`, `mediaProjection`, `phoneCall`, `remoteMessaging`, `health`, `systemExempted`, `specialUse`); each requires matching `FOREGROUND_SERVICE_*` subtype permission.
- [ ] Do not start activities from the background (Android 10+ background activity launch restrictions); use notifications with intents instead.
- [ ] For inter‑app IPC with sibling apps you control, define `<permission android:protectionLevel="signature">`.
- [ ] Use `<attribution>` (Android 12+) so each runtime‑permission access is attributed to a user‑visible purpose scenario.

## 4. Data Protection & Storage Security

- [ ] Use app‑internal storage (`Context.getFilesDir`, `getCacheDir`) by default — no permission needed, isolated by UID/SELinux.
- [ ] Use Scoped Storage (MediaStore / per‑app directories); avoid `MANAGE_EXTERNAL_STORAGE`. Use SAF (`ACTION_OPEN_DOCUMENT`, `ACTION_OPEN_DOCUMENT_TREE`) for user‑granted trees.
- [ ] Use `EncryptedSharedPreferences` / Jetpack Security `EncryptedFile` for app secrets at rest — AES‑GCM with keys in Android Keystore.
- [ ] Use SQLCipher 4.x (PRAGMA `cipher_compatibility`) or `androidx.db.SupportSQLiteDatabase` with SQLCipher; store the key in the Keystore.
- [ ] Never hardcode secrets in code/repos; use Keystore‑backed keys + remote provisioning for real secrets.
- [ ] Implement `android:directBootAware` components (or handle `Application#onCreate` lifecycle) so sensitive operations degrade gracefully in BFU; store Direct‑Boot alternatives in `Context#createDeviceProtectedStorageContext()`.
- [ ] Set `android:allowBackup="false"` and use `android:dataExtractionRules` (Android 12+) granularly to exclude sensitive data from backup/migration/device‑transfer.
- [ ] Never store auth tokens, PII, or keys in MediaStore (reachable by other apps with media perms).
- [ ] Use `FileProvider` for `content://` sharing to other apps; declare minimum read paths; use `FLAG_GRANT_READ_URI_PERMISSION` with short‑lived per‑grants. Avoid broad `uri_permission` write grants.
- [ ] Use `MODE_PRIVATE` for files (`MODE_WORLD_READABLE`/`WORLD_WRITEABLE` deprecated/ignored on API 29+).

## 5. Cryptography & Hardware‑Backed Keystore (KeyMint / StrongBox)

- [ ] Use `KeyStore.getInstance("AndroidKeyStore")` and generate keys inside the secure element — keys never leave it in plaintext. No GMS dependency.
- [ ] Try `setIsStrongBoxBacked(true)` for dedicated Titan/Titan‑M class secure element (strongest boundary, highly throttled — root keys, attestation, wrapping). Fall back to TEE‑backed KeyMint on `InvalidAlgorithmParameterException` (`setIsStrongBoxBacked(false)`).
- [ ] Apply key constraints as applicable:
  - `setUserAuthenticationRequired(true)`
  - `setUserAuthenticationParameters(0, KeyProperties.AUTH_DEVICE_CREDENTIAL | AUTH_BIOMETRIC_STRONG)` (Android 11+ — limits to strong biometrics or device credential)
  - `setInvalidatedByBiometricEnrollment(true)` — invalidate on fingerprint changes
  - `setUserAuthenticationValidityDurationSeconds()` for time‑based auth windows
  - `setUserConfirmationRequired(true)` — require Trusty/TEE confirmation
  - `setUserPresenceRequired(true)` — require physical presence (Android 12+, stronger than auth validity)
  - `setUserAuthenticationType()` and use `BiometricPrompt.CryptoObject` for transactional key‑use binding
  - `setKeyValidityStart`, `setKeyValidityForConsumption`, `setKeyValidityForOrigination` — temporal validity
  - `setBlockModes(GCM)`, `setEncryptionPaddings`, `setDigests(SHA256 | SHA512)`, `setRandomizedEncryptionRequired(true)`, `setNoPadding` for RSA
  - `setCurve`, `setAttestationPolicies` for ECDSA
  - `setMinMacLength` for `Hmac`/AES‑CMAC (AEAD HMAC binding)
- [ ] Enable KeyMint `rollback_resistance` flag.
- [ ] Use AES‑GCM with a 12‑byte IV (StrongBox); 32‑byte tag. For protocols prefer `ChaCha20Poly1305` (JCA since API 28+); AES‑256‑GCM via StrongBox.
- [ ] Use `SecureRandom` (hooks into kernel `getrandom`); for StrongBox entropy, rely on `setIsStrongBoxBacked(true)` + hardware RNG.
- [ ] Bind BiometricPrompt to a key via `CryptoObject` (see §6).
- [ ] Use `setAttestationChallenge(byte[])` + `KeyProperties.DIGEST_SHA256` for attested keys (see §7).

## 6. Biometrics

- [ ] Use `androidx.biometric.BiometricPrompt` — exposes the system prompt UI with unified behavior and graceful fallback.
- [ ] Gate secrets only on Class 3 (Strong) biometrics: check `BiometricManager.canAuthenticate(BIOMETRIC_STRONG | DEVICE_CREDENTIAL)`. Do not gate on Class 2 (weak) or Class 1.
- [ ] Use crypto‑bound authentication: `BiometricPrompt.authenticate(promptInfo, CryptoObject)` using an AndroidKeystore `Cipher`/`Mac`/`Signature` initialized with a `setUserAuthenticationRequired` key. Transactional binding to the specific action is cryptographic.
- [ ] Pass an explicit nonce / hashed challenge inside the `CryptoObject` payload to bind to the server; issue a fresh `Signature` over a server‑nonce on every auth call to prevent replay.
- [ ] Consider `setConfirmationRequired(false)` only for explicit UI confirmation flows.
- [ ] Never use the deprecated `FingerprintManager` — the only safe path is `BiometricPrompt.CryptoObject`.
- [ ] Always offer `DEVICE_CREDENTIAL` fallback in the prompt config.
- [ ] Enforce backend rate‑limiting in addition to the framework lockout.

## 7. Attestation & Device/App Integrity (without GMS)

Play Integrity requires Google Play Services — unavailable on GMS‑free Android and GrapheneOS. Use **hardware Key Attestation** instead.

- [ ] Call `KeyGenParameterSpec.setAttestationChallenge(nonce)` to generate an X.509 attestation chain rooted at the device hardware root of trust.
- [ ] Extract and verify, server‑side, the attestation extension (OID `1.3.6.1.4.1.11129.2.1.17`; KeyMint v2 `…2.13` on Android 14+) containing:
  - `verifiedBootState` (`Verified` for stock OS, `SelfSigned` for aftermarket OS like GrapheneOS)
  - `verifiedBootKey` fingerprint
  - `osPatchLevel`, `vendorPatchLevel`, `bootPatchLevel`
  - `applicationID` + signing certificate fingerprints + `versionCode` of your app
  - Security level (`StrongBox` vs `TEE`), `rollbackResistance`, `attestationApplicationId`, `attestationId*`
  - Challenge (your nonce — prevents replay)
- [ ] Validate the full certificate chain signatures up to the Google‑published hardware attestation root (rotate via the public root set).
- [ ] Fetch revocation status from `https://android.googleapis.com/attestation/status` (public JSON, server‑side only — **not** an in‑app Play Services dependency).
- [ ] Enforce `verifiedBootState ∈ {Verified, SelfSigned}`. For `SelfSigned`, require `verifiedBootKey ∈` your whitelisted set.
- [ ] Whitelist GrapheneOS verified‑boot fingerprints fetched from `https://grapheneos.org/attestation.json` (OpenSSH‑signed; verify with `https://grapheneos.org/allowed_signers` via `ssh-keygen -Y verify`). Enforce the `timestamp` field against downgrade attacks. Update the set regularly for new devices.
- [ ] Enforce minimum `osPatchLevel` / `vendorPatchLevel` / `bootPatchLevel`.
- [ ] Enforce `applicationID == your package`, signing cert == your signing cert, `versionCode >= min`, attestation security‑level (prefer StrongBox).
- [ ] Use pinning‑based attestation for stronger anti‑phishing pairing: issue a per‑device attested key once, pin it on the backend; subsequent fresh attestations from the pinned key prove the same trusted hardware without depending on the ecosystem root.
- [ ] Use the Google reference library `github.com/android/keyattestation` for parsing/verification.
- [ ] Integrate with GrapheneOS's Auditor/`attestation.app` service for hardware‑attested device monitoring where applicable.

## 8. Network Security

- [ ] Ship `android:networkSecurityConfig="@xml/netsec"` instead of relying on the legacy `usesCleartextTraffic` boolean.
- [ ] Set `cleartextTrafficPermitted="false"` globally; never allow HTTP for genuine traffic.
- [ ] Per‑domain trust anchors and certificate pinning via `<pin-set>` with `<pin digest="SHA-256">…</pin>` (SPKI hash); always include a backup pin and a rotation plan.
- [ ] Allow `src="user"` trust anchors only in a separate `<debug-overrides>` config — never in the release config.
- [ ] Use TLS 1.2/1.3; prefer OkHttp or Rustls in‑app; avoid custom `SSLSocketFactory` against the system trust store for high‑assurance surfaces.
- [ ] Consider CT enforcement for control‑plane portals; more robust short‑term than low‑SAN pin alone.
- [ ] Set `android:usesCleartextTraffic="false"` in the manifest as a defense‑in‑depth.
- [ ] Do not bypass private DNS / split‑tunnel VPN; respect `Network`/`ConnectivityManager#getLinkProperties` and bind sockets to a `Network` (OkHttp `okhttp.Network` API 21+).
- [ ] Use DNS‑over‑HTTPS or system DoT in‑app; never send plaintext DNS.
- [ ] Do not trust `/proc/net`, gateways, DHCP options, or captive‑portal responses for security decisions.
- [ ] Block mixed content in WebView; never reuse cached HTTP‑launched‑from‑lock state.

## 9. IPC Hardening

- [ ] Prefer explicit intents over implicit (Android 14+).
- [ ] Declare `<permission android:protectionLevel="signature|privileged">` and reference it via `android:permission` on exported components.
- [ ] Never forward the intent you received to a permission‑protected target unmodified (intent redirection vulnerability). Strip extras, validate, rebuild with minimum `setComponent`.
- [ ] For ContentProviders: `android:exported="false"` by default; if exported, gate with `android:permission`, narrow `android:grantUriPermissions`, use `android:pathPermission`, and check per‑call `getCallingPackage()`/`getCallingUid()` + `Binder.getCallingUid()` validators.
- [ ] Set `readPermission`/`writePermission` on `<provider>`; use `<grant-uri-permission>` only narrowly.
- [ ] For implicit broadcast receivers (since Android 8, further restricted on 14+): use Context‑registered runtime receivers, not manifest‑declared.
- [ ] Pass `RECEIVER_EXPORTED` or `RECEIVER_NOT_EXPORTED` to `registerReceiver` (Android 13+ **required**, enforced via `SecurityException` on 14+).
- [ ] In AIDL/Binder: validate `Binder.getCallingUid()` + `PackageManager.getPackageUid`; throw `SecurityException` on mismatch.
- [ ] Keep Binder interface minimal; never expose generic "execute" methods; never forward `Parcelable`s from an untrusted caller into sensitive sinks.

## 10. Foreground Services & Components

- [ ] Declare `android:foregroundServiceType` matching runtime use; start with `Service#startForeground` of a matching type and type permission (Android 14+ strict enforcement).
- [ ] Use `WorkManager` for scheduled work; use foreground only from explicit user gestures.
- [ ] Honor FS notification display timeout (Android 16+): FS notifications removed after dragged‑foreground forecasts become visible.
- [ ] Use short‑lived foreground service types (`mediaProcessing`, `mediaProjection`) within platform time limits (Android 14+).
- [ ] Do not attempt `START_TASKS_FROM_BACKGROUND` or `startActivityFromBackground` without an allowed user gesture or qualifying service.

## 11. Memory Safety & Exploit Mitigations (native build flags)

- [ ] Enable stack canaries: `-fstack-protector-strong`.
- [ ] Full RELRO: `-Wl,-z,relro,-z,now`.
- [ ] PIE/PIC: `-fPIC`/`-fPIE`.
- [ ] Format‑string hardening: `-Wformat -Werror=format-security`.
- [ ] Keep **CFI** (Clang type‑based Control Flow Integrity) on — default for arm64 — requiring `-flto` and `-fvisibility=hidden`.
- [ ] Keep **PAC** (Pointer Authentication — ARMv8.3, Android 16+ fully adopted for frameworks; ARMv9 default). Don't disable with `_attribute__((target("no-pauth")))` unless essential.
- [ ] Keep **BTI** (Branch Target Identification — ARMv8.5+) — ensure `target("branch-target-protection")` is not stripped.
- [ ] Enable **SCS** (Shadow Call Stack) for arm64: `-fsanitize=shadow-call-stack` or NDK SCS variables.
- [ ] Enable UBSan/ASan/TSan/MSan in CI/QA builds (`-fsanitize=integer`, `address`, `thread`, `memory`).
- [ ] Opt into **MTE** (Memory Tagging Extension — ARMv8.5+, Pixel 8/9/10) via manifest `android:memtagMode="sync"` (strongest, probabilistic UAF/overflow detection) or `"async_synthesize"` (throughput with diagnostics) or `"async"` for security‑critical native code. Benchmark for false positives; fall back to `"off"` per ABI if needed. GrapheneOS plumbing accepts app opt‑in process‑wide.
- [ ] Use `-fwrapv` only where signed‑int overflow is genuinely well‑defined; do not rely on UB being undefined for correctness.
- [ ] Prefer Rust for new native components (NDK Rust tooling); Kotlin/Java/Dex bytecode is memory‑safe.
- [ ] Never expose raw `memcpy(dest, src, strlen(src)+1)` style bounds‑unchecked patterns.
- [ ] Set `android:debuggable="false"` in release and never load `DexClassLoader`/`dlopen` from the network or untrusted storage (Android/GrapheneOS prefer AOT; see §12, §18).

## 12. Packaging, Signing, AOT, Splits

- [ ] Sign with **APK Signature Scheme v3** (rotation support) + **v4** (streaming install); keep v2 as fallback for older Android.
- [ ] Prepare `apksigner --rotation` lineage file offline in advance for future key rotation; keep the signing **private key offline** (HSM / age‑encrypted).
- [ ] Ship a `baseline-profile.txt` → profile‑guided ART AOT compilation of security‑sensitive code (`.odex`); do not require JIT (`targetRuntime=ART`). GrapheneOS disables JIT in system components and AOTs everything.
- [ ] Ship split APKs / App Bundle with `abi` and density splits to reduce per‑install native attack surface.
- [ ] Set `android:debuggable="false"` in release — a debuggable release APK is a critical finding.
- [ ] Set `android:largeHeap="false"` unless required.
- [ ] Don't ship debug symbols in release (use Crashlytics/Bugsnag with PSI‑safe exception types; keep minify R8/full mode).
- [ ] Guard native lib static init/`__attribute__((constructor))`.
- [ ] Re‑link and re‑test native libs for **16 KB page size** (Android 16+ introduced 16 KB pages on new devices; Android 17 broadly assumes 16 KB awareness): compile with `-Wl,-z,max-page-size=16384`, avoid hard‑coded 4096 page assumptions, fix `aligned memory allocations`/ElfShaker artifacts.

## 13. WebView Security

- [ ] Use the **Vanadium** system WebView on GrapheneOS (hardened Chromium, strict site isolation, CFI, zero‑init, stronger SSP, **JIT disabled by default** per app/site). Test under this assumption.
- [ ] Disable JavaScript when unnecessary: `WebSettings.setJavaScriptEnabled(false)`.
- [ ] Disable file access: `setAllowFileAccess(false)`, `setAllowFileAccessFromFileURLs(false)`, `setAllowUniversalAccessFromFileURLs(false)`, `setAllowContentAccess(false)` where possible, `setGeolocationEnabled(false)`, minimal `setDomStorageEnabled`.
- [ ] Set `setMediaPlaybackRequiresUserGesture(true)`.
- [ ] SafeBrowsing is **not** available without GMS — implement your own phishing/blocklist (storage‑only) via your own filtering.
- [ ] Serve bundled content via `WebViewAssetLoader` over `https://appassets.androidplatform.net` (asset domain) — avoids `file://` XSS.
- [ ] Treat the WebView sandbox (`android:isolatedProcess`) as per‑app process isolation but **without site isolation** (unlike full Vanadium the app). Apply renderer pinning for the WebView.
- [ ] Do not load untrusted URLs in a privileged WebView with file/cookie access to your app.
- [ ] Ship the app working with **WebView JIT disabled** (GrapheneOS by default and per‑app "Disable WebView JIT" exploit‑protection toggle).
- [ ] Serve `Content-Security-Policy`, `X-Content-Type-Options: nosniff`, `Cross-Origin-Opener-Policy: same-origin`, `Cross-Origin-Embedder-Policy: require-corp` (Spectre mitigation via crossOrigin isolated), `Cross-Origin-Resource-Policy` on bundled HTML.

## 14. Privacy & Identifiers

- [ ] Do not use hardware identifiers: `getDeviceId`, `getSubscriberId`, `getSerialNumber`, MAC address — all restricted/return null or require privileged perms on modern Android.
- [ ] Use `ANDROID_ID` (SSAID — per‑app + user + signing‑key, null in profiles, respects resets) only for install‑count style use; rotate on `Settings > Reset advertising ID`.
- [ ] Prefer an install‑scoped GUID generated at first run and stored in app‑private storage.
- [ ] Use `PackageManager.getPackageInfo` + `GET_SIGNING_CERTIFICATES` (API 28+) for signature introspection.
- [ ] Set `android:allowBackup="false"` and `android:dataExtractionRules` to exclude rules from cloud transfer / migration.
- [ ] Do not store OTPs / tokens in clipboard; call `ClipboardManager#clearPrimaryClip()` on Android 13+ (apps can't read clipboard except when focused; toast on access).
- [ ] Handle EXIF carefully with `ExifInterface`; Android 13+ redacts EXIF by default for `READ_MEDIA_IMAGES`. GrapheneOS Camera strips EXIF by default.
- [ ] On GrapheneOS: per‑connection Wi‑Fi MAC randomization, no system‑wide persistent MAC, no personalized keyboard suggestions, private screenshots (EXIF/build tag stripped), secure application spawning prevents cross‑app ASLR‑secret leakage. Do not design features that depend on these being stable or shared.

## 15. Package Visibility (Android 11+)

- [ ] Declare `<queries>` in the manifest describing which packages / intents / authorities / schemes your app queries.
- [ ] Use `<package android:name="…"/>`, `<intent>…</intent>`, `<provider android:authorities="…"/>`, `<perm android:name="…"/>` rather than `QUERY_ALL_PACKAGES`.
- [ ] Use `Intent#setComponent` / `setPackage` for implicit intents; otherwise they will not resolve.

## 16. Content/File Sharing & SAF

- [ ] Use `FileProvider` for `content://` sharing; `grantUriPermission` only for specific URIs with correct scenario provider permission.
- [ ] Avoid broad `android:grantUriPermissions="true"` and wide `android:pathPermission`.
- [ ] Use SAF `ACTION_OPEN_DOCUMENT` / `ACTION_OPEN_DOCUMENT_TREE` (returnable persistent token); respect `FLAG_GRANT_READ` / `FLAG_GRANT_PERSISTABLE`; revoke with `releasePersistableUriPermission`.
- [ ] Never use `MODE_WORLD_READABLE`/`MODE_WORLD_WRITEABLE` (deprecated; API 29+ ignored).
- [ ] Do not request `MANAGE_EXTERNAL_STORAGE` to function — apps cannot write to device‑transferred/backupable storage and scoped storage is the canonical path.

## 17. Android 17 / Modern Baseline Behaviors

- [ ] Target SDK 37, compile SDK 37; set `minSdkVersion` to your realistic floor. A low target increasingly grants legacy, more permissive SELinux domains (`untrusted_app_25`/…) and disables platform protections; GrapheneOS also loosens hardware‑identifier restrictions for legacy apps.
- [ ] Strict foreground service types required and versioned; audited.
- [ ] Implicit intents to `startActivity`/`startService` without a resolved component fail (Android 14+).
- [ ] PendingIntent immutability mandatory (Android 12+).
- [ ] `registerReceiver` requires `RECEIVER_EXPORTED` or `RECEIVER_NOT_EXPORTED` (Android 13+; enforced with `SecurityException` on 14+).
- [ ] Granular media perms + partial‑access prompt (`READ_MEDIA_VISUAL_USER_SELECTED`) on Android 14+.
- [ ] 16 KB page size: re‑link and re‑test native libs with `-Wl,-z,max-page-size=16384`; avoid hard‑coded 4096 page assumptions (Android 16+; Android 17 baseline).
- [ ] MTE opt‑in via `android:memtagMode` for ARMv8.5+ native components.
- [ ] Predictive Back (Android 14+, default in 15/16): do not intercept back with broken gesture handling; predicted back reveals inflated state.
- [ ] Edge‑to‑edge mandatory: handle insets properly to avoid visual leakage.
- [ ] Pass `CancellationSignal` to sensitive operations to abort on user cancel.
- [ ] Offer `DEVICE_CREDENTIAL` fallback in `BiometricPrompt` config.

## 18. GrapheneOS‑Specific Developer Considerations

GrapheneOS sits *above* AOSP; develop with these in mind. All are GMS‑independent and available to AOSP‑only apps.

- [ ] **Hardware key attestation works; Play Integrity does not.** Use the standard `KeyGenParameterSpec.setAttestationChallenge()` path; whitelist GrapheneOS `verifiedBootKey` fingerprints from `grapheneos.org/attestation.json` (OpenSSH‑signed; verify with `allowed_signers` via `ssh-keygen -Y verify`; check `timestamp` for downgrade defense; update regularly for new devices).
- [ ] **Secure application spawning (`exec`) replaces Zygote.** ASLR/canary/layout secrets are *not* shared across apps/profiles. Do not design features that depend on cross‑process shared secrets or shared memory post‑fork (`fork()` does not inherit secret randomization shared across siblings).
- [ ] **hardened_malloc is the default allocator** (fully out‑of‑line metadata, separate memory regions, deterministic invalid‑free detection, zero‑on‑free, write‑after‑free detection, deterministic + randomized quarantines, fine‑grained randomization, aggressive consistency checks, guard regions, slab canaries, **hardware memory tagging for slab allocations ≤128K**). Test under it — most latent memory bugs surface. Exploit‑protection compatibility mode can fall back to Scudo per app, but don't rely on Scudo behavior. Enable `sync MTE` if your native code is robust.
- [ ] **Per‑app exploit‑protection toggles** (Settings > Security > Exploit protection, per‑app). Encourage/verify your app works with:
  - **"Dynamic code loading from memory"** blocked (W^X via `mprotect`). If your app loads Dex/JIT/native in‑memory, it will be blocked — design apps without dynamic code loading.
  - **"Dynamic code loading from storage"** blocked unless needed; if you must, confine Dex/`.so` loading to platform‑controlled paths with `android:debuggable=false`.
  - **"WebView JIT"** blocked (Vanadium default‑off for WebView). Ship your app working without the WebView JIT.
  - **"Native debugging (ptrace)"** blocked (default for bundled apps; per‑app toggle for user apps). Don't depend on it; never request `android.permission.DUMP`/ptrace for prod functionality.
  - **"Memory tagging"** per‑app toggle for opt‑in/out (enable `sync` for security‑sensitive native components on ARMv8.5+).
- [ ] **No JIT in the OS / AOT for ART.** Don't assume `dlopen`/`DexClassLoader` for runtime behavior; JIT‑dependent optimizations don't apply. Rely on shipped baseline profile + AOT.
- [ ] **Network permission toggle (per app).** If installed with the network permission off, the app sees "no network" status, not permission errors. Handle `ConnectivityManager` returning no connectivity without crashing; don't run network jobs without connectivity.
- [ ] **Sensors permission toggle.** If denied, the app receives zeroed sensor data. Handle gracefully (don't crash; don't treat all‑zero accel/gyro as "ok").
- [ ] **Storage Scopes.** App may be installed with no storage permissions; it should function using files it created plus user‑granted SAF trees. Do not require `MANAGE_EXTERNAL_STORAGE`. Storage Scopes will make the app *assume* it has storage perms but expose only its own files.
- [ ] **Contact Scopes.** App might receive an empty contact list when Contact Scopes is active. Treat empty contacts as "permission denied or empty" — don't crash or fail.
- [ ] **User profiles (up to 32 + guest on GrapheneOS).** Do not perform cross‑profile communication via shared‑state tricks; use proper IPC only within a profile.
- [ ] **Auto‑reboot / data‑at‑rest.** Heed `onLock` events (Direct Boot; sensitive data cleared). Implement `onUserLeaveHint` appropriately; reset token UI to BFU state after reboot.
- [ ] **Private screenshots / EXIF stripping.** Don't rely on OS build string for anti‑fraud (GrapheneOS zeroes it from screenshots); use key attestation for integrity.
- [ ] **Identifier scarcity.** Do not rely on per‑network persistent MAC, serial, or `ANDROID_ID` to be stable across profiles or after resets; design identifiers as install‑scoped GUIDs in private storage.
- [ ] **Auditor remote attestation** (`attestation.app`). Backend can integrate for hardware‑attested device monitoring without GMS.
- [ ] **Vanadium as WebView.** Test `WebView` content with JS JIT disabled (slower but safe).
- [ ] **Hardened kernel** (4‑level page tables → 48‑bit VA, 33‑bit ASLR; kernel MTE‑lite slub; zero‑on‑free; module signing; CFI + SCS + PAC). Develop with the assumption the kernel won't quietly leak freed pages.
- [ ] **Lockscreen / sensitive notification posture.** GrapheneOS hides sensitive notifications from the lockscreen by default and PIN‑scrambles. Mark lockscreen‑resident foreground service content as non‑revealable.
- [ ] **ptrace default for user apps**: allowed by default but per‑app lockable. Run CI against ptrace‑blocked builds; rely on `android:debuggable=false`.

## 19. Build & CI Hardening Checklist (top‑level summary)

- [ ] `targetSdkVersion=37`, `compileSdk=37`, `minSdkVersion=your realistic floor`.
- [ ] `android:debuggable="false"`, `android:allowBackup="false"`, `android:usesCleartextTraffic="false"`, `android:networkSecurityConfig=@xml/netsec`.
- [ ] All components non‑exported unless required; exported components protected with signature/permission.
- [ ] `android:memtagMode="sync"` (or `"async_synthesize"`) for apps with native code on ARMv8.5+.
- [ ] AAB/v3+v4 signing; rotate signing key; keep lineage offline; private key in HSM/age‑encrypted.
- [ ] R8/full mode minify; strip debug symbols from release; no leftover test endpoints/keys.
- [ ] Baseline profile shipped (`baseline-profile.txt`); no reliance on JIT.
- [ ] Isolated processes for media/parser/service workloads; WebView JIT disabled; untrusted content sandboxed.
- [ ] Native: `-fstack-protector-strong`, full RELRO, PIE, CFI on, PAC/BTI/SCS inherited, UBSan in CI, optional ASan for QA builds, `-fwrapv` only where int overflow is genuinely well‑defined.
- [ ] Hardware‑backed Keystore keys with `setUserAuthenticationRequired`; StrongBox where available; AEAD (AES‑GCM 12B IV / ChaCha20Poly1305); key attestation integrated server‑side.
- [ ] `BiometricPrompt` + `CryptoObject`; no deprecated `FingerprintManager`; `DEVICE_CREDENTIAL` fallback.
- [ ] Hardware key attestation (not Play Integrity) for integrity/anti‑abuse; whitelist GrapheneOS keys from `grapheneos.org/attestation.json`.
- [ ] Network: TLS 1.2/1.3, pinning, no cleartext, no `src="user"` CA in release.
- [ ] Storage: internal/encrypted by default, no `MANAGE_EXTERNAL_STORAGE`, `FileProvider`/scoped SAF only.
- [ ] Permissions: least‑privilege, runtime, one‑time, foreground service typed.
- [ ] `PendingIntent.FLAG_IMMUTABLE`; `registerReceiver` `RECEIVER_EXPORTED`/`RECEIVER_NOT_EXPORTED` flags; explicit intents only.

---

# Part 2 — Additional Verified Android 17 / GrapheneOS Hardening

The following sections add hardening items **not** covered above, each verified against official Android 17 / GrapheneOS documentation (see Appendix D for sources). They are GMS-free unless stated otherwise.

## 20. Android 17 Networking Hardening (additions to §8)

- [ ] **Certificate Transparency (CT) is enabled by default for `targetSdk=37`** (Android 17, API 37). CT was opt‑in in Android 16 (API 36); it is on‑by‑default in Android 17. Use network security config to opt out only where strictly needed.
- [ ] **Encrypted Client Hello (ECH) is used for TLS connections** when both the app's networking library (HttpEngine, WebView, or OkHttp) and the server support ECH (Android 17, API 37). Configure ECH per‑domain via the new `<domainEncryption>` element in `<network-security-config>`.
- [ ] **`android.permission.ACCESS_LOCAL_NETWORK`** is a runtime permission (group `NEARBY_DEVICES`) required for `targetSdk=37` apps to talk directly to local‑network devices. The opt‑in existed in Android 16 (API 36); **mandatory enforcement** is new in Android 17. System‑mediated pickers (companion device, Wi-Fi pairing) bypass the prompt. Declare it only when your app actually performs local‑network I/O.
- [ ] **Localhost is not exempt from the GrapheneOS Network permission toggle** (see §18). With the Network toggle off, local connections also fall through to "network down"; design against spinning on `ConnectivityManager` callbacks while localhost loops are silently broken.
- [ ] Keep **pinning narrow and rotation‑ready** (see §8): pinning is a narrow exception for the control‑plane host, never the default; carry a backup pin and a pre‑rehearsed rotation path.

## 21. Android 17 Safer Code Loading (additions to §11 / §12)

- [ ] **`System.load()` native files must be read‑only on Android 17** (`targetSdk=37`). The Safer Dynamic Code Loading protection (introduced for DEX/JAR in Android 14) extends to native libraries in Android 17; attempting to `System.load()` a writable `.so` throws `UnsatisfiedLinkError`. Ensure packaged native libs are immutable at install time.
- [ ] Set `packaging.jniLibs.useLegacyPackaging = false` in AGP (`app/build.gradle.kts`) so libs are extracted read‑only and never land in a writable directory.
- [ ] Avoid `DexClassLoader` / `PathClassLoader` for runtime remote DEX/JAR — Android 14+ Safer DCL requires downloaded DEX/JAR to be integrity‑checked and read‑only; the path is discouraged entirely.
- [ ] No plugin systems, runtime patching, or self‑modifying code — patterns Safer DCL is designed to eliminate; design static code paths.

## 22. Android 17 Contacts Privacy (new)

- [ ] **Use the Android 17 system Contact Picker** (`android.provider.ContactsPickerSessionContract.ACTION_PICK_CONTACTS` = `"android.provider.action.PICK_CONTACTS"`, class `android.provider.ContactsPickerSessionContract`, **Added in API level 37**). System‑mediated UI; **no `READ_CONTACTS` permission**; returns a **temporary session URI** (persist the data you need immediately — there's no `takePersistableUriPermission`); handled by the system app at authority `com.android.contacts.picker.sessions`. Available on Android 17+ devices; on pre‑17 fall back to legacy `ACTION_PICK` + `ContactsContract.Contacts.CONTENT_TYPE` (already permission‑less for one‑off picks).
- [ ] Specify requested data fields via `EXTRA_PICK_CONTACTS_REQUESTED_DATA_FIELDS` (MIME types); set `EXTRA_PICK_CONTACTS_MATCH_ALL_DATA_FIELDS` per use case; bound `EXTRA_PICK_CONTACTS_SELECTION_LIMIT` (default 50, max 100); use `Intent.EXTRA_ALLOW_MULTIPLE` for multi‑select.
- [ ] **CP2 PII column restrictions (Android 17, `targetSdk=37`)**: `ACCOUNT_NAME`, `ACCOUNT_TYPE`, `ACCOUNT_TYPE_AND_DATA_SET` are removed from the `ContactsContract.Data` view — retrieve them by joining `ContactsContract.RawContacts` on `RAW_CONTACT_ID`. Audit raw queries of `ContactsContract.Data`.
- [ ] **CP2 strict SQL (Android 17, `targetSdk=37`)**: when the app does **not** hold `READ_CONTACTS`, `StrictColumns` and `StrictGrammar` are enforced on `ContactsContract.Data` queries; incompatible SQL patterns raise an exception. Don't craft SQL on `ContactsContract.Data` that relies on bare column enumeration when the permission is absent.
- [ ] Prefer picker‑based access over broad `READ_CONTACTS` / GrapheneOS Contact Scopes wherever the use case is "user picks one or a few contacts"; reserve `READ_CONTACTS` for sync / observable / social‑graph use cases.

## 23. Android 17 OTP / SMS Handling (new)

- [ ] **Android 17 delays standard OTP SMS availability by 3 hours** for most `targetSdk=37` apps: `SMS_RECEIVED_ACTION` broadcasts are withheld and SMS‑provider queries are filtered for messages that look like OTPs and don't use WebOTP / SMS Retriever format. **Exemptions**: default SMS assistant app, companion device apps.
- [ ] **SMS Retriever API and SMS User Consent API require Google Play Services** (`com.google.android.gms` Identity suite). Both are GMS‑only and **unavailable for GMS‑free apps**. Do not pull in `com.google.android.gms:play-services-auth` to chase timely OTP.
- [ ] **No‑GMS alternatives for timely OTP** (pick one primary path):
  - **OTP Autofill via `AutofillManager`** — set `AUTOFILL_HINT_SMS_OTP` / `AutofillManager.AUTOFILL_TYPE_SMS_OTP` on the EditText; pair with a no‑GMS autofill/IME provider installed by the user. Recommended primary no‑GMS path.
  - **User paste / manual entry** — primary fallback; build the OTP UI to make paste trivial and don't hide the keyboard.
  - **Accept the 3‑hour delay** — your `RECEIVE_SMS` / `READ_SMS` background path will NOT fire promptly for `targetSdk=37` apps. Do NOT regress `targetSdk` below 37 solely to evade the delay — that disables the broader hardening.
- [ ] Build UI state for "OTP may arrive only after a non‑trivial delay"; do not assume the SMS broadcast fires immediately.

## 24. Android 17 Background Activity Launch (BAL) Hardening (additions to §10)

- [ ] Android 17 **extends BAL restrictions to `IntentSender`** (including `PendingIntent.send()` of immutable pending intents launched from background). Audit every code path that fires a `PendingIntent` from any background context.
- [ ] Migrate away from the legacy `MODE_BACKGROUND_ACTIVITY_START_ALLOWED` constant; adopt granular controls — prefer **`ActivityOptions#setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOW_IF_VISIBLE)`** which restricts activity starts to scenarios where the calling app is visible.
- [ ] Include `StrictMode` `detectActivityStarts()` plus BAL lint in the release gate (`lintOptions { abortOnError = true; checkReleaseBuilds = true }`).

## 25. Android 17 Background Audio Hardening (additions to §10)

- [ ] For `targetSdk=37` apps, Android 17 enforces restrictions on background **audio playback**, **audio focus** requests, and **volume APIs**.
- [ ] **Foreground service is required in all cases** where audio runs in the background; additional requirements — **either**:
  - a **while‑in‑use (WIU) foreground service** capability (`mediaPlayback` type with `FOREGROUND_SERVICE_MEDIA_PLAYBACK` perm, runs only while app visible / in foreground), **or**
  - **`SCHEDULE_EXACT_ALARM`** permission + **`AudioAttributes.USAGE_ALARM`** stream type for alarm‑clock‑class apps.
- [ ] Do not rely on background‑only `AudioFocusRequest` changes or `AudioManager` volume changes to surface critical UI; build explicit user‑initiated flows.

## 26. Android 17 Form‑Factor & Memory Limits (additions to §17)

- [ ] Android 17 (`targetSdk=37`) **removes legacy opt‑outs for orientation, resizability, and aspect ratio on large screens** (`smallestScreenWidthDp >= 600`). `android:resizeableActivity="false"` and fixed `android:screenOrientation` are ignored for `targetSdk=37` apps. Do not assert fixed orientation/resizability assumptions in any UI or security flow.
- [ ] **Conservative memory limits**: Android 17 sets conservative per‑process memory limits; offending processes are killed with `ApplicationExitInfo.REASON_OTHER` and `getDescription()` containing the substring `MemoryLimiter:AnonSwap`. **There is no new enum and no manifest attribute** — tuning is via `am memory-limiter ignore|manual|status` (adb‑only). Add this signal to crash monitoring; reduce caches, profile native leaks, and use `TRIGGER_TYPE_ANOMALY` heap dumps.
- [ ] Run leak profiling / `leakcanary` / native leak detection early in CI for apps with native code or large object graphs.

## 27. Process Boundary Hardening (additions to §2)

- [ ] **`bindIsolatedService(...)` + `Context.BIND_SHARED_ISOLATED_PROCESS`** (**Added in API level 34**) for sharing an isolated process among services. Sharing is keyed on the **`instanceName` parameter** passed to `bindIsolatedService(...)` — **not** a "process name" (process‑name sharing is the separate `Context.BIND_PACKAGE_ISOLATED_PROCESS`). Only services that set **`android:allowSharedIsolatedProcess="true"`** may join a shared isolated process. Use for a common parser/decoder sandbox pool under one isolated UID.
- [ ] A secondary private process via `android:process=":name"` is **crash containment only, not a security boundary** — same UID as the app, same trust domain; do not treat two `:privateProcess` entries as mutually isolated.
- [ ] **`PendingIntent.FLAG_ONE_SHOT`** (API 1) — cancels itself after one send, preventing replay. Combine with `FLAG_IMMUTABLE` (mandatory since API 31); use `FLAG_ONE_SHOT` whenever a replay would be dangerous.
- [ ] **No `android:sharedUserId`** — shared UIDs across app packages break the sandbox (widen privilege set, entangle apps under one UID), make signing‑key rotation irreversible, and are restricted since Android 10. Use signature‑level permissions and `bindIsolatedService` instead.

## 28. Intent / Deep Link Hardening (additions to §9)

- [ ] **Verified App Links** with `android:autoVerify="true"` on `<intent-filter>` (API 23, still recommended in Android 17, **not deprecated**; GrapheneOS supports verification). The system verifies the host serves `.well-known/assetlinks.json` mapping `applicationId` and your signing cert. Use App Links in place of unverified custom deep links. **Always validate** `scheme`, `host`, `path`, and any query parameters in `onCreate`/`onNewIntent` before consuming them — `assetlinks.json` is trust‑on‑first‑use server‑side; the inbound `Intent` is still untrusted.
- [ ] **No non‑SDK APIs** (private framework reflection): deny private/denied APIs in CI via `StrictMode` `detectNonSdkApiUsage()`, `veridex`, `apistats` lint. Non‑SDK access breaks across OS updates and weakens your signing compatibility boundary. Build only against public `@SystemApi` / SDK surface.

## 29. Sensitive Window Protection (new)

- [ ] **`FLAG_SECURE` on `WindowManager.LayoutParams`** (API 1, no Android 17 change): blocks the window's content from screenshots, screen recordings, `MediaProjection`, and from being shown on non‑secure displays. Apply to: auth flows, password‑manager views, recovery screens, banking views, private chat threads, secret‑derivation surfaces.
- [ ] Default to `FLAG_SECURE` on every sensitive surface even though GrapheneOS strips screenshot EXIF/metadata (the `FLAG_SECURE` content‑blocking is independent of metadata stripping).
- [ ] Consider exposing a user‑facing toggle for `FLAG_SECURE` (e.g., for accessibility/screen‑sharing) but default to secure.

## 30. Credential Manager (additions to §6)

- [ ] Use **`androidx.credentials:credentials`** (current stable **1.6.0** as of mid‑2026; latest preview **1.7.0‑alpha02**) — the modern Jetpack API for **passkeys (WebAuthn / FIDO2)**, passwords, and federated credentials. **Two artifacts**: `androidx.credentials:credentials` (base — **no Play dependency**) and `androidx.credentials:credentials-play-services-auth` (**only** for "Sign in with Google"‑class flows that need GMS; **do NOT** pull in this artifact for GMS‑free apps).
- [ ] Framework **`CredentialManager` is API level 34 (Android 14)** — on Android 14+ passkey auth is brokered by the platform to any registered **`CredentialProviderService`**, including third‑party no‑GMS providers (a self‑shipped provider app or a standalone credential manager). Works fully without Google Play services.
- [ ] On Android <14, the Jetpack library relies on a credential provider app being installed; it does **not** hard‑depend on GMS for the base artifact. Recommend users install a no‑GMS credential provider (or self‑ship one).
- [ ] For GMS‑free apps: prefer `androidx.credentials:credentials` (base only); do NOT depend on Google Password Manager as the sole provider.
- [ ] Pair `BiometricPrompt.CryptoObject` with Credential Manager to require biometric release of a stored passkey on transactional confirmation.

## 31. Backup Hardening (additions to §4)

- [ ] **`android:fullBackupOnly="true"`** (API 23, default false): restrict the app to Auto Backup (Android 6+ full backup) only, ignoring legacy key/value backup on older devices. Use when you want a single, predictable, modern backup path.
- [ ] Treat backups as potentially old / partial / restored to a newer app version — make restore **version‑tolerant**; do not store decryption keys, session tokens, OTP credentials, or anything ephemeral in backup‑eligible storage.
- [ ] Keep **`android:fullBackupContent`** (`res/xml/backup_rules.xml`) and **`android:dataExtractionRules`** (Android 12+ replacement) aligned — `dataExtractionRules` supersedes `fullBackupContent` for backup/migration/transfer; declare exclusions on both for forward+backward compatibility.

## 32. Native Memory Hardening (additions to §11)

- [ ] **`android:gwpAsanMode="always"`** in manifest for testing/beta builds — GWP‑ASan is a **probabilistic** memory‑error detector (next‑sample UAF + heap‑buffer‑overflow at runtime) preparing the codebase for MTE; manifest attribute defaults to **`"never"`**, valid values are `"always"` and `"never"` (the `"default"` value is **not** documented as a valid syntax). Recommended in dogfood/beta/`debuggable` variants.
- [ ] **`android:allowNativeHeapPointerTagging="true"`** (the default) — keeps TBI (top‑byte‑ignore) pointer tagging enabled; disabling **breaks MTE compatibility** and **does not** fix the underlying code‑health issue. Keep `true` on all builds; instrument your allocator for MTE‑readiness if you have a custom one.
- [ ] **HWASan (`-fsanitize=hwaddress`)** — hardware‑assisted AddressSanitizer, **64‑bit ARM test devices only**, deep UAF / heap‑buffer‑overflow / UAR detection (much broader coverage than ASan). Use NDK build flags `-fsanitize=hwaddress -fno-omit-frame-pointer`. On Android 14+ use `wrap.sh` (no OS image flash needed); on earlier Android you need a HWASan OS build on supported Pixel devices.
- [ ] **`-fno-omit-frame-pointer`** for native builds — required for HWASan/gwpAsan/MTE unwinding and crash symbolization; keep STL allocations frame‑pointer‑friendly.
- [ ] **Custom allocators**: if you own one, make it MTE‑aware — preserve 16‑byte alignment, use tag‑enabled allocation semantics (`-fsanitize=memtag` for stack/heap on ARMv8.5+), implement correct per‑block tag generation and storage. Incorrect custom allocators neutralize MTE.
- [ ] For native libs loaded via `System.load()`: file **must be read‑only/immutable** before load (Android 17 throws `UnsatisfiedLinkError` otherwise — see §21).

## 33. Database SQL Safety (new)

- [ ] Prefer **Room** over raw SQLite for most app data access — compile‑time SQL validation prevents SQL mistakes from reaching production; queries are verified against the schema at build time.
- [ ] **Parameterize all queries** — never build SQL by string concatenation; use Room `@Query` with bound `:name` parameters or `SQLiteStatement` bind args. Treat query parameterization as the baseline per Android's SQL‑injection guidance.
- [ ] Avoid `@SkipQueryVerification` (Room) unless you have a documented reason — Room warns that skipping validation is a last resort.

## 34. Expanded Release Gate (additions to §19)

- [ ] Release build is non**‑debuggable** AND debug‑only code paths (logs, dev endpoints, hidden activities) are stripped from the release source set (use `productFlavors`/`buildVariant` separation without debug‑source‑set bleed).
- [ ] **StrictMode** in CI/emulator runs: `detectActivityStarts()`, `detectNonSdkApiUsage()`, `detectCustomSlowCalls()`; penalty `log` + `dropbox`.
- [ ] **Lint release gate**: `lintOptions { abortOnError = true; checkReleaseBuilds = true }`; enable BAL, foreground‑service, permission, and `QUERY_ALL_PACKAGES` checks.
- [ ] No `android:sharedUserId`, no non‑SDK APIs, no dynamic code loading remaining, no `MODE_WORLD_*`, no shared text used as an untrusted Intent extra sink.
- [ ] All sensitive windows flagged with `FLAG_SECURE`; all WebView bridges/file access disabled.
- [ ] Release build passes HWASan/ASan/GWP‑ASan on real hardware; MTE `sync` mode passes before shipping with `async`/default.
- [ ] App survives Android 17's stricter activity‑launches‑from‑BAL, audio, contact‑picker/CP2, local‑network, OTP‑SMS delay, background‑audio, and memory‑limit rules.
- [ ] App survives GrapheneOS Network/Sensors toggles, Storage Scopes/Contact Scopes, hardened_malloc, and MTE‑tagged per‑app crash surfacing.

---

## Appendix A — GrapheneOS verified‑boot keys (attestation whitelist)

Fetch the live list from `https://grapheneos.org/attestation.json` (OpenSSH‑signed at `.sig`; verify with `allowed_signers` via `ssh-keygen -Y verify -f allowed_signers -I contact@grapheneos.org -n "attestation keys" -s attestation.json.sig < attestation.json`). Enforce the `timestamp` against downgrade attacks. Sample keys (rotate by fetching the live JSON):

- `d8f879d10419eddc9fcda6280718be763f6bf12299e1f72df3ea8ad8a8eb7f80` — Pixel 10a
- `55a2d44103e56d5ec65496399c417987ba77730e6488fc60ba058d09fc3caee3` — Pixel 10 Pro Fold
- `141d7fc32af7958a416f2661b37cf6f27bfb376fb5ce616aeaa27a82c7a04f74` — Pixel 10 Pro XL
- `4e8ee8f717754052198ca6d2d3aaa232e2461b4293c0d6f297e519cc778de093` — Pixel 10 Pro
- `3f7415ea26f5df5b14ea6d153256071a7a1af9ce7b0970b7311cc463c7ea02c7` — Pixel 10
- `0508de44ee00bfb49ece32c418af1896391abde0f05b64f41bc9a2dfb589445b` — Pixel 9a
- `af4d2c6e62be0fec54f0271b9776ff061dd8392d9f51cf6ab1551d346679e24c` — Pixel 9 Pro Fold
- `55d3c2323db91bb91f20d38d015e85112d038f6b6b5738fe352c1a80dba57023` — Pixel 9 Pro XL
- `f729cab861da1b83fdfab402fc9480758f2ae78ee0b61c1f2137dd1ab7076e86` — Pixel 9 Pro
- `9e6a8f3e0d761a780179f93acd5721ba1ab7c8c537c7761073c0a754b0e932de` — Pixel 9
- `096b8bd6d44527a24ac1564b308839f67e78202185cbff9cfdcb10e63250bc5e` — Pixel 8a
- `896db2d09d84e1d6bb747002b8a114950b946e5825772a9d48ba7eb01d118c1c` — Pixel 8 Pro
- `cd7479653aa88208f9f03034810ef9b7b0af8a9d41e2000e458ac403a2acb233` — Pixel 8
- `ee0c9dfef6f55a878538b0dbf7e78e3bc3f1a13c8c44839b095fe26dd5fe2842` — Pixel Fold
- `94df136e6c6aa08dc26580af46f36419b5f9baf46039db076f5295b91aaff230` — Pixel Tablet
- `508d75dea10c5cbc3e7632260fc0b59f6055a8a49dd84e693b6d8899edbb01e4` — Pixel 7a
- `bc1c0dd95664604382bb888412026422742eb333071ea0b2d19036217d49182f` — Pixel 7 Pro
- `3efe5392be3ac38afb894d13de639e521675e62571a8a9b3ef9fc8c44fd17fa1` — Pixel 7
- `08c860350a9600692d10c8512f7b8e80707757468e8fbfeea2a870c0a83d6031` — Pixel 6a
- `439b76524d94c40652ce1bf0d8243773c634d2f99ba3160d8d02aa5e29ff925c` — Pixel 6 Pro
- `f0a890375d1405e62ebfd87e8d3f475f948ef031bbf9ddd516d5f600a23677e8` — Pixel 6

The `verifiedBootKey` field is binary; encode as base16 to compare (or convert these hex strings to binary). Store the permitted set and enforce `verifiedBootKey ∈ permittedSet` when `verifiedBootState == SelfSigned`. Add a process to fetch new fingerprints regularly as GrapheneOS adds devices.

---

## Appendix B — GrapheneOS exploit‑mitigation stack (inherited baseline)

For awareness of what your app gets for free and what toggles users may flip:

- **Hardened app runtime** (exec spawning, hardened libc, hardened_malloc).
- **exec spawning**: fresh process via `exec` instead of Zygote clone — ASLR/canary/layout secrets are per‑process, not shared (`Settings > Security & privacy > Exploit protection > Secure app spawning`).
- **hardened_malloc**: out‑of‑line metadata, separate memory regions per size class with high‑entropy random bases and no address‑space reuse; deterministic invalid‑free detection; **zero‑on‑free** + write‑after‑free detection; deterministic + randomized quarantines; fine‑grained randomization; aggressive consistency checks; memory‑protected guard regions >16K with randomized sizes ≥128K; slabs with guard regions for small allocations; random canaries with a leading zero; **hardware memory tagging for slab allocations ≤128K** (probabilistic UAF/inter‑object overflow detection + deterministic small/linear + UAF‑until‑reused‑twice detection).
- **ARMv9**: BTI + PAC return address protection enabled for userspace OS code we build (not only specific apps).
- **Signed integer overflow** made well defined in C/C++ for code where automatic overflow checking is disabled.
- **Hardened kernel**: 4‑level page tables (48‑bit VA, 33‑bit ASLR), basic hardware memory tagging in slab/page_alloc/vmalloc, random canaries with leading zero in slub, **zero‑on‑free** for page allocator and slub, early‑boot memory zeroing, kernel stack zeroing, ptrace/perf attack‑surface reduction, many upstream hardening features, forced kernel module signing (RSA‑4096 + SHA256), lockdown forced‑confidentiality mode, additional consistency/integrity checks on frequently targeted kernel data structures, **BTI + Clang type‑based CFI** on ARMv9, **SCS + PAC return address protection** on ARMv9.
- **ART JIT fully disabled**, replaced with full AOT compilation. Only base‑OS JIT exceptions: V8 (and Vanadium disables it by default with per‑site exception support; seccomp‑bpf per‑process enforcement).
- **Dynamic code loading blocked** for nearly the entire base OS (native and Java/Kotlin classes). Only exceptions: media DRM sandbox in‑memory code loading and Vanadium JIT (per‑site). User‑installed apps can be locked down via three exploit‑protection toggles (Dynamic code loading from memory, Dynamic code loading from storage, WebView JIT).
- **SELinux + seccomp‑bpf** policies hardened for app sandbox; renderer sandbox improvements.
- **Verified boot** enhanced (fs‑verity signed metadata for out‑of‑band APK updates at install and boot; system component versionCode downgrade protection; compressed APEX module support disabled).
- **Enhanced hardware‑based attestation** with more precise version info.
- **Anti‑persistence**: Auditor app + attestation service for hardware‑based security verification and monitoring.

---

## Appendix C — Recommend‑against / pitfalls

- Avoid Gecko‑based browsers (Firefox): no WebView implementation (GeckoView is not WebView), so it runs alongside Chromium WebView doubling attack surface; bypasses/cripples much GrapheneOS hardening; **no internal sandboxing on Android** (the platform offers `isolatedProcess` boolean — trivial to use).
- Avoid piling on browser extensions for "privacy" — privacy theater, increases fingerprinting and cross‑site state.
- Avoid relying on `Play Integrity API` on GrapheneOS — it's blocked and not a security‑justified gate (use hardware key attestation instead).
- Avoid `tor/Tor Browser` monoculture reasoning for security decisions — Tor Browser's security is weak which weakens the privacy protection; need diversity eventually.
- Avoid hidden SSIDs as a "privacy" feature — they get broadcast during scanning and reduce privacy.
- Avoid per‑app splits that exceed 16K page alignment requirements on Android 16+/17.

---

## Appendix D — Verification sources (Part 2 items)

All claims in sections 20–34 were verified against official Android / GrapheneOS documentation (wayback‑cached where `developer.android.com`/`source.android.com` were unreachable in‑session) as of late July 2026. Primary sources:

- `developer.android.com/about/versions/17/behavior-changes-17` — CT default‑on (API 37); ECH used by TLS libs when supported + `<domainEncryption>` NSC element; `ACCESS_LOCAL_NETWORK` runtime permission (NEARBY_DEVICES group, opt‑in existed in 16, mandatory enforcement at 17); Safer Native DCL (`System.load()` → `UnsatisfiedLinkError` for writable native libs); large‑screen orientation/resizability opt‑outs removed for `targetSdk=37`; background audio hardening (FGS always required + WIU‑or‑exact‑alarm‑+‑`USAGE_ALARM`); BAL extended to `IntentSender` + `MODE_BACKGROUND_ACTIVITY_START_ALLOW_IF_VISIBLE` on `ActivityOptions#setPendingIntentBackgroundActivityStartMode`; OTP SMS 3‑hour delay for `targetSdk=37` (broadcast withheld + provider queries filtered); CP2 PII columns removed from Data view (`ACCOUNT_NAME`/`ACCOUNT_TYPE`/`ACCOUNT_TYPE_AND_DATA_SET`) + StrictColumns/StrictGrammar for non‑permissioned queries.
- `developer.android.com/about/versions/17/behavior-changes-all` — Conservative memory limits + `MemoryLimiter:AnonSwap` substring in `ApplicationExitInfo.getDescription()` (via `REASON_OTHER`; no new enum, no manifest attr; `am memory-limiter ignore|manual|status` adb‑managed).
- `developer.android.com/about/versions/17/features/contact-picker` + `developer.android.com/reference/android/provider/ContactsPickerSessionContract` — `android.provider.action.PICK_CONTACTS`, API 37, system‑mediated, **no `READ_CONTACTS` required**, temporary session URI (no `takePersistableUriPermission`), AOSP `com.android.contacts.picker.sessions` authority (system app, **no GMS**). Differs explicitly from legacy `ACTION_PICK`/`ACTION_GET_CONTENT` per the reference.
- `developer.android.com/guide/topics/manifest/application-element` — `android:gwpAsanMode` (`"always"`|`"never"`, default `"never"`); `android:allowNativeHeapPointerTagging` (default `true`); `android:forceQueryable` (default `false`); `android:fullBackupOnly` (Added API 23, default `false`).
- `developer.android.com/reference/android/content/Context` — `bindIsolatedService(...)` + `BIND_SHARED_ISOLATED_PROCESS` (Added API level 34; sharing keyed on `instanceName` parameter; `android:allowSharedIsolatedProcess="true"` required on joining services). Process‑name sharing is the separate `BIND_PACKAGE_ISOLATED_PROCESS`.
- `developer.android.com/reference/android/app/PendingIntent` — `FLAG_ONE_SHOT` (Added API 1, cancels self after one send → prevents replay); `FLAG_IMMUTABLE` (Added API 23, mandatory since API 31). Recommend `FLAG_ONE_SHOT` + `FLAG_IMMUTABLE` whenever a replay would be dangerous.
- `developer.android.com/reference/android/view/WindowManager.LayoutParams` — `FLAG_SECURE` (Added API 1; blocks screenshots, `MediaProjection`, non‑secure displays).
- `developer.android.com/identity/credential-manager` + `developer.android.com/jetpack/androidx/releases/credentials` + `developer.android.com/reference/android/credits/CredentialManager` (also `developer.android.com/reference/android/credentials/CredentialManager`) — framework `CredentialManager` **API 34 (Android 14)**; base `androidx.credentials:credentials` has no Play dependency; `credentials-play-services-auth` is GMS‑only; current stable **1.6.0** / latest preview **1.7.0‑alpha02** (as of mid‑2026). Third‑party `CredentialProviderService` providers deliver passkeys without GMS on API 34+.
- `developer.android.com/identity/sms-retriever` — SMS Retriever requires Google Play services (`com.google.android.gms`); SMS User Consent is part of the same GMS Identity suite. Both unavailable for GMS‑free apps. GMS‑free timely alternative: OTP Autofill via `AutofillManager` (`AUTOFILL_HINT_SMS_OTP` / `AUTOFILL_TYPE_SMS_OTP`) backed by a no‑GMS autofill/IME provider; or user paste.
- `developer.android.com/ndk/guides/hwasan` — HWASan (`-fsanitize=hwaddress -fno-omit-frame-pointer`) on 64‑bit ARM test devices; `wrap.sh` on Android 14+; HWASan OS image flash on supported Pixel hardware for earlier Android.
- `grapheneos.org/features` + `grapheneos.org/usage#app-link-verification` — GrapheneOS honors app `android:memtagMode` opt‑in ("Disable memory tagging, unless the app has opted‑in to it"); App Link verification supported; AOSP `com.android.contacts` system app handles the Android 17 Contact Picker action.

### Removed/not added (verification outcomes)

- The "Android 17 Contact Picker" claim is **VERIFIED** — added as §22.
- "CP2 PII columns removed" is **VERIFIED** (three specific columns: `ACCOUNT_NAME`, `ACCOUNT_TYPE`, `ACCOUNT_TYPE_AND_DATA_SET`, not "all PII"); added as §22 with the precise list and the RawContacts join workaround.
- "MemoryLimiter kill via `REASON_LOW_MEMORY`/new enum" is **NOT** accurate — the correct path is `REASON_OTHER` + `getDescription()` containing `MemoryLimiter:AnonSwap`, **no new enum**, **no manifest attribute**. Added as §26 with the correction.
- "`android:gwpAsanMode="default"` value" is **not** documented as a valid syntax — only `"always"` and `"never"` are valid. Added as §32 with the correction.
- "`bindIsolatedService` sharing keyed on the same process name" is **incorrect** — sharing is keyed on the `instanceName` parameter; process‑name sharing is the separate `BIND_PACKAGE_ISOLATED_PROCESS`. Added as §27 with the correction.
- "Framework `CredentialManager` is Android 15" is **incorrect** — it's API 34 (Android 14). Added as §30 with the correction.
- "Background audio FGS‑or‑exact‑alarm either/or" is **imprecise** — FGS is **required in all cases**; the either/or is WIU vs. exact‑alarm+`USAGE_ALARM` (an additional requirement). Added as §25 with the correction.
- "`System.loadLibrary()` requires read‑only file on Android 17" is **not explicitly documented** (the docs name only `System.load()`); added as §21 restricted to `System.load()`.

---

*Last updated: July 2026. Verify Android 17 SDK docs and the live `grapheneos.org/attestation.json` for the most current behavior and key fingerprints.*