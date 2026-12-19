# MayesoGo

Offline-first, location-verified exam system for Malawian institutions.

- **Android app** (`app/`): Kotlin, Jetpack Compose, Room, WorkManager. Package
  `com.mayesogo.app`, minSdk 26.
- **Backend** (`backend/`): Django REST Framework, PostgreSQL, JWT auth.

Students download an encrypted exam package before the exam, confirm their
location and scan an invigilator QR code at the venue, answer offline, and the
app uploads the session when a connection returns. Marking happens on the
server; correct answers never leave it.

## Status

Backend phases 1 and 2 and the session-upload and marking parts of phase 3 are
complete: models and migrations, lecturer-scoped admin, login/refresh, exam
packages, the invigilator QR page, idempotent session upload, snapshot marking
and released results. Android phases 4.1 to 5.3 and phases 6.1 to 6.4 are
complete: Room entities and DAOs, Hilt, navigation, Retrofit networking,
Keystore-backed token storage, the working student login screen, the
offline-first exam list, verified package downloads with progress,
AES-256-GCM package decryption, the offline location-and-QR start flow, the
seeded question screen with immediate answer saving and review flags, the
restart-safe timer with secure-window, lifecycle logging and auto-submit,
advisory in-exam location monitoring, and the submit flow with a restart-safe
receipt.

See `docs/scaffold-audit.md` for the pre-Phase-1 audit and
`docs/implementation-plan.md` for the remaining phases.

## Requirements

- Python 3.15.2 (`uv` manages the virtual environment)
- PostgreSQL 18
- Android Studio / the Gradle wrapper (Android work only)

## Backend setup

```bash
cd backend
cp .env.example .env          # then fill in real values; never commit .env
uv venv --python 3.15.2 venv
uv pip install --python venv/bin/python -r requirements.txt
source venv/bin/activate
python manage.py migrate
python manage.py runserver
```

Create the database role and database once, as the PostgreSQL superuser:

```sql
CREATE ROLE mayesogo_user LOGIN PASSWORD '<password>' CREATEDB;
CREATE DATABASE mayesogo_db OWNER mayesogo_user;
```

`CREATEDB` is needed so `manage.py test` can create the test database.

### PostgreSQL collation warning

If PostgreSQL reports `template database "template1" has a collation version
mismatch` (this machine's cluster does), a superuser should run:

```sql
ALTER DATABASE template1 REFRESH COLLATION VERSION;
ALTER DATABASE postgres REFRESH COLLATION VERSION;
```

Until then, create the test database manually and reuse it:

```bash
createdb -T template0 -O <db-user> test_mayesogo_db
python manage.py test --keepdb
```

### Demo data

```bash
python manage.py seed_demo
```

Creates a demo lecturer, five students, one course, twelve questions and one
draft exam. Safe to run repeatedly; generated passwords are printed once, only
when an account is first created. Venue coordinates come from `SEED_VENUE_*` in
`.env`.

## Commands

```bash
# Backend
cd backend && source venv/bin/activate
python manage.py check
python manage.py migrate
python manage.py test

# Android
./gradlew assembleDebug
./gradlew testDebugUnitTest
```

## Documentation

| File | Contents |
| --- | --- |
| `docs/implementation-plan.md` | Architecture review, revised design, phases, prompts, test matrix |
| `docs/database-design.md` | Current server and device data model |
| `docs/schema.sql` | Reference PostgreSQL schema |
| `docs/scaffold-audit.md` | Audit of the generated scaffold |
| `docs/api-examples.md` | Login, refresh and error examples with curl |
| `docs/crypto-test-vector.md` | Fixed AES-GCM vector and per-exam key derivation |
| `docs/decisions.md` | Recorded design decisions and their limitations |
| `docs/security-review.md` | Backend security review (Phase 9.1) plus the Phase 10.0 re-review |
| `docs/android-security-checklist.md` | Phase 9.2 Android hardening pass/fail checklist |
| `docs/load-test-report.md` | Phase 9.3 load test: 300 students, metrics, recommendations |
| `docs/final-integration-report.md` | Phase 10.0 lifecycle walkthrough and test-matrix status |
| `docs/test-report.md` | Phase 10.0 test suite results |
| `docs/known-limitations.md` | Known MVP limitations and untested scenarios |
| `docs/android-dependencies.md` | Intended Android library stack |

## Rules

- Correct answers (`options.is_correct`) must never reach the app or any API
  response.
- Business logic lives in `backend/<app>/services/`, not views.
- Secrets come from environment variables (`backend/.env`), never Git.
- Store UTC; display `Africa/Blantyre`.
- Do not upgrade Gradle, Kotlin, AGP or libraries without a build reason.
