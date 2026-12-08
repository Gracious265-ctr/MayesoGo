"""Build the encrypted exam package handed to the Android app.

Two representations exist on purpose:

* ``freeze_exam`` produces the server-side snapshot. It keeps correctness flags
  so marking and manual review never depend on the live question bank.
* ``build_package`` produces the phone-facing package from an explicit
  allowlist of fields. Nothing outside that allowlist can leak, even if the
  snapshot format grows later.

``is_correct`` is therefore never serialised into a package. The plaintext is
gzipped and then encrypted with the per-exam key from :mod:`exams.services.crypto`.
"""

import gzip
import hashlib
import json

from exams.services.crypto import derive_exam_key, encrypt_package

PACKAGE_FORMAT_VERSION = 1


def freeze_exam(exam) -> dict:
    """Return the server-side snapshot of ``exam``, including answers.

    Call this only after ``exam.package_version`` has been incremented so the
    snapshot records the version it belongs to.
    """
    exam_questions = (
        exam.exam_questions.select_related("question")
        .prefetch_related("question__options")
        .order_by("position", "id")
    )
    questions = []
    for exam_question in exam_questions:
        question = exam_question.question
        questions.append(
            {
                "id": question.pk,
                "position": exam_question.position,
                "qtype": question.qtype,
                "text": question.text,
                "marks": str(exam_question.marks),
                "options": [
                    {
                        "id": option.pk,
                        "position": option.position,
                        "text": option.text,
                        "is_correct": option.is_correct,
                    }
                    for option in question.options.all()
                ],
            }
        )

    venue = exam.venue
    return {
        "exam_id": exam.pk,
        "title": exam.title,
        "package_version": exam.package_version,
        "duration_minutes": exam.duration_minutes,
        "grace_minutes": exam.grace_minutes,
        "randomize": exam.randomize,
        "instructions": exam.instructions,
        "start_at": exam.start_at.isoformat(),
        "end_at": exam.end_at.isoformat(),
        "location": {
            "mode": exam.location_mode,
            "centre": (
                {"lat": venue.latitude, "lng": venue.longitude}
                if venue is not None
                else None
            ),
            "radius_m": venue.radius_m if venue is not None else None,
            "wifi_name": venue.wifi_name if venue is not None else "",
        },
        "questions": questions,
    }


def client_payload(snapshot: dict) -> dict:
    """Strip a server-side snapshot down to what a student may see."""
    location = snapshot.get("location") or {}
    return {
        "format_version": PACKAGE_FORMAT_VERSION,
        "exam_id": snapshot["exam_id"],
        "title": snapshot["title"],
        "package_version": snapshot["package_version"],
        "duration_minutes": snapshot["duration_minutes"],
        "grace_minutes": snapshot["grace_minutes"],
        "randomize": snapshot["randomize"],
        "instructions": snapshot["instructions"],
        "start_at": snapshot["start_at"],
        "end_at": snapshot["end_at"],
        "location": {
            "mode": location.get("mode"),
            "centre": location.get("centre"),
            "radius_m": location.get("radius_m"),
            "wifi_name": location.get("wifi_name", ""),
        },
        "questions": [
            {
                "id": question["id"],
                "position": question["position"],
                "qtype": question["qtype"],
                "text": question["text"],
                "marks": question["marks"],
                "options": [
                    {
                        "id": option["id"],
                        "position": option["position"],
                        "text": option["text"],
                    }
                    for option in question["options"]
                ],
            }
            for question in snapshot["questions"]
        ],
    }


def build_package(snapshot) -> tuple[bytes, str]:
    """Return ``(encrypted_package, sha256_hex)`` for an ``ExamSnapshot``."""
    payload = client_payload(snapshot.snapshot)
    plaintext = json.dumps(
        payload, separators=(",", ":"), sort_keys=True
    ).encode("utf-8")
    compressed = gzip.compress(plaintext, mtime=0)
    blob = encrypt_package(compressed, derive_exam_key(snapshot.exam))
    return blob, hashlib.sha256(blob).hexdigest()
