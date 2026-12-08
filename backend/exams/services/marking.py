"""Mark a submitted session from its frozen exam snapshot.

Correctness always comes from ``ExamSnapshot`` (the package version the student
actually downloaded), never from the live question bank. Editing a question
after publishing therefore cannot change a result.

Objective questions:
* MCQ and true/false are all-or-nothing.
* A multi-select MCQ is exact-match only: every correct option and no
  incorrect option. Partial credit is not given. This is deliberate and
  documented for lecturers.

SHORT and ESSAY answers are never auto-marked. An answer without
``marks_awarded`` leaves ``needs_manual_marking`` set; an admin enters the mark
and calls ``mark_session`` again, which preserves that mark and recalculates.
"""

from decimal import Decimal

from django.core.exceptions import ValidationError
from django.db import transaction

from exams.models import Answer, ExamSession, ExamSnapshot, Question, Result

WRITTEN_TYPES = {Question.Type.SHORT, Question.Type.ESSAY}
OBJECTIVE_TYPES = {Question.Type.MCQ, Question.Type.TRUE_FALSE}


class MarkingError(Exception):
    """The session cannot be marked (wrong state or missing snapshot)."""


def get_snapshot(session):
    snapshot = ExamSnapshot.objects.filter(
        exam_id=session.exam_id,
        package_version=session.package_version,
    ).first()
    if snapshot is None:
        raise MarkingError(
            "No snapshot matches package version "
            f"{session.package_version} for this exam."
        )
    return snapshot


def mark_session(session, *, graded_by=None, graded_at=None):
    """Mark ``session`` and return its :class:`Result`.

    Safe to call again after manual marking: objective marks are recalculated
    and existing written marks are kept. Release state is preserved.
    """
    if session.status == ExamSession.Status.IN_PROGRESS:
        raise MarkingError("Only a submitted session can be marked.")

    snapshot = get_snapshot(session)
    questions = snapshot.snapshot.get("questions") or []
    answers = {
        answer.question_id: answer
        for answer in session.answers.all()
    }

    total = Decimal("0")
    score = Decimal("0")
    needs_manual = False
    changed = []

    for question in questions:
        marks = Decimal(str(question["marks"]))
        total += marks
        answer = answers.get(question["id"])

        if question["qtype"] in OBJECTIVE_TYPES:
            awarded = Decimal("0")
            if answer is not None:
                correct = {
                    option["id"]
                    for option in question.get("options", [])
                    if option.get("is_correct")
                }
                selected = set(answer.selection or [])
                if selected == correct:
                    awarded = marks
                if answer.marks_awarded != awarded:
                    answer.marks_awarded = awarded
                    changed.append(answer)
            score += awarded
        else:
            if answer is not None:
                if answer.marks_awarded is None:
                    needs_manual = True
                else:
                    score += answer.marks_awarded

    if changed:
        Answer.objects.bulk_update(changed, ["marks_awarded"])

    with transaction.atomic():
        result = Result.objects.filter(session=session).first()
        if result is None:
            result = Result(session=session, released=False)
        result.score = score
        result.total = total
        result.needs_manual_marking = needs_manual
        if graded_by is not None:
            result.graded_by = graded_by
        if graded_at is not None:
            result.graded_at = graded_at
        result.save()
    return result


def written_answers(session):
    """Answers that need a human mark, with their snapshot maximum."""
    snapshot = get_snapshot(session)
    maxima = {
        question["id"]: Decimal(str(question["marks"]))
        for question in snapshot.snapshot.get("questions") or []
        if question["qtype"] in WRITTEN_TYPES
    }
    rows = []
    for answer in session.answers.filter(
        question_id__in=maxima
    ).select_related("question"):
        rows.append((answer, maxima[answer.question_id]))
    return rows
