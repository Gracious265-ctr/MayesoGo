"""Audited device approval actions."""

from django.db import transaction

from accounts.models import AuditLog, Device
from accounts.services.audit import require_reason


def approve_device_reset(device: Device, *, actor, reason: str) -> Device:
    """Approve a device after a reset, recording who approved it and why."""
    reason = require_reason(reason)
    with transaction.atomic():
        device = (
            Device.objects.select_for_update()
            .select_related("user")
            .get(pk=device.pk)
        )
        previous_approved = device.approved
        device.approved = True
        device.save(update_fields=["approved"])

        AuditLog.objects.create(
            actor=actor,
            action="device.approve_reset",
            target_type="device",
            target_id=str(device.pk),
            detail={
                "reason": reason,
                "device_id": device.device_id,
                "user_id": str(device.user_id),
                "student_id": device.user.student_id or device.user.username,
                "previous_approved": previous_approved,
            },
        )
    return device
