from django import forms
from django.core.exceptions import ValidationError


class BulkEnrollForm(forms.Form):
    csv_file = forms.FileField(
        label="CSV file",
        help_text="Required columns: student_id, first_name, last_name.",
    )

    def clean_csv_file(self):
        upload = self.cleaned_data["csv_file"]
        if not upload.name.lower().endswith(".csv"):
            raise ValidationError("Upload a .csv file.")
        return upload
