"""Validation for exam location rules and venue coordinates."""

from django.core.exceptions import ValidationError

from exams.models import Exam

VENUE_REQUIRED_MODES = {
    Exam.LocationMode.GEOFENCE,
    Exam.LocationMode.GEOFENCE_QR,
}


def venue_location_errors(latitude, longitude, radius_m) -> dict[str, str]:
    """Return field-keyed errors for a venue's centre and radius."""
    errors: dict[str, str] = {}
    if latitude is None:
        errors["latitude"] = "Latitude is required."
    elif not -90 <= latitude <= 90:
        errors["latitude"] = "Latitude must be between -90 and 90."
    if longitude is None:
        errors["longitude"] = "Longitude is required."
    elif not -180 <= longitude <= 180:
        errors["longitude"] = "Longitude must be between -180 and 180."
    if radius_m is None:
        errors["radius_m"] = "Radius is required."
    elif radius_m < 1:
        errors["radius_m"] = "Radius must be at least 1 metre."
    return errors


def exam_location_errors(location_mode, venue) -> dict[str, str]:
    """Return errors for an exam's location rules given its mode and venue."""
    if location_mode not in VENUE_REQUIRED_MODES:
        return {}
    if venue is None:
        mode_label = dict(Exam.LocationMode.choices).get(
            location_mode, str(location_mode)
        )
        return {"venue": f"Location mode {mode_label} needs a venue."}

    messages = []
    if not venue.is_active:
        messages.append("The selected venue is not active.")
    geometry = venue_location_errors(
        venue.latitude, venue.longitude, venue.radius_m
    )
    if geometry:
        messages.append(
            "The selected venue location is invalid: "
            + " ".join(geometry.values())
        )
    return {"venue": " ".join(messages)} if messages else {}


def validate_exam_location(exam) -> None:
    errors = exam_location_errors(exam.location_mode, exam.venue)
    if errors:
        raise ValidationError(list(errors.values()))


def validate_venue_location(venue) -> None:
    errors = venue_location_errors(
        venue.latitude, venue.longitude, venue.radius_m
    )
    if errors:
        raise ValidationError(list(errors.values()))
