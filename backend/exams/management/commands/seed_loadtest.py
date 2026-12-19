"""Seed an isolated load-test exam and write its client fixture.

Intended for a dedicated load-test database (for example
``mayesogo_loadtest_db``), never production. It creates (or reuses) the
requested number of seeded students and a newly published exam each run so
repeated measurements do not collide with the one-session-per-student rule.

The fixture contains test credentials and question IDs needed by
``scripts/load_test.py``; write it outside the repository with restrictive
permissions. Nothing is printed except counts and the fixture path.
"""

import json
import os
import secrets
from concurrent.futures import ThreadPoolExecutor
from datetime import timedelta
from pathlib import Path

from django.contrib.auth.hashers import make_password
from django.core.management.base import BaseCommand, CommandError
from django.db import transaction
from django.utils import timezone

from academics.models import Course, Enrollment
from accounts.models import User
from exams.management.commands.seed_demo import MCQ_DATA, TF_DATA
from exams.models import Exam, ExamQuestion, Option, Question, Venue
from exams.services.publishing import publish_exam


class Command(BaseCommand):
    help = (
        "Seed load-test students and a published exam, then write a JSON "
        "fixture for backend/scripts/load_test.py."
    )

    def add_arguments(self, parser):
        parser.add_argument(
            "--students",
            type=int,
            default=300,
            help="Number of student accounts to seed (default: 300).",
        )
        parser.add_argument(
            "--password",
            default=os.environ.get("LOADTEST_PASSWORD"),
            help="Test password for seeded students (or set LOADTEST_PASSWORD).",
        )
        parser.add_argument(
            "--output",
            required=True,
            help="Path for the JSON client fixture.",
        )
        parser.add_argument(
            "--prefix",
            default="LOAD",
            help="Student ID prefix (default: LOAD => LOAD001...).",
        )
        parser.add_argument(
            "--exam-title",
            default=None,
            help="Optional exam title; defaults to a unique load-test title.",
        )

    def handle(self, *args, **options):
        password = options["password"]
        if not password:
            raise CommandError(
                "Pass --password or set LOADTEST_PASSWORD for the load-test students."
            )
        count = options["students"]
        if count < 1:
            raise CommandError("--students must be at least 1.")
        prefix = options["prefix"]
        student_ids = [f"{prefix}{number:03d}" for number in range(1, count + 1)]

        existing = set(
            User.objects.filter(student_id__in=student_ids).values_list(
                "student_id", flat=True
            )
        )
        missing_ids = [sid for sid in student_ids if sid not in existing]
        hashes = self._hash_passwords(password, len(missing_ids))

        now = timezone.now()
        with transaction.atomic():
            lecturer = User.objects.filter(username="loadtest_lecturer").first()
            if lecturer is None:
                lecturer = User(
                    username="loadtest_lecturer",
                    first_name="Load",
                    last_name="Lecturer",
                    role=User.Role.LECTURER,
                )
                lecturer.set_unusable_password()
                lecturer.save()

            course, course_created = Course.objects.get_or_create(
                code="LOAD101",
                defaults={"title": "Load Test Course", "lecturer": lecturer},
            )
            if not course_created and course.lecturer_id != lecturer.pk:
                course.lecturer = lecturer
                course.save(update_fields=["lecturer"])

            for offset, student_id in enumerate(missing_ids):
                User.objects.create(
                    username=f"student_{student_id}",
                    student_id=student_id,
                    first_name="Load",
                    last_name=f"Student {student_id[-3:]}",
                    role=User.Role.STUDENT,
                    must_change_password=True,
                    password=hashes[offset],
                )

            students = list(
                User.objects.filter(student_id__in=student_ids).order_by("student_id")
            )
            Enrollment.objects.bulk_create(
                [
                    Enrollment(student=student, course=course)
                    for student in students
                ],
                ignore_conflicts=True,
            )

            venue, _ = Venue.objects.update_or_create(
                name="Load Test Hall",
                defaults={
                    "latitude": -15.3833,
                    "longitude": 35.3333,
                    "radius_m": 150,
                    "wifi_name": "",
                    "is_active": True,
                },
            )

            questions = self._ensure_questions(course, lecturer)

            title = options["exam_title"] or (
                f"Load Test {now.strftime('%Y%m%d-%H%M%S')}-{secrets.token_hex(2)}"
            )
            exam = Exam.objects.create(
                course=course,
                title=title,
                start_at=now - timedelta(hours=1),
                end_at=now + timedelta(hours=8),
                duration_minutes=60,
                grace_minutes=10,
                venue=venue,
                location_mode=Exam.LocationMode.GEOFENCE_QR,
                randomize=False,
                instructions="Load-test exam. Answers are synthetic.",
            )
            ExamQuestion.objects.bulk_create(
                [
                    ExamQuestion(
                        exam=exam,
                        question=question,
                        position=position,
                        marks=question.marks,
                    )
                    for position, question in questions
                ]
            )

            snapshot = publish_exam(exam, actor=lecturer)
            exam.refresh_from_db()

            fixture = {
                "exam_id": exam.pk,
                "package_version": snapshot.package_version,
                "duration_minutes": exam.duration_minutes,
                "grace_minutes": exam.grace_minutes,
                "venue": {
                    "lat": venue.latitude,
                    "lng": venue.longitude,
                },
                "password": password,
                "students": [student.student_id for student in students],
                "questions": [
                    {
                        "id": question.pk,
                        "qtype": question.qtype,
                        "options": list(
                            question.options.values_list("id", flat=True)
                        ),
                    }
                    for _, question in questions
                ],
            }

        output = Path(options["output"])
        output.parent.mkdir(parents=True, exist_ok=True)
        output.write_text(json.dumps(fixture, indent=2), encoding="utf-8")
        os.chmod(output, 0o600)

        self.stdout.write(
            self.style.SUCCESS(
                f"Seeded {len(students)} students, {len(questions)} questions, "
                f"exam {exam.pk} (v{snapshot.package_version}); fixture: {output}"
            )
        )

    @staticmethod
    def _hash_passwords(password, count):
        if count == 0:
            return []
        workers = min(4, os.cpu_count() or 1, count)
        with ThreadPoolExecutor(max_workers=workers) as executor:
            return list(executor.map(lambda _: make_password(password), range(count)))

    @staticmethod
    def _ensure_questions(course, lecturer):
        questions = []
        for text, option_texts, correct_index, topic in MCQ_DATA:
            question, _ = Question.objects.update_or_create(
                course=course,
                text=text,
                defaults={
                    "created_by": lecturer,
                    "qtype": Question.Type.MCQ,
                    "marks": 2,
                    "topic": topic,
                    "difficulty": 2,
                },
            )
            for position, option_text in enumerate(option_texts):
                Option.objects.update_or_create(
                    question=question,
                    text=option_text,
                    defaults={
                        "position": position,
                        "is_correct": position == correct_index,
                    },
                )
            questions.append(question)

        for text, is_true, topic in TF_DATA:
            question, _ = Question.objects.update_or_create(
                course=course,
                text=text,
                defaults={
                    "created_by": lecturer,
                    "qtype": Question.Type.TRUE_FALSE,
                    "marks": 1,
                    "topic": topic,
                    "difficulty": 1,
                },
            )
            for position, (option_text, is_correct) in enumerate(
                (("True", is_true), ("False", not is_true))
            ):
                Option.objects.update_or_create(
                    question=question,
                    text=option_text,
                    defaults={
                        "position": position,
                        "is_correct": is_correct,
                    },
                )
            questions.append(question)

        return list(enumerate(questions, start=1))
