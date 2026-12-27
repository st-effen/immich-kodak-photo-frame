# Project and development notes

## Overview

Immich Photo Frame is a small Java Android application. It runs as a
full-screen `Activity`, reads configuration from private app preferences, and
uses Immich's HTTP API to retrieve images for a slideshow.

The application code and project documentation were created with AI assistance
(GitHub Copilot) from the project owner's requirements. The owner did not write
the code manually and tested the application on the target photo frame.

The current Android configuration targets API 28 and supports API 23 and
newer. The project compiles against Android SDK Platform 35. The app has been
tested on an Android 6.0.1 Rockchip-based photo frame.

## Source layout

| Path | Purpose |
| --- | --- |
| `app/src/main/java/de/steffen/immichframe/MainActivity.java` | Settings screen, Immich requests, photo batches, slideshow, controls, and orientation handling |
| `app/src/main/java/de/steffen/immichframe/BootReceiver.java` | Starts the activity after boot when auto-start is enabled |
| `app/src/main/java/de/steffen/immichframe/ImmichTls.java` | Builds a TLS socket factory using Android system roots plus ISRG Root X1 |
| `app/src/main/res/raw/isrg_root_x1.pem` | The ISRG Root X1 certificate used for legacy Android trust compatibility |
| `app/src/main/AndroidManifest.xml` | Permissions, launcher activity, and boot receiver |
| `app/build.gradle` | Android application ID, SDK levels, and Java compatibility |

## Runtime behavior

### Immich requests

The app sends the API key in the `x-api-key` request header. It uses:

- `GET /api/albums` to populate the album selector.
- `POST /api/search/random` with `size: 100` and a `filter` object to retrieve
  a random batch of images. The image type is specified as
  `filter.type.eq: "IMAGE"`, favorites as `filter.isFavorite.eq: true`, and a
  selected album as `filter.albumIds.any: [albumId]`.
- `GET /api/assets/{id}/thumbnail?size=preview` to download each displayed
  image.
- `GET /api/assets/{id}` on demand to show capture date and available location
  metadata from the asset's EXIF information.

The slideshow shuffles each returned batch locally. A later random batch may
contain images that appeared in an earlier batch; cross-batch de-duplication is
not implemented.

### Preferences and credentials

Settings are stored in the app's private `SharedPreferences` file named
`frame_settings`. Writes that must survive a power loss use synchronous
`commit()`. The settings include the server URL, API key, selected source and
album, interval, auto-start preference, and last stable screen orientation.

The API key is stored in the app's private data area; it is not separately
encrypted by the application. Android app sandboxing applies, and Android
backup is disabled in the manifest. Do not include real API keys, personal
server URLs, or device-specific settings in source control or issue reports.
Use a dedicated Immich API key with the minimum required access.

### Orientation and display

The app restores its saved portrait or landscape orientation at startup. An
`OrientationEventListener` tracks subsequent movement and persists a new
orientation after it remains stable for approximately 1.2 seconds. A dead
zone around diagonal sensor readings helps prevent accidental changes when
the frame is slightly tilted.

Images use `FIT_CENTER`, preserving their aspect ratio and showing the entire
image. Any unused area remains black. The top-right controls and bottom status
bar are hidden after five seconds without touch; the first touch reveals them.
A long press on the displayed image opens a context menu with its capture date
and location when Immich has that metadata.

### Boot behavior

`BootReceiver` listens for `BOOT_COMPLETED`. It starts the app only when the
saved `autostart` preference is enabled. Auto-start is enabled by default and
can be changed in the app settings.

## TLS and network security

HTTPS is recommended. For compatibility with older Android versions, the app
combines the system certificate trust with the ISRG Root X1 certificate
included in the project. It does not disable certificate-chain validation or
hostname verification.

The manifest permits cleartext traffic to support servers configured with
HTTP, but HTTP sends the API key without transport encryption. Use HTTPS
whenever possible and verify the server's certificate and hostname if a TLS
connection fails. Do not work around certificate errors by disabling
verification or trusting arbitrary certificates.

## Build and install

Requirements:

- JDK 17
- Android SDK Platform 35
- Android SDK Build Tools 34.0.0
- `adb` for device installation

Build the debug APK:

```bash
./gradlew --no-daemon assembleDebug
```

Install or update it on a connected device:

```bash
adb devices
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

The `-r` option updates the app without clearing its private settings. The
project does not currently define an automated test suite.

## GitHub publishing notes

The repository ignores Gradle build output, local SDK configuration, APK/AAB
packages, common local signing files, and session-local metadata. Before
publishing, check the staged files for API keys, private server addresses,
signing credentials, or personal data.

The original application source and documentation are licensed under the MIT
License in the repository root. Third-party components retain their own terms;
see [`THIRD_PARTY_NOTICES.md`](../THIRD_PARTY_NOTICES.md).

After creating an empty repository on GitHub, publish this local `main` branch
with:

```bash
git add .
git commit -m "Initial commit"
git remote add origin https://github.com/OWNER/REPOSITORY.git
git push -u origin main
```

Replace `OWNER/REPOSITORY` with the GitHub account and repository name. Review
the staged file list before committing to ensure it contains no credentials or
personal data.
