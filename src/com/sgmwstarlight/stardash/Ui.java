package com.sgmwstarlight.stardash;

import android.app.Activity;
import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Shared look: one accent colour, rounded cards, and a day and a night palette that follow the car's theme. */
final class Ui {
    /** Fixed colours for controls drawn on top of camera pictures, the same day and night. */
    static final int DARK_BG = Color.rgb(11, 14, 19), DARK_CARD2 = Color.rgb(30, 36, 45),
            DARK_TEXT = Color.rgb(233, 237, 242), DARK_SUB = Color.rgb(138, 148, 163),
            DARK_GREEN = Color.rgb(61, 220, 151), DARK_RED = Color.rgb(255, 77, 79),
            DARK_AMBER = Color.rgb(255, 184, 0), DARK_BLUE = Color.rgb(77, 166, 255);

    /** The palette in use; {@link #follow} sets it. */
    static boolean night;
    static int BG, CARD, CARD2, TEXT, SUB, LINE, GREEN, RED, AMBER, BLUE;
    /** Text on a filled accent colour, selected side bar entry, pop-up panel, drawn icons, days without clips. */
    static int ON_ACCENT, PICK, POPUP, ICON, FAINT;

    static {
        palette(true);
    }

    private Ui() {
    }

    /** Takes over the car's day/night theme. Call before building views; main thread only. */
    static void follow(Context c) {
        boolean n = (c.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
        if (n != night) palette(n);
    }

    private static void palette(boolean n) {
        night = n;
        BG = n ? DARK_BG : Color.rgb(234, 237, 242);
        CARD = n ? Color.rgb(21, 26, 33) : Color.WHITE;
        CARD2 = n ? DARK_CARD2 : Color.rgb(220, 225, 233);
        TEXT = n ? DARK_TEXT : Color.rgb(24, 28, 35);
        SUB = n ? DARK_SUB : Color.rgb(92, 101, 115);
        LINE = n ? Color.rgb(40, 47, 58) : Color.rgb(214, 220, 228);
        GREEN = n ? DARK_GREEN : Color.rgb(10, 138, 88);
        RED = n ? DARK_RED : Color.rgb(212, 40, 46);
        AMBER = n ? DARK_AMBER : Color.rgb(158, 94, 0);
        BLUE = n ? DARK_BLUE : Color.rgb(20, 100, 210);
        ON_ACCENT = n ? DARK_BG : Color.WHITE;
        PICK = n ? DARK_CARD2 : Color.WHITE;
        POPUP = n ? DARK_CARD2 : Color.WHITE;
        ICON = n ? Color.WHITE : TEXT;
        FAINT = n ? Color.rgb(78, 86, 98) : Color.rgb(176, 183, 194);
    }

    /** Dialog look matching the current palette. */
    static int dialogTheme() {
        return night ? android.R.style.Theme_DeviceDefault_Dialog_Alert : android.R.style.Theme_DeviceDefault_Light_Dialog_Alert;
    }

    /**
     * One background behind the page, the status bar and the shortcut strip on the left, so neither shows
     * as an empty band. The page then reaches the top of the screen and pads itself by the status bar's height.
     */
    static void window(Activity a) {
        Window w = a.getWindow();
        w.setBackgroundDrawable(new ColorDrawable(BG));
        w.setStatusBarColor(Color.TRANSPARENT);
        w.setNavigationBarColor(BG);
        int flags = View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN;
        if (!night) flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
        w.getDecorView().setSystemUiVisibility(flags);
    }

    /** Adds the status bar's height to a view's top padding, so it stays put below the status bar. */
    static void padStatusBar(View v) {
        int l = v.getPaddingLeft(), t = v.getPaddingTop(), r = v.getPaddingRight(), b = v.getPaddingBottom();
        v.setOnApplyWindowInsetsListener((x, insets) -> {
            x.setPadding(l, t + insets.getSystemWindowInsetTop(), r, b);
            return insets;
        });
    }

    static GradientDrawable round(int color, float radius) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(radius);
        return d;
    }

    static GradientDrawable outline(int stroke, float radius) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(Color.TRANSPARENT);
        d.setStroke(2, stroke);
        d.setCornerRadius(radius);
        return d;
    }

    static TextView text(Context c, String s, float size, int color, boolean bold) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(size);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    static LinearLayout card(Context c, int orientation) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(orientation);
        l.setBackground(round(CARD, 18));
        l.setPadding(28, 24, 28, 24);
        return l;
    }

    static TextView button(Context c, String s, int bg, int fg) {
        TextView b = text(c, s, 20, fg, true);
        b.setGravity(Gravity.CENTER);
        b.setBackground(round(bg, 14));
        b.setPadding(32, 18, 32, 18);
        b.setClickable(true);
        return b;
    }

    static TextView chip(Context c, String s, boolean on, int color) {
        TextView t = text(c, s, 16, on ? ON_ACCENT : SUB, true);
        t.setGravity(Gravity.CENTER);
        t.setPadding(20, 8, 20, 8);
        t.setBackground(on ? round(color, 12) : outline(LINE, 12));
        return t;
    }

    static LinearLayout.LayoutParams lp(int w, int h) {
        return new LinearLayout.LayoutParams(w, h);
    }

    static LinearLayout.LayoutParams lp(int w, int h, float weight) {
        return new LinearLayout.LayoutParams(w, h, weight);
    }

    static LinearLayout.LayoutParams margins(LinearLayout.LayoutParams p, int l, int t, int r, int b) {
        p.setMargins(l, t, r, b);
        return p;
    }

    static View space(Context c, int h) {
        View v = new View(c);
        v.setLayoutParams(new ViewGroup.LayoutParams(1, h));
        return v;
    }

    static View divider(Context c) {
        View v = new View(c);
        v.setBackgroundColor(LINE);
        v.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1));
        return v;
    }

    static String size(long bytes) {
        if (bytes >= (1L << 30)) return String.format(java.util.Locale.US, "%.1f GB", bytes / (double) (1L << 30));
        return String.format(java.util.Locale.US, "%.0f MB", bytes / (double) (1L << 20));
    }
}
