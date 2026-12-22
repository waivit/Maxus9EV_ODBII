# Working on this repo with Claude

EVLiveCheck (earlier EV Dash) is an Android app that shows live data of electric cars through an ELM327 adapter.
The repo also holds ESP32 firmware and Python tools. It is **public**.

## Read first
- `docs/android-app.md`: what the app does. `docs/car-profiles.md`: how a car is described.
- `docs/field-kit.md`: how data is collected in a car, and the file format.
- `docs/findings/00-hypotheses.md`: what is open, testing or confirmed.

## Rules
1. **The car is only read.** Never add a write, reset, session change or security access.
   Every command goes through `SafetyGate.kt`. Do not loosen it.
   Clearing codes is the one exception. It is fixed to the MAXUS 9 in `Clear.kt`.
2. **No VIN and no serial numbers** (`F190`, `F18C`): not requested, not stored, not
   committed. No raw field kit files in Git, only frames that were read through.
3. **Nothing is "confirmed" before a test in that car.** Unit tests and public sources do
   not confirm anything. Wrong conclusions stay in the notes with a dated correction.
4. **Other people's work is evidence, not code.** Name the source and its licence in a
   finding. Do not copy code.
5. No diagnosis, cause or repair advice for a particular car.
6. Say what a change does and wait for the owner's yes before editing. Ask before every
   push and every release.
7. Code comments and documents in English.

## Work on the app
- Car data belongs in `android/app/src/main/assets/cars/<id>.json`, not in Kotlin.
  MAXUS 9 must keep working exactly as before.
- Build and test with JDK 17 and Android SDK 36. There are two flavors, `github` and `play`:
  `cd android && ./gradlew testGithubDebugUnitTest lintGithubDebug lintPlayDebug assembleGithubDebug assemblePlayDebug`
- Screens as pictures, without a phone (never sends anything to a car):
  `./gradlew testGithubDebugUnitTest -PdashReview=out -Pandroid.useAndroidX=true`,
  then look in `app/build/review/out`.
- Release builds need the owner's key. A debug build cannot replace the released app on a
  phone: uninstall first.

## Sending work back
Fork, one branch per topic, then a pull request. Say what was tested in a car and what was
not. Stage files one by one, never `git add .`.
