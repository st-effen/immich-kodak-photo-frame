# Immich Photo Frame

A native, full-screen Android slideshow for displaying photos from an Immich
server. It is designed for always-on digital photo frames and supports Android
6.0 (API 23) and later.

## AI disclosure

The application code and project documentation were created with AI assistance
(GitHub Copilot) from the project owner's requirements. The owner did not write
the code manually and tested the application on the target photo frame.

## Features

- Display all images, Immich favorites, or images from a selected album.
- Fetch random batches of up to 100 image IDs instead of loading the entire
  library at once.
- Show complete images without cropping; unused space is filled with black.
- Remember the device orientation across launches and follow stable sensor
  orientation changes.
- Long-press a photo to open its context menu and view its capture date and
  available location metadata.
- Save the server address, API key, source, album, slideshow interval, and
  startup preference on the device.
- Optionally launch the slideshow automatically after the device boots.
- Hide the slideshow controls after five seconds; tap the screen to show them.

## Requirements

- JDK 17
- Android SDK Platform 35 and Build Tools 34.0.0
- Android Debug Bridge (`adb`) to install the app on a device

The Gradle wrapper downloads Gradle and the Android Gradle Plugin as needed.
The Android SDK may also download required components during the first build.
Accept the Android SDK licenses using Android Studio or `sdkmanager`.

## Build

From the project root:

```bash
./gradlew --no-daemon assembleDebug
```

On Windows, use `gradlew.bat` instead. The debug APK is written to:

```text
app/build/outputs/apk/debug/app-debug.apk
```

## Install and configure

Enable USB debugging on the Android frame, connect it to the computer, and
confirm that it is listed by `adb devices`. Then install the debug build:

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Open **Immich Photo Frame** on the device and enter:

1. The Immich server URL, for example `https://immich.example.org`.
2. An Immich API key. Use a dedicated account/key with only the access needed
   to read photos, favorites, and albums.
3. A source: all images, favorites, or a selected album. Load albums first to
   choose one.
4. The slideshow interval in minutes (five minutes by default).

The API key can be temporarily shown using the **Show API key** checkbox.
Enable **Start automatically after the device powers on** to launch the app
after a reboot. Settings are retained across app updates installed with
`adb install -r`.

## Documentation

See [Project and development notes](docs/ARCHITECTURE.md) for the application
structure, Immich API usage, orientation handling, TLS behavior, and publishing
guidance.

## License

Original application source and documentation are licensed under the MIT
License; see [LICENSE](LICENSE). Third-party components are covered by their
own terms, documented in [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).
