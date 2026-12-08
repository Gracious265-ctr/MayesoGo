from rest_framework.permissions import BasePermission

from accounts.models import User


class IsStudent(BasePermission):
    message = "Student access required."

    def has_permission(self, request, view):
        user = request.user
        return bool(
            user
            and user.is_authenticated
            and getattr(user, "role", None) == User.Role.STUDENT
        )


class IsLecturer(BasePermission):
    message = "Lecturer access required."

    def has_permission(self, request, view):
        user = request.user
        return bool(
            user
            and user.is_authenticated
            and getattr(user, "role", None) == User.Role.LECTURER
        )
