# leave-now
Personal Android app for London public transport: live departures judged by your own walking speed, and an alarm when it is time to leave

## Building

Needs JDK 21 and the Android SDK.

```bash
./gradlew assembleRelease bundleRelease testDebugUnitTest lint
```

Keep logic such as walk time, catchability and alarm state free of Android types, so it runs in JVM unit tests under `app/src/test`. Test screens there too, with Robolectric and Compose's test rule: it opens the real screens, types and taps, without an emulator. A scenario in `openspec/specs/` is tested there unless only Android can show it.

The code in `shared` is for the iPhone too, so `shared/src/commonMain` must be free of Java as well as Android. The build above does not notice a Java type there: only the iPhone build does. Tests of shared code are also in `app/src/test`.

What only Android can show, such as the alarm surviving a killed process or a restart, or the map being drawn without a network, is tested on a device by `:device-tests`, with one trip through the app. An emulator is slow, so do not add a test there for anything else. These tests run outside the app's process, against a `deviceTest` build of the app that makes up TfL's answers. They erase the app's data and set a lock-screen PIN for a while, so use an emulator, without a PIN of its own. CI uses Android 14 (API 34) with the `default` system image: Google's own apps can push the app's notification off the screen. With only that emulator connected, and `ANDROID_HOME` set to the Android SDK:

```bash
scripts/device-tests.sh
```

CI runs the same.

A unit test in `app/src/test` can carry the same mark, from `trip/ExpectedToFail.kt`. While its assertion fails it is skipped, with the reason in the test report; once it passes, the run fails until the change that built it removes the mark. `trip/OnTheWay.kt` is where that change connects its code to the tests.

### iPhone

The iPhone app plans journeys, and has the map, the settings and the saved places. It follows a journey and sets its alarm with AlarmKit, so the alarm sounds on silent and without the app. While the app is not open, the iPhone alone decides when it may check the journey again. A trip that the user starts is followed until it ends, also with the screen off, if precise location is allowed; without that, only while the app is open.

Needs a Mac with Apple silicon, Xcode 26.1 or newer, JDK 21, the Android SDK and [XcodeGen](https://github.com/yonaskolb/XcodeGen), which makes the Xcode project from `iphone/project.yml`:

```bash
cd iphone
xcodegen
open LeaveNow.xcodeproj
```

Then run the `LeaveNow` scheme on an iPhone simulator. Xcode builds the shared code itself. For a pull request, CI compiles only the Kotlin code for the iPhone. After a merge that changes something the iPhone app is built from, it builds the whole app on a Mac with `scripts/iphone-build.sh`, but does not run it. To go through the app on a simulator, run `scripts/iphone-test.sh` on a Mac. It plans a journey with TfL's live answers, and puts pictures of that in `iphone/build/pictures`.

## Dependencies

Gradle refuses any plugin or library that does not match `gradle/verification-metadata.xml`, which holds the trusted signing keys, and checksums for whatever they do not cover. The public keys are in `gradle/verification-keyring.keys`. The Android system images that Robolectric downloads while the tests run do not go through Gradle, so this does not cover them. Nor does it cover the tools, such as LLVM, that the Kotlin compiler for the iPhone downloads itself from `download.jetbrains.com`. The iPhone's MapLibre comes through Xcode, which checks it against the checksum in the revision that `iphone/project.yml` pins.

After adding or updating a dependency, run this on Linux:

```bash
./gradlew --write-verification-metadata sha256,pgp --export-keys help assembleRelease bundleRelease testDebugUnitTest lint assembleDeviceTest
```

Review the diff before committing: a new key, or an artifact that used to be signed and no longer is, needs an explanation. Gradle never removes old entries, so delete those of versions no longer used. Files that only the iPhone build uses are not recorded on Linux: on a Mac, run `./gradlew --write-verification-metadata sha256,pgp --export-keys :shared:linkDebugFrameworkIosSimulatorArm64` too. If CI still reports a missing entry, repeat the command with an empty `GRADLE_USER_HOME`.

Dependabot opens pull requests each week for newer versions of libraries, plugins, Gradle and the GitHub Actions (`.github/dependabot.yml`). It does not update the iPhone's MapLibre: for that, set `revision`, and the version in the comment above it, in `iphone/project.yml`. It does not update the verification metadata. CI can still pass, because keys are often trusted for every version of a library, so a green run does not mean anyone has reviewed the new version. When an update brings in something the trusted keys and checksums do not cover, CI fails until you run the command above on its branch, review the diff and push it. These are version updates, not vulnerability alerts.

`androidx`, `com.android` and `com.google.android`, with their subgroups, come only from Google's repository, and everything else only from Maven Central. `settings.gradle.kts` sets this once, for plugins and libraries alike. A library that Google publishes only in its own repository under another group, such as `com.google.firebase`, needs that group added to the filter. A plugin published only on the Gradle plugin portal needs that repository added back, limited to its groups. Any other new repository must also be declared as a Gradle registry in `.github/dependabot.yml`, or Dependabot proposes no updates for what only it holds.

When the Gradle wrapper downloads a Gradle distribution, it refuses a zip that does not match `distributionSha256Sum` in `gradle/wrapper/gradle-wrapper.properties`. It does not check a distribution that is already installed in `GRADLE_USER_HOME`. To update Gradle, take the new version's binary-only (`-bin`) checksum from https://gradle.org/release-checksums/ and run:

```bash
./gradlew wrapper --gradle-version <version> --gradle-distribution-sha256-sum <checksum>
```

## Map

The app draws its map of London from `app/src/main/assets/map`, and never asks a service for map data. `london.pmtiles` covers everywhere that TfL's lines and buses go, from Reading to Shenfield, at zooms 7 to 14, and holds only what the style in `MapStyle.kt` draws. The data is OpenStreetMap's, under the Open Database License, as published by [Protomaps](https://docs.protomaps.com/basemaps/downloads). To make it again from a newer build:

```bash
scripts/make-map.sh <build, as YYYYMMDD>
```

Then put the build and the date in the comment at the top of the script. Each new version adds about 39 MB to the repository for good, so do this rarely.

The street names are in the app's own typeface, as glyphs made from `figtree.ttf` with [fonttools](https://github.com/fonttools/fonttools) and `build_pbf_glyphs` from [sdf_font_tools](https://github.com/stadiamaps/sdf_font_tools) (`cli-v1.5.1`). Only the ranges for Latin letters and punctuation are included:

```bash
mkdir in
fonttools varLib.instancer shared/src/commonMain/composeResources/font/figtree.ttf wght=600 -o in/Figtree-SemiBold.ttf
build_pbf_glyphs in out
cp out/Figtree-SemiBold/{0-255,256-511,8192-8447}.pbf app/src/main/assets/map/glyphs/Figtree-SemiBold/
```

## Installing

Every push to `main` publishes a signed APK. Download the `leave-now-<commit>` artifact from that CI run, unzip it, and run:

```bash
adb install -r leave-now.apk
```

The version code is the number of commits on `main`, so rewriting its history can stop updates installing.

## Google Play

Every push to `main` also publishes a signed app bundle, `leave-now.aab`, as the `leave-now-bundle-<commit>` artifact.

Play's API cannot take an app's very first upload, so do that one by hand: create the app in Play Console and upload the bundle to the internal testing track. Before that upload, choose the app signing key in Play Console. If Google generates it, the Play version cannot update an APK installed from CI, or the other way round: switching means uninstalling, which erases the app's data. To avoid that, give Play the existing key from Doppler as the app signing key.

Play also asks for a declaration of the app's `specialUse` foreground service, under App content, with a description and a video. It counts down to when the user must leave for a journey they followed, follows the live prediction of its departure, checks the journey with TfL and alerts when it changes, and sounds the alarm. The subtype in `AndroidManifest.xml` says the same. A second service of that type goes on showing the current step of a started trip, and vibrating to get off and when the next ride is coming, by its expected times while Android does not let the app read the location, so the declaration has to say that too.

The same page asks for a declaration of the `location` foreground service, which follows a trip that the user started: it reads the position to show the current step on the trip page and in a notification, and to decide when to vibrate to get off (also vibrating when the next ride is coming), with the screen off too, until the user arrives or ends the trip. Its use case is navigation. The app starts it while it is open and never asks for background location. Until this is declared, Play may refuse CI's uploads.

When Play has a newer version, the app offers it on opening, downloads it while the app stays in use, and then shows a Restart button. While a journey is followed or a trip is on, it neither asks nor shows the button. Play has updates only for a copy signed with the same key as its own version, on a phone whose Google account has the app from Play.

To install from Play, add your Google account as an internal tester in Play Console, then open the opt-in link from there on your phone.

After the first upload, CI can upload every later bundle to the internal testing track. In a Google Cloud project, enable the Google Play Android Developer API and create a service account. Give that account permission to release to testing tracks in Play Console, then store its JSON key:

```bash
gh secret set PLAY_SERVICE_ACCOUNT_JSON -R alexsiri7/leave-now < service-account.json
```

Without that secret, CI skips the upload and stays green. CI's uploads take turns, and CI also skips one when it has already uploaded that commit's bundle or a newer one. It does not know about bundles uploaded by hand. When an upload fails, CI waits three minutes and tries once more, because Play's API is at times briefly unavailable. While Play Console still shows the app itself as a draft, Play refuses anything but draft releases. Until that changes, set the Actions variable `PLAY_RELEASE_STATUS` to `draft` and roll each release out by hand in Play Console:

```bash
gh variable set PLAY_RELEASE_STATUS -R alexsiri7/leave-now --body draft
```

## Signing

CI signs the APK and the Play bundle with one key, kept in the Doppler project `shared`, config `stg_leave_now`, as `ANDROID_KEYSTORE_BASE64` and `ANDROID_KEYSTORE_PASSWORD`. The `stg` is only where it sits: this is the app's permanent key. Pull requests never receive it and build unsigned. On `main`, a separate CI job that runs no Gradle or test code fetches the key and signs what the build job produced.

**Never replace the key.** Android refuses an update signed with a different one, and reinstalling the app erases its data.

The key was created on 2026-12-22 with `scripts/create-signing-key.sh shared stg_leave_now`, which refuses to run again. CI reads it with the `DOPPLER_TOKEN` Actions secret, a read-only token for that config. To replace the token (never the key), signed in to `doppler` and `gh`:

```bash
doppler configs tokens create github-actions -p shared -c stg_leave_now --plain | gh secret set DOPPLER_TOKEN -R alexsiri7/leave-now
```
