package org.hms.prototype;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.text.InputType;
import android.util.Patterns;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.EditText;

import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseUser;
import com.google.firebase.firestore.DocumentSnapshot;
import com.google.firebase.firestore.FirebaseFirestore;
import com.google.firebase.firestore.Source;

public final class LoginActivity extends Activity {
    private EditText emailInput;
    private EditText passwordInput;
    private AuthForm form;
    private Button loginButton;
    private Button signUpButton;

    private FirebaseAuth auth;
    private FirebaseFirestore db;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        auth = FirebaseAuth.getInstance();
        db = FirebaseFirestore.getInstance();
        Speaker.init(this);

        form = new AuthForm(this, "Sign in");
        emailInput = form.field(R.id.auth_email, "Email address",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS,
                View.AUTOFILL_HINT_USERNAME);
        passwordInput = form.field(R.id.auth_password, "Password",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD,
                View.AUTOFILL_HINT_PASSWORD);
        emailInput.setNextFocusForwardId(R.id.auth_password);
        passwordInput.setImeOptions(EditorInfo.IME_ACTION_DONE);
        passwordInput.setOnEditorActionListener((view, action, event) -> {
            if (action != EditorInfo.IME_ACTION_DONE) return false;
            loginUser();
            return true;
        });
        form.passwordVisibility(passwordInput);
        loginButton = form.action("Sign in", UiKit.BLUE, this::loginUser);
        signUpButton = form.action("Create account", UiKit.GREY,
                () -> startActivity(new Intent(this, SignUpActivity.class)));

        FirebaseUser current = auth.getCurrentUser();
        if (current != null) {
            setBusy(true);
            getUserRole(current.getUid());
        } else {
            boolean accountCreated = getIntent().getBooleanExtra(SignUpActivity.ACCOUNT_CREATED, false);
            getIntent().removeExtra(SignUpActivity.ACCOUNT_CREATED);
            Speaker.say((accountCreated ? "Caregiver account created. " : "")
                    + "Sign in. Enter your email and password, or choose Create account.");
        }
    }

    private void setBusy(boolean busy) {
        loginButton.setEnabled(!busy);
        signUpButton.setEnabled(!busy);
    }

    private void loginUser() {
        if (!loginButton.isEnabled()) return;
        String email = emailInput.getText().toString().trim();
        String password = passwordInput.getText().toString();
        if (!Patterns.EMAIL_ADDRESS.matcher(email).matches()) {
            form.error("Enter a valid email address.", emailInput);
            return;
        }
        if (password.isEmpty()) {
            form.error("Enter your password.", passwordInput);
            return;
        }

        form.clearError();
        setBusy(true);
        auth.signInWithEmailAndPassword(email, password).addOnCompleteListener(task -> {
            if (isFinishing() || isDestroyed()) return;
            FirebaseUser current = auth.getCurrentUser();
            if (task.isSuccessful() && current != null) {
                getUserRole(current.getUid());
            } else {
                setBusy(false);
                form.error(AuthForm.authError(task.getException(), "Sign-in failed. Check your email and password."),
                        null);
            }
        });
    }

    private void getUserRole(String uid) {
        var profile = db.collection(FirestorePaths.USERS).document(uid);
        profile.get(Source.CACHE).addOnSuccessListener(this::openScreenForRole)
                .addOnFailureListener(cacheMiss -> profile.get()
                        .addOnSuccessListener(this::openScreenForRole)
                        .addOnFailureListener(error -> profileError("Could not load your profile. Try signing in again.")));
    }

    private void openScreenForRole(DocumentSnapshot document) {
        if (isFinishing() || isDestroyed()) return;
        String role = document.getString(FirestorePaths.F_ROLE);
        if (FirestorePaths.ROLE_USER.equalsIgnoreCase(role)) {
            startActivity(new Intent(this, HomeActivity.class));
            finish();
        } else if (FirestorePaths.ROLE_CAREGIVER.equalsIgnoreCase(role)) {
            startActivity(new Intent(this, CaregiverActivity.class));
            finish();
        } else {
            profileError("Your account profile is incomplete. Try signing in again.");
        }
    }

    private void profileError(String message) {
        if (isFinishing() || isDestroyed()) return;
        setBusy(false);
        form.error(message, null);
    }
}
