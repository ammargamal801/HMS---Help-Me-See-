package org.hms.prototype;

import android.app.Activity;
import android.text.method.PasswordTransformationMethod;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.google.firebase.FirebaseNetworkException;

final class AuthForm {
    final LinearLayout content;
    private final Activity activity;
    private final TextView feedback;

    AuthForm(Activity activity, String title) {
        this.activity = activity;
        content = UiKit.card(activity);
        content.setFocusableInTouchMode(true);
        content.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        TextView heading = UiKit.text(activity, title, 30, UiKit.INK);
        heading.setAccessibilityHeading(true);
        content.addView(heading, UiKit.params(activity, 0));
        feedback = UiKit.text(activity, "", 18, UiKit.RED);
        feedback.setVisibility(View.GONE);
        content.addView(feedback, UiKit.params(activity, 12));
        ScrollView scroll = new ScrollView(activity);
        scroll.setFillViewport(true);
        scroll.addView(content);
        activity.setContentView(scroll);
        content.requestFocus();
    }

    EditText field(int id, String label, int inputType, String autofillHint) {
        EditText field = new EditText(activity);
        field.setId(id);
        field.setSingleLine(true);
        field.setInputType(inputType);
        field.setAutofillHints(autofillHint);
        field.setTextColor(UiKit.INK);
        field.setTextSize(22);
        field.setMinHeight(UiKit.dp(activity, 64));
        field.setImeOptions(EditorInfo.IME_ACTION_NEXT);
        label(label, id);
        content.addView(field, UiKit.params(activity, 0));
        return field;
    }

    void label(String label, int fieldId) {
        TextView view = UiKit.text(activity, label, 18, UiKit.INK);
        view.setLabelFor(fieldId);
        content.addView(view, UiKit.params(activity, 12));
    }

    Button action(String label, int color, Runnable run) {
        Button button = UiKit.button(activity, label, color);
        button.setOnClickListener(view -> {
            UiKit.feedback(view);
            run.run();
        });
        content.addView(button, UiKit.params(activity, 12));
        return button;
    }

    void passwordVisibility(EditText... fields) {
        Button button = UiKit.button(activity, "Show password", UiKit.GREY);
        button.setOnClickListener(view -> {
            boolean show = fields[0].getTransformationMethod() != null;
            for (EditText field : fields) {
                int start = field.getSelectionStart();
                int end = field.getSelectionEnd();
                field.setTransformationMethod(show ? null : PasswordTransformationMethod.getInstance());
                if (start >= 0 && end >= 0) field.setSelection(start, end);
            }
            button.setText(show ? "Hide password" : "Show password");
            Speaker.say(show ? "Password shown" : "Password hidden");
        });
        content.addView(button, UiKit.params(activity, 12));
    }

    void error(String message, EditText field) {
        feedback.setText(message);
        feedback.setVisibility(View.VISIBLE);
        if (field != null) {
            field.requestFocus();
            field.setError(message);
        }
        Speaker.say(message);
    }

    void clearError() {
        feedback.setVisibility(View.GONE);
    }

    static String authError(Exception error, String fallback) {
        if (error instanceof FirebaseNetworkException) {
            return "Could not connect. Check your internet connection and try again.";
        }
        return fallback;
    }
}
