# Decisions

## Exam unlock key delivery (MVP, phase 2.3)

**Decision:** the per-exam key is shown as a QR code on a staff-only page at
`/invigilator/exams/{id}/qr/`.

- The page is available only from 15 minutes before `start_at` until `end_at`.
- Only published exams have a key; drafts show a message instead.
- The QR contains JSON:
  `{"v":1,"exam_id":<id>,"package_version":<n>,"key_b64":"<32-byte key>"}`.
- The key is derived per exam with HKDF-SHA256 from the server master key and
  the exam's `key_salt`, the same derivation the app uses to open the package.
- Every visit writes an `audit_log` row (`invigilator.qr.view`) with the actor,
  exam id, package version, state and server time.
- The key is never logged, never placed in the URL, and the page sends
  `Cache-Control: no-store` and `X-Robots-Tag: noindex, nofollow`.

### Why this shape

An invigilator needs to release the key to a whole room with no network
dependency on the student phones. A short-lived, audited, staff-only page is
the smallest design that does that. A signed token instead of the key does not
remove the main risk: whatever is shown to the room can be photographed and
replayed.

### Known limitations

- **Photo sharing.** A student who photographs the code and also has the
  encrypted package can decrypt it remotely. The package alone is useless, and
  viewing is audited, but the MVP cannot prevent this. Accepted for the MVP.
- **One key per exam.** There is no per-venue or per-room key, so a leak covers
  every sitting of that exam until it is republished (new salt and version).
- **Staff account compromise.** Any staff account that can open the page can
  obtain the key inside the window. Audit rows make this detectable, not
  preventable.
- **Client-side trust.** The QR and package cannot stop a rooted device,
  screen recording or a modified app. Location checks are evidence, not
  enforcement.
- **Browser and display exposure.** The key exists in the browser process and
  on the invigilator's screen while shown; screenshots and shoulder surfing are
  outside the server's control.

### Revisit later

Options that raise the bar without changing the student flow:

1. Wrap the key per venue or per invigilator, released by a signed token bound
   to a venue and time window.
2. Require a second staff approval (two-person release) to open the page.
3. Rotate `key_salt` and republish if a leak is suspected; versioned snapshots
   already keep old sessions markable.
4. Add a short-lived, one-time nonce to the QR and have the app exchange it for
   the key, so a shared photo stops working after first use.

Any of these needs a new prompt and an update to this document.

## Marking rules (phase 3.2)

**Decision:** marking reads only the frozen `ExamSnapshot` that matches the
session's `package_version`. The live question bank is never consulted.

- MCQ and true/false are all-or-nothing.
- **Multi-select MCQ is exact-match only.** The selected set must equal the set
  of correct option ids; selecting every correct option plus an incorrect one
  scores zero. Partial credit is deliberately not given.
- SHORT and ESSAY answers are never auto-marked. A written answer without
  `marks_awarded` sets `needs_manual_marking`; a lecturer enters the mark and
  the result is recalculated.
- Unanswered questions score zero, but their marks still count in the total.
- Re-marking preserves written marks, the original grader and release state.
- Results are only visible to students after an explicit release action.

## Android build stack (phase 4.1)

**Decision:** Room 2.7.2, not the 2.6.1 in the original dependency note.

AGP 9.5 uses built-in Kotlin and pins KSP to `2.2.10-2.0.2`, which is KSP2.
Room 2.6.1 crashes during code generation under KSP2
(`IllegalStateException: unexpected jvm signature V`); KSP1 cannot be used with
built-in Kotlin. Room 2.7.0 is the first release with KSP2 support, so 2.7.2 is
the smallest compatible bump. Hilt must be 2.59.2 or newer for AGP 9; the app
uses 2.60.1.

`android.disallowKotlinSourceSets=false` stays in `gradle.properties` until
KSP is new enough to register generated sources through the AGP source sets
API. It is a compatibility switch, not a design choice.


## Android auth and transport (phase 4.2)

**Decision:** tokens are stored by a small Android Keystore AES-256-GCM wrapper
in SharedPreferences, and the session flow drives navigation.

- `androidx.security:security-crypto` is deprecated, so it is not used. The
  wrapper encrypts a JSON `StoredSession` with a non-exportable AES key and
  stores `base64(iv).base64(ciphertext)`; the GCM tag is part of the ciphertext.
  A corrupted or undecryptable value is deleted rather than crashing startup.
- The access and refresh tokens never touch Logcat, `BuildConfig` or files.
  Debug HTTP logging is `BASIC`, which does not print bodies or headers.
- The API base URL is a `BuildConfig` field: debug from `local.properties`
  (LAN address for a phone, `10.0.2.2` for the emulator), release HTTPS only.
  Cleartext is permitted by a debug-only network security config.
- One `OkHttp Authenticator` refreshes on a 401 and retries once. It skips
  `/auth/login` and `/auth/refresh`, so bad credentials cannot trigger a refresh
  loop. A 401/403 from the refresh endpoint signs the student out; an offline
  failure keeps the tokens so the retry can happen later.
- `TokenStore.session` is the single source of truth. The NavHost observes it,
  which keeps login, logout and an expired refresh consistent across screens.
- The end-to-end test uses the real Keystore and the live backend, but it is
  opt-in via instrumentation arguments so ordinary CI runs stay offline.

**Trade-off:** reading and decrypting the session happens synchronously when
the store is first created, so the app can decide its start destination without
a loading flash. The payload is small and the Keystore call is local. Token
writes are moved to `Dispatchers.IO`.

## Android exam list (phase 4.3)

**Decision:** the exam list is a Room cache. A refresh writes to Room and the
screen only ever reads from it.

- `DefaultExamRepository.refresh()` fetches `GET /api/exams/`, maps the DTO to
  `ExamEntity` and upserts it. Refresh never touches the package columns:
  `ExamDao.upsertFetched` copies `packagePath`, `packageSha256`,
  `packageVersion` and `downloadedAt` from the existing row, so a metadata
  refresh cannot make a verified package look missing.
- Exams the server no longer lists are pruned, except exams that have a local
  session. The attempt history must stay readable offline even after the exam
  is unpublished.
- State chips are derived from the newest local session, then from the exam:
  a session wins (`In progress`, `Submitted`, `Synced`), otherwise the exam is
  `Closed` after `end_at`, `Downloaded` when the package is on disk,
  `Ready to download` from 24 hours before `start_at`, and `Upcoming` before
  that. `Closed` is an addition to the six chips in the plan; showing an
  undownloaded past exam as `Upcoming` would be wrong.
- The 24-hour download window is a client-side presentation choice. The backend
  serves the package whenever the exam is published; phase 5.1 decides when to
  actually download.
- The countdown is recomputed from a one-minute ticker in the ViewModel, so the
  screen has no timer and the "starts in" text stays current.
- A failed refresh keeps the cached list. With data on screen the failure is a
  small offline banner; with an empty cache it is the empty state with a retry
  button. A successful refresh clears the banner.
- The first visit triggers a refresh automatically; pull-to-refresh or the retry
  button is explicit afterwards.

**Trade-off:** the list shows start times in `Africa/Blantyre` regardless of the
phone's time zone, because the exam schedule is Malawian. Tests pin the clock
and the ticker through `TimeProvider` and `UiTicker` so they do not sleep.

## Android package download (phase 5.1)

**Decision:** packages are streamed to a `.part` file, checksum-verified, then
renamed into place before Room records them.

- `PackageStore` writes `filesDir/exams/<examId>-v<version>.mgp`. The body is
  hashed while it is streamed, and the file is only renamed after the SHA-256
  matches `X-Package-SHA256`. A mismatch, a dropped connection or a cancelled
  coroutine deletes the partial file, so an unusable package can never look
  downloaded. Older versions for the same exam are pruned.
- A failed download retries twice (three attempts in total) with a one-second
  and then two-second wait. Only network failures (including a broken body
  stream) are retried; a checksum failure, HTTP 401/403 or 404 is reported
  immediately. The downloader returns an offline result after the last attempt.
- The server-advertised `X-Package-Version` is stored as `packageVersion`.
  A newer `serverPackageVersion` from a refresh makes the list offer
  "Update package"; the same version is not downloaded again.
- The package key is never part of this flow. The only key the phone holds is
  the one scanned from the invigilator's QR code in phase 5.3, and it is kept
  in memory for the session.
- The list shows per-exam progress from the bytes read, including an
  indeterminate bar when the server does not send a content length.

**Trade-off:** the download worker lives in the ViewModel's scope for now. The
package survives process death, and a partial file is cleaned up when the
download coroutine is cancelled. Moving the transfer to WorkManager can come
with the later session-sync work if downloads need to continue in the
background.

## Android package decryption (phase 5.2)

**Decision:** decryption and JSON parsing are one small, testable step, and the
parser refuses any package that contains answer data.

- `ExamCrypto` decrypts the layout the backend writes: a 12-byte nonce followed
  by AES-256-GCM ciphertext and its tag, using `AES/GCM/NoPadding` with a
  128-bit tag. It then gunzips the plaintext and parses the JSON into
  `ExamPackage`, `PackageQuestion`, `PackageOption` and the location models.
- The key array is zeroed in a `finally` block on both success and failure, so
  a caller cannot reuse it by accident. The key is only ever held in memory;
  it is never written to Room, a file or a log.
- Wrong keys, tampered nonces/ciphertext and truncated blobs throw
  `ExamPackageDecryptionException`. Valid ciphertext with malformed gzip, JSON,
  a missing field, an unknown `qtype` or an unsupported format version throws
  `ExamPackageFormatException`. Messages never include the key or plaintext.
- The parser walks the JSON and rejects any object with an `is_correct` key,
  even before deserialisation. The backend already strips correctness flags;
  this is a second line of defence so a server regression cannot leak answers
  into the phone's memory. Question text that merely mentions the word is
  still allowed because only keys are checked.
- `expectedExamId` lets phase 5.3 reject a package that does not belong to the
  exam the student selected, independent of the QR payload check.
- The Django `crypto_test_vector` output is copied verbatim into the unit test.
  It proves that Python's `AESGCM` (nonce + ciphertext + tag) and Android's
  `Cipher` agree. A separate test builds a gzipped package in Kotlin to cover
  the full file format.

**Trade-off:** the decrypted JSON is briefly a `String` in memory, which Kotlin
cannot zero. Everything that can be zeroed (the key and decrypted bytes) is
zeroed, and the plaintext is never logged or persisted.

## Android start-exam flow (phase 5.3)

**Decision:** the start sequence is local, explicit and mirrors the server's
admission rules before anything is written to Room.

- The phone's window mirrors `exams/services/sessions.py`: an exam opens at
  `start_at - grace_minutes` and closes at `end_at`. The phone clock is
  advisory; the server still decides whether an uploaded session is valid.
- The package must be downloaded and the QR's `package_version` must match the
  version on disk. A stale QR code gets a "download the updated package"
  message instead of a decryption failure.
- Location permission is requested on the button press, with a plain-language
  explanation, and only fine location is accepted. One Fused Location Provider
  fix is requested with a 60 second timeout and checked with
  `GeofenceChecker`. The screen shows the distance and offers a retry.
- A no-fix for `GEOFENCE_QR` can continue to the QR scan; the session records
  `NO_FIX` and `LOCATION_OVERRIDE`. A no-fix for `GEOFENCE` only asks the
  student to find the invigilator. `NONE` skips the step entirely.
- A mock location blocks the start. There is no session yet at this point, so
  the block is explained in the UI; the `MOCK_LOCATION` session event is
  recorded by the in-exam monitoring in phase 6.3.
- CameraX and the bundled ML Kit barcode model scan the QR offline. The payload
  is the backend's JSON (`v`, `exam_id`, `package_version`, `key_b64`) and is
  parsed by `QrPayloadParser`, which rejects other versions, missing fields,
  non-base64 data and keys that are not 32 bytes.
- `StartExamRepository` re-checks the exam id and version, decrypts the package
  with the QR key, then creates the session with a random UUID, a
  `SecureRandom` seed, wall-clock `started_at`, the elapsed-realtime anchor,
  the boot count and the deadline (duration plus grace). The same transaction
  writes `LOCATION_CHECK`/`NO_FIX`/`LOCATION_OVERRIDE` and `QR_SCANNED`, with
  the DAO assigning sequence numbers starting at 1.
- The QR key is zeroed by `StartExamRepository` in a `finally` block on every
  path, including rejected codes and decryption failures. It is never stored in
  Room or a file.
- The start flow ends at the exam screen. The in-progress session is resumable,
  so a restart or process death reopens it (with the cached questions from
  phase 6.1) without asking for another QR scan.

**Trade-off:** a mock location cannot be written as a server-visible event
before a session exists. Blocking the start is the safety-critical part; the
audit event is added once the exam is running. A second trade-off is that the
start window uses the phone clock, which a student can change. The server
re-validates `started_at` on upload, so a tampered clock produces a rejected or
late session rather than an accepted early start.

## Android exam screen (phase 6.1)

**Decision:** the QR key still never leaves memory, but the decrypted questions
are cached in Room so the attempt can reopen after a restart without another
scan.

- When the QR key successfully decrypts the package, `StartExamRepository`
  replaces the exam's cached questions in Room. The rows contain only the
  client-visible package fields (question, type, marks, options); `is_correct`
  is not part of the package and is rejected by the parser. The key and the
  encrypted package are untouched by this step.
- A session stores the package's `randomize` flag. `ExamOrdering` sorts by
  position and then shuffles with the session seed using an explicit
  Fisher-Yates loop over `java.util.Random`. Options use a per-question seed
  derived from the session seed, so question and option order is identical on
  every reload and after process death.
- One question is shown at a time with a palette. MCQ questions use checkboxes
  because the package does not reveal whether a question has one or several
  correct options; true/false uses radio buttons. SHORT uses a single-line
  field and ESSAY a multi-line field.
- Every selection or text change is queued in order and written through
  `SessionDao.saveAnswer`, which stamps `answered_at` and increments the
  answer revision atomically. The local "flag for review" marker and the last
  viewed question are stored in the same Room row (flag) and session (question
  id); flagging does not change the answer content or its revision.
- Room moved to version 2 with an additive migration for `sessions.randomize`,
  `sessions.currentQuestionId` and `answers.flagged`. Existing sessions and
  answers are preserved.

**Trade-off:** decrypted question content now exists at rest in the app-private
Room database. It contains no answer key, but a rooted phone could read the
questions before the exam. The alternative, storing the QR key, would be
worse; refusing to persist questions would make process death unrecoverable
without another invigilator scan. Answers remain the only student-produced data
and are already stored locally by design. A session created before this phase
has no cached questions and asks the invigilator for help instead of guessing.

## Android timer and exam lifecycle (phase 6.2)

**Decision:** the countdown is derived from the session every time, never from
a decrementing local variable, so rotation and process death cannot reset it.

- `ExamTimer` computes the duration as `deadlineAt - startedAt`. When the
  current boot count equals the stored `bootCount`, it subtracts the
  elapsed-realtime delta from `elapsedRealtimeAnchor`. `SystemClock` cannot be
  changed by the student, so changing the wall clock does not buy time.
- After a reboot the elapsed anchor belongs to a previous boot. The code falls
  back to `deadlineAt - nowWall`, sets the session's `timeAnomaly` flag and
  appends one `CLOCK_ANOMALY` event. The anomaly is logged once per screen
  lifetime even though the fallback is used on every tick.
- A one-second `TimerTicker` is injected, so tests drive `onTimerTick()` with a
  fake `SessionClock` instead of waiting in real time. The screen warns at
  ten minutes and again at one minute, and calls
  `SessionDao.markSubmitted(AUTO_SUBMITTED, PENDING)` at zero. Upload stays in
  phase 7.1; the receipt and sync badges come later.
- `FLAG_SECURE` and `FLAG_KEEP_SCREEN_ON` are added when the exam screen is
  composed and cleared when it leaves, so other screens are not affected.
  Back is intercepted with a leave-confirmation dialog while the exam is live;
  after submission it goes straight back to the exam list.
- `ON_START`/`ON_STOP` from the screen's lifecycle owner append
  `APP_FOREGROUND`/`APP_BACKGROUND` events. Consecutive duplicates are skipped.
  Answers and flags continue to be written independently of the countdown.

**Trade-off:** using the screen lifecycle means a configuration change can
produce a background/foreground pair. That is acceptable audit noise and far
safer than missing a real backgrounding. Auto-submit marks the session pending
but does not itself upload it; until the sync worker exists, the session waits
on the phone. If the local auto-submit write fails, the screen keeps retrying on
the next tick and tells the student to ask the invigilator.

## Android in-exam location monitoring (phase 6.3)

**Decision:** location is advisory during the attempt. It produces audit
events but never blocks, pauses or ends an exam.

- While the exam screen is in the foreground and the attempt is live,
  `FusedLocationSource.locationUpdates` requests balanced-power updates every
  30 seconds. Updates stop on `ON_STOP`, on submission, and when the exam has
  no venue (`NONE`). They resume on `ON_START`.
- `LocationMonitor` is a pure state machine so its rules are unit-testable
  without a device. Every reading is evaluated by `GeofenceChecker`; the
  monitor then emits:
  - `LOCATION_CHECK` at most once every five minutes, carrying the reading and
    its inside/outside result;
  - `LEFT_AREA` only after three consecutive outside readings, which prevents
    a single noisy boundary fix from becoming an incident;
  - `NO_FIX` once per outage, cleared as soon as a usable fix returns;
  - `MOCK_LOCATION` once per continuous run of mock readings.
- Events are appended through `SessionDao.appendEvent`, which assigns the next
  per-session `seq`, so uploads stay ordered and idempotent. Each event carries
  latitude, longitude, accuracy, the mock flag and the inside-area result.
- A revoked permission mid-exam is treated as one `NO_FIX` outage; the exam
  keeps running. Any other provider error simply stops updates until the next
  foreground.

**Trade-off:** balanced power and a 30-second interval can miss a brief exit
from the venue, and the screen lifecycle means a configuration change restarts
the update request. Both are acceptable because monitoring is evidence, not
enforcement. The server can still decide how to treat repeated `LEFT_AREA`
events when results are reviewed.

## Android submit flow and receipt (phase 6.4)

**Decision:** submitting writes one durable state change and then shows a
receipt read from Room, so the confirmation survives process death.

- The exam screen's Submit button opens a summary dialog with answered,
  unanswered and flagged counts. Confirming calls `SessionDao.markSubmitted`
  with `SUBMITTED` and `PENDING`, stamps `submittedAt`, cancels the countdown
  and stops location monitoring.
- The screen navigates to `session/{id}/receipt`, replacing the exam entry on
  the back stack. The receipt shows the exam title, submission time, number of
  answered questions and the sync state. It observes the session row, so
  "Saved on this phone" becomes "Uploaded" when the sync worker updates it.
- Answered questions are counted from `selection`/`text`, so a question that
  was only flagged does not count as answered.
- Auto-submit follows the same receipt path. Reaching a submitted session
  again (for example a process restart) redirects to its receipt, and the start
  flow refuses to open a new attempt once a submitted session exists.
- `SessionSyncScheduler` is the upload boundary. Phase 6.4 binds a deferred
  implementation that leaves the session `PENDING`; phase 7.1 replaces that
  binding with WorkManager and the real `SyncWorker`.

**Trade-off:** the last answer keystrokes are queued independently of the
submit write, so a submit can complete while one final answer write is still in
flight. Both rows are written locally before upload is attempted in phase 7.1,
and the upload reads the final state, so no answer is lost. The deferred
scheduler means a submitted attempt is not uploaded yet; that is deliberate
until phase 7.1 exists.
