# Local emulator stage

For what Robolectric cannot prove. The app deletes and renames files, so this stage only ever touches a dedicated emulator, the AVD `docscanner-acceptance`. A phone may be plugged in at the same time with real documents on it.

The user's machine runs Windows 10 with Android Studio in `G:\AndroidStudio`. The SDK is in `%LOCALAPPDATA%\Android\Sdk`, with `emulator` and `platform-tools/adb` below it; neither is on the `PATH`. `JAVA_HOME` is unset: point it at `G:\AndroidStudio\jbr` for Gradle.

## Steps

1. **Check the setup.** `emulator -accel-check` must report WHPX as usable, and `emulator -list-avds` must list `docscanner-acceptance`. Otherwise ask the user to:
   - turn on the Windows feature "Windows Hypervisor Platform" (needs admin rights and a restart)
   - create the AVD in Android Studio's Device Manager with that exact name and a Google Play x86_64 image
2. **Start it** with `emulator -avd docscanner-acceptance -no-snapshot` in the background, and wait until `adb -s <serial> shell getprop sys.boot_completed` prints `1`. The first boot took about 90 seconds.
3. **Pin the serial.** Take the `emulator-…` entry from `adb devices` and confirm that `adb -s <serial> emu avd name` prints `docscanner-acceptance`. Set `ANDROID_SERIAL` to it for every following command, Gradle included: without it, `installDebug` installs on every attached device.
4. **Walk through the marked items.** Install with `./gradlew installDebug` and start `com.quint.docscanner.debug/com.quint.docscanner.MainActivity` (next to any released app). Create an archive under `/sdcard/Documents` with at least one folder in it, push invented PDFs into that folder if the check needs them, and pick the archive in the system folder picker. Drive the app with `adb shell input`, `adb shell uiautomator dump` and `adb exec-out screencap -p`. Look at each screenshot.
5. **Stop the emulator** you started with `adb -s <serial> emu kill`, and wait until it is gone from `adb devices`.

In Git Bash, set `MSYS_NO_PATHCONV=1` for `adb` commands, or `/sdcard/…` is rewritten to a Windows path.

`uiautomator dump` omits the **Scan** button. Take its position from a screenshot.

## Scanning

The ML Kit scanner runs on the emulator, without a Google account. Import an invented page from the gallery:

1. Push a JPEG of a page on a darker background to `/sdcard/Pictures`, then register it: `adb shell am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d file:///sdcard/Pictures/<name>.jpg`.
2. Suppress the full-screen hint that covers the scanner: `adb shell settings put secure immersive_mode_confirmations confirmed`.
3. On a new AVD, tap **Scan** once and wait for Google Play services to download the scanner (about 20 seconds). Then leave the scanner with **Close** or **Cancel**, and **Discard** if asked: its session survives a restart of the app.
4. Tap **Scan**, wait until `dumpsys activity activities` shows `DocumentScanningActivity` as `topResumedActivity`, and tap the gallery button, left of the shutter, within about a second. Auto capture otherwise photographs the television in the emulator's virtual room after about 3 seconds. Send both taps and the wait in one `adb shell` call to be fast enough. On a 1344x2992 screen the gallery button is at `306 2280`.
5. Select the image in the photo picker, then **Done**, **Next**, and **Save** in the app's own dialog.
6. Pull the PDF from the archive and look at it: the page is cropped and straightened.

Scanning paper with a real camera stays a manual check by the user.
