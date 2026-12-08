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
