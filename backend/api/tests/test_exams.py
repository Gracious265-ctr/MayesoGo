import gzip
import hashlib
import json
from datetime import timedelta

from django.test import TestCase
from django.urls import reverse
from django.utils import timezone
from rest_framework_simplejwt.tokens import RefreshToken

from academics.models import Course, Enrollment
from accounts.models import User
from exams.models import Exam, ExamQuestion, Option, Question, Venue
from exams.services.crypto import decrypt_package, derive_exam_key
from exams.services.publishing import publish_exam


class ExamApiTests(TestCase):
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
        self.outsider = User.objects.create_user(
            username="student_S002",
            student_id="S002",
            password="x",
            role=User.Role.STUDENT,
        )
        self.course = Course.objects.create(
            code="CS101", title="Intro", lecturer=self.lecturer
        )
        Enrollment.objects.create(student=self.student, course=self.course)
        self.venue = Venue.objects.create(
            name="Main Hall", latitude=-15.3833, longitude=35.3333, radius_m=120
        )
        now = timezone.now()
        self.exam = Exam.objects.create(
            course=self.course,
            title="Mid-term",
            start_at=now + timedelta(days=1),
            end_at=now + timedelta(days=1, hours=2),
            duration_minutes=60,
            venue=self.venue,
            instructions="Read carefully.",
        )
        self.question = Question.objects.create(
            course=self.course,
            created_by=self.lecturer,
            qtype=Question.Type.MCQ,
            text="2 + 2 = ?",
        )
        Option.objects.create(
            question=self.question, text="4", is_correct=True, position=0
        )
        Option.objects.create(
            question=self.question, text="5", is_correct=False, position=1
        )
        ExamQuestion.objects.create(
            exam=self.exam, question=self.question, position=1, marks="2.00"
        )
        self.snapshot = publish_exam(self.exam, actor=self.lecturer)
        self.exam.refresh_from_db()
        self.authenticate(self.student)

    def authenticate(self, user):
        token = RefreshToken.for_user(user).access_token
        self.client.defaults["HTTP_AUTHORIZATION"] = f"Bearer {token}"

    def list_url(self):
        return reverse("exam-list")

    def package_url(self, exam=None):
        return reverse("exam-package", args=[(exam or self.exam).pk])

    def test_list_requires_a_student(self):
        self.authenticate(self.lecturer)
        self.assertEqual(self.client.get(self.list_url()).status_code, 403)

        self.client.defaults.pop("HTTP_AUTHORIZATION", None)
        self.assertEqual(self.client.get(self.list_url()).status_code, 401)

    def test_enrolled_student_sees_the_published_exam(self):
        response = self.client.get(self.list_url())

        self.assertEqual(response.status_code, 200)
        body = response.json()
        self.assertEqual(len(body), 1)
        exam = body[0]
        self.assertEqual(exam["id"], self.exam.pk)
        self.assertEqual(exam["title"], "Mid-term")
        self.assertEqual(exam["course"], {"code": "CS101", "title": "Intro"})
        self.assertEqual(exam["duration_minutes"], 60)
        self.assertEqual(exam["package_version"], 1)
        self.assertEqual(exam["instructions"], "Read carefully.")
        self.assertEqual(
            exam["location"],
            {
                "mode": "GEOFENCE_QR",
                "centre": {"lat": -15.3833, "lng": 35.3333},
                "radius_m": 120,
                "wifi_name": "",
            },
        )
        self.assertNotIn("questions", exam)
        self.assertNotIn("is_correct", response.content.decode())

    def test_unpublished_exam_is_hidden(self):
        self.exam.status = Exam.Status.DRAFT
        self.exam.save(update_fields=["status"])

        self.assertEqual(self.client.get(self.list_url()).json(), [])
        self.assertEqual(
            self.client.get(self.package_url()).status_code, 404
        )

    def test_non_enrolled_student_gets_no_exam(self):
        self.authenticate(self.outsider)

        self.assertEqual(self.client.get(self.list_url()).json(), [])
        self.assertEqual(
            self.client.get(self.package_url()).status_code, 404
        )

    def test_lecturer_cannot_download_a_package(self):
        self.authenticate(self.lecturer)
        self.assertEqual(
            self.client.get(self.package_url()).status_code, 403
        )

    def test_package_headers_match_the_body(self):
        response = self.client.get(self.package_url())

        self.assertEqual(response.status_code, 200)
        self.assertEqual(
            response["Content-Type"], "application/octet-stream"
        )
        self.assertEqual(response["X-Package-Version"], "1")
        self.assertEqual(
            response["X-Package-SHA256"],
            hashlib.sha256(response.content).hexdigest(),
        )
        self.assertEqual(response["X-Package-SHA256"], self.exam.package_sha256)

    def test_package_decrypts_and_never_contains_is_correct(self):
        response = self.client.get(self.package_url())
        plaintext = gzip.decompress(
            decrypt_package(response.content, derive_exam_key(self.exam))
        )
        payload = json.loads(plaintext)

        self.assertEqual(payload["exam_id"], self.exam.pk)
        self.assertEqual(payload["questions"][0]["text"], "2 + 2 = ?")
        self.assertEqual(payload["questions"][0]["marks"], "2.00")
        self.assertEqual(
            [option["text"] for option in payload["questions"][0]["options"]],
            ["4", "5"],
        )
        self.assertNotIn("is_correct", plaintext.decode())
        self.assertNotIn("key_salt", plaintext.decode())
