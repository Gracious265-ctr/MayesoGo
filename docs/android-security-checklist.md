# Android security checklist (Phase 9.2)

Result: **PASS** on all Phase 9.2 items.

Verification run on 19 December 2026:

- `./gradlew testDebugUnitTest :app:assembleRelease --console=plain` —
  **BUILD SUCCESSFUL**; **140 tests, 0 failures, 0 errors, 0 skipped**;
  `lintVitalRelease` passed; release APK produced at
  `app/build/outputs/apk/release/app-release-unsigned.apk`.
- `./gradlew :app:assembleDebug --console=plain` — **BUILD SUCCESSFUL**.
- Merged manifests, generated `BuildConfig`, and the R8 outputs
  (`mapping.txt`, `seeds.txt`, `usage.txt`, `configuration.txt`) were inspected
  after the builds.

| # | Item | Result | Evidence |
| --- | --- | --- | --- |
| 1 | R8 enabled for release builds | **PASS** | `app/build.gradle.kts` enables `optimization { enable = true }` for `release`. The former `packageScope` restriction (which excluded `com.mayesogo.app`) was removed, so R8's default scope `**` includes app code. `minifyReleaseWithR8` ran during `assembleRelease`; R8 outputs contain 24 app keep seeds and 1,149 app shrink/removal entries, confirming app classes were processed. |
| 2 | Strip `Log` calls that could expose data | **PASS** | `app/src/main/keepRules/rules.keep` declares `-assumenosideeffects` for `android.util.Log` (`v`, `d`, `i`, `w`, `e`, `wtf`, `println`). R8 applies it in optimized release builds; the rule appears in the generated R8 `configuration.txt`. Debug builds are not minified, so development logging remains available. |
| 3 | Release builds use HTTPS only | **PASS** | `app/build.gradle.kts` requires `mayesogo.releaseApiBaseUrl` to start with `https://`. Generated release `BuildConfig.API_BASE_URL` is `https://api.mayesogo.example/` (or the configured HTTPS URL). The merged release manifest sets `android:usesCleartextTraffic="false"` and has no cleartext network security config. Only `app/src/debug/res/xml/network_security_config.xml` permits cleartext, and it is referenced from `app/src/debug/AndroidManifest.xml` only. |
| 4 | `allowBackup=false`; no exam files are backed up | **PASS** | The merged debug and release manifests both contain `android:allowBackup="false"`. Defense in depth: `app/src/main/res/xml/backup_rules.xml` and `app/src/main/res/xml/data_extraction_rules.xml` exclude every backup domain (`root`, `file`, `database`, `sharedpref`, `external`, and the `device_*` equivalents) from cloud backup and device-to-device transfer. This covers exam packages in `filesDir/exams`, the Room database, and token/device preferences. |
| 5 | `FLAG_SECURE` on the exam window | **PASS** | `ExamSessionScreen` (`app/src/main/java/com/mayesogo/app/ui/screens/ExamSessionScreen.kt`) adds `WindowManager.LayoutParams.FLAG_SECURE` together with `FLAG_KEEP_SCREEN_ON` while the exam screen is composed, and clears both flags on dispose. Verified by code inspection; no screenshot/screen-recording device test is automated. |
| 6 | No keys or tokens are logged | **PASS** | Source scan of `app/src/main/java` found no `Log.*`, `println`, `printStackTrace`, or `System.out/err` calls. `ApiClientFactory` only installs `HttpLoggingInterceptor` when `enableLogging` is true, and uses `Level.BASIC` (request/response lines, not headers or bodies). `NetworkModule` passes `BuildConfig.DEBUG`, which is `false` in release; release R8 can fold away the disabled branch. |
| 7 | Test for process death during an exam | **PASS** | `ExamSessionViewModelTest.processDeathMidExamRestoresSavedAnswersFlagsPositionAndTimer` creates a fresh ViewModel with a fresh `SavedStateHandle` against the persisted repository and verifies the current question, selected option, typed answer, flag, answered/flagged counts, and remaining time survive. Passed in the 140-test run. |
| 8 | Test for timer fallback after a reboot (`bootCount`) | **PASS** | `ExamTimerTest.aChangedBootCountFallsBackToTheWallClockDeadline` verifies the wall-clock fallback when `bootCount` changes, and `ExamSessionViewModelTest.aRebootMidExamFallsBackToTheWallClockAndLogsOneAnomaly` verifies a mid-exam reboot falls back to the wall-clock deadline and records one `CLOCK_ANOMALY` event. Both passed in the 140-test run. |

## Changed files for Phase 9.2

- `app/build.gradle.kts` — remove restrictive R8 `packageScope` so app code is shrunk/optimized.
- `app/src/main/keepRules/rules.keep` — strip `android.util.Log` calls in optimized release builds.
- `app/src/main/AndroidManifest.xml` — reference backup/data-extraction rules and disable cleartext traffic explicitly.
- `app/src/main/res/xml/backup_rules.xml` — exclude all app data from full backup.
- `app/src/main/res/xml/data_extraction_rules.xml` — exclude all app data from cloud backup and device-to-device transfer.
- `app/src/test/java/com/mayesogo/app/ui/exam/ExamSessionViewModelTest.kt` — add process-death and mid-exam reboot fallback tests.
- `docs/android-security-checklist.md` — this checklist.

## How to re-run

```bash
./gradlew testDebugUnitTest
./gradlew :app:assembleDebug
./gradlew :app:assembleRelease
```
