from django.contrib import admin
from django.urls import include, path

admin.site.site_header = "MayesoGo Administration"
admin.site.site_title = "MayesoGo"
admin.site.index_title = "Exam administration"

urlpatterns = [
    path("admin/", admin.site.urls),
    path("api/", include("api.urls")),
    path("invigilator/", include("exams.invigilator_urls")),
]
