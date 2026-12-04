package com.sgmwstarlight.stardash;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.util.Log;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * The status strip burned under the camera mosaic: date and time, speed, gear, then icons.
 * Redrawn a few times a second on its own thread; the capture thread only copies the NV12 bytes.
 */
final class InfoBar {
    static final int W = 1280, H = 48;
    private static final float CY = 24;
    private static final int BG = Color.BLACK, DIM = Color.rgb(78, 84, 94), TEXT = Color.rgb(235, 238, 242);
    private static final int GREEN = Color.rgb(61, 220, 151), AMBER = Color.rgb(255, 184, 0), RED = Color.rgb(255, 69, 72),
            BLUE = Color.rgb(77, 166, 255), WHITE = Color.WHITE;

    private final Bitmap bitmap = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888);
    private final Canvas canvas = new Canvas(bitmap);
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mono = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final ByteBuffer rgba = ByteBuffer.allocateDirect(W * H * 4);
    private final ByteBuffer[] nv12 = {ByteBuffer.allocateDirect(W * H * 3 / 2), ByteBuffer.allocateDirect(W * H * 3 / 2)};
    private volatile ByteBuffer ready;
    private int next;
    private Bitmap snapshot;
    private final SimpleDateFormat clock = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US);

    /**
     * Icon images (assets/bar, drawn at 3x and shown at 36 x 28): one off and one on image per
     * signal, colours included. Brake and accelerator pedals keep the drawn shapes.
     */
    private static final String[] ICONS = {"parking-brake", "auto-hold", "turn-left", "turn-right",
            "position-lights", "low-beam", "high-beam"};
    private static final int EPB = 0, AVH = 1, LEFT = 2, RIGHT = 3, POSITION = 4, LOW = 5, HIGH = 6;
    private static final int ICON_W = 36, ICON_H = 28;
    /** [icon][0 off, 1 on] */
    private final Bitmap[][] icons = new Bitmap[ICONS.length][2];
    private final Paint iconPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);

    InfoBar(Context c) {
        for (int i = 0; i < ICONS.length; i++) {
            for (int on = 0; on < 2; on++) icons[i][on] = loadIcon(c, "bar/" + ICONS[i] + (on == 1 ? "-on" : "-off") + ".png");
        }
        mono.setTypeface(Typeface.create(Typeface.MONOSPACE, Typeface.BOLD));
        mono.setTextSize(24);
        mono.setColor(TEXT);
        text.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        fill.setStyle(Paint.Style.FILL);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeCap(Paint.Cap.ROUND);
        stroke.setStrokeJoin(Paint.Join.ROUND);
    }

    /** The bar as last drawn, for the app's home page. */
    synchronized Bitmap snapshot() {
        return snapshot;
    }

    /** Latest bar for the encoder, or null before the first draw. */
    ByteBuffer ready() {
        return ready;
    }

    void draw(VehicleState v, String mode) {
        canvas.drawColor(BG);
        float x = 14;
        canvas.drawText(clock.format(new Date()), x, 33, mono);
        x += mono.measureText("0000-00-00 00:00:00") + 26;

        // Speed stays as text.
        boolean speedKnown = v.known(VehicleState.SPEED);
        String speed = speedKnown ? String.valueOf(Math.round(v.speed())) : "--";
        // Numbers sit right-aligned in slots sized for three digits, so nothing after them moves.
        x = drawSlot(x, "888", speed, 28, speedKnown ? WHITE : DIM) + 5;
        x = drawText(x, "km/h", 16, DIM) + 20;

        // Gear letter in a rounded box.
        int gear = v.gear();
        int gearColor = gear == 12 ? GREEN : gear == 14 ? RED : gear == 10 ? BLUE : DIM;
        x = gearChip(x, VehicleState.gearName(gear), gearColor) + 22;

        // Steering wheel + angle
        steering(x + 15, TEXT);
        x += 36;
        String angle = v.known(VehicleState.STEER) ? String.format(Locale.US, "%+.0f°", v.steer()) : "--";
        x = drawSlot(x, "-888°", angle, 21, TEXT) + 22;

        // Brake pedal: red while pressed.
        pedal(x, 26, 22, v.brake() ? RED : DIM);
        x += 26 + 18;

        // Accelerator pedal: green while pressed, plus 0-100 %.
        boolean accelKnown = v.known(VehicleState.ACCEL);
        int accel = accelKnown ? Math.max(0, Math.min(100, Math.round(v.accel()))) : 0;
        pedal(x, 15, 28, accel > 0 ? GREEN : DIM);
        x += 15 + 8;
        x = drawSlot(x, "100%", accelKnown ? accel + "%" : "--", 21, TEXT) + 22;

        // Parking brake, AutoHold, turn signals and lights: icon images, centred where the icon
        // design puts them, measured from the parking brake.
        float p = x + 18.5f;
        icon(EPB, v.epbApplied(), p);
        icon(AVH, v.autoHold(), p + 50);
        icon(LEFT, v.leftTurn(), p + 99.5f);
        icon(RIGHT, v.rightTurn(), p + 130.5f);
        icon(POSITION, v.positionLight(), p + 182);
        icon(LOW, v.lowBeam(), p + 235);
        icon(HIGH, v.highBeam(), p + 285);

        if (mode != null) {
            text.setTextSize(17);
            text.setColor(AMBER);
            canvas.drawText(mode, W - 14 - text.measureText(mode), 31, text);
        }

        rgba.rewind();
        bitmap.copyPixelsToBuffer(rgba);
        synchronized (this) {
            snapshot = bitmap.copy(Bitmap.Config.ARGB_8888, false);
        }
        ByteBuffer out = nv12[next];
        Native.rgbaToNv12(rgba, out, W, H);
        ready = out;
        next ^= 1;
    }

    // ------------------------------------------------------------------ drawing helpers

    /** Draws {@code s} right-aligned in a slot as wide as {@code widest}; returns the slot's right edge. */
    private float drawSlot(float x, String widest, String s, float size, int color) {
        text.setTextSize(size);
        float slot = text.measureText(widest);
        text.setColor(color);
        canvas.drawText(s, x + slot - text.measureText(s), CY + size * 0.36f, text);
        return x + slot;
    }

    private float drawText(float x, String s, float size, int color) {
        text.setTextSize(size);
        text.setColor(color);
        canvas.drawText(s, x, CY + size * 0.36f, text);
        return x + text.measureText(s);
    }

    private float gearChip(float x, String g, int color) {
        text.setTextSize(22);
        float w = Math.max(30, text.measureText(g) + 16);
        rect.set(x, 10, x + w, 38);
        fill.setColor(color);
        canvas.drawRoundRect(rect, 7, 7, fill);
        text.setColor(BG);
        canvas.drawText(g, x + (w - text.measureText(g)) / 2, CY + 8, text);
        return x + w;
    }

    private void steering(float cx, int color) {
        stroke.setColor(color);
        stroke.setStrokeWidth(3);
        canvas.drawCircle(cx, CY, 13, stroke);
        fill.setColor(color);
        canvas.drawCircle(cx, CY + 1, 4, fill);
        canvas.drawLine(cx - 12, CY - 1, cx - 4, CY + 1, stroke);
        canvas.drawLine(cx + 12, CY - 1, cx + 4, CY + 1, stroke);
        canvas.drawLine(cx, CY + 5, cx, CY + 12, stroke);
    }

    /** A pedal: rounded plate with grooves. */
    private void pedal(float x, float w, float h, int color) {
        float top = CY - h / 2;
        rect.set(x, top, x + w, top + h);
        fill.setColor(color);
        canvas.drawRoundRect(rect, 4, 4, fill);
        stroke.setColor(BG);
        stroke.setStrokeWidth(2);
        for (int i = 1; i <= 3; i++) {
            float y = top + h * i / 4f;
            canvas.drawLine(x + 3, y, x + w - 3, y, stroke);
        }
    }

    /** Draws icon {@code i} (on or off) centred at {@code cx}. */
    private void icon(int i, boolean on, float cx) {
        Bitmap b = icons[i][on ? 1 : 0];
        if (b != null) canvas.drawBitmap(b, cx - ICON_W / 2f, CY - ICON_H / 2f, iconPaint);
    }

    /** An icon from assets, scaled from 3x to 36 x 28 in two halving-ish steps so thin lines stay smooth. */
    private static Bitmap loadIcon(Context c, String asset) {
        try (InputStream in = c.getAssets().open(asset)) {
            Bitmap big = BitmapFactory.decodeStream(in);
            if (big == null) return null;
            Bitmap mid = Bitmap.createScaledBitmap(big, ICON_W * 2, ICON_H * 2, true);
            Bitmap out = Bitmap.createScaledBitmap(mid, ICON_W, ICON_H, true);
            if (mid != big) mid.recycle();
            big.recycle();
            return out;
        } catch (Exception e) {
            Log.w("StarDash", "info bar icon " + asset + " missing: " + e);
            return null;
        }
    }
}
