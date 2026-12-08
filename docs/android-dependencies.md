# Android dependencies

Pinned in `gradle/libs.versions.toml`. This is the stack the app actually
builds with, not just an intention.

| Area | Library | Version |
| --- | --- | --- |
| Build | AGP | 9.5.3 |
| Build | Gradle wrapper | 9.6.0 |
| Build | Kotlin / Compose compiler | 2.2.10 |
| Build | KSP | 2.2.10-2.0.2 (pinned by AGP 9.5) |
| Compose | BOM | 2026.02.01 |
| Compose | Material 3, UI, tooling | from the BOM |
| Navigation | `navigation-compose` | 2.8.0 |
| Lifecycle | `lifecycle-viewmodel-compose` | 2.8.4 |
| DI | Hilt | 2.60.1 |
| DI | `hilt-navigation-compose` | 1.2.0 |
| Local data | Room | 2.7.2 |
| Background | WorkManager | 2.9.1 |
| Location | Play Services Location | 21.3.0 |
| QR | ML Kit barcode scanning | 17.3.0 |
| QR | CameraX | 1.3.4 |
| Network | Retrofit / converter-gson | 2.11.0 |
| Network | OkHttp logging interceptor | 4.12.0 |
| Test | OkHttp MockWebServer | 4.12.0 |
| Test | `kotlinx-coroutines-test` | 1.9.0 |

Package name: `com.mayesogo.app` | minSdk 26 | compileSdk 37.

Permissions: `INTERNET`, `ACCESS_FINE_LOCATION`, `ACCESS_COARSE_LOCATION`
(Android 12+ requires coarse and fine together), `CAMERA`. Backups are disabled
(`android:allowBackup="false"`). Use `window.setFlags(FLAG_SECURE)` on the exam
screen.

## Networking and auth (phase 4.2)

- The base URL is a `BuildConfig.API_BASE_URL` field. Debug reads
  `mayesogo.apiBaseUrl` from `local.properties` (falling back to
  `http://10.0.2.2:8000/` for the emulator). Release reads
  `mayesogo.releaseApiBaseUrl`, defaults to an HTTPS placeholder and the build
  fails if it is not HTTPS. Both values must end with `/`.
- `app/src/debug/res/xml/network_security_config.xml` permits cleartext only in
  debug builds, for the local Django server. Release keeps Android's default
  (cleartext blocked).
- Tokens live in SharedPreferences encrypted with an AES-256-GCM key from the
  Android Keystore (`KeystoreTokenStore`). `androidx.security:security-crypto`
  is deprecated and is not used.
- An OkHttp `Authenticator` refreshes the access token on a 401 and retries the
  request once. Login and refresh requests are never retried. A 401/403 from the
  refresh endpoint clears the session; a network error keeps it for a later
  retry.
- `AuthRepository` exposes the stored session as a `StateFlow`. Navigation
  follows that flow, so signing in, signing out and a failed refresh all move
  the back stack without a separate event bus.

### Running the app against the local server

```bash
# Laptop LAN address for a phone, in local.properties:
mayesogo.apiBaseUrl=http://192.168.1.10:8000/

# Emulator: either use 10.0.2.2 or tunnel the port:
adb reverse tcp:8000 tcp:8000
```

Start Django with `python manage.py runserver 0.0.0.0:8000` and include the
laptop's address (or `10.0.2.2`) in `ALLOWED_HOSTS`.

### Auth tests

`AuthRepositoryTest` runs on the JVM with MockWebServer. The opt-in
`AuthRepositoryDeviceTest` exercises the real Keystore and the live server:

```bash
adb reverse tcp:8000 tcp:8000
./gradlew :app:connectedDebugAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.studentId=DEMO001 \
  -Pandroid.testInstrumentationRunnerArguments.password=<password>
```

Without the runner arguments the device test is skipped.

### Exam list tests

- `ExamListViewModelTest` (JVM) covers the status mapping (upcoming, ready,
  downloaded, in progress, submitted, synced, closed), the countdown text and
  the offline/error refresh states.
- `ExamDaoTest` (device) checks that a refresh keeps the downloaded package,
  prunes unpublished exams without losing exams that have a local session, and
  returns exams in start order.
- `ExamListDeviceTest` is opt-in like the auth device test. It logs in, refreshes
  the live list into Room, reopens the database without any network call, and
  checks the cached exams are still there.

## Build notes

- AGP 9 uses built-in Kotlin. KSP 2.2.10-2.0.2 still registers generated
  sources through `kotlin.sourceSets`, so `gradle.properties` keeps
  `android.disallowKotlinSourceSets=false`. Remove it after moving to a KSP
  release that supports AGP 9 built-in Kotlin directly.
- Room 2.6.1 cannot run under the KSP2 compiler that AGP 9.5 requires
  (`unexpected jvm signature V`). Room 2.7.2 is the first KSP2-compatible
  release and is the version used here.
- `buildConfig = true` is enabled in `app/build.gradle.kts` for the API base
  URL. Changing `local.properties` may need a configuration-cache refresh;
  rebuild with `--no-configuration-cache` if an old URL is still used.
- Versions are not upgraded without a build reason; see `AGENTS.md`.
