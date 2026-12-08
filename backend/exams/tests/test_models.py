from datetime import timedelta

from django.db import IntegrityError, transaction
from django.test import TestCase
from django.utils import timezone

from academics.models import Course
from accounts.models import User
from exams.models import (
    Answer,
    Exam,
    ExamSession,
    ExamSnapshot,
    Question,
    Result,
    SessionEvent,
    Venue,
)


class ExamTestCase(TestCase):
    def setUp(self):
        self.lecturer = User.objects.create_user(
            username="lecturer", role=User.Role.LECTURER
        )
        self.student = User.objects.create_user(
            username="student", student_id="S001", role=User.Role.STUDENT
        )
        self.course = Course.objects.create(
            code="CS101", title="Intro", lecturer=self.lecturer
        )
        self.venue = Venue.objects.create(
            name="Main Hall", latitude=-15.79, longitude=35.0, radius_m=120
        )
        self.now = timezone.now()
        self.exam = Exam.objects.create(
            course=self.course,
            title="Midterm",
            start_at=self.now,
            end_at=self.now + timedelta(hours=2),
            duration_minutes=90,
            venue=self.venue,
        )
        self.question = Question.objects.create(
            course=self.course,
            created_by=self.lecturer,
            qtype=Question.Type.MCQ,
            text="2 + 2?",
            marks=2,
        )

    def make_session(self):
        return ExamSession.objects.create(
            exam=self.exam,
            student=self.student,
            device_id="phone-1",
            started_at=self.now,
        )


class ExamModelTests(ExamTestCase):
    def test_exam_defaults(self):
        self.assertEqual(self.exam.status, Exam.Status.DRAFT)
        self.assertEqual(self.exam.package_version, 0)
        self.assertEqual(self.exam.grace_minutes, 10)
        self.assertEqual(self.exam.key_salt, "")
        self.assertIsNone(self.exam.published_at)

    def test_removed_location_and_unlock_fields_are_gone(self):
        for field in (
            "unlock_key",
            "center_lat",
            "center_lng",
            "radius_m",
            "wifi_name",
        ):
            self.assertFalse(hasattr(Exam, field), field)

    def test_venue_may_be_empty_for_mode_none(self):
        self.exam.venue = None
        self.exam.location_mode = Exam.LocationMode.NONE
        self.exam.save()
        self.assertIsNone(Exam.objects.get(pk=self.exam.pk).venue)


class ExamSessionModelTests(ExamTestCase):
    def test_one_session_per_student_and_exam(self):
        self.make_session()
        with self.assertRaises(IntegrityError), transaction.atomic():
            self.make_session()

    def test_session_defaults(self):
        session = self.make_session()
        self.assertEqual(session.status, ExamSession.Status.IN_PROGRESS)
        self.assertEqual(session.seed, 0)
        self.assertFalse(session.late)
        self.assertFalse(session.time_anomaly)
        self.assertEqual(session.extra_minutes, 0)

    def test_session_id_is_a_uuid_created_without_the_server(self):
        session = ExamSession(
            exam=self.exam,
            student=self.student,
            device_id="phone-1",
            started_at=self.now,
        )
        self.assertIsNotNone(session.id)


class AnswerModelTests(ExamTestCase):
    def test_selection_round_trips_as_a_list_and_revision_increments(self):
        session = self.make_session()
        answer = Answer.objects.create(
            session=session,
            question=self.question,
            selection=[3, 7],
            revision=1,
            answered_at=self.now,
        )
        stored = Answer.objects.get(pk=answer.pk)
        self.assertEqual(stored.selection, [3, 7])
        self.assertEqual(stored.revision, 1)

    def test_response_and_saved_at_were_replaced(self):
        self.assertFalse(hasattr(Answer, "response"))
        self.assertFalse(hasattr(Answer, "saved_at"))

    def test_one_answer_per_question(self):
        session = self.make_session()
        Answer.objects.create(session=session, question=self.question)
        with self.assertRaises(IntegrityError), transaction.atomic():
            Answer.objects.create(session=session, question=self.question)


class SessionEventModelTests(ExamTestCase):
    def test_location_override_event_type_fits_the_column(self):
        session = self.make_session()
        event = SessionEvent.objects.create(
            session=session,
            seq=1,
            event_type=SessionEvent.Type.LOCATION_OVERRIDE,
            occurred_at=self.now,
        )
        self.assertEqual(
            SessionEvent.objects.get(pk=event.pk).event_type, "LOCATION_OVERRIDE"
        )

    def test_seq_is_unique_per_session(self):
        session = self.make_session()
        SessionEvent.objects.create(
            session=session,
            seq=1,
            event_type=SessionEvent.Type.QR_SCANNED,
            occurred_at=self.now,
        )
        with self.assertRaises(IntegrityError), transaction.atomic():
            SessionEvent.objects.create(
                session=session,
                seq=1,
                event_type=SessionEvent.Type.LOCATION_CHECK,
                occurred_at=self.now,
            )

    def test_same_seq_is_allowed_on_a_different_session(self):
        other_student = User.objects.create_user(
            username="student2", student_id="S002"
        )
        second_session = ExamSession.objects.create(
            exam=self.exam,
            student=other_student,
            device_id="phone-2",
            started_at=self.now,
        )
        first = self.make_session()
        SessionEvent.objects.create(
            session=first,
            seq=1,
            event_type=SessionEvent.Type.QR_SCANNED,
            occurred_at=self.now,
        )
        SessionEvent.objects.create(
            session=second_session,
            seq=1,
            event_type=SessionEvent.Type.QR_SCANNED,
            occurred_at=self.now,
        )
        self.assertEqual(SessionEvent.objects.count(), 2)


class SnapshotAndResultModelTests(ExamTestCase):
    def test_snapshot_versions_are_unique_per_exam(self):
        ExamSnapshot.objects.create(
            exam=self.exam, package_version=1, snapshot={"questions": []}
        )
        with self.assertRaises(IntegrityError), transaction.atomic():
            ExamSnapshot.objects.create(
                exam=self.exam, package_version=1, snapshot={"questions": []}
            )

    def test_result_defaults(self):
        result = Result.objects.create(
            session=self.make_session(), score=0, total=10
        )
        self.assertFalse(result.released)
        self.assertFalse(result.needs_manual_marking)
        self.assertIsNone(result.graded_by)
        self.assertIsNone(result.graded_at)
        self.assertIsNone(result.released_at)
