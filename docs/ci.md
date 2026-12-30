# Continuous integration for the apps

`.github/workflows/mobile.yml` builds and tests the shared Kotlin module, the Android
app and the iOS app. It runs on pull requests and on pushes to `main` that touch
`shared/`, `android/`, `ios/`, `gradle/`, the root Gradle files, the map styles in
`routing/tiles/style-draft/` (the Android build copies them into its assets) or the
workflow itself, and can be started by hand from the Actions tab.

Every third-party action is pinned to a full commit SHA, with its release tag in a
comment next to it. To update one, look up the new tag's commit with
`git ls-remote https://github.com/<owner>/<repo> refs/tags/<tag>` and replace both.

## Jobs

### shared-tests (Ubuntu)

Runs the common and JVM tests of `shared/` with `KOLTAR_SHARED_ONLY=true`, so
Gradle does not load the Android module or need the Android SDK. Test reports are
uploaded as `shared-test-reports` when the job fails.

```sh
KOLTAR_SHARED_ONLY=true ./gradlew :shared:jvmTest
```

### android-build (Ubuntu, after shared-tests)

Uses the Android SDK that comes with the runner, installs platform 37 if it is
missing, generates the string resources from `shared/strings/` when the
`:shared:generateStrings` task exists, then builds the debug APK and the
instrumented test APK, runs the unit tests and runs lint. Instrumented tests need a
device or emulator and are not run in CI. The APK is kept for 7 days as the `koltar-debug-apk`
artifact; lint and test reports are uploaded as `android-reports` on failure.

```sh
./gradlew :shared:generateStrings   # if the task exists
./gradlew :android:assembleDebug :android:assembleDebugAndroidTest :android:testDebugUnitTest :android:lintDebug
./gradlew :android:connectedDebugAndroidTest   # with a device or emulator attached
```

Locally this needs JDK 21 and an Android SDK with platform 37 (set `ANDROID_HOME`
or `sdk.dir` in `local.properties`).

#### Generated design inputs

- **Tokens.** `android/src/main/kotlin/mu/koltar/ui/theme/DesignTokens.kt` is written
  from Design's `tokens.json` and checked in. After a token change, run
  `python3 android/scripts/design_tokens.py path/to/tokens.json` (it defaults to
  `design/system/tokens.json`) and commit the result. Compose code uses token names
  only through this file.
- **Inter.** The build downloads `Inter-4.1.zip` from the Inter GitHub release,
  checks its SHA-256 and the SIL Open Font License text, and writes the four weights
  into generated `res/font/` with the licence in `res/raw/inter_licence.txt`. No font
  file is kept in git. The zip is cached in `android/build/downloads/`.
- **Icons.** When `design/icons/` exists, every `*.svg` there becomes a vector
  drawable in generated `res/drawable/` (`ic_<name>`, and `ic_nav_<name>` for
  manoeuvres). `KoltarIcons` uses a design drawable when it exists and the matching
  Material Rounded glyph otherwise.

#### Reading the frame-time log

Debug builds log frame times every 5 seconds while the app is in front:

```sh
adb logcat -s KoltarFrames
```

Each report has a `total` line and, on Android 12 and later, a `gpu` line, labelled
with the screen and the glass mode, for example
`navigating/blur total frames=298 p50=6.1ms p90=9.8ms p99=15.2ms worst=21.4ms over16.7ms=2 (0.7%)`
(`/page` is added while a settings page is open). To measure the cost of blur over the map, drive the same route twice,
once with **Settings > Map display > Solid controls** on (`solid`) and once off
(`blur`), and compare p90 and the count over 16.7 ms. Release builds do not register
the listener.

### ios-build (macOS 26, after shared-tests)

Selects the newest installed Xcode 26, builds `KoltarShared.xcframework`
(release), generates `ios/Koltar.xcodeproj` with XcodeGen, then builds and runs
the `Koltar` scheme's tests on the newest available iPhone simulator, with code
signing turned off. The test result bundle is uploaded as `ios-test-results` on
failure.

macOS minutes are limited on a private repository and count ten times Linux
minutes, so the job can be skipped:

- on a manual run, tick **skip_ios**;
- on a pull request, add the `skip-ios` label, which applies from the next push.

On a Mac with Xcode 26 and JDK 21:

```sh
KOLTAR_SHARED_ONLY=true ./gradlew :shared:assembleKoltarSharedReleaseXCFramework
brew install xcodegen
cd ios && xcodegen generate
xcrun simctl list devices available        # pick an iPhone
xcodebuild test -project Koltar.xcodeproj -scheme Koltar \
  -destination 'platform=iOS Simulator,name=iPhone 17' CODE_SIGNING_ALLOWED=NO
```
