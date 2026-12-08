from django.contrib import admin

from accounts.models import User
from config.admin_scoping import LecturerScopedAdminMixin
from exams.models import (
    Answer,
    Exam,
    ExamInvigilator,
    ExamQuestion,
    ExamSession,
    ExamSnapshot,
    Option,
    Question,
    Result,
    SessionEvent,
    Venue,
)


class OptionInline(admin.TabularInline):
    model = Option
    extra = 1
    fields = ("text", "is_correct", "position")


@admin.register(Question)
class QuestionAdmin(LecturerScopedAdminMixin, admin.ModelAdmin):
    lecturer_filter = "course__lecturer"
    list_display = ("short_text", "course", "qtype", "marks", "difficulty", "topic")
    list_filter = ("qtype", "course", "difficulty")
    search_fields = ("text", "topic", "course__code", "course__title")
    list_select_related = ("course",)
    inlines = (OptionInline,)

    @admin.display(description="Question")
    def short_text(self, obj):
        return obj.text[:70]

    def save_model(self, request, obj, form, change):
        if not change:
            obj.created_by = request.user
        super().save_model(request, obj, form, change)


class ExamQuestionInline(admin.TabularInline):
    model = ExamQuestion
    extra = 0
    fields = ("question", "position", "marks")
    raw_id_fields = ("question",)
    ordering = ("position",)

    def formfield_for_foreignkey(self, db_field, request, **kwargs):
        user = request.user
        if (
            db_field.name == "question"
            and not user.is_superuser
            and getattr(user, "role", None) == User.Role.LECTURER
        ):
            kwargs["queryset"] = Question.objects.filter(course__lecturer=user)
        return super().formfield_for_foreignkey(db_field, request, **kwargs)


@admin.register(Exam)
class ExamAdmin(LecturerScopedAdminMixin, admin.ModelAdmin):
    lecturer_filter = "course__lecturer"
    list_display = (
        "title",
        "course",
        "start_at",
        "end_at",
        "status",
        "package_version",
        "venue",
    )
    list_filter = ("status", "location_mode", "course")
    search_fields = ("title", "course__code", "course__title", "venue__name")
    list_select_related = ("course", "venue")
    date_hierarchy = "start_at"
    raw_id_fields = ("venue",)
    inlines = (ExamQuestionInline,)
    readonly_fields = (
        "key_salt",
        "package_version",
        "package_sha256",
        "published_at",
    )
    fieldsets = (
        (
            None,
            {
                "fields": (
                    "course",
                    "title",
                    "start_at",
                    "end_at",
                    "duration_minutes",
                    "status",
                    "randomize",
                )
            },
        ),
        (
            "Location",
            {
                "fields": (
                    "location_mode",
                    "venue",
                    "grace_minutes",
                    "results_release_at",
                )
            },
        ),
        (
            "Package (set by publishing)",
            {"fields": ("key_salt", "package_version", "package_sha256", "published_at")},
        ),
    )


class AnswerInline(admin.TabularInline):
    model = Answer
    extra = 0
    can_delete = False
    fields = ("question", "selection", "text", "answered_at", "revision", "marks_awarded")
    readonly_fields = fields

    def has_add_permission(self, request, obj=None):
        return False

    def has_change_permission(self, request, obj=None):
        return False


class SessionEventInline(admin.TabularInline):
    model = SessionEvent
    extra = 0
    can_delete = False
    fields = (
        "seq",
        "event_type",
        "occurred_at",
        "lat",
        "lng",
        "accuracy_m",
        "is_mock",
        "inside_area",
    )
    readonly_fields = fields
    ordering = ("seq",)

    def has_add_permission(self, request, obj=None):
        return False

    def has_change_permission(self, request, obj=None):
        return False


@admin.register(ExamSession)
class ExamSessionAdmin(LecturerScopedAdminMixin, admin.ModelAdmin):
    lecturer_filter = "exam__course__lecturer"
    list_display = (
        "id",
        "exam",
        "student",
        "status",
        "started_at",
        "submitted_at",
        "synced_at",
        "late",
        "time_anomaly",
    )
    list_filter = ("status", "late", "time_anomaly")
    search_fields = (
        "student__student_id",
        "student__username",
        "exam__title",
        "exam__course__code",
    )
    raw_id_fields = ("exam", "student")
    list_select_related = ("exam", "student")
    date_hierarchy = "started_at"
    inlines = (AnswerInline, SessionEventInline)

    def has_add_permission(self, request):
        return False

    def has_delete_permission(self, request, obj=None):
        return False

    def formfield_for_foreignkey(self, db_field, request, **kwargs):
        if db_field.name == "student" and self.is_scoped_lecturer(request):
            kwargs["queryset"] = User.objects.filter(
                enrollments__course__lecturer=request.user
            ).distinct()
        return super().formfield_for_foreignkey(db_field, request, **kwargs)


@admin.register(Result)
class ResultAdmin(LecturerScopedAdminMixin, admin.ModelAdmin):
    lecturer_filter = "session__exam__course__lecturer"
    list_display = (
        "session",
        "student",
        "score",
        "total",
        "needs_manual_marking",
        "released",
        "graded_by",
        "graded_at",
    )
    list_filter = ("released", "needs_manual_marking")
    search_fields = (
        "session__student__student_id",
        "session__student__username",
        "session__exam__title",
        "session__exam__course__code",
    )
    raw_id_fields = ("session", "graded_by")
    list_select_related = ("session__student", "session__exam", "graded_by")

    def has_add_permission(self, request):
        return False

    def has_delete_permission(self, request, obj=None):
        return False

    @admin.display(description="Student")
    def student(self, obj):
        return obj.session.student


@admin.register(Venue)
class VenueAdmin(admin.ModelAdmin):
    list_display = ("name", "latitude", "longitude", "radius_m", "is_active")
    list_filter = ("is_active",)
    search_fields = ("name", "wifi_name")


@admin.register(ExamSnapshot)
class ExamSnapshotAdmin(LecturerScopedAdminMixin, admin.ModelAdmin):
    lecturer_filter = "exam__course__lecturer"
    list_display = ("exam", "package_version", "created_at")
    search_fields = ("exam__title", "exam__course__code")
    raw_id_fields = ("exam",)
    list_select_related = ("exam",)
    readonly_fields = ("exam", "package_version", "snapshot", "created_at")

    def has_add_permission(self, request):
        return False

    def has_change_permission(self, request, obj=None):
        return False

    def has_delete_permission(self, request, obj=None):
        return False


@admin.register(ExamInvigilator)
class ExamInvigilatorAdmin(LecturerScopedAdminMixin, admin.ModelAdmin):
    lecturer_filter = "exam__course__lecturer"
    list_display = ("exam", "user", "venue")
    list_filter = ("venue",)
    search_fields = (
        "exam__title",
        "exam__course__code",
        "user__username",
        "user__student_id",
    )
    raw_id_fields = ("exam", "user", "venue")
    list_select_related = ("exam", "user", "venue")
