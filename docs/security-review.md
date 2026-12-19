# Backend security review (Phase 9.1)

Date: 2026-12-19

Scope: Django REST API and Django admin in `backend/` (Django 6.1.4,
Python 3.15.2). This review checked the Phase 9.1 items: object isolation,
unpublished exam access, throttling, request size limits, correct-answer
leakage, admin N+1 queries, secret handling, and production settings.

## Summary

| Area | Result | Fix / evidence |
| --- | --- | --- |
| Student can read another student's session | No | Session upload rejects an existing session owned by another student (403) and validates enrollment, published state and package version. Existing API tests cover both checks. |
| Student can read another student's package or result | No | Package and result queries are filtered by the authenticated student. Existing tests cover non-enrolled, unpublished and cross-student access. |
| Unpublished exam download | No | List and package views filter `status=PUBLISHED` and require enrollment. Session upload also rejects unpublished exams. Existing tests cover all three endpoints. |
| Login throttling | Fixed/verified | Existing per-IP login throttle retained. `NUM_PROXIES` now defaults to `0`, so spoofed `X-Forwarded-For` headers cannot rotate throttle identities. Tests added. |
| Upload throttling | Fixed | Added `UploadRateThrottle` keyed on the authenticated student, `60/min` by default, applied to session uploads. Test added (per-student isolation and 429). |
| Request size limits | Fixed | Added `ApiRequestBodyLimitMiddleware` with a 2 MiB default limit (`MAX_API_REQUEST_BYTES`), declared `Content-Length` check, and a bounded stream wrapper for understated/absent lengths. `DATA_UPLOAD_MAX_MEMORY_SIZE` matches it. Tests added. |
| `is_correct` in API responses | No | Added `SerializerSafetyTests` scanning every serializer in `api.serializers`, including nested serializers, for `is_correct` fields. Existing encrypted package and exam/result response tests also assert it is absent. |
| Admin N+1 queries | Fixed | Added/updated `list_select_related` on `AuditLogAdmin` and exam admin lists so course, student, grader and venue relations are fetched with the changelist. Query-count tests added. |
| Secrets outside environment | No | `.env` is ignored and not tracked; only `.env.example` is tracked. Settings and demo seeding read secrets from environment variables; no production secret is hardcoded. |
| Production `DEBUG` / `ALLOWED_HOSTS` | Fixed | `DJANGO_DEBUG` defaults to `False`. With `DEBUG` off, `ALLOWED_HOSTS` must be explicitly configured and must not contain `*`; empty/wildcard values raise `ImproperlyConfigured`. Tests added. |
| `pip-audit` | No known vulnerabilities | `uvx pip-audit -r requirements.txt --format columns` (pip-audit 2.10.1) reported `No known vulnerabilities found`. |

## Authorization and isolation review

- `ExamListView` and `ExamPackageView` use `enrolled_published_exams(user)`,
  which requires both `Exam.Status.PUBLISHED` and an `Enrollment` for the
  authenticated student. Non-enrolled and unpublished requests return 404.
- `SessionUploadView` delegates to `upload_session()`, which verifies the exam
  is published, the `package_version` matches an `ExamSnapshot`, the student
  is enrolled, the start window is valid and every question/option belongs to
  the exam. Inside a transaction it locks an existing session by UUID and
  rejects a session owned by another student with 403. It never returns
  another student's session data.
- `ResultListView` filters `session__student=request.user` and
  `released=True`; unreleased and other students' results are absent.
- The invigilator QR page remains staff-only and audited; its known MVP
  limitations (key photo sharing, one key per exam) are recorded in
  `docs/decisions.md` and are not changed by this phase.

## Leakage controls

- `api/serializers.py` never exposes `Option.is_correct`, question snapshots,
  answers, seeds, salts or keys. The new serializer scan constructs every API
  serializer and walks all fields, including nested serializers.
- `ExamPackageView` serves the encrypted snapshot package only; packaging and
  publishing keep `is_correct` server-side for marking. Existing tests decrypt
  the package and confirm no `is_correct` or `key_salt` appears.

## Request limits and throttling

- `ApiRequestBodyLimitMiddleware` is placed before session/auth middleware for
  `/api/` paths. It rejects invalid `Content-Length` with 400, oversized
  declared bodies with 413 before the view runs, and wraps the request stream
  with a byte limit that also covers `read()`, `readline()`, `readinto()` and
  iteration. Exceeding the limit returns JSON 413.
- `SessionUploadView` retains the dedicated 2 MiB `MAX_SESSION_BYTES` check.
- `LoginRateThrottle` remains scoped per client IP (`10/min` default), with
  `NUM_PROXIES=0` by default in `REST_FRAMEWORK`; production behind a trusted
  reverse proxy can set `NUM_PROXIES` explicitly.
- `UploadRateThrottle` (`60/min` default) keys on the authenticated student's
  primary key, so one student exhausting their quota does not block another.

## Admin query review

`select_related` was extended so changelist columns that render `__str__` or
related labels do not issue per-row queries:

- `AuditLogAdmin`: `actor`
- `ExamAdmin`: `course`, `venue`
- `ExamSessionAdmin`: `exam__course`, `student` (including export selection)
- `ResultAdmin`: `session__student`, `session__exam__course`, `graded_by`
- `ExamSnapshotAdmin`: `exam__course`
- `ExamInvigilatorAdmin`: `exam__course`, `user`, `venue`

Tests compare query counts before and after adding rows with distinct related
objects, so an N+1 regression increases the count and fails.

## `pip-audit` findings

Command:

```bash
cd backend
uvx pip-audit -r requirements.txt --format columns
```

Output:

```text
No known vulnerabilities found
```

Tool version: `pip-audit 2.10.1`. This checks the pinned dependencies in
`requirements.txt` against the advisory database available at run time; it is
a point-in-time result and should be repeated in CI or on each dependency
update.

## Tests run

```bash
cd backend
venv/bin/python manage.py check
venv/bin/python manage.py makemigrations --check --dry-run
venv/bin/python manage.py test --keepdb
```

Results:

- `manage.py check`: no issues.
- `makemigrations --check --dry-run`: no changes detected.
- Backend test suite: **239 tests passed**.

Security tests added or extended:

- `backend/api/tests/test_security.py`: serializer `is_correct` scan; request
  size middleware (declared length, understated length via `body` and
  `readline`, invalid header, non-API path, end-to-end 413); production
  `ALLOWED_HOSTS` validation.
- `backend/api/tests/test_sessions.py`: upload throttling per student.
- `backend/api/tests/test_auth.py`: login throttle ignores spoofed
  `X-Forwarded-For`.
- `backend/exams/tests/test_admin_queries.py`: constant admin changelist query
  counts for exam, session, result, snapshot and invigilator lists.
- `backend/accounts/tests/test_admin.py`: constant audit-log changelist query
  count.

## Residual notes

- Production must still set `DJANGO_DEBUG=False`, a real `DJANGO_SECRET_KEY`,
  a real `EXAM_MASTER_KEY`, database credentials and an explicit
  `ALLOWED_HOSTS`/`CORS_ALLOWED_ORIGINS` in the environment; these are not
  stored in Git.
- No rate limit was added to JWT refresh in this phase because the Phase 9.1
  prompt scopes throttling to login and upload.
- Client-side trust (rooted devices, modified apps, photographed QR keys) is a
  documented MVP limitation, not solved by backend request hardening.
