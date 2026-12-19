import uuid
from datetime import timedelta

from django.contrib.auth.models import Permission
from django.test import TestCase
from django.urls import reverse
from django.utils import timezone

from academics.models import Course
from accounts.models import AuditLog, User
from exams.models import Exam, ExamSession


class AuditedSessionAdminTests(TestCase):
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
            extra_minutes=0,
        )
        self.client.force_login(self.admin)

    def run_action(self, action):
        return self.client.post(
            reverse("admin:exams_examsession_changelist"),
            {
                "action": action,
                "_selected_action": [str(self.session.pk)],
            },
        )

    def audited_url(self, operation):
        return (
            reverse("admin:exams_examsession_audited_action", args=[operation])
            + f"?ids={self.session.pk}"
        )

    def test_reopen_action_goes_to_reason_form_then_updates_session(self):
        response = self.run_action("reopen_selected")

        self.assertRedirects(
            response,
            self.audited_url("reopen"),
            fetch_redirect_response=False,
        )
        self.session.refresh_from_db()
        self.assertEqual(self.session.status, ExamSession.Status.SUBMITTED)

        response = self.client.get(self.audited_url("reopen"))
        self.assertEqual(response.status_code, 200)
        self.assertContains(response, "Reopen selected sessions (audited)")
        self.assertContains(response, "S001")

        response = self.client.post(
            self.audited_url("reopen"),
            {"reason": "Network outage", "extra_minutes": 15},
            follow=True,
        )

        self.session.refresh_from_db()
        self.assertEqual(self.session.status, ExamSession.Status.IN_PROGRESS)
        self.assertEqual(self.session.extra_minutes, 15)
        self.assertContains(response, "Reopened 1 session(s)")
        entry = AuditLog.objects.get(action="session.reopen")
        self.assertEqual(entry.actor, self.admin)
        self.assertEqual(entry.detail["reason"], "Network outage")

    def test_reopen_form_requires_reason_and_positive_minutes(self):
        response = self.client.post(
            self.audited_url("reopen"),
            {"reason": "Valid reason", "extra_minutes": 0},
        )
        self.assertEqual(response.status_code, 200)
        self.assertEqual(
            set(response.context["form"].errors.keys()), {"extra_minutes"}
        )
        response = self.client.post(
            self.audited_url("reopen"),
            {"reason": "", "extra_minutes": 10},
        )
        self.assertEqual(response.status_code, 200)
        self.assertIn("reason", response.context["form"].errors)

        self.session.refresh_from_db()
        self.assertEqual(self.session.status, ExamSession.Status.SUBMITTED)
        self.assertEqual(self.session.extra_minutes, 0)
        self.assertFalse(AuditLog.objects.filter(action="session.reopen").exists())

    def test_extend_time_action_adds_minutes_without_changing_status(self):
        response = self.run_action("extend_time_selected")
        self.assertRedirects(
            response,
            self.audited_url("extend"),
            fetch_redirect_response=False,
        )

        response = self.client.post(
            self.audited_url("extend"),
            {"reason": "Approved extra time", "extra_minutes": 10},
            follow=True,
        )

        self.session.refresh_from_db()
        self.assertEqual(self.session.status, ExamSession.Status.SUBMITTED)
        self.assertEqual(self.session.extra_minutes, 10)
        self.assertContains(response, "Extended time on 1 session(s)")
        entry = AuditLog.objects.get(action="session.extend_time")
        self.assertEqual(entry.detail["reason"], "Approved extra time")

    def test_reopen_reports_already_in_progress_sessions(self):
        self.session.status = ExamSession.Status.IN_PROGRESS
        self.session.save(update_fields=["status"])

        response = self.client.post(
            self.audited_url("reopen"),
            {"reason": "Retry", "extra_minutes": 5},
            follow=True,
        )

        self.assertContains(response, "already in progress")
        self.session.refresh_from_db()
        self.assertEqual(self.session.extra_minutes, 0)
        self.assertFalse(AuditLog.objects.filter(action="session.reopen").exists())

    def test_scoped_lecturer_cannot_open_another_lecturers_session(self):
        other_lecturer = User.objects.create_user(
            username="other",
            password="x",
            role=User.Role.LECTURER,
            is_staff=True,
        )
        other_course = Course.objects.create(
            code="CS102", title="Other", lecturer=other_lecturer
        )
        now = timezone.now()
        other_exam = Exam.objects.create(
            course=other_course,
            title="Other exam",
            start_at=now,
            end_at=now + timedelta(hours=1),
            duration_minutes=60,
        )
        other_session = ExamSession.objects.create(
            id=uuid.uuid4(),
            exam=other_exam,
            student=self.student,
            device_id="device-2",
            started_at=now,
            status=ExamSession.Status.SUBMITTED,
        )
        self.lecturer.is_staff = True
        self.lecturer.save(update_fields=["is_staff"])
        self.lecturer.user_permissions.add(
            Permission.objects.get(
                content_type__app_label="exams",
                content_type__model="examsession",
                codename="change_examsession",
            )
        )
        self.client.force_login(self.lecturer)
        url = (
            reverse("admin:exams_examsession_audited_action", args=["reopen"])
            + f"?ids={other_session.pk}"
        )
        response = self.client.get(url, follow=True)

        self.assertContains(response, "No matching sessions were found")
        other_session.refresh_from_db()
        self.assertEqual(other_session.status, ExamSession.Status.SUBMITTED)
        self.assertEqual(other_session.extra_minutes, 0)
