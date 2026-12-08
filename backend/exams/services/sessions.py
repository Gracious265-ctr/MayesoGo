"""Idempotent session upload.

The phone owns the session UUID and may retry an upload many times. This
module validates the whole payload, then upserts in one transaction:

* answers keep the highest revision;
* events ignore a ``(session, seq)`` pair that already exists;
* ``synced_at`` is server time, never client time;
* the server, not the phone, decides ``late`` and ``time_anomaly``.

All validation errors carry a non-sensitive message. The view maps
:class:`SessionPermissionError` to 403 and :class:`SessionDataError` to 400.
"""

from datetime import timedelta

from django.db import IntegrityError, transaction
from django.utils import timezone

from academics.models import Enrollment
from exams.models import (
    Answer,
    Exam,
    ExamQuestion,
    ExamSession,
    ExamSnapshot,
    Option,
    SessionEvent,
)
from exams.services.marking import mark_session

MAX_SESSION_BYTES = 2 * 1024 * 1024
MAX_ANSWERS = 2000
MAX_EVENTS = 20000
SUBMITTED_STATUSES = {
    ExamSession.Status.SUBMITTED,
    ExamSession.Status.AUTO_SUBMITTED,
}


class SessionPermissionError(Exception):
    """The student may not upload this session."""


class SessionDataError(Exception):
    """The payload is not valid for this exam or session."""


def _dedupe_answers(answers):
    """Keep only the highest revision for each question in one payload."""
    best = {}
    for answer in answers:
        question_id = answer["question_id"]
        current = best.get(question_id)
        if current is None or answer["revision"] > current["revision"]:
            best[question_id] = answer
    return list(best.values())


def _validate_answers(exam, answers):
    question_ids = set(
        ExamQuestion.objects.filter(exam=exam).values_list(
            "question_id", flat=True
        )
    )
    option_ids_by_question = {}
    for option_id, question_id in Option.objects.filter(
        question_id__in=question_ids
    ).values_list("id", "question_id"):
        option_ids_by_question.setdefault(question_id, set()).add(option_id)

    for answer in answers:
        question_id = answer["question_id"]
        if question_id not in question_ids:
            raise SessionDataError(
                f"Question {question_id} is not part of this exam."
            )
        allowed = option_ids_by_question.get(question_id, set())
        for option_id in answer.get("selection") or []:
            if option_id not in allowed:
                raise SessionDataError(
                    f"Option {option_id} does not belong to question "
                    f"{question_id}."
                )


def _validate_window(exam, started_at):
    opens_at = exam.start_at - timedelta(minutes=exam.grace_minutes)
    if started_at < opens_at:
        raise SessionDataError(
            "The session started before the exam window opened."
        )
    if started_at > exam.end_at:
        raise SessionDataError("The session started after the exam ended.")


def _apply_session_fields(session, data):
    session.device_id = data["device_id"]
    session.seed = data["seed"]
    session.app_version = data.get("app_version") or ""
    session.package_version = data["package_version"]
    location = data.get("start_location") or {}
    session.start_lat = location.get("lat")
    session.start_lng = location.get("lng")


def upload_session(*, student, session_id, data, server_time=None):
    server_time = server_time or timezone.now()

    exam = Exam.objects.select_related("course").filter(pk=data["exam_id"]).first()
    if exam is None:
        raise SessionDataError("Unknown exam.")
    if exam.status != Exam.Status.PUBLISHED:
        raise SessionDataError("This exam is not published.")
    if not ExamSnapshot.objects.filter(
        exam_id=exam.pk, package_version=data["package_version"]
    ).exists():
        raise SessionDataError(
            "No published package matches this package_version."
        )
    if not Enrollment.objects.filter(
        student=student, course_id=exam.course_id
    ).exists():
        raise SessionPermissionError(
            "You are not enrolled in this exam's course."
        )

    _validate_window(exam, data["started_at"])
    answers = _dedupe_answers(data.get("answers") or [])
    events = data.get("events") or []
    _validate_answers(exam, answers)

    incoming_clock_anomaly = any(
        event["type"] == SessionEvent.Type.CLOCK_ANOMALY for event in events
    )

    with transaction.atomic():
        session = (
            ExamSession.objects.select_for_update()
            .filter(pk=session_id)
            .first()
        )
        if session is not None and session.student_id != student.pk:
            raise SessionPermissionError(
                "This session belongs to another student."
            )

        incoming_status = data["status"]
        if session is None:
            effective_status = incoming_status
            submitted_at = (
                data.get("submitted_at")
                if effective_status in SUBMITTED_STATUSES
                else None
            )
            session = ExamSession(
                id=session_id,
                exam=exam,
                student=student,
                started_at=data["started_at"],
                status=effective_status,
                submitted_at=submitted_at,
            )
            _apply_session_fields(session, data)
            try:
                session.save()
            except IntegrityError as exc:
                raise SessionDataError(
                    "A session for this exam already exists."
                ) from exc
        else:
            if session.exam_id != exam.pk:
                raise SessionDataError(
                    "This session belongs to a different exam."
                )
            if session.status != ExamSession.Status.IN_PROGRESS and (
                incoming_status == ExamSession.Status.IN_PROGRESS
            ):
                effective_status = session.status
            else:
                effective_status = incoming_status
            session.status = effective_status
            if (
                effective_status in SUBMITTED_STATUSES
                and data.get("submitted_at")
            ):
                if (
                    session.submitted_at is None
                    or data["submitted_at"] > session.submitted_at
                ):
                    session.submitted_at = data["submitted_at"]
            _apply_session_fields(session, data)

        _upsert_answers(session, answers)
        _create_events(session, events)

        session.time_anomaly = session.time_anomaly or incoming_clock_anomaly
        if (
            session.status in SUBMITTED_STATUSES
            and session.submitted_at is not None
        ):
            deadline = session.started_at + timedelta(
                minutes=exam.duration_minutes
                + exam.grace_minutes
                + session.extra_minutes
            )
            session.late = session.submitted_at > deadline
        else:
            session.late = False
        session.synced_at = server_time
        session.save(
            update_fields=[
                "device_id",
                "seed",
                "app_version",
                "package_version",
                "start_lat",
                "start_lng",
                "status",
                "submitted_at",
                "synced_at",
                "late",
                "time_anomaly",
            ]
        )

        if session.status in SUBMITTED_STATUSES:
            mark_session(session)

        answers_total = Answer.objects.filter(session=session).count()
        events_total = SessionEvent.objects.filter(session=session).count()

    return {
        "session_id": str(session.pk),
        "status": "RECEIVED",
        "session_status": session.status,
        "server_time": server_time,
        "late": session.late,
        "answers_received": len(answers),
        "events_received": len(events),
        "answers_total": answers_total,
        "events_total": events_total,
    }


def _upsert_answers(session, answers):
    existing = {
        answer.question_id: answer
        for answer in Answer.objects.filter(session=session)
    }
    to_create = []
    to_update = []
    for incoming in answers:
        current = existing.get(incoming["question_id"])
        if current is not None and incoming["revision"] <= current.revision:
            continue
        selection = sorted(set(incoming.get("selection") or []))
        if current is None:
            to_create.append(
                Answer(
                    session=session,
                    question_id=incoming["question_id"],
                    selection=selection,
                    text=incoming.get("text") or "",
                    answered_at=incoming.get("answered_at"),
                    revision=incoming["revision"],
                )
            )
        else:
            current.selection = selection
            current.text = incoming.get("text") or ""
            current.answered_at = incoming.get("answered_at")
            current.revision = incoming["revision"]
            to_update.append(current)

    if to_create:
        Answer.objects.bulk_create(to_create)
    if to_update:
        Answer.objects.bulk_update(
            to_update, ["selection", "text", "answered_at", "revision"]
        )


def _create_events(session, events):
    existing = set(
        SessionEvent.objects.filter(session=session).values_list(
            "seq", flat=True
        )
    )
    seen = set()
    new_events = []
    for incoming in events:
        seq = incoming["seq"]
        if seq in existing or seq in seen:
            continue
        seen.add(seq)
        new_events.append(
            SessionEvent(
                session=session,
                seq=seq,
                event_type=incoming["type"],
                occurred_at=incoming["at"],
                lat=incoming.get("lat"),
                lng=incoming.get("lng"),
                accuracy_m=incoming.get("accuracy_m"),
                is_mock=incoming.get("is_mock", False),
                inside_area=incoming.get("inside_area"),
            )
        )
    if new_events:
        SessionEvent.objects.bulk_create(new_events, ignore_conflicts=True)
