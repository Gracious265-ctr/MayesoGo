"""Admin forms for exams and manual marking."""

from django import forms

from accounts.forms import ReasonForm
from exams.models import Exam, Venue
from exams.services.locations import exam_location_errors, venue_location_errors


class SessionOverrideForm(ReasonForm):
    extra_minutes = forms.IntegerField(
        label="Extra minutes",
        min_value=1,
        help_text="Added to the session timer.",
    )


class VenueAdminForm(forms.ModelForm):
    class Meta:
        model = Venue
        fields = "__all__"

    def clean(self):
        cleaned = super().clean()
        if all(
            field in cleaned for field in ("latitude", "longitude", "radius_m")
        ):
            for field, message in venue_location_errors(
                cleaned["latitude"],
                cleaned["longitude"],
                cleaned["radius_m"],
            ).items():
                self.add_error(field, message)
        return cleaned


class ExamAdminForm(forms.ModelForm):
    class Meta:
        model = Exam
        fields = "__all__"

    def clean(self):
        cleaned = super().clean()
        if "location_mode" in cleaned and "venue" in cleaned:
            for field, message in exam_location_errors(
                cleaned["location_mode"], cleaned["venue"]
            ).items():
                self.add_error(field, message)
        return cleaned


class WrittenMarkingForm(forms.Form):
    """One optional mark field per SHORT/ESSAY answer.

    A blank field means "not marked yet", which keeps the result flagged for
    manual marking. The maximum comes from the frozen snapshot.
    """

    def __init__(self, *args, rows=(), **kwargs):
        super().__init__(*args, **kwargs)
        self.rows = list(rows)
        for answer, maximum in self.rows:
            self.fields[f"marks_{answer.pk}"] = forms.DecimalField(
                label=(
                    f"{answer.question.text[:90]} "
                    f"(max {maximum})"
                ),
                min_value=0,
                max_value=maximum,
                max_digits=5,
                decimal_places=2,
                required=False,
                initial=answer.marks_awarded,
            )

    def iter_marks(self):
        for answer, _ in self.rows:
            yield answer, self.cleaned_data.get(f"marks_{answer.pk}")
