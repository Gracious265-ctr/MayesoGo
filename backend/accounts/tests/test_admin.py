from django.contrib import admin as django_admin
from django.db import connection
from django.test import RequestFactory, TestCase
from django.test.utils import CaptureQueriesContext
from django.urls import reverse

from accounts.models import AuditLog, Device, User


class AuditedDeviceAdminTests(TestCase):
    def setUp(self):
        self.admin = User.objects.create_superuser(
            username="admin", password="x", email="admin@example.com"
        )
        self.student = User.objects.create_user(
            username="student_S001",
            student_id="S001",
            password="x",
            role=User.Role.STUDENT,
        )
        self.device = Device.objects.create(
            user=self.student, device_id="device-1", label="Phone", approved=False
        )
        self.client.force_login(self.admin)

    def run_action(self):
        return self.client.post(
            reverse("admin:accounts_device_changelist"),
            {
                "action": "approve_reset",
                "_selected_action": [str(self.device.pk)],
            },
        )

    def audited_url(self):
        return (
            reverse("admin:accounts_device_audited_approve")
            + f"?ids={self.device.pk}"
        )

    def test_approve_reset_action_goes_to_reason_form_then_approves(self):
        response = self.run_action()

        self.assertRedirects(
            response, self.audited_url(), fetch_redirect_response=False
        )
        self.device.refresh_from_db()
        self.assertFalse(self.device.approved)

        response = self.client.get(self.audited_url())
        self.assertEqual(response.status_code, 200)
        self.assertContains(response, "Approve device resets (audited)")
        self.assertContains(response, "device-1")

        response = self.client.post(
            self.audited_url(),
            {"reason": "Identity checked at the desk"},
            follow=True,
        )

        self.device.refresh_from_db()
        self.assertTrue(self.device.approved)
        self.assertContains(response, "Approved 1 device reset(s)")
        entry = AuditLog.objects.get(action="device.approve_reset")
        self.assertEqual(entry.actor, self.admin)
        self.assertEqual(entry.detail["reason"], "Identity checked at the desk")

    def test_approve_reset_requires_a_reason(self):
        response = self.client.post(self.audited_url(), {"reason": "  "})

        self.assertEqual(response.status_code, 200)
        self.assertContains(response, "This field is required.")
        self.device.refresh_from_db()
        self.assertFalse(self.device.approved)
        self.assertFalse(
            AuditLog.objects.filter(action="device.approve_reset").exists()
        )

    def test_audit_log_is_read_only_in_admin(self):
        request = RequestFactory().get("/admin/accounts/auditlog/")
        request.user = self.admin
        model_admin = django_admin.site._registry[AuditLog]

        self.assertFalse(model_admin.has_add_permission(request))
        self.assertFalse(model_admin.has_change_permission(request))
        self.assertFalse(model_admin.has_delete_permission(request))
        self.assertEqual(
            list(model_admin.get_readonly_fields(request)),
            [field.name for field in AuditLog._meta.fields],
        )

    def test_audit_log_change_post_is_forbidden(self):
        entry = AuditLog.objects.create(
            actor=self.admin,
            action="device.approve_reset",
            target_type="device",
            target_id=str(self.device.pk),
        )

        response = self.client.post(
            reverse("admin:accounts_auditlog_change", args=[entry.pk]),
            {"action": "tampered"},
        )

        self.assertEqual(response.status_code, 403)
        entry.refresh_from_db()
        self.assertEqual(entry.action, "device.approve_reset")

    def test_audit_log_changelist_does_not_n_plus_one_actors(self):
        AuditLog.objects.create(
            actor=self.admin, action="test.one", target_type="device"
        )
        self.client.force_login(self.admin)
        url = reverse("admin:accounts_auditlog_changelist")

        with CaptureQueriesContext(connection) as first:
            response = self.client.get(url)
        self.assertEqual(response.status_code, 200)

        for index in range(5):
            actor = User.objects.create_user(
                username=f"other{index}", password="x"
            )
            AuditLog.objects.create(
                actor=actor,
                action="test.many",
                target_type="device",
                target_id=str(index),
            )

        with CaptureQueriesContext(connection) as second:
            response = self.client.get(url)
        self.assertEqual(response.status_code, 200)
        self.assertEqual(len(second.captured_queries), len(first.captured_queries))
