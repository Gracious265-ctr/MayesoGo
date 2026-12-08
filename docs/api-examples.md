# API examples

Base URL in development: `http://127.0.0.1:8000`. All bodies are JSON.
Access tokens last 30 minutes; refresh tokens last 14 days.

## Log in as a student

Students use their `student_id`:

```bash
curl -sS -X POST http://127.0.0.1:8000/api/auth/login \
  -H "Content-Type: application/json" \
  -d '{"student_id": "S001", "password": "<password>"}'
```

```json
{
  "access": "<access token>",
  "refresh": "<refresh token>",
  "user": {
    "id": 1,
    "username": "student_S001",
    "student_id": "S001",
    "role": "STUDENT",
    "must_change_password": false
  }
}
```

## Log in as a lecturer

Lecturers (and admins) use their `username`:

```bash
curl -sS -X POST http://127.0.0.1:8000/api/auth/login \
  -H "Content-Type: application/json" \
  -d '{"username": "demo_lecturer", "password": "<password>"}'
```

## Refresh an access token

```bash
curl -sS -X POST http://127.0.0.1:8000/api/auth/refresh \
  -H "Content-Type: application/json" \
  -d '{"refresh": "<refresh token>"}'
```

```json
{"access": "<new access token>"}
```

## List available exams

Students see published exams for courses they are enrolled in. The response
never contains questions, options or correct answers.

```bash
curl -sS http://127.0.0.1:8000/api/exams/ \
  -H "Authorization: Bearer <access token>"
```

```json
[
  {
    "id": 1,
    "title": "Demo Exam",
    "course": {"code": "DEMO101", "title": "Demo Course"},
    "start_at": "2026-12-09T09:00:00+02:00",
    "end_at": "2026-12-09T11:00:00+02:00",
    "duration_minutes": 60,
    "grace_minutes": 10,
    "package_version": 1,
    "instructions": "",
    "location": {
      "mode": "GEOFENCE_QR",
      "centre": {"lat": -15.3833, "lng": 35.3333},
      "radius_m": 150,
      "wifi_name": ""
    }
  }
]
```

Unpublished exams and courses the student is not enrolled in are omitted.
Lecturers receive `403`; requests without a token receive `401`.

## Download an exam package

```bash
curl -sS -D headers.txt \
  http://127.0.0.1:8000/api/exams/1/package/ \
  -H "Authorization: Bearer <access token>" \
  -o exam-1-v1.mgp
```

Response headers:

```
Content-Type: application/octet-stream
X-Package-Version: 1
X-Package-SHA256: <64 hex characters>
```

The body is the encrypted package. To open it in the app:

1. Verify `SHA-256(body)` equals `X-Package-SHA256`.
2. Derive the exam key with HKDF-SHA256 from the invigilator QR payload (see
   `docs/crypto-test-vector.md` and the QR page in a later phase).
3. Decrypt AES-256-GCM (`nonce || ciphertext || tag`).
4. Gunzip the plaintext to get the JSON package.

The package contains exam id, title, version, duration, grace minutes,
instructions, location rules and the ordered questions with option ids and
text. It never contains `is_correct`, `key_salt` or any key material.

Only published exams on the student's courses are served. Anything else is
`404`, whether the exam is a draft, was never built, or belongs to another
course.

## Upload a session

The phone generates the session UUID and uploads the whole attempt with `PUT`.
Uploads are idempotent: sending the same body again changes nothing.

```bash
curl -sS -X PUT http://127.0.0.1:8000/api/sessions/<uuid>/ \
  -H "Authorization: Bearer <access token>" \
  -H "Content-Type: application/json" \
  -d '{
    "exam_id": 1,
    "device_id": "android-abc123",
    "app_version": "1.0",
    "package_version": 1,
    "seed": 84213,
    "started_at": "2026-12-09T08:58:00+02:00",
    "submitted_at": "2026-12-09T09:58:00+02:00",
    "status": "SUBMITTED",
    "start_location": {
      "lat": -15.3833, "lng": 35.3333,
      "accuracy_m": 4.5, "is_mock": false
    },
    "answers": [
      {
        "question_id": 7,
        "selection": [21],
        "text": "",
        "answered_at": "2026-12-09T09:10:00+02:00",
        "revision": 3
      }
    ],
    "events": [
      {
        "seq": 1,
        "type": "LOCATION_CHECK",
        "at": "2026-12-09T09:00:00+02:00",
        "lat": -15.3833, "lng": 35.3333,
        "accuracy_m": 4.5, "is_mock": false, "inside_area": true
      }
    ]
  }'
```

```json
{
  "session_id": "<uuid>",
  "status": "RECEIVED",
  "session_status": "SUBMITTED",
  "server_time": "2026-12-09T10:01:12.345678+00:00",
  "late": false,
  "answers_received": 1,
  "events_received": 1,
  "answers_total": 1,
  "events_total": 1
}
```

Rules enforced by the server:

- The token's student must own the session UUID, and must be enrolled in the
  exam's course. Another student gets `403`.
- The exam must be published; `started_at` must be between
  `start_at − grace_minutes` and `end_at`.
- One session per `(exam, student)`. A second UUID for the same exam is `400`.
- Each answer's question must belong to the exam, and each selected option must
  belong to that question.
- Answers keep the highest `revision`; older revisions are ignored.
- Events ignore an existing `(session, seq)` pair, so retries do not duplicate.
- `synced_at`, `late` and `time_anomaly` are decided by the server.
- The body must be 2 MB or smaller, with at most 2000 answers and 20000 events.

## Get results

Students see only their own **released** results. Answers, selected options and
correctness flags are never included.

```bash
curl -sS http://127.0.0.1:8000/api/results/ \
  -H "Authorization: Bearer <access token>"
```

```json
[
  {
    "id": 12,
    "exam": {"id": 1, "title": "Mid-term"},
    "course": {"code": "CS101", "title": "Intro"},
    "score": "9.00",
    "total": "15.00",
    "released_at": "2026-12-09T12:00:00+02:00"
  }
]
```

Results still needing manual marking are not released by the admin action.
Lecturers receive `403`; requests without a token receive `401`.

## Errors

| Status | When | Body |
| --- | --- | --- |
| 400 | neither identifier, both identifiers, or a missing password | field errors |
| 401 | unknown account, wrong password or inactive account | `{"detail": "Invalid credentials."}` |
| 401 | expired or invalid refresh token | `{"detail": "...", "code": "token_not_valid"}` |
| 403 | uploading another student's session or a course you are not enrolled in | `{"detail": "..."}` |
| 400 | invalid session payload (window, unknown question/option, duplicate session, submitted time missing) | `{"detail": "..."}` or field errors |
| 413 | session payload over 2 MB | `{"detail": "..."}` |
| 429 | more than 10 login attempts per minute from one IP | `{"detail": "Request was throttled. ..."}` |

Throttle counters use Django's cache. The development default is per process;
a shared cache (for example Redis) is needed for the limit to hold across
Gunicorn workers in production.

## Using the token

```bash
curl -sS http://127.0.0.1:8000/api/exams/ \
  -H "Authorization: Bearer <access token>"
```

The token identifies the user server-side. Never trust a role or student ID
sent by the client.
