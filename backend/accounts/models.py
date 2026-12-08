from django.conf import settings
from django.contrib.auth.models import AbstractUser
from django.db import models


class User(AbstractUser):
    class Role(models.TextChoices):
        STUDENT = "STUDENT", "Student"
        LECTURER = "LECTURER", "Lecturer"
        ADMIN = "ADMIN", "Administrator"

    role = models.CharField(max_length=10, choices=Role.choices, default=Role.STUDENT)
    student_id = models.CharField(max_length=30, unique=True, null=True, blank=True)
    phone = models.CharField(max_length=20, blank=True)
    must_change_password = models.BooleanField(default=False)

    def __str__(self):
        return self.student_id or self.username


class Device(models.Model):
    """A phone or tablet a user has used. New devices need admin approval."""

    user = models.ForeignKey(
        settings.AUTH_USER_MODEL, on_delete=models.CASCADE, related_name="devices"
    )
    device_id = models.CharField(max_length=100)
    label = models.CharField(max_length=100, blank=True)
    approved = models.BooleanField(default=False)
    first_seen_at = models.DateTimeField(auto_now_add=True)
    last_seen_at = models.DateTimeField(auto_now=True)

    class Meta:
        ordering = ["user", "device_id"]
        constraints = [
            models.UniqueConstraint(
                fields=["user", "device_id"], name="uniq_device_per_user"
            )
        ]
        indexes = [models.Index(fields=["user"], name="idx_device_user")]

    def __str__(self):
        return f"{self.user} / {self.device_id}"


class AuditLog(models.Model):
    """Audited admin and invigilator actions (reopen, override, unpublish)."""

    actor = models.ForeignKey(
        settings.AUTH_USER_MODEL,
        on_delete=models.SET_NULL,
        null=True,
        blank=True,
        related_name="audit_entries",
    )
    action = models.CharField(max_length=50)
    target_type = models.CharField(max_length=50)
    target_id = models.CharField(max_length=100, blank=True)
    detail = models.JSONField(default=dict, blank=True)
    at = models.DateTimeField(auto_now_add=True)

    class Meta:
        ordering = ["-at"]
        indexes = [
            models.Index(fields=["target_type", "target_id"], name="idx_audit_target"),
            models.Index(fields=["at"], name="idx_audit_at"),
        ]

    def __str__(self):
        return f"{self.action} {self.target_type}:{self.target_id}"
