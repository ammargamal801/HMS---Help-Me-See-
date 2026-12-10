    package org.hms.prototype;

    import android.app.Activity;
    import android.app.AlertDialog;
    import android.os.Bundle;
    import android.view.View;
    import android.widget.Button;
    import android.widget.LinearLayout;
    import android.widget.ScrollView;
    import android.widget.TextView;

    import com.google.firebase.auth.FirebaseAuth;
    import com.google.firebase.auth.FirebaseUser;
    import com.google.firebase.firestore.ListenerRegistration;

    import java.text.DateFormat;
    import java.util.ArrayList;
    import java.util.Date;
    import java.util.List;

    /**
     * Screen for the blind USER (role "user"): shows their own link code, lists pending
     * caregiver requests (Approve / Reject) and lists linked caregivers (Remove).
     * Spoken feedback uses the shared Speaker. Listeners run only while the screen is visible.
     */
    public final class UserCaregiversActivity extends Activity {
        private final PairingRepository repo = new PairingRepository();

        private ListenerRegistration pendingRegistration;
        private ListenerRegistration caregiversRegistration;
        private boolean started;
        private String myUid;
        private String linkCode;
        private List<PairingRepository.Link> caregivers = new ArrayList<>();
        private int lastPendingCount = -1;

        private TextView codeView;
        private TextView statusView;
        private LinearLayout pendingContainer;
        private LinearLayout caregiversContainer;

        @Override
        protected void onCreate(Bundle savedState) {
            super.onCreate(savedState);
            Speaker.init(this);
            buildUi();
        }

        @Override
        protected void onStart() {
            super.onStart();
            started = true;
            startListening();
        }

        @Override
        protected void onStop() {
            started = false;
            stopListening();
            super.onStop();
        }

        // ------------------------------------------------------------------- listeners

        private void startListening() {
            stopListening();
            FirebaseUser me = FirebaseAuth.getInstance().getCurrentUser();
            if (me == null) {
                statusView.setText("You are not signed in.");
                return;
            }
            myUid = me.getUid();

            caregiversRegistration = repo.listenMyCaregivers(myUid,
                    new PairingRepository.Listener<List<PairingRepository.Link>>() {
                        @Override
                        public void onData(List<PairingRepository.Link> data) {
                            caregivers = data;
                            renderCaregivers();
                        }

                        @Override
                        public void onError(String message) {
                            statusView.setText("Could not load your caregivers: " + message);
                        }
                    });

            if (linkCode != null) {
                startPendingListener();
                return;
            }
            repo.loadMyLinkCode(new PairingRepository.Listener<String>() {
                @Override
                public void onData(String code) {
                    if (!started) return; // screen closed while loading
                    linkCode = code;
                    codeView.setText("Your link code: " + code);
                    startPendingListener();
                }

                @Override
                public void onError(String message) {
                    if (started) statusView.setText(message);
                }
            });
        }

        private void startPendingListener() {
            if (pendingRegistration != null) pendingRegistration.remove();
            pendingRegistration = repo.listenPendingRequests(linkCode,
                    new PairingRepository.Listener<List<PairingRepository.Request>>() {
                        @Override
                        public void onData(List<PairingRepository.Request> data) {
                            if (lastPendingCount >= 0 && data.size() > lastPendingCount) {
                                Speaker.say("New caregiver request");
                            }
                            lastPendingCount = data.size();
                            renderPending(data);
                        }

                        @Override
                        public void onError(String message) {
                            statusView.setText("Could not load requests: " + message);
                        }
                    });
        }

        private void stopListening() {
            if (pendingRegistration != null) pendingRegistration.remove();
            if (caregiversRegistration != null) caregiversRegistration.remove();
            pendingRegistration = null;
            caregiversRegistration = null;
            lastPendingCount = -1;
        }

        // ------------------------------------------------------------------- actions

        private boolean isLinked(String caregiverUid) {
            for (PairingRepository.Link link : caregivers) {
                if (link.caregiverUid.equals(caregiverUid)) return true;
            }
            return false;
        }

        private void approve(PairingRepository.Request request) {
            repo.approve(request, isLinked(request.caregiverUid), new PairingRepository.Result() {
                @Override
                public void onDone() {
                    statusView.setText("Caregiver approved.");
                    Speaker.say("Caregiver approved");
                }

                @Override
                public void onError(String message) {
                    statusView.setText("Could not approve: " + message);
                    Speaker.say("Could not approve the request");
                }

                @Override
                public void onSlow() {
                    statusView.setText("No connection yet. The answer will be sent when you are online.");
                }
            });
        }

        private void reject(PairingRepository.Request request) {
            repo.reject(request, new PairingRepository.Result() {
                @Override
                public void onDone() {
                    statusView.setText("Request rejected.");
                    Speaker.say("Request rejected");
                }

                @Override
                public void onError(String message) {
                    statusView.setText("Could not reject: " + message);
                    Speaker.say("Could not reject the request");
                }
            });
        }

        private void confirmRemove(PairingRepository.Link link) {
            new AlertDialog.Builder(this)
                    .setTitle("Remove this caregiver?")
                    .setMessage("They will no longer see your location or SOS alerts.")
                    .setPositiveButton("Remove", (dialog, which) ->
                            repo.unlink(myUid, link.caregiverUid, new PairingRepository.Result() {
                                @Override
                                public void onDone() {
                                    statusView.setText("Caregiver removed.");
                                    Speaker.say("Caregiver removed");
                                }

                                @Override
                                public void onError(String message) {
                                    statusView.setText("Could not remove: " + message);
                                }
                            }))
                    .setNegativeButton("Cancel", null)
                    .show();
        }

        private void speakCode() {
            if (linkCode == null) return;
            StringBuilder spaced = new StringBuilder();
            for (char digit : linkCode.toCharArray()) spaced.append(digit).append(' ');
            Speaker.say("Your link code is " + spaced.toString().trim());
        }

        // ------------------------------------------------------------------- rendering

        private void renderPending(List<PairingRepository.Request> pending) {
            pendingContainer.removeAllViews();
            if (pending.isEmpty()) {
                pendingContainer.addView(UiKit.text(this, "No requests waiting.", 18, UiKit.GREY));
                return;
            }
            for (PairingRepository.Request request : pending) {
                LinearLayout row = UiKit.card(this);
                row.addView(UiKit.text(this, "A caregiver wants to link with you.\nRequested: "
                        + formatTime(request.createdAt), 18, UiKit.INK));

                Button approveButton = UiKit.button(this, "Approve", UiKit.GREEN);
                approveButton.setContentDescription("Approve this caregiver");
                approveButton.setOnClickListener(view -> approve(request));
                row.addView(approveButton, UiKit.params(this, 10));

                Button rejectButton = UiKit.button(this, "Reject", UiKit.RED);
                rejectButton.setContentDescription("Reject this caregiver");
                rejectButton.setOnClickListener(view -> reject(request));
                row.addView(rejectButton, UiKit.params(this, 8));

                pendingContainer.addView(row, UiKit.params(this, 10));
            }
        }

        private void renderCaregivers() {
            caregiversContainer.removeAllViews();
            if (caregivers.isEmpty()) {
                caregiversContainer.addView(UiKit.text(this, "No caregiver linked.", 18, UiKit.GREY));
                return;
            }
            for (PairingRepository.Link link : caregivers) {
                LinearLayout row = UiKit.card(this);
                row.addView(UiKit.text(this, "Linked caregiver\nSince: " + formatTime(link.linkedAt),
                        18, UiKit.INK));
                Button removeButton = UiKit.button(this, "Remove", UiKit.GREY);
                removeButton.setContentDescription("Remove this caregiver");
                removeButton.setOnClickListener(view -> confirmRemove(link));
                row.addView(removeButton, UiKit.params(this, 10));
                caregiversContainer.addView(row, UiKit.params(this, 10));
            }
        }

        private static String formatTime(Date time) {
            if (time == null) return "just now";
            return DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(time);
        }

        private void buildUi() {
            LinearLayout list = new LinearLayout(this);
            list.setOrientation(LinearLayout.VERTICAL);
            int pad = UiKit.dp(this, 20);
            list.setPadding(pad, pad, pad, pad);

            TextView title = UiKit.text(this, "Caregivers", 30, UiKit.INK);
            title.setAccessibilityHeading(true);
            list.addView(title);

            codeView = UiKit.text(this, "Your link code: ...", 26, UiKit.INK);
            list.addView(codeView, UiKit.params(this, 12));

            Button readCode = UiKit.button(this, "Read my code aloud", UiKit.BLUE);
            readCode.setOnClickListener(view -> speakCode());
            list.addView(readCode, UiKit.params(this, 8));

            statusView = UiKit.text(this, "", 16, UiKit.GREY);
            list.addView(statusView, UiKit.params(this, 8));

            TextView pendingTitle = UiKit.text(this, "Requests", 22, UiKit.INK);
            pendingTitle.setAccessibilityHeading(true);
            list.addView(pendingTitle, UiKit.params(this, 20));
            pendingContainer = new LinearLayout(this);
            pendingContainer.setOrientation(LinearLayout.VERTICAL);
            list.addView(pendingContainer, UiKit.params(this, 4));

            TextView caregiversTitle = UiKit.text(this, "Your caregivers", 22, UiKit.INK);
            caregiversTitle.setAccessibilityHeading(true);
            list.addView(caregiversTitle, UiKit.params(this, 20));
            caregiversContainer = new LinearLayout(this);
            caregiversContainer.setOrientation(LinearLayout.VERTICAL);
            list.addView(caregiversContainer, UiKit.params(this, 4));

            ScrollView scroll = new ScrollView(this);
            scroll.addView(list);
            setContentView(scroll);
        }
    }
