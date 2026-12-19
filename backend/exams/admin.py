from django.contrib import admin, messages
from django.core.exceptions import PermissionDenied, ValidationError
from django.db import transaction
from django.http import HttpResponse, HttpResponseNotAllowed, HttpResponseRedirect
from django.shortcuts import get_object_or_404, redirect, render
from django.urls import path, reverse
from django.utils import timezone
from django.utils.text import slugify

from accounts.forms import ReasonForm
from accounts.models import AuditLog, User
from config.admin_scoping import LecturerScopedAdminMixin
from exams.forms import (
    ExamAdminForm,
    SessionOverrideForm,
    VenueAdminForm,
    WrittenMarkingForm,
)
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
from exams.services.exports import (
    build_activity_excel,
    build_results_excel,
    build_results_pdf,
)
from exams.services.marking import MarkingError, mark_session, written_answers
from exams.services.overrides import extend_session_time, reopen_session
from exams.services.publishing import publish_exam, unpublish_exam


def _query_ids(request):
    return [
        part.strip()
        for part in request.GET.get("ids", "").split(",")
        if part.strip()
    ]


def _redirect_to_audited_form(url_name, ids, *args):
    query = ",".join(str(pk) for pk in ids)
    return HttpResponseRedirect(f"{reverse(url_name, args=args)}?ids={query}")


def question_is_frozen(question) -> bool:
    """True when a published exam uses this question, so it must not change."""
    return (
        question is not None
        and question.examquestion_set.filter(
            exam__status=Exam.Status.PUBLISHED
        ).exists()
    )


class OptionInline(admin.TabularInline):
    model = Option
    extra = 1
    fields = ("text", "is_correct", "position")

    def has_add_permission(self, request, obj=None):
        if question_is_frozen(obj):
            return False
        return super().has_add_permission(request, obj)

    def has_change_permission(self, request, obj=None):
        if question_is_frozen(obj):
            return False
        return super().has_change_permission(request, obj)

    def has_delete_permission(self, request, obj=None):
        if question_is_frozen(obj):
            return False
        return super().has_delete_permission(request, obj)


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

    def get_readonly_fields(self, request, obj=None):
        if question_is_frozen(obj):
            return [field.name for field in self.model._meta.fields]
        return self.readonly_fields

    def has_delete_permission(self, request, obj=None):
        if question_is_frozen(obj):
            return False
        return super().has_delete_permission(request, obj)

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

    def has_add_permission(self, request, obj=None):
        if obj is not None and obj.status == Exam.Status.PUBLISHED:
            return False
        return super().has_add_permission(request, obj)

    def has_change_permission(self, request, obj=None):
        if obj is not None and obj.status == Exam.Status.PUBLISHED:
            return False
        return super().has_change_permission(request, obj)

    def has_delete_permission(self, request, obj=None):
        if obj is not None and obj.status == Exam.Status.PUBLISHED:
            return False
        return super().has_delete_permission(request, obj)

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
    form = ExamAdminForm
    lecturer_filter = "course__lecturer"
    list_display = (
        "title",
        "course",
        "start_at",
        "end_at",
        "status",
        "package_version",
        "package_sha256",
        "venue",
    )
    list_filter = ("status", "location_mode", "course")
    search_fields = ("title", "course__code", "course__title", "venue__name")
    list_select_related = ("course", "venue")
    date_hierarchy = "start_at"
    raw_id_fields = ("venue",)
    inlines = (ExamQuestionInline,)
    actions = (
        "publish_selected",
        "unpublish_selected",
        "export_results_excel",
        "export_results_pdf",
        "export_activity_excel",
    )
    change_form_template = "admin/exams/exam/change_form.html"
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
                    "instructions",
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

    def get_urls(self):
        custom = [
            path(
                "<path:object_id>/publish/",
                self.admin_site.admin_view(self.publish_view),
                name="exams_exam_publish",
            ),
            path(
                "audited-unpublish/",
                self.admin_site.admin_view(self.audited_unpublish_view),
                name="exams_exam_audited_unpublish",
            ),
        ]
        return custom + super().get_urls()

    def audited_unpublish_view(self, request):
        ids = _query_ids(request)
        changelist = "admin:exams_exam_changelist"
        if not ids:
            self.message_user(
                request, "Select at least one exam to unpublish.", messages.ERROR
            )
            return redirect(changelist)
        if not self.has_change_permission(request):
            raise PermissionDenied
        try:
            exams = list(
                self.get_queryset(request)
                .filter(pk__in=ids)
                .select_related("course")
                .order_by("pk")
            )
        except (TypeError, ValueError, ValidationError):
            exams = []
        if not exams:
            self.message_user(
                request, "No matching exams were found.", messages.ERROR
            )
            return redirect(changelist)

        form = ReasonForm(request.POST or None)
        if request.method == "POST" and form.is_valid():
            reason = form.cleaned_data["reason"]
            for exam in exams:
                if not self.has_change_permission(request, exam):
                    raise PermissionDenied
                try:
                    unpublish_exam(exam, actor=request.user, reason=reason)
                except ValidationError as exc:
                    self.message_user(
                        request,
                        f"{exam}: {' '.join(exc.messages)}",
                        messages.ERROR,
                    )
                else:
                    self.message_user(
                        request,
                        f"{exam} unpublished. Its content can be edited again.",
                        messages.WARNING,
                    )
            return redirect(changelist)

        context = {
            **self.admin_site.each_context(request),
            "opts": self.model._meta,
            "title": "Unpublish selected exams (audited)",
            "exams": exams,
            "form": form,
            "cancel_url": reverse(changelist),
        }
        return render(
            request, "admin/exams/audited_exam_unpublish.html", context
        )

    def get_readonly_fields(self, request, obj=None):
        fields = list(super().get_readonly_fields(request, obj))
        if obj is not None and obj.status == Exam.Status.PUBLISHED:
            fields += [
                field.name
                for field in self.model._meta.fields
                if field.name not in fields
            ]
        return fields

    def has_delete_permission(self, request, obj=None):
        if obj is not None and obj.status == Exam.Status.PUBLISHED:
            return False
        return super().has_delete_permission(request, obj)

    def publish_view(self, request, object_id):
        if request.method != "POST":
            return HttpResponseNotAllowed(["POST"])
        exam = get_object_or_404(self.get_queryset(request), pk=object_id)
        if not self.has_change_permission(request, exam):
            raise PermissionDenied
        change_url = reverse("admin:exams_exam_change", args=[exam.pk])
        try:
            snapshot = publish_exam(exam, actor=request.user)
        except ValidationError as exc:
            self.message_user(
                request,
                f"{exam}: {' '.join(exc.messages)}",
                messages.ERROR,
            )
        else:
            self.message_user(
                request,
                f"{exam} published as v{snapshot.package_version}.",
                messages.SUCCESS,
            )
        return redirect(change_url)

    @admin.action(description="Export results as Excel")
    def export_results_excel(self, request, queryset):
        exam = self._single_exam_for_export(request, queryset)
        if exam is None:
            return None
        return self._download_response(
            build_results_excel(exam),
            self._export_filename(exam, "results", ".xlsx"),
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
        )

    @admin.action(description="Export results as PDF")
    def export_results_pdf(self, request, queryset):
        exam = self._single_exam_for_export(request, queryset)
        if exam is None:
            return None
        return self._download_response(
            build_results_pdf(exam),
            self._export_filename(exam, "results", ".pdf"),
            "application/pdf",
        )

    @admin.action(description="Export activity report as Excel")
    def export_activity_excel(self, request, queryset):
        exam = self._single_exam_for_export(request, queryset)
        if exam is None:
            return None
        return self._download_response(
            build_activity_excel(exam),
            self._export_filename(exam, "activity", ".xlsx"),
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
        )

    def _single_exam_for_export(self, request, queryset):
        if queryset.count() != 1:
            self.message_user(
                request,
                "Select exactly one exam to export.",
                messages.ERROR,
            )
            return None
        return queryset.select_related("course").first()

    def _export_filename(self, exam, prefix, extension):
        code = slugify(exam.course.code) or "exam"
        return f"{prefix}-{code}-{exam.pk}{extension}"

    def _download_response(self, content, filename, content_type):
        response = HttpResponse(content, content_type=content_type)
        response["Content-Disposition"] = (
            f'attachment; filename="{filename}"'
        )
        return response

    @admin.action(description="Publish selected exams")
    def publish_selected(self, request, queryset):
        for exam in queryset:
            try:
                snapshot = publish_exam(exam, actor=request.user)
            except ValidationError as exc:
                self.message_user(
                    request,
                    f"{exam}: {' '.join(exc.messages)}",
                    messages.ERROR,
                )
            else:
                self.message_user(
                    request,
                    f"{exam} published as v{snapshot.package_version}.",
                    messages.SUCCESS,
                )

    @admin.action(description="Unpublish selected exams (audited)")
    def unpublish_selected(self, request, queryset):
        ids = list(queryset.values_list("pk", flat=True))
        if not ids:
            self.message_user(
                request, "Select at least one exam to unpublish.", messages.ERROR
            )
            return None
        return _redirect_to_audited_form(
            "admin:exams_exam_audited_unpublish", ids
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
    list_select_related = ("exam__course", "student")
    date_hierarchy = "started_at"
    inlines = (AnswerInline, SessionEventInline)
    change_form_template = "admin/exams/examsession/change_form.html"
    actions = ("reopen_selected", "extend_time_selected")

    def has_add_permission(self, request):
        return False

    def has_delete_permission(self, request, obj=None):
        return False

    def get_urls(self):
        custom = [
            path(
                "<path:object_id>/grade/",
                self.admin_site.admin_view(self.grade_view),
                name="exams_examsession_grade",
            ),
            path(
                "audited-action/<str:operation>/",
                self.admin_site.admin_view(self.audited_action_view),
                name="exams_examsession_audited_action",
            ),
        ]
        return custom + super().get_urls()

    @admin.action(description="Reopen selected sessions (audited)")
    def reopen_selected(self, request, queryset):
        return self._redirect_to_audited_sessions(request, queryset, "reopen")

    @admin.action(description="Extend time on selected sessions (audited)")
    def extend_time_selected(self, request, queryset):
        return self._redirect_to_audited_sessions(request, queryset, "extend")

    def _redirect_to_audited_sessions(self, request, queryset, operation):
        ids = list(queryset.values_list("pk", flat=True))
        if not ids:
            self.message_user(
                request, "Select at least one session.", messages.ERROR
            )
            return None
        return _redirect_to_audited_form(
            "admin:exams_examsession_audited_action", ids, operation
        )

    def audited_action_view(self, request, operation):
        changelist = "admin:exams_examsession_changelist"
        if operation == "reopen":
            title = "Reopen selected sessions (audited)"
            description = (
                "Set submitted sessions back to in progress and add extra "
                "minutes to their timers. The previous state is recorded in "
                "the audit log."
            )
            submit_label = "Reopen sessions"
        elif operation == "extend":
            title = "Extend time on selected sessions (audited)"
            description = (
                "Add extra minutes to the selected session timers without "
                "changing their status."
            )
            submit_label = "Extend time"
        else:
            self.message_user(
                request, "Unknown session action.", messages.ERROR
            )
            return redirect(changelist)

        ids = _query_ids(request)
        if not ids:
            self.message_user(
                request, "Select at least one session.", messages.ERROR
            )
            return redirect(changelist)
        if not self.has_change_permission(request):
            raise PermissionDenied
        try:
            sessions = list(
                self.get_queryset(request)
                .filter(pk__in=ids)
                .select_related("student", "exam__course")
                .order_by("student__student_id", "student__username", "pk")
            )
        except (TypeError, ValueError, ValidationError):
            sessions = []
        if not sessions:
            self.message_user(
                request, "No matching sessions were found.", messages.ERROR
            )
            return redirect(changelist)

        form = SessionOverrideForm(request.POST or None)
        if request.method == "POST" and form.is_valid():
            reason = form.cleaned_data["reason"]
            extra_minutes = form.cleaned_data["extra_minutes"]
            updated = 0
            for session in sessions:
                if not self.has_change_permission(request, session):
                    raise PermissionDenied
                try:
                    if operation == "reopen":
                        reopen_session(
                            session,
                            actor=request.user,
                            reason=reason,
                            extra_minutes=extra_minutes,
                        )
                    else:
                        extend_session_time(
                            session,
                            actor=request.user,
                            reason=reason,
                            extra_minutes=extra_minutes,
                        )
                except ValidationError as exc:
                    self.message_user(
                        request,
                        f"{session}: {' '.join(exc.messages)}",
                        messages.ERROR,
                    )
                else:
                    updated += 1
            if updated:
                if operation == "reopen":
                    self.message_user(
                        request,
                        f"Reopened {updated} session(s) with "
                        f"{extra_minutes} extra minute(s).",
                        messages.SUCCESS,
                    )
                else:
                    self.message_user(
                        request,
                        f"Extended time on {updated} session(s) by "
                        f"{extra_minutes} minute(s).",
                        messages.SUCCESS,
                    )
            return redirect(changelist)

        context = {
            **self.admin_site.each_context(request),
            "opts": self.model._meta,
            "title": title,
            "description": description,
            "sessions": sessions,
            "form": form,
            "submit_label": submit_label,
            "cancel_url": reverse(changelist),
        }
        return render(
            request, "admin/exams/audited_session_action.html", context
        )

    def grade_view(self, request, object_id):
        session = get_object_or_404(
            self.get_queryset(request).select_related(
                "exam", "exam__course", "student"
            ),
            pk=object_id,
        )
        if not self.has_change_permission(request, session):
            raise PermissionDenied

        change_url = reverse(
            "admin:exams_examsession_change", args=[session.pk]
        )
        if session.status == ExamSession.Status.IN_PROGRESS:
            self.message_user(
                request,
                "Only a submitted session can be marked.",
                messages.ERROR,
            )
            return redirect(change_url)

        try:
            rows = written_answers(session)
        except MarkingError as exc:
            self.message_user(request, str(exc), messages.ERROR)
            return redirect(change_url)

        form = WrittenMarkingForm(request.POST or None, rows=rows)
        if request.method == "POST" and form.is_valid():
            with transaction.atomic():
                for answer, marks in form.iter_marks():
                    answer.marks_awarded = marks
                    answer.save(update_fields=["marks_awarded"])
                result = mark_session(
                    session,
                    graded_by=request.user,
                    graded_at=timezone.now(),
                )
            self.message_user(
                request,
                f"Saved. Score {result.score} / {result.total}."
                + (
                    " Some written answers are still unmarked."
                    if result.needs_manual_marking
                    else ""
                ),
                messages.SUCCESS,
            )
            return redirect(change_url)

        context = {
            **self.admin_site.each_context(request),
            "opts": self.model._meta,
            "session": session,
            "rows": rows,
            "form": form,
            "result": Result.objects.filter(session=session).first(),
            "title": f"Enter written marks: {session.student} / {session.exam}",
        }
        return render(
            request, "admin/exams/examsession/grade.html", context
        )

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
    list_select_related = (
        "session__student",
        "session__exam__course",
        "graded_by",
    )
    actions = ("release_results",)

    def has_add_permission(self, request):
        return False

    def has_delete_permission(self, request, obj=None):
        return False

    @admin.display(description="Student")
    def student(self, obj):
        return obj.session.student

    @admin.action(description="Release selected results to students")
    def release_results(self, request, queryset):
        skipped = queryset.filter(needs_manual_marking=True).count()
        ready = queryset.filter(needs_manual_marking=False)
        released = 0
        now = timezone.now()
        for result in ready:
            if result.released:
                continue
            result.released = True
            result.released_at = now
            result.save(update_fields=["released", "released_at"])
            AuditLog.objects.create(
                actor=request.user,
                action="results.release",
                target_type="result",
                target_id=str(result.pk),
                detail={
                    "session_id": str(result.session_id),
                    "score": str(result.score),
                    "total": str(result.total),
                },
            )
            released += 1

        if released:
            self.message_user(
                request,
                f"{released} result(s) released.",
                messages.SUCCESS,
            )
        if skipped:
            self.message_user(
                request,
                f"{skipped} result(s) still need manual marking and were not released.",
                messages.WARNING,
            )


@admin.register(Venue)
class VenueAdmin(admin.ModelAdmin):
    form = VenueAdminForm
    change_form_template = "admin/exams/venue/change_form.html"
    list_display = ("name", "latitude", "longitude", "radius_m", "is_active")
    list_filter = ("is_active",)
    search_fields = ("name", "wifi_name")


@admin.register(ExamSnapshot)
class ExamSnapshotAdmin(LecturerScopedAdminMixin, admin.ModelAdmin):
    lecturer_filter = "exam__course__lecturer"
    list_display = ("exam", "package_version", "created_at")
    search_fields = ("exam__title", "exam__course__code")
    raw_id_fields = ("exam",)
    list_select_related = ("exam__course",)
    readonly_fields = ("exam", "package_version", "snapshot", "package", "created_at")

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
    list_select_related = ("exam__course", "user", "venue")
