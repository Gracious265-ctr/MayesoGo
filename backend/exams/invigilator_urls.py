from django.urls import path

from exams.views import exam_qr

urlpatterns = [
    path("exams/<int:pk>/qr/", exam_qr, name="invigilator-exam-qr"),
]
