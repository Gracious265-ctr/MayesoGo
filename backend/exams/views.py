from django.contrib.admin.views.decorators import staff_member_required
from django.shortcuts import get_object_or_404, render
from django.utils import timezone
from django.views.decorators.cache import never_cache

import segno

from exams.models import Exam
from exams.services.invigilation import (
    QR_PAYLOAD_VERSION,
    build_qr_payload,
    log_qr_view,
    qr_status,
)


@never_cache
@staff_member_required(login_url="admin:login")
def exam_qr(request, pk):
    """Show the unlock QR inside the start window, and audit every visit."""
    exam = get_object_or_404(
        Exam.objects.select_related("course", "venue"), pk=pk
    )
    now = timezone.now()
    state, opens_at, closes_at = qr_status(exam, now=now)

    qr_data_uri = None
    if state == "open":
        payload = build_qr_payload(exam)
        qr_data_uri = segno.make(payload, error="m").png_data_uri(
            scale=10, border=2
        )

    log_qr_view(exam, request.user, state, now=now)

    response = render(
        request,
        "exams/invigilator_qr.html",
        {
            "exam": exam,
            "state": state,
            "opens_at": opens_at,
            "closes_at": closes_at,
            "now": now,
            "qr_data_uri": qr_data_uri,
            "payload_version": QR_PAYLOAD_VERSION,
            "title": f"Invigilator QR: {exam.title}",
        },
    )
    response["X-Robots-Tag"] = "noindex, nofollow"
    return response
