package org.hms.prototype;

import android.Manifest;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.Locale;

/**
 * Caregiver screen (Task 2B, Phase 1).
 *
 * Shows the latest location, the time of the last update and an "Open in Maps" button.
 *
 * PHASE 1 TEST MODE: until the Firestore structure is confirmed, the location shown here
 * is THIS PHONE's own location (from LocationTracker). In Phase 2 the Firestore listener
 * will call showLocation() with the linked user's location instead, and the local tracker
 * will be removed from this screen. No Firestore code exists yet.
 */
public final class CaregiverActivity extends Activity {
    private static final int BLUE = 0xff2045d4;
    private static final int GREY = 0xff5b6478;
    private static final int REQUEST_PERMISSIONS = 2001;
    private static final int REQUEST_NOTIFICATIONS = 2002;
    private static final String STATE_ASKED = "asked_for_permission";

    private TextView statusView;
    private TextView latView;
    private TextView lngView;
    private TextView timeView;
    private Button mapsButton;
    private Button permissionButton;

    private LocationTracker tracker;
    private boolean hasLocation;
    private double lastLat;
    private double lastLng;
    private boolean askedForPermission;

    @Override
    protected void onCreate(Bundle savedState) {
        super.onCreate(savedState);
        if (savedState != null) askedForPermission = savedState.getBoolean(STATE_ASKED);

        SosNotifier.createChannel(this);
        buildUi();

        tracker = new LocationTracker(this, LocationTracker.DEFAULT_INTERVAL_MS,
                new LocationTracker.Listener() {
                    @Override
                    public void onLocation(double lat, double lng, long timeMillis) {
                        showLocation(lat, lng, timeMillis);
                        statusView.setText("Location updated (test mode: this phone's own location)");
                    }

                    @Override
                    public void onUnavailable(String reason) {
                        statusView.setText(reason);
                    }
                });
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshPermissionState();
    }

    @Override
    protected void onPause() {
        tracker.stop(); // updates only run while this screen is open
        super.onPause();
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putBoolean(STATE_ASKED, askedForPermission);
    }

    /**
     * Shows a location on screen. Must be called on the main thread.
     * Phase 2 integration point: the Firestore listener will call this.
     */
    public void showLocation(double lat, double lng, long timeMillis) {
        lastLat = lat;
        lastLng = lng;
        hasLocation = true;
        latView.setText("Latitude: " + String.format(Locale.US, "%.6f", lat));
        lngView.setText("Longitude: " + String.format(Locale.US, "%.6f", lng));
        timeView.setText("Last update: " + DateFormat
                .getDateTimeInstance(DateFormat.MEDIUM, DateFormat.MEDIUM)
                .format(new Date(timeMillis)));
        mapsButton.setEnabled(true);
        mapsButton.setAlpha(1f);
    }

    // ---------------------------------------------------------------- permissions

    private void refreshPermissionState() {
        if (LocationTracker.hasPermission(this)) {
            permissionButton.setVisibility(View.GONE);
            if (!hasLocation) statusView.setText("Waiting for the first location...");
            tracker.start();
        } else if (!askedForPermission) {
            askForPermissions();
        } else {
            statusView.setText("Location permission is needed to show the location.");
            permissionButton.setVisibility(View.VISIBLE);
        }
    }

    private void askForPermissions() {
        askedForPermission = true;
        ArrayList<String> wanted = new ArrayList<>();
        // Android 12+ requires asking for precise and approximate together.
        wanted.add(Manifest.permission.ACCESS_FINE_LOCATION);
        wanted.add(Manifest.permission.ACCESS_COARSE_LOCATION);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            wanted.add(Manifest.permission.POST_NOTIFICATIONS);
        }
        requestPermissions(wanted.toArray(new String[0]), REQUEST_PERMISSIONS);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(requestCode, permissions, results);
        if (requestCode == REQUEST_PERMISSIONS) refreshPermissionState();
    }

    private void onAllowLocationClicked() {
        if (shouldShowRequestPermissionRationale(Manifest.permission.ACCESS_FINE_LOCATION)) {
            askForPermissions();
        } else {
            // Denied with "don't ask again": the only way is the app's settings page.
            Intent settings = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.fromParts("package", getPackageName(), null));
            startActivity(settings);
        }
    }

    // -------------------------------------------------------------------- actions

    private void openInMaps() {
        if (!hasLocation) return;
        String coords = String.format(Locale.US, "%.6f,%.6f", lastLat, lastLng);
        // geo:lat,lng opens the map; "?q=lat,lng" only adds a pin at the same point.
        Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse("geo:" + coords + "?q=" + coords));
        try {
            startActivity(intent);
        } catch (ActivityNotFoundException error) {
            Toast.makeText(this, "No maps app found on this phone", Toast.LENGTH_LONG).show();
        }
    }

    private void sendTestNotification() {
        if (!SosNotifier.canPost(this)) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                    && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                    != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS},
                        REQUEST_NOTIFICATIONS);
            }
            Toast.makeText(this, "Notifications are not allowed. Allow them, then press the button again.",
                    Toast.LENGTH_LONG).show();
            return;
        }
        SosNotifier.showSos(this, "SOS alert (test)",
                "This is a test. A real alert will show the location and time.");
    }

    // ------------------------------------------------------------------------ UI

    private void buildUi() {
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(dp(20), dp(20), dp(20), dp(20));

        TextView title = new TextView(this);
        title.setText("Caregiver");
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 30);
        title.setTextColor(0xff122044);
        title.setAccessibilityHeading(true);
        list.addView(title);

        statusView = new TextView(this);
        statusView.setText("Waiting for the first location...");
        statusView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        statusView.setTextColor(GREY);
        LinearLayout.LayoutParams statusParams = new LinearLayout.LayoutParams(-1, -2);
        statusParams.topMargin = dp(8);
        list.addView(statusView, statusParams);

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(16), dp(16), dp(16), dp(16));
        GradientDrawable cardShape = new GradientDrawable();
        cardShape.setColor(Color.WHITE);
        cardShape.setCornerRadius(dp(14));
        card.setBackground(cardShape);

        latView = addCardLine(card, "Latitude: --");
        lngView = addCardLine(card, "Longitude: --");
        timeView = addCardLine(card, "Last update: --");

        LinearLayout.LayoutParams cardParams = new LinearLayout.LayoutParams(-1, -2);
        cardParams.topMargin = dp(16);
        list.addView(card, cardParams);

        mapsButton = addButton(list, "Open in Maps", BLUE, 16, this::openInMaps);
        mapsButton.setEnabled(false);
        mapsButton.setAlpha(0.5f);

        permissionButton = addButton(list, "Allow location", BLUE, 12, this::onAllowLocationClicked);
        permissionButton.setVisibility(View.GONE);

        addButton(list, "Send test notification", GREY, 28, this::sendTestNotification);

        ScrollView scroll = new ScrollView(this);
        scroll.addView(list);
        setContentView(scroll);
    }

    private TextView addCardLine(LinearLayout card, String text) {
        TextView line = new TextView(this);
        line.setText(text);
        line.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
        line.setTextColor(0xff122044);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = dp(6);
        card.addView(line, params);
        return line;
    }

    private Button addButton(LinearLayout list, String label, int color, int topMarginDp,
                             Runnable onClick) {
        Button button = new Button(this);
        button.setText(label);
        button.setAllCaps(false);
        button.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
        button.setTextColor(Color.WHITE);
        button.setMinHeight(dp(72));
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(dp(14));
        button.setBackground(shape);
        button.setOnClickListener(view -> onClick.run());
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = dp(topMarginDp);
        list.addView(button, params);
        return button;
    }

    private int dp(float size) {
        return Math.round(size * getResources().getDisplayMetrics().density);
    }
}
