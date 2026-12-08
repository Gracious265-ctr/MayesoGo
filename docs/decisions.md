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

