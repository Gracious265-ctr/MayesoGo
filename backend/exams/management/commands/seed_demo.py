"""Create a small, repeatable demo data set.

Safe to run more than once: every object is looked up by a natural key before
it is created, and existing passwords are never reset.
"""

import os
import secrets
from datetime import timedelta

from django.contrib.auth.models import Permission
from django.core.management.base import BaseCommand, CommandError
from django.db import transaction
from django.utils import timezone

from academics.models import Course, Enrollment
from accounts.models import User
from exams.models import (
    Exam,
    ExamQuestion,
    Option,
    Question,
    Venue,
)

MCQ_DATA = [
    (
        "Which organelle produces most of a cell's ATP?",
        ["Mitochondrion", "Nucleus", "Ribosome", "Golgi apparatus"],
        0,
        "Cell biology",
    ),
    (
        "What is the SI unit of electric current?",
        ["Volt", "Ampere", "Ohm", "Watt"],
        1,
        "Physics",
    ),
    (
        "Which gas do plants take in during photosynthesis?",
        ["Oxygen", "Nitrogen", "Carbon dioxide", "Hydrogen"],
        2,
        "Biology",
    ),
    (
        "What does SQL stand for?",
        [
            "Structured Query Language",
            "Simple Question Language",
            "System Query Logic",
            "Sequential Query Language",
        ],
        0,
        "Computing",
    ),
    (
        "Which is the largest ocean on Earth?",
        ["Atlantic", "Indian", "Arctic", "Pacific"],
        3,
        "Geography",
    ),
    (
        "Solve: 3x + 6 = 21. What is x?",
        ["3", "5", "7", "9"],
        1,
        "Mathematics",
    ),
    (
        "Which process converts a liquid to a gas?",
        ["Condensation", "Evaporation", "Freezing", "Sublimation"],
        1,
        "Chemistry",
    ),
    (
        "Who wrote 'Things Fall Apart'?",
        ["Ngugi wa Thiong'o", "Wole Soyinka", "Chinua Achebe", "Ayi Kwei Armah"],
        2,
        "Literature",
    ),
    (
        "What is the capital city of Malawi?",
        ["Blantyre", "Mzuzu", "Zomba", "Lilongwe"],
        3,
        "Geography",
    ),
    (
        "Which data structure follows first-in, first-out?",
        ["Stack", "Queue", "Tree", "Graph"],
        1,
        "Computing",
    ),
]

TF_DATA = [
    ("Water boils at 100 degrees Celsius at sea level.", True, "Physics"),
    ("A triangle has four sides.", False, "Mathematics"),
]


class Command(BaseCommand):
    help = "Create idempotent demo data: 1 lecturer, 5 students, 1 course, 12 questions and 1 draft exam."

    def handle(self, *args, **options):
        venue_name = os.environ.get("SEED_VENUE_NAME", "Demo Hall")
        raw_lat = os.environ.get("SEED_VENUE_LAT")
        raw_lng = os.environ.get("SEED_VENUE_LNG")
        if not raw_lat or not raw_lng:
            raise CommandError(
                "SEED_VENUE_LAT and SEED_VENUE_LNG must be set in the environment."
            )
        try:
            latitude = float(raw_lat)
            longitude = float(raw_lng)
            radius_m = int(os.environ.get("SEED_VENUE_RADIUS_M", "150"))
        except ValueError as exc:
            raise CommandError(f"Invalid SEED_VENUE_* value: {exc}") from exc

        created_passwords = []
        students = []
        with transaction.atomic():
            lecturer = User.objects.filter(username="demo_lecturer").first()
            if lecturer is None:
                password = os.environ.get("SEED_DEMO_PASSWORD") or secrets.token_urlsafe(
                    12
                )
                lecturer = User.objects.create_user(
                    username="demo_lecturer",
                    first_name="Demo",
                    last_name="Lecturer",
                    role=User.Role.LECTURER,
                    is_staff=True,
                    password=password,
                )
                created_passwords.append(("demo_lecturer", password))

            permissions = list(
                Permission.objects.filter(
                    content_type__app_label__in=("academics", "exams")
                ).exclude(codename__startswith="delete_")
            )
            permissions += list(
                Permission.objects.filter(
                    content_type__app_label="accounts", codename="view_user"
                )
            )
            lecturer.user_permissions.add(*permissions)

            course, _ = Course.objects.get_or_create(
                code="DEMO101",
                defaults={"title": "Demo Course", "lecturer": lecturer},
            )

            for number in range(1, 6):
                student_id = f"DEMO{number:03d}"
                student = User.objects.filter(student_id=student_id).first()
                if student is None:
                    password = secrets.token_urlsafe(9)
                    student = User.objects.create_user(
                        username=f"student_{student_id}",
                        student_id=student_id,
                        first_name="Demo",
                        last_name=f"Student {number}",
                        role=User.Role.STUDENT,
                        must_change_password=True,
                        password=password,
                    )
                    created_passwords.append((student_id, password))
                students.append(student)
                Enrollment.objects.get_or_create(student=student, course=course)

            venue, _ = Venue.objects.update_or_create(
                name=venue_name,
                defaults={
                    "latitude": latitude,
                    "longitude": longitude,
                    "radius_m": radius_m,
                    "wifi_name": os.environ.get("SEED_VENUE_WIFI", ""),
                    "is_active": True,
                },
            )

            questions = []
            for position, (text, options, correct_index, topic) in enumerate(
                MCQ_DATA, start=1
            ):
                question, _ = Question.objects.get_or_create(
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
                for option_position, option_text in enumerate(options):
                    Option.objects.update_or_create(
                        question=question,
                        text=option_text,
                        defaults={
                            "position": option_position,
                            "is_correct": option_position == correct_index,
                        },
                    )
                questions.append((question, position))

            for position, (text, is_true, topic) in enumerate(
                TF_DATA, start=len(MCQ_DATA) + 1
            ):
                question, _ = Question.objects.get_or_create(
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
                for option_position, (option_text, is_correct) in enumerate(
                    (("True", is_true), ("False", not is_true))
                ):
                    Option.objects.update_or_create(
                        question=question,
                        text=option_text,
                        defaults={
                            "position": option_position,
                            "is_correct": is_correct,
                        },
                    )
                questions.append((question, position))

            start_at = timezone.now() + timedelta(days=1)
            exam, _ = Exam.objects.get_or_create(
                course=course,
                title="Demo Exam",
                defaults={
                    "start_at": start_at,
                    "end_at": start_at + timedelta(hours=2),
                    "duration_minutes": 60,
                    "venue": venue,
                    "location_mode": Exam.LocationMode.GEOFENCE_QR,
                    "grace_minutes": 10,
                    "status": Exam.Status.DRAFT,
                },
            )

            for question, position in questions:
                ExamQuestion.objects.update_or_create(
                    exam=exam,
                    question=question,
                    defaults={"position": position, "marks": question.marks},
                )

        self.stdout.write(
            self.style.SUCCESS(
                "Demo data ready: 1 lecturer, 5 students, 1 course, "
                f"{len(questions)} questions, 1 demo exam."
            )
        )
        if created_passwords:
            self.stdout.write(
                "Passwords are shown once. Store them now:"
            )
            for username, password in created_passwords:
                self.stdout.write(f"  {username}: {password}")
