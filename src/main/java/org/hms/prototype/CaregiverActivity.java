package org.hms.prototype;

import android.Manifest;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.text.InputFilter;
import android.text.InputType;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseUser;
import com.google.firebase.firestore.FirebaseFirestore;
import com.google.firebase.firestore.ListenerRegistration;

import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Caregiver screen (B2).
 *  - Not linked yet: enter the user's 6-digit code, see the request state.
 *  - Linked: latest location, last update time, Open in Maps, SOS banner + notification.
 *
 * Firestore work lives in PairingRepository and CaregiverMonitor. Every listener is
 * started in onCreate() and removed in onDestroy(), so alerts keep arriving while the
 * app is open (even if this screen is in the background) and are never duplicated.
 */
public final class CaregiverActivity extends Activity {
    private static final int REQUEST_NOTIFICATIONS = 2002;
    private static final String STATE_ASKED_NOTIFICATIONS = "asked_notifications";

    private final PairingRepository repo = new PairingRepository();
    private final CaregiverMonitor monitor = new CaregiverMonitor();

    private String myUid;
    private ListenerRegistration requestsRegistration;
    private ListenerRegistration linksRegistration;
    private List<PairingRepository.Request> requests = new ArrayList<>();
    private String linkedUid;
    private String linkedName = "Your person";
    private boolean sending;
    private boolean askedNotifications;
    private String linkError; // last error from the "who am I linked to" query, shown until it succeeds

    private Double lastLat;
    private Double lastLng;
    private Double sosLat;
    private Double sosLng;

    private TextView identityView;
    private TextView notificationView;
    private LinearLayout pairingCard;
    private EditText codeInput;
    private Button sendButton;
    private Button cancelButton;
    private TextView feedbackView;
    private TextView requestStatusView;
    private LinearLayout monitorCard;
    private TextView userNameView;
    private TextView locationStatusView;
    private TextView latView;
    private TextView lngView;
    private TextView timeView;
    private Button mapsButton;
    private TextView sosView;
    private Button sosMapsButton;

    @Override
    protected void onCreate(Bundle savedState) {
        super.onCreate(savedState);
        if (savedState != null) {
            askedNotifications = savedState.getBoolean(STATE_ASKED_NOTIFICATIONS);
        }

        FirebaseUser me = FirebaseAuth.getInstance().getCurrentUser();
        if (me == null) {
            goToLogin();
            return;
        }
        myUid = me.getUid();

        SosNotifier.createChannel(this);
        buildUi();
        Speaker.init(this);
        Speaker.say("Caregiver. Enter a six-digit link code or review your linked person's updates.");
        askForNotificationPermission();
        loadIdentity();
        showLinkedMode(false);
        renderRequestStatus();

        requestsRegistration = repo.listenMyRequests(myUid,
                new PairingRepository.Listener<List<PairingRepository.Request>>() {
                    @Override
                    public void onData(List<PairingRepository.Request> data) {
                        requests = data;
                        renderRequestStatus();
                    }

                    @Override
                    public void onError(String message) {
                        requestStatusView.setText("Could not load your requests: " + message);
                    }
                });

        linksRegistration = repo.listenMyLinks(myUid,
                new PairingRepository.Listener<List<PairingRepository.Link>>() {
                    @Override
                    public void onData(List<PairingRepository.Link> links) {
                        linkError = null;
                        onLinksChanged(links);
                    }

                    @Override
                    public void onError(String message) {
                        linkError = message;
                        renderRequestStatus();
                    }
                });
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (notificationView != null) {
            notificationView.setVisibility(SosNotifier.canPost(this) ? View.GONE : View.VISIBLE);
        }
    }

    @Override
    protected void onDestroy() {
        if (requestsRegistration != null) requestsRegistration.remove();
        if (linksRegistration != null) linksRegistration.remove();
        requestsRegistration = null;
        linksRegistration = null;
        monitor.stop();
        super.onDestroy();
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putBoolean(STATE_ASKED_NOTIFICATIONS, askedNotifications);
    }

    // ------------------------------------------------------------------ account / link

    private void loadIdentity() {
        FirebaseFirestore.getInstance().collection(FirestorePaths.USERS).document(myUid).get()
                .addOnSuccessListener(doc -> {
                    if (isDestroyed()) return;
                    String role = doc.getString(FirestorePaths.F_ROLE);
                    if (!FirestorePaths.ROLE_CAREGIVER.equals(role)) {
                        Toast.makeText(this, "This screen is only for caregiver accounts.",
                                Toast.LENGTH_LONG).show();
                        finish();
                        return;
                    }
                    String name = doc.getString(FirestorePaths.F_NAME);
                    identityView.setText("Signed in as " + (name == null ? "caregiver" : name));
                })
                .addOnFailureListener(error -> {
                    if (isDestroyed()) return;
                    identityView.setText("Signed in (could not load your name)");
                });
    }

    private void onLinksChanged(List<PairingRepository.Link> links) {
        if (links.isEmpty()) {
            if (linkedUid != null) {
                linkedUid = null;
                monitor.stop();
                resetMonitorViews();
            }
            showLinkedMode(false);
            renderRequestStatus();
            return;
        }
        // One person is shown: the most recently linked one.
        String newest = links.get(0).userUid;
        showLinkedMode(true);
        if (newest.equals(linkedUid)) return;
        linkedUid = newest;
        resetMonitorViews();
        monitor.start(linkedUid, monitorListener);
    }

    private final CaregiverMonitor.Listener monitorListener = new CaregiverMonitor.Listener() {
        @Override
        public void onUserName(String name) {
            linkedName = name;
            userNameView.setText("Watching over: " + name);
        }

        @Override
        public void onLocation(double lat, double lng, Date time) {
            lastLat = lat;
            lastLng = lng;
            locationStatusView.setText("");
            latView.setText("Latitude: " + String.format(Locale.US, "%.6f", lat));
            lngView.setText("Longitude: " + String.format(Locale.US, "%.6f", lng));
            timeView.setText("Last update: " + formatTime(time));
            mapsButton.setEnabled(true);
            mapsButton.setAlpha(1f);
        }

        @Override
        public void onLocationProblem(String message) {
            resetLocationViews();
            locationStatusView.setText(message);
        }

        @Override
        public void onLatestAlert(CaregiverMonitor.Alert alert) {
            if (alert == null) {
                sosView.setText("No SOS alerts so far.");
                sosView.setTextColor(UiKit.GREY);
                sosLat = null;
                sosLng = null;
                sosMapsButton.setEnabled(false);
                sosMapsButton.setAlpha(0.5f);
                return;
            }
            sosView.setText("Latest SOS: " + formatTime(alert.time)
                    + (alert.hasLocation() ? "" : "\n(its location is missing or invalid)"));
            sosView.setTextColor(UiKit.RED);
            sosLat = alert.lat;
            sosLng = alert.lng;
            sosMapsButton.setEnabled(alert.hasLocation());
            sosMapsButton.setAlpha(alert.hasLocation() ? 1f : 0.5f);
        }

        @Override
        public void onNewAlert(CaregiverMonitor.Alert alert) {
            String text = linkedName + " needs help. SOS sent at " + formatTime(alert.time) + ".";
            if (!SosNotifier.showSos(CaregiverActivity.this, "SOS alert", text)) {
                Toast.makeText(CaregiverActivity.this, text, Toast.LENGTH_LONG).show();
                if (hasWindowFocus()) Speaker.say(text);
            }
        }

        @Override
        public void onAlertsError(String message) {
            sosView.setText(message);
            sosView.setTextColor(UiKit.RED);
        }
    };

    // ------------------------------------------------------------------ pairing section

    private void onSendClicked() {
        if (sending) return;
        String code = codeInput.getText().toString().trim();
        sending = true;
        sendButton.setEnabled(false);
        speakFeedback("Sending request...");
        repo.sendRequest(code, requests, new PairingRepository.Result() {
            @Override
            public void onDone() {
                if (isDestroyed()) return;
                sending = false;
                sendButton.setEnabled(true);
                codeInput.setText("");
                speakFeedback("Request sent. Waiting for the user to approve it.");
            }

            @Override
            public void onError(String message) {
                if (isDestroyed()) return;
                sending = false;
                sendButton.setEnabled(true);
                speakFeedback(message);
            }

            @Override
            public void onSlow() {
                if (isDestroyed()) return;
                speakFeedback("No connection yet. The request will be sent when you are online.");
            }
        });
    }

    private void onCancelClicked() {
        if (requests.isEmpty()) return;
        PairingRepository.Request latest = requests.get(0);
        if (!FirestorePaths.STATUS_PENDING.equals(latest.status)) return;
        repo.cancelRequest(latest.id, new PairingRepository.Result() {
            @Override
            public void onDone() {
                if (!isDestroyed()) speakFeedback("Request cancelled.");
            }

            @Override
            public void onError(String message) {
                if (!isDestroyed()) speakFeedback(message);
            }
        });
    }

    private void speakFeedback(String message) {
        feedbackView.setText(message);
        if (hasWindowFocus()) Speaker.say(message);
    }

    private void renderRequestStatus() {
        if (requestStatusView == null) return;
        cancelButton.setVisibility(View.GONE);
        VoiceControl.commandsChanged();
        if (requests.isEmpty()) {
            requestStatusView.setText(withLinkError("No request sent yet."));
            return;
        }
        PairingRepository.Request latest = requests.get(0);
        String text;
        if (FirestorePaths.STATUS_PENDING.equals(latest.status)) {
            text = (latest.sending ? "Sending the request for code " : "Waiting for approval. Request for code ")
                    + latest.linkCode + ".";
            cancelButton.setVisibility(View.VISIBLE);
        } else if (FirestorePaths.STATUS_APPROVED.equals(latest.status)) {
            text = "The request for code " + latest.linkCode + " was approved, but the link is not "
                    + "active now. Send a new request if you still need it.";
        } else if (FirestorePaths.STATUS_REJECTED.equals(latest.status)) {
            text = "The request for code " + latest.linkCode + " was rejected by the user.";
        } else {
            text = "Request status: " + latest.status;
        }
        requestStatusView.setText(withLinkError(text));
    }

    /** Keeps a failed link check visible (the feedback line below the button gets overwritten). */
    private String withLinkError(String text) {
        return linkError == null ? text : text + "\n\nCould not check your link: " + linkError;
    }

    // ---------------------------------------------------------------------- maps / misc

    private void openInMaps(Double lat, Double lng) {
        if (lat == null || lng == null) return;
        String coords = String.format(Locale.US, "%.6f,%.6f", lat, lng);
        // geo:lat,lng needs no API key. "?q=lat,lng" only adds a pin at the same point.
        Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse("geo:" + coords + "?q=" + coords));
        try {
            startActivity(intent);
        } catch (ActivityNotFoundException error) {
            Toast.makeText(this, "No maps app found on this phone", Toast.LENGTH_LONG).show();
            Speaker.say("No maps app found on this phone");
        }
    }

    private void signOut() {
        if (requestsRegistration != null) requestsRegistration.remove();
        if (linksRegistration != null) linksRegistration.remove();
        requestsRegistration = null;
        linksRegistration = null;
        monitor.stop();
        FirebaseAuth.getInstance().signOut();
        goToLogin();
    }

    private void goToLogin() {
        Intent intent = new Intent(this, LoginActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
        startActivity(intent);
        finish();
    }

    private void askForNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                && !askedNotifications
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            askedNotifications = true;
            Speaker.say("Caregiver. Allow notifications to hear SOS alerts.");
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS},
                    REQUEST_NOTIFICATIONS);
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(requestCode, permissions, results);
        if (requestCode == REQUEST_NOTIFICATIONS && notificationView != null) {
            boolean enabled = SosNotifier.canPost(this);
            notificationView.setVisibility(enabled ? View.GONE : View.VISIBLE);
            if (!enabled) Speaker.say("Notifications are off. Open Caregiver to check for SOS alerts.");
        }
    }

    private static String formatTime(Date time) {
        if (time == null) return "unknown time";
        return DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.MEDIUM).format(time);
    }

    // ------------------------------------------------------------------------------ UI

    private void showLinkedMode(boolean linked) {
        pairingCard.setVisibility(linked ? View.GONE : View.VISIBLE);
        monitorCard.setVisibility(linked ? View.VISIBLE : View.GONE);
    }

    private void resetLocationViews() {
        lastLat = null;
        lastLng = null;
        latView.setText("Latitude: --");
        lngView.setText("Longitude: --");
        timeView.setText("Last update: --");
        mapsButton.setEnabled(false);
        mapsButton.setAlpha(0.5f);
    }

    private void resetMonitorViews() {
        linkedName = "Your person";
        userNameView.setText("Watching over: ...");
        locationStatusView.setText("Waiting for the location...");
        resetLocationViews();
        sosView.setText("No SOS alerts so far.");
        sosView.setTextColor(UiKit.GREY);
        sosLat = null;
        sosLng = null;
        sosMapsButton.setEnabled(false);
        sosMapsButton.setAlpha(0.5f);
    }

    private void buildUi() {
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        int pad = UiKit.dp(this, 20);
        list.setPadding(pad, pad, pad, pad);

        TextView title = UiKit.text(this, "Caregiver", 30, UiKit.INK);
        title.setAccessibilityHeading(true);
        list.addView(title);

        identityView = UiKit.text(this, "Signed in...", 16, UiKit.GREY);
        list.addView(identityView, UiKit.params(this, 8));

        notificationView = UiKit.text(this,
                "Notifications are off. SOS alerts will only show on this screen. "
                        + "Allow notifications in the phone settings.", 16, UiKit.RED);
        notificationView.setVisibility(View.GONE);
        list.addView(notificationView, UiKit.params(this, 8));

        // ---- pairing card
        pairingCard = UiKit.card(this);
        TextView pairTitle = UiKit.text(this, "Link with a person", 22, UiKit.INK);
        pairTitle.setAccessibilityHeading(true);
        pairingCard.addView(pairTitle);
        pairingCard.addView(UiKit.text(this,
                        "Ask them for the 6-digit code shown on their Caregivers screen.", 16, UiKit.GREY),
                UiKit.params(this, 6));

        codeInput = new EditText(this);
        codeInput.setHint("6-digit code");
        codeInput.setInputType(InputType.TYPE_CLASS_NUMBER);
        codeInput.setFilters(new InputFilter[]{new InputFilter.LengthFilter(6)});
        codeInput.setTextSize(24);
        pairingCard.addView(codeInput, UiKit.params(this, 8));

        sendButton = UiKit.button(this, "Send request", UiKit.BLUE);
        sendButton.setOnClickListener(view -> onSendClicked());
        pairingCard.addView(sendButton, UiKit.params(this, 8));

        feedbackView = UiKit.text(this, "", 16, UiKit.INK);
        pairingCard.addView(feedbackView, UiKit.params(this, 8));

        requestStatusView = UiKit.text(this, "", 18, UiKit.INK);
        pairingCard.addView(requestStatusView, UiKit.params(this, 8));

        cancelButton = UiKit.button(this, "Cancel request", UiKit.GREY);
        cancelButton.setOnClickListener(view -> onCancelClicked());
        cancelButton.setVisibility(View.GONE);
        pairingCard.addView(cancelButton, UiKit.params(this, 8));
        list.addView(pairingCard, UiKit.params(this, 16));

        // ---- monitor card
        monitorCard = UiKit.card(this);
        userNameView = UiKit.text(this, "Watching over: ...", 22, UiKit.INK);
        userNameView.setAccessibilityHeading(true);
        monitorCard.addView(userNameView);

        locationStatusView = UiKit.text(this, "", 16, UiKit.GREY);
        monitorCard.addView(locationStatusView, UiKit.params(this, 6));
        latView = UiKit.text(this, "Latitude: --", 20, UiKit.INK);
        monitorCard.addView(latView, UiKit.params(this, 6));
        lngView = UiKit.text(this, "Longitude: --", 20, UiKit.INK);
        monitorCard.addView(lngView, UiKit.params(this, 6));
        timeView = UiKit.text(this, "Last update: --", 20, UiKit.INK);
        monitorCard.addView(timeView, UiKit.params(this, 6));

        mapsButton = UiKit.button(this, "Open in Maps", UiKit.BLUE);
        mapsButton.setOnClickListener(view -> openInMaps(lastLat, lastLng));
        mapsButton.setEnabled(false);
        mapsButton.setAlpha(0.5f);
        monitorCard.addView(mapsButton, UiKit.params(this, 12));

        sosView = UiKit.text(this, "No SOS alerts so far.", 20, UiKit.GREY);
        monitorCard.addView(sosView, UiKit.params(this, 16));

        sosMapsButton = UiKit.button(this, "Open SOS location in Maps", UiKit.RED);
        sosMapsButton.setOnClickListener(view -> openInMaps(sosLat, sosLng));
        sosMapsButton.setEnabled(false);
        sosMapsButton.setAlpha(0.5f);
        monitorCard.addView(sosMapsButton, UiKit.params(this, 8));
        list.addView(monitorCard, UiKit.params(this, 16));

        Button signOutButton = UiKit.button(this, "Sign out", UiKit.GREY);
        signOutButton.setOnClickListener(view -> signOut());
        list.addView(signOutButton, UiKit.params(this, 24));

        ScrollView scroll = new ScrollView(this);
        scroll.addView(list);
        setContentView(scroll);
    }
}
