import json
import uuid
from datetime import timedelta
from decimal import Decimal
from unittest import mock

from django.core.cache import cache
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
    Result,
    SessionEvent,
    Venue,
)
from exams.services.publishing import publish_exam
from api.throttles import UploadRateThrottle


class SessionUploadTests(TestCase):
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
        self.outsider = User.objects.create_user(
            username="student_S003",
            student_id="S003",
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
        self.started_at = now - timedelta(minutes=5)
        self.exam = Exam.objects.create(
            course=self.course,
            title="Mid-term",
            start_at=now - timedelta(minutes=10),
            end_at=now + timedelta(hours=2),
            duration_minutes=15,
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
            question=self.mcq, text="4", is_correct=True, position=0
        )
        self.wrong = Option.objects.create(
            question=self.mcq, text="5", is_correct=False, position=1
        )
        self.tf = Question.objects.create(
            course=self.course,
            created_by=self.lecturer,
            qtype=Question.Type.TRUE_FALSE,
            text="The sky is blue.",
        )
        Option.objects.create(question=self.tf, text="True", is_correct=True)
        Option.objects.create(question=self.tf, text="False", is_correct=False)
        ExamQuestion.objects.create(
            exam=self.exam, question=self.mcq, position=1, marks="2.00"
        )
        ExamQuestion.objects.create(
            exam=self.exam, question=self.tf, position=2, marks="1.00"
        )
        self.unused_question = Question.objects.create(
            course=self.course,
            created_by=self.lecturer,
            qtype=Question.Type.MCQ,
            text="Not in the exam",
        )
        Option.objects.create(
            question=self.unused_question, text="A", is_correct=True
        )

        publish_exam(self.exam, actor=self.lecturer)
        self.exam.refresh_from_db()

        self.client = APIClient()
        self.client.force_authenticate(self.student)
        self.session_id = uuid.uuid4()

    def url(self, session_id=None):
        return reverse(
            "session-upload", args=[session_id or self.session_id]
        )

    def payload(self, **overrides):
        data = {
            "exam_id": self.exam.pk,
            "device_id": "device-1",
            "app_version": "1.0",
            "package_version": self.exam.package_version,
            "seed": 42,
            "started_at": self.started_at.isoformat(),
            "status": "IN_PROGRESS",
            "start_location": {
                "lat": -15.3833,
                "lng": 35.3333,
                "accuracy_m": 4.5,
                "is_mock": False,
            },
            "answers": [
                {
                    "question_id": self.mcq.pk,
                    "selection": [self.wrong.pk],
                    "text": "",
                    "answered_at": self.started_at.isoformat(),
                    "revision": 1,
                }
            ],
            "events": [
                {
                    "seq": 1,
                    "type": "LOCATION_CHECK",
                    "at": self.started_at.isoformat(),
                    "lat": -15.3833,
                    "lng": 35.3333,
                    "accuracy_m": 4.5,
                    "is_mock": False,
                    "inside_area": True,
                }
            ],
        }
        data.update(overrides)
        return data

    def put(self, payload=None, session_id=None, user=None):
        if user is not None:
            self.client.force_authenticate(user)
        return self.client.put(
            self.url(session_id),
            data=json.dumps(payload or self.payload()),
            content_type="application/json",
        )

    def test_creates_the_session_and_acknowledges_the_upload(self):
        response = self.put()

        self.assertEqual(response.status_code, 200)
        body = response.json()
        self.assertEqual(body["session_id"], str(self.session_id))
        self.assertEqual(body["status"], "RECEIVED")
        self.assertEqual(body["session_status"], "IN_PROGRESS")
        self.assertFalse(body["late"])
        self.assertEqual(body["answers_received"], 1)
        self.assertEqual(body["events_received"], 1)
        self.assertEqual(body["answers_total"], 1)
        self.assertEqual(body["events_total"], 1)
        self.assertIsNotNone(body["server_time"])

        session = ExamSession.objects.get(pk=self.session_id)
        self.assertEqual(session.student, self.student)
        self.assertEqual(session.exam, self.exam)
        self.assertEqual(session.device_id, "device-1")
        self.assertEqual(session.seed, 42)
        self.assertEqual(session.package_version, 1)
        self.assertAlmostEqual(session.start_lat, -15.3833)
        self.assertIsNotNone(session.synced_at)

        answer = Answer.objects.get(session=session)
        self.assertEqual(answer.selection, [self.wrong.pk])
        self.assertEqual(answer.revision, 1)
        event = SessionEvent.objects.get(session=session)
        self.assertEqual(event.event_type, "LOCATION_CHECK")
        self.assertTrue(event.inside_area)

    def test_duplicate_upload_gives_the_same_state(self):
        self.put()
        first = ExamSession.objects.get(pk=self.session_id)
        first_synced = first.synced_at

        response = self.put()

        self.assertEqual(response.status_code, 200)
        self.assertEqual(Answer.objects.count(), 1)
        self.assertEqual(SessionEvent.objects.count(), 1)
        second = ExamSession.objects.get(pk=self.session_id)
        self.assertEqual(second.status, first.status)
        self.assertGreaterEqual(second.synced_at, first_synced)
        self.assertEqual(response.json()["answers_total"], 1)
        self.assertEqual(response.json()["events_total"], 1)

    def test_highest_revision_wins(self):
        self.put()
        self.put(
            self.payload(
                answers=[
                    {
                        "question_id": self.mcq.pk,
                        "selection": [self.wrong.pk],
                        "text": "third",
                        "revision": 3,
                    }
                ]
            )
        )
        response = self.put(
            self.payload(
                answers=[
                    {
                        "question_id": self.mcq.pk,
                        "selection": [self.correct.pk],
                        "text": "older",
                        "revision": 2,
                    }
                ]
            )
        )

        self.assertEqual(response.status_code, 200)
        answer = Answer.objects.get(session_id=self.session_id)
        self.assertEqual(answer.revision, 3)
        self.assertEqual(answer.text, "third")
        self.assertEqual(answer.selection, [self.wrong.pk])

    def test_higher_revision_updates_the_answer(self):
        self.put()
        self.put(
            self.payload(
                answers=[
                    {
                        "question_id": self.mcq.pk,
                        "selection": [self.correct.pk],
                        "text": "new",
                        "revision": 2,
                    }
                ]
            )
        )

        answer = Answer.objects.get(session_id=self.session_id)
        self.assertEqual(answer.revision, 2)
        self.assertEqual(answer.text, "new")
        self.assertEqual(answer.selection, [self.correct.pk])

    def test_invalid_option_is_rejected(self):
        response = self.put(
            self.payload(
                answers=[
                    {
                        "question_id": self.mcq.pk,
                        "selection": [999999],
                        "revision": 1,
                    }
                ]
            )
        )

        self.assertEqual(response.status_code, 400)
        self.assertIn("does not belong", response.json()["detail"])
        self.assertFalse(ExamSession.objects.exists())

    def test_question_from_another_exam_is_rejected(self):
        response = self.put(
            self.payload(
                answers=[
                    {
                        "question_id": self.unused_question.pk,
                        "selection": [],
                        "revision": 1,
                    }
                ]
            )
        )

        self.assertEqual(response.status_code, 400)
        self.assertIn("not part of this exam", response.json()["detail"])

    def test_non_enrolled_student_is_rejected(self):
        response = self.put(user=self.outsider)

        self.assertEqual(response.status_code, 403)
        self.assertIn("not enrolled", response.json()["detail"])
        self.assertFalse(ExamSession.objects.exists())

    def test_another_students_session_is_rejected(self):
        self.put()
        response = self.put(user=self.other_student)

        self.assertEqual(response.status_code, 403)
        self.assertIn("another student", response.json()["detail"])

    def test_lecturer_is_denied(self):
        response = self.put(user=self.lecturer)

        self.assertEqual(response.status_code, 403)

    def test_unpublished_exam_is_rejected(self):
        self.exam.status = Exam.Status.DRAFT
        self.exam.save(update_fields=["status"])

        response = self.put()

        self.assertEqual(response.status_code, 400)
        self.assertIn("not published", response.json()["detail"])

    def test_start_before_the_window_is_rejected(self):
        too_early = self.exam.start_at - timedelta(
            minutes=self.exam.grace_minutes, seconds=1
        )
        response = self.put(self.payload(started_at=too_early.isoformat()))

        self.assertEqual(response.status_code, 400)
        self.assertIn("before the exam window", response.json()["detail"])

    def test_start_after_the_exam_end_is_rejected(self):
        too_late = self.exam.end_at + timedelta(seconds=1)
        response = self.put(self.payload(started_at=too_late.isoformat()))

        self.assertEqual(response.status_code, 400)
        self.assertIn("after the exam ended", response.json()["detail"])

    def test_late_submission_is_flagged(self):
        submitted_at = self.started_at + timedelta(
            minutes=self.exam.duration_minutes
            + self.exam.grace_minutes
            + 1
        )
        response = self.put(
            self.payload(
                status="SUBMITTED", submitted_at=submitted_at.isoformat()
            )
        )

        self.assertEqual(response.status_code, 200)
        self.assertTrue(response.json()["late"])
        self.assertTrue(ExamSession.objects.get(pk=self.session_id).late)

    def test_submission_at_the_deadline_is_not_late(self):
        submitted_at = self.started_at + timedelta(
            minutes=self.exam.duration_minutes + self.exam.grace_minutes
        )
        response = self.put(
            self.payload(
                status="SUBMITTED", submitted_at=submitted_at.isoformat()
            )
        )

        self.assertEqual(response.status_code, 200)
        self.assertFalse(response.json()["late"])

    def test_extra_minutes_move_the_deadline(self):
        self.put()
        session = ExamSession.objects.get(pk=self.session_id)
        session.extra_minutes = 30
        session.save(update_fields=["extra_minutes"])
        submitted_at = self.started_at + timedelta(
            minutes=self.exam.duration_minutes
            + self.exam.grace_minutes
            + 30
        )
        response = self.put(
            self.payload(
                status="SUBMITTED", submitted_at=submitted_at.isoformat()
            )
        )
        self.assertFalse(response.json()["late"])

        submitted_at = self.started_at + timedelta(
            minutes=self.exam.duration_minutes
            + self.exam.grace_minutes
            + 30
            + 1
        )
        response = self.put(
            self.payload(
                status="SUBMITTED", submitted_at=submitted_at.isoformat()
            )
        )
        self.assertTrue(response.json()["late"])

    def test_submitted_status_requires_a_time(self):
        response = self.put(
            self.payload(status="SUBMITTED", submitted_at=None)
        )

        self.assertEqual(response.status_code, 400)
        self.assertIn("submitted_at", response.json())

    def test_clock_anomaly_event_sets_the_flag_and_sticks(self):
        anomaly = {
            "seq": 2,
            "type": "CLOCK_ANOMALY",
            "at": self.started_at.isoformat(),
        }
        self.put(self.payload(events=[anomaly]))

        session = ExamSession.objects.get(pk=self.session_id)
        self.assertTrue(session.time_anomaly)

        self.put(self.payload(events=[]))
        session.refresh_from_db()
        self.assertTrue(session.time_anomaly)

    def test_existing_event_sequence_is_ignored(self):
        self.put()
        original = SessionEvent.objects.get(session_id=self.session_id).occurred_at

        response = self.put(
            self.payload(
                events=[
                    {
                        "seq": 1,
                        "type": "APP_BACKGROUND",
                        "at": (self.started_at + timedelta(minutes=1)).isoformat(),
                    },
                    {
                        "seq": 3,
                        "type": "APP_FOREGROUND",
                        "at": (self.started_at + timedelta(minutes=2)).isoformat(),
                    },
                ]
            )
        )

        self.assertEqual(response.status_code, 200)
        events = SessionEvent.objects.filter(session_id=self.session_id)
        self.assertEqual(events.count(), 2)
        self.assertEqual(events.get(seq=1).occurred_at, original)
        self.assertEqual(events.get(seq=1).event_type, "LOCATION_CHECK")
        self.assertEqual(events.get(seq=3).event_type, "APP_FOREGROUND")

    def test_a_second_session_for_the_same_exam_is_rejected(self):
        self.put()
        response = self.put(session_id=uuid.uuid4())

        self.assertEqual(response.status_code, 400)
        self.assertIn("already exists", response.json()["detail"])
        self.assertEqual(ExamSession.objects.count(), 1)

    def test_payload_over_the_size_limit_is_rejected(self):
        with mock.patch("api.views.MAX_SESSION_BYTES", 10):
            response = self.put()

        self.assertEqual(response.status_code, 413)
        self.assertFalse(ExamSession.objects.exists())

    def test_upload_is_throttled_per_student(self):
        with mock.patch.dict(
            UploadRateThrottle.THROTTLE_RATES, {"upload": "2/min"}
        ):
            cache.clear()
            try:
                self.assertEqual(self.put().status_code, 200)
                self.assertEqual(self.put().status_code, 200)
                self.assertEqual(self.put().status_code, 429)

                response = self.put(
                    session_id=uuid.uuid4(), user=self.other_student
                )
                self.assertEqual(response.status_code, 200)
            finally:
                cache.clear()

    def test_unknown_package_version_is_rejected(self):
        response = self.put(self.payload(package_version=99))

        self.assertEqual(response.status_code, 400)
        self.assertIn("No published package", response.json()["detail"])
        self.assertFalse(ExamSession.objects.exists())

    def test_submitted_upload_marks_the_session(self):
        response = self.put(
            self.payload(
                status="SUBMITTED",
                submitted_at=self.started_at.isoformat(),
            )
        )

        self.assertEqual(response.status_code, 200)
        result = Result.objects.get(session_id=self.session_id)
        self.assertEqual(result.total, Decimal("3.00"))
        self.assertEqual(result.score, Decimal("0.00"))

    def test_answers_for_the_same_question_keep_the_highest_revision(self):
        response = self.put(
            self.payload(
                answers=[
                    {
                        "question_id": self.mcq.pk,
                        "selection": [self.wrong.pk],
                        "revision": 1,
                    },
                    {
                        "question_id": self.mcq.pk,
                        "selection": [self.correct.pk],
                        "revision": 4,
                    },
                ]
            )
        )

        self.assertEqual(response.status_code, 200)
        answer = Answer.objects.get(session_id=self.session_id)
        self.assertEqual(answer.revision, 4)
        self.assertEqual(answer.selection, [self.correct.pk])
