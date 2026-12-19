import base64
import json
from datetime import timedelta

from django.core.exceptions import ValidationError
from django.test import TestCase
from django.urls import reverse
from django.utils import timezone

from academics.models import Course
from accounts.models import AuditLog, User
from exams.models import Exam, ExamQuestion, Option, Question, Venue
from exams.services.crypto import derive_exam_key
from exams.services.invigilation import (
    QR_OPENS_BEFORE,
    QR_PAYLOAD_VERSION,
    build_qr_payload,
    qr_status,
)
from exams.services.publishing import publish_exam, unpublish_exam


class InvigilatorQRTests(TestCase):
    def setUp(self):
        self.staff = User.objects.create_user(
            username="staff",
            password="x",
            role=User.Role.LECTURER,
            is_staff=True,
        )
        self.student = User.objects.create_user(
            username="student_S001",
            student_id="S001",
            password="x",
            role=User.Role.STUDENT,
        )
        self.course = Course.objects.create(
            code="CS101", title="Intro", lecturer=self.staff
        )
        self.venue = Venue.objects.create(
            name="Main Hall", latitude=-15.3833, longitude=35.3333
        )
        self.exam = self.make_exam(start_in=timedelta(minutes=10))
        self.question = Question.objects.create(
            course=self.course,
            created_by=self.staff,
            qtype=Question.Type.MCQ,
            text="2 + 2 = ?",
        )
        Option.objects.create(
            question=self.question, text="4", is_correct=True
        )
        ExamQuestion.objects.create(
            exam=self.exam, question=self.question, position=1, marks="2.00"
        )
        publish_exam(self.exam, actor=self.staff)
        self.exam.refresh_from_db()
        self.url = reverse("invigilator-exam-qr", args=[self.exam.pk])

    def make_exam(self, start_in, duration=timedelta(hours=1)):
        start_at = timezone.now() + start_in
        return Exam.objects.create(
            course=self.course,
            title="Mid-term",
            start_at=start_at,
            end_at=start_at + duration,
            duration_minutes=60,
            venue=self.venue,
        )

    def test_anonymous_visitor_is_redirected(self):
        response = self.client.get(self.url)

        self.assertEqual(response.status_code, 302)
        self.assertIn("/admin/login/", response["Location"])
        self.assertFalse(
            AuditLog.objects.filter(action="invigilator.qr.view").exists()
        )

    def test_student_is_denied(self):
        self.client.force_login(self.student)

        response = self.client.get(self.url)

        self.assertEqual(response.status_code, 302)
        self.assertIn("/admin/login/", response["Location"])
        self.assertFalse(
            AuditLog.objects.filter(action="invigilator.qr.view").exists()
        )

    def test_staff_sees_the_qr_inside_the_window(self):
        self.client.force_login(self.staff)

        response = self.client.get(self.url)

        self.assertEqual(response.status_code, 200)
        self.assertEqual(response.context["state"], "open")
        self.assertTrue(
            response.context["qr_data_uri"].startswith("data:image/png;base64,")
        )
        self.assertContains(response, "Exam unlock QR code")
        self.assertIn("no-store", response["Cache-Control"])
        self.assertEqual(response["X-Robots-Tag"], "noindex, nofollow")

    def test_qr_payload_contains_the_derived_key_and_nothing_else(self):
        payload = json.loads(build_qr_payload(self.exam))
        key = base64.b64decode(payload["key_b64"])

        self.assertEqual(payload["v"], QR_PAYLOAD_VERSION)
        self.assertEqual(payload["exam_id"], self.exam.pk)
        self.assertEqual(payload["package_version"], self.exam.package_version)
        self.assertEqual(key, derive_exam_key(self.exam))
        self.assertEqual(
            set(payload), {"v", "exam_id", "package_version", "key_b64"}
        )

    def test_the_key_is_not_present_in_the_page_html(self):
        self.client.force_login(self.staff)
        key_b64 = json.loads(build_qr_payload(self.exam))["key_b64"]

        response = self.client.get(self.url)

        self.assertNotIn(key_b64, response.content.decode())

    def test_early_visit_shows_no_qr(self):
        self.exam.start_at = timezone.now() + timedelta(minutes=30)
        self.exam.end_at = self.exam.start_at + timedelta(hours=1)
        self.exam.save(update_fields=["start_at", "end_at"])
        self.client.force_login(self.staff)

        response = self.client.get(self.url)

        self.assertEqual(response.status_code, 200)
        self.assertEqual(response.context["state"], "early")
        self.assertIsNone(response.context["qr_data_uri"])
        self.assertContains(response, "not available yet")

    def test_closed_visit_shows_no_qr(self):
        self.exam.start_at = timezone.now() - timedelta(hours=2)
        self.exam.end_at = timezone.now() - timedelta(minutes=1)
        self.exam.save(update_fields=["start_at", "end_at"])
        self.client.force_login(self.staff)

        response = self.client.get(self.url)

        self.assertEqual(response.context["state"], "closed")
        self.assertIsNone(response.context["qr_data_uri"])
        self.assertContains(response, "no longer available")

    def test_unpublished_exam_shows_no_qr(self):
        unpublish_exam(self.exam, actor=self.staff, reason="test unpublish")
        self.client.force_login(self.staff)

        response = self.client.get(self.url)

        self.assertEqual(response.context["state"], "unpublished")
        self.assertIsNone(response.context["qr_data_uri"])
        self.assertContains(response, "not published")

    def test_every_visit_writes_an_audit_row_without_the_key(self):
        self.client.force_login(self.staff)
        self.client.get(self.url)
        self.exam.start_at = timezone.now() + timedelta(hours=2)
        self.exam.end_at = self.exam.start_at + timedelta(hours=1)
        self.exam.save(update_fields=["start_at", "end_at"])
        self.client.get(self.url)

        entries = AuditLog.objects.filter(action="invigilator.qr.view")
        self.assertEqual(entries.count(), 2)
        self.assertEqual(
            sorted(entry.detail["state"] for entry in entries),
            ["early", "open"],
        )
        for entry in entries:
            self.assertEqual(entry.actor, self.staff)
            self.assertEqual(entry.target_type, "exam")
            self.assertEqual(entry.target_id, str(self.exam.pk))
            self.assertNotIn("key", json.dumps(entry.detail).lower())

    def test_missing_exam_is_a_404(self):
        self.client.force_login(self.staff)
        response = self.client.get(
            reverse("invigilator-exam-qr", args=[self.exam.pk + 999])
        )
        self.assertEqual(response.status_code, 404)

    def test_build_payload_refuses_a_draft(self):
        unpublish_exam(self.exam, actor=self.staff, reason="test unpublish")
        self.exam.refresh_from_db()
        with self.assertRaises(ValidationError):
            build_qr_payload(self.exam)


class QRWindowTests(TestCase):
    def setUp(self):
        self.lecturer = User.objects.create_user(
            username="lecturer", role=User.Role.LECTURER
        )
        self.course = Course.objects.create(
            code="CS101", title="Intro", lecturer=self.lecturer
        )
        now = timezone.now()
        self.exam = Exam.objects.create(
            course=self.course,
            title="Mid-term",
            start_at=now,
            end_at=now + timedelta(hours=1),
            duration_minutes=60,
        )
        self.exam.status = Exam.Status.PUBLISHED
        self.exam.key_salt = "00" * 32

    def test_window_opens_fifteen_minutes_before_start(self):
        self.assertEqual(QR_OPENS_BEFORE, timedelta(minutes=15))
        start = self.exam.start_at
        self.assertEqual(qr_status(self.exam, now=start - timedelta(minutes=15))[0], "open")
        self.assertEqual(
            qr_status(self.exam, now=start - timedelta(minutes=15, seconds=1))[0],
            "early",
        )

    def test_window_closes_at_end(self):
        end = self.exam.end_at
        self.assertEqual(qr_status(self.exam, now=end)[0], "open")
        self.assertEqual(
            qr_status(self.exam, now=end + timedelta(seconds=1))[0], "closed"
        )

    def test_draft_exam_is_never_open(self):
        self.exam.status = Exam.Status.DRAFT
        self.assertEqual(qr_status(self.exam, now=self.exam.start_at)[0], "unpublished")


class AdminQRButtonTests(TestCase):
    def setUp(self):
        self.admin = User.objects.create_superuser(
            username="admin", password="x", email="admin@example.com"
        )
        self.lecturer = User.objects.create_user(
            username="lecturer", role=User.Role.LECTURER
        )
        self.course = Course.objects.create(
            code="CS101", title="Intro", lecturer=self.lecturer
        )
        now = timezone.now()
        self.exam = Exam.objects.create(
            course=self.course,
            title="Mid-term",
            start_at=now + timedelta(hours=1),
            end_at=now + timedelta(hours=2),
            duration_minutes=60,
        )
        self.client.force_login(self.admin)

    def test_exam_change_page_links_to_the_qr(self):
        response = self.client.get(
            reverse("admin:exams_exam_change", args=[self.exam.pk])
        )

        self.assertContains(response, "Invigilator QR")
        self.assertContains(
            response,
            reverse("invigilator-exam-qr", args=[self.exam.pk]),
        )
