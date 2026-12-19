import gzip
import json
from datetime import timedelta

from django.core.exceptions import ValidationError
from django.test import TestCase
from django.utils import timezone

from academics.models import Course
from accounts.models import AuditLog, User
from exams.models import (
    Exam,
    ExamQuestion,
    ExamSnapshot,
    Option,
    Question,
    Venue,
)
from exams.services.crypto import decrypt_package, derive_exam_key
from exams.services.publishing import publish_exam, unpublish_exam


class PublishingTests(TestCase):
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
        self.venue = Venue.objects.create(
            name="Main Hall", latitude=-15.3833, longitude=35.3333
        )
        now = timezone.now()
        self.exam = Exam.objects.create(
            course=self.course,
            title="Mid-term",
            start_at=now + timedelta(days=1),
            end_at=now + timedelta(days=1, hours=2),
            duration_minutes=60,
            venue=self.venue,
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
        self.exam_question = ExamQuestion.objects.create(
            exam=self.exam, question=self.question, position=1, marks="4.00"
        )

    def payload(self, snapshot):
        self.exam.refresh_from_db()
        blob = bytes(snapshot.package)
        plaintext = gzip.decompress(
            decrypt_package(blob, derive_exam_key(self.exam))
        )
        return json.loads(plaintext)

    def test_publishing_freezes_content(self):
        snapshot = publish_exam(self.exam, actor=self.admin)

        self.exam.refresh_from_db()
        self.assertEqual(self.exam.status, Exam.Status.PUBLISHED)
        self.assertEqual(self.exam.package_version, 1)
        self.assertEqual(len(self.exam.key_salt), 64)
        self.assertEqual(self.exam.package_sha256, snapshot_hash(snapshot))
        self.assertIsNotNone(self.exam.published_at)
        self.assertEqual(snapshot.package_version, 1)
        self.assertEqual(snapshot.snapshot["questions"][0]["marks"], "4.00")
        self.assertTrue(snapshot.snapshot["questions"][0]["options"][0]["is_correct"])
        self.assertTrue(snapshot.package)

    def test_published_package_has_no_correctness_flags(self):
        snapshot = publish_exam(self.exam, actor=self.admin)
        payload = self.payload(snapshot)

        self.assertNotIn("is_correct", json.dumps(payload))
        self.assertEqual(
            [option["text"] for option in payload["questions"][0]["options"]],
            ["4", "5"],
        )

    def test_publishing_writes_an_audit_row(self):
        publish_exam(self.exam, actor=self.admin)

        entry = AuditLog.objects.get(action="exam.publish")
        self.assertEqual(entry.actor, self.admin)
        self.assertEqual(entry.target_type, "exam")
        self.assertEqual(entry.target_id, str(self.exam.pk))
        self.assertEqual(entry.detail["package_version"], 1)

    def test_exam_without_questions_is_rejected(self):
        self.exam_question.delete()
        with self.assertRaises(ValidationError):
            publish_exam(self.exam, actor=self.admin)

        self.exam.refresh_from_db()
        self.assertEqual(self.exam.status, Exam.Status.DRAFT)
        self.assertEqual(self.exam.package_version, 0)
        self.assertFalse(ExamSnapshot.objects.exists())

    def test_end_before_start_is_rejected(self):
        self.exam.end_at = self.exam.start_at - timedelta(minutes=1)
        self.exam.save(update_fields=["end_at"])
        with self.assertRaises(ValidationError):
            publish_exam(self.exam, actor=self.admin)

    def test_geofence_without_a_venue_is_rejected(self):
        self.exam.venue = None
        self.exam.save(update_fields=["venue"])
        with self.assertRaises(ValidationError):
            publish_exam(self.exam, actor=self.admin)

    def test_no_location_mode_does_not_need_a_venue(self):
        self.exam.venue = None
        self.exam.location_mode = Exam.LocationMode.NONE
        self.exam.save(update_fields=["venue", "location_mode"])

        snapshot = publish_exam(self.exam, actor=self.admin)
        self.assertEqual(snapshot.snapshot["location"]["mode"], "NONE")
        self.assertIsNone(snapshot.snapshot["location"]["centre"])

    def test_inactive_venue_is_rejected(self):
        self.venue.is_active = False
        self.venue.save(update_fields=["is_active"])
        with self.assertRaises(ValidationError):
            publish_exam(self.exam, actor=self.admin)

    def test_invalid_venue_geometry_is_rejected(self):
        self.venue.latitude = 95
        self.venue.longitude = 35.3333
        self.venue.radius_m = 150
        self.venue.save(update_fields=["latitude", "longitude", "radius_m"])

        with self.assertRaises(ValidationError) as caught:
            publish_exam(self.exam, actor=self.admin)

        self.assertIn("location is invalid", str(caught.exception))

    def test_zero_venue_radius_is_rejected(self):
        self.venue.radius_m = 0
        self.venue.save(update_fields=["radius_m"])

        with self.assertRaises(ValidationError):
            publish_exam(self.exam, actor=self.admin)

    def test_cannot_publish_twice_without_unpublishing(self):
        publish_exam(self.exam, actor=self.admin)
        with self.assertRaises(ValidationError):
            publish_exam(self.exam, actor=self.admin)

    def test_republishing_creates_a_new_version_and_snapshot(self):
        publish_exam(self.exam, actor=self.admin)
        unpublish_exam(self.exam, actor=self.admin, reason="fix a typo")
        self.question.text = "2 + 3 = ?"
        self.question.save(update_fields=["text"])

        second = publish_exam(self.exam, actor=self.admin)

        self.exam.refresh_from_db()
        self.assertEqual(self.exam.package_version, 2)
        self.assertEqual(ExamSnapshot.objects.filter(exam=self.exam).count(), 2)
        self.assertEqual(second.snapshot["questions"][0]["text"], "2 + 3 = ?")
        first = ExamSnapshot.objects.get(exam=self.exam, package_version=1)
        self.assertEqual(first.snapshot["questions"][0]["text"], "2 + 2 = ?")

    def test_unpublishing_keeps_the_package_history(self):
        publish_exam(self.exam, actor=self.admin)
        unpublish_exam(self.exam, actor=self.admin, reason="wrong date")

        self.exam.refresh_from_db()
        self.assertEqual(self.exam.status, Exam.Status.DRAFT)
        self.assertEqual(self.exam.package_version, 1)
        self.assertTrue(ExamSnapshot.objects.filter(exam=self.exam).exists())

        entry = AuditLog.objects.get(action="exam.unpublish")
        self.assertEqual(entry.actor, self.admin)
        self.assertEqual(entry.detail["reason"], "wrong date")

    def test_unpublish_requires_a_reason(self):
        publish_exam(self.exam, actor=self.admin)

        with self.assertRaises(ValidationError):
            unpublish_exam(self.exam, actor=self.admin, reason="   ")

        self.exam.refresh_from_db()
        self.assertEqual(self.exam.status, Exam.Status.PUBLISHED)
        self.assertFalse(AuditLog.objects.filter(action="exam.unpublish").exists())

    def test_unpublish_requires_a_published_exam(self):
        with self.assertRaises(ValidationError):
            unpublish_exam(self.exam, actor=self.admin, reason="cleanup")

    def test_snapshot_does_not_change_when_the_live_question_is_edited(self):
        snapshot = publish_exam(self.exam, actor=self.admin)
        frozen = snapshot.snapshot["questions"][0]["text"]

        self.question.text = "edited after publishing"
        self.question.save(update_fields=["text"])
        Option.objects.create(question=self.question, text="6", is_correct=False)

        snapshot.refresh_from_db()
        self.assertEqual(snapshot.snapshot["questions"][0]["text"], frozen)
        self.assertEqual(len(snapshot.snapshot["questions"][0]["options"]), 2)


def snapshot_hash(snapshot):
    import hashlib

    return hashlib.sha256(bytes(snapshot.package)).hexdigest()
