# leave-now
Personal Android app for London public transport: live departures judged by your own walking speed, and an alarm when it is time to leave

## Building

Needs JDK 21 and the Android SDK.

```bash
./gradlew assembleRelease testDebugUnitTest lint
```

Keep logic such as walk time, catchability and alarm state free of Android types, so it runs in JVM unit tests under `app/src/test`.

## Installing

Every push to `main` publishes a signed APK. Download the `leave-now-<commit>` artifact from that CI run, unzip it, and run:

```bash
adb install -r leave-now.apk
```

The version code is the number of commits on `main`, so rewriting its history can stop updates installing.

## Signing

CI signs the APK with one key, kept in Doppler as `ANDROID_KEYSTORE_BASE64` and `ANDROID_KEYSTORE_PASSWORD`. Pull requests never receive it and build unsigned.

**Never replace the key.** Android refuses an update signed with a different one, and reinstalling the app erases its data.

One-time setup, needing the `doppler` and `gh` command-line tools, signed in. Runs on `main` fail until it is done. Create a Doppler project and config first (here `leave-now` / `prd`), then:

```bash
scripts/create-signing-key.sh leave-now prd
doppler configs tokens create github-actions -p leave-now -c prd --plain | gh secret set DOPPLER_TOKEN -R alexsiri7/leave-now
```
