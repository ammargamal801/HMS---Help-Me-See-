package org.hms.prototype;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.text.InputType;
import android.util.Patterns;
import android.view.View;
import android.widget.EditText;
import android.widget.Button;
import android.widget.Toast;
import android.widget.Spinner;
import android.widget.ArrayAdapter;

import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.firestore.FirebaseFirestore;
import com.google.firebase.firestore.DocumentReference;
import com.google.firebase.firestore.WriteBatch;

import java.util.HashMap;
import java.util.Map;
import java.security.SecureRandom;
import java.util.Locale;

public class SignUpActivity extends Activity {
    static final String ACCOUNT_CREATED = "org.hms.prototype.ACCOUNT_CREATED";

    private EditText nameInput;
    private EditText emailInput;
    private EditText passwordInput;
    private EditText confirmPasswordInput;

    private Spinner roleInput;
    private AuthForm form;
    private Button signUpButton;

    private FirebaseAuth auth;
    private FirebaseFirestore db;

    private final SecureRandom secureRandom = new SecureRandom();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        auth = FirebaseAuth.getInstance();
        db = FirebaseFirestore.getInstance();

        Speaker.init(this);
        form = new AuthForm(this, "Create account");
        nameInput = form.field(R.id.auth_name, "Full name",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PERSON_NAME, View.AUTOFILL_HINT_NAME);
        emailInput = form.field(R.id.auth_email, "Email address",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS, "newUsername");
        int passwordType = InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD;
        passwordInput = form.field(R.id.auth_password, "Password", passwordType, "newPassword");
        confirmPasswordInput = form.field(R.id.auth_confirm_password, "Confirm password",
                passwordType, "newPassword");
        nameInput.setNextFocusForwardId(R.id.auth_email);
        emailInput.setNextFocusForwardId(R.id.auth_password);
        passwordInput.setNextFocusForwardId(R.id.auth_confirm_password);
        confirmPasswordInput.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_DONE);
        form.passwordVisibility(passwordInput, confirmPasswordInput);

        roleInput = new Spinner(this);
        roleInput.setId(R.id.auth_role);
        roleInput.setMinimumHeight(UiKit.dp(this, 72));
        ArrayAdapter<String> adapter = new ArrayAdapter<>(this,
                android.R.layout.simple_spinner_item, new String[]{"User", "Caregiver"});
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        roleInput.setAdapter(adapter);
        form.label("Account type", R.id.auth_role);
        form.content.addView(roleInput, UiKit.params(this, 0));
        signUpButton = form.action("Create account", UiKit.BLUE, this::createAccount);
        form.action("Back to sign in", UiKit.GREY, this::finish);
        Speaker.say("Create account. Enter your details, then choose your account type.");
    }

    private void createAccount() {

        String name = nameInput.getText().toString().trim();
        String email = emailInput.getText().toString().trim();
        String password = passwordInput.getText().toString();
        String confirmPassword =
                confirmPasswordInput.getText().toString();

        String selectedRole =
                roleInput.getSelectedItem().toString();

        String role = selectedRole.equals("User")
                ? "user"
                : "caregiver";

        if (!signUpButton.isEnabled()) return;
        if (name.isEmpty()) {
            form.error("Enter your full name.", nameInput);
            return;
        }
        if (!Patterns.EMAIL_ADDRESS.matcher(email).matches()) {
            form.error("Enter a valid email address.", emailInput);
            return;
        }
        if (password.length() < 6) {
            form.error("Use at least six characters for your password.", passwordInput);
            return;
        }
        if (!password.equals(confirmPassword)) {
            form.error("Passwords do not match.", confirmPasswordInput);
            return;
        }
        form.clearError();
        signUpButton.setEnabled(false);

        auth.createUserWithEmailAndPassword(email, password)
                .addOnCompleteListener(this, task -> {

                    if (task.isSuccessful()) {

                        if (auth.getCurrentUser() == null) {
                            showError("Account created, but the profile is unavailable.");
                            return;
                        }

                        String uid = auth.getCurrentUser().getUid();

                        saveUserData(uid, name, role);

                    } else {

                        showError(AuthForm.authError(task.getException(),
                                "Could not create the account. Check your details and try again."));
                    }
                });
    }

    private void saveUserData(String uid, String name, String role) {

        Map<String, Object> userData = new HashMap<>();

        userData.put("name", name);
        userData.put("role", role);

        DocumentReference userRef =
                db.collection("users").document(uid);

        // Caregiver does not need a link code.
        if (role.equals("caregiver")) {

            userRef.set(userData)
                    .addOnSuccessListener(unused -> {

                        Toast.makeText(this,
                                "Caregiver account created successfully!",
                                Toast.LENGTH_LONG).show();

                        auth.signOut();

                        Intent intent = new Intent(
                                SignUpActivity.this,
                                LoginActivity.class
                        );

                        intent.putExtra(ACCOUNT_CREATED, true);
                        startActivity(intent);
                        finish();
                    })
                    .addOnFailureListener(e -> {

                        showError("Could not save your profile. Check your connection and try again.");
                    });

            return;
        }

        // User needs a unique six-digit code.
        generateUniqueLinkCode(uid, userData, 10);
    }

    private void generateUniqueLinkCode(
            String uid,
            Map<String, Object> userData,
            int remainingAttempts) {

        if (remainingAttempts <= 0) {
            showError("Could not save your profile and link code. Check your connection and try again.");
            return;
        }

        String linkCode = String.format(
                Locale.US,
                "%06d",
                secureRandom.nextInt(1000000)
        );

        DocumentReference codeRef =
                db.collection("linkCodes").document(linkCode);

        DocumentReference userRef =
                db.collection("users").document(uid);

        Map<String, Object> codeData = new HashMap<>();
        codeData.put("userUid", uid);

        Map<String, Object> finalUserData =
                new HashMap<>(userData);

        finalUserData.put("linkCode", linkCode);

        // Save both documents atomically.
        WriteBatch batch = db.batch();

        batch.set(codeRef, codeData);
        batch.set(userRef, finalUserData);

        batch.commit()
                .addOnSuccessListener(unused -> {

                    Toast.makeText(this,
                            "Account created. Your link code is on the Caregivers screen.",
                            Toast.LENGTH_LONG).show();

                    Intent intent = new Intent(
                            SignUpActivity.this,
                            HomeActivity.class
                    );

                    intent.putExtra(ACCOUNT_CREATED, true);
                    startActivity(intent);
                    finish();
                })
                .addOnFailureListener(e -> {

                    // Retry with another random code.
                    generateUniqueLinkCode(
                            uid,
                            userData,
                            remainingAttempts - 1
                    );
                });
    }
    private void showError(String message) {
        if (isFinishing() || isDestroyed()) return;
        signUpButton.setEnabled(true);
        form.error(message, null);
    }
}
