from django.core.exceptions import ValidationError
from django.test import TestCase

from accounts.models import AuditLog, Device, User
from accounts.services.devices import approve_device_reset


class DeviceApprovalServiceTests(TestCase):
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

    def test_approve_device_reset_sets_approved_and_logs_reason(self):
        approved = approve_device_reset(
            self.device,
            actor=self.admin,
            reason="  factory reset completed  ",
        )

        self.device.refresh_from_db()
        self.assertTrue(approved.approved)
        self.assertTrue(self.device.approved)

        entry = AuditLog.objects.get(action="device.approve_reset")
        self.assertEqual(entry.actor, self.admin)
        self.assertEqual(entry.target_type, "device")
        self.assertEqual(entry.target_id, str(self.device.pk))
        self.assertEqual(entry.detail["reason"], "factory reset completed")
        self.assertEqual(entry.detail["device_id"], "device-1")
        self.assertEqual(entry.detail["user_id"], str(self.student.pk))
        self.assertEqual(entry.detail["student_id"], "S001")
        self.assertFalse(entry.detail["previous_approved"])

    def test_approve_device_reset_requires_a_reason(self):
        with self.assertRaises(ValidationError):
            approve_device_reset(
                self.device, actor=self.admin, reason="   "
            )

        self.device.refresh_from_db()
        self.assertFalse(self.device.approved)
        self.assertFalse(
            AuditLog.objects.filter(action="device.approve_reset").exists()
        )
