import uuid
from datetime import timedelta

from django.core.exceptions import ValidationError
from django.test import TestCase
from django.utils import timezone

from academics.models import Course
from accounts.models import AuditLog, User
from exams.models import Exam, ExamSession
from exams.services.overrides import extend_session_time, reopen_session


class SessionOverrideServiceTests(TestCase):
    def setUp(self):
        self.admin = User.objects.create_superuser(
            username="admin", password="x", email="admin@example.com"
        )
        self.lecturer = User.objects.create_user(
            username="lecturer", password="x", role=User.Role.LECTURER
        )
        self.student = User.objects.create_user(
            username="student_S001",
            student_id="S001",
            password="x",
            role=User.Role.STUDENT,
        )
        self.course = Course.objects.create(
            code="CS101", title="Intro", lecturer=self.lecturer
        )
        now = timezone.now()
        self.exam = Exam.objects.create(
            course=self.course,
            title="Mid-term",
            start_at=now - timedelta(hours=1),
            end_at=now + timedelta(hours=1),
            duration_minutes=60,
        )
        self.session = ExamSession.objects.create(
            id=uuid.uuid4(),
            exam=self.exam,
            student=self.student,
            device_id="device-1",
            started_at=now - timedelta(minutes=30),
            submitted_at=now - timedelta(minutes=5),
            status=ExamSession.Status.SUBMITTED,
            extra_minutes=5,
        )

    def test_reopen_sets_in_progress_adds_minutes_and_logs_reason(self):
        reopened = reopen_session(
            self.session,
            actor=self.admin,
            reason="  network outage  ",
            extra_minutes=10,
        )

        self.session.refresh_from_db()
        self.assertEqual(reopened.status, ExamSession.Status.IN_PROGRESS)
        self.assertEqual(self.session.status, ExamSession.Status.IN_PROGRESS)
        self.assertEqual(self.session.extra_minutes, 15)

        entry = AuditLog.objects.get(action="session.reopen")
        self.assertEqual(entry.actor, self.admin)
        self.assertEqual(entry.target_type, "exam_session")
        self.assertEqual(entry.target_id, str(self.session.pk))
        self.assertEqual(entry.detail["reason"], "network outage")
        self.assertEqual(entry.detail["previous_status"], ExamSession.Status.SUBMITTED)
        self.assertEqual(entry.detail["previous_extra_minutes"], 5)
        self.assertEqual(entry.detail["added_minutes"], 10)
        self.assertEqual(entry.detail["extra_minutes"], 15)
        self.assertEqual(entry.detail["exam_id"], self.exam.pk)
        self.assertEqual(entry.detail["student_id"], "S001")

    def test_reopen_rejects_session_already_in_progress(self):
        self.session.status = ExamSession.Status.IN_PROGRESS
        self.session.save(update_fields=["status"])

        with self.assertRaises(ValidationError):
            reopen_session(
                self.session, actor=self.admin, reason="retry", extra_minutes=5
            )

        self.session.refresh_from_db()
        self.assertEqual(self.session.status, ExamSession.Status.IN_PROGRESS)
        self.assertEqual(self.session.extra_minutes, 5)
        self.assertFalse(AuditLog.objects.filter(action="session.reopen").exists())

    def test_reopen_requires_a_reason(self):
        with self.assertRaises(ValidationError):
            reopen_session(
                self.session, actor=self.admin, reason="   ", extra_minutes=5
            )

        self.session.refresh_from_db()
        self.assertEqual(self.session.status, ExamSession.Status.SUBMITTED)
        self.assertEqual(self.session.extra_minutes, 5)
        self.assertFalse(AuditLog.objects.filter(action="session.reopen").exists())

    def test_extend_time_adds_minutes_without_changing_status(self):
        extended = extend_session_time(
            self.session,
            actor=self.admin,
            reason="approved extra time",
            extra_minutes=10,
        )

        self.session.refresh_from_db()
        self.assertEqual(extended.status, ExamSession.Status.SUBMITTED)
        self.assertEqual(self.session.status, ExamSession.Status.SUBMITTED)
        self.assertEqual(self.session.extra_minutes, 15)

        entry = AuditLog.objects.get(action="session.extend_time")
        self.assertEqual(entry.actor, self.admin)
        self.assertEqual(entry.target_type, "exam_session")
        self.assertEqual(entry.target_id, str(self.session.pk))
        self.assertEqual(entry.detail["reason"], "approved extra time")
        self.assertEqual(entry.detail["previous_extra_minutes"], 5)
        self.assertEqual(entry.detail["added_minutes"], 10)
        self.assertEqual(entry.detail["extra_minutes"], 15)

    def test_extend_time_validates_extra_minutes(self):
        for value in (0, -1, True, "5"):
            with self.subTest(value=value), self.assertRaises(ValidationError):
                extend_session_time(
                    self.session,
                    actor=self.admin,
                    reason="extra",
                    extra_minutes=value,
                )

        self.session.refresh_from_db()
        self.assertEqual(self.session.extra_minutes, 5)
        self.assertFalse(
            AuditLog.objects.filter(action="session.extend_time").exists()
        )

    def test_extend_time_requires_a_reason(self):
        with self.assertRaises(ValidationError):
            extend_session_time(
                self.session, actor=self.admin, reason="", extra_minutes=5
            )

        self.session.refresh_from_db()
        self.assertEqual(self.session.extra_minutes, 5)
        self.assertFalse(
            AuditLog.objects.filter(action="session.extend_time").exists()
        )
