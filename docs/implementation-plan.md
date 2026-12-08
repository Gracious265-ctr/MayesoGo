# MayesoGo: Technical Implementation Plan

*Architecture review, database review, phased roadmap and ready-to-paste OpenCode prompts*

## 1. How to use this document

This plan is written for one developer working on Fedora Linux, testing on a Samsung Galaxy A07, and using OpenCode as a coding assistant. Read sections 2 to 5 (design and review) once, follow the phases in section 6 in order, and paste the prompts from sections 9 to 11 one at a time.

Status: the starter scaffold has not been compiled and nothing has been tested. Time estimates are rough guesses for part-time solo work, not measurements.

## 2. Target architecture

```
ANDROID APP (Kotlin, Compose)                 SERVER (Django, DRF, PostgreSQL)
 Screens -> ViewModels -> Repositories  <--HTTPS-->  api: serializers, views, urls
 Room (offline) + files (exam package)               services: packaging, crypto, marking, export
 WorkManager (sync) + Retrofit                       Django admin (lecturers)
 Location, QR scan, FLAG_SECURE, timer               Invigilator page (QR for staff)
```

**Android layers**

- ui: Compose screens and ViewModels (StateFlow), one Activity with Navigation Compose.
- data: Room database, Retrofit API, repositories, token storage.
- platform: location, QR scanning, crypto, sync worker.
- Dependency injection: Hilt is recommended because it makes testing easier.

**Server layers**

- Apps: accounts, academics, exams, api.
- Business logic lives in services (packaging, crypto, marking, exports), never inside views, so it can be unit tested.
- Configuration comes from environment variables (.env), never from Git.

**Core flows**

1. Download: the student fetches the encrypted exam package before the start time and stores it as a file.
2. Unlock: at the venue, the student passes the GPS check and scans the invigilator QR code, which carries the decryption key.
3. Take: questions are decrypted and every answer is saved locally at once.
4. Sync: on submit, a WorkManager job uploads the session (idempotent) and retries until the server confirms.
5. Mark: the server marks objective answers, flags written answers for the lecturer, and releases results.

**Exam lifecycle**

1. Draft: the lecturer builds the exam.
2. Published: content is frozen into a versioned snapshot and package.
3. Downloaded: the student's phone holds the verified, encrypted package.
4. Venue verified: the GPS check and QR scan succeed (or an audited override is used).
5. Active: answers are saved locally as they are given.
6. Submitted locally: the student has finished; upload is pending.
7. Synced: the server has acknowledged the session.
8. Marked: objective answers are marked; written answers wait for the lecturer.
9. Released: the student can see the result.

The server enforces these transitions, and a submitted session can never return to Active. The phone records the actual submission time; the server records when it received the upload.

## 3. Architecture and database review: findings

Findings are ranked High, Medium or Low. Each has a fix in the revised design (sections 4 and 5).

### High

| # | Finding | Fix |
| --- | --- | --- |
| H1 | The QR code carries one key for the whole exam. A photo of it shared on WhatsApp lets anyone holding the downloaded package decrypt it remotely. | Show the QR only on the staff-only invigilator page, and only inside the start window. Log every view. Accept and document the residual risk for the MVP. A signed token instead of a key does not fix photo sharing, because a token shown to the whole room can be replayed too. Later options: wrap the key per venue or room. |
| H2 | The location check runs on the phone, so the server cannot verify it. It is evidence, not enforcement. | Say so in the UI and in the report. Log all checks, flag mock locations, and let the lecturer review. Optional later: Play Integrity checks. |
| H3 | The login token may expire before the student regains internet, so the upload would be rejected. | Use a refresh token (for example 14 days) stored encrypted on the device. The sync worker refreshes the access token before uploading. |
| H4 | The server design does not yet say what it validates on upload. | Validate: student enrolled, exam published, session started inside the window, one session per student, questions belong to the exam, options belong to the question, payload size limits. Accept a late sync, but flag a late submission. |
| H5 | The timer relies on elapsedRealtime, which resets on reboot, and students can change the device clock. | Store both anchors plus the boot count. After a reboot, fall back to wall-clock time and log a CLOCK\_ANOMALY event. Auto-submit at timeout. |
| H6 | A published exam points at live question-bank rows, so editing a question afterwards changes an exam students already downloaded. | Freeze a versioned snapshot at publish (see section 4). The package and the marking both read from the snapshot, never from the live bank. |

### Medium

| # | Finding | Fix |
| --- | --- | --- |
| M1 | The exam package is stored as a BLOB in Room. Large blobs hurt SQLite, and a ByteArray in a data class breaks equals. | Store the package as a file in app-private storage; keep its path and SHA-256 in Room. |
| M2 | Answer.response is free text, so multiple-choice answers are ambiguous. | Store selected option IDs as a list plus optional text. Add answered\_at and revision. Store a per-session random seed so shuffling is reproducible. |
| M3 | Device binding is a single field on the user. | Add a devices table with admin approval and reset. |
| M4 | Admin actions (reopen, extend time, override location, manual marks) are not audited. | Add an audit\_log table. |
| M5 | Editing an exam after students download it would break the package. | Lock exam content on publish; add package\_version and package\_sha256. |
| M6 | Android auto-backup could copy exam files to the cloud. | Set allowBackup to false, or exclude exam files in backup rules. |
| M7 | The unlock key is stored in plain text in the database. | Derive it: key = HKDF(server master key, exam id, per-exam salt). Store only the salt. |
| M8 | Many students reconnecting at once will spike the server. | Idempotent uploads in one transaction, bulk writes, database indexes, several Gunicorn workers, simple rate limiting. |
| M9 | Time zone handling is unspecified. | Set USE\_TZ to True and TIME\_ZONE to 'Africa/Blantyre'; store UTC, display local time. |
| M10 | Result lacks who marked it and when. | Add graded\_by, graded\_at, released\_at. |

### Low

- Rooted devices and emulators can defeat client checks; log what you can detect and do not rely on it.
- Screen pinning needs the user's consent, so treat it as a deterrent only.
- Location is personal data. Collect it only during the exam, tell students, and set a retention period; check Malawi's current data protection law.

### Keep as is

UUID sessions created on the phone, server-side marking, one attempt per student, the session-event audit trail, the offline-first design, and correct answers never leaving the server.

### Decisions to settle before phases 5 and 6

1. **Offline login.** Students log in and the app stores a refresh token and a cached profile before the exam, so downloaded exams open with no internet and no new login.
2. **Offline unlock.** The MVP puts the per-exam key in the QR code, shown only on the staff page inside the start window and logged. A later upgrade is a key wrapped by an Android Keystore key at download time and released by a signed, venue-bound token, which raises the bar for casual leaks but not for a rooted phone. Record the choice in docs/decisions.md before prompts 2.3 and 5.3 run.
3. **Device failure.** If a phone dies or breaks mid-exam, the answers already saved stay on that phone. The lecturer or admin can reopen the session on a replacement device with extra minutes through an audited override. If the phone is unrecoverable, the case is reviewed manually; uploading answer drafts whenever a connection happens to be available is a possible later feature, not part of the MVP.

## 4. Revised database design

**Server (PostgreSQL) changes**

| Table | Change |
| --- | --- |
| users | Login with student\_id (unique). Add must\_change\_password. Remove bound\_device\_id. |
| devices (new) | user, device\_id, label, approved, first\_seen\_at, last\_seen\_at. |
| exams | Remove unlock\_key. Add key\_salt, package\_version, package\_sha256, published\_at, grace\_minutes, results\_release\_at. Remove center\_lat, center\_lng, radius\_m and wifi\_name (a venue replaces them) and add a venue reference. Content is frozen in an exam\_snapshot at publish. |
| exam\_sessions | Add seed, app\_version, package\_version, late, time\_anomaly, extra\_minutes (admin override). Keep UNIQUE(exam, student). |
| answers | Replace response with selection (list of option IDs) and text. Add answered\_at and revision. Keep UNIQUE(session, question). |
| session\_events | Add seq (client counter) with UNIQUE(session, seq) so re-uploaded events never duplicate. Add event types NO\_FIX, LOCATION\_OVERRIDE and CLOCK\_ANOMALY. |
| results | Add graded\_by, graded\_at, released\_at. |
| audit\_log (new) | actor, action, target\_type, target\_id, detail (JSON), at. |
| venues (new) | name, latitude, longitude, radius\_m, wifi\_name, is\_active. Venues are reusable, and an exam references one. |
| exam\_invigilators (new) | exam, user, venue. Says who may open the QR page for which exam. |
| exam\_snapshots (new) | exam, package\_version, snapshot (JSON: questions, options with correctness flags, marks, order, instructions), created\_at. Created at publish and never edited; marking reads from it. |

**Indexes:** exam\_sessions(exam\_id), exam\_sessions(student\_id), answers(session\_id), session\_events(session\_id, seq), enrollments(student\_id), exams(start\_at).

**Android (Room) changes:** the exams table stores packagePath and packageSha256 instead of a blob; sessions add seed, bootCount and packageVersion; session\_events add seq; answers store the selection as a JSON string plus text and revision.

## 5. API contract

| Method and path | Who | Purpose |
| --- | --- | --- |
| POST /api/auth/login | any | student\_id and password; returns access and refresh tokens |
| POST /api/auth/refresh | any | new access token |
| GET /api/exams/ | student | published exams for the student's courses |
| GET /api/exams/{id}/package/ | student | encrypted package, with version and SHA-256 in headers |
| PUT /api/sessions/{uuid}/ | student | idempotent upload of a whole session (answers and events) |
| GET /api/results/ | student | released results |
| /admin/ | lecturer, admin | courses, questions, exams, marking, exports |
| /invigilator/exams/{id}/qr/ | staff | QR page, available only inside the start window |

**Exam package:** JSON containing exam id, version, duration, location rules, and questions with options (never is\_correct), compressed with gzip, then encrypted with AES-256-GCM. File layout: a 12-byte nonce, then ciphertext plus the 16-byte tag. Python's AESGCM output (ciphertext with the tag appended) matches what Android's Cipher expects.

**QR payload:** a short JSON with a version number, the exam id and the base64 key.

**Session upload body (fields):** exam\_id, device\_id, app\_version, package\_version, seed, started\_at, submitted\_at, status, start\_location (lat, lng, accuracy\_m, is\_mock), answers (question\_id, selection, text, answered\_at, revision), events (seq, type, at, lat, lng, accuracy\_m, is\_mock, inside\_area).

**Upload rules:** the token's user must own the session; reject unknown questions or options; for each answer keep the highest revision; ignore events already stored (same session and seq); respond with the session id, status RECEIVED, server time, the late flag, and counts of answers and events received.

## 6. Development phases

| Phase | Goal | Done when | Rough effort |
| --- | --- | --- | --- |
| 0 | Audit the scaffold, repo hygiene | Git repo, .gitignore, written audit of scaffold problems | 2-3 days |
| 1 | Backend core | Migrations run; admin works; demo data; login API | 1-2 weeks |
| 2 | Package and QR | Encrypted package downloads; QR page works; crypto test vector exists | 1 week |
| 3 | Sessions and marking | Upload is idempotent and validated; auto-marking and results work | 1-2 weeks |
| 4 | Android foundation | App builds with all dependencies; login and exam list work against the real server | 1-2 weeks |
| 5 | Download and unlock | Package downloads, verifies and decrypts on the phone; GPS plus QR start flow works offline | 2 weeks |
| 6 | Exam-taking | A full exam can be taken offline with timer, auto-save and submit | 2-3 weeks |
| 7 | Sync and results | Submitted exams upload reliably after offline periods; student sees results | 1-2 weeks |
| 8 | Lecturer tooling | Map picker, manual marking, exports, activity report, audited admin actions | 1-2 weeks |
| 9 | Hardening and testing | Test matrix passes; security checklist done; load test run | 2 weeks |
| 10 | Pilot | Deployed on a server; trial with a small real class | 1-2 weeks |

The total is roughly 15 to 22 weeks part-time, as a guess. Build the backend (phases 1 to 3) first, because the phone app depends on it, then the Android app (phases 4 to 7).

## 7. How to use the OpenCode prompts

1. Download this document as Markdown and save it in your project as docs/implementation-plan.md, so OpenCode can read it.
2. Commit before every prompt: `git add . && git commit -m 'before prompt 1.1'`.
3. Start OpenCode in the project root and check that AGENTS.md (section 8) exists. If OpenCode offers a plan agent, run the prompt there first, read the plan, then let the build agent implement it.
4. Paste one prompt per session. Never combine prompts.
5. Run the tests and the app yourself, and read the diff. Review security code (crypto, login, marking, permissions) line by line.
6. If the result is wrong, undo with Git and rerun with a tighter prompt. When something fails, paste the exact error back, not a summary.

Every prompt follows the same shape: Context, Task, Constraints, Acceptance criteria.

Use one Git branch per phase (for example feature/phase-1-backend) and commit when its acceptance criteria pass. Merge only after you have run the tests and read the diff; an assistant reporting that a phase is complete is not proof.

## 8. AGENTS.md (paste into the project root)

```
# MayesoGo
Offline-first, location-verified exam system for Malawian institutions.
Android app (Kotlin, Jetpack Compose, Room, WorkManager) plus a Django REST backend (PostgreSQL).

## Rules
- Read README.md, docs/database-design.md and docs/implementation-plan.md before changing code.
- Correct answers (options.is_correct) must NEVER be sent to the app or appear in any API response.
- Server business logic goes in backend/<app>/services/, not in views.
- Never hardcode secrets. Use environment variables (.env, listed in .gitignore).
- Do not upgrade Gradle, Kotlin, AGP or library versions unless a build error requires it. Ask first.
- Android package: com.mayesogo.app. minSdk 26.
- Time zone: Africa/Blantyre. Store UTC.
- Write tests for services (marking, crypto, packaging) and for Room DAOs.
- Make small changes. After each task, list the files changed and how to run the tests.
- Ask before deleting files or running destructive commands. Never reset or drop the database, keep existing migrations, and explain any destructive migration before writing it. Never present placeholder code as finished work; say what is stubbed. Do not implement features outside the current prompt.

## Commands
Backend: cd backend && source venv/bin/activate && python manage.py test
Android: ./gradlew assembleDebug  and  ./gradlew testDebugUnitTest
```

## 9. Prompts for phases 0 to 3 (backend)

### Prompt 0.1: audit only

```
Context: This repo is the MayesoGo scaffold (see README.md and docs/database-design.md). It was generated without being compiled or run.
Task: Audit only. Do not change any files. Read everything under backend/ and android/. Produce a report listing (1) syntax or import errors, (2) things that will fail at build or migrate time, (3) mismatches with sections 3 and 4 of docs/implementation-plan.md, (4) missing pieces needed for phase 1.
Acceptance: a prioritised list with file paths and line numbers. No edits.
```

### Prompt 0.2: repository hygiene

```
Task: Add a .gitignore covering Python (venv, __pycache__), Django (.env, local database files, media), Android Studio and Gradle (.gradle, build, local.properties, .idea) and OS files. Create backend/.env.example listing DJANGO_SECRET_KEY, DJANGO_DEBUG, ALLOWED_HOSTS, DATABASE_NAME, DATABASE_USER, DATABASE_PASSWORD, DATABASE_HOST, DATABASE_PORT and EXAM_MASTER_KEY (base64, 32 bytes). Do not commit or push anything.
Acceptance: git status shows no secrets or build output tracked.
```

### Prompt 1.1: Django project, settings and revised models

```
Context: the Django apps accounts, academics and exams already exist with models in backend/. Follow sections 3 and 4 of docs/implementation-plan.md.
Task:
1. Create the Django project config (settings, urls, wsgi) in backend/config. Read all secrets and database settings from environment variables (add python-dotenv or django-environ to requirements.txt).
2. Settings: AUTH_USER_MODEL='accounts.User', USE_TZ=True, TIME_ZONE='Africa/Blantyre', Django REST Framework with JWT via simplejwt (30 minute access token, 14 day refresh token), CORS origins from the environment, PostgreSQL.
3. Update the models to the revised design: devices, audit_log, venues, exam_invigilators and exam_snapshots tables; exams (remove unlock_key and the center_lat, center_lng, radius_m and wifi_name fields, add a venue foreign key; add key_salt, package_version, package_sha256, published_at, grace_minutes, results_release_at); exam_sessions (seed, app_version, package_version, late, time_anomaly, extra_minutes); answers (selection as a JSON list, text, answered_at, revision); session_events (seq, unique with session; new event types NO_FIX, LOCATION_OVERRIDE, CLOCK_ANOMALY); results (graded_by, graded_at, released_at); and the indexes listed in section 4.
4. Generate migrations and apply them to a local PostgreSQL database.
Constraints: no business logic in models beyond simple helpers. Tell me about every field you remove.
Acceptance: python manage.py check and migrate succeed; python manage.py test runs; summarise each model change.
```

### Prompt 1.2: admin and demo data

```
Task:
1. Register all models in Django admin with list_display, list_filter and search_fields. Use inlines: options inside question, exam questions inside exam, and read-only answers and events inside session.
2. Add an admin action on courses that bulk-enrols students from an uploaded CSV (columns: student_id, first_name, last_name). It creates users with a random initial password and must_change_password=True, and shows the generated passwords once on a result page.
3. Add a management command seed_demo that creates 1 lecturer, 5 students, 1 course, 12 questions (10 multiple choice with 4 options, 2 true/false) and 1 draft exam. The venue centre point comes from environment variables.
Constraints: lecturers see only their own courses' questions and exams in admin (superusers see everything). seed_demo must be safe to run twice.
Acceptance: log in to /admin as the seeded lecturer and see only that lecturer's data.
```

### Prompt 1.3: authentication API

```
Task: In the api app, build POST /api/auth/login (student_id and password; returns access and refresh tokens) and POST /api/auth/refresh. Login works with User.student_id, and also with username for lecturers. Add throttling for login attempts (for example 10 per minute per IP). Add role-based permission classes IsStudent and IsLecturer.
Tests: success, wrong password, inactive user, throttling, refresh.
Acceptance: tests pass; a curl example for login is added to docs/api-examples.md.
```

### Prompt 2.1: crypto service

```
Task: Create backend/exams/services/crypto.py using the cryptography library:
- derive_exam_key(exam): HKDF-SHA256 from settings EXAM_MASTER_KEY, salt exam.key_salt, info b'mayesogo-exam-v1' plus the exam id, 32 bytes of output.
- encrypt_package(plaintext, key): AES-256-GCM with a random 12-byte nonce; return nonce + ciphertext + tag.
- decrypt_package(blob, key), used by tests.
Add a management command crypto_test_vector that prints, for a fixed key, nonce and plaintext, the base64 of the resulting blob and key, so the values can be pasted into the Android unit test.
Tests: round trip; wrong key fails; tampered ciphertext fails; the key is deterministic per exam and differs between exams.
Constraints: never log keys or plaintext. Fail loudly if EXAM_MASTER_KEY is missing.
```

### Prompt 2.2: package builder and exam endpoints

```
Task:
1. services/packaging.py: build_package(snapshot) returns JSON containing exam id, title, package_version, duration_minutes, location rules (mode, centre, radius, wifi_name) and the questions in order with options (id and text) and marks per question, but NEVER is_correct. Compress with gzip, encrypt with crypto.py, and return the bytes and their SHA-256.
2. Admin action 'Publish exam': validate (has questions, end after start, location set when the mode needs it), set key_salt if empty, increment package_version, store package_sha256, create an exam_snapshots row that freezes the questions, options (with correctness flags, kept server-side only), marks, order and instructions, set status PUBLISHED, and lock exam content afterwards (editing questions or times requires an audited unpublish).
3. Endpoints: GET /api/exams/ (published exams for courses the student is enrolled in, with start, end, duration, version and location rules) and GET /api/exams/{id}/package/ (binary response with headers X-Package-Version and X-Package-SHA256). Enforce enrolment and published status.
Tests: is_correct never appears in the decrypted package; a non-enrolled student gets 404; an unpublished exam is hidden.
```

### Prompt 2.3: invigilator QR page

```
Task: Add a staff-only page /invigilator/exams/{id}/qr/ showing a large QR code that contains JSON with a version number, the exam id and the base64 derived key. It is available only from 15 minutes before start_at until end_at; otherwise show a message. Use the segno or qrcode library. Every view writes an audit_log row. Add a button linking to this page on the exam admin page.
Tests: denied for students; denied outside the window; an audit row is created.
Constraints: the key is the secret. Never log it or put it in a URL. Implement the MVP design chosen in section 3 (key in the QR code, staff-only page, start window, audited) and write its limitations into docs/decisions.md.
```

### Prompt 3.1: session upload endpoint

```
Task: Implement PUT /api/sessions/{uuid}/ as described in section 5 of docs/implementation-plan.md.
Validate: the token's user owns the session (or creates it); the student is enrolled in the exam's course; the exam is published; started_at is within [start_at minus grace, end_at]; one session per (exam, student); every answer's question belongs to the exam; selected option ids belong to that question; the payload is under a size limit.
Behaviour: idempotent. Upsert the session. For answers keep the highest revision. For events ignore existing (session, seq). Set synced_at to the server time. Set late=True when submitted_at is after started_at + duration + grace + extra_minutes. Set time_anomaly=True when a CLOCK_ANOMALY event is present. Return the session id, status RECEIVED, server_time, late and counts. Use one database transaction and bulk operations.
Tests: a duplicate upload gives the same state; a lower revision is ignored; the wrong student is rejected; a non-enrolled student is rejected; a late submission is flagged; an invalid option is rejected.
```

### Prompt 3.2: marking and results

```
Task: Create services/marking.py. Read the correct options from the exam snapshot, never from the live question bank. After a session is SUBMITTED or AUTO_SUBMITTED, mark it: single-answer multiple choice and true/false are right or wrong; multi-select is exact-match only (document this); SHORT and ESSAY answers are left for manual marking and set needs_manual_marking. Fill marks_awarded, and create or update the Result (score, total).
Also add an admin screen to enter marks for SHORT and ESSAY answers, which recalculates the result and sets graded_by and graded_at; an admin action to release results; and GET /api/results/ returning only released results for the logged-in student.
Tests: all correct, all wrong, unanswered, mixed with written answers, recalculation after manual marking, unreleased results hidden.
```

## 10. Prompts for phases 4 to 7 (Android)

Before starting: the Android Studio project must already build and run on the Samsung (it does). Tell OpenCode the project root, and remind it to use the Gradle wrapper and not to upgrade versions.

### Prompt 4.1: dependencies, structure and revised entities

```
Context: the Android Studio project 'MayesoGo' (package com.mayesogo.app, minSdk 26) builds and runs. Scaffold files (Room entities, DAOs, GeofenceChecker, ExamCrypto, SyncWorker) were copied in but never compiled.
Task:
1. Add the dependencies from android/DEPENDENCIES.md using the existing version catalog. Add the KSP plugin matching the project's Kotlin version (check libs.versions.toml; do not upgrade Kotlin or Gradle). Add Hilt.
2. Update the entities and DAOs to the revised design: the exam package is a file (packagePath, packageSha256, packageVersion), not a blob; sessions add seed, bootCount and packageVersion; session_events add seq; answers store the selection as a JSON string plus text and revision.
3. Fix GeofenceChecker for API 26 to 35: use isFromMockProvider below API 31 and isMock from API 31.
4. Manifest: INTERNET, ACCESS_FINE_LOCATION and CAMERA permissions; allowBackup=false.
5. Set up Navigation Compose with routes login, exams and exam/{id}; a theme; and a Hilt Application class.
Acceptance: ./gradlew assembleDebug succeeds and the app launches on the phone showing a login placeholder. List every change.
```

### Prompt 4.2: network and login

```
Task:
- Create the Retrofit API interface matching section 5 of docs/implementation-plan.md. The base URL comes from BuildConfig (debug: my laptop's LAN address, set in local.properties; release: HTTPS only). Allow cleartext traffic only in the debug network security config.
- AuthRepository: login, refresh, logout. Store tokens encrypted with an Android Keystore key. Check current Android guidance first: androidx.security:security-crypto is deprecated, so prefer a small Keystore AES-GCM wrapper over DataStore. An OkHttp Authenticator refreshes the access token on a 401.
- LoginScreen and ViewModel: student ID and password fields, loading and error states, and an offline error message.
Tests: AuthRepository unit tests with MockWebServer (success, wrong password, refresh flow).
Acceptance: log in against the local Django server from the phone; tokens survive an app restart; logout clears them.
```

### Prompt 4.3: exam list

```
Task: Build the exam list screen. Fetch GET /api/exams/ and cache the result in Room; the screen reads only from Room (single source of truth) and works offline. Show for each exam: course code, title, start time in Africa/Blantyre, duration, and a state chip (Upcoming, Ready to download, Downloaded, In progress, Submitted, Synced). Add pull-to-refresh and a countdown for upcoming exams.
Tests: a ViewModel test mapping exam and session data to states; a DAO test.
Acceptance: after one successful load, with mobile data off, the list still shows.
```

### Prompt 5.1: package download

```
Task: Implement ExamRepository.downloadPackage(examId). Stream GET /api/exams/{id}/package/ to a temporary file in app-private storage (filesDir/exams), verify the SHA-256 against the X-Package-SHA256 header, then move it into place and update Room (packagePath, packageSha256, packageVersion, downloadedAt). Retry with backoff on network errors, delete partial files on failure, and re-download when the server version is newer. Add a Download button with progress on the exam list.
Constraints: never store the decryption key.
Tests: a hash mismatch deletes the file; an interrupted download leaves no partial file; a newer version triggers a re-download.
```

### Prompt 5.2: decryption

```
Task: Finish security/ExamCrypto.kt. Read the package file, split off the 12-byte nonce, decrypt with AES-256-GCM, gunzip, and parse the JSON into domain models (the JSON never contains is_correct). Add a unit test that uses the test vector printed by the backend command crypto_test_vector, so Android and Django are proven compatible. A wrong key or tampered data must throw a clear exception.
Constraints: never log keys or plaintext; zero the key array after use.
```

### Prompt 5.3: start-exam flow (GPS and QR)

```
Task: Build the start-exam screen sequence.
1. Preconditions: the package is downloaded, and the device clock says we are inside the start window (advisory only).
2. Location step: request fine location permission with a plain-language explanation. Get a fix with the Fused Location Provider with a 60 second timeout, run GeofenceChecker, show the distance from the venue, and offer Retry. If the exam's location mode is NONE, skip this step.
3. QR step: scan with CameraX and ML Kit. Parse the JSON (version, exam id, key). Reject it if the exam id differs from the selected exam.
4. Decrypt the package, create the session (UUID, seed, started_at, elapsedRealtime anchor, boot count, deadline), log the events QR_SCANNED and LOCATION_CHECK, then navigate to the exam screen.
No-fix rule: if the mode is GEOFENCE_QR and GPS fails after the timeout, allow the QR scan alone and log LOCATION_OVERRIDE. If the mode is GEOFENCE only, show a message asking for the invigilator.
Mock location: log MOCK_LOCATION and block the start.
Acceptance: works with mobile data off; a wrong QR or being outside the area is explained clearly.
```

### Prompt 6.1: exam screen

```
Task: Build the exam screen. Load questions from the decrypted package and shuffle questions and options using the session seed, so the order is identical after a restart. Support multiple choice (single and multiple), true/false, short answer and essay inputs. Add a question palette showing answered and flagged items, next and previous buttons, and flag for review. Save every change immediately through SessionDao.saveAnswer with an incremented revision and an answered_at time. Restore the exact state from Room after process death or an app restart.
Tests: shuffling is deterministic for a seed; state is restored after recreation; revision increments.
```

### Prompt 6.2: timer and lifecycle

```
Task: Compute the remaining time from SessionEntity. If Settings.Global.BOOT_COUNT equals the stored bootCount, use the SystemClock.elapsedRealtime anchor; otherwise use the wall-clock deadline and log CLOCK_ANOMALY. Show the timer, warn at 10 minutes and 1 minute, and auto-submit at zero (status AUTO_SUBMITTED). Set FLAG_SECURE on the exam window, keep the screen on, intercept the back button with a confirmation dialog, and log APP_BACKGROUND and APP_FOREGROUND from lifecycle callbacks. Handle rotation and process death without resetting the timer.
Tests: timer maths with a fake clock for both anchors; auto-submit at zero.
```

### Prompt 6.3: location monitoring during the exam

```
Task: While the exam screen is in the foreground, request location updates every 30 seconds (balanced power) and evaluate them with GeofenceChecker. Log LOCATION_CHECK every 5 minutes; log LEFT_AREA only after 3 consecutive outside readings; log NO_FIX once per outage; log MOCK_LOCATION when seen. Never block or end the exam because of location. Stop updates when the exam ends. Events get an increasing seq per session.
Acceptance: walk out of the area and back with mobile data off, and see the events in Room.
```

### Prompt 6.4: submit flow

```
Task: Add a Submit button that shows a summary (answered, unanswered, flagged) and a confirmation dialog. On confirm: set submittedAt, mark the session PENDING, stop monitoring, enqueue the sync worker, and show a receipt screen with the exam title, submitted time, number of answers and sync status (Saved on this phone, then Uploaded when synced). Prevent re-entering the exam after submission.
```

### Prompt 7.1: sync worker

```
Task: Implement SyncWorker. For each submitted session whose syncStatus is not SYNCED, build the upload body (section 5) from Room and call PUT /api/sessions/{uuid}/. Mark the session SYNCED only when the server returns RECEIVED with answer and event counts matching what was sent. On 5xx and network errors, retry with exponential backoff. On 4xx, mark FAILED and store the reason, with no retry. Refresh the token first when needed. Use unique work with a network-connected constraint, and also trigger it on app start and when the exam list opens. On app start, also auto-submit any in-progress session whose deadline has passed.
Tests: WorkManager tests with MockWebServer for success, a 500 then success, a 400, and a duplicate upload.
```

### Prompt 7.2: sync status and results

```
Task: Add sync badges on the exam list (Pending, Failed with the reason and a Retry button, Synced) and a Results screen using GET /api/results/ that shows released scores per exam, cached in Room. Show a clear message when results are not yet released.
```

## 11. Prompts for phases 8 to 10

### Prompt 8.1: map picker in admin

```
Task: Improve the exam admin. Add a map widget (Leaflet with OpenStreetMap tiles) to pick the venue centre point and radius, writing center_lat, center_lng and radius_m, and drawing the radius circle. Add the QR page button and the Publish action to the exam change page. Validate the location fields according to location_mode.
Note: OpenStreetMap's tile usage policy applies, so keep usage light or use another tile provider for production.
```

### Prompt 8.2: exports and activity report

```
Task: Export results per exam as Excel (openpyxl) and PDF (reportlab): student ID, name, score, total, percentage, status and late flag. Add an activity report per exam listing, for each student: start and submit times, synced_at, late, time_anomaly, and counts of LEFT_AREA, APP_BACKGROUND, MOCK_LOCATION, LOCATION_OVERRIDE and NO_FIX events. Add admin actions to download both.
Tests: export row counts and flag counts for a seeded exam.
```

### Prompt 8.3: audited admin actions

```
Task: Add admin actions, each requiring a free-text reason and writing an audit_log entry: reopen a session (set IN_PROGRESS and add extra_minutes), extend time, approve a device reset, and unpublish an exam. Make audit_log read-only in admin.
```

### Prompt 9.1: backend security review

```
Task: Review and harden the backend. Check and fix: a student cannot read another student's session, package or result; a student cannot download an unpublished exam; throttling on login and upload; request size limits; is_correct appears in no API response (add a test that scans the serializers); N+1 queries in admin lists (use select_related); secrets only in the environment; DEBUG off and ALLOWED_HOSTS set in production settings. Run pip-audit and report the findings.
Acceptance: a written report in docs/security-review.md, plus fixes with tests.
```

### Prompt 9.2: Android hardening

```
Task: Enable R8 for release builds; strip Log calls that could expose data; make sure release builds use HTTPS only; verify allowBackup=false and that no exam files are backed up; check FLAG_SECURE on the exam window; confirm no keys or tokens are logged; add tests for process death during an exam and for the timer fallback after a reboot (bootCount). Write docs/android-security-checklist.md with pass or fail for each item.
```

### Prompt 9.3: load test

```
Task: Write a load test script (locust or a simple Python asyncio script) that logs in 300 seeded students and uploads one full session each within 60 seconds against a local server running Gunicorn with 4 workers. Report requests per second, p95 latency, error count and database CPU. Recommend settings (workers, connection pool, indexes) based on what you measured. Do not tune blindly.
```

### Prompt 10.0: integration and acceptance review

```
Task: Review the whole system without adding features. Run the full backend and Android test suites and report passes and failures. Walk the complete lifecycle: the admin creates accounts, courses and enrolments; the lecturer creates questions and an exam, picks a venue and publishes (a snapshot is created); the student logs in, downloads, passes the GPS and QR checks, answers offline, submits and syncs; the server marks; the lecturer marks written answers and releases results; the student views them. Then check the section 12 test matrix item by item, and review authentication, role isolation, package encryption, QR handling, correct-answer protection, audit logging and input validation.
Output: docs/final-integration-report.md, docs/test-report.md, docs/security-review.md and docs/known-limitations.md, each separating confirmed results from untested items.
Constraints: do not claim production readiness while any critical test, security item or offline-recovery scenario is failing or untested. Preserve existing data and migrations.
```

### Prompt 10.1: deployment files

```
Task: Write deployment documentation and files for one small VPS running a Debian-family Linux: a Gunicorn systemd service, an Nginx reverse proxy with HTTPS through certbot, PostgreSQL with a dedicated user, .env handling, daily pg_dump backups with 14-day retention, log rotation, and a deploy script. Include a backup restore test procedure. Do not run anything on a server; only produce files and instructions under deploy/.
```

## 12. Test matrix (offline and integrity)

| Scenario | Expected result |
| --- | --- |
| Download the exam, turn mobile data off, start at the venue | Starts after the GPS check and QR scan |
| Airplane mode during the exam; answer everything; submit | Saved locally; uploads when the connection returns; server shows RECEIVED |
| App killed mid-exam, then reopened | Same question, same remaining time, all answers kept |
| Phone rebooted mid-exam | Timer falls back to wall-clock time; CLOCK\_ANOMALY logged |
| Device clock changed | Handled as far as possible and logged; the limitation is documented |
| Battery dies, phone charged after the deadline | Session auto-submitted at next app open |
| QR from a different exam | Rejected |
| Mock-location app enabled | MOCK\_LOCATION logged; start blocked |
| Walk out of the area during the exam | LEFT\_AREA logged after 3 readings; exam continues |
| Upload retried after a dropped connection | No duplicate answers or events |
| Upload after the access token expired | Token refreshed, upload succeeds |
| Student not enrolled requests the package | 404 |
| Inspect the package and API responses | No correct answers anywhere |
| Late sync after the exam window | Accepted; flagged late only if submitted\_at was late |
| 300 simultaneous uploads | No errors; acceptable latency |
| Edit a question in the bank after the exam is published | The published exam, its package and its marking are unchanged |
| Phone fails mid-exam; admin reopens on a replacement device | Session reopened with extra minutes; reason recorded in audit\_log |

## 13. Risks

| Risk | Mitigation |
| --- | --- |
| The AI assistant writes wrong or insecure code | Small prompts, tests, reading every diff, and personally reviewing security code |
| Gradle, KSP or library version mismatches | Pin versions; never upgrade without a build error |
| 12 GB RAM is tight | Build from the terminal; close Android Studio and the browser while OpenCode works |
| Samsung battery management kills background work | Test on the A07; guide users to exempt the app from battery restrictions |
| QR code leaked by a photo | Staff-only page, start-window limit, audit log; the residual risk is stated honestly |
| Poor indoor GPS | Generous radius, log instead of block, QR as the main proof of presence |
| Privacy and legal exposure | Consent notice, collect location only during exams, retention period, check Malawi's data protection law |
| Scope creep | Finish the MVP first; keep extras in a backlog |
| Provider costs for the AI assistant | Track usage; keep prompts focused |

## 14. Definition of done for the MVP

- A pilot class can take a 20-question exam on their own phones with mobile data off.
- Every answer survives killing the app and rebooting the phone.
- Results upload automatically once a connection returns.
- The lecturer sees marks, flags and exports.
- The test matrix in section 12 passes.
- No correct answers exist on the device or in any API response.
- The security checklists from phase 9 are complete.

## 15. Next step

Save this document as docs/implementation-plan.md, add AGENTS.md to the project root, and run prompts 0.1 and 0.2 in OpenCode.
