from django.contrib import admin, messages
from django.contrib.auth.admin import UserAdmin as DjangoUserAdmin
from django.core.exceptions import PermissionDenied, ValidationError
from django.http import HttpResponseRedirect
from django.shortcuts import redirect, render
from django.urls import path, reverse

from accounts.forms import ReasonForm
from accounts.models import AuditLog, Device, User
from accounts.services.devices import approve_device_reset


def _query_ids(request):
    return [
        part.strip()
        for part in request.GET.get("ids", "").split(",")
        if part.strip()
    ]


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
    actions = ("approve_reset",)

    def get_urls(self):
        custom = [
            path(
                "audited-approve/",
                self.admin_site.admin_view(self.audited_approve_view),
                name="accounts_device_audited_approve",
            )
        ]
        return custom + super().get_urls()

    @admin.action(description="Approve device resets (audited)")
    def approve_reset(self, request, queryset):
        ids = list(queryset.values_list("pk", flat=True))
        if not ids:
            self.message_user(
                request, "Select at least one device.", messages.ERROR
            )
            return None
        query = ",".join(str(pk) for pk in ids)
        return HttpResponseRedirect(
            f"{reverse('admin:accounts_device_audited_approve')}?ids={query}"
        )

    def audited_approve_view(self, request):
        changelist = "admin:accounts_device_changelist"
        ids = _query_ids(request)
        if not ids:
            self.message_user(
                request, "Select at least one device.", messages.ERROR
            )
            return redirect(changelist)
        if not self.has_change_permission(request):
            raise PermissionDenied
        try:
            devices = list(
                self.get_queryset(request)
                .filter(pk__in=ids)
                .select_related("user")
                .order_by("user__username", "device_id", "pk")
            )
        except (TypeError, ValueError, ValidationError):
            devices = []
        if not devices:
            self.message_user(
                request, "No matching devices were found.", messages.ERROR
            )
            return redirect(changelist)

        form = ReasonForm(request.POST or None)
        if request.method == "POST" and form.is_valid():
            reason = form.cleaned_data["reason"]
            updated = 0
            for device in devices:
                if not self.has_change_permission(request, device):
                    raise PermissionDenied
                try:
                    approve_device_reset(
                        device, actor=request.user, reason=reason
                    )
                except ValidationError as exc:
                    self.message_user(
                        request,
                        f"{device}: {' '.join(exc.messages)}",
                        messages.ERROR,
                    )
                else:
                    updated += 1
            if updated:
                self.message_user(
                    request,
                    f"Approved {updated} device reset(s).",
                    messages.SUCCESS,
                )
            return redirect(changelist)

        context = {
            **self.admin_site.each_context(request),
            "opts": self.model._meta,
            "title": "Approve device resets (audited)",
            "devices": devices,
            "form": form,
            "cancel_url": reverse(changelist),
        }
        return render(
            request, "admin/accounts/device/audited_approve.html", context
        )


@admin.register(AuditLog)
class AuditLogAdmin(admin.ModelAdmin):
    list_display = ("at", "action", "actor", "target_type", "target_id")
    list_filter = ("action", "target_type")
    search_fields = ("action", "target_type", "target_id", "actor__username")
    raw_id_fields = ("actor",)
    list_select_related = ("actor",)
    date_hierarchy = "at"
    readonly_fields = [field.name for field in AuditLog._meta.fields]

    def has_add_permission(self, request):
        return False

    def has_change_permission(self, request, obj=None):
        return False

    def has_delete_permission(self, request, obj=None):
        return False
