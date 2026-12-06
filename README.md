# VolumeBubble

VolumeBubble is a simple Android application that displays a floating bubble for quick volume adjustments. It is built on top of the open‑source Bubbles library and demonstrates how to use chat head style overlays for custom utilities.

![Screenshot](icons/vb_banner.png)

## Building

1. Install Android Studio or ensure that the Android SDK is available on your system.
2. Clone this repository and open it with Android Studio, or use Gradle from the command line:

```bash
./gradlew assembleDebug        # debug APK
./gradlew bundleRelease         # release AAB (unsigned unless signing is configured)
```

Requires JDK 17 or newer (JDK 21 recommended) and the Android SDK (compileSdk 36).

A sample `google-services.json` is provided for development. The build requires permission to draw over other apps when running on the device or emulator.

## Release signing

No secrets are committed. To sign a release build, set the environment variables
`VB_STORE_FILE`, `VB_STORE_PASSWORD`, `VB_KEY_ALIAS`, `VB_KEY_PASSWORD`, or create a
gitignored `keystore.properties` in the repo root with `storeFile`, `storePassword`,
`keyAlias` and `keyPassword`. Without them `bundleRelease` produces an unsigned AAB.

The version lives in `gradle.properties` (`VERSION_CODE`, `VERSION_NAME`) and can be
overridden with `-PVERSION_CODE=n`.

## Usage

Run the app and grant overlay permissions when prompted. Tap **Add Bubble** to place the bubble on your screen. Tapping the bubble shows the system volume controls; dragging the bubble to the trash removes it.

## License

This project is licensed under the [Apache 2.0](LICENSE) license.
