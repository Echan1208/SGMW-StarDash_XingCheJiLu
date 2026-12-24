package com.sgmwstarlight.stardash;

import android.content.pm.PackageInfo;
import android.os.Build;
import android.os.SystemClock;
import android.util.Log;
import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentLinkedQueue;

/**
 * A 30-second log for finding out why something does not work on another owner's car, saved as
 * StarDash/Log/yyyyMMdd_HHmmss.txt: car and system, permissions, settings, what is being recorded, the
 * signals the app uses, and every other vehicle signal that moves meanwhile. The last part is what shows
 * which signal another model uses for, say, the brake pedal: standing still, only a handful move by themselves.
 *
 * Owners pass these files around, so nothing that identifies a car or a place goes in: no text signals
 * (the VIN is one), no position, map or serial numbers, and system properties only from a fixed list.
 */
final class DiagLog {
    private static final String TAG = "StarDash";
    static final int SECONDS = 30;
    static final File DIR = new File(Storage.ROOT, "Log");
    private static final String HAL = "android.hardware.automotive.vehicle@2.0::IVehicle/default";
    /** System properties worth having. Not persist.vendor.sgmw.car.info.code: that is the VIN. */
    private static final String[][] PROPS = {
            {"品牌", "persist.vendor.exconfig.vehicle.brand"}, {"车型代码", "persist.vendor.sgmw.vehicle.model"},
            {"动力类型", "persist.vendor.sgmw.hybrid.type"}, {"变速箱类型", "persist.vendor.sgmw.gearbox.type"},
            {"360 影像类型", "persist.vendor.sgmw.360dv.type"}, {"AutoHold 配置", "persist.vendor.sgmw.support.auto.hold"},
            {"车机软件号", "persist.vendor.sgmw.ecu.software.code"}, {"MCU 版本", "persist.vendor.sgmw.mcu.software.version"},
            {"芯片平台", "ro.board.platform"}, {"系统版本号", "ro.build.display.id"}};
    private static final int MAX_STEPS = 40;

    private static volatile DiagLog running;
    private static volatile String[] result;

    private final RecorderService service;
    private final long t0 = SystemClock.elapsedRealtime();
    private final ConcurrentLinkedQueue<String> events = new ConcurrentLinkedQueue<>();
    private final Map<Integer, String> names = new HashMap<>();
    private BufferedWriter out;

    private DiagLog(RecorderService service) {
        this.service = service;
    }

    /** Starts recording a log; does nothing if one is being recorded. */
    static synchronized void start(RecorderService service) {
        if (running != null) return;
        DiagLog log = new DiagLog(service);
        running = log;
        result = null;
        new Thread(log::run, "DiagLog").start();
    }

    /** Seconds until the log is complete, or -1 when none is being recorded. */
    static int secondsLeft() {
        DiagLog log = running;
        if (log == null) return -1;
        return (int) Math.max(0, SECONDS - (SystemClock.elapsedRealtime() - log.t0) / 1000);
    }

    /** Title and message about the log that just ended, once; else null. */
    static synchronized String[] takeResult() {
        String[] r = result;
        result = null;
        return r;
    }

    private void run() {
        File file = new File(DIR, new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date()) + ".txt");
        String[] end;
        try {
            if (!DIR.isDirectory() && !DIR.mkdirs()) throw new IOException("无法创建 StarDash/Log 文件夹");
            try (BufferedWriter w = new BufferedWriter(new OutputStreamWriter(new FileOutputStream(file), StandardCharsets.UTF_8))) {
                out = w;
                capture();
            }
            Log.i(TAG, "log saved: " + file.getName() + ", " + file.length() + " bytes");
            end = new String[]{"日志已保存", "内部存储/StarDash/Log/" + file.getName()};
        } catch (IOException | RuntimeException e) {
            Log.w(TAG, "log failed", e);
            end = new String[]{"日志保存失败", Permissions.storageMissing(service) ? "缺少存储权限，无法保存日志。" : String.valueOf(e.getMessage())};
        }
        synchronized (DiagLog.class) {
            result = end;
            running = null;
        }
    }

    private void capture() throws IOException {
        VehicleState vehicle = service.vehicle;
        loadNames();
        line("StarDash 行车记录 · 诊断日志（" + SECONDS + " 秒）");
        line("开始时间  " + new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(new Date()));
        line("不含车架号、位置、账号等个人信息");

        title("车辆信息");
        table(car());
        title("App 权限");
        Map<String, String> permissions = Permissions.status(service);
        table(permissions);
        title("设置");
        Map<String, String> settings = settings();
        table(settings);
        title("录制状态");
        Map<String, String> recording = recording();
        table(recording);
        title("App 使用的车辆信号（开始时）");
        for (int i = 0; i < VehicleState.IDS.length; i++) line(signal(VehicleState.IDS[i], VehicleState.NAMES[i]));
        line("AutoHold（推断）  " + (vehicle.autoHold() ? "工作中" : "未工作"));

        title(SECONDS + " 秒内的变化（每秒一行状态，★ 为发生变化的那一刻）");
        AllSignals all = new AllSignals();
        Thread reader = new Thread(all, "DiagSignals");
        vehicle.listener = (id, old, v) -> {
            // Speed, steering and accelerator move all the time; the line per second has them.
            if (id == VehicleState.SPEED || id == VehicleState.STEER || id == VehicleState.ACCEL) return;
            events.add(stamp() + "  ★ " + name(id) + "  " + show(id, old) + " → " + show(id, v));
        };
        try {
            reader.start();
            boolean hold = vehicle.autoHold();
            for (int second = 0; second <= SECONDS; ) {
                drain();
                boolean h = vehicle.autoHold();
                if (h != hold) line(stamp() + "  ★ AutoHold（推断）  " + (h ? "工作中" : "未工作"));
                hold = h;
                if (elapsed() >= second * 1000L) {
                    second++;
                    permissions = changes("权限", permissions, Permissions.status(service));
                    settings = changes("设置", settings, settings());
                    recording = changes("录制", recording, recording());
                    line(stamp() + "  " + status());
                    out.flush();
                }
                SystemClock.sleep(50);
            }
            drain();
        } finally {
            vehicle.listener = null;
            all.stop = true;
        }
        try {
            reader.join(15_000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        all.write();
        title("App 运行日志");
        appLog();
    }

    // ------------------------------------------------------------------ what the app knows

    private Map<String, String> car() {
        Map<String, String> m = new LinkedHashMap<>();
        try {
            PackageInfo p = service.getPackageManager().getPackageInfo(service.getPackageName(), 0);
            m.put("App 版本", p.versionName + "（" + p.versionCode + "）");
        } catch (android.content.pm.PackageManager.NameNotFoundException ignored) {
        }
        m.put("Android", Build.VERSION.RELEASE + "（SDK " + Build.VERSION.SDK_INT + "）");
        for (String[] p : PROPS) {
            String v = AdbLink.getprop(p[1]).trim();
            m.put(p[0], v.isEmpty() ? "（空）" : v);
        }
        m.put("是否为适配车型", CarCheck.isSupported() ? "是（2025 款星光）" : "否");
        m.put("车辆信号服务", service.vehicle.serviceOk() ? "正常" : "不可用，读不到任何车辆信号");
        m.put("本机剩余空间", Ui.size(Storage.freeBytes()));
        return m;
    }

    private Map<String, String> recording() {
        Recorder r = service.recorder;
        Map<String, String> m = new LinkedHashMap<>();
        boolean failed = r.lastError.startsWith("无法写入存储");
        String on = !r.recordingWanted() ? "否（已停止录制）" : !r.sourceOk ? "否（等待 360 画面）"
                : failed ? "否（无法保存）" : r.encoding ? "是" : "否（正在启动）";
        m.put("正在录制", on);
        m.put("视频类型", "是".equals(on) ? type(r) : "无");
        m.put("哨兵模式", r.sentry ? "开" : "关");
        m.put("当前文件", r.currentFile.isEmpty() ? "无" : r.currentFile);
        m.put("错误信息", r.lastError.isEmpty() ? "无" : r.lastError);
        return m;
    }

    private static String type(Recorder r) {
        return r.mode == Recorder.Mode.DRIVE ? "行车" : r.mode == Recorder.Mode.PARKING ? "停车缩时" : "停车事件";
    }

    private Map<String, String> settings() {
        Config c = service.config;
        Map<String, String> m = new LinkedHashMap<>();
        m.put("开机自动录制", on(c.autoStart()));
        m.put("视频编码", c.hevc() ? "H.265" : "H.264");
        m.put("码率", c.bitrateMbps() + " Mbps");
        m.put("烧录车辆状态", on(c.infoBar()));
        m.put("烧录摄像头位置", on(c.camLabels()));
        m.put("存储位置", c.usbStorage() ? "U盘" + (Storage.usbRoot == null ? "（未插入）" : "") : "本机");
        m.put("存储配额", c.usbStorage() ? "U盘 " + c.prefs().getInt("usbQuotaGb", 0) + " GB（0 为默认最大）" : c.quotaGb() + " GB");
        m.put("启用停车监控", on(c.parking()));
        m.put("进入延时", c.parkDelaySec() + " 秒");
        m.put("缩时帧率", "每秒 " + c.timelapseFps() + " 帧");
        m.put("画面变动录制", on(c.motion()));
        m.put("变动灵敏度", String.valueOf(c.motionLevel()));
        m.put("启用悬浮画面", on(c.mirror()));
        m.put("转向灯显示侧后方", on(c.ruleTurn()));
        m.put("高速刹车显示后方", on(c.ruleBrake()));
        m.put("显示车速", c.brakeShowKmh() + " km/h");
        m.put("收回车速", c.brakeHideKmh() + " km/h");
        m.put("侧后方来车预警", on(c.blindSpot()));
        m.put("开门预警", on(c.doorWarn()));
        m.put("预警提示音", on(c.blindSpotSound()));
        return m;
    }

    private static String on(boolean v) {
        return v ? "开" : "关";
    }

    private String status() {
        Recorder r = service.recorder;
        VehicleState v = service.vehicle;
        String rec = recording().get("正在录制");
        return ("是".equals(rec) ? "录制中·" + type(r) : "未录制")
                + String.format(Locale.US, "  画面 %.1f 帧  编码 %.1f 帧", r.sourceFps, r.encodedFps)
                + "  车速 " + show(VehicleState.SPEED) + "  档位 " + show(VehicleState.GEAR)
                + "  刹车 " + show(VehicleState.BRAKE) + "  刹车灯 " + show(VehicleState.BRAKE_LIGHT)
                + "  油门 " + show(VehicleState.ACCEL) + "  方向盘 " + show(VehicleState.STEER)
                + "  手刹 " + show(VehicleState.EPB);
    }

    private String show(int id) {
        return show(id, service.vehicle.raw(id));
    }

    private static String show(int id, Object v) {
        if (v == null) return "无数据";
        String m = VehicleState.meaning(id, v);
        return m == null ? "未知值 " + v : m;
    }

    private String signal(int id, String name) {
        VehicleState v = service.vehicle;
        Object raw = v.raw(id);
        String state = !v.available(id) ? "读不到" : raw == null ? "没有数据" : !v.received(id) ? "开机后没收到过（显示的是默认值）"
                : VehicleState.meaning(id, raw) == null ? "数值异常" : "正常";
        return String.format(Locale.US, "%s  0x%08x  原始值 %s  %s  [%s]", name, id, raw, show(id, raw), state);
    }

    private static String name(int id) {
        for (int i = 0; i < VehicleState.IDS.length; i++) if (VehicleState.IDS[i] == id) return VehicleState.NAMES[i];
        return String.format("0x%08x", id);
    }

    // ------------------------------------------------------------------ all vehicle signals

    /** One signal's value in a dump; {@code received} is false if the car never sent it. */
    static final class Value {
        final String text;
        final boolean received;

        Value(String text, boolean received) {
            this.text = text;
            this.received = received;
        }
    }

    /** The values a signal took, as "+5.1s=1" steps. */
    private static final class Track {
        final List<String> steps = new ArrayList<>();
        String last;
        int changes;
    }

    /**
     * Reads every signal about once a second through the root shell (an app may only read the few signals its
     * permissions cover) and keeps what changes. Costs the car service some work, so only while a log is recorded.
     */
    private final class AllSignals implements Runnable {
        volatile boolean stop;
        private String error;
        private int reads;
        private Map<Long, Value> first;
        private final TreeMap<Long, Track> changed = new TreeMap<>();

        @Override
        public void run() {
            try {
                read();
            } catch (RuntimeException e) {
                error = e.toString();
            }
        }

        private void read() {
            String hal = HAL;
            Map<Long, Value> last = null;
            while (!stop) {
                long started = SystemClock.elapsedRealtime();
                // Only the numbers: text signals sit further right and are cut off here.
                RootShell.Result r = RootShell.run("lshal debug " + RootShell.q(hal)
                        + " 2>/dev/null | grep '^\\[' | cut -d, -f1-7 | tr -d ' '", 15);
                if (r.code == -1) {
                    error = r.out;
                    return;
                }
                Map<Long, Value> now = parse(r.out);
                if (now.isEmpty()) {
                    if (last != null || !hal.equals(HAL)) {
                        error = "车辆信号服务没有返回数据";
                        return;
                    }
                    String found = RootShell.run("lshal -i 2>/dev/null | grep automotive.vehicle; service list | grep -i automotive.vehicle", 15).out;
                    hal = found.split("\\s+")[0];
                    if (!hal.contains("::IVehicle/") || hal.equals(HAL)) {
                        error = "这台车机的信号服务和适配车型不同：" + (found.isEmpty() ? "没找到" : found);
                        return;
                    }
                    continue;
                }
                synchronized (this) {
                    if (first == null) {
                        first = now;
                        events.add(stamp() + "  已读到车辆全部 " + now.size() + " 个信号的初始值");
                    } else {
                        for (Map.Entry<Long, Value> e : now.entrySet()) {
                            Value before = last.get(e.getKey());
                            if (before == null || before.text.equals(e.getValue().text)) continue;
                            Track t = changed.get(e.getKey());
                            if (t == null) {
                                changed.put(e.getKey(), t = new Track());
                                t.steps.add("开始=" + before.text);
                            }
                            t.changes++;
                            if (t.steps.size() < MAX_STEPS) t.steps.add(offset() + "=" + e.getValue().text);
                        }
                    }
                    reads++;
                }
                last = now;
                long wait = 1000 - (SystemClock.elapsedRealtime() - started);
                while (wait > 0 && !stop) {
                    SystemClock.sleep(Math.min(wait, 100));
                    wait -= 100;
                }
            }
        }

        synchronized void write() throws IOException {
            title("刹车相关的全部信号（App 目前用的是 0x21400085）");
            if (first == null) {
                line("没有读到：" + (error == null ? "超时" : error));
                return;
            }
            for (Map.Entry<Long, Value> e : first.entrySet()) {
                String n = names.get(prop(e.getKey()));
                if (n != null && n.matches(".*(BRAK|PEDAL).*")) line(row(e.getKey()));
            }
            title("期间变化过的全部信号（共 " + changed.size() + " 个；约每秒读一次，读了 " + reads + " 次，时间最多晚 1 秒）");
            for (int pass = 0; pass < 2; pass++) { // switches first, measured values after them
                for (Long key : changed.keySet()) {
                    if (isFloat(prop(key)) == (pass == 1)) line(row(key));
                }
            }
            if (error != null) line("读取中断：" + error);
            int silent = 0;
            for (Value v : first.values()) if (!v.received) silent++;
            title("车辆发送过的全部信号初始值（另有 " + silent + " 个开机后没收到过，不列出）");
            for (Map.Entry<Long, Value> e : first.entrySet()) {
                if (e.getValue().received) line(label(e.getKey()) + "  " + e.getValue().text);
            }
        }

        private String row(long key) {
            Track t = changed.get(key);
            Value v = first.get(key);
            if (t == null) return label(key) + "  " + v.text + "  没有变化" + (v.received ? "" : "，开机后没收到过");
            return label(key) + "  变化 " + t.changes + " 次：" + String.join(" → ", t.steps)
                    + (t.changes >= MAX_STEPS ? " …" : "");
        }

        private String label(long key) {
            int prop = prop(key);
            String n = names.get(prop);
            int area = (int) key;
            String used = name(prop);
            return String.format("0x%08x", prop) + (area == 0 ? "" : "/" + area) + "  " + (n == null ? "（无名称）" : n)
                    + (used.startsWith("0x") ? "" : "（" + used + "）");
        }
    }

    private static int prop(long key) {
        return (int) (key >> 32);
    }

    private static boolean isFloat(int prop) {
        int type = prop & 0x00ff0000;
        return type == 0x00600000 || type == 0x00610000;
    }

    /** Whether a signal may go into the log: numbers only, nothing that says where the car is or which one it is. */
    private boolean allowed(int prop) {
        int type = prop & 0x00ff0000;
        String n = names.get(prop);
        // Without a name there is no telling whether a measured value is a coordinate.
        if (n == null) return type == 0x00200000 || type == 0x00400000;
        if (type != 0x00200000 && type != 0x00400000 && type != 0x00410000 && !isFloat(prop)) return false;
        return !n.matches(".*(LATITUDE|LONGITUDE|ALTITUDE_INFO|IDENTIFI|VIN_|_VIN|MAP_|_MAP|MAC_|SERIAL|CHIP_ID|ODOMETER).*");
    }

    /** Reads the lines of a dump: "[301]:{.timestamp=…,.areaId=0,.prop=557842565,.status=AVAILABLE,.value={.int32Values=[1]{0},…". */
    private Map<Long, Value> parse(String dump) {
        Map<Long, Value> m = new TreeMap<>();
        int at = 0;
        while (at < dump.length()) {
            int end = dump.indexOf('\n', at);
            if (end < 0) end = dump.length();
            String l = dump.substring(at, end);
            at = end + 1;
            String prop = part(l, ".prop=", ','), area = part(l, ".areaId=", ',');
            if (prop == null || area == null) continue;
            String v = part(l, ".int32Values=[", '}');
            if (v == null || v.startsWith("0]")) v = part(l, ".floatValues=[", '}');
            if (v == null || v.startsWith("0]")) continue;
            v = v.substring(v.indexOf('{') + 1);
            try {
                int id = Integer.parseInt(prop);
                if (!allowed(id)) continue;
                if (isFloat(id)) v = v.replaceAll("\\.?0+(?=,|$)", "");
                m.put(((long) id << 32) | (Integer.parseInt(area) & 0xffffffffL), new Value(v.isEmpty() ? "0" : v,
                        !"0".equals(part(l, ".timestamp=", ','))));
            } catch (NumberFormatException ignored) {
            }
        }
        return m;
    }

    private static String part(String l, String key, char stop) {
        int a = l.indexOf(key);
        if (a < 0) return null;
        a += key.length();
        int b = l.indexOf(stop, a);
        return b < 0 ? null : l.substring(a, b);
    }

    /** The car system's own signal names, so they also fit other models. */
    private void loadNames() {
        try {
            for (Field f : Class.forName("android.car.VehiclePropertyIds").getFields()) {
                if (f.getType() != int.class || !Modifier.isStatic(f.getModifiers())) continue;
                int id = f.getInt(null);
                String old = names.get(id);
                names.put(id, old == null ? f.getName() : old + "/" + f.getName());
            }
        } catch (ReflectiveOperationException | LinkageError e) {
            Log.w(TAG, "no signal names: " + e);
        }
    }

    // ------------------------------------------------------------------ writing

    private void appLog() throws IOException {
        // An app only gets to see its own lines.
        java.lang.Process p = new ProcessBuilder("logcat", "-d", "-b", "main,crash", "-v", "time", "-t", "400",
                "StarDash:V", "AndroidRuntime:E", "DEBUG:F", "*:S").redirectErrorStream(true).start();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
            String l;
            while ((l = r.readLine()) != null) line(l);
        } finally {
            p.destroy();
        }
    }

    private long elapsed() {
        return SystemClock.elapsedRealtime() - t0;
    }

    private String offset() {
        return String.format(Locale.US, "+%.1fs", elapsed() / 1000f);
    }

    private String stamp() {
        return new SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(new Date()) + " " + offset();
    }

    private void drain() throws IOException {
        String e;
        while ((e = events.poll()) != null) line(e);
    }

    /** Writes what differs from {@code before} and returns {@code now}. */
    private Map<String, String> changes(String what, Map<String, String> before, Map<String, String> now) throws IOException {
        for (Map.Entry<String, String> e : now.entrySet()) {
            String old = before.get(e.getKey());
            if (!e.getValue().equals(old)) line(stamp() + "  ★ " + what + "·" + e.getKey() + "  " + old + " → " + e.getValue());
        }
        return now;
    }

    private void table(Map<String, String> m) throws IOException {
        for (Map.Entry<String, String> e : m.entrySet()) line(e.getKey() + "  " + e.getValue());
    }

    private void title(String t) throws IOException {
        out.write("\n==== " + t + " ====\n");
    }

    private void line(String s) throws IOException {
        out.write(s);
        out.write('\n');
    }
}
