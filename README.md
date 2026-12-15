# Digital Closet — local MVP

The Android debug app connects to the local API for accounts, private photo uploads,
garments and explained outfit suggestions. Non-debug builds retain the shared Compose
`ClosetApp` offline sample-data prototype until an HTTPS API is configured. This is
not a deployed service or a production-ready connected release build.

## Android

Use JDK 17+, Android SDK 36 with Build Tools 36.0.0, and Gradle 9.6.0.
Build Tools 36.1.0 can coexist with 36.0.0 but does not replace the required revision.
Run `gradle :androidApp:testDebugUnitTest
:composeApp:testAndroidHostTest :androidApp:assembleDebug` (add `--offline` when
all dependencies are cached).
The installable debug APK is `androidApp/build/outputs/apk/debug/androidApp-debug.apk`.
Android Studio can open this directory as a Gradle project. A debug APK is automatically
signed for testing; a release build requires its own signing key.

### Project-local Java on Windows

The portable Temurin 17.0.21.1 toolchain is installed outside the checkout.
In a PowerShell session, use it without changing user or machine environment settings:

```powershell
$env:JAVA_HOME = Join-Path $env:LOCALAPPDATA 'opencode\toolchains\digital-closet\temurin-17.0.21.1-2\jdk-17.0.21.1+2'
$env:ANDROID_HOME = Join-Path $env:LOCALAPPDATA 'Android\Sdk'
$env:GRADLE_USER_HOME = Join-Path $env:LOCALAPPDATA 'opencode\caches\digital-closet\gradle'
.\gradlew.bat --offline :androidApp:testDebugUnitTest :composeApp:testAndroidHostTest :androidApp:assembleDebug
```

These settings apply only to the current shell. The first build also needs the
Gradle distribution and public dependencies; omit `--offline` only when those
downloads are authorized. No Java installer, registry changes, or global PATH
changes are required. This local installation is not bundled with the app.

Start the API on the development host with `JWT_SECRET`, `DATABASE_PATH`, and
private `PHOTO_S3_*` storage variables set as described below. The Android
debug app asks whether to connect from an Android emulator or a USB-connected
phone. The emulator uses `http://10.0.2.2:8080`. For a physical phone, enable USB
debugging, select **USB-connected phone**, and run `adb reverse tcp:8080 tcp:8080`
on your computer before signing in. This routes the phone's `127.0.0.1:8080` to
the host API without exposing the API on the local network. Re-run the command
after disconnecting the phone. If multiple devices are connected, select the
physical device with `adb -s <device-serial> reverse tcp:8080 tcp:8080`.
Cleartext traffic is allowed only for loopback development hosts in the debug
variant. The signed photo URL must also be reachable from the chosen device:
for a local storage endpoint at `127.0.0.1:9000`, run
`adb reverse tcp:9000 tcp:9000` on a USB phone. The client accepts HTTPS
or HTTP loopback signed URLs (and `10.0.2.2` for an emulator API), and does
not send the access token to photo storage. Without configured private
storage, photo uploads return 503 and cannot complete the journey.
For a device or distribution, configure an HTTPS API and accessible private
storage first; the non-debug app deliberately remains the offline prototype.
Login tokens remain only in memory; restart or session expiration requires
signing in again. “Leave this device” clears local state, not the server-side
refresh-token session. A live device/storage end-to-end check is still pending.

### Manage garments in the connected app

The closet shows active garments with their private photos. Open **Edit garment**
to change the name, category, color, season, notes, tags, occasions, styles, or
availability. Unchanged fields are omitted from the update request. Commas separate
newly edited tag/occasion/style entries; existing values are preserved if untouched.

Use **Archive** to move a garment out of the active view. **Show archived garments**
opens the archived view, where **Restore** returns it to active status.
**Delete garment** opens a separate confirmation: deletion is permanent and removes
the photo and outfits/feedback referencing that garment. The app removes the row
only after the API confirms deletion with HTTP 204. Failed requests keep the garment
and editing draft; successful mutations are shown before any follow-up refresh.

Photos load only for visible closet rows on a separate, bounded worker pool.
Storage downloads receive no API bearer token, follow no redirects, use no disk
cache, and are limited to 10 MiB. Decoding samples images to at most 1024 pixels
per edge. Failed photo loads have an explicit retry action requesting a fresh signed
URL. Leaving the screen/session cancels the row's work and rejects stale callbacks.

Garment PATCH calls use pinned OkHttp 4.12.0; existing upload/other request paths
remain on their original transport. The newer 5.5.1 Android variant requires a
newer compile SDK than this project's SDK 36, so it is not used.
`GarmentManagementApiTest` exercises the real HTTP boundary on loopback;
`GarmentDraftTest` checks minimal updates and decode bounds.
`IndependentT8BoundaryTest` preserves the independent review's HTTP202/empty-object
probes, and the edit boundary test checks a Spanish Unicode name using explicit UTF-8.
On-device visual,
confirmation/cancellation and private-provider journey checks remain separate.

### Language

Both Android modes (connected debug and offline prototype) support English and
Spanish. Open **Settings → Language** to choose **System**, **English**, or
**Español**. **System** is the initial default: Spanish device locales such as
`es-MX` use Spanish; other device languages fall back to English. A manual choice
overrides the device language and is saved locally across app restarts. Select
**System** again to follow the device language.

Changing the language updates labels, status/error messages, category labels,
sample garment names, and current deterministic outfit explanations without
clearing the current screen or entered information. User-entered garment names
and API wire values are not translated. The language preference is device-local,
not an account or server setting. System-owned screens such as the photo picker
continue to follow Android's configuration.

The shared `AppStrings` catalog can also be supplied by a future iOS host;
automatic locale detection and preference storage are currently wired in the
Android host only. Language resolution, preference reload, and catalog coverage
tests live in `AppLanguageTest`; Android error presentation tests live in
`LanguageSettingsTest`. Run the Android test commands above, then verify both
languages, app restart persistence, and a return to **System** on a device.

## iOS

The shared Compose module declares iOS device and simulator targets on macOS.
An Xcode host application and a macOS build/signing environment are still needed
to run an iOS app; this Windows checkout cannot verify iOS.

## API foundation

`contracts` holds shared, serializable request and response DTOs. `server` is a
Ktor/JVM API. From a local machine with Gradle 9.6 and a JDK 17+ installation,
run `gradle :contracts:serverTest :contracts:testAndroidHostTest :server:test`
to check contracts on JVM and Android plus the HTTP routes. The API listens on
`127.0.0.1:8080` (or the configured `PORT`). Both `GET /health` and
`GET /api/v1/health` return `{"status":"ok"}`. An invalid `PORT` fails at
startup instead of silently using 8080. This is not a deployed API.

### Local API configuration

Set `JWT_SECRET` to a fresh, unpadded base64url encoding of at least 32 random
bytes. For example, generate a key with
`openssl rand -base64 32 | tr '+/' '-_' | tr -d '='`. Export the values in your
shell before starting the API. `.env.example` lists the supported variables;
the server does not load `.env` files itself.
`JWT_SECRET` is required and a missing, malformed, or undersized value stops
startup before the server listens. `JWT_ISSUER` defaults to `digital-closet`,
`JWT_AUDIENCE` defaults to `digital-closet-client`, and `DATABASE_PATH` defaults
to `data/digital-closet.sqlite`; set the database path to a writable
server-side SQLite file. The initial versioned schema migration runs before the
server accepts requests.

Run `./gradlew --offline :server:run` after exporting those variables (omit
`--offline` only when approved public dependencies are not cached). Gradle
resolves dependencies from the public Google Maven, Maven Central, and Plugin
Portal repositories; no GitHub or Maven credentials are required.

### Authentication and profile API

- `POST /api/v1/auth/register` and `POST /api/v1/auth/login` accept the shared
  `RegisterRequest` and `LoginRequest` DTOs and return `SessionResponse`.
- `POST /api/v1/auth/refresh` accepts `RefreshRequest`; each successful refresh
  rotates its random refresh token, and replaying a replaced token is denied.
- `DELETE /api/v1/auth/session` accepts the current refresh token in
  `RefreshRequest` and revokes it. It intentionally returns `204` even when
  the supplied token is already invalid.
- `GET /api/v1/profile` and `PUT /api/v1/profile` require a bearer access token.
  The profile owner comes from the verified JWT subject; request bodies cannot
  select another account. Unknown JSON fields (including `ownerId`) and malformed
  request bodies are rejected with a `400` `ApiError` response.

Passwords are stored as per-user PBKDF2-HMAC-SHA256 hashes. SQLite stores only
refresh-token hashes; access JWTs are signed and expire after 15 minutes, while
refresh tokens expire after 30 days. Keep the database on the server: SQLite
is not part of the mobile client. These routes are local MVP functionality,
not a deployed API.

### Private photos and garments (local API)

Photos are stored outside SQLite in a **private S3-compatible bucket**. Configure
`PHOTO_S3_ENDPOINT`, `PHOTO_S3_BUCKET`, `PHOTO_S3_REGION`, `PHOTO_S3_ACCESS_KEY`
and `PHOTO_S3_SECRET_KEY` together in the server process environment. The
endpoint must be HTTPS, except that `http://localhost` and `http://127.0.0.1`
are allowed for local development. The server never reads credentials from the
AWS default provider chain. Without explicit photo storage configuration,
authenticated photo uploads return `503`; no bucket is contacted.

`PHOTO_MAX_BYTES` defaults to 10485760. `PHOTO_ALLOWED_TYPES` defaults to
`image/jpeg,image/png,image/webp`; these variables restrict issued upload
requests. Configure the private bucket to reject disallowed objects as well:
the API checks actual content type and byte count using an object HEAD before
confirming a photo, but cannot prevent storage consumption by a holder of an
issued URL. Credentials must stay outside the repository. The server does not
load `.env` files.

- `POST /api/v1/media/upload-url` accepts `contentType` and `byteSize` and
  returns a five-minute signed PUT URL, required request headers and an opaque
  upload ID. Upload the image with those headers directly to private storage.
- `POST /api/v1/media/{id}/confirm` verifies the object's actual size and MIME
  type. A missing or mismatched upload returns `409` without creating a garment.
- `POST /api/v1/garments` accepts a confirmed `uploadId`, category, color, tags,
  season and notes, plus optional name, occasions and styles. The `outerwear`
  category is supported. The API derives ownership from the access token; clients
  cannot supply an owner or object key.
- `GET /api/v1/garments` lists only the caller's garments. Optional `category`,
  `color`, `tag` and `style` query parameters filter results. `GET /{id}`, `PATCH /{id}`
  and `DELETE /{id}` under `/api/v1/garments` also require ownership.
  `PATCH` can edit name, occasions and styles and set `status` to `active`,
  `unavailable` or `archived`; deletion
  removes the private object before deleting the garment record, so a storage
  failure leaves the record available for a retry.
- `GET /api/v1/media/{id}/read-url` issues a five-minute signed GET URL only
  for the photo owner after confirmation. Signed URLs are bearer capabilities:
  do not log or share them. Clean up abandoned uploads in storage with a
  bucket lifecycle policy; an upload never referenced by a garment is not
  automatically removed in this local slice.

The V2 SQLite migration adds owner-scoped media and garment metadata without
storing image bytes. A private bucket, backup plan and live provider are
deployment responsibilities, not configured by these local tests.

### Outfit recommendations (local API)

All `/api/v1/outfits` routes require an access token and use its owner identity:

- `POST /generate` accepts `{"limit":5}` (1–20) and returns ranked outfits,
  missing items, and a brief explanation when no complete combination exists.
- `GET /{id}` reads an outfit; `POST /{id}/replace-item` accepts
  `{"garmentId":"...","replacementId":"..."}` and checks the replacement's
  category, availability, and owner before updating the combination.
- `POST /{id}/save` marks a generated outfit as saved; `GET /saved` lists saved
  and worn outfits. `POST /{id}/feedback` accepts `{"signal":"LIKE"}`,
  `DISLIKE`, `WORN`, or `NEVER_SUGGEST_AGAIN`; an optional `garmentId` targets a
  piece in the outfit. No-repeat excludes the exact recorded combination, not
  its constituent garments in other combinations.

The V3 SQLite migration stores outfits, their owner-scoped garment references
and feedback. Generation persists the returned candidates; repeated calls
create new records. V4 adds garment name, occasions and styles, defaulting to
empty metadata for existing garments. Requested occasion or style filters only
match explicitly tagged garments; missing metadata does not claim a match.
Invalid filters or limits return `400`. Deleting a garment also removes outfits containing it and their
feedback in the garment's database transaction. The local tests do not prove
a live photo bucket is private.

### Wishlist ideas (local API)

The authenticated `/api/v1/wishlist-items` routes use the caller's account:
`GET /` lists ideas; `POST /` creates one with exactly one of `category` or
`piece` and a `reason`; `PATCH /{id}` updates the reason or status (`pending`,
`added`, `discarded`); and `DELETE /{id}` removes an idea. Other accounts
cannot read or edit these records. The V5 SQLite migration persists them
under the account.

### Account and photo deletion (local API)

`DELETE /api/v1/account` requires the caller's bearer token and
`{"password":"..."}` for password re-verification. It returns
`202 {"status":"pending"}` and does not accept an owner ID. The account is
marked as deleting before the response: existing access tokens, login, refresh,
and new signed-upload requests are rejected immediately.

The V6 SQLite migration durably records pending deletion requests. The server
waits for the maximum signed photo URL lifetime plus a one-minute clock-skew
margin, then deletes every private object listed in `media_uploads`, including
unattached uploads. It retries failed object cleanup every 30 seconds and on
server startup. Account data is purged in an FK-safe transaction only after all
object deletions succeed; storage errors leave the request and account data
pending for retry.

## Next milestone

Connect the mobile client to these local API routes and replace the demo
garments. Do not treat demo state as durable.
