package org.hms.prototype;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.EditText;
import android.widget.Button;
import android.widget.Toast;

import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.firestore.FirebaseFirestore;

public class LoginActivity extends Activity {

    private EditText emailInput;
    private EditText passwordInput;

    private FirebaseAuth auth;
    private FirebaseFirestore db;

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
        title.setText("Login");
        title.setTextSize(28);
        title.setGravity(Gravity.CENTER);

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

        Button loginButton = new Button(this);
        loginButton.setText("Login");

        Button signUpButton = new Button(this);
        signUpButton.setText("Create Account");

        layout.addView(title);
        layout.addView(emailInput);
        layout.addView(passwordInput);
        layout.addView(loginButton);
        layout.addView(signUpButton);

        setContentView(layout);

        loginButton.setOnClickListener(v -> loginUser());

        signUpButton.setOnClickListener(v -> {
            Intent intent = new Intent(
                    LoginActivity.this,
                    SignUpActivity.class
            );
            startActivity(intent);
        });
    }

    private void loginUser() {

        String email = emailInput.getText().toString().trim();
        String password = passwordInput.getText().toString();

        if (email.isEmpty() || password.isEmpty()) {
            Toast.makeText(this,
                    "Please enter email and password",
                    Toast.LENGTH_SHORT).show();
            return;
        }

        auth.signInWithEmailAndPassword(email, password)
                .addOnCompleteListener(this, task -> {

                    if (task.isSuccessful()) {

                        if (auth.getCurrentUser() == null) {
                            Toast.makeText(this,
                                    "Unable to get user account",
                                    Toast.LENGTH_LONG).show();
                            return;
                        }

                        String uid = auth.getCurrentUser().getUid();

                        getUserRole(uid);

                    } else {

                        String error = task.getException() != null
                                ? task.getException().getMessage()
                                : "Login failed";

                        Toast.makeText(this,
                                error,
                                Toast.LENGTH_LONG).show();
                    }
                });
    }

    private void getUserRole(String uid) {

        db.collection("users")
                .document(uid)
                .get()
                .addOnSuccessListener(document -> {

                    if (!document.exists()) {
                        Toast.makeText(this,
                                "User profile not found",
                                Toast.LENGTH_LONG).show();
                        return;
                    }

                    String role = document.getString("role");

                    if (role == null) {
                        Toast.makeText(this,
                                "User role is missing",
                                Toast.LENGTH_LONG).show();
                        return;
                    }

                    if (role.equalsIgnoreCase("user")) {

                        Toast.makeText(this,
                                "Welcome User",
                                Toast.LENGTH_SHORT).show();

                        Intent intent = new Intent(
                                LoginActivity.this,
                                HomeActivity.class
                        );

                        startActivity(intent);
                        finish();

                    } else if (role.equalsIgnoreCase("caregiver")) {

                        Toast.makeText(this,
                                "Welcome Caregiver",
                                Toast.LENGTH_SHORT).show();

                        startActivity(new Intent(LoginActivity.this, CaregiverActivity.class));
                        finish();

                    } else {

                        Toast.makeText(this,
                                "Invalid user role",
                                Toast.LENGTH_LONG).show();
                    }
                })
                .addOnFailureListener(e -> {

                    Toast.makeText(this,
                            "Failed to load profile: " + e.getMessage(),
                            Toast.LENGTH_LONG).show();
                });
    }
}
