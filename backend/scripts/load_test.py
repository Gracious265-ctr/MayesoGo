#!/usr/bin/env python3
"""Load test: log in students and upload one complete exam session each.

Uses only the Python standard library. Run it against a local Gunicorn server
(the deployment target for the Phase 9.3 test is four sync workers):

    backend/venv/bin/python backend/scripts/load_test.py \\
        --base-url http://127.0.0.1:8000 \\
        --fixture /tmp/opencode/mayesogo_loadtest_fixture.json \\
        --json-output /tmp/opencode/loadtest-result.json

Design notes:
* Logins and uploads run as two concurrent phases. Every simulated student
  starts its login together, then every successful student starts its upload
  together; upload latency is therefore measured at full concurrency.
* When the target host is loopback, each simulated student binds a distinct
  127/8 source address by default. The production login throttle is 10/min per
  client IP, so a single source address would throttle 290 of 300 students.
  Using distinct loopback addresses preserves the throttle code path while
  simulating 300 different client IPs. Pass --single-source-ip to disable.
* A background sampler reads Linux /proc CPU counters for PostgreSQL and
  Gunicorn processes, reporting CPU seconds and average CPU cores used during
  the run (and each phase). It does not require psutil.
"""

import argparse
import http.client
import json
import math
import os
import threading
import time
import uuid
from datetime import datetime, timedelta, timezone
from pathlib import Path
from urllib.parse import urlparse


def parse_args():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument(
        "--base-url",
        default="http://127.0.0.1:8000",
        help="Server base URL (default: http://127.0.0.1:8000).",
    )
    parser.add_argument(
        "--fixture",
        required=True,
        help="Fixture JSON written by manage.py seed_loadtest.",
    )
    parser.add_argument(
        "--limit",
        type=int,
        default=None,
        help="Use only the first N fixture students (smoke tests).",
    )
    parser.add_argument(
        "--timeout",
        type=float,
        default=300.0,
        help="Per-request socket timeout in seconds (default: 300).",
    )
    parser.add_argument(
        "--max-seconds",
        type=float,
        default=60.0,
        help="Target total wall time in seconds (default: 60).",
    )
    parser.add_argument(
        "--single-source-ip",
        action="store_true",
        help="Do not spread loopback clients across distinct 127/8 addresses.",
    )
    parser.add_argument(
        "--json-output",
        default=None,
        help="Optional path to write the full metrics JSON.",
    )
    return parser.parse_args()


def percentile(values, fraction):
    if not values:
        return None
    ordered = sorted(values)
    rank = max(1, math.ceil(fraction * len(ordered)))
    return ordered[min(rank - 1, len(ordered) - 1)]


def round_ms(seconds):
    return None if seconds is None else round(seconds * 1000.0, 2)


def latency_summary(millis):
    if not millis:
        return {"count": 0, "p50_ms": None, "p95_ms": None, "p99_ms": None, "max_ms": None}
    return {
        "count": len(millis),
        "p50_ms": round(percentile(millis, 0.50), 2),
        "p95_ms": round(percentile(millis, 0.95), 2),
        "p99_ms": round(percentile(millis, 0.99), 2),
        "max_ms": round(max(millis), 2),
        "mean_ms": round(sum(millis) / len(millis), 2),
    }


def loopback_source_ip(index):
    """Return a unique 127/8 address for each simulated client."""
    major = 1 + (index // 250)
    minor = 1 + (index % 250)
    return f"127.0.{major}.{minor}"


class ProcessCpuMonitor:
    """Accumulate Linux /proc CPU jiffies for postgres and gunicorn processes."""

    def __init__(self, interval=0.05):
        self.interval = interval
        self._ticks_per_second = os.sysconf("SC_CLK_TCK")
        self._lock = threading.Lock()
        self._last = {}
        self._totals = {"postgres": 0.0, "gunicorn": 0.0}
        self._samples = []
        self._last_poll_time = None
        self._stop = threading.Event()
        self._thread = None
        self._baseline = {}

    @staticmethod
    def _read_processes():
        processes = {}
        for name in os.listdir("/proc"):
            if not name.isdigit():
                continue
            pid = int(name)
            try:
                with open(f"/proc/{pid}/stat", "rb") as handle:
                    stat = handle.read().decode("utf-8", "replace")
                close_paren = stat.rfind(")")
                comm = stat[stat.find("(") + 1 : close_paren]
                if comm == "postgres":
                    kind = "postgres"
                elif comm.startswith("gunicorn"):
                    kind = "gunicorn"
                else:
                    continue
                fields = stat[close_paren + 2 :].split()
                # Field 3 is state; utime is field 14, stime is field 15.
                ticks = int(fields[11]) + int(fields[12])
                processes[pid] = (kind, ticks)
            except (FileNotFoundError, ProcessLookupError, PermissionError, ValueError, IndexError):
                continue
        return processes

    def _poll(self):
        now = time.perf_counter()
        processes = self._read_processes()
        with self._lock:
            delta = {"postgres": 0.0, "gunicorn": 0.0}
            for pid, (kind, ticks) in processes.items():
                previous = self._last.get(pid)
                if previous is None:
                    # A process spawned after monitoring began: count its CPU
                    # from zero, since none of it existed before the test.
                    if self._last_poll_time is not None:
                        delta[kind] += ticks / self._ticks_per_second
                elif previous[0] == kind and ticks >= previous[1]:
                    delta[kind] += (ticks - previous[1]) / self._ticks_per_second
            self._last = processes
            for kind in self._totals:
                self._totals[kind] += delta[kind]
            self._samples.append((now, dict(self._totals)))
            if len(self._samples) > 20000:
                self._samples = self._samples[-20000:]
            self._last_poll_time = now
            return now, dict(self._totals)

    def start(self):
        self._last = self._read_processes()
        self._last_poll_time = time.perf_counter()
        self._baseline = self.snapshot()
        self._thread = threading.Thread(target=self._run, daemon=True)
        self._thread.start()

    def _run(self):
        while not self._stop.wait(self.interval):
            self._poll()

    def snapshot(self):
        if self._thread is None:
            return self._poll()
        return self._poll()

    def stop(self):
        self._stop.set()
        if self._thread is not None:
            self._thread.join(timeout=2.0)
        return self.snapshot()

    def _peak_cores(self, kind, start_time, end_time):
        with self._lock:
            points = list(self._samples)
        points = [
            point for point in points if start_time <= point[0] <= end_time
        ]
        if len(points) < 2:
            return 0.0
        peak = 0.0
        for (t1, totals1), (t2, totals2) in zip(points, points[1:]):
            elapsed = t2 - t1
            if elapsed <= 0:
                continue
            peak = max(
                peak,
                max(totals2[kind] - totals1[kind], 0.0) / elapsed,
            )
        return peak

    def phase_stats(self, start, end):
        elapsed = max(end[0] - start[0], 1e-9)
        cpu_seconds = max(end[1]["postgres"] - start[1]["postgres"], 0.0)
        gunicorn_seconds = max(end[1]["gunicorn"] - start[1]["gunicorn"], 0.0)
        postgres_peak = self._peak_cores("postgres", start[0], end[0])
        gunicorn_peak = self._peak_cores("gunicorn", start[0], end[0])
        host_cpus = os.cpu_count() or 1
        return {
            "wall_seconds": round(elapsed, 3),
            "postgres_cpu_seconds": round(cpu_seconds, 3),
            "postgres_avg_cores": round(cpu_seconds / elapsed, 3),
            "postgres_avg_percent_one_core": round(100.0 * cpu_seconds / elapsed, 1),
            "postgres_avg_percent_host": round(
                100.0 * cpu_seconds / elapsed / host_cpus, 1
            ),
            "postgres_peak_percent_one_core": round(100.0 * postgres_peak, 1),
            "gunicorn_cpu_seconds": round(gunicorn_seconds, 3),
            "gunicorn_avg_cores": round(gunicorn_seconds / elapsed, 3),
            "gunicorn_avg_percent_one_core": round(
                100.0 * gunicorn_seconds / elapsed, 1
            ),
            "gunicorn_avg_percent_host": round(
                100.0 * gunicorn_seconds / elapsed / host_cpus, 1
            ),
            "gunicorn_peak_percent_one_core": round(100.0 * gunicorn_peak, 1),
        }


def build_upload_payload(fixture, index, now):
    timestamp = now.isoformat()
    venue = fixture["venue"]
    answers = []
    for question in fixture["questions"]:
        options = question.get("options") or []
        if options:
            selection = [options[0]]
            text = ""
        else:
            selection = []
            text = "Synthetic load-test answer."
        answers.append(
            {
                "question_id": question["id"],
                "selection": selection,
                "text": text,
                "answered_at": timestamp,
                "revision": 1,
            }
        )
    earlier = (now - timedelta(seconds=2)).isoformat()
    slightly_later = (now - timedelta(seconds=1)).isoformat()
    events = [
        {
            "seq": 1,
            "type": "LOCATION_CHECK",
            "at": earlier,
            "lat": venue["lat"],
            "lng": venue["lng"],
            "accuracy_m": 5.0,
            "is_mock": False,
            "inside_area": True,
        },
        {
            "seq": 2,
            "type": "QR_SCANNED",
            "at": earlier,
        },
        {
            "seq": 3,
            "type": "APP_BACKGROUND",
            "at": slightly_later,
        },
        {
            "seq": 4,
            "type": "APP_FOREGROUND",
            "at": slightly_later,
        },
    ]
    return {
        "exam_id": fixture["exam_id"],
        "device_id": f"load-device-{index + 1:03d}",
        "app_version": "loadtest",
        "package_version": fixture["package_version"],
        "seed": 42,
        "started_at": timestamp,
        "submitted_at": timestamp,
        "status": "SUBMITTED",
        "start_location": {
            "lat": venue["lat"],
            "lng": venue["lng"],
            "accuracy_m": 5.0,
            "is_mock": False,
        },
        "answers": answers,
        "events": events,
    }


def http_json(connection, method, path, payload=None, token=None, timeout_note=None):
    body = json.dumps(payload, separators=(",", ":")).encode("utf-8")
    headers = {
        "Content-Type": "application/json",
        "Accept": "application/json",
        "Content-Length": str(len(body)),
    }
    if token:
        headers["Authorization"] = f"Bearer {token}"
    started = time.perf_counter()
    try:
        connection.request(method, path, body=body, headers=headers)
        response = connection.getresponse()
        raw = response.read()
    except Exception:
        elapsed = time.perf_counter() - started
        return None, None, None, elapsed
    elapsed = time.perf_counter() - started
    text = raw.decode("utf-8", "replace")
    try:
        data = json.loads(text) if text else None
    except json.JSONDecodeError:
        data = None
    return response.status, data, text, elapsed


def make_connection(scheme, host, port, timeout, source_ip):
    connection_class = (
        http.client.HTTPSConnection
        if scheme == "https"
        else http.client.HTTPConnection
    )
    source_address = (source_ip, 0) if source_ip else None
    return connection_class(
        host,
        port,
        timeout=timeout,
        source_address=source_address,
    )


def main():
    args = parse_args()
    fixture = json.loads(Path(args.fixture).read_text(encoding="utf-8"))
    students = fixture["students"]
    if args.limit is not None:
        students = students[: args.limit]
    if not students:
        raise SystemExit("Fixture contains no students.")

    parsed = urlparse(args.base_url)
    scheme = parsed.scheme or "http"
    host = parsed.hostname or "127.0.0.1"
    port = parsed.port or (443 if scheme == "https" else 80)
    base_path = parsed.path.rstrip("/")
    login_path = f"{base_path}/api/auth/login"

    loopback = host in {"127.0.0.1", "localhost", "::1"}
    spread_ips = loopback and not args.single_source_ip

    def source_for(index):
        return loopback_source_ip(index) if spread_ips else None

    total_students = len(students)
    login_latencies = []
    upload_latencies = []
    all_latencies = []
    errors = []
    metrics_lock = threading.Lock()
    tokens = {}
    upload_success_count = {"value": 0}
    query_question_count = len(fixture["questions"])

    monitor = ProcessCpuMonitor()
    checkpoint = {}

    def login_barrier_action():
        checkpoint["login_start"] = monitor.snapshot()
        checkpoint["login_start_wall"] = time.perf_counter()

    def upload_barrier_action():
        checkpoint["upload_start"] = monitor.snapshot()
        checkpoint["upload_start_wall"] = time.perf_counter()

    login_barrier = threading.Barrier(total_students, action=login_barrier_action)

    def login_student(index):
        student_id = students[index]
        source_ip = source_for(index)
        connection = None
        try:
            login_barrier.wait()
            connection = make_connection(
                scheme, host, port, args.timeout, source_ip
            )
            status, data, text, elapsed = http_json(
                connection,
                "POST",
                login_path,
                {"student_id": student_id, "password": fixture["password"]},
            )
            latency_ms = round_ms(elapsed)
            with metrics_lock:
                login_latencies.append(latency_ms)
                all_latencies.append(latency_ms)
            if status != 200 or not isinstance(data, dict) or not data.get("access"):
                with metrics_lock:
                    errors.append(
                        {
                            "student_id": student_id,
                            "phase": "login",
                            "status": status,
                            "detail": (text or "")[:240],
                        }
                    )
                return index, None
            return index, data["access"]
        except Exception as exc:
            with metrics_lock:
                errors.append(
                    {
                        "student_id": student_id,
                        "phase": "login",
                        "status": None,
                        "detail": f"{type(exc).__name__}: {exc}",
                    }
                )
            return index, None
        finally:
            if connection is not None:
                connection.close()

    login_start_wall = None
    login_end_wall = None
    upload_start_wall = None
    upload_end_wall = None

    monitor.start()
    from concurrent.futures import ThreadPoolExecutor

    try:
        with ThreadPoolExecutor(max_workers=total_students) as executor:
            futures = [executor.submit(login_student, i) for i in range(total_students)]
            for future in futures:
                index, token = future.result()
                if token:
                    tokens[index] = token
        checkpoint["login_end"] = monitor.snapshot()
        checkpoint["login_end_wall"] = time.perf_counter()

        successful = sorted(tokens)
        if successful:
            upload_barrier = threading.Barrier(
                len(successful), action=upload_barrier_action
            )

            def upload_student(index):
                student_id = students[index]
                source_ip = source_for(index)
                connection = None
                try:
                    upload_barrier.wait()
                    connection = make_connection(
                        scheme, host, port, args.timeout, source_ip
                    )
                    session_id = uuid.uuid4()
                    payload = build_upload_payload(
                        fixture, index, datetime.now(timezone.utc)
                    )
                    status, data, text, elapsed = http_json(
                        connection,
                        "PUT",
                        f"{base_path}/api/sessions/{session_id}/",
                        payload,
                        token=tokens[index],
                    )
                    latency_ms = round_ms(elapsed)
                    with metrics_lock:
                        upload_latencies.append(latency_ms)
                        all_latencies.append(latency_ms)
                    valid = (
                        status == 200
                        and isinstance(data, dict)
                        and data.get("status") == "RECEIVED"
                        and data.get("session_status") == "SUBMITTED"
                        and data.get("answers_total") == query_question_count
                        and data.get("events_total") == len(payload["events"])
                    )
                    if not valid:
                        with metrics_lock:
                            errors.append(
                                {
                                    "student_id": student_id,
                                    "phase": "upload",
                                    "status": status,
                                    "detail": (text or "")[:240],
                                }
                            )
                    else:
                        with metrics_lock:
                            upload_success_count["value"] += 1
                except Exception as exc:
                    with metrics_lock:
                        errors.append(
                            {
                                "student_id": student_id,
                                "phase": "upload",
                                "status": None,
                                "detail": f"{type(exc).__name__}: {exc}",
                            }
                        )
                finally:
                    if connection is not None:
                        connection.close()

            with ThreadPoolExecutor(max_workers=len(successful)) as executor:
                futures = [
                    executor.submit(upload_student, index)
                    for index in successful
                ]
                for future in futures:
                    future.result()
        checkpoint["end"] = monitor.snapshot()
        checkpoint["end_wall"] = time.perf_counter()
    finally:
        monitor.stop()

    login_start = checkpoint.get("login_start")
    login_end = checkpoint.get("login_end")
    upload_start = checkpoint.get("upload_start")
    end = checkpoint.get("end")
    login_start_wall = checkpoint.get("login_start_wall")
    login_end_wall = checkpoint.get("login_end_wall")
    upload_start_wall = checkpoint.get("upload_start_wall")
    upload_end_wall = checkpoint.get("end_wall")

    total_wall = (
        (upload_end_wall or login_end_wall) - login_start_wall
        if login_start_wall and (upload_end_wall or login_end_wall)
        else 0.0
    )
    login_wall = (
        login_end_wall - login_start_wall
        if login_start_wall and login_end_wall
        else 0.0
    )
    upload_wall = (
        upload_end_wall - upload_start_wall
        if upload_start_wall and upload_end_wall
        else 0.0
    )

    login_request_count = len(login_latencies)
    upload_request_count = len(upload_latencies)
    total_requests = login_request_count + upload_request_count
    report = {
        "target": {
            "base_url": args.base_url,
            "students": total_students,
            "questions_per_session": query_question_count,
            "distinct_loopback_source_ips": spread_ips,
            "max_seconds": args.max_seconds,
        },
        "duration": {
            "login_seconds": round(login_wall, 3),
            "upload_seconds": round(upload_wall, 3),
            "total_seconds": round(total_wall, 3),
            "within_target": total_wall <= args.max_seconds,
        },
        "requests": {
            "total_completed": total_requests,
            "login_completed": login_request_count,
            "upload_completed": upload_request_count,
            "successful_logins": len(tokens),
            "successful_uploads": upload_success_count["value"],
        },
        "throughput": {
            "overall_requests_per_second": round(
                total_requests / total_wall, 2
            )
            if total_wall
            else None,
            "upload_requests_per_second": round(
                upload_request_count / upload_wall, 2
            )
            if upload_wall
            else None,
        },
        "latency": {
            "all": latency_summary(all_latencies),
            "login": latency_summary(login_latencies),
            "upload": latency_summary(upload_latencies),
        },
        "errors": {
            "count": len(errors),
            "samples": errors[:10],
        },
        "database_cpu": {
            "overall": monitor.phase_stats(
                (
                    login_start
                    if login_start is not None
                    else monitor._baseline
                ),
                end if end is not None else monitor._baseline,
            ),
            "login_phase": monitor.phase_stats(login_start, login_end)
            if login_start and login_end
            else None,
            "upload_phase": monitor.phase_stats(upload_start, end)
            if upload_start and end
            else None,
            "host_cpus": os.cpu_count(),
        },
    }

    if args.json_output:
        output = Path(args.json_output)
        output.parent.mkdir(parents=True, exist_ok=True)
        output.write_text(json.dumps(report, indent=2), encoding="utf-8")

    print(json.dumps(report, indent=2))


if __name__ == "__main__":
    main()
