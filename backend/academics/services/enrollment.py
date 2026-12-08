"""Bulk enrolment from a CSV upload.

Business logic lives here, not in the admin view, so it is covered by tests.
The generated passwords are returned once and never stored in plain text.
"""

import csv
import io
import re
import secrets
from dataclasses import dataclass, field

from django.core.exceptions import ValidationError
from django.db import IntegrityError, transaction

from academics.models import Course, Enrollment
from accounts.models import User

MAX_UPLOAD_BYTES = 2 * 1024 * 1024
MAX_ROWS = 5000
REQUIRED_COLUMNS = {"student_id", "first_name", "last_name"}
USERNAME_SAFE = re.compile(r"[^A-Za-z0-9@.+\-_]")


@dataclass(frozen=True)
class NewStudentCredential:
    student_id: str
    name: str
    password: str


@dataclass
class EnrollmentReport:
    created_students: list[NewStudentCredential] = field(default_factory=list)
    enrolled: list[str] = field(default_factory=list)
    skipped: list[tuple[str, str]] = field(default_factory=list)


def _clean_username(student_id: str) -> str:
    return USERNAME_SAFE.sub("_", f"student_{student_id}")[:150]


def enroll_students_from_csv(course: Course, upload) -> EnrollmentReport:
    """Create missing students and enrol every valid row in ``course``.

    Raises ValidationError for unreadable files or missing required columns.
    Row-level problems are reported in the returned report instead of aborting
    the whole file.
    """
    raw = upload.read()
    if len(raw) > MAX_UPLOAD_BYTES:
        raise ValidationError("The CSV file must be 2 MB or smaller.")
    try:
        text = raw.decode("utf-8-sig")
    except UnicodeDecodeError as exc:
        raise ValidationError("The CSV file must be UTF-8 encoded.") from exc

    reader = csv.DictReader(io.StringIO(text))
    headers = {(name or "").strip().lower() for name in (reader.fieldnames or [])}
    missing = REQUIRED_COLUMNS - headers
    if missing:
        raise ValidationError(
            "Missing required column(s): " + ", ".join(sorted(missing))
        )

    report = EnrollmentReport()
    for row_number, row in enumerate(reader, start=2):
        if row_number > MAX_ROWS + 1:
            report.skipped.append(("", f"file has more than {MAX_ROWS} rows"))
            break

        values = {
            (key or "").strip().lower(): (value or "").strip()
            for key, value in row.items()
        }
        student_id = values.get("student_id", "")
        first_name = values.get("first_name", "")[:150]
        last_name = values.get("last_name", "")[:150]

        if not student_id:
            report.skipped.append((f"row {row_number}", "missing student_id"))
            continue
        if len(student_id) > 30:
            report.skipped.append((student_id[:30], "student_id longer than 30 characters"))
            continue

        existing = User.objects.filter(student_id=student_id).first()
        if existing is not None:
            if existing.role != User.Role.STUDENT:
                report.skipped.append((student_id, "existing user is not a student"))
                continue
            _, created = Enrollment.objects.get_or_create(
                student=existing, course=course
            )
            if created:
                report.enrolled.append(student_id)
            else:
                report.skipped.append((student_id, "already enrolled"))
            continue

        password = secrets.token_urlsafe(9)
        try:
            with transaction.atomic():
                student = User.objects.create_user(
                    username=_clean_username(student_id),
                    student_id=student_id,
                    first_name=first_name,
                    last_name=last_name,
                    role=User.Role.STUDENT,
                    must_change_password=True,
                    password=password,
                )
                Enrollment.objects.create(student=student, course=course)
        except IntegrityError:
            report.skipped.append(
                (student_id, "conflicting username or student ID")
            )
            continue

        report.created_students.append(
            NewStudentCredential(
                student_id=student_id,
                name=f"{first_name} {last_name}".strip(),
                password=password,
            )
        )

    return report
