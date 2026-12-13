package org.hms.prototype;

import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Small helpers so the B2 screens look like HomeActivity (same colors, big buttons). */
public final class UiKit {
    public static final int BLUE = 0xff2045d4;
    public static final int RED = 0xffc62828;
    public static final int GREEN = 0xff2e7d32;
    public static final int GREY = 0xff5b6478;
    public static final int INK = 0xff122044;

    private UiKit() {}

    public static int dp(Context context, float size) {
        return Math.round(size * context.getResources().getDisplayMetrics().density);
    }

    static void feedback(android.view.View view) {
        view.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY);
    }

    public static TextView text(Context context, String value, int sp, int color) {
        TextView view = new TextView(context);
        view.setText(value);
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        view.setTextColor(color);
        return view;
    }

    public static Button button(Context context, String label, int color) {
        Button button = new Button(context);
        button.setText(label);
        button.setAllCaps(false);
        button.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
        button.setTextColor(Color.WHITE);
        button.setMinHeight(dp(context, 72));
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(dp(context, 14));
        button.setBackground(shape);
        return button;
    }

    public static LinearLayout card(Context context) {
        LinearLayout card = new LinearLayout(context);
        card.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(context, 16);
        card.setPadding(pad, pad, pad, pad);
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(Color.WHITE);
        shape.setCornerRadius(dp(context, 14));
        card.setBackground(shape);
        return card;
    }

    /** Full width, wrap height, with a top margin in dp. */
    public static LinearLayout.LayoutParams params(Context context, int topMarginDp) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = dp(context, topMarginDp);
        return params;
    }
}
