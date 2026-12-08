from django.urls import path

from api.views import (
    ExamListView,
    ExamPackageView,
    LoginView,
    RefreshView,
    ResultListView,
    SessionUploadView,
)

urlpatterns = [
    path("auth/login", LoginView.as_view(), name="auth-login"),
    path("auth/refresh", RefreshView.as_view(), name="auth-refresh"),
    path("exams/", ExamListView.as_view(), name="exam-list"),
    path(
        "exams/<int:pk>/package/",
        ExamPackageView.as_view(),
        name="exam-package",
    ),
    path(
        "sessions/<uuid:pk>/",
        SessionUploadView.as_view(),
        name="session-upload",
    ),
    path("results/", ResultListView.as_view(), name="result-list"),
]
