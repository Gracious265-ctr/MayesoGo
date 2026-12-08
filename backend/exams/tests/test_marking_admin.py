import uuid
from datetime import timedelta
from decimal import Decimal

from django.test import TestCase
from django.urls import reverse
from django.utils import timezone

from academics.models import Course
from accounts.models import AuditLog, User
from exams.models import (
    Answer,
    Exam,
    ExamQuestion,
    ExamSession,
    Option,
    Question,
    Result,
    Venue,
)
from exams.services.marking import mark_session
from exams.services.publishing import publish_exam


class MarkingAdminTests(TestCase):
    def setUp(self):
        self.admin = User.objects.create_superuser(
            username="admin", password="x", email="admin@example.com"
        )
        self.lecturer = User.objects.create_user(
            username="lecturer", role=User.Role.LECTURER
        )
        self.student = User.objects.create_user(
            username="student_S001",
            student_id="S001",
            role=User.Role.STUDENT,
        )
        self.course = Course.objects.create(
            code="CS101", title="Intro", lecturer=self.lecturer
        )
        self.venue = Venue.objects.create(
            name="Main Hall", latitude=-15.3833, longitude=35.3333
        )
        now = timezone.now()
        self.exam = Exam.objects.create(
            course=self.course,
            title="Mid-term",
            start_at=now - timedelta(hours=1),
            end_at=now + timedelta(hours=1),
            duration_minutes=30,
            grace_minutes=5,
            venue=self.venue,
        )
        self.mcq = Question.objects.create(
            course=self.course,
            created_by=self.lecturer,
            qtype=Question.Type.MCQ,
            text="2 + 2 = ?",
        )
        self.correct = Option.objects.create(
            question=self.mcq, text="4", is_correct=True
        )
        self.wrong = Option.objects.create(
            question=self.mcq, text="5", is_correct=False
        )
        self.short = Question.objects.create(
            course=self.course,
            created_by=self.lecturer,
            qtype=Question.Type.SHORT,
            text="Explain mitosis.",
        )
        ExamQuestion.objects.create(
            exam=self.exam, question=self.mcq, position=1, marks="2.00"
        )
        ExamQuestion.objects.create(
            exam=self.exam, question=self.short, position=2, marks="4.00"
        )
        publish_exam(self.exam, actor=self.lecturer)
        self.exam.refresh_from_db()

        self.session = ExamSession.objects.create(
            id=uuid.uuid4(),
            exam=self.exam,
            student=self.student,
            device_id="device-1",
            package_version=self.exam.package_version,
            started_at=now,
            submitted_at=now,
            status=ExamSession.Status.SUBMITTED,
        )
        Answer.objects.create(
            session=self.session,
            question=self.mcq,
            selection=[self.wrong.pk],
            revision=1,
        )
        self.short_answer = Answer.objects.create(
            session=self.session,
            question=self.short,
            text="Cells divide.",
            revision=1,
        )
        self.result = mark_session(self.session)
        self.client.force_login(self.admin)

    def grade_url(self):
        return reverse(
            "admin:exams_examsession_grade", args=[self.session.pk]
        )

    def test_session_page_links_to_the_marking_screen(self):
        response = self.client.get(
            reverse(
                "admin:exams_examsession_change", args=[self.session.pk]
            )
        )

        self.assertContains(response, "Enter written marks")
        self.assertContains(response, self.grade_url())

    def test_marking_screen_lists_written_answers(self):
        response = self.client.get(self.grade_url())

        self.assertEqual(response.status_code, 200)
        self.assertContains(response, "Explain mitosis.")
        self.assertContains(response, f"marks_{self.short_answer.pk}")

    def test_posting_marks_recalculates_and_records_the_grader(self):
        response = self.client.post(
            self.grade_url(),
            {f"marks_{self.short_answer.pk}": "3.00"},
            follow=True,
        )

        self.assertEqual(response.status_code, 200)
        self.short_answer.refresh_from_db()
        self.assertEqual(self.short_answer.marks_awarded, Decimal("3.00"))
        result = Result.objects.get(session=self.session)
        self.assertEqual(result.score, Decimal("3.00"))
        self.assertEqual(result.total, Decimal("6.00"))
        self.assertFalse(result.needs_manual_marking)
        self.assertEqual(result.graded_by, self.admin)
        self.assertIsNotNone(result.graded_at)
        self.assertContains(response, "Saved. Score 3.00 / 6.00.")

    def test_blank_mark_keeps_the_result_flagged(self):
        self.client.post(self.grade_url(), {f"marks_{self.short_answer.pk}": ""})

        result = Result.objects.get(session=self.session)
        self.assertTrue(result.needs_manual_marking)
        self.short_answer.refresh_from_db()
        self.assertIsNone(self.short_answer.marks_awarded)

    def test_in_progress_session_cannot_be_graded(self):
        self.session.status = ExamSession.Status.IN_PROGRESS
        self.session.save(update_fields=["status"])

        response = self.client.post(
            self.grade_url(), {f"marks_{self.short_answer.pk}": "3.00"},
            follow=True,
        )

        self.assertContains(response, "Only a submitted session can be marked.")
        self.short_answer.refresh_from_db()
        self.assertIsNone(self.short_answer.marks_awarded)

    def test_release_action_releases_ready_results_and_audits(self):
        self.short_answer.marks_awarded = Decimal("3.00")
        self.short_answer.save(update_fields=["marks_awarded"])
        self.result = mark_session(
            self.session, graded_by=self.admin, graded_at=timezone.now()
        )
        self.assertFalse(self.result.needs_manual_marking)

        response = self.client.post(
            reverse("admin:exams_result_changelist"),
            {
                "action": "release_results",
                "_selected_action": [str(self.result.pk)],
            },
            follow=True,
        )

        self.result.refresh_from_db()
        self.assertTrue(self.result.released)
        self.assertIsNotNone(self.result.released_at)
        self.assertContains(response, "1 result(s) released")
        entry = AuditLog.objects.get(action="results.release")
        self.assertEqual(entry.actor, self.admin)
        self.assertEqual(entry.target_id, str(self.result.pk))

    def test_release_action_skips_results_needing_manual_marking(self):
        response = self.client.post(
            reverse("admin:exams_result_changelist"),
            {
                "action": "release_results",
                "_selected_action": [str(self.result.pk)],
            },
            follow=True,
        )

        self.result.refresh_from_db()
        self.assertFalse(self.result.released)
        self.assertContains(response, "still need manual marking")
        self.assertFalse(AuditLog.objects.filter(action="results.release").exists())
