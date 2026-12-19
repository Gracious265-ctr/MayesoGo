# Test report (Phase 10.0)

Date: 2026-12-19
Environment: Linux (4-thread Intel i5-5300U), PostgreSQL 18.6, Django 6.1.4,
Python 3.15.2, Android Gradle build with JVM unit tests. No emulator or
physical device was available during this review.

## Summary

| Suite | Command | Result |
| --- | --- | --- |
| Backend (Django) | `cd backend && venv/bin/python manage.py test --keepdb` | **239 tests, 0 failures, 0 errors** |
| Android unit (JVM) | `./gradlew testDebugUnitTest` | **140 tests, 0 failures, 0 errors, 0 skipped** |
| Android instrumentation | `./gradlew connectedDebugAndroidTest` | **NOT RUN** - needs a device/emulator |
| Load test (300 students) | `backend/scripts/load_test.py` against Gunicorn 4 workers | **600/600 requests OK, 0 errors** (see `docs/load-test-report.md`) |
| Acceptance walkthrough | `backend/scripts/acceptance_walkthrough.py` | **33/33 checks passed** (see `docs/final-integration-report.md`) |
| Android debug build | `./gradlew :app:assembleDebug` | PASS (run earlier in Phase 9.2 verification) |
| Android release build | `./gradlew :app:assembleRelease` (+ `lintVitalRelease`) | PASS (run earlier in Phase 9.2 verification; R8 optimized, 23,850,081-byte APK) |
| Backend checks | `manage.py check`, `makemigrations --check --dry-run` | No issues, no missing migrations |

Notes:

- The backend suite uses the pre-created `test_mayesogo_db` via `--keepdb`
  because this machine's PostgreSQL cluster reports a collation version
  mismatch (2.43 vs 2.44) when creating a test database from `template1`.
  This is a local environment issue, not a project issue.
- The Android unit-test task was UP-TO-DATE on re-run (Gradle input hashing):
  no Android sources changed since the fresh run of 140 tests earlier in the
  same session.
- The 5 load-test-related files (`backend/scripts/load_test.py`,
  `backend/scripts/acceptance_walkthrough.py`,
  `backend/exams/management/commands/seed_loadtest.py`) are scripts/commands
  exercised by actually running them, not by the Django test suite.

## Section 12 test matrix

Full per-item mapping with evidence is in
`docs/final-integration-report.md` section 2. Short form:

- **PASS with automated evidence (10):** QR from a different exam; walk out
  of the area (3 readings); upload retry without duplicates; token refresh
  before upload; unenrolled package request (404); no correct answers in
  package/API; late sync flagged by `submitted_at` only; 300 simultaneous
  uploads; question edit after publish does not change exam/package/marking;
  session reopen with extra minutes and audit reason.
- **PARTIAL - logic tested, device scenario not executed (7):** mobile data
  off at start; airplane mode during exam; app killed mid-exam; phone
  rebooted; device clock changed; battery death after deadline;
  mock-location app.
- **FAILED:** none.

## Untested items (explicit)

- All `app/src/androidTest` suites (Room DAO tests, migration test, auth
  device test, exam list device test, example instrumented test) - require a
  device.
- Real-device offline scenarios listed above.
- The released APK was not installed or exercised on a device in this review.
