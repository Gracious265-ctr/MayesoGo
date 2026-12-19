import uuid
from datetime import timedelta
from decimal import Decimal

from django.db import connection
from django.test import TestCase
from django.test.utils import CaptureQueriesContext
from django.urls import reverse
from django.utils import timezone

from academics.models import Course
from accounts.models import User
from exams.models import (
    Exam,
    ExamInvigilator,
    ExamSession,
    ExamSnapshot,
    Result,
    Venue,
)


class AdminListQueryTests(TestCase):
    def setUp(self):
        self.admin = User.objects.create_superuser(
            username="admin", password="x", email="admin@example.com"
        )
        self.lecturer = User.objects.create_user(
            username="lecturer", password="x", role=User.Role.LECTURER
        )
        self.venue = Venue.objects.create(
            name="Main Hall", latitude=-15.3833, longitude=35.3333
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
            venue=self.venue,
        )
        self.student = User.objects.create_user(
            username="student1",
            student_id="S001",
            password="x",
            role=User.Role.STUDENT,
        )
        self.session = ExamSession.objects.create(
            id=uuid.uuid4(),
            exam=self.exam,
            student=self.student,
            device_id="device-1",
            started_at=now,
            status=ExamSession.Status.SUBMITTED,
        )
        Result.objects.create(
            session=self.session, score=Decimal("1.00"), total=Decimal("2.00")
        )
        ExamSnapshot.objects.create(
            exam=self.exam, package_version=1, snapshot={"questions": []}
        )
        ExamInvigilator.objects.create(
            exam=self.exam, user=self.lecturer, venue=self.venue
        )
        self.client.force_login(self.admin)

    def add_second_rows(self):
        course = Course.objects.create(
            code="CS102", title="Other", lecturer=self.lecturer
        )
        now = timezone.now()
        exam = Exam.objects.create(
            course=course,
            title="Final",
            start_at=now,
            end_at=now + timedelta(hours=1),
            duration_minutes=60,
            venue=self.venue,
        )
        student = User.objects.create_user(
            username="student2",
            student_id="S002",
            password="x",
            role=User.Role.STUDENT,
        )
        session = ExamSession.objects.create(
            id=uuid.uuid4(),
            exam=exam,
            student=student,
            device_id="device-2",
            started_at=now,
            status=ExamSession.Status.SUBMITTED,
        )
        Result.objects.create(
            session=session, score=Decimal("2.00"), total=Decimal("2.00")
        )
        ExamSnapshot.objects.create(
            exam=exam, package_version=1, snapshot={"questions": []}
        )
        ExamInvigilator.objects.create(
            exam=exam, user=self.lecturer, venue=self.venue
        )

    def assert_query_count_is_constant(self, url_name):
        url = reverse(url_name)
        with CaptureQueriesContext(connection) as first:
            response = self.client.get(url)
        self.assertEqual(response.status_code, 200)

        self.add_second_rows()

        with CaptureQueriesContext(connection) as second:
            response = self.client.get(url)
        self.assertEqual(response.status_code, 200)
        self.assertEqual(
            len(second.captured_queries),
            len(first.captured_queries),
            f"{url_name} adds queries when more rows share distinct related objects",
        )

    def test_exam_changelist_does_not_n_plus_one(self):
        self.assert_query_count_is_constant("admin:exams_exam_changelist")

    def test_exam_session_changelist_does_not_n_plus_one(self):
        self.assert_query_count_is_constant(
            "admin:exams_examsession_changelist"
        )

    def test_result_changelist_does_not_n_plus_one(self):
        self.assert_query_count_is_constant("admin:exams_result_changelist")

    def test_snapshot_changelist_does_not_n_plus_one(self):
        self.assert_query_count_is_constant(
            "admin:exams_examsnapshot_changelist"
        )

    def test_invigilator_changelist_does_not_n_plus_one(self):
        self.assert_query_count_is_constant(
            "admin:exams_examinvigilator_changelist"
        )
