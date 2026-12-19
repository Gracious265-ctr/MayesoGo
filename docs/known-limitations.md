# Known limitations

Date: 2026-12-19 (Phase 10.0 integration review)

These are the system's known limitations, separated into those that are
inherent MVP trade-offs and those that are simply untested in the current
environment. Details of the review itself are in
`docs/final-integration-report.md`, `docs/test-report.md` and
`docs/security-review.md`.

## Security / integrity trade-offs

- **QR key can be photographed and shared.** The MVP puts the per-exam unlock
  key in a staff-only QR code. Every view is audited and the window is narrow,
  but a photo of the code can be reused. Documented in `docs/decisions.md`.
- **One key per exam, no rotation.** Re-publishing creates a new package
  version, but the key is derived per exam.
- **Client-side trust.** A rooted device or modified app can lie about mock
  location, clock or answers. The server re-validates what it can (exam
  window, enrollment, package version, question/option membership, snapshot
  marking) but cannot attest the device.
- **Best-effort clock/tamper detection.** A changed clock is detected via
  boot count / elapsed-realtime anchors and logged as `CLOCK_ANOMALY`, but a
  device with full root access can defeat it. The server flags `late` from
  `submitted_at`, which a client could falsify (bounded by the exam window).
- **JWT refresh endpoint is not throttled** (login and upload are).

## Operational limitations

- **Throttle counters are per-process.** No shared `CACHES` backend is
  configured, so with multiple Gunicorn workers the effective login limit is
  per worker (10/min each) and counters reset on worker restart. A shared
  cache is recommended for production.
- **Login is CPU-expensive by design.** PBKDF2-SHA256 at Django's default
  1,500,000 iterations costs ~1 s per login single-threaded; on this
  4-thread host, 300 logins take ~200 s. The Phase 9.3 60-second target for
  300 students is therefore not achievable on this hardware without lowering
  the iteration count (not recommended) or more cores.
- **Indoor GPS accuracy.** Venue radius is generous and location problems
  are logged rather than always blocking; the QR code is the primary proof
  of presence.
- **Single small-VPS deployment assumed**; no horizontal scaling work has
  been done.
- **Results cache on the device is not cleared on logout** (deferred
  decision from Phase 7.2).
- **Samsung battery management** may kill background sync; users need a
  battery-optimisation exemption on some devices.

## Untested in this environment (not necessarily broken)

- **Device-level offline scenarios:** mobile data off at start, airplane mode
  during the exam, app process kill, phone reboot, battery death, mock-location
  app, on a real device or emulator. Their logic is covered by Android unit
  tests; the end-to-end device behaviour has not been run.
- **Android instrumentation tests** (`app/src/androidTest`: Room DAO,
  migrations, auth/device, exam list) - require a device.
- **Release APK on a device** - built and linted, but not installed or
  exercised on a device in this review.
- **PostgreSQL on the deployment VPS** - only the local 18.6 instance was
  used; deployment files are Phase 10.1.

Because of the untested device scenarios, the project does **not** claim
production readiness yet (per the Phase 10.0 constraint).
