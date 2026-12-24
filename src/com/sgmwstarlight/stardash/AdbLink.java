package com.sgmwstarlight.stardash;

import android.net.LocalSocket;
import android.net.LocalSocketAddress;
import android.os.Build;
import android.os.SystemClock;
import android.util.Log;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.concurrent.TimeUnit;

/**
 * One connection to the head unit's own debugging service (adbd). Uses port 5557 if it is open. Head units
 * leave the factory with it closed; then this makes adbd listen for as long as the app needs it. Not on the
 * port, though: adbd asks for no key and runs as root, so it must not become reachable from the Wi-Fi. It
 * listens on a local socket instead, which only programs on the head unit itself can reach. (Limiting the
 * port to localhost does not work: this adbd accepts the setting but never listens.)
 * The setting is not persistent, a restart clears it too. A port that is open already is never touched.
 */
final class AdbLink implements Closeable {
    private static final String TAG = "StarDash";
    private static final int PORT = 5557;
    private static final String LISTEN = "service.adb.listen_addrs", SOCKET = "stardash-adb",
            LOCAL_ONLY = "localabstract:" + SOCKET;
    /** adbd reads {@link #LISTEN} from Android 12 on; older ones can only open the port to the whole network. */
    private static final int MIN_SDK = 31;
    /** Longer than the minute between two clips, so moving clips to a stick does not restart adbd every time. */
    private static final long IDLE_MS = 120_000, START_TIMEOUT_MS = 10_000;

    private static int users;
    private static long lastUse;
    /** Why adbd could not be made to listen on this system; do not keep restarting it. */
    private static String failed;

    final InputStream in;
    final OutputStream out;
    private final Closeable socket;

    private AdbLink(Closeable socket, InputStream in, OutputStream out) {
        this.socket = socket;
        this.in = in;
        this.out = out;
    }

    /**
     * Connects, first making adbd listen if needed (takes about a second). Blocking; call off the main thread.
     * The exception's message says in the user's language what is wrong.
     */
    static synchronized AdbLink open(int readTimeoutSec) throws IOException {
        AdbLink link = tcp(readTimeoutSec * 1000);
        if (link == null) link = local(readTimeoutSec * 1000);
        if (link == null) {
            if (failed == null) failed = startListening();
            link = local(readTimeoutSec * 1000);
        }
        if (link == null) throw new IOException(failed != null ? failed : "车机的调试服务没有响应");
        users++;
        return link;
    }

    @Override
    public void close() {
        try {
            socket.close();
        } catch (IOException ignored) {
        }
        synchronized (AdbLink.class) {
            users--;
            lastUse = SystemClock.elapsedRealtime();
        }
        stopLater();
    }

    /** Undoes {@link #startListening} after a while, also when that was before the app was restarted. */
    static synchronized void stopLater() {
        if (users > 0 || !startedByUs()) return;
        Thread t = new Thread(() -> {
            SystemClock.sleep(IDLE_MS);
            stopIfIdle();
        }, "AdbLinkStop");
        t.setDaemon(true);
        t.start();
    }

    private static synchronized void stopIfIdle() {
        if (users > 0 || SystemClock.elapsedRealtime() - lastUse < IDLE_MS || !startedByUs()) return;
        Log.i(TAG, "adb: local socket closed again: " + stopListening());
    }

    private static boolean stopListening() {
        return setprop(LISTEN, "") && setprop("ctl.restart", "adbd");
    }

    /** Returns null once the local socket answers, else the reason. */
    private static String startListening() {
        if (Build.VERSION.SDK_INT < MIN_SDK) return "车机没有打开 5557 调试口";
        long t0 = SystemClock.elapsedRealtime();
        if (!setprop(LISTEN, LOCAL_ONLY) || !setprop("ctl.restart", "adbd")) {
            setprop(LISTEN, "");
            Log.w(TAG, "adb: the system does not let the app start it");
            return "车机没有打开 5557 调试口，系统也不允许 App 自动打开";
        }
        while (SystemClock.elapsedRealtime() - t0 < START_TIMEOUT_MS) {
            SystemClock.sleep(200);
            AdbLink probe = local(1000);
            if (probe != null) {
                try {
                    probe.socket.close();
                } catch (IOException ignored) {
                }
                Log.i(TAG, "adb: local socket ready after " + (SystemClock.elapsedRealtime() - t0) + " ms");
                return null;
            }
        }
        stopListening();
        Log.w(TAG, "adb: no answer on the local socket");
        return "车机没有打开 5557 调试口，自动打开后没有响应";
    }

    private static boolean startedByUs() {
        return LOCAL_ONLY.equals(getprop(LISTEN));
    }

    private static AdbLink tcp(int readTimeoutMs) {
        Socket s = new Socket();
        try {
            s.connect(new InetSocketAddress("127.0.0.1", PORT), 3000);
            s.setSoTimeout(readTimeoutMs);
            return new AdbLink(s, s.getInputStream(), s.getOutputStream());
        } catch (IOException e) {
            try {
                s.close();
            } catch (IOException ignored) {
            }
            return null;
        }
    }

    private static AdbLink local(int readTimeoutMs) {
        LocalSocket s = new LocalSocket();
        try {
            s.connect(new LocalSocketAddress(SOCKET));
            s.setSoTimeout(readTimeoutMs);
            return new AdbLink(s, s.getInputStream(), s.getOutputStream());
        } catch (IOException e) {
            try {
                s.close();
            } catch (IOException ignored) {
            }
            return null;
        }
    }

    private static boolean setprop(String key, String value) {
        try {
            Process p = new ProcessBuilder("setprop", key, value).redirectErrorStream(true).start();
            if (p.waitFor(5, TimeUnit.SECONDS)) return p.exitValue() == 0;
            p.destroy();
        } catch (IOException e) {
            Log.w(TAG, "setprop " + key + " failed: " + e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return false;
    }

    static String getprop(String key) {
        try {
            Object v = Class.forName("android.os.SystemProperties").getMethod("get", String.class).invoke(null, key);
            return v == null ? "" : v.toString();
        } catch (ReflectiveOperationException | RuntimeException e) {
            return "";
        }
    }
}
