"""Audited admin overrides for exam sessions."""

from django.core.exceptions import ValidationError
from django.db import transaction

from accounts.models import AuditLog
from accounts.services.audit import require_reason
from exams.models import ExamSession


def _validate_extra_minutes(extra_minutes) -> int:
    if not isinstance(extra_minutes, int) or isinstance(extra_minutes, bool):
        raise ValidationError("Extra minutes must be a whole number.")
    if extra_minutes < 1:
        raise ValidationError("Extra minutes must be at least 1.")
    return extra_minutes


def _locked_session(session):
    return (
        ExamSession.objects.select_for_update()
        .select_related("student", "exam")
        .get(pk=session.pk)
    )


def reopen_session(
    session: ExamSession, *, actor, reason: str, extra_minutes: int
) -> ExamSession:
    """Set a submitted session back to IN_PROGRESS and add extra minutes."""
    reason = require_reason(reason)
    extra_minutes = _validate_extra_minutes(extra_minutes)
    with transaction.atomic():
        session = _locked_session(session)
        if session.status == ExamSession.Status.IN_PROGRESS:
            raise ValidationError("This session is already in progress.")
        previous_status = session.status
        previous_extra_minutes = session.extra_minutes
        session.status = ExamSession.Status.IN_PROGRESS
        session.extra_minutes = previous_extra_minutes + extra_minutes
        session.save(update_fields=["status", "extra_minutes"])

        AuditLog.objects.create(
            actor=actor,
            action="session.reopen",
            target_type="exam_session",
            target_id=str(session.pk),
            detail={
                "reason": reason,
                "previous_status": previous_status,
                "previous_extra_minutes": previous_extra_minutes,
                "added_minutes": extra_minutes,
                "extra_minutes": session.extra_minutes,
                "exam_id": session.exam_id,
                "student_id": session.student.student_id
                or session.student.username,
            },
        )
    return session


def extend_session_time(
    session: ExamSession, *, actor, reason: str, extra_minutes: int
) -> ExamSession:
    """Add extra minutes to a session's timer, recording the reason."""
    reason = require_reason(reason)
    extra_minutes = _validate_extra_minutes(extra_minutes)
    with transaction.atomic():
        session = _locked_session(session)
        previous_extra_minutes = session.extra_minutes
        session.extra_minutes = previous_extra_minutes + extra_minutes
        session.save(update_fields=["extra_minutes"])

        AuditLog.objects.create(
            actor=actor,
            action="session.extend_time",
            target_type="exam_session",
            target_id=str(session.pk),
            detail={
                "reason": reason,
                "previous_extra_minutes": previous_extra_minutes,
                "added_minutes": extra_minutes,
                "extra_minutes": session.extra_minutes,
                "exam_id": session.exam_id,
                "student_id": session.student.student_id
                or session.student.username,
            },
        )
    return session
