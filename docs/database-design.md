# MayesoGo: Database Design

This is the current server and device data model. It follows section 4 of
`docs/implementation-plan.md`; if the two disagree, the implementation plan
wins.

## Entity relationships
```mermaid
erDiagram
  USER ||--o{ DEVICE : registers
  USER ||--o{ COURSE : teaches
  USER ||--o{ ENROLLMENT : has
  COURSE ||--o{ ENROLLMENT : has
  COURSE ||--o{ QUESTION : owns
  QUESTION ||--o{ OPTION : has
  VENUE ||--o{ EXAM : hosts
  COURSE ||--o{ EXAM : schedules
  EXAM ||--o{ EXAM_QUESTION : contains
  QUESTION ||--o{ EXAM_QUESTION : used_in
  EXAM ||--o{ EXAM_SNAPSHOT : freezes
  EXAM ||--o{ EXAM_INVIGILATOR : staffed_by
  USER ||--o{ EXAM_INVIGILATOR : invigilates
  EXAM ||--o{ EXAM_SESSION : attempted_in
  USER ||--o{ EXAM_SESSION : sits
  EXAM_SESSION ||--o{ ANSWER : records
  EXAM_SESSION ||--o{ SESSION_EVENT : logs
  EXAM_SESSION ||--|| RESULT : produces
  USER ||--o{ AUDIT_LOG : acts
```

## Server tables (PostgreSQL)

| Table | Purpose | Key fields |
|---|---|---|
| `users` | Students, lecturers, admins | `role`, `student_id` (unique), `must_change_password` |
| `devices` | Phones/tablets, admin-approved | `user`, `device_id`, `approved`, `first_seen_at`, `last_seen_at`, UNIQUE(user, device_id) |
| `courses` / `enrollments` | Who teaches and who takes what | `code`, `lecturer`, UNIQUE(student, course) |
| `questions` / `options` | Question bank | `qtype`, `marks`, `topic`, `options.is_correct` (server only) |
| `venues` | Reusable exam locations | `name`, `latitude`, `longitude`, `radius_m`, `wifi_name`, `is_active` |
| `exams` | Scheduled exam and its rules | `start_at`, `end_at`, `duration_minutes`, `venue`, `location_mode`, `key_salt`, `package_version`, `package_sha256`, `published_at`, `grace_minutes`, `results_release_at`, `randomize`, `instructions` |
| `exam_questions` | Questions chosen for an exam | `position`, `marks`, UNIQUE(exam, question) |
| `exam_snapshots` | Frozen content at publish | `package_version`, `snapshot` (JSON), `package` (encrypted bytes), UNIQUE(exam, package_version) |
| `exam_invigilators` | Who may open the exam QR page | `exam`, `user`, `venue`, UNIQUE(exam, user) |
| `exam_sessions` | One student's attempt | UUID, `seed`, `app_version`, `package_version`, `started_at`, `submitted_at`, `synced_at`, `late`, `time_anomaly`, `extra_minutes`, UNIQUE(exam, student) |
| `answers` | Latest answer per question | `selection` (JSON list of option IDs), `text`, `answered_at`, `revision`, `marks_awarded`, UNIQUE(session, question) |
| `session_events` | Audit trail with client sequence | `seq`, `event_type`, lat/lng, `is_mock`, `inside_area`, `occurred_at`, UNIQUE(session, seq) |
| `results` | Score and release state | `score`, `total`, `needs_manual_marking`, `released`, `graded_by`, `graded_at`, `released_at` |
| `audit_log` | Audited staff actions | `actor`, `action`, `target_type`, `target_id`, `detail` (JSON), `at` |

## Device tables (Room / SQLite)

`exams`, `questions`, `sessions`, `answers`, `session_events`. The exam package
is stored as a file, not a blob: Room keeps `packagePath`, `packageSha256` and
`packageVersion`. Anything that must upload carries a `syncStatus` flag.

## Key design decisions

1. **Correct answers never leave the server.** The exam package contains options
   without `is_correct`. Marking runs on the server from the published snapshot.
2. **Offline unlock:** the package is AES-256-GCM encrypted. The key is derived
   as HKDF-SHA256(server master key, `exams.key_salt`, exam id + context); only
   the salt is stored. The key is shown as a QR on the staff-only invigilator
   page inside the start window, and every view is audited.
3. **Frozen content:** publishing creates an `exam_snapshots` row. Packages and
   marking read the snapshot, never the live question bank.
4. **Session ID is created on the phone** (UUID), so uploads are idempotent.
   `session_events.seq` is unique per session so re-uploads cannot duplicate.
5. **Fair timing:** the phone stores a wall-clock deadline and an
   `elapsedRealtime` anchor plus the boot count. The server stores
   `submitted_at` (device) and `synced_at` (server) separately and flags late or
   anomalous submissions.
6. **Single attempt:** UNIQUE(exam, student). Admin reopens an attempt with an
   audited override and extra minutes, never by deleting the session silently.
7. **Audit trail:** `session_events` covers exam-time evidence; `audit_log`
   covers staff actions such as reopen, override, device reset and unpublish.
8. **Privacy:** location is collected only during an exam, students are told,
   and event coordinates are deleted after the appeal period.

## Marking flow

Sync arrives → the server validates the upload → objective answers are compared
with the snapshot's correctness flags → `marks_awarded` is filled → a `results`
row is created → `needs_manual_marking` is set if any SHORT/ESSAY answers exist
→ the lecturer marks those and the result is recalculated → releasing results
sets `released_at`.
