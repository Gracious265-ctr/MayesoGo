import os
from io import StringIO
from unittest import mock

from django.core.management import call_command
from django.core.management.base import CommandError
from django.test import TestCase
from django.urls import reverse

from academics.models import Course, Enrollment
from accounts.models import User
from exams.models import Exam, ExamQuestion, Option, Question, Venue

BASE_ENV = {
    "SEED_VENUE_NAME": "Demo Hall",
    "SEED_VENUE_LAT": "-15.3833",
    "SEED_VENUE_LNG": "35.3333",
    "SEED_VENUE_RADIUS_M": "150",
    "SEED_DEMO_PASSWORD": "demo-pass-123",
}


class SeedDemoTests(TestCase):
    def run_command(self, **overrides):
        output = StringIO()
        with mock.patch.dict(os.environ, {**BASE_ENV, **overrides}):
            call_command("seed_demo", stdout=output)
        return output.getvalue()

    def counts(self):
        return {
            "users": User.objects.count(),
            "lecturers": User.objects.filter(role=User.Role.LECTURER).count(),
            "students": User.objects.filter(role=User.Role.STUDENT).count(),
            "courses": Course.objects.count(),
            "enrollments": Enrollment.objects.count(),
            "questions": Question.objects.count(),
            "options": Option.objects.count(),
            "exams": Exam.objects.count(),
            "exam_questions": ExamQuestion.objects.count(),
            "venues": Venue.objects.count(),
        }

    def test_first_run_creates_the_demo_set(self):
        output = self.run_command()

        self.assertEqual(
            self.counts(),
            {
                "users": 6,
                "lecturers": 1,
                "students": 5,
                "courses": 1,
                "enrollments": 5,
                "questions": 12,
                "options": 44,
                "exams": 1,
                "exam_questions": 12,
                "venues": 1,
            },
        )
        self.assertIn("demo-pass-123", output)
        lecturer = User.objects.get(username="demo_lecturer")
        self.assertTrue(lecturer.check_password("demo-pass-123"))
        self.assertTrue(lecturer.is_staff)
        self.assertEqual(Exam.objects.get().status, Exam.Status.DRAFT)
        self.assertEqual(
            Exam.objects.get().location_mode, Exam.LocationMode.GEOFENCE_QR
        )

    def test_second_run_changes_nothing_and_prints_no_passwords(self):
        self.run_command()
        before = self.counts()

        output = self.run_command()

        self.assertEqual(self.counts(), before)
        self.assertNotIn("demo-pass-123", output)
        self.assertNotIn("Passwords are shown once", output)

    def test_venue_coordinates_come_from_the_environment(self):
        self.run_command()
        self.run_command(SEED_VENUE_LAT="-16.5", SEED_VENUE_LNG="34.25")

        self.assertEqual(Venue.objects.count(), 1)
        venue = Venue.objects.get()
        self.assertAlmostEqual(venue.latitude, -16.5)
        self.assertAlmostEqual(venue.longitude, 34.25)

    def test_missing_venue_coordinates_fail_loudly(self):
        with mock.patch.dict(os.environ, BASE_ENV, clear=False):
            os.environ.pop("SEED_VENUE_LAT", None)
            with self.assertRaises(CommandError):
                call_command("seed_demo", stdout=StringIO())

    def test_demo_lecturer_can_open_admin_lists(self):
        self.run_command()
        self.assertTrue(
            self.client.login(
                username="demo_lecturer", password="demo-pass-123"
            )
        )
        for url_name in (
            "admin:academics_course_changelist",
            "admin:exams_exam_changelist",
            "admin:exams_question_changelist",
        ):
            with self.subTest(url_name=url_name):
                response = self.client.get(reverse(url_name))
                self.assertEqual(response.status_code, 200)

    def test_exam_uses_the_snapshot_ready_draft_shape(self):
        self.run_command()
        exam = Exam.objects.get()
        self.assertIsNotNone(exam.venue)
        self.assertEqual(exam.duration_minutes, 60)
        self.assertEqual(exam.grace_minutes, 10)
        self.assertEqual(exam.package_version, 0)
        self.assertEqual(exam.package_sha256, "")
