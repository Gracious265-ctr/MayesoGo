from django.db import IntegrityError, transaction
from django.test import TestCase

from accounts.models import AuditLog, Device, User


class UserModelTests(TestCase):
    def test_user_is_identified_by_student_id_when_present(self):
        user = User.objects.create_user(
            username="s1", password="x", student_id="S001", role=User.Role.STUDENT
        )
        self.assertEqual(str(user), "S001")

    def test_student_id_is_unique_when_set(self):
        User.objects.create_user(username="s1", student_id="S001")
        with self.assertRaises(IntegrityError), transaction.atomic():
            User.objects.create_user(username="s2", student_id="S001")

    def test_several_users_may_have_no_student_id(self):
        User.objects.create_user(username="lecturer1", role=User.Role.LECTURER)
        User.objects.create_user(username="lecturer2", role=User.Role.LECTURER)
        self.assertEqual(User.objects.filter(student_id__isnull=True).count(), 2)

    def test_must_change_password_defaults_to_false(self):
        user = User.objects.create_user(username="s1", student_id="S001")
        self.assertFalse(user.must_change_password)

    def test_bound_device_field_was_removed(self):
        self.assertFalse(hasattr(User, "bound_device_id"))


class DeviceModelTests(TestCase):
    def setUp(self):
        self.user = User.objects.create_user(username="s1", student_id="S001")

    def test_same_device_cannot_be_registered_twice_for_one_user(self):
        Device.objects.create(user=self.user, device_id="phone-1")
        with self.assertRaises(IntegrityError), transaction.atomic():
            Device.objects.create(user=self.user, device_id="phone-1")

    def test_new_devices_start_unapproved(self):
        device = Device.objects.create(user=self.user, device_id="phone-1")
        self.assertFalse(device.approved)


class AuditLogModelTests(TestCase):
    def test_detail_defaults_to_an_empty_dict(self):
        entry = AuditLog.objects.create(
            action="PUBLISH", target_type="exam", target_id="1"
        )
        self.assertEqual(entry.detail, {})
