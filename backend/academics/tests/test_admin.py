from django.contrib.auth.models import Permission
from django.core.files.uploadedfile import SimpleUploadedFile
from django.test import TestCase
from django.urls import reverse

from academics.models import Course, Enrollment
from accounts.models import User


class BulkEnrollAdminTests(TestCase):
    def setUp(self):
        self.admin = User.objects.create_superuser(
            username="admin", password="admin-pass", email="admin@example.com"
        )
        self.lecturer = User.objects.create_user(
            username="lecturer", role=User.Role.LECTURER
        )
        self.course = Course.objects.create(
            code="CS101", title="Intro", lecturer=self.lecturer
        )
        self.client.force_login(self.admin)

    def test_action_redirects_to_the_upload_page(self):
        response = self.client.post(
            reverse("admin:academics_course_changelist"),
            {
                "action": "bulk_enroll",
                "_selected_action": [str(self.course.pk)],
            },
        )
        self.assertRedirects(
            response,
            reverse("admin:academics_course_bulk_enroll", args=[self.course.pk]),
        )

    def test_action_requires_exactly_one_course(self):
        second = Course.objects.create(
            code="CS102", title="More", lecturer=self.lecturer
        )
        response = self.client.post(
            reverse("admin:academics_course_changelist"),
            {
                "action": "bulk_enroll",
                "_selected_action": [str(self.course.pk), str(second.pk)],
            },
            follow=True,
        )
        self.assertContains(response, "Select exactly one course")

    def test_upload_creates_students_and_shows_passwords_once(self):
        upload = SimpleUploadedFile(
            "students.csv",
            b"student_id,first_name,last_name\nS001,Ada,Lovelace\n",
            content_type="text/csv",
        )
        response = self.client.post(
            reverse("admin:academics_course_bulk_enroll", args=[self.course.pk]),
            {"csv_file": upload},
        )

        self.assertEqual(response.status_code, 200)
        self.assertContains(response, "S001")
        self.assertContains(response, "shown once")
        report = response.context["report"]
        password = report.created_students[0].password
        self.assertTrue(
            User.objects.get(student_id="S001").check_password(password)
        )
        self.assertEqual(Enrollment.objects.count(), 1)

    def test_lecturer_without_course_change_permission_is_denied(self):
        self.client.force_login(self.lecturer)
        self.lecturer.user_permissions.add(
            Permission.objects.get(codename="view_course")
        )
        response = self.client.get(
            reverse("admin:academics_course_bulk_enroll", args=[self.course.pk])
        )
        self.assertEqual(response.status_code, 403)
