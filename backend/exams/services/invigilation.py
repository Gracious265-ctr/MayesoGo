"""Staff-only exam unlock QR.

The MVP puts the per-exam key directly in a QR code shown on a staff page
during a short window. That is a deliberate trade-off: a photo of the code can
be shared, so every view is audited and the payload is never logged, put in a
URL or cached. See ``docs/decisions.md``.

The QR payload is JSON::

    {"v": 1, "exam_id": 12, "package_version": 3, "key_b64": "..."}
"""

import base64
import json
from datetime import timedelta

from django.core.exceptions import ValidationError
from django.utils import timezone

from accounts.models import AuditLog
from exams.models import Exam
from exams.services.crypto import derive_exam_key

QR_PAYLOAD_VERSION = 1
QR_OPENS_BEFORE = timedelta(minutes=15)


def qr_window(exam):
    """Return ``(opens_at, closes_at)`` for the unlock QR."""
    return exam.start_at - QR_OPENS_BEFORE, exam.end_at


def qr_status(exam, now=None):
    """Return ``(state, opens_at, closes_at)``.

    ``state`` is ``"open"``, ``"early"``, ``"closed"`` or ``"unpublished"``.
    """
    now = now or timezone.now()
    opens_at, closes_at = qr_window(exam)
    if exam.status != Exam.Status.PUBLISHED:
        return "unpublished", opens_at, closes_at
    if now < opens_at:
        return "early", opens_at, closes_at
    if now > closes_at:
        return "closed", opens_at, closes_at
    return "open", opens_at, closes_at


def build_qr_payload(exam) -> str:
    """Return the JSON string to encode in the QR code.

    Call only when the window is open and the exam is published. The derived
    key is never logged by this module.
    """
    if exam.status != Exam.Status.PUBLISHED:
        raise ValidationError("Only a published exam has an unlock key.")
    if not exam.key_salt:
        raise ValidationError("The exam has no key salt; publish it again.")
    key = derive_exam_key(exam)
    payload = {
        "v": QR_PAYLOAD_VERSION,
        "exam_id": exam.pk,
        "package_version": exam.package_version,
        "key_b64": base64.b64encode(key).decode("ascii"),
    }
    return json.dumps(payload, separators=(",", ":"), sort_keys=True)


def log_qr_view(exam, actor, state, now=None):
    """Audit every visit to the QR page. Never stores the key."""
    now = now or timezone.now()
    AuditLog.objects.create(
        actor=actor,
        action="invigilator.qr.view",
        target_type="exam",
        target_id=str(exam.pk),
        detail={
            "state": state,
            "package_version": exam.package_version,
            "viewed_at": now.isoformat(),
        },
    )
