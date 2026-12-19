#!/usr/bin/env python3
"""Phase 10.0 acceptance walkthrough against a scratch database.

Walks the full lifecycle over HTTP (Django test client, so the real URL
routing, middleware, serializers and views run):

  admin creates accounts/course/enrolment -> lecturer bank questions ->
  exam + venue -> admin publishes (snapshot) -> invigilator QR page ->
  student login -> exam list -> package download -> GPS/QR start data ->
  full session upload (submitted) -> server marks -> lecturer marks essay ->
  admin releases result -> student sees result.

Also probes: unenrolled package access, unpublished access, upload retry
idempotency, late submission flag, clock-anomaly flag, token refresh,
role isolation, audit log, and correct-answer leakage in every response.

Run against a throwaway database, e.g. from the repository root:

    backend/venv/bin/python backend/scripts/acceptance_walkthrough.py

The script refuses to run against the main development database unless
``DATABASE_NAME`` is set explicitly (it defaults to
``mayesogo_acceptance_db``). Create and migrate that database first:

    createdb -h 127.0.0.1 -U luanar -T template0 -O luanar mayesogo_acceptance_db
    cd backend && DATABASE_NAME=mayesogo_acceptance_db \
        venv/bin/python manage.py migrate
"""

import json
import os
import sys
import uuid
from datetime import timedelta

# Allow running from anywhere: the backend directory holds the Django project.
sys.path.insert(
    0, os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
)

os.environ.setdefault("DJANGO_SETTINGS_MODULE", "config.settings")
os.environ.setdefault("DATABASE_NAME", "mayesogo_acceptance_db")

import django

django.setup()

from django.conf import settings  # noqa: E402

# The Django test runner adds this automatically; a standalone script must too.
settings.ALLOWED_HOSTS = [*settings.ALLOWED_HOSTS, "testserver"]

from django.test import Client  # noqa: E402
from django.utils import timezone  # noqa: E402

from academics.models import Course, Enrollment  # noqa: E402
from accounts.models import AuditLog, User  # noqa: E402
from api.serializers import SessionUploadSerializer  # noqa: E402
from exams.models import (  # noqa: E402
    Answer,
    Exam,
    ExamQuestion,
    ExamSession,
    Option,
    Question,
    Result,
    Venue,
)

CHECKS = []


def check(name, ok, evidence=""):
    CHECKS.append({"name": name, "ok": bool(ok), "evidence": evidence})
    print(f"[{'PASS' if ok else 'FAIL'}] {name}" + (f" - {evidence}" if evidence else ""))


def post_json(client, path, payload, token=None, method="post"):
    extra = {"HTTP_AUTHORIZATION": f"Bearer {token}"} if token else {}
    return getattr(client, method)(
        path, data=json.dumps(payload), content_type="application/json", **extra
    )


def main():
    now = timezone.now()
    password = "acceptance-pass-123"

    # --- 1. Admin creates accounts, course and enrolments -----------------
    admin = User.objects.create_user(
        username="acc_admin", password=password, role=User.Role.ADMIN,
        is_staff=True, is_superuser=True,
    )
    lecturer = User.objects.create_user(
        username="acc_lecturer", password=password, role=User.Role.LECTURER,
        is_staff=True,
    )
    from django.contrib.auth.models import Permission
    lecturer.user_permissions.set(
        Permission.objects.filter(content_type__app_label="exams")
    )
    student = User.objects.create_user(
        username="acc_student", student_id="ACC001", password=password,
        role=User.Role.STUDENT,
    )
    student2 = User.objects.create_user(
        username="acc_student2", student_id="ACC002", password=password,
        role=User.Role.STUDENT,
    )
    outsider = User.objects.create_user(
        username="acc_outsider", student_id="ACC999", password=password,
        role=User.Role.STUDENT,
    )
    course = Course.objects.create(
        code="ACC101", title="Acceptance Course", lecturer=lecturer
    )
    Enrollment.objects.create(student=student, course=course)
    Enrollment.objects.create(student=student2, course=course)

    admin_client = Client()
    check("admin login via admin UI", admin_client.login(
        username="acc_admin", password=password))
    for path in (
        "/admin/", "/admin/accounts/user/", "/admin/academics/course/",
        "/admin/academics/enrollment/",
    ):
        response = admin_client.get(path)
        check(f"admin page {path} renders", response.status_code == 200,
              f"HTTP {response.status_code}")

    # --- 2. Lecturer creates questions, exam, venue ------------------------
    venue = Venue.objects.create(
        name="Acceptance Hall", latitude=-15.3833, longitude=35.3333,
        radius_m=150, is_active=True,
    )
    mcq = Question.objects.create(
        course=course, created_by=lecturer, text="2 + 2 = ?",
        qtype=Question.Type.MCQ, marks=2, topic="math", difficulty=1,
    )
    mcq_correct = Option.objects.create(question=mcq, text="4", position=0, is_correct=True)
    Option.objects.create(question=mcq, text="5", position=1, is_correct=False)
    tf = Question.objects.create(
        course=course, created_by=lecturer, text="Django is a web framework.",
        qtype=Question.Type.TRUE_FALSE, marks=1, topic="code", difficulty=1,
    )
    Option.objects.create(question=tf, text="True", position=0, is_correct=True)
    tf_wrong = Option.objects.create(question=tf, text="False", position=1, is_correct=False)
    essay = Question.objects.create(
        course=course, created_by=lecturer, text="Explain offline-first design.",
        qtype=Question.Type.SHORT, marks=5, topic="design", difficulty=3,
    )
    exam = Exam.objects.create(
        course=course, title="Acceptance Exam", start_at=now - timedelta(minutes=30),
        end_at=now + timedelta(hours=2), duration_minutes=60, grace_minutes=10,
        venue=venue, location_mode=Exam.LocationMode.GEOFENCE_QR, randomize=False,
    )
    for position, question in enumerate((mcq, tf, essay), start=1):
        ExamQuestion.objects.create(
            exam=exam, question=question, position=position, marks=question.marks
        )
    draft_exam = Exam.objects.create(
        course=course, title="Draft Exam", start_at=now, end_at=now + timedelta(hours=1),
        duration_minutes=60, venue=venue, location_mode=Exam.LocationMode.GEOFENCE_QR,
    )

    # --- 3. Admin publishes via the admin action --------------------------
    response = admin_client.post(
        "/admin/exams/exam/",
        {"action": "publish_selected", "_selected_action": [exam.pk], "index": "0"},
        follow=True,
    )
    exam.refresh_from_db()
    check("admin publish action publishes exam",
          exam.status == Exam.Status.PUBLISHED and exam.package_sha256,
          f"status={exam.status} v{exam.package_version} sha={exam.package_sha256[:12]}...")
    check("publish wrote audit log",
          AuditLog.objects.filter(action="exam.publish", target_id=str(exam.pk)).exists())

    # --- 4. Invigilator QR page -------------------------------------------
    response = admin_client.get(f"/invigilator/exams/{exam.pk}/qr/")
    html = response.content.decode("utf-8", "replace")
    check("QR page renders with PNG data URI",
          response.status_code == 200 and "data:image/png;base64," in html,
          f"HTTP {response.status_code}")
    check("QR page is noindex/no-store", response.get("X-Robots-Tag") == "noindex, nofollow"
          and "no-cache" in response.get("Cache-Control", ""))
    check("QR view is audited",
          AuditLog.objects.filter(action="invigilator.qr.view", target_id=str(exam.pk)).exists())
    from exams.services.invigilation import build_qr_payload
    payload = json.loads(build_qr_payload(exam))
    check("QR payload carries exam/package/key",
          payload["exam_id"] == exam.pk
          and payload["package_version"] == exam.package_version
          and payload["key_b64"], f"v={payload['v']}")

    # --- 5. Student platform flow ------------------------------------------
    student_api = Client()
    login = post_json(student_api, "/api/auth/login",
                      {"student_id": "ACC001", "password": password})
    body = login.json()
    token = body.get("access")
    check("student login", login.status_code == 200 and token,
          f"HTTP {login.status_code} must_change_password={body.get('user', {}).get('must_change_password')}")
    refresh = body.get("refresh")
    refreshed = post_json(student_api, "/api/auth/refresh", {"refresh": refresh})
    check("access token refresh endpoint", refreshed.status_code == 200
          and refreshed.json().get("access"), f"HTTP {refreshed.status_code}")

    exams = student_api.get("/api/exams/", HTTP_AUTHORIZATION=f"Bearer {token}")
    exam_rows = exams.json()
    check("student sees exactly the published enrolled exam",
          exams.status_code == 200 and [row["id"] for row in exam_rows] == [exam.pk],
          f"ids={[row['id'] for row in exam_rows]}")

    package_responses = []
    package = student_api.get(f"/api/exams/{exam.pk}/package/",
                              HTTP_AUTHORIZATION=f"Bearer {token}")
    package_responses.append(package)
    check("student downloads package", package.status_code == 200
          and package["Content-Type"] == "application/octet-stream"
          and package["X-Package-Version"] == str(exam.package_version)
          and package["X-Package-SHA256"] == exam.package_sha256,
          f"{len(package.content)} bytes")
    check("package is encrypted (no plaintext question text)",
          b"2 + 2 = ?" not in package.content
          and b"Explain offline-first" not in package.content)

    outsider_api = Client()
    outsider_login = post_json(outsider_api, "/api/auth/login",
                               {"student_id": "ACC999", "password": password})
    outsider_token = outsider_login.json().get("access")
    outsider_package = outsider_api.get(
        f"/api/exams/{exam.pk}/package/", HTTP_AUTHORIZATION=f"Bearer {outsider_token}")
    package_responses.append(outsider_package)
    check("unenrolled student gets 404 for package", outsider_package.status_code == 404,
          f"HTTP {outsider_package.status_code}")
    draft_package = student_api.get(
        f"/api/exams/{draft_exam.pk}/package/", HTTP_AUTHORIZATION=f"Bearer {token}")
    package_responses.append(draft_package)
    check("unpublished exam package is 404", draft_package.status_code == 404,
          f"HTTP {draft_package.status_code}")

    # --- 6. Full session upload (GPS/QR start data, offline answers) ------
    session_id = uuid.uuid4()
    started_at = now - timedelta(minutes=10)
    submitted_at = now

    def upload_payload(submitted):
        return {
            "exam_id": exam.pk,
            "device_id": "acceptance-device",
            "app_version": "acceptance",
            "package_version": exam.package_version,
            "seed": 7,
            "started_at": started_at.isoformat(),
            "submitted_at": submitted.isoformat(),
            "status": "SUBMITTED",
            "start_location": {"lat": -15.3833, "lng": 35.3333,
                               "accuracy_m": 5.0, "is_mock": False},
            "answers": [
                {"question_id": mcq.pk, "selection": [mcq_correct.pk],
                 "answered_at": started_at.isoformat(), "revision": 1},
                {"question_id": tf.pk, "selection": [tf_wrong.pk],
                 "answered_at": started_at.isoformat(), "revision": 1},
                {"question_id": essay.pk, "selection": [], "text": "Queues plus local DB.",
                 "answered_at": started_at.isoformat(), "revision": 1},
            ],
            "events": [
                {"seq": 1, "type": "LOCATION_CHECK", "at": started_at.isoformat(),
                 "lat": -15.3833, "lng": 35.3333, "accuracy_m": 5.0,
                 "is_mock": False, "inside_area": True},
                {"seq": 2, "type": "QR_SCANNED", "at": started_at.isoformat()},
                {"seq": 3, "type": "APP_BACKGROUND", "at": started_at.isoformat()},
                {"seq": 4, "type": "APP_FOREGROUND", "at": submitted_at.isoformat()},
            ],
        }

    serialized = SessionUploadSerializer(data=upload_payload(submitted_at))
    check("upload payload matches API serializer contract", serialized.is_valid(),
          str(serialized.errors) if not serialized.is_valid() else "")
    upload = post_json(student_api, f"/api/sessions/{session_id}/",
                       upload_payload(submitted_at), token=token, method="put")
    upload_body = upload.json()
    check("session upload accepted as SUBMITTED",
          upload.status_code == 200 and upload_body["status"] == "RECEIVED"
          and upload_body["session_status"] == "SUBMITTED"
          and upload_body["answers_total"] == 3 and upload_body["events_total"] == 4,
          f"HTTP {upload.status_code} late={upload_body.get('late')}")
    check("on-time submission is not flagged late", upload_body.get("late") is False)

    retry = post_json(student_api, f"/api/sessions/{session_id}/",
                      upload_payload(submitted_at), token=token, method="put")
    check("idempotent retry creates no duplicates",
          retry.status_code == 200
          and Answer.objects.filter(session_id=session_id).count() == 3
          and Answer.objects.get(session_id=session_id, question_id=mcq.pk).revision == 1,
          f"answers={Answer.objects.filter(session_id=session_id).count()}")

    session = ExamSession.objects.get(pk=session_id)
    result = Result.objects.get(session=session)
    check("server marked objective answers",
          result.score == 2 and result.total == 8 and result.needs_manual_marking,
          f"score={result.score}/{result.total} needs_manual={result.needs_manual_marking}")

    # --- 7. Late sync and clock anomaly (second student) ------------------
    session2 = uuid.uuid4()
    payload2 = upload_payload(submitted_at)
    payload2["submitted_at"] = (started_at + timedelta(minutes=75)).isoformat()
    payload2["events"][1]["type"] = "CLOCK_ANOMALY"
    student2_api = Client()
    token2 = post_json(student2_api, "/api/auth/login",
                       {"student_id": "ACC002", "password": password}).json()["access"]
    upload2 = post_json(student2_api, f"/api/sessions/{session2}/", payload2,
                        token=token2, method="put")
    check("late sync accepted and flagged late only by submitted_at",
          upload2.status_code == 200 and upload2.json()["late"] is True,
          f"late={upload2.json().get('late')}")
    check("CLOCK_ANOMALY event sets time_anomaly",
          ExamSession.objects.get(pk=session2).time_anomaly is True)

    # --- 8. Lecturer marks the essay via the admin grade view -------------
    essay_answer = Answer.objects.get(session_id=session_id, question_id=essay.pk)
    lecturer_client = Client()
    lecturer_client.login(username="acc_lecturer", password=password)
    grade_url = f"/admin/exams/examsession/{session.pk}/grade/"
    page = lecturer_client.get(grade_url)
    check("grade view renders essay rows", page.status_code == 200
          and f"marks_{essay_answer.pk}" in page.content.decode("utf-8", "replace"))
    posted = lecturer_client.post(grade_url, {f"marks_{essay_answer.pk}": "4"}, follow=True)
    result.refresh_from_db()
    check("lecturer marking updates result",
          posted.status_code == 200 and result.score == 6 and not result.needs_manual_marking,
          f"score={result.score}/{result.total} needs_manual={result.needs_manual_marking}")

    # --- 9. Admin releases results ---------------------------------------
    release = admin_client.post(
        "/admin/exams/result/",
        {"action": "release_results", "_selected_action": [result.pk], "index": "0"},
        follow=True,
    )
    result.refresh_from_db()
    check("admin releases result", release.status_code == 200 and result.released
          and result.released_at is not None)
    check("release is audited",
          AuditLog.objects.filter(action="results.release", target_id=str(result.pk)).exists())

    # --- 10. Student sees the released result ------------------------------
    results = student_api.get("/api/results/", HTTP_AUTHORIZATION=f"Bearer {token}")
    rows = results.json()
    check("student sees released result only",
          results.status_code == 200 and len(rows) == 1 and rows[0]["score"] == "6.00"
          and rows[0]["total"] == "8.00",
          json.dumps(rows)[:160])

    # --- 11. Role isolation -------------------------------------------------
    student_admin = student_api.get("/admin/")
    check("student cannot reach admin", student_admin.status_code in (302, 403),
          f"HTTP {student_admin.status_code}")
    student_grade = student_api.get(grade_url)
    check("student cannot reach grade view", student_grade.status_code in (302, 403),
          f"HTTP {student_grade.status_code}")

    # --- 12. Correct answers never in any response ------------------------
    correct_option_ids = set(
        Option.objects.filter(is_correct=True).values_list("id", flat=True)
    )
    leaked = []
    bodies = [package.content.decode("latin-1") for package in package_responses]
    bodies += [json.dumps(exam_rows), json.dumps(rows), json.dumps(upload_body),
               json.dumps(upload2.json()), json.dumps(body)]
    for text in bodies:
        if "is_correct" in text:
            leaked.append("is_correct")
        for option_id in correct_option_ids:
            if f'"{option_id}"' in text or f":{option_id}," in text:
                leaked.append(f"option {option_id}")
    # Correct option IDs also must not appear in the encrypted package bytes
    # as plaintext integers - checked structurally by exams/tests/test_packaging.
    check("no correct-answer leakage in API responses", not leaked,
          ",".join(sorted(set(leaked))))

    failures = [item for item in CHECKS if not item["ok"]]
    print()
    print(f"WALKTHROUGH SUMMARY: {len(CHECKS) - len(failures)}/{len(CHECKS)} checks passed")
    return 0 if not failures else 1


if __name__ == "__main__":
    sys.exit(main())
