"""Shared validation helpers for audited staff actions."""

from django.core.exceptions import ValidationError

REASON_MAX_LENGTH = 2000


def require_reason(reason) -> str:
    """Return a stripped reason or raise :class:`ValidationError`."""
    value = (reason or "").strip()
    if not value:
        raise ValidationError("A reason is required.")
    if len(value) > REASON_MAX_LENGTH:
        raise ValidationError(
            f"The reason must be {REASON_MAX_LENGTH} characters or fewer."
        )
    return value
