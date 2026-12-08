from datetime import timedelta

from django.contrib.auth.models import Permission
from django.test import TestCase
from django.urls import reverse
from django.utils import timezone

from academics.models import Course
from accounts.models import User
from exams.models import Exam, Question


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
