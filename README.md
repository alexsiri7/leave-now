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

CI signs the APK with one key, kept in the Doppler project `shared`, config `stg_leave_now`, as `ANDROID_KEYSTORE_BASE64` and `ANDROID_KEYSTORE_PASSWORD`. The `stg` is only where it sits: this is the app's permanent key. Pull requests never receive it and build unsigned.

**Never replace the key.** Android refuses an update signed with a different one, and reinstalling the app erases its data.

The key was created on 2026-12-22 with `scripts/create-signing-key.sh shared stg_leave_now`, which refuses to run again. CI reads it with the `DOPPLER_TOKEN` Actions secret, a read-only token for that config. To replace the token (never the key), signed in to `doppler` and `gh`:

```bash
doppler configs tokens create github-actions -p shared -c stg_leave_now --plain | gh secret set DOPPLER_TOKEN -R alexsiri7/leave-now
```
