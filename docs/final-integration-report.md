# Final integration and acceptance review (Phase 10.0)

Date: 2026-12-19
Scope: the whole MayesoGo system - Django REST backend + admin and the Android
app - reviewed without adding features. Environment: Linux, 4-thread Intel
i5-5300U, PostgreSQL 18.6, Django 6.1.4 / Python 3.15.2, Android build via
Gradle with JVM unit tests (no emulator running during this review).

## Verdict

**Not yet production-ready.** No automated check is failing, but the
end-to-end offline scenarios in the section 12 test matrix (airplane mode,
app kill, reboot, dead battery) have only been exercised at the unit-test
level in this environment; they have not been run on a physical device or
emulator in this review. Per the Phase 10.0 constraint, production readiness
is not claimed while those scenarios remain untested end-to-end.

## 1. Lifecycle walkthrough (confirmed)

The complete lifecycle was walked over HTTP against a throwaway database
(`mayesogo_acceptance_db`) using `backend/scripts/acceptance_walkthrough.py`,
which drives the real URL routing, middleware, serializers, views and admin
through the Django test client:

**33/33 checks passed.** Steps, in order:

| Step | Check | Result |
| --- | --- | --- |
| Admin | Admin UI login and `/admin/`, users, courses, enrolments pages render | PASS |
| Lecturer | Questions (MCQ, true/false, short answer) and exam with venue created; admin publish action (from the exam changelist) publishes v1, builds the snapshot/package, writes an audit row | PASS |
| Invigilator | QR page renders a PNG data URI in the open window, is `noindex, nofollow` + `no-cache`, is audited, and the payload carries exam id, package version and the derived key | PASS |
| Student | Login via `/api/auth/login`; access token refresh via `/api/auth/refresh` | PASS |
| Student | Exam list shows exactly the published enrolled exam | PASS |
| Student | Package download: 200, `application/octet-stream`, `X-Package-Version` and `X-Package-SHA256` match the exam; body is encrypted (no plaintext question text) | PASS |
| Student | Unenrolled student gets 404; unpublished exam package gets 404 | PASS |
| Student | Full session upload (`PUT /api/sessions/<uuid>/`) with start location, 3 answers (MCQ, true/false, short answer) and 4 events is accepted; server returns `RECEIVED`/`SUBMITTED`, correct totals, `late=false` | PASS |
| Student | Retry of the same upload creates no duplicate answers/events | PASS |
| Server | Objective marking runs on submit: score 2/8, `needs_manual_marking=true` | PASS |
| Server | Late sync (submitted past the deadline) is accepted and flagged `late=true`; a `CLOCK_ANOMALY` event sets `time_anomaly` | PASS |
| Lecturer | Grade view renders the essay row; posting a mark re-marks the result to 6/8 with `needs_manual_marking=false` | PASS |
| Admin | Release action marks the result released, sets `released_at`, and writes an audit row | PASS |
| Student | `/api/results/` returns exactly the released result (6.00/8.00) and nothing else | PASS |
| Isolation | Student is redirected (302) from `/admin/` and from the grade view | PASS |
| Leakage | No `is_correct` field or correct-option id appears in any captured API response | PASS |

Reproduce (the script defaults to the throwaway database and refuses to
touch the main one unless `DATABASE_NAME` is set explicitly):

```bash
createdb -h 127.0.0.1 -U luanar -T template0 -O luanar mayesogo_acceptance_db
cd backend && DATABASE_NAME=mayesogo_acceptance_db venv/bin/python manage.py migrate
cd .. && backend/venv/bin/python backend/scripts/acceptance_walkthrough.py
```

## 2. Test matrix (section 12) - status per item

Legend: **PASS (test)** = automated test passes; **PASS (walk)** = verified in
the lifecycle walkthrough; **PARTIAL** = logic covered by unit tests but the
device-level scenario was not executed; **UNTESTED** = not executed in this
environment.

| # | Scenario | Status | Evidence |
| --- | --- | --- | --- |
| 1 | Download exam, mobile data off, start at venue | PARTIAL | Package download PASS (walk). GPS-unlocks-QR and QR-starts-session logic PASS (Android unit tests `aFixInsideTheRadiusUnlocksTheQrScan`, `theQrCodeStartsTheSessionAndNavigates`, `startsASessionAndRecordsTheLocationAndQrEvents`). With mobile data actually off on a device: UNTESTED. |
| 2 | Airplane mode during the exam, answer all, submit | PARTIAL | Local save/queue logic PASS (Android `submittingMarksTheSessionPendingAndSchedulesTheUpload`, `noConnectionIsReportedAsOffline`, `retryingAFailedUploadResetsItAndQueuesIt`, `SessionSyncEngineTest`); server shows RECEIVED PASS (walk, load test). End-to-end on a device: UNTESTED. |
| 3 | App killed mid-exam, then reopened | PARTIAL | PASS (Android unit test `processDeathMidExamRestoresSavedAnswersFlagsPositionAndTimer`). Actual process kill on device: UNTESTED. |
| 4 | Phone rebooted mid-exam | PARTIAL | PASS (Android unit tests `aRebootMidExamFallsBackToTheWallClockAndLogsOneAnomaly`, `aChangedBootCountFallsBackToTheWallClockDeadline`). Actual reboot on device: UNTESTED. |
| 5 | Device clock changed | PARTIAL | Anomaly is logged and server stores `time_anomaly` PASS (walk + Android clock tests). Detection is best-effort; limitation documented in `docs/known-limitations.md`. |
| 6 | Battery dies, charged after deadline | PARTIAL | Overdue attempts auto-submit on next open PASS (Android `overdueInProgressAttemptsAreAutoSubmittedAndQueued`, `theTimerAutoSubmitsWhenItReachesZero`). Real battery/device scenario: UNTESTED. |
| 7 | QR from a different exam | PASS (test) | Android `aQrCodeForAnotherExamIsRejectedWithoutStarting`, `rejectsAQRCodeForAnotherExam`, `rejectsAQRCodeForAnotherPackageVersion`, `rejectsAPackageThatDoesNotMatchTheQRCode`. |
| 8 | Mock-location app enabled | PARTIAL | Start blocked and `MOCK_LOCATION` logged once per run PASS (Android `aMockLocationBlocksTheStart`, `mockLocationIsLoggedOncePerContinuousRun`, `rejectsAMockLocationAndStillZeroesTheKey`). On a real device: UNTESTED. |
| 9 | Walk out of the area during the exam | PASS (test) | Android `leftAreaNeedsThreeConsecutiveOutsideReadings`; exam continues while logging (`aLocationExamLogsChecksLeftAreaAndMockEventsWithoutBlocking`). |
| 10 | Upload retried after a dropped connection | PASS (test + walk) | Backend `test_duplicate_upload_gives_the_same_state`; walkthrough retry check (no duplicates); Android retry/queue tests. |
| 11 | Upload after the access token expired | PASS (test + walk) | Android `expiredAccessTokenIsRefreshedAndTheRequestIsRetried`, `aMissingAccessTokenIsRefreshedBeforeTheUpload`, `aFailedRefreshSurfacesTheMessage`; backend refresh endpoint PASS (walk, `test_refresh_returns_a_new_access_token`). |
| 12 | Student not enrolled requests the package | PASS (walk + test) | 404 in the walkthrough; backend exam-list/package tests. |
| 13 | Inspect package and API responses - no correct answers | PASS (test + walk) | Backend `test_package_decrypts_and_never_contains_is_correct`, `test_is_correct_never_appears_in_the_package`, `test_no_api_serializer_exposes_is_correct`, `test_published_package_has_no_correctness_flags`; walkthrough leakage scan. |
| 14 | Late sync after the exam window | PASS (test + walk) | Backend `test_late_submission_is_flagged`, `test_submission_at_the_deadline_is_not_late`, `test_extra_minutes_move_the_deadline`; walkthrough late=true only when `submitted_at` is late. |
| 15 | 300 simultaneous uploads | PASS (load test) | `docs/load-test-report.md`: 300/300 uploads, 0 errors, upload phase 10.7 s (~28 req/s), p95 10.1 s under a simultaneous burst. Full 300-login phase takes ~202 s on this host because of password hashing. |
| 16 | Edit a question after publish | PASS (test) | Backend `test_snapshot_does_not_change_when_the_live_question_is_edited`, `test_question_used_by_a_published_exam_is_frozen`, `test_marking_reads_the_snapshot_not_the_live_bank`, `test_publishing_freezes_content`. |
| 17 | Phone fails; admin reopens on a replacement device | PASS (test) | Backend `test_reopen_sets_in_progress_adds_minutes_and_logs_reason`, `test_reopen_action_goes_to_reason_form_then_updates_session`, `test_reopen_requires_a_reason`; device-reset approval tests in accounts. |

Result: 10 items fully PASS with automated evidence; 7 items PARTIAL (logic
covered by unit tests, device-level scenario untested). No item FAILED.

## 3. Cross-cutting review

### Authentication
- JWT access/refresh via `djangorestframework-simplejwt`; login accepts a
  student id or a username with exactly one required; failed logins are
  indistinguishable (unknown user, wrong password, inactive account).
- Per-IP login throttle (10/min), per-student upload throttle (60/min),
  request-body limit (2 MiB), `NUM_PROXIES=0` by default so spoofed
  `X-Forwarded-For` does not rotate throttle identities.
- Walkthrough confirmed login and refresh; students cannot reach admin or
  admin-only views (302).

### Role isolation
- API endpoints require `IsStudent`; package/results querysets are scoped to
  the authenticated student; session uploads reject another student's
  session UUID (403); lecturers are scoped to their own courses in admin
  (`LecturerScopedAdminMixin`, tested).
- Admin pages are staff-only; the QR page is `staff_member_required`.

### Package encryption
- Exam packages are AES-GCM encrypted with a key derived from the exam salt
  and `EXAM_MASTER_KEY` (HKDF); the package carries no `is_correct`,
  `key_salt` or master key. The QR payload carries the per-exam key by
  design (MVP trade-off, documented).

### QR handling
- Staff-only page, only inside the start window, audited on every view, key
  never logged or cached (`no-cache`, `noindex`), rendered as a PNG data URI
  (not plaintext). Photographed-code sharing remains a documented residual
  risk.

### Correct-answer protection
- Marking uses the frozen snapshot, never the live bank.
- Serializer scan test covers every API serializer including nested ones;
  API and package response tests assert `is_correct` is absent; the
  walkthrough scanned all responses captured in the lifecycle.

### Audit logging
- Audit rows are written for publish, QR views, result release, session
  reopen, time extension, unpublish (with reason) and device-reset approval;
  `audit_log` is read-only in admin. The walkthrough confirmed publish, QR
  view and release rows.

### Input validation
- DRF serializers validate the login and the whole session payload
  (`exam_id`, `package_version`, question/option membership, status,
  `submitted_at` required for submitted statuses, `MAX_ANSWERS`/`MAX_EVENTS`);
  `upload_session` re-checks published state, snapshot version, enrolment and
  the start window. Oversized bodies are rejected (413) before parsing.
- 300 load-test uploads with valid payloads produced 0 errors; invalid
  payloads are covered by the backend API tests.

## 4. Remaining gaps before production

1. Run the offline/device scenarios (matrix items 1-6, 8) on a real device or
   emulator: airplane mode, process kill, reboot, clock change, battery death.
2. Run the Android instrumentation tests (`app/src/androidTest` - Room DAOs,
   migrations, auth/device, exam list) on a device; they were not executed in
   this review.
3. Configure a shared cache for throttle counters if multi-worker consistency
   matters (currently per-process LocMemCache: the effective login limit is
   10/min per worker).
4. Follow `docs/implementation-plan.md` Phase 10.1 for deployment files, and
   set production secrets/`DEBUG=False`/`ALLOWED_HOSTS` as described in
   `docs/security-review.md`.
