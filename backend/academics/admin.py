from django.contrib import admin, messages
from django.core.exceptions import PermissionDenied, ValidationError
from django.db.models import Count
from django.http import HttpResponseRedirect
from django.shortcuts import get_object_or_404, render
from django.urls import path, reverse

from academics.forms import BulkEnrollForm
from academics.models import Course, Enrollment
from academics.services.enrollment import enroll_students_from_csv
from config.admin_scoping import LecturerScopedAdminMixin


@admin.register(Course)
class CourseAdmin(LecturerScopedAdminMixin, admin.ModelAdmin):
    lecturer_filter = "lecturer"
    list_display = ("code", "title", "lecturer", "exam_count")
    list_filter = ("lecturer",)
    search_fields = (
        "code",
        "title",
        "lecturer__username",
        "lecturer__student_id",
    )
    actions = ("bulk_enroll",)

    def get_queryset(self, request):
        return (
            super()
            .get_queryset(request)
            .select_related("lecturer")
            .annotate(_exam_count=Count("exams"))
        )

    @admin.display(description="Exams")
    def exam_count(self, obj):
        return obj._exam_count

    def get_urls(self):
        custom = [
            path(
                "<path:object_id>/bulk-enroll/",
                self.admin_site.admin_view(self.bulk_enroll_view),
                name="academics_course_bulk_enroll",
            )
        ]
        return custom + super().get_urls()

    @admin.action(description="Bulk-enrol students from a CSV file")
    def bulk_enroll(self, request, queryset):
        if queryset.count() != 1:
            self.message_user(
                request,
                "Select exactly one course to bulk-enrol students into.",
                messages.ERROR,
            )
            return None
        course = queryset.first()
        return HttpResponseRedirect(
            reverse(
                "admin:academics_course_bulk_enroll", args=[course.pk]
            )
        )

    def bulk_enroll_view(self, request, object_id):
        course = get_object_or_404(self.model, pk=object_id)
        if not self.has_change_permission(request, course):
            raise PermissionDenied

        report = None
        if request.method == "POST":
            form = BulkEnrollForm(request.POST, request.FILES)
            if form.is_valid():
                try:
                    report = enroll_students_from_csv(
                        course, form.cleaned_data["csv_file"]
                    )
                except ValidationError as exc:
                    form.add_error("csv_file", exc)
                else:
                    self.message_user(
                        request,
                        (
                            f"{len(report.created_students)} student(s) created, "
                            f"{len(report.enrolled)} existing student(s) enrolled, "
                            f"{len(report.skipped)} row(s) skipped."
                        ),
                        messages.SUCCESS,
                    )
        else:
            form = BulkEnrollForm()

        context = {
            **self.admin_site.each_context(request),
            "opts": self.model._meta,
            "course": course,
            "form": form,
            "report": report,
            "title": f"Bulk-enrol students in {course.code}",
        }
        return render(
            request, "admin/academics/course/bulk_enroll.html", context
        )


@admin.register(Enrollment)
class EnrollmentAdmin(LecturerScopedAdminMixin, admin.ModelAdmin):
    lecturer_filter = "course__lecturer"
    list_display = ("student", "course")
    list_filter = ("course",)
    search_fields = (
        "student__student_id",
        "student__username",
        "student__first_name",
        "student__last_name",
        "course__code",
        "course__title",
    )
    autocomplete_fields = ("student", "course")
    list_select_related = ("student", "course")
