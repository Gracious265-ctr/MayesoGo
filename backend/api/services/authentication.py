"""Authentication business logic.

Login accepts either a student ID (students) or a username (lecturers and
admins). Failures are deliberately indistinguishable: unknown user, wrong
password and inactive account all raise InvalidCredentials.
"""

import secrets

from django.contrib.auth.hashers import check_password, make_password

from accounts.models import User

# A real hash used only to spend the same time on a missing account as on a
# wrong password, so response timing does not reveal whether an ID exists.
_DUMMY_PASSWORD_HASH = make_password(secrets.token_urlsafe(16))


class InvalidCredentials(Exception):
    """Raised for every failed login, regardless of the reason."""


def authenticate_user(*, student_id=None, username=None, password):
    if bool(student_id) == bool(username):
        raise ValueError("Provide exactly one of student_id or username.")

    if student_id:
        user = User.objects.filter(
            student_id=student_id, role=User.Role.STUDENT
        ).first()
    else:
        user = User.objects.filter(username=username).first()

    if user is None:
        check_password(password, _DUMMY_PASSWORD_HASH)
        raise InvalidCredentials

    password_ok = user.check_password(password)
    if not password_ok or not user.is_active:
        raise InvalidCredentials

    return user
