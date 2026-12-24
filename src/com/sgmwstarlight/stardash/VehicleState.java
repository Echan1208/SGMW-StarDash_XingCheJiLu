package com.sgmwstarlight.stardash;

import android.car.Car;
import android.car.hardware.CarPropertyValue;
import android.car.hardware.property.CarPropertyManager;
import android.content.Context;
import android.os.SystemClock;
import android.util.Log;
import android.util.SparseArray;
import android.util.SparseLongArray;
import java.util.Locale;

/**
 * Live vehicle signals from the head unit's VHAL (2025 Wuling Starlight). The only value ever
 * written is the instrument cluster backlight level, which sentry mode lowers and then restores.
 */
final class VehicleState {
    // Vendor property IDs of this head unit, in decimal.
    static final int SPEED = 559940320;      // 0x216002e0 VEHICLE_SPEED_AVERAGE_DRIVEN_ABS, km/h
    static final int GEAR = 557842502;       // 0x21400046 VEHICLE_ACTUAL_GEAR_STATUS: P10 D12 N13 R14
    static final int STEER = 559940335;      // 0x216002ef STEERING_WHEEL_ANGLE, degrees
    static final int BRAKE = 557842565;      // 0x21400085 BRAKEPEDALAPPLIED
    static final int ACCEL = 559939637;      // 0x21600035 ACCELERATOR_ACTUAL_POSITION
    // AUTOMATIC_VEHICLE_HOLD_STATUS (557843161) stays 0 while AutoHold holds on this model, so AutoHold is
    // derived instead: D/R, standing still, pedal released, brake lights still on.
    static final int BRAKE_LIGHT = 557842642; // 0x214000d2 BRAKE_LIGHT_ACTIVE
    static final int LEFT_TURN = 557842640;  // 0x214000d0 LEFT_TURN_LAMP_ACTIVE
    static final int RIGHT_TURN = 557842639; // 0x214000cf RIGHT_TURN_LAMP_ACTIVE
    static final int POSITION = 557842631;   // 0x214000c7 POSITION_LIGHT_ACTIVE (side/position lights)
    static final int EPB = 557843178;        // 0x214002ea ELECTRIC_PARK_BRAKE_STATUS: 2 in P (applied), 1 while driving
    static final int LOW_BEAM = 557842627;   // 0x214000c3 LOW_BEAM_INDICATION_ON
    static final int HIGH_BEAM = 557842622;  // 0x214000be HIGH_BEAM_INDICATION_ON
    // Doors. *_OPEN_SWITCH_ACTIVE turns 1 on the first pull of the inner handle,
    // which only unlocks that door (the passenger handle unlocks the passenger and both rear doors);
    // *_AJAR_SWITCH_ACTIVE turns 1 when the door actually opens on the second pull. DOOR_LOCK stays 1.
    static final int DRV_UNLOCKED = 557842663, PAS_UNLOCKED = 557842661, RL_UNLOCKED = 557842659, RR_UNLOCKED = 557842657;
    static final int DRV_AJAR = 557842664, PAS_AJAR = 557842662, RL_AJAR = 557842660, RR_AJAR = 557842658;
    /** Front passenger seat sensor (seatbelt reminder): 1 = occupied. There are no rear seat sensors. */
    static final int PAS_SEATED = 557842439;

    static final int[] IDS = {SPEED, GEAR, STEER, BRAKE, ACCEL, BRAKE_LIGHT, EPB, LEFT_TURN, RIGHT_TURN,
            POSITION, LOW_BEAM, HIGH_BEAM, DRV_UNLOCKED, PAS_UNLOCKED, RL_UNLOCKED, RR_UNLOCKED,
            DRV_AJAR, PAS_AJAR, RL_AJAR, RR_AJAR, PAS_SEATED};
    static final String[] NAMES = {"车速", "档位", "方向盘角度", "刹车踏板", "油门开度", "刹车灯", "电子手刹",
            "左转向灯", "右转向灯", "示廓灯", "近光灯", "远光灯", "主驾门解锁", "副驾门解锁", "左后门解锁", "右后门解锁",
            "主驾门打开", "副驾门打开", "左后门打开", "右后门打开", "副驾座椅有人"};
    /**
     * Other brake signals this car's system knows. The app does not use them; the signal page and the log show
     * them, because on some owners' cars BRAKE stays silent and one of these may be the one that moves.
     */
    static final int[] BRAKE_IDS = {557842483, 557842530, 557843574};
    static final String[] BRAKE_NAMES = {"刹车踏板开关（备选）", "刹车踏板位置（备选）", "刹车/离合开关（备选）"};
    // Brake lights can stay on about 1 s after the pedal is released without AutoHold.
    private static final long AVH_DEBOUNCE_MS = 1500;
    private long avhCandidateSinceMs = -1;
    private static final long TURN_LATCH_MS = 1200; // the lamp signal blinks; hold it on between blinks

    private final SparseArray<Object> values = new SparseArray<>();
    private final SparseArray<Boolean> ok = new SparseArray<>();
    /** When each signal last changed (elapsedRealtime); guarded by {@link #values}. */
    private final SparseLongArray changedAt = new SparseLongArray();
    /** Told about every change while a log is being recorded, else null. Called on the main thread. */
    interface Listener { void onSignal(int id, Object old, Object value); }
    volatile Listener listener;
    private volatile long leftSeenMs = -100000, rightSeenMs = -100000;
    private volatile int version;
    private Car car;
    private CarPropertyManager props;

    /** Made in {@link #start}, inside its try: the class cannot even load on systems without android.car. */
    private CarPropertyManager.CarPropertyEventCallback callback;

    private CarPropertyManager.CarPropertyEventCallback newCallback() {
        return new CarPropertyManager.CarPropertyEventCallback() {
            @Override
            public void onChangeEvent(CarPropertyValue value) {
                int id = value.getPropertyId();
                Object v = value.getValue();
                boolean changed;
                Object old;
                synchronized (values) {
                    old = values.get(id);
                    changed = v != null && !v.equals(old);
                    values.put(id, v);
                    if (changed) changedAt.put(id, SystemClock.elapsedRealtime());
                }
                Listener l = listener;
                if (changed && l != null) l.onSignal(id, old, v);
                if (id == LEFT_TURN && asInt(v) == 1) leftSeenMs = SystemClock.elapsedRealtime();
                if (id == RIGHT_TURN && asInt(v) == 1) rightSeenMs = SystemClock.elapsedRealtime();
                version++;
            }

            @Override
            public void onErrorEvent(int propId, int zone) {
            }
        };
    }

    void start(Context context) {
        try {
            callback = newCallback();
            car = Car.createCar(context);
            props = (CarPropertyManager) car.getCarManager(Car.PROPERTY_SERVICE);
        } catch (Throwable t) {
            Log.w("StarDash", "car service unavailable", t);
            return;
        }
        for (int id : IDS) {
            boolean continuous = id == SPEED || id == STEER || id == ACCEL;
            boolean registered;
            try {
                registered = props.registerCallback(callback, id, continuous ? 10f : 0f);
            } catch (Throwable t) {
                registered = false;
                Log.w("StarDash", "register failed 0x" + Integer.toHexString(id) + " " + t);
            }
            ok.put(id, registered);
            // On-change properties are not pushed until they change on this head unit, so read them once now.
            if (registered) {
                try {
                    Object v = (id & 0x00ff0000) == 0x00600000 ? (Object) props.getFloatProperty(id, 0)
                            : (Object) props.getIntProperty(id, 0);
                    synchronized (values) {
                        if (values.get(id) == null) values.put(id, v);
                    }
                } catch (Throwable t) {
                    Log.w("StarDash", "initial read failed 0x" + Integer.toHexString(id) + " " + t);
                }
            }
        }
    }

    /** Instrument cluster backlight request (the stock settings write 2..11 for levels 1..10; 1 = "dimming closed"). */
    static final int IC_BACKLIGHT_REQUEST = 557842971, IC_BACKLIGHT_STATUS = 557842601;

    /** Writes an int property; returns null on success or the error text. */
    String setInt(int id, int value) {
        if (props == null) return "car service unavailable";
        try {
            props.setIntProperty(id, 0, value);
            return null;
        } catch (Throwable t) {
            return t.toString();
        }
    }

    int readInt(int id) {
        try {
            return props == null ? -1 : props.getIntProperty(id, 0);
        } catch (Throwable t) {
            return -1;
        }
    }

    /** Current value of any signal straight from the car service, or null if it cannot be read. */
    Object read(int id) {
        try {
            return props == null ? null : props.getProperty(id, 0).getValue();
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * Whether the car has sent this signal since the system started. The car service also answers with a
     * default value for signals that never arrive; those have no time stamp.
     */
    boolean received(int id) {
        synchronized (values) {
            if (changedAt.get(id) != 0) return true;
        }
        try {
            return props == null || props.getProperty(id, 0).getTimestamp() != 0;
        } catch (Throwable t) {
            return true; // unknown; do not raise a false alarm
        }
    }

    /** When the signal last changed (elapsedRealtime), or 0 if it has not since the app started. */
    long changedAt(int id) {
        synchronized (values) {
            return changedAt.get(id);
        }
    }

    boolean serviceOk() {
        return props != null;
    }

    /** What the app takes a raw value to mean, or null if it does not know this value. */
    static String meaning(int id, Object v) {
        if (v == null) return null;
        int i = asInt(v);
        switch (id) {
            case SPEED: return String.format(Locale.US, "%.1f km/h", asFloat(v));
            case STEER: return String.format(Locale.US, "%+.1f°", asFloat(v));
            case ACCEL: return String.format(Locale.US, "%.0f%%", asFloat(v));
            case GEAR: return "-".equals(gearName(i)) ? null : gearName(i) + " 挡";
            case EPB: return i == 2 ? "已拉起" : i == 1 ? "已松开" : null;
            default:
        }
        if (i != 0 && i != 1) return null;
        boolean on = i == 1;
        switch (id) {
            case BRAKE: return on ? "踩下" : "松开";
            case DRV_UNLOCKED: case PAS_UNLOCKED: case RL_UNLOCKED: case RR_UNLOCKED: return on ? "已解锁" : "未解锁";
            case DRV_AJAR: case PAS_AJAR: case RL_AJAR: case RR_AJAR: return on ? "打开" : "关闭";
            case PAS_SEATED: return on ? "有人" : "没人";
            default: return on ? "亮" : "灭";
        }
    }

    void stop() {
        try {
            if (props != null) props.unregisterCallback(callback);
            if (car != null) car.disconnect();
        } catch (Throwable ignored) {
        }
    }

    int version() {
        return version;
    }

    boolean available(int id) {
        Boolean b = ok.get(id);
        return b != null && b;
    }

    Object raw(int id) {
        synchronized (values) {
            return values.get(id);
        }
    }

    boolean known(int id) {
        return raw(id) != null;
    }

    float speed() { return asFloat(raw(SPEED)); }
    int gear() { Object v = raw(GEAR); return v == null ? -1 : asInt(v); }
    float steer() { return asFloat(raw(STEER)); }
    boolean brake() { return asInt(raw(BRAKE)) == 1; }
    float accel() { return asFloat(raw(ACCEL)); }
    /** AutoHold holding the car: in D or R, standing still, pedal released, brake lights on, for 1.5 s. */
    synchronized boolean autoHold() {
        int g = gear();
        boolean candidate = (g == 12 || g == 14) && known(SPEED) && speed() < 0.5f && !brake()
                && asInt(raw(BRAKE_LIGHT)) == 1;
        long now = SystemClock.elapsedRealtime();
        if (!candidate) {
            avhCandidateSinceMs = -1;
            return false;
        }
        if (avhCandidateSinceMs < 0) avhCandidateSinceMs = now;
        return now - avhCandidateSinceMs >= AVH_DEBOUNCE_MS;
    }
    /** A door switch signal (see DRV_UNLOCKED etc.); false while unknown. */
    boolean on(int id) { return asInt(raw(id)) == 1; }
    boolean positionLight() { return asInt(raw(POSITION)) == 1; }
    boolean epbApplied() { return asInt(raw(EPB)) == 2; }
    boolean lowBeam() { return asInt(raw(LOW_BEAM)) == 1; }
    boolean highBeam() { return asInt(raw(HIGH_BEAM)) == 1; }

    boolean leftTurn() {
        return asInt(raw(LEFT_TURN)) == 1 || SystemClock.elapsedRealtime() - leftSeenMs < TURN_LATCH_MS;
    }

    boolean rightTurn() {
        return asInt(raw(RIGHT_TURN)) == 1 || SystemClock.elapsedRealtime() - rightSeenMs < TURN_LATCH_MS;
    }

    static String gearName(int g) {
        switch (g) {
            case 10: return "P";
            case 12: return "D";
            case 13: return "N";
            case 14: return "R";
            default: return "-";
        }
    }

    static int asInt(Object v) {
        if (v instanceof Integer) return (Integer) v;
        if (v instanceof Float) return Math.round((Float) v);
        if (v instanceof Boolean) return ((Boolean) v) ? 1 : 0;
        if (v instanceof Long) return (int) (long) (Long) v;
        return 0;
    }

    static float asFloat(Object v) {
        if (v instanceof Float) return (Float) v;
        if (v instanceof Integer) return (Integer) v;
        if (v instanceof Double) return (float) (double) (Double) v;
        return 0f;
    }
}
