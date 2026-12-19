from django.contrib.auth.models import AnonymousUser
from django.core.cache import cache
from django.test import TestCase
from django.urls import reverse
from rest_framework.test import APIRequestFactory
from rest_framework_simplejwt.tokens import AccessToken

from accounts.models import User
from api.permissions import IsLecturer, IsStudent


class LoginTests(TestCase):
    def setUp(self):
        cache.clear()
        self.login_url = reverse("auth-login")
        self.refresh_url = reverse("auth-refresh")
        self.student = User.objects.create_user(
            username="student_S001",
            student_id="S001",
            role=User.Role.STUDENT,
            must_change_password=True,
            password="correct-pass-123",
        )
        self.lecturer = User.objects.create_user(
            username="lecturer",
            role=User.Role.LECTURER,
            password="lect-pass-123",
        )

    def login(self, **payload):
        return self.client.post(self.login_url, payload)

    def test_student_logs_in_with_student_id(self):
        response = self.login(student_id="S001", password="correct-pass-123")

        self.assertEqual(response.status_code, 200)
        body = response.json()
        self.assertIn("access", body)
        self.assertIn("refresh", body)
        self.assertEqual(body["user"]["student_id"], "S001")
        self.assertEqual(body["user"]["role"], "STUDENT")
        self.assertTrue(body["user"]["must_change_password"])

    def test_lecturer_logs_in_with_username(self):
        response = self.login(username="lecturer", password="lect-pass-123")

        self.assertEqual(response.status_code, 200)
        body = response.json()
        self.assertEqual(body["user"]["username"], "lecturer")
        self.assertEqual(body["user"]["role"], "LECTURER")
        self.assertIsNone(body["user"]["student_id"])

    def test_access_token_identifies_the_user(self):
        response = self.login(student_id="S001", password="correct-pass-123")
        token = AccessToken(response.json()["access"])
        self.assertEqual(int(token["user_id"]), self.student.pk)

    def test_login_updates_last_login(self):
        self.login(student_id="S001", password="correct-pass-123")
        self.student.refresh_from_db()
        self.assertIsNotNone(self.student.last_login)

    def test_wrong_password_is_generic(self):
        response = self.login(student_id="S001", password="wrong")

        self.assertEqual(response.status_code, 401)
        self.assertEqual(response.json(), {"detail": "Invalid credentials."})
        self.assertNotIn("access", response.json())

    def test_inactive_user_cannot_log_in(self):
        self.student.is_active = False
        self.student.save(update_fields=["is_active"])

        response = self.login(student_id="S001", password="correct-pass-123")
        self.assertEqual(response.status_code, 401)
        self.assertEqual(response.json(), {"detail": "Invalid credentials."})

    def test_unknown_student_id_is_generic(self):
        response = self.login(student_id="NOPE", password="correct-pass-123")
        self.assertEqual(response.status_code, 401)
        self.assertEqual(response.json(), {"detail": "Invalid credentials."})

    def test_lecturer_student_id_cannot_be_used_as_a_student_login(self):
        User.objects.create_user(
            username="lect2",
            student_id="L001",
            role=User.Role.LECTURER,
            password="lect-pass-123",
        )
        response = self.login(student_id="L001", password="lect-pass-123")
        self.assertEqual(response.status_code, 401)

    def test_missing_identifier_is_rejected(self):
        response = self.login(password="correct-pass-123")
        self.assertEqual(response.status_code, 400)

    def test_both_identifiers_are_rejected(self):
        response = self.login(
            student_id="S001", username="lecturer", password="correct-pass-123"
        )
        self.assertEqual(response.status_code, 400)

    def test_refresh_returns_a_new_access_token(self):
        login = self.login(student_id="S001", password="correct-pass-123").json()
        response = self.client.post(
            self.refresh_url, {"refresh": login["refresh"]}
        )

        self.assertEqual(response.status_code, 200)
        self.assertIn("access", response.json())
        self.assertEqual(
            int(AccessToken(response.json()["access"])["user_id"]),
            self.student.pk,
        )

    def test_invalid_refresh_token_is_rejected(self):
        response = self.client.post(self.refresh_url, {"refresh": "not-a-token"})
        self.assertEqual(response.status_code, 401)

    def test_login_is_throttled_per_ip(self):
        for attempt in range(10):
            response = self.login(student_id="S001", password="wrong")
            self.assertEqual(response.status_code, 401, f"attempt {attempt + 1}")

        response = self.login(student_id="S001", password="wrong")
        self.assertEqual(response.status_code, 429)

    def test_login_throttle_ignores_spoofed_forwarded_for(self):
        for attempt in range(10):
            response = self.client.post(
                self.login_url,
                {"student_id": "S001", "password": "wrong"},
                HTTP_X_FORWARDED_FOR=f"203.0.113.{attempt}",
            )
            self.assertEqual(response.status_code, 401, f"attempt {attempt + 1}")

        response = self.client.post(
            self.login_url,
            {"student_id": "S001", "password": "wrong"},
            HTTP_X_FORWARDED_FOR="203.0.113.200",
        )
        self.assertEqual(response.status_code, 429)


class PermissionTests(TestCase):
    def setUp(self):
        self.factory = APIRequestFactory()
        self.student = User(
            username="student", student_id="S001", role=User.Role.STUDENT
        )
        self.lecturer = User(username="lecturer", role=User.Role.LECTURER)

    def request_for(self, user):
        request = self.factory.get("/")
        request.user = user
        return request

    def test_student_permission(self):
        request = self.request_for(self.student)
        self.assertTrue(IsStudent().has_permission(request, None))
        self.assertFalse(IsLecturer().has_permission(request, None))

    def test_lecturer_permission(self):
        request = self.request_for(self.lecturer)
        self.assertTrue(IsLecturer().has_permission(request, None))
        self.assertFalse(IsStudent().has_permission(request, None))

    def test_anonymous_has_neither_role(self):
        request = self.request_for(AnonymousUser())
        self.assertFalse(IsStudent().has_permission(request, None))
        self.assertFalse(IsLecturer().has_permission(request, None))
