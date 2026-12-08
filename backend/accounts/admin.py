from django.contrib import admin
from django.contrib.auth.admin import UserAdmin as DjangoUserAdmin

from accounts.models import AuditLog, Device, User


@admin.register(User)
class UserAdmin(DjangoUserAdmin):
    fieldsets = DjangoUserAdmin.fieldsets + (
        (
            "MayesoGo",
            {"fields": ("role", "student_id", "phone", "must_change_password")},
        ),
    )
    add_fieldsets = DjangoUserAdmin.add_fieldsets + (
        (
            "MayesoGo",
            {"fields": ("role", "student_id", "phone", "must_change_password")},
        ),
    )
    list_display = (
        "username",
        "student_id",
        "first_name",
        "last_name",
        "role",
        "is_active",
        "is_staff",
    )
    list_filter = ("role", "is_staff", "is_superuser", "is_active")
    search_fields = (
        "username",
        "student_id",
        "first_name",
        "last_name",
        "email",
        "phone",
    )


@admin.register(Device)
class DeviceAdmin(admin.ModelAdmin):
    list_display = ("user", "device_id", "label", "approved", "last_seen_at")
    list_filter = ("approved",)
    search_fields = ("device_id", "label", "user__student_id", "user__username")
    raw_id_fields = ("user",)
    list_select_related = ("user",)
    date_hierarchy = "first_seen_at"


@admin.register(AuditLog)
class AuditLogAdmin(admin.ModelAdmin):
    list_display = ("at", "action", "actor", "target_type", "target_id")
    list_filter = ("action", "target_type")
    search_fields = ("action", "target_type", "target_id", "actor__username")
    raw_id_fields = ("actor",)
    date_hierarchy = "at"
    readonly_fields = [field.name for field in AuditLog._meta.fields]

    def has_add_permission(self, request):
        return False

    def has_change_permission(self, request, obj=None):
        return False

    def has_delete_permission(self, request, obj=None):
        return False
