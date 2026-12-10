package org.hms.prototype;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.util.TypedValue;
import android.widget.Button;

public final class UiHelper {

    private static final int BLUE = 0xff2045d4;
    private static final int RED = 0xffc62828;

    private UiHelper() {}

    public static void stylePrimaryButton(Context context, Button button) {
        styleButton(context, button, BLUE, 72);
    }

    public static void styleDangerButton(Context context, Button button) {
        styleButton(context, button, RED, 96);
    }

    private static void styleButton(Context context, Button button,
                                    int color, float height) {

        button.setAllCaps(false);
        button.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
        button.setTextColor(Color.WHITE);
        button.setMinHeight(dp(context, height));

        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(dp(context, 14));

        ColorStateList rippleColor = ColorStateList.valueOf(0x33ffffff);

        RippleDrawable ripple = new RippleDrawable(
                rippleColor,
                shape,
                null
        );

        button.setBackground(ripple);
        button.setClickable(true);
        button.setFocusable(true);
    }

    private static int dp(Context context, float size) {
        return Math.round(
                size * context.getResources().getDisplayMetrics().density
        );
    }
}