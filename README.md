# leave-now
Personal Android app for London public transport: live departures judged by your own walking speed, and an alarm when it is time to leave

## Building

Needs JDK 21 and the Android SDK.

```bash
./gradlew assembleRelease testDebugUnitTest lint
```

Keep logic such as walk time, catchability and alarm state free of Android types, so it runs in JVM unit tests under `app/src/test`.

## Dependencies

Gradle refuses any plugin or library that does not match `gradle/verification-metadata.xml`, which holds the trusted signing keys, and checksums for whatever they do not cover. The public keys are in `gradle/verification-keyring.keys`. The Android system images that Robolectric downloads while the tests run do not go through Gradle, so this does not cover them.

After adding or updating a dependency, on Linux as in CI, run:

```bash
./gradlew --write-verification-metadata sha256,pgp --export-keys help assembleRelease testDebugUnitTest lint
```

Review the diff before committing: a new key, or an artifact that used to be signed and no longer is, needs an explanation. Gradle never removes old entries, so delete those of versions no longer used. If CI still reports a missing entry, repeat the command with an empty `GRADLE_USER_HOME`.

Dependabot opens pull requests each week for newer versions of libraries, plugins, Gradle and the GitHub Actions (`.github/dependabot.yml`). It does not update the verification metadata. CI can still pass, because keys are often trusted for every version of a library, so a green run does not mean anyone has reviewed the new version. When an update brings in something the trusted keys and checksums do not cover, CI fails until you run the command above on its branch, review the diff and push it. These are version updates, not vulnerability alerts.

`androidx`, `com.android` and `com.google.android`, with their subgroups, come only from Google's repository, and everything else only from Maven Central. `settings.gradle.kts` sets this once, for plugins and libraries alike. A library that Google publishes only in its own repository under another group, such as `com.google.firebase`, needs that group added to the filter. A plugin published only on the Gradle plugin portal needs that repository added back, limited to its groups. Any other new repository must also be declared as a Gradle registry in `.github/dependabot.yml`, or Dependabot proposes no updates for what only it holds.

When the Gradle wrapper downloads a Gradle distribution, it refuses a zip that does not match `distributionSha256Sum` in `gradle/wrapper/gradle-wrapper.properties`. It does not check a distribution that is already installed in `GRADLE_USER_HOME`. To update Gradle, take the new version's binary-only (`-bin`) checksum from https://gradle.org/release-checksums/ and run:

```bash
./gradlew wrapper --gradle-version <version> --gradle-distribution-sha256-sum <checksum>
```

## Installing

Every push to `main` publishes a signed APK. Download the `leave-now-<commit>` artifact from that CI run, unzip it, and run:

```bash
adb install -r leave-now.apk
```

The version code is the number of commits on `main`, so rewriting its history can stop updates installing.

## Signing

CI signs the APK with one key, kept in the Doppler project `shared`, config `stg_leave_now`, as `ANDROID_KEYSTORE_BASE64` and `ANDROID_KEYSTORE_PASSWORD`. The `stg` is only where it sits: this is the app's permanent key. Pull requests never receive it and build unsigned. On `main`, a separate CI job that runs no Gradle or test code fetches the key and signs the APK the build job produced.

**Never replace the key.** Android refuses an update signed with a different one, and reinstalling the app erases its data.

The key was created on 2026-12-22 with `scripts/create-signing-key.sh shared stg_leave_now`, which refuses to run again. CI reads it with the `DOPPLER_TOKEN` Actions secret, a read-only token for that config. To replace the token (never the key), signed in to `doppler` and `gh`:

```bash
doppler configs tokens create github-actions -p shared -c stg_leave_now --plain | gh secret set DOPPLER_TOKEN -R alexsiri7/leave-now
```
