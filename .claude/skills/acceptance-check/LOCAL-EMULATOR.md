# Local emulator stage

For what Robolectric cannot prove. The app deletes and renames files, so this stage only ever touches a dedicated emulator, the AVD `docscanner-acceptance`. A phone may be plugged in at the same time with real documents on it.

The user's machine runs Windows 10 with Android Studio. The SDK is normally in `%LOCALAPPDATA%\Android\Sdk`, with `emulator` and `platform-tools/adb` below it.

## Steps

1. **Find the AVD** with `emulator -list-avds`. If `docscanner-acceptance` is missing, ask the user to create it in Android Studio's Device Manager with that exact name and a Play Store image.
2. **Start it** with `emulator -avd docscanner-acceptance` in the background, and wait until `adb -s <serial> shell getprop sys.boot_completed` prints `1`.
3. **Pin the serial.** Take the `emulator-…` entry from `adb devices` and confirm that `adb -s <serial> emu avd name` prints `docscanner-acceptance`. Set `ANDROID_SERIAL` to it for every following command, Gradle included: without it, `installDebug` installs on every attached device.
4. **Walk through the marked items.** Install with `./gradlew installDebug` (package `com.quint.docscanner.debug`, next to any released app), push a few invented PDFs into a new folder under `/sdcard/Documents`, and drive the app with `adb shell input`, `adb shell uiautomator dump` and `adb exec-out screencap -p`. Look at each screenshot.
5. **Stop the emulator** you started with `adb -s <serial> emu kill`.

A real camera scan stays a manual check by the user.
