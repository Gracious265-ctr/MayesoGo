from datetime import timedelta

from django.core.exceptions import ValidationError
from django.test import TestCase
from django.utils import timezone

from academics.models import Course
from accounts.models import User
from exams.models import Exam, Venue
from exams.services.locations import (
    exam_location_errors,
    validate_exam_location,
    validate_venue_location,
    venue_location_errors,
)


class VenueLocationValidationTests(TestCase):
    def test_valid_coordinates_have_no_errors(self):
        self.assertEqual(
            venue_location_errors(-15.3833, 35.3333, 150), {}
        )

    def test_coordinates_must_be_in_range(self):
        errors = venue_location_errors(90.1, -180.1, 150)

        self.assertIn("latitude", errors)
        self.assertIn("longitude", errors)

    def test_boundary_coordinates_are_accepted(self):
        self.assertEqual(venue_location_errors(-90, 180, 1), {})

    def test_radius_must_be_at_least_one_metre(self):
        errors = venue_location_errors(-15.3833, 35.3333, 0)

        self.assertIn("radius_m", errors)

    def test_validate_venue_location_raises(self):
        venue = Venue(
            name="Bad Hall",
            latitude=95,
            longitude=35,
            radius_m=0,
        )

        with self.assertRaises(ValidationError):
            validate_venue_location(venue)


class ExamLocationValidationTests(TestCase):
    def setUp(self):
        self.lecturer = User.objects.create_user(
            username="lecturer", role=User.Role.LECTURER
        )
        self.course = Course.objects.create(
            code="CS101", title="Intro", lecturer=self.lecturer
        )
        self.venue = Venue.objects.create(
            name="Main Hall", latitude=-15.3833, longitude=35.3333
        )
        now = timezone.now()
        self.exam = Exam.objects.create(
            course=self.course,
            title="Mid-term",
            start_at=now + timedelta(days=1),
            end_at=now + timedelta(days=1, hours=2),
            duration_minutes=60,
            venue=self.venue,
        )

    def test_none_mode_does_not_require_a_venue(self):
        self.assertEqual(exam_location_errors("NONE", None), {})

    def test_geofence_modes_require_a_venue(self):
        for mode in (Exam.LocationMode.GEOFENCE, Exam.LocationMode.GEOFENCE_QR):
            with self.subTest(mode=mode):
                errors = exam_location_errors(mode, None)
                self.assertIn("needs a venue", errors["venue"])

    def test_inactive_venue_is_rejected(self):
        self.venue.is_active = False
        self.venue.save(update_fields=["is_active"])

        errors = exam_location_errors(Exam.LocationMode.GEOFENCE, self.venue)

        self.assertIn("not active", errors["venue"])

    def test_invalid_venue_geometry_is_rejected_for_location_modes(self):
        self.venue.latitude = 95
        self.venue.save(update_fields=["latitude"])

        errors = exam_location_errors(
            Exam.LocationMode.GEOFENCE_QR, self.venue
        )

        self.assertIn("location is invalid", errors["venue"])

    def test_validate_exam_location_raises_when_venue_is_missing(self):
        self.exam.venue = None

        with self.assertRaises(ValidationError):
            validate_exam_location(self.exam)
