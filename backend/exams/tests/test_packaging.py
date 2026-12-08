import gzip
import hashlib
import json
from datetime import timedelta

from django.test import TestCase
from django.utils import timezone

from academics.models import Course
from accounts.models import User
from exams.models import Exam, ExamQuestion, ExamSnapshot, Option, Question, Venue
from exams.services.crypto import decrypt_package, derive_exam_key, generate_key_salt
from exams.services.packaging import (
    PACKAGE_FORMAT_VERSION,
    build_package,
    client_payload,
    freeze_exam,
)


def decrypt(blob, exam):
    return gzip.decompress(decrypt_package(blob, derive_exam_key(exam)))


def all_keys(value):
    if isinstance(value, dict):
        for key, item in value.items():
            yield key
            yield from all_keys(item)
    elif isinstance(value, list):
        for item in value:
            yield from all_keys(item)


class PackagingTestCase(TestCase):
    def setUp(self):
        self.lecturer = User.objects.create_user(
            username="lecturer", role=User.Role.LECTURER
        )
        self.course = Course.objects.create(
            code="CS101", title="Intro", lecturer=self.lecturer
        )
        self.venue = Venue.objects.create(
            name="Main Hall",
            latitude=-15.3833,
            longitude=35.3333,
            radius_m=120,
            wifi_name="campus",
        )
        now = timezone.now()
        self.exam = Exam.objects.create(
            course=self.course,
            title="Mid-term",
            start_at=now + timedelta(days=1),
            end_at=now + timedelta(days=1, hours=2),
            duration_minutes=90,
            venue=self.venue,
            grace_minutes=10,
            instructions="Answer every question.",
            package_version=1,
            key_salt=generate_key_salt(),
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
        ExamQuestion.objects.create(
            exam=self.exam, question=self.mcq, position=1, marks="3.00"
        )


class FreezeExamTests(PackagingTestCase):
    def test_snapshot_keeps_correctness_flags_and_marks(self):
        snapshot = freeze_exam(self.exam)

        self.assertEqual(snapshot["exam_id"], self.exam.pk)
        self.assertEqual(snapshot["instructions"], "Answer every question.")
        self.assertEqual(snapshot["location"]["mode"], Exam.LocationMode.GEOFENCE_QR)
        self.assertEqual(snapshot["location"]["centre"]["lat"], -15.3833)
        self.assertEqual(snapshot["location"]["radius_m"], 120)
        self.assertEqual(snapshot["location"]["wifi_name"], "campus")

        question = snapshot["questions"][0]
        self.assertEqual(question["id"], self.mcq.pk)
        self.assertEqual(question["marks"], "3.00")
        flags = {option["text"]: option["is_correct"] for option in question["options"]}
        self.assertEqual(flags, {"4": True, "5": False})

    def test_snapshot_is_ordered_by_position(self):
        second = Question.objects.create(
            course=self.course,
            created_by=self.lecturer,
            qtype=Question.Type.TRUE_FALSE,
            text="The sky is blue.",
        )
        Option.objects.create(question=second, text="True", is_correct=True)
        ExamQuestion.objects.create(
            exam=self.exam, question=second, position=0, marks="1.00"
        )

        snapshot = freeze_exam(self.exam)

        self.assertEqual(
            [question["text"] for question in snapshot["questions"]],
            ["The sky is blue.", "2 + 2 = ?"],
        )


class BuildPackageTests(PackagingTestCase):
    def build(self):
        snapshot = ExamSnapshot.objects.create(
            exam=self.exam,
            package_version=self.exam.package_version,
            snapshot=freeze_exam(self.exam),
        )
        return build_package(snapshot)

    def test_package_decrypts_to_the_client_payload(self):
        blob, _ = self.build()
        payload = json.loads(decrypt(blob, self.exam))

        self.assertEqual(payload["format_version"], PACKAGE_FORMAT_VERSION)
        self.assertEqual(payload["exam_id"], self.exam.pk)
        self.assertEqual(payload["title"], "Mid-term")
        self.assertEqual(payload["duration_minutes"], 90)
        self.assertEqual(payload["location"]["mode"], "GEOFENCE_QR")
        self.assertEqual(payload["questions"][0]["marks"], "3.00")
        self.assertEqual(
            [option["text"] for option in payload["questions"][0]["options"]],
            ["4", "5"],
        )
        self.assertEqual(
            [option["id"] for option in payload["questions"][0]["options"]],
            [self.correct.pk, self.wrong.pk],
        )

    def test_is_correct_never_appears_in_the_package(self):
        blob, _ = self.build()
        plaintext = decrypt(blob, self.exam)

        self.assertNotIn(b"is_correct", plaintext)
        self.assertNotIn(b"Correct", plaintext)
        payload = json.loads(plaintext)
        self.assertNotIn("is_correct", set(all_keys(payload)))
        for option in payload["questions"][0]["options"]:
            self.assertEqual(set(option), {"id", "position", "text"})

    def test_package_does_not_contain_secrets(self):
        blob, _ = self.build()
        plaintext = decrypt(blob, self.exam)

        self.assertNotIn(b"key_salt", plaintext)
        self.assertNotIn(b"package_sha256", plaintext)

    def test_sha256_is_of_the_encrypted_bytes(self):
        blob, digest = self.build()

        self.assertEqual(digest, hashlib.sha256(blob).hexdigest())
        self.assertEqual(len(digest), 64)

    def test_two_builds_differ_but_decrypt_to_the_same_payload(self):
        snapshot = ExamSnapshot.objects.create(
            exam=self.exam,
            package_version=self.exam.package_version,
            snapshot=freeze_exam(self.exam),
        )
        first, first_sha = build_package(snapshot)
        second, second_sha = build_package(snapshot)

        self.assertNotEqual(first, second)
        self.assertNotEqual(first_sha, second_sha)
        self.assertEqual(decrypt(first, self.exam), decrypt(second, self.exam))

    def test_client_payload_allowlist_drops_unknown_fields(self):
        snapshot = freeze_exam(self.exam)
        snapshot["questions"][0]["internal_note"] = "secret"
        snapshot["questions"][0]["options"][0]["explanation"] = "secret"
        snapshot["hidden"] = "secret"

        payload = client_payload(snapshot)

        self.assertNotIn("hidden", payload)
        self.assertNotIn("internal_note", payload["questions"][0])
        self.assertNotIn("explanation", payload["questions"][0]["options"][0])
