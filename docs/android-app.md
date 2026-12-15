# MAXUS 9 Dash: Android app on the car screen

Runs on the Carlinkit Android box and talks to the ELM327 directly over
Bluetooth SPP. No ESP32 and no phone are needed. Source: [`../android/`](../android/).

It is a separate product from the ESP32 inspection device. The app is for the
owner's own car. The ESP32 inspects customers' cars and stays read-only
([`inspection-safety.md`](inspection-safety.md)).

| Stage | Work | Status |
| --- | --- | --- |
| 0 | Pair the box with the ELM327 | done at the car (user, PIN 1234) |
| 1 | Live values | desk: unit tests pass, APK builds. Car pending (H10) |
| 2 | Diag: read DTCs on request | planned |
| 3 | Diag: clear DTCs, one or all, with guards | planned |

Version 0.1.0 sends **read requests only**. Clearing (`04`, `14`) is refused by
`SafetyGate.kt`, a port of `safety.c` with the same test cases.

## Use
1. Turn the ESP32 off. The ELM327 accepts one client at a time.
2. Pair the ELM327 in the box's Bluetooth settings (PIN 1234).
3. Open the app and allow Bluetooth. It picks the paired device whose name
   looks like an OBD adapter. Otherwise choose it under **การเชื่อมต่อ**.
4. Set the car to READY.

The app reads only while it is on the screen. Leaving it closes the Bluetooth
link. A value that is too old turns into `--`. **ตัวอย่าง** shows made-up values
without Bluetooth. **การเชื่อมต่อ** also lists the latest commands and replies.

Gear and vehicle speed are not shown: `B900`, `BA00` and `000D` return nothing
on this car. Motor speed (`B402`) is shown instead.

## Build
JDK 17, Android command-line tools, platform 34, build-tools 34.0.0.
```
cd android
./gradlew testDebugUnitTest assembleRelease
```
- `local.properties` holds `sdk.dir`. `keystore.properties` holds `storeFile`,
  `keyAlias` and `storePassword`. Neither is in git.
- **Back up the keystore and its password.** Without them a new version cannot
  be installed over the old one.
- The APK is `app/build/outputs/apk/release/app-release.apk`.

The unit tests are a **regression guard** on captured and synthetic bytes. They
do not verify anything about the car or the box.
