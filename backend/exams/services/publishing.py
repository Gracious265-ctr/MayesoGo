"""Publish and unpublish exams.

Publishing freezes content into an ``ExamSnapshot`` and stores the encrypted
package. Once published, content and times are read-only until an audited
unpublish; this keeps the marking snapshot and the package handed to students
in step.
"""

from django.core.exceptions import ValidationError
from django.db import transaction
from django.utils import timezone

from accounts.models import AuditLog
from exams.models import Exam, ExamSnapshot
from exams.services.crypto import generate_key_salt
from exams.services.packaging import build_package, freeze_exam

LOCATION_MODES_REQUIRING_VENUE = {
    Exam.LocationMode.GEOFENCE,
    Exam.LocationMode.GEOFENCE_QR,
}


def validate_publishable(exam) -> None:
    errors = []
    if exam.end_at <= exam.start_at:
        errors.append("The end time must be after the start time.")
    if exam.duration_minutes <= 0:
        errors.append("The duration must be at least one minute.")
    if not exam.exam_questions.exists():
        errors.append("Add at least one question before publishing.")
    if exam.location_mode in LOCATION_MODES_REQUIRING_VENUE:
        if exam.venue_id is None:
            errors.append(
                f"Location mode {exam.get_location_mode_display()} needs a venue."
            )
        elif not exam.venue.is_active:
            errors.append("The selected venue is not active.")
    if errors:
        raise ValidationError(errors)


def publish_exam(exam: Exam, actor=None) -> ExamSnapshot:
    """Publish ``exam``, creating a new frozen snapshot and package.

    Returns the snapshot. Raises :class:`ValidationError` when the exam is not
    publishable or is already published.
    """
    with transaction.atomic():
        exam = Exam.objects.select_for_update().get(pk=exam.pk)
        if exam.status == Exam.Status.PUBLISHED:
            raise ValidationError(
                "This exam is already published. Unpublish it before "
                "publishing a new version."
            )
        validate_publishable(exam)

        if not exam.key_salt:
            exam.key_salt = generate_key_salt()
        exam.package_version += 1
        exam.published_at = timezone.now()
        exam.status = Exam.Status.PUBLISHED
        exam.save(
            update_fields=[
                "key_salt",
                "package_version",
                "published_at",
                "status",
            ]
        )

        snapshot = ExamSnapshot.objects.create(
            exam=exam,
            package_version=exam.package_version,
            snapshot=freeze_exam(exam),
        )
        blob, sha256_hex = build_package(snapshot)
        snapshot.package = blob
        snapshot.save(update_fields=["package"])

        exam.package_sha256 = sha256_hex
        exam.save(update_fields=["package_sha256"])

        AuditLog.objects.create(
            actor=actor,
            action="exam.publish",
            target_type="exam",
            target_id=str(exam.pk),
            detail={
                "package_version": exam.package_version,
                "package_sha256": sha256_hex,
            },
        )

    return snapshot


def unpublish_exam(exam: Exam, actor=None, reason: str = "") -> Exam:
    """Return a published exam to DRAFT and record who did it and why."""
    with transaction.atomic():
        exam = Exam.objects.select_for_update().get(pk=exam.pk)
        if exam.status != Exam.Status.PUBLISHED:
            raise ValidationError("Only a published exam can be unpublished.")

        exam.status = Exam.Status.DRAFT
        exam.save(update_fields=["status"])

        AuditLog.objects.create(
            actor=actor,
            action="exam.unpublish",
            target_type="exam",
            target_id=str(exam.pk),
            detail={
                "package_version": exam.package_version,
                "reason": reason,
            },
        )

    return exam
