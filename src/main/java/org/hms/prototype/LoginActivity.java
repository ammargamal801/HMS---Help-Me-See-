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
import com.google.firebase.firestore.DocumentSnapshot;
import com.google.firebase.firestore.FirebaseFirestore;
import com.google.firebase.firestore.Source;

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

        Speaker.init(this);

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

        // Auto Login
        if (auth.getCurrentUser() != null) {
            String uid = auth.getCurrentUser().getUid();
            getUserRole(uid);
        }
    }

    private void loginUser() {

        String email = emailInput.getText().toString().trim();
        String password = passwordInput.getText().toString();

        if (email.isEmpty() || password.isEmpty()) {

            String message = "Please enter email and password";

            Toast.makeText(this,
                    message,
                    Toast.LENGTH_SHORT).show();

            Speaker.say(message);
            return;
        }

        auth.signInWithEmailAndPassword(email, password)
                .addOnCompleteListener(this, task -> {

                    if (task.isSuccessful()) {

                        if (auth.getCurrentUser() == null) {

                            String message = "Unable to get user account";

                            Toast.makeText(this,
                                    message,
                                    Toast.LENGTH_LONG).show();

                            Speaker.say(message);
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

                        Speaker.say(error);
                    }
                });
    }

    private void getUserRole(String uid) {
        // The role never changes, so read the copy saved on the phone first (no network).
        // Only if it is not there (first login on this phone) ask the server.
        db.collection("users").document(uid).get(Source.CACHE)
                .addOnSuccessListener(this::openScreenForRole)
                .addOnFailureListener(cacheMiss -> db.collection("users").document(uid).get()
                        .addOnSuccessListener(this::openScreenForRole)
                        .addOnFailureListener(this::showProfileError));
    }

    private void openScreenForRole(DocumentSnapshot document) {

                    if (!document.exists()) {

                        String message = "User profile not found";

                        Toast.makeText(this,
                                message,
                                Toast.LENGTH_LONG).show();

                        Speaker.say(message);
                        return;
                    }

                    String role = document.getString("role");

                    if (role == null || role.trim().isEmpty()) {

                        String message = "User role is missing";

                        Toast.makeText(this,
                                message,
                                Toast.LENGTH_LONG).show();

                        Speaker.say(message);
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

                        String message = "Invalid user role";

                        Toast.makeText(this,
                                message,
                                Toast.LENGTH_LONG).show();

                        Speaker.say(message);
                    }
    }

    private void showProfileError(Exception e) {

                    String message = "Failed to load profile: "
                            + e.getMessage();

                    Toast.makeText(this,
                            message,
                            Toast.LENGTH_LONG).show();

                    Speaker.say(message);
    }
}
