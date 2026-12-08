import uuid
from datetime import timedelta

from django.test import TestCase
from django.urls import reverse
from django.utils import timezone
from rest_framework.test import APIClient

from academics.models import Course, Enrollment
from accounts.models import User
from exams.models import (
    Answer,
    Exam,
    ExamQuestion,
    ExamSession,
    Option,
    Question,
    Venue,
)
from exams.services.marking import mark_session
from exams.services.publishing import publish_exam


class ResultsApiTests(TestCase):
    def setUp(self):
        self.lecturer = User.objects.create_user(
            username="lecturer", password="x", role=User.Role.LECTURER
        )
        self.student = User.objects.create_user(
            username="student_S001",
            student_id="S001",
            password="x",
            role=User.Role.STUDENT,
        )
        self.other_student = User.objects.create_user(
            username="student_S002",
            student_id="S002",
            password="x",
            role=User.Role.STUDENT,
        )
        self.course = Course.objects.create(
            code="CS101", title="Intro", lecturer=self.lecturer
        )
        Enrollment.objects.create(student=self.student, course=self.course)
        Enrollment.objects.create(student=self.other_student, course=self.course)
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
        self.question = Question.objects.create(
            course=self.course,
            created_by=self.lecturer,
            qtype=Question.Type.MCQ,
            text="2 + 2 = ?",
        )
        self.correct = Option.objects.create(
            question=self.question, text="4", is_correct=True
        )
        self.wrong = Option.objects.create(
            question=self.question, text="5", is_correct=False
        )
        ExamQuestion.objects.create(
            exam=self.exam, question=self.question, position=1, marks="2.00"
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
            question=self.question,
            selection=[self.correct.pk],
            revision=1,
        )
        self.result = mark_session(self.session)
        self.client = APIClient()
        self.client.force_authenticate(self.student)
        self.url = reverse("result-list")

    def test_unreleased_results_are_hidden(self):
        response = self.client.get(self.url)

        self.assertEqual(response.status_code, 200)
        self.assertEqual(response.json(), [])

    def test_released_results_are_returned_without_answers(self):
        self.result.released = True
        self.result.released_at = timezone.now()
        self.result.save(update_fields=["released", "released_at"])

        response = self.client.get(self.url)

        self.assertEqual(response.status_code, 200)
        body = response.json()
        self.assertEqual(len(body), 1)
        result = body[0]
        self.assertEqual(result["exam"], {"id": self.exam.pk, "title": "Mid-term"})
        self.assertEqual(
            result["course"], {"code": "CS101", "title": "Intro"}
        )
        self.assertEqual(result["score"], "2.00")
        self.assertEqual(result["total"], "2.00")
        self.assertIn("released_at", result)
        self.assertNotIn("answers", result)
        self.assertNotIn("is_correct", response.content.decode())

    def test_another_students_results_are_not_visible(self):
        self.result.released = True
        self.result.released_at = timezone.now()
        self.result.save(update_fields=["released", "released_at"])
        self.client.force_authenticate(self.other_student)

        self.assertEqual(self.client.get(self.url).json(), [])

    def test_lecturer_is_denied(self):
        self.client.force_authenticate(self.lecturer)
        self.assertEqual(self.client.get(self.url).status_code, 403)

    def test_anonymous_is_denied(self):
        self.client.force_authenticate(None)
        self.assertEqual(self.client.get(self.url).status_code, 401)
