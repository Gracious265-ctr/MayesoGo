"""Admin queryset scoping for non-superuser lecturers.

A lecturer may only see courses they teach and the objects hanging off those
courses. Superusers and non-lecturer staff are unaffected.
"""

from academics.models import Course
from accounts.models import User


class LecturerScopedAdminMixin:
    # Lookup path from this model to the owning course, e.g. "course" or
    # "exam__course".
    lecturer_filter: str | None = None

    def is_scoped_lecturer(self, request) -> bool:
        user = request.user
        return (
            not user.is_superuser
            and getattr(user, "role", None) == User.Role.LECTURER
        )

    def get_queryset(self, request):
        queryset = super().get_queryset(request)
        if self.lecturer_filter and self.is_scoped_lecturer(request):
            queryset = queryset.filter(**{self.lecturer_filter: request.user})
        return queryset

    def scoped_courses(self, request):
        if self.is_scoped_lecturer(request):
            return Course.objects.filter(lecturer=request.user)
        return Course.objects.all()

    def formfield_for_foreignkey(self, db_field, request, **kwargs):
        if db_field.name == "course" and self.is_scoped_lecturer(request):
            kwargs["queryset"] = self.scoped_courses(request)
        return super().formfield_for_foreignkey(db_field, request, **kwargs)
