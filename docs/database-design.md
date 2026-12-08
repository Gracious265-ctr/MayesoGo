# MayesoGo: Database Design

## Entity relationships
```mermaid
erDiagram
  USER ||--o{ COURSE : teaches
  USER ||--o{ ENROLLMENT : has
  COURSE ||--o{ ENROLLMENT : has
  COURSE ||--o{ QUESTION : owns
  QUESTION ||--o{ OPTION : has
  COURSE ||--o{ EXAM : schedules
  EXAM ||--o{ EXAM_QUESTION : contains
  QUESTION ||--o{ EXAM_QUESTION : used_in
  EXAM ||--o{ EXAM_SESSION : attempted_in
  USER ||--o{ EXAM_SESSION : sits
  EXAM_SESSION ||--o{ ANSWER : records
  EXAM_SESSION ||--o{ SESSION_EVENT : logs
  EXAM_SESSION ||--|| RESULT : produces
```

## Server tables (PostgreSQL)
| Table | Purpose | Key fields |
|---|---|---|
| users | Students, lecturers, admins | role, student_id, bound_device_id |
| courses / enrollments | Who teaches and who takes what | code, lecturer, (student, course) unique |
| questions / options | Question bank | qtype, marks, topic, `options.is_correct` |
| exams | Scheduled exam and its location rules | start/end, duration, location_mode, center, radius, unlock_key |
| exam_questions | Questions chosen for an exam, with order and marks | position, marks |
| exam_sessions | One student's attempt | UUID (made on phone), device_id, started/submitted/synced_at |
| answers | Final answer per question | response, saved_at |
| session_events | Audit trail | event_type, lat/lng, is_mock, inside_area |
| results | Score and release state | score, total, released |

## Device tables (Room / SQLite)
`exams`, `questions`, `sessions`, `answers`, `session_events`. They mirror the server tables, with a `synced`/`syncStatus` flag on anything that must upload.

## Key design decisions
1. **Correct answers never leave the server.** The exam package sent to the phone contains `options` without `is_correct`. Marking happens on the server after sync.
2. **Offline unlock:** the package is AES-256-GCM encrypted. The key (`exams.unlock_key`) is shown as a QR by the invigilator, so the exam only opens in the room, with no internet needed.
3. **Session ID is created on the phone** (UUID), so uploads are idempotent: retrying a sync never creates duplicates.
4. **Fair timing:** the phone stores a wall-clock deadline and an `elapsedRealtime` anchor, and the server records `synced_at`. Late syncing is not treated as late submitting; compare `submitted_at` (device) against `deadline`, and check it against server `synced_at` for plausibility.
5. **Single attempt:** `UNIQUE(exam_id, student_id)`. Admin can reopen by deleting or resetting a session with a logged reason.
6. **Audit trail:** `session_events` records QR scans, location checks, app backgrounding, mock locations, and leaving the area.
7. **Privacy:** collect location only during an exam, tell students clearly, and delete `session_events` coordinates after the appeal period.

## Marking flow
Sync arrives → server compares `answers.response` with `options.is_correct` → fills `marks_awarded` → creates `results` row → `needs_manual_marking = true` if any SHORT/ESSAY answers exist → lecturer marks the rest → `released = true`.
