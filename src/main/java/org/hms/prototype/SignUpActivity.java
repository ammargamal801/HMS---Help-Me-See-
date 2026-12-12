package org.hms.prototype;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.text.InputType;
import android.util.Patterns;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.TextView;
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

    private EditText nameInput;
    private EditText emailInput;
    private EditText passwordInput;
    private EditText confirmPasswordInput;

    private Spinner roleInput;

    private FirebaseAuth auth;
    private FirebaseFirestore db;

    private final SecureRandom secureRandom = new SecureRandom();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        auth = FirebaseAuth.getInstance();
        db = FirebaseFirestore.getInstance();

        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(40, 40, 40, 40);
        layout.setGravity(Gravity.CENTER);

        TextView title = new TextView(this);
        title.setText("Create Account");
        title.setTextSize(28);
        title.setGravity(Gravity.CENTER);

        nameInput = new EditText(this);
        nameInput.setHint("Full Name");

        emailInput = new EditText(this);
        emailInput.setHint("Email Address");
        emailInput.setInputType(
                InputType.TYPE_CLASS_TEXT |
                        InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
        );

        passwordInput = new EditText(this);
        passwordInput.setHint("Password");
        passwordInput.setInputType(
                InputType.TYPE_CLASS_TEXT |
                        InputType.TYPE_TEXT_VARIATION_PASSWORD
        );

        confirmPasswordInput = new EditText(this);
        confirmPasswordInput.setHint("Confirm Password");
        confirmPasswordInput.setInputType(
                InputType.TYPE_CLASS_TEXT |
                        InputType.TYPE_TEXT_VARIATION_PASSWORD
        );

        roleInput = new Spinner(this);

        String[] roles = {"User", "Caregiver"};

        ArrayAdapter<String> adapter = new ArrayAdapter<>(
                this,
                android.R.layout.simple_spinner_item,
                roles
        );

        adapter.setDropDownViewResource(
                android.R.layout.simple_spinner_dropdown_item
        );

        roleInput.setAdapter(adapter);

        Button signUpButton = new Button(this);
        signUpButton.setText("Create Account");

        layout.addView(title);
        layout.addView(nameInput);
        layout.addView(emailInput);
        layout.addView(passwordInput);
        layout.addView(confirmPasswordInput);
        layout.addView(roleInput);
        layout.addView(signUpButton);

        setContentView(layout);

        signUpButton.setOnClickListener(v -> createAccount());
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

        if (name.isEmpty() || email.isEmpty()
                || password.isEmpty() || confirmPassword.isEmpty()) {

            Toast.makeText(this,
                    "Please fill in all fields",
                    Toast.LENGTH_SHORT).show();
            return;
        }

        if (!Patterns.EMAIL_ADDRESS.matcher(email).matches()) {
            emailInput.setError("Enter a valid email");
            return;
        }

        if (password.length() < 6) {
            passwordInput.setError(
                    "Password must be at least 6 characters");
            return;
        }

        if (!password.equals(confirmPassword)) {
            confirmPasswordInput.setError(
                    "Passwords do not match");
            return;
        }

        auth.createUserWithEmailAndPassword(email, password)
                .addOnCompleteListener(this, task -> {

                    if (task.isSuccessful()) {

                        if (auth.getCurrentUser() == null) {
                            Toast.makeText(this,
                                    "Account created, but user data is unavailable",
                                    Toast.LENGTH_LONG).show();
                            return;
                        }

                        String uid = auth.getCurrentUser().getUid();

                        saveUserData(uid, name, role);

                    } else {

                        String error = task.getException() != null
                                ? task.getException().getMessage()
                                : "Registration failed";

                        Toast.makeText(this,
                                error,
                                Toast.LENGTH_LONG).show();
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

                        startActivity(intent);
                        finish();
                    })
                    .addOnFailureListener(e -> {

                        Toast.makeText(this,
                                "Failed to save user data: " + e.getMessage(),
                                Toast.LENGTH_LONG).show();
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
            Toast.makeText(this,
                    "Could not generate a unique link code. Please try again.",
                    Toast.LENGTH_LONG).show();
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
                            "Account created! Link Code: " + linkCode,
                            Toast.LENGTH_LONG).show();

                    Intent intent = new Intent(
                            SignUpActivity.this,
                            HomeActivity.class
                    );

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

                    if (remainingAttempts == 1) {
                        Toast.makeText(this,
                                "Failed to save profile. Check Firestore Rules and connection.",
                                Toast.LENGTH_LONG).show();
                    }
                });
    }
}
