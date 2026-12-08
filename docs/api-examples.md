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

## Errors

| Status | When | Body |
| --- | --- | --- |
| 400 | neither identifier, both identifiers, or a missing password | field errors |
| 401 | unknown account, wrong password or inactive account | `{"detail": "Invalid credentials."}` |
| 401 | expired or invalid refresh token | `{"detail": "...", "code": "token_not_valid"}` |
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
