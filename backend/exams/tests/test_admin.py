from datetime import timedelta

from django.contrib import admin as django_admin
from django.contrib.auth.models import Permission
from django.test import RequestFactory, TestCase
from django.urls import reverse
from django.utils import timezone

from academics.models import Course
from accounts.models import AuditLog, User
from exams.admin import question_is_frozen
from exams.forms import ExamAdminForm, VenueAdminForm
from exams.models import Exam, ExamQuestion, Option, Question, Venue


class AdminScopingTests(TestCase):
    def setUp(self):
        self.lecturer_one = User.objects.create_user(
            username="lecturer1", password="x", role=User.Role.LECTURER, is_staff=True
        )
        self.lecturer_two = User.objects.create_user(
            username="lecturer2", password="x", role=User.Role.LECTURER, is_staff=True
        )
        self.course_one = Course.objects.create(
            code="CS101", title="Owned", lecturer=self.lecturer_one
        )
        self.course_two = Course.objects.create(
            code="CS102", title="Other", lecturer=self.lecturer_two
        )
        self.question_one = Question.objects.create(
            course=self.course_one,
            created_by=self.lecturer_one,
            qtype=Question.Type.MCQ,
            text="Owned question",
        )
        self.question_two = Question.objects.create(
            course=self.course_two,
            created_by=self.lecturer_two,
            qtype=Question.Type.MCQ,
            text="Other question",
        )
        now = timezone.now()
        self.exam_one = Exam.objects.create(
            course=self.course_one,
            title="Owned exam",
            start_at=now,
            end_at=now + timedelta(hours=1),
            duration_minutes=60,
        )
        self.exam_two = Exam.objects.create(
            course=self.course_two,
            title="Other exam",
            start_at=now,
            end_at=now + timedelta(hours=1),
            duration_minutes=60,
        )
        self.grant_view_permissions(self.lecturer_one)
        self.client.force_login(self.lecturer_one)

    def grant_view_permissions(self, user):
        permissions = Permission.objects.filter(
            codename__startswith="view_",
            content_type__app_label__in=("academics", "exams"),
        )
        user.user_permissions.set(permissions)

    def test_course_list_is_scoped_to_the_lecturer(self):
        response = self.client.get(reverse("admin:academics_course_changelist"))
        self.assertContains(response, "CS101")
        self.assertNotContains(response, "CS102")

    def test_question_list_is_scoped_to_the_lecturer(self):
        response = self.client.get(reverse("admin:exams_question_changelist"))
        self.assertContains(response, "Owned question")
        self.assertNotContains(response, "Other question")

    def test_exam_list_is_scoped_to_the_lecturer(self):
        response = self.client.get(reverse("admin:exams_exam_changelist"))
        self.assertContains(response, "Owned exam")
        self.assertNotContains(response, "Other exam")

    def test_other_lecturers_course_cannot_be_opened(self):
        response = self.client.get(
            reverse("admin:academics_course_change", args=[self.course_two.pk])
        )
        # Django redirects to the admin index when get_object() is filtered out.
        self.assertRedirects(response, reverse("admin:index"))

    def test_other_lecturers_question_cannot_be_opened(self):
        response = self.client.get(
            reverse("admin:exams_question_change", args=[self.question_two.pk])
        )
        self.assertRedirects(response, reverse("admin:index"))

    def test_superuser_sees_every_course(self):
        superuser = User.objects.create_superuser(
            username="root", password="x", email="root@example.com"
        )
        self.client.force_login(superuser)
        response = self.client.get(reverse("admin:academics_course_changelist"))
        self.assertContains(response, "CS101")
        self.assertContains(response, "CS102")


class ExamAdminPublishingTests(TestCase):
    def setUp(self):
        self.admin = User.objects.create_superuser(
            username="admin", password="x", email="admin@example.com"
        )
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
        self.question = Question.objects.create(
            course=self.course,
            created_by=self.lecturer,
            qtype=Question.Type.MCQ,
            text="2 + 2 = ?",
        )
        Option.objects.create(
            question=self.question, text="4", is_correct=True
        )
        ExamQuestion.objects.create(
            exam=self.exam, question=self.question, position=1, marks="2.00"
        )
        self.client.force_login(self.admin)

    def run_action(self, action, exams):
        return self.client.post(
            reverse("admin:exams_exam_changelist"),
            {
                "action": action,
                "_selected_action": [str(exam.pk) for exam in exams],
            },
            follow=True,
        )

    def test_publish_action_publishes_the_exam(self):
        response = self.run_action("publish_selected", [self.exam])

        self.exam.refresh_from_db()
        self.assertEqual(self.exam.status, Exam.Status.PUBLISHED)
        self.assertEqual(self.exam.package_version, 1)
        self.assertContains(response, "published as v1")

    def test_publish_action_reports_invalid_exams(self):
        ExamQuestion.objects.all().delete()

        response = self.run_action("publish_selected", [self.exam])

        self.exam.refresh_from_db()
        self.assertEqual(self.exam.status, Exam.Status.DRAFT)
        self.assertContains(response, "Add at least one question")

    def test_unpublish_action_returns_the_exam_to_draft(self):
        self.run_action("publish_selected", [self.exam])

        response = self.run_action("unpublish_selected", [self.exam])

        self.assertContains(response, "Unpublish selected exams")
        self.assertContains(response, "Reason")
        self.exam.refresh_from_db()
        self.assertEqual(self.exam.status, Exam.Status.PUBLISHED)

        response = self.client.post(
            reverse("admin:exams_exam_audited_unpublish")
            + f"?ids={self.exam.pk}",
            {"reason": "Wrong date on the paper"},
            follow=True,
        )

        self.exam.refresh_from_db()
        self.assertEqual(self.exam.status, Exam.Status.DRAFT)
        self.assertContains(response, "unpublished")
        entry = AuditLog.objects.get(action="exam.unpublish")
        self.assertEqual(entry.actor, self.admin)
        self.assertEqual(entry.detail["reason"], "Wrong date on the paper")

    def test_unpublish_action_requires_a_reason(self):
        self.run_action("publish_selected", [self.exam])

        response = self.client.post(
            reverse("admin:exams_exam_audited_unpublish")
            + f"?ids={self.exam.pk}",
            {"reason": "   "},
        )

        self.assertEqual(response.status_code, 200)
        self.assertContains(response, "This field is required.")
        self.exam.refresh_from_db()
        self.assertEqual(self.exam.status, Exam.Status.PUBLISHED)
        self.assertFalse(AuditLog.objects.filter(action="exam.unpublish").exists())

    def test_published_exam_fields_are_read_only(self):
        self.run_action("publish_selected", [self.exam])
        self.exam.refresh_from_db()
        request = RequestFactory().get("/admin/exams/exam/")
        request.user = self.admin
        model_admin = django_admin.site._registry[Exam]

        readonly = model_admin.get_readonly_fields(request, self.exam)

        self.assertIn("title", readonly)
        self.assertIn("start_at", readonly)
        self.assertIn("status", readonly)
        self.assertIn("instructions", readonly)

    def test_unpublished_exam_fields_are_editable(self):
        request = RequestFactory().get("/admin/exams/exam/")
        request.user = self.admin
        model_admin = django_admin.site._registry[Exam]

        readonly = model_admin.get_readonly_fields(request, self.exam)

        self.assertNotIn("title", readonly)
        self.assertNotIn("start_at", readonly)

    def test_question_used_by_a_published_exam_is_frozen(self):
        self.assertFalse(question_is_frozen(self.question))

        self.run_action("publish_selected", [self.exam])

        self.exam.refresh_from_db()
        self.assertTrue(question_is_frozen(self.question))
        self.assertFalse(
            question_is_frozen(
                Question.objects.create(
                    course=self.course,
                    created_by=self.lecturer,
                    qtype=Question.Type.MCQ,
                    text="Unused",
                )
            )
        )

    def exam_form_data(self, **overrides):
        data = {
            "course": self.course.pk,
            "title": self.exam.title,
            "start_at": self.exam.start_at.isoformat(),
            "end_at": self.exam.end_at.isoformat(),
            "duration_minutes": self.exam.duration_minutes,
            "status": self.exam.status,
            "randomize": "on",
            "instructions": "",
            "location_mode": self.exam.location_mode,
            "venue": self.venue.pk,
            "grace_minutes": self.exam.grace_minutes,
            "results_release_at": "",
            "key_salt": "",
            "package_version": 0,
            "package_sha256": "",
            "published_at": "",
        }
        data.update(overrides)
        return data

    def test_change_form_has_qr_and_publish_buttons(self):
        response = self.client.get(
            reverse("admin:exams_exam_change", args=[self.exam.pk])
        )

        self.assertContains(response, "Invigilator QR")
        self.assertContains(
            response, reverse("invigilator-exam-qr", args=[self.exam.pk])
        )
        self.assertContains(response, "Publish exam")
        self.assertContains(
            response, reverse("admin:exams_exam_publish", args=[self.exam.pk])
        )

    def test_published_change_form_hides_publish_button(self):
        self.run_action("publish_selected", [self.exam])
        self.exam.refresh_from_db()

        response = self.client.get(
            reverse("admin:exams_exam_change", args=[self.exam.pk])
        )

        self.assertContains(response, "Invigilator QR")
        self.assertNotContains(response, "Publish exam")
        self.assertNotContains(
            response, reverse("admin:exams_exam_publish", args=[self.exam.pk])
        )

    def test_publish_view_publishes_the_exam(self):
        response = self.client.post(
            reverse("admin:exams_exam_publish", args=[self.exam.pk]),
            follow=True,
        )

        self.exam.refresh_from_db()
        self.assertEqual(self.exam.status, Exam.Status.PUBLISHED)
        self.assertEqual(self.exam.package_version, 1)
        self.assertContains(response, "published as v1")

    def test_publish_view_reports_invalid_exam(self):
        ExamQuestion.objects.all().delete()

        response = self.client.post(
            reverse("admin:exams_exam_publish", args=[self.exam.pk]),
            follow=True,
        )

        self.exam.refresh_from_db()
        self.assertEqual(self.exam.status, Exam.Status.DRAFT)
        self.assertContains(response, "Add at least one question")

    def test_publish_view_requires_post(self):
        response = self.client.get(
            reverse("admin:exams_exam_publish", args=[self.exam.pk])
        )

        self.assertEqual(response.status_code, 405)
        self.exam.refresh_from_db()
        self.assertEqual(self.exam.status, Exam.Status.DRAFT)

    def test_scoped_lecturer_cannot_publish_another_lecturers_exam(self):
        other = User.objects.create_user(
            username="other_lecturer",
            password="x",
            role=User.Role.LECTURER,
            is_staff=True,
        )
        permission = Permission.objects.get(
            content_type__app_label="exams",
            content_type__model="exam",
            codename="change_exam",
        )
        other.user_permissions.add(permission)
        self.client.force_login(other)

        response = self.client.post(
            reverse("admin:exams_exam_publish", args=[self.exam.pk])
        )

        self.assertEqual(response.status_code, 404)
        self.exam.refresh_from_db()
        self.assertEqual(self.exam.status, Exam.Status.DRAFT)

    def test_exam_admin_form_requires_a_venue_for_location_modes(self):
        for mode in (Exam.LocationMode.GEOFENCE, Exam.LocationMode.GEOFENCE_QR):
            with self.subTest(mode=mode):
                form = ExamAdminForm(
                    data=self.exam_form_data(
                        location_mode=mode, venue=""
                    ),
                    instance=self.exam,
                )
                self.assertFalse(form.is_valid())
                self.assertIn("venue", form.errors)
                self.assertIn("needs a venue", form.errors["venue"][0])

    def test_exam_admin_form_allows_no_venue_for_mode_none(self):
        form = ExamAdminForm(
            data=self.exam_form_data(location_mode="NONE", venue=""),
            instance=self.exam,
        )

        self.assertTrue(form.is_valid(), form.errors)

    def test_exam_admin_form_rejects_invalid_venue_geometry(self):
        self.venue.latitude = 95
        self.venue.save(update_fields=["latitude"])
        form = ExamAdminForm(
            data=self.exam_form_data(), instance=self.exam
        )

        self.assertFalse(form.is_valid())
        self.assertIn("venue", form.errors)
        self.assertIn("location is invalid", form.errors["venue"][0])

    def test_venue_admin_has_map_widget(self):
        response = self.client.get(
            reverse("admin:exams_venue_change", args=[self.venue.pk])
        )

        self.assertEqual(response.status_code, 200)
        self.assertContains(response, 'id="venue-map"')
        self.assertContains(response, "leaflet")
        self.assertContains(response, "exams/js/venue-map.js")
        self.assertContains(response, "id_latitude")
        self.assertContains(response, "id_longitude")
        self.assertContains(response, "id_radius_m")

    def test_venue_admin_form_rejects_invalid_geometry(self):
        form = VenueAdminForm(
            data={
                "name": self.venue.name,
                "latitude": "95",
                "longitude": "35.3333",
                "radius_m": "0",
                "wifi_name": "",
                "is_active": "on",
            },
            instance=self.venue,
        )

        self.assertFalse(form.is_valid())
        self.assertIn("latitude", form.errors)
        self.assertIn("radius_m", form.errors)
