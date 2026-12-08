# Scaffold audit (Phase 0.1)

Date: 2026-12-08. Baseline commit: `c689753`.

This audit records the state of the scaffold **before** Phase 1 changes. The
baseline was committed first so every finding below has a clean rollback point.

Priority: High = blocks Phase 1 or violates a rule; Medium = wrong design;
Low = cosmetic or later-phase work.

## High

| # | Finding | Location |
| --- | --- | --- |
| H1 | The backend cannot run: there is no `manage.py`, no `config/settings.py`, no `config/urls.py`, no `wsgi.py`/`asgi.py`, no `apps.py` and no `migrations/`. The documented test command cannot work. | `backend/` |
| H2 | `README.md` is missing although `AGENTS.md` requires reading it before any change. | repository root |
| H3 | Models match the **old** design, not `docs/implementation-plan.md` sections 3 and 4. See the model table below. | `backend/*/models.py` |
| H4 | `SessionEvent.event_type` is `max_length=16`, but the required event type `LOCATION_OVERRIDE` is 17 characters. Any such event would fail validation/insert. | `backend/exams/models.py:109` |
| H5 | No indexes are declared anywhere, including the ones required by plan section 4. | models |
| H6 | Android backup is enabled, so exam files and tokens could be copied to the cloud (plan finding M6). | `app/src/main/AndroidManifest.xml:6` |
| H7 | `.gitignore` covers Android only; Python artifacts, the virtual environment and `backend/.env` are not ignored. | `.gitignore` |

## Medium

| # | Finding | Location |
| --- | --- | --- |
| M1 | `requirements.txt` is unpinned and does not include an environment-file loader (`python-dotenv` or `django-environ`). | `backend/requirements.txt` |
| M2 | `docs/database-design.md` and `docs/schema.sql` still describe `exams.unlock_key`, `answers.response`, `users.bound_device_id` and centre coordinates on `exams`. They contradict plan section 4. | docs |
| M3 | The Django manifest lacks `INTERNET`, `ACCESS_FINE_LOCATION` and `CAMERA`; this is a Phase 4 item, recorded here so it is not lost. | `app/src/main/AndroidManifest.xml` |
| M4 | `djangorestframework-simplejwt` 5.5.1 declares Django support only to 5.2 / Python 3.13; `django-cors-headers` 4.9.0 declares Django to 6.0 / Python 3.14. Both must be smoke-tested against Django 6.1.4 / Python 3.15.2 before they are relied on. | dependencies |

## Low

| # | Finding | Location |
| --- | --- | --- |
| L1 | `ExampleUnitTest` and `ExampleInstrumentedTest` are the untouched Android templates. | `app/src/test`, `app/src/androidTest` |
| L2 | `local.properties` exists and is correctly ignored; do not commit it. | repository root |
| L3 | `docs/android-dependencies.md` targets older library versions than the project will eventually use; it is a reference, not a pinned manifest. | docs |

## Model mismatches against plan section 4

| Model | Has now | Required by plan |
| --- | --- | --- |
| `accounts.User` | `bound_device_id` | remove it; add `must_change_password`; add `Device` table |
| `exams.Exam` | `unlock_key`, `center_lat`, `center_lng`, `radius_m`, `wifi_name` | remove all five; add `venue` FK, `key_salt`, `package_version`, `package_sha256`, `published_at`, `grace_minutes`, `results_release_at` |
| `exams.ExamSession` | — | add `seed`, `app_version`, `package_version`, `late`, `time_anomaly`, `extra_minutes` |
| `exams.Answer` | `response`, `saved_at` | replace with `selection` (JSON list), `text`; add `answered_at`, `revision` |
| `exams.SessionEvent` | 6 event types, no `seq` | add `seq` (unique per session); add `NO_FIX`, `LOCATION_OVERRIDE`, `CLOCK_ANOMALY`; widen `event_type` |
| `exams.Result` | `needs_manual_marking`, `released` | add `graded_by`, `graded_at`, `released_at` |
| missing | — | `venues`, `exam_invigilators`, `exam_snapshots`, `audit_log`, `devices` |

## Not in scope yet

The Android app is still the generated Compose template (no Room, Retrofit,
WorkManager, Hilt, CameraX or ML Kit). `docs/android-dependencies.md` lists the
intended stack. Phases 4 to 7 cover it; Phase 1 does not touch it.
