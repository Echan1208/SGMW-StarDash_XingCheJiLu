package com.sgmwstarlight.stardash;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.BaseAdapter;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import java.io.File;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

public final class MainActivity extends Activity {
    /** Page opened by ten quick taps on 设置; it has no entry of its own in the side bar. */
    private static final int SIGNALS = 3;
    private boolean carWarningShown;
    /** The system permission dialog is offered once per launch, then the home page card takes over. */
    private boolean permissionsAsked;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private FrameLayout content;
    private final TextView[] nav = new TextView[3];
    private int page = -1;
    private Runnable pageTicker;
    /** Palette the views on screen were built with, and whether they are being rebuilt for the other one. */
    private boolean builtNight, restyling, resumed;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        RecorderService.start(this, null);
        build();
        show(0);
    }

    /** The side bar and the empty page area, in the car's current day or night colours. */
    private void build() {
        Ui.follow(this);
        builtNight = Ui.night;
        Ui.window(this);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.HORIZONTAL);

        LinearLayout side = new LinearLayout(this);
        side.setOrientation(LinearLayout.VERTICAL);
        side.setPadding(24, 32, 24, 24);
        Ui.padStatusBar(side);
        TextView title = Ui.text(this, "行车记录", 28, Ui.TEXT, true);
        side.addView(title);
        side.addView(Ui.space(this, 40));
        String[] names = {"录像", "回放", "设置"};
        for (int i = 0; i < names.length; i++) {
            final int index = i;
            TextView t = Ui.text(this, names[i], 21, Ui.SUB, true);
            t.setPadding(28, 20, 28, 20);
            t.setOnClickListener(v -> {
                if (index == 2) tapSettings();
                else show(index);
            });
            if (index == 2) {
                HoldForLog hold = new HoldForLog();
                t.setOnTouchListener((v, e) -> {
                    hold.touch(e);
                    return false;
                });
            }
            side.addView(t, Ui.margins(Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT), 0, 0, 0, 8));
            nav[i] = t;
        }
        root.addView(side, Ui.lp(250, ViewGroup.LayoutParams.MATCH_PARENT));

        content = new FrameLayout(this);
        content.setPadding(8, 0, 32, 28); // each page adds the space at its top, see show()
        root.addView(content, Ui.lp(0, ViewGroup.LayoutParams.MATCH_PARENT, 1));
        setContentView(root);
        logHint = Ui.text(this, "", 19, Ui.ON_ACCENT, true);
        logHint.setPadding(30, 16, 30, 16);
        logHint.setBackground(Ui.round(Ui.BLUE, 16));
        logHint.setVisibility(View.GONE);
        FrameLayout.LayoutParams hint = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        hint.setMargins(250, 0, 0, 40); // centred on the page, right of the side bar
        addContentView(logHint, hint);
    }

    private int settingsTaps;
    private long lastSettingsTap, ignoreTapsUntil;

    /** Opens the settings, or the signal page on the tenth of ten quick taps. */
    private void tapSettings() {
        long now = SystemClock.elapsedRealtime();
        if (now < ignoreTapsUntil) {
            ignoreTapsUntil = now + 800; // an eleventh tap must not leave the signal page again
            return;
        }
        settingsTaps = now - lastSettingsTap < 800 ? settingsTaps + 1 : 1;
        lastSettingsTap = now;
        if (settingsTaps < 10) {
            show(2);
            return;
        }
        settingsTaps = 0;
        ignoreTapsUntil = now + 800;
        show(SIGNALS);
    }

    /** What the long press and the running log say at the bottom of the screen. */
    private TextView logHint;

    private void hint(String text) {
        logHint.setVisibility(text == null ? View.GONE : View.VISIBLE);
        if (text != null) logHint.setText(text);
    }

    /** Starts a log when a finger rests on the view for 8 seconds, counting down from the second second on. */
    private final class HoldForLog implements Runnable {
        private static final int HOLD_SEC = 8;
        private float x, y;
        private int held;
        /** The countdown shows, so lifting the finger must not count as a tap. */
        boolean counting;
        /** The log has started; the rest of this touch means nothing. */
        boolean done;

        void touch(MotionEvent e) {
            int a = e.getActionMasked();
            if (a == MotionEvent.ACTION_DOWN) {
                cancel();
                done = false;
                x = e.getX();
                y = e.getY();
                held = 0;
                if (DiagLog.secondsLeft() < 0) handler.postDelayed(this, 1000);
            } else if (a != MotionEvent.ACTION_MOVE || Math.hypot(e.getX() - x, e.getY() - y) > 40) {
                cancel();
            }
        }

        private void cancel() {
            handler.removeCallbacks(this);
            if (counting) hint(null);
            counting = false;
        }

        @Override
        public void run() {
            held++;
            if (held < HOLD_SEC) {
                if (held >= 2) {
                    counting = true;
                    hint("继续按住 " + (HOLD_SEC - held) + " 秒，开始采集日志");
                }
                handler.postDelayed(this, 1000);
                return;
            }
            counting = false;
            done = true;
            hint(null);
            RecorderService s = RecorderService.instance;
            if (s == null) {
                notice("无法采集日志", "录像服务还没有启动，请稍后再试。");
                return;
            }
            DiagLog.start(s);
            handler.post(logTicker);
        }
    }

    /** Shows the log's countdown on every page, and where it was saved. */
    private final Runnable logTicker = new Runnable() {
        @Override
        public void run() {
            handler.removeCallbacks(this);
            if (!resumed) return;
            int left = DiagLog.secondsLeft();
            if (left >= 0) {
                hint(left == 0 ? "正在保存日志…" : "正在采集日志，还剩 " + left + " 秒 · 停稳后踩几次刹车，每次踩住 2 秒");
                handler.postDelayed(this, 250);
                return;
            }
            String[] end = DiagLog.takeResult();
            if (end == null) return;
            hint(null);
            notice(end[0], end[1]);
        }
    };

    @Override
    public void onConfigurationChanged(Configuration config) {
        super.onConfigurationChanged(config);
        if (resumed) followTheme(); // otherwise onResume does it
    }

    /**
     * The car switched between day and night: rebuild in the new colours, on the same page and at the same
     * spot. The activity itself stays, so open dialogs, running work and a clip selection are not lost.
     * Returns whether it had to.
     */
    private boolean followTheme() {
        Ui.follow(this);
        if (Ui.night == builtNight) return false;
        if (Build.VERSION.SDK_INT >= 29) getTheme().rebase();
        if (datePopup != null) datePopup.dismiss();
        int p = page;
        int settingsY = p == 2 && settingsScroll != null ? settingsScroll.getScrollY() : 0;
        ListView oldList = p == 1 ? clipList : null;
        int first = oldList == null ? 0 : oldList.getFirstVisiblePosition();
        int top = oldList == null || oldList.getChildCount() == 0 ? 0 : oldList.getChildAt(0).getTop();
        build();
        page = -1;
        restyling = true;
        show(p);
        restyling = false;
        handler.post(logTicker);
        if (oldList != null) clipList.setSelectionFromTop(first, top);
        if (p == 2) scrollSettings(settingsY);
        return true;
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        boolean rebuilt = followTheme();
        handler.post(logTicker);
        if (!permissionsAsked) {
            permissionsAsked = true;
            // Try the head unit's own adb first; show the system dialog only for what is still missing.
            new Thread(() -> {
                Permissions.autoGrant(getApplicationContext());
                runOnUiThread(() -> {
                    if (isFinishing()) return;
                    askPermissions();
                    if (page == 0) {
                        page = -1;
                        show(0);
                    }
                });
            }, "AutoGrant").start();
        }
        if (page == 1 && clipAdapter != null) {
            // Back from the player: refresh the list but stay where the user was.
            clipAdapter.load(true);
        } else if (rebuilt) {
            // The theme changed while another page was in front; this one is fresh already.
        } else if (page == 2) {
            // Back from e.g. the custom floating view page: refresh, keeping the scroll position.
            rebuildSettings();
        } else if (page >= 0) {
            int p = page;
            page = -1;
            show(p);
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        resumed = false;
        stopTicker();
        Recorder r = recorder();
        if (r != null) r.previewWanted = false;
    }

    private void askPermissions() {
        String[] ask = Permissions.runtime(Permissions.missing(this));
        if (ask.length > 0) requestPermissions(ask, 1);
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        // Rebuild the current page so the permission card reflects the answer. The recorder retries
        // opening a file at every keyframe, so a storage grant takes effect without a restart.
        if (page == 0) {
            page = -1;
            show(0);
        }
    }

    private Recorder recorder() {
        RecorderService s = RecorderService.instance;
        return s == null ? null : s.recorder;
    }

    private void show(int index) {
        if (index == page) return;
        page = index;
        stopTicker();
        for (int i = 0; i < nav.length; i++) {
            boolean on = i == Math.min(index, 2); // the signal page belongs to 设置
            nav[i].setTextColor(on ? Ui.TEXT : Ui.SUB);
            nav[i].setBackground(on ? Ui.round(Ui.PICK, 14) : null);
        }
        content.removeAllViews();
        Recorder r = recorder();
        if (r != null) r.previewWanted = index == 0;
        View view;
        switch (index) {
            case 0: view = homePage(); break;
            case 1: view = clipsPage(); break;
            case 2: view = settingsPage(); break;
            default: view = signalsPage();
        }
        view.setPadding(0, PAGE_TOP, 0, 0);
        Ui.padStatusBar(view);
        content.addView(view);
        if (index == 2) content.addView(topFade(), new FrameLayout.LayoutParams(-1, 0));
        content.requestApplyInsets();
    }

    /** Space between the status bar and a page's first row. */
    private static final int PAGE_TOP = 28;

    /** Settings scroll up to the top of the screen; this fades them out below the status bar's icons. */
    private View topFade() {
        View fade = new View(this);
        int clear = Ui.BG & 0xffffff;
        fade.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{Ui.BG, Ui.BG, Ui.BG, clear}));
        fade.setOnApplyWindowInsetsListener((v, insets) -> {
            ViewGroup.LayoutParams lp = v.getLayoutParams();
            lp.height = insets.getSystemWindowInsetTop() + PAGE_TOP;
            v.setLayoutParams(lp);
            return insets;
        });
        return fade;
    }

    private void tick(Runnable r, long ms) {
        stopTicker();
        pageTicker = new Runnable() {
            @Override
            public void run() {
                r.run();
                handler.postDelayed(this, ms);
            }
        };
        handler.post(pageTicker);
    }

    private void stopTicker() {
        if (pageTicker != null) handler.removeCallbacks(pageTicker);
        pageTicker = null;
    }

    // ------------------------------------------------------------------ home

    private View homePage() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);

        LinearLayout left = new LinearLayout(this);
        left.setOrientation(LinearLayout.VERTICAL);
        FrameLayout frame = new FrameLayout(this);
        frame.setBackground(Ui.round(Color.BLACK, 18));
        frame.setClipToOutline(true);
        ImageView preview = new ImageView(this);
        preview.setScaleType(ImageView.ScaleType.FIT_CENTER);
        frame.addView(preview, new FrameLayout.LayoutParams(-1, -1));
        TextView badge = Ui.text(this, "", 17, Color.WHITE, true);
        badge.setPadding(18, 8, 18, 8);
        // Top right, so it does not cover the camera tags in the top-left corner of each view.
        FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.RIGHT);
        blp.setMargins(0, 18, 18, 0);
        frame.addView(badge, blp);
        left.addView(frame, Ui.lp(1000, 750));
        ImageView barView = new ImageView(this);
        barView.setScaleType(ImageView.ScaleType.FIT_XY);
        left.addView(barView, Ui.margins(Ui.lp(1000, 38), 0, 12, 0, 0));
        row.addView(left);

        LinearLayout right = new LinearLayout(this);
        right.setOrientation(LinearLayout.VERTICAL);
        LinearLayout status = Ui.card(this, LinearLayout.VERTICAL);
        TextView state = Ui.text(this, "", 28, Ui.TEXT, true);
        TextView file = Ui.text(this, "", 16, Ui.SUB, false);
        ProgressBar progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setMax(60);
        progress.setProgressTintList(ColorStateList.valueOf(Ui.GREEN));
        if (!Ui.night) progress.setProgressBackgroundTintList(ColorStateList.valueOf(Ui.SUB));
        TextView stats = Ui.text(this, "", 17, Ui.TEXT, false);
        stats.setLineSpacing(6, 1);
        TextView error = Ui.text(this, "", 15, Ui.AMBER, false);
        status.addView(state);
        status.addView(file, Ui.margins(Ui.lp(-1, -2), 0, 6, 0, 0));
        status.addView(progress, Ui.margins(Ui.lp(-1, 14), 0, 16, 0, 16));
        status.addView(stats);
        status.addView(error, Ui.margins(Ui.lp(-1, -2), 0, 8, 0, 0));
        right.addView(status, Ui.lp(-1, -2));

        TextView toggle = Ui.button(this, "", Ui.RED, Color.WHITE);
        TextView lock = Ui.button(this, "锁定当前片段", Ui.CARD2, Ui.TEXT);
        right.addView(toggle, Ui.margins(Ui.lp(-1, -2), 0, 20, 0, 0));
        right.addView(lock, Ui.margins(Ui.lp(-1, -2), 0, 14, 0, 0));
        TextView hint = Ui.text(this, "锁定后的片段不会被循环覆盖", 14, Ui.SUB, false);
        hint.setGravity(Gravity.CENTER);
        right.addView(hint, Ui.margins(Ui.lp(-1, -2), 0, 8, 0, 0));

        TextView sentry = Ui.button(this, "进入哨兵模式", Ui.CARD2, Ui.BLUE);
        sentry.setOnClickListener(v -> startActivity(new Intent(this, SentryInfoActivity.class)));
        right.addView(sentry, Ui.margins(Ui.lp(-1, -2), 0, 20, 0, 0));

        LinearLayout perms = new LinearLayout(this);
        perms.setOrientation(LinearLayout.VERTICAL);
        perms.setBackground(Ui.round(Color.argb(40, 255, 184, 0), 14));
        perms.setPadding(22, 16, 22, 16);
        right.addView(perms, Ui.margins(Ui.lp(-1, -2), 0, 20, 0, 0));
        String[] permsShown = {null};
        fillPermissionCard(perms, permsShown);

        // Other head units: warn once per app launch, for 10 seconds.
        if (!carWarningShown) {
            carWarningShown = true;
            TextView warn = Ui.text(this, "", 16, Ui.AMBER, true);
            warn.setVisibility(View.GONE);
            warn.setBackground(Ui.round(Color.argb(40, 255, 184, 0), 14));
            warn.setPadding(22, 16, 22, 16);
            right.addView(warn, Ui.margins(Ui.lp(-1, -2), 0, 20, 0, 0));
            new Thread(() -> {
                if (CarCheck.isSupported()) return;
                handler.post(() -> {
                    warn.setText("非2025款五菱星光车型，使用过程中可能会遇到错误或者无法录制的情况");
                    warn.setVisibility(View.VISIBLE);
                    handler.postDelayed(() -> warn.setVisibility(View.GONE), 10_000);
                });
            }).start();
        }
        // Scrolls only when the permission card makes the column taller than the screen.
        ScrollView rightScroll = new ScrollView(this);
        rightScroll.addView(right);
        row.addView(rightScroll, Ui.margins(Ui.lp(0, -1, 1), 28, 0, 0, 0));

        toggle.setOnClickListener(v -> {
            RecorderService s = RecorderService.instance;
            if (s != null) s.setRecording(!s.recorder.recordingWanted());
        });
        lock.setOnClickListener(v -> {
            Recorder r = recorder();
            if (r != null && r.encoding) {
                r.lockCurrent();
                lock.setText("已锁定 ✓");
                handler.postDelayed(() -> lock.setText("锁定当前片段"), 2500);
            }
        });

        long[] version = {-1};
        int[] ticks = {0};
        tick(() -> {
            // Grants made over adb do not resume the activity, so recheck every 5 seconds.
            if (++ticks[0] % 10 == 0) fillPermissionCard(perms, permsShown);
            RecorderService s = RecorderService.instance;
            if (s == null) {
                state.setText("服务启动中…");
                return;
            }
            Recorder r = s.recorder;
            r.previewWanted = true;
            Bitmap b = r.copyPreview(null, version);
            if (b != null) preview.setImageBitmap(b);
            Bitmap bar = s.bar.snapshot();
            if (bar != null) barView.setImageBitmap(bar);

            // The encoder keeps running while files cannot be opened, so do not call that recording.
            boolean cannotSave = r.lastError.startsWith("无法写入存储");
            boolean rec = r.recordingWanted() && r.encoding && !cannotSave;
            String modeText = r.mode == Recorder.Mode.DRIVE ? "行车" : r.mode == Recorder.Mode.PARKING ? "停车监控" : "停车事件";
            if (!r.recordingWanted()) state.setText("已暂停");
            else if (!r.sourceOk) state.setText("等待 360 画面");
            else if (cannotSave) state.setText("无法保存录像");
            else state.setText("● 录制中 · " + modeText);
            state.setTextColor(rec ? Ui.RED : cannotSave && r.recordingWanted() ? Ui.AMBER : Ui.SUB);
            badge.setText(rec ? "● REC  " + modeText : "未录制");
            badge.setBackground(Ui.round(rec ? Color.argb(200, 200, 30, 40) : Color.argb(160, 0, 0, 0), 10));
            file.setText(r.currentFile.isEmpty() ? " " : r.currentFile);
            long secs = r.segmentStartMs == 0 ? 0 : (System.currentTimeMillis() - r.segmentStartMs) / 1000;
            int seg = r.mode == Recorder.Mode.DRIVE ? 60 : 600;
            progress.setMax(seg);
            progress.setProgress((int) Math.min(seg, secs));
            long used = cachedUsed();
            UsbStorage.Vol vol = usbVol;
            String store;
            if (!s.config.usbStorage()) {
                store = String.format(Locale.US, "存储占用  %s / %d GB\n剩余空间  %s", Ui.size(used), s.config.quotaGb(),
                        Ui.size(Storage.freeBytes()));
            } else if (vol == null) {
                store = "存储位置  U盘未插入，暂存本机\n本机剩余  " + Ui.size(Storage.freeBytes());
            } else {
                store = String.format(Locale.US, "U盘占用  %s / %d GB\nU盘剩余  %s", Ui.size(used),
                        s.config.usbQuotaGb(vol.maxQuotaGb()), Ui.size(vol.free));
            }
            stats.setText(String.format(Locale.US, "360 画面  %.1f fps\n编码输出  %.1f fps\n视频格式  %s · %d Mbps\n%s",
                    r.sourceFps, r.encodedFps, s.config.hevc() ? "H.265" : "H.264", s.config.bitrateMbps(), store));
            boolean noStorage = r.lastError.startsWith("无法写入存储") && Permissions.storageMissing(this);
            error.setText(noStorage ? "缺少存储权限，录像无法保存（见下方说明）" : r.lastError);
            toggle.setText(r.recordingWanted() ? "停止录制" : "开始录制");
            toggle.setBackground(Ui.round(r.recordingWanted() ? Ui.CARD2 : Ui.GREEN, 14));
            toggle.setTextColor(r.recordingWanted() ? Ui.RED : Ui.ON_ACCENT);
        }, 500);
        return row;
    }

    /** Lists missing permissions with what each breaks, a grant button and one-line adb commands. */
    private void fillPermissionCard(LinearLayout card, String[] shown) {
        List<Permissions.Missing> missing = Permissions.missing(this);
        boolean granting = !Permissions.autoGrantDone;
        StringBuilder key = new StringBuilder(granting ? "auto," : "");
        for (Permissions.Missing m : missing) key.append(m.label).append(',');
        if (key.toString().equals(shown[0])) return;
        shown[0] = key.toString();
        card.removeAllViews();
        card.setVisibility(missing.isEmpty() ? View.GONE : View.VISIBLE);
        if (missing.isEmpty()) return;
        if (granting) {
            // The app grants its own permissions right after launch; show the manual way only if that fails.
            card.addView(Ui.text(this, "正在自动授权，请稍候…", 17, Ui.AMBER, true));
            return;
        }
        card.addView(Ui.text(this, "缺少权限，部分功能无法使用", 17, Ui.AMBER, true));
        StringBuilder lines = new StringBuilder();
        StringBuilder commands = new StringBuilder();
        boolean anyRuntime = false;
        for (Permissions.Missing m : missing) {
            if (lines.length() > 0) lines.append('\n');
            lines.append("· ").append(m.label).append("：").append(m.effect);
            if (commands.length() > 0) commands.append('\n');
            commands.append(m.command);
            anyRuntime |= m.runtime;
        }
        TextView list = Ui.text(this, lines.toString(), 15, Ui.TEXT, false);
        list.setLineSpacing(4, 1);
        card.addView(list, Ui.margins(Ui.lp(-1, -2), 0, 8, 0, 0));
        if (anyRuntime) {
            TextView grant = Ui.button(this, "授予权限", Ui.AMBER, Ui.ON_ACCENT);
            grant.setOnClickListener(v -> askPermissions());
            card.addView(grant, Ui.margins(Ui.lp(-1, -2), 0, 14, 0, 0));
        }
        card.addView(Ui.text(this, anyRuntime ? "如果没有弹出授权窗口，请在电脑上用 adb 逐条执行：" : "请在电脑上用 adb 逐条执行：",
                14, Ui.SUB, false), Ui.margins(Ui.lp(-1, -2), 0, 14, 0, 0));
        TextView cmd = Ui.text(this, commands.toString(), 13, Ui.TEXT, false);
        cmd.setTypeface(android.graphics.Typeface.MONOSPACE);
        cmd.setLineSpacing(4, 1);
        card.addView(cmd, Ui.margins(Ui.lp(-1, -2), 0, 6, 0, 0));
    }

    private volatile long usedCache, usedAt;
    /** The stick in USB mode (refreshed with the usage), or null. */
    private volatile UsbStorage.Vol usbVol;
    private boolean usedForUsb;

    /** Storage used by clips: the head unit's, or in USB mode the stick's. Refreshed every 10 s. */
    private long cachedUsed() {
        long now = System.currentTimeMillis();
        RecorderService s = RecorderService.instance;
        boolean usb = s != null && s.config.usbStorage();
        if (now - usedAt > 10000 || usb != usedForUsb) {
            usedAt = now;
            usedForUsb = usb;
            new Thread(() -> {
                UsbStorage.Vol v = usb ? UsbStorage.find(getApplicationContext()) : null;
                usbVol = v;
                usedCache = !usb ? Storage.usedBytes() : v == null ? 0 : Storage.usedBytes(v.root());
            }).start();
        }
        return usedCache;
    }

    // ------------------------------------------------------------------ clips

    private static final int COLUMNS = 4, CELL_W = 360, CELL_H = 284, GAP = 18;
    private String filter = "ALL";
    private Thumbs thumbs;
    /** Batch management: on while 批量管理 is active; selected clips by path. */
    private boolean selecting;
    private final java.util.LinkedHashSet<String> selected = new java.util.LinkedHashSet<>();
    private TextView manageBtn, deleteBtn, lockBtn;
    private ClipAdapter clipAdapter;
    private ListView clipList;

    private View clipsPage() {
        if (thumbs == null) thumbs = new Thumbs(this);
        boolean keep = restyling && clipAdapter != null;
        if (!keep) {
            selecting = false;
            selected.clear();
        }
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);

        // Top bar: filters on the left; 删除 / 锁定 (with a selection) and 批量管理 on the right.
        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout chips = new LinearLayout(this);
        String[][] filters = {{"ALL", "全部"}, {"DRIVE", "行车"}, {"PARKING", "停车缩时"}, {"EVENT", "停车事件"}, {"LOCKED", "已锁定"}};
        ClipAdapter adapter = keep ? clipAdapter : new ClipAdapter();
        clipAdapter = adapter;
        List<TextView> chipViews = new ArrayList<>();
        for (String[] f : filters) {
            TextView c = Ui.chip(this, f[1], f[0].equals(filter), Ui.GREEN);
            c.setOnClickListener(v -> {
                filter = f[0];
                for (int i = 0; i < chipViews.size(); i++) {
                    boolean on = filters[i][0].equals(filter);
                    chipViews.get(i).setTextColor(on ? Ui.ON_ACCENT : Ui.SUB);
                    chipViews.get(i).setBackground(on ? Ui.round(Ui.GREEN, 12) : Ui.outline(Ui.LINE, 12));
                }
                adapter.load();
            });
            chipViews.add(c);
            chips.addView(c, Ui.margins(Ui.lp(-2, -2), 0, 0, 12, 0));
        }
        bar.addView(chips, Ui.lp(0, -2, 1));
        TextView dateBtn = barButton("选择日期", Ui.TEXT);
        dateBtn.setOnClickListener(v -> showDatePicker(v));
        bar.addView(dateBtn, Ui.margins(Ui.lp(-2, -2), 0, 0, 12, 0));
        deleteBtn = barButton("删除", Ui.RED);
        deleteBtn.setOnClickListener(v -> confirmDeleteSelected());
        lockBtn = barButton("锁定", Ui.AMBER);
        lockBtn.setOnClickListener(v -> lockSelected());
        manageBtn = barButton("批量管理", Ui.BLUE);
        manageBtn.setOnClickListener(v -> {
            selecting = !selecting;
            selected.clear();
            updateBatchBar();
            adapter.notifyDataSetChanged();
        });
        bar.addView(deleteBtn, Ui.margins(Ui.lp(-2, -2), 0, 0, 12, 0));
        bar.addView(lockBtn, Ui.margins(Ui.lp(-2, -2), 0, 0, 12, 0));
        bar.addView(manageBtn, Ui.lp(-2, -2));
        // As wide as the clip grid, so the buttons line up with the right edge of the last column.
        col.addView(bar, Ui.lp(COLUMNS * CELL_W + (COLUMNS - 1) * GAP, -2));

        ListView list = new ListView(this);
        clipList = list;
        list.setAdapter(adapter);
        list.setDivider(null);
        list.setSelector(android.R.color.transparent);
        list.setVerticalScrollBarEnabled(false);
        DragSelectFrame frame = new DragSelectFrame(this, list);
        frame.addView(list, new FrameLayout.LayoutParams(-1, -1));
        col.addView(frame, Ui.margins(Ui.lp(-1, 0, 1), 0, 12, 0, 0));
        updateBatchBar();
        if (!keep) adapter.load();
        return col;
    }

    private TextView barButton(String text, int color) {
        TextView b = Ui.button(this, text, Ui.CARD2, color);
        b.setTextSize(16);
        b.setPadding(26, 10, 26, 10);
        return b;
    }

    /** 删除 / 锁定 appear while clips are selected; 锁定 reads 解锁 when every selected clip is locked. */
    private void updateBatchBar() {
        if (manageBtn == null) return;
        manageBtn.setText(selecting ? "完成" : "批量管理");
        boolean any = selecting && !selected.isEmpty();
        deleteBtn.setVisibility(any ? View.VISIBLE : View.GONE);
        lockBtn.setVisibility(any ? View.VISIBLE : View.GONE);
        if (any) {
            deleteBtn.setText("删除 (" + selected.size() + ")");
            lockBtn.setText(allSelectedLocked() ? "解锁" : "锁定");
        }
    }

    private boolean allSelectedLocked() {
        for (Storage.Clip c : selectedClips()) if (!c.type.equals("LOCKED")) return false;
        return !selected.isEmpty();
    }

    private List<Storage.Clip> selectedClips() {
        List<Storage.Clip> out = new ArrayList<>();
        if (clipAdapter == null) return out;
        for (Storage.Clip c : clipAdapter.clips) if (selected.contains(c.file.getPath())) out.add(c);
        return out;
    }

    private void confirmDeleteSelected() {
        List<Storage.Clip> chosen = selectedClips();
        if (chosen.isEmpty()) return;
        int locked = 0;
        for (Storage.Clip c : chosen) if (c.type.equals("LOCKED")) locked++;
        new AlertDialog.Builder(this, Ui.dialogTheme())
                .setTitle("删除 " + chosen.size() + " 个片段")
                .setMessage("删除后无法恢复" + (locked > 0 ? "，其中 " + locked + " 个是已锁定的片段" : "") + "。确定删除吗？")
                .setPositiveButton("删除", (d, w) -> new Thread(() -> {
                    for (Storage.Clip c : chosen) Storage.delete(c.file);
                    handler.post(() -> {
                        selected.clear();
                        updateBatchBar();
                        if (clipAdapter != null) clipAdapter.load(true);
                    });
                }).start())
                .setNegativeButton("取消", null)
                .show();
    }

    private void lockSelected() {
        List<Storage.Clip> chosen = selectedClips();
        if (chosen.isEmpty()) return;
        boolean unlock = allSelectedLocked();
        new Thread(() -> {
            for (Storage.Clip c : chosen) {
                boolean isLocked = c.type.equals("LOCKED");
                if (unlock && isLocked) Storage.unlock(c.file);
                else if (!unlock && !isLocked) Storage.lock(c.file);
            }
            handler.post(() -> {
                selected.clear(); // paths changed with the move
                updateBatchBar();
                if (clipAdapter != null) clipAdapter.load(true);
            });
        }).start();
    }

    private void toggle(Storage.Clip clip) {
        String p = clip.file.getPath();
        if (!selected.remove(p)) selected.add(p);
        updateBatchBar();
        refreshVisibleCells();
    }

    /** Updates the check marks of the cells on screen without rebuilding the list. */
    private void refreshVisibleCells() {
        if (clipList == null) return;
        for (int i = 0; i < clipList.getChildCount(); i++) {
            View row = clipList.getChildAt(i);
            if (row instanceof ViewGroup) refreshCells((ViewGroup) row);
        }
    }

    private void refreshCells(ViewGroup g) {
        for (int k = 0; k < g.getChildCount(); k++) {
            View v = g.getChildAt(k);
            if (v instanceof ClipCell) ((ClipCell) v).showState();
            else if (v instanceof ViewGroup) refreshCells((ViewGroup) v);
        }
    }

    /**
     * Wraps the clip list for drag selection: in 批量管理, a long press on a clip starts it and moving the
     * finger selects (or clears, if the first clip was already selected) every clip from there to under
     * the finger, in list order; the list scrolls along near its top and bottom edges.
     */
    private final class DragSelectFrame extends FrameLayout {
        private final ListView list;
        private boolean dragging, value;
        private int anchor = -1;
        private java.util.Set<String> base;
        private float lastY;
        private final Runnable autoScroll = new Runnable() {
            @Override
            public void run() {
                if (!dragging) return;
                int h = getHeight(), edge = 90, dy = 0;
                if (lastY < edge) dy = -26;
                else if (lastY > h - edge) dy = 26;
                if (dy != 0) {
                    list.scrollListBy(dy);
                    extendTo(lastX, lastY);
                }
                postDelayed(this, 30);
            }
        };
        private float lastX;

        DragSelectFrame(Context c, ListView list) {
            super(c);
            this.list = list;
        }

        void start(int index, float x, float y) {
            if (!selecting || clipAdapter == null || index < 0) return;
            dragging = true;
            anchor = index;
            base = new java.util.HashSet<>(selected);
            value = !selected.contains(clipAdapter.clips.get(index).file.getPath());
            lastX = x;
            lastY = y;
            applyRange(index);
            list.requestDisallowInterceptTouchEvent(true);
            post(autoScroll);
        }

        @Override
        public boolean dispatchTouchEvent(android.view.MotionEvent e) {
            if (!dragging) return super.dispatchTouchEvent(e);
            switch (e.getActionMasked()) {
                case android.view.MotionEvent.ACTION_MOVE:
                    lastX = e.getX();
                    lastY = e.getY();
                    extendTo(lastX, lastY);
                    return true;
                case android.view.MotionEvent.ACTION_UP:
                case android.view.MotionEvent.ACTION_CANCEL:
                    dragging = false;
                    removeCallbacks(autoScroll);
                    android.view.MotionEvent cancel = android.view.MotionEvent.obtain(e);
                    cancel.setAction(android.view.MotionEvent.ACTION_CANCEL);
                    super.dispatchTouchEvent(cancel); // no click on the clip under the finger
                    cancel.recycle();
                    return true;
                default:
                    return true;
            }
        }

        private void extendTo(float x, float y) {
            int idx = clipAt(x, y);
            if (idx >= 0) applyRange(idx);
        }

        private void applyRange(int to) {
            selected.clear();
            selected.addAll(base);
            int a = Math.min(anchor, to), b = Math.max(anchor, to);
            for (int i = a; i <= b && i < clipAdapter.clips.size(); i++) {
                String p = clipAdapter.clips.get(i).file.getPath();
                if (value) selected.add(p);
                else selected.remove(p);
            }
            updateBatchBar();
            refreshVisibleCells();
        }

        /** The index (in the list's clip order) of the clip under (x, y), or -1. */
        private int clipAt(float x, float y) {
            for (int i = 0; i < list.getChildCount(); i++) {
                View row = list.getChildAt(i);
                if (y < row.getTop() || y >= row.getBottom() || !(row instanceof ViewGroup)) continue;
                ViewGroup g = (ViewGroup) row;
                for (int k = 0; k < g.getChildCount(); k++) {
                    View cell = g.getChildAt(k);
                    if (cell instanceof ClipCell && x >= cell.getLeft() && x < cell.getRight()) return ((ClipCell) cell).index;
                }
            }
            return -1;
        }
    }

    private android.widget.PopupWindow datePopup;
    /** Month shown in the date picker, and the day last picked (yyyyMMdd). */
    private java.util.Calendar pickerMonth;
    private String pickedDay;

    /**
     * 选择日期: a month calendar under the button. Days with recordings are bright, the others dim; the
     * picked day has a translucent circle. Picking a day scrolls the list to that day's header.
     */
    private void showDatePicker(View anchor) {
        if (clipAdapter == null) return;
        java.util.Map<String, DayHeader> days = new java.util.HashMap<>();
        for (Object r : clipAdapter.rows) if (r instanceof DayHeader) days.put(((DayHeader) r).ymd, (DayHeader) r);
        if (days.isEmpty()) {
            notice("没有录像", "当前列表里没有录像片段。");
            return;
        }
        // Open on the day at the top of the list (or the day picked last).
        String current = pickedDay;
        if (clipList != null && clipList.getChildCount() > 0) {
            for (int i = Math.min(clipList.getFirstVisiblePosition(), clipAdapter.rows.size() - 1); i >= 0; i--) {
                Object r = clipAdapter.rows.get(i);
                if (r instanceof DayHeader) {
                    current = ((DayHeader) r).ymd;
                    break;
                }
            }
        }
        if (current == null) current = ((DayHeader) firstHeader()).ymd;
        pickerMonth = java.util.Calendar.getInstance();
        pickerMonth.clear();
        pickerMonth.set(Integer.parseInt(current.substring(0, 4)), Integer.parseInt(current.substring(4, 6)) - 1, 1);
        String selectedDay = current;

        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(22, 16, 22, 20);
        android.widget.PopupWindow popup = new android.widget.PopupWindow(panel, -2, -2, true);
        popup.setBackgroundDrawable(Ui.round(Ui.POPUP, 18));
        popup.setOutsideTouchable(true);
        popup.setElevation(12);
        datePopup = popup;
        Runnable[] build = new Runnable[1];
        build[0] = () -> {
            panel.removeAllViews();
            // Month header with arrows.
            LinearLayout head = new LinearLayout(this);
            head.setGravity(Gravity.CENTER_VERTICAL);
            TextView prev = Ui.text(this, "‹", 30, Ui.TEXT, true);
            prev.setGravity(Gravity.CENTER);
            prev.setOnClickListener(v -> {
                pickerMonth.add(java.util.Calendar.MONTH, -1);
                build[0].run();
            });
            TextView next = Ui.text(this, "›", 30, Ui.TEXT, true);
            next.setGravity(Gravity.CENTER);
            next.setOnClickListener(v -> {
                pickerMonth.add(java.util.Calendar.MONTH, 1);
                build[0].run();
            });
            TextView title = Ui.text(this, String.format(Locale.US, "%d年%d月", pickerMonth.get(java.util.Calendar.YEAR),
                    pickerMonth.get(java.util.Calendar.MONTH) + 1), 20, Ui.TEXT, true);
            title.setGravity(Gravity.CENTER);
            head.addView(prev, Ui.lp(64, 56));
            head.addView(title, Ui.lp(0, -2, 1));
            head.addView(next, Ui.lp(64, 56));
            panel.addView(head, Ui.lp(7 * CAL_CELL, -2));
            // Weekdays, Monday first.
            LinearLayout week = new LinearLayout(this);
            for (String w : new String[]{"一", "二", "三", "四", "五", "六", "日"}) {
                TextView t = Ui.text(this, w, 15, Ui.SUB, false);
                t.setGravity(Gravity.CENTER);
                week.addView(t, Ui.lp(CAL_CELL, 40));
            }
            panel.addView(week);
            // Day grid.
            java.util.Calendar c = (java.util.Calendar) pickerMonth.clone();
            int lead = (c.get(java.util.Calendar.DAY_OF_WEEK) + 5) % 7; // Monday = 0
            int count = c.getActualMaximum(java.util.Calendar.DAY_OF_MONTH);
            SimpleDateFormat ymd = new SimpleDateFormat("yyyyMMdd", Locale.US);
            LinearLayout row = null;
            for (int cell = 0; cell < lead + count; cell++) {
                if (cell % 7 == 0) {
                    row = new LinearLayout(this);
                    panel.addView(row);
                }
                if (cell < lead) {
                    row.addView(new View(this), Ui.lp(CAL_CELL, CAL_CELL - 8));
                    continue;
                }
                int day = cell - lead + 1;
                c.set(java.util.Calendar.DAY_OF_MONTH, day);
                String key = ymd.format(c.getTime());
                DayHeader h = days.get(key);
                TextView t = Ui.text(this, String.valueOf(day), 18, h != null ? Ui.TEXT : Ui.FAINT, h != null);
                t.setGravity(Gravity.CENTER);
                if (key.equals(selectedDay)) {
                    GradientDrawable dot = new GradientDrawable();
                    dot.setShape(GradientDrawable.OVAL);
                    dot.setColor(Ui.night ? Color.argb(70, 255, 255, 255) : Color.argb(36, 0, 0, 0));
                    dot.setSize(46, 46);
                    android.graphics.drawable.InsetDrawable inset = new android.graphics.drawable.InsetDrawable(dot,
                            (CAL_CELL - 46) / 2, (CAL_CELL - 8 - 46) / 2, (CAL_CELL - 46) / 2, (CAL_CELL - 8 - 46) / 2);
                    t.setBackground(inset);
                }
                if (h != null) {
                    t.setOnClickListener(v -> {
                        pickedDay = key;
                        popup.dismiss();
                        int at = clipAdapter.rowOf("D" + h.title);
                        if (at >= 0 && clipList != null) clipList.setSelectionFromTop(at, 0);
                    });
                }
                row.addView(t, Ui.lp(CAL_CELL, CAL_CELL - 8));
            }
        };
        build[0].run();
        panel.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED);
        // Right edge of the window under the right edge of the button.
        popup.showAsDropDown(anchor, anchor.getWidth() - panel.getMeasuredWidth(), 10);
    }

    private static final int CAL_CELL = 64;

    private Object firstHeader() {
        for (Object r : clipAdapter.rows) if (r instanceof DayHeader) return r;
        return null;
    }

    private void play(List<Storage.Clip> clips, Storage.Clip chosen) {
        ArrayList<String> paths = new ArrayList<>();
        int start = 0;
        // The player walks forward in time, so hand it the list oldest first.
        for (int i = clips.size() - 1; i >= 0; i--) {
            if (clips.get(i) == chosen) start = paths.size();
            paths.add(clips.get(i).file.getPath());
        }
        Intent i = new Intent(this, PlayerActivity.class);
        i.putStringArrayListExtra("paths", paths);
        i.putExtra("index", start);
        startActivity(i);
    }

    private void clipMenu(Storage.Clip clip, ClipAdapter adapter) {
        boolean locked = clip.type.equals("LOCKED");
        new AlertDialog.Builder(this, Ui.dialogTheme())
                .setTitle(clip.file.getName())
                .setItems(new String[]{locked ? "解除锁定" : "锁定（不被覆盖）", "删除"}, (d, which) -> {
                    if (which == 0) {
                        if (locked) Storage.unlock(clip.file);
                        else Storage.lock(clip.file);
                        adapter.load(true);
                    } else {
                        new AlertDialog.Builder(this, Ui.dialogTheme())
                                .setMessage("删除后无法恢复，确定删除这个片段吗？")
                                .setPositiveButton("删除", (d2, w2) -> {
                                    Storage.delete(clip.file);
                                    adapter.load(true);
                                })
                                .setNegativeButton("取消", null).show();
                    }
                }).show();
    }

    /** A date header and the clips under it. */
    private static final class DayHeader {
        final String title;
        /** yyyyMMdd of the day, for the date picker. */
        final String ymd;
        final List<Storage.Clip> clips = new ArrayList<>();

        DayHeader(String title, String ymd) {
            this.title = title;
            this.ymd = ymd;
        }
    }

    /** One clip's cell; knows its place in the list (for drag selection) and draws its check mark. */
    private final class ClipCell extends FrameLayout {
        final Storage.Clip clip;
        final int index;
        private final TextView check;

        ClipCell(Context c, Storage.Clip clip, int index) {
            super(c);
            this.clip = clip;
            this.index = index;
            check = Ui.text(c, "", 20, Color.WHITE, true);
            check.setGravity(Gravity.CENTER);
        }

        void addCheck() {
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(40, 40, Gravity.TOP | Gravity.RIGHT);
            lp.setMargins(0, 10, 10, 0);
            addView(check, lp);
            showState();
        }

        void showState() {
            boolean on = selected.contains(clip.file.getPath());
            check.setVisibility(selecting ? View.VISIBLE : View.GONE);
            check.setText(on ? "✓" : "");
            GradientDrawable dot = Ui.round(on ? Ui.BLUE : Color.argb(110, 0, 0, 0), 20);
            dot.setStroke(3, Color.WHITE);
            check.setBackground(dot);
            if (selecting && on) {
                GradientDrawable fg = new GradientDrawable();
                fg.setCornerRadius(16);
                fg.setStroke(5, Ui.BLUE);
                setForeground(fg);
            } else {
                setForeground(null);
            }
        }
    }

    /** Rows are either a date header (DayHeader) or up to four clips (Storage.Clip[]). */
    private final class ClipAdapter extends BaseAdapter {
        final List<Storage.Clip> clips = new ArrayList<>();
        final java.util.IdentityHashMap<Storage.Clip, Integer> indexOf = new java.util.IdentityHashMap<>();
        final List<Object> rows = new ArrayList<>();

        void load() {
            load(false);
        }

        /** Reloads the clips; with {@code keep}, the list stays on the clip (or date) that was at its top. */
        void load(boolean keep) {
            new Thread(() -> {
                List<Storage.Clip> all = Storage.list(true);
                java.util.Set<String> alive = new java.util.HashSet<>();
                List<Storage.Clip> picked = new ArrayList<>();
                for (Storage.Clip c : all) {
                    alive.add(c.file.getName());
                    if (filter.equals("ALL") || c.type.equals(filter)) picked.add(c);
                }
                thumbs.trim(alive);
                List<Object> r = new ArrayList<>();
                SimpleDateFormat day = new SimpleDateFormat("M月d日 EEEE", Locale.CHINA);
                DayHeader header = null;
                List<Storage.Clip> group = new ArrayList<>();
                for (Storage.Clip c : picked) {
                    String d = day.format(new Date(c.time));
                    if (header == null || !d.equals(header.title) || group.size() == COLUMNS) {
                        if (!group.isEmpty()) r.add(group.toArray(new Storage.Clip[0]));
                        group.clear();
                    }
                    if (header == null || !d.equals(header.title)) {
                        header = new DayHeader(d, new SimpleDateFormat("yyyyMMdd", Locale.US).format(new Date(c.time)));
                        r.add(header);
                    }
                    header.clips.add(c);
                    group.add(c);
                }
                if (!group.isEmpty()) r.add(group.toArray(new Storage.Clip[0]));
                java.util.IdentityHashMap<Storage.Clip, Integer> idx = new java.util.IdentityHashMap<>();
                for (int i = 0; i < picked.size(); i++) idx.put(picked.get(i), i);
                handler.post(() -> {
                    String anchor = null;
                    int anchorTop = 0;
                    ListView lv = clipList;
                    if (keep && lv != null && lv.getChildCount() > 0) {
                        int first = lv.getFirstVisiblePosition();
                        if (first >= 0 && first < rows.size()) anchor = keyOf(rows.get(first));
                        anchorTop = lv.getChildAt(0).getTop();
                    }
                    clips.clear();
                    clips.addAll(picked);
                    indexOf.clear();
                    indexOf.putAll(idx);
                    rows.clear();
                    rows.addAll(r);
                    // Drop selections of clips that are gone (deleted, pruned, filtered out).
                    java.util.Set<String> present = new java.util.HashSet<>();
                    for (Storage.Clip c : picked) present.add(c.file.getPath());
                    selected.retainAll(present);
                    updateBatchBar();
                    notifyDataSetChanged();
                    if (anchor != null && lv != null) {
                        int at = rowOf(anchor);
                        if (at >= 0) lv.setSelectionFromTop(at, anchorTop);
                    }
                });
            }).start();
        }

        /** A row's identity across reloads: its date, or the path of its first clip. */
        private String keyOf(Object row) {
            if (row instanceof DayHeader) return "D" + ((DayHeader) row).title;
            Storage.Clip[] cs = (Storage.Clip[]) row;
            return cs.length == 0 ? null : "C" + cs[0].file.getPath();
        }

        /** The row now holding the dated header or the clip named by {@code key}, or -1. */
        int rowOf(String key) {
            for (int i = 0; i < rows.size(); i++) {
                Object r = rows.get(i);
                if (key.startsWith("D") && r instanceof DayHeader && key.equals("D" + ((DayHeader) r).title)) return i;
                if (key.startsWith("C") && r instanceof Storage.Clip[]) {
                    for (Storage.Clip c : (Storage.Clip[]) r) if (key.equals("C" + c.file.getPath())) return i;
                }
            }
            return -1;
        }

        @Override public int getCount() { return rows.size(); }
        @Override public Object getItem(int p) { return rows.get(p); }
        @Override public long getItemId(int p) { return p; }
        @Override public int getViewTypeCount() { return 2; }
        @Override public int getItemViewType(int p) { return rows.get(p) instanceof DayHeader ? 0 : 1; }
        @Override public boolean isEnabled(int p) { return false; }

        @Override
        public View getView(int p, View convert, ViewGroup parent) {
            Object item = rows.get(p);
            Context c = MainActivity.this;
            if (item instanceof DayHeader) {
                DayHeader h = (DayHeader) item;
                LinearLayout row = new LinearLayout(c);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(4, 26, GAP, 14);
                row.addView(Ui.text(c, h.title, 19, Ui.SUB, true), Ui.lp(0, -2, 1));
                if (selecting) {
                    boolean allNow = true;
                    for (Storage.Clip clip : h.clips) if (!selected.contains(clip.file.getPath())) allNow = false;
                    final boolean all = allNow;
                    TextView pick = Ui.chip(c, all ? "取消全选" : "全选", false, Ui.BLUE);
                    pick.setTextColor(Ui.BLUE);
                    pick.setOnClickListener(v -> {
                        for (Storage.Clip clip : h.clips) {
                            if (all) selected.remove(clip.file.getPath());
                            else selected.add(clip.file.getPath());
                        }
                        updateBatchBar();
                        notifyDataSetChanged();
                    });
                    row.addView(pick);
                }
                // Keep the header as wide as the four cells so 全选 lines up with the last column.
                row.setLayoutParams(new android.widget.AbsListView.LayoutParams(COLUMNS * (CELL_W + GAP), -2));
                return row;
            }
            LinearLayout row = new LinearLayout(c);
            row.setPadding(0, 0, 0, GAP);
            for (Storage.Clip clip : (Storage.Clip[]) item) {
                row.addView(cell(c, clip), Ui.margins(Ui.lp(CELL_W, CELL_H), 0, 0, GAP, 0));
            }
            return row;
        }

        private View cell(Context c, Storage.Clip clip) {
            Integer index = indexOf.get(clip);
            ClipCell cell = new ClipCell(c, clip, index == null ? -1 : index);
            cell.setBackground(Ui.round(Ui.night ? Ui.CARD : Ui.CARD2, 16)); // seen until the thumbnail is in
            cell.setClipToOutline(true);
            ImageView image = new ImageView(c);
            image.setScaleType(ImageView.ScaleType.CENTER_CROP);
            cell.addView(image, new FrameLayout.LayoutParams(-1, -1));
            thumbs.load(image, clip.file);

            // Bottom shade with the time and size
            LinearLayout bottom = new LinearLayout(c);
            bottom.setGravity(Gravity.CENTER_VERTICAL);
            bottom.setPadding(18, 30, 18, 14);
            GradientDrawable shade = new GradientDrawable(
                    GradientDrawable.Orientation.BOTTOM_TOP,
                    new int[]{Color.argb(230, 0, 0, 0), Color.argb(0, 0, 0, 0)});
            bottom.setBackground(shade);
            String time = new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date(clip.time));
            bottom.addView(Ui.text(c, time, 22, Color.WHITE, true), Ui.lp(0, -2, 1));
            bottom.addView(Ui.text(c, Ui.size(clip.file.length()), 14, Color.rgb(200, 205, 212), false));
            cell.addView(bottom, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));

            // Type badge
            String name = clip.file.getName();
            String label;
            int color;
            switch (clip.type) {
                case "PARKING": label = "停车缩时"; color = Ui.BLUE; break;
                case "EVENT": label = "停车事件"; color = Ui.AMBER; break;
                case "LOCKED": label = "🔒 " + (name.contains("_E") ? "事件" : name.contains("_P") ? "缩时" : "行车"); color = Ui.RED; break;
                default: label = "行车"; color = Ui.GREEN;
            }
            TextView badge = Ui.text(c, label, 14, Ui.ON_ACCENT, true);
            badge.setPadding(12, 4, 12, 4);
            badge.setBackground(Ui.round(color, 9));
            FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.LEFT);
            blp.setMargins(12, 12, 0, 0);
            cell.addView(badge, blp);
            cell.addCheck();

            List<Storage.Clip> snapshot = new ArrayList<>(clips);
            cell.setOnClickListener(v -> {
                if (selecting) toggle(clip);
                else play(snapshot, clip);
            });
            cell.setOnLongClickListener(v -> {
                if (selecting) {
                    // Long press then slide: select every clip the finger passes over.
                    ViewGroup p = (ViewGroup) clipList.getParent();
                    if (p instanceof DragSelectFrame) {
                        int[] at = new int[2], frameAt = new int[2];
                        v.getLocationInWindow(at);
                        p.getLocationInWindow(frameAt);
                        ((DragSelectFrame) p).start(cell.index, at[0] - frameAt[0] + v.getWidth() / 2f,
                                at[1] - frameAt[1] + v.getHeight() / 2f);
                    }
                } else {
                    clipMenu(clip, this);
                }
                return true;
            });
            return cell;
        }
    }

    // ------------------------------------------------------------------ settings

    private ScrollView settingsScroll;

    private View settingsPage() {
        HoldForLog hold = new HoldForLog();
        ScrollView scroll = new ScrollView(this) {
            @Override
            public boolean dispatchTouchEvent(MotionEvent e) {
                // A long press must not also flip the switch under the finger when it is lifted.
                int a = e.getActionMasked();
                boolean cancel = hold.done ? a != MotionEvent.ACTION_DOWN : hold.counting && a == MotionEvent.ACTION_UP;
                hold.touch(e);
                if (cancel) e.setAction(MotionEvent.ACTION_CANCEL);
                return super.dispatchTouchEvent(e);
            }
        };
        scroll.setClipToPadding(false); // scrolled rows run on to the top of the screen
        settingsScroll = scroll;
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(col);
        RecorderService s = RecorderService.instance;
        Config cfg = s != null ? s.config : new Config(this);
        Runnable restart = () -> {
            RecorderService svc = RecorderService.instance;
            if (svc != null) svc.recorder.restartEncoder();
        };

        LinearLayout rec = section(col, "录制");
        switchRow(rec, "开机自动录制", "车机启动后自动开始录制", cfg.autoStart(), v -> cfg.put("autoStart", v));
        choiceRow(rec, "视频编码", "H.265 体积约小 40%，车机和主流手机都能播放", new String[]{"H.265", "H.264"},
                cfg.hevc() ? 0 : 1, i -> {
                    cfg.put("hevc", i == 0);
                    cfg.put("bitrate", i == 0 ? 5 : 8);
                    restart.run();
                });
        stepRow(rec, "码率", "Mbps，越高越清晰、文件越大", cfg.bitrateMbps(), 2, 12, 1, v -> {
            cfg.put("bitrate", v);
            restart.run();
        });
        switchRow(rec, "烧录车辆状态", "视频下方显示时间、车速、档位、灯光等", cfg.infoBar(), v -> {
            cfg.put("infoBar", v);
            restart.run();
        });
        switchRow(rec, "烧录摄像头位置", "四路画面左上角标出前、后、左、右，并录进视频", cfg.camLabels(),
                v -> cfg.put("camLabels", v));
        storageRows(rec, cfg);

        LinearLayout park = section(col, "停车监控");
        switchRow(park, "启用停车监控", "挂 P 挡一段时间后转为缩时录影 + 画面变动录制", cfg.parking(), v -> cfg.put("parking", v));
        stepRow(park, "进入延时", "秒，挂 P 挡多久后进入停车监控", cfg.parkDelaySec(), 10, 300, 10, v -> cfg.put("parkDelay", v));
        stepRow(park, "缩时帧率", "每秒采集帧数，按 25 帧播放", cfg.timelapseFps(), 1, 5, 1, v -> cfg.put("timelapseFps", v));
        switchRow(park, "画面变动录制", "有人或车经过时，以全帧率单独录一段（含触发前约 5 秒）", cfg.motion(), v -> cfg.put("motion", v));
        stepRow(park, "变动灵敏度", "1 最迟钝，5 最灵敏", cfg.motionLevel(), 1, 5, 1, v -> cfg.put("motionLevel", v));

        LinearLayout mir = section(col, "悬浮画面");
        switchRow(mir, "启用悬浮画面", "按车辆状态自动弹出摄像头画面，点击画面可关闭", cfg.mirror(), v -> cfg.put("mirror", v));
        switchRow(mir, "转向灯显示侧后方", "左转显示左后方，右转显示右后方；关闭转向灯 2 秒后收回", cfg.ruleTurn(), v -> cfg.put("ruleTurn", v));
        switchRow(mir, "高速刹车显示后方", "车速高于阈值且踩刹车时显示；松开刹车或低于收回车速时收回", cfg.ruleBrake(), v -> cfg.put("ruleBrake", v));
        stepRow(mir, "显示车速", "km/h", cfg.brakeShowKmh(), 40, 130, 5, v -> cfg.put("brakeShowKmh", v));
        stepRow(mir, "收回车速", "km/h", cfg.brakeHideKmh(), 0, 40, 5, v -> cfg.put("brakeHideKmh", v));
        switchRow(mir, "侧后方来车预警", "左右画面弹出时，侧后方近处有行人、两轮车或车辆在移动靠近，画面外侧边闪红提醒", cfg.blindSpot(),
                v -> cfg.put("blindSpot", v));
        switchRow(mir, "开门预警", "停车后第一次拉内门把手（解锁）时弹出画面 5 秒检测后方来人来车：主驾弹左侧；副驾有人弹右侧，没人（后排）弹两侧；按键解锁不弹；开门后收回",
                cfg.doorWarn(), v -> cfg.put("doorWarn", v));
        switchRow(mir, "预警提示音", "左侧报警左边扬声器响，右侧同理；可放 内部存储/StarDash/alert.wav 替换提示音", cfg.blindSpotSound(),
                v -> cfg.put("blindSpotSound", v));
        LinearLayout tests = new LinearLayout(this);
        TextView tune = Ui.button(this, "自定义悬浮画面", Ui.CARD2, Ui.BLUE);
        tune.setTextSize(17);
        tune.setOnClickListener(v -> startActivity(new Intent(this, MirrorTuneActivity.class)));
        tests.addView(tune, Ui.margins(Ui.lp(-2, -2), 0, 0, 14, 0));
        String[][] sides ={{"预览左后方", "LEFT"}, {"预览右后方", "RIGHT"}, {"预览后方", "REAR"}};
        for (String[] sd : sides) {
            TextView b = Ui.button(this, sd[0], Ui.CARD2, Ui.TEXT);
            b.setTextSize(17);
            b.setOnClickListener(v -> {
                RecorderService svc = RecorderService.instance;
                if (svc != null) svc.mirror.preview(MirrorController.Side.valueOf(sd[1]));
            });
            tests.addView(b, Ui.margins(Ui.lp(-2, -2), 0, 0, 14, 0));
        }
        mir.addView(tests, Ui.margins(Ui.lp(-1, -2), 0, 16, 0, 0));
        mir.addView(author(), Ui.margins(Ui.lp(-1, -2), 0, 26, 0, 0));
        col.addView(Ui.space(this, 40));
        return scroll;
    }

    /** GitHub mark and the author's name, faint, at the very bottom of the last box. */
    private View author() {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER);
        row.setAlpha(0.4f);
        ImageView mark = new ImageView(this);
        // The build makes no R class, so look the drawable up by name.
        mark.setImageResource(getResources().getIdentifier("ic_github", "drawable", getPackageName()));
        mark.setImageTintList(ColorStateList.valueOf(Ui.TEXT));
        row.addView(mark, Ui.lp(24, 24));
        row.addView(Ui.text(this, "Echan1208", 18, Ui.TEXT, false), Ui.margins(Ui.lp(-2, -2), 12, 0, 0, 0));
        return row;
    }

    interface IntSink { void set(int v); }
    /** Like IntSink, but may refuse the choice (the chip then stays as it was). */
    interface IntCheck { boolean accept(int v); }
    interface BoolSink { void set(boolean v); }

    /** 存储位置 (head unit or USB stick), the stick's size with a format button, and the quota. */
    private void storageRows(LinearLayout rec, Config cfg) {
        boolean usb = cfg.usbStorage();
        UsbStorage.Vol vol = usb ? UsbStorage.find(this) : null;
        choiceRow(rec, "存储位置", usb ? "先在本机录完一段，再转存到U盘" : "录像保存在车机内部存储",
                new String[]{"存储至本机", "存储至U盘"}, usb ? 1 : 0, (IntCheck) i -> {
                    if (i == 0) {
                        if (cfg.usbStorage()) {
                            cfg.put("usbStorage", false);
                            rebuildSettings();
                        }
                        return true;
                    }
                    if (cfg.usbStorage()) return true;
                    UsbStorage.Vol v = UsbStorage.find(this);
                    if (v == null) {
                        // Stay on 存储至本机 and on this spot of the page.
                        notice("未检测到U盘", "请插入U盘后再选择“存储至U盘”。");
                        return false;
                    }
                    new Thread(() -> {
                        boolean ok = UsbStorage.prepare(v);
                        runOnUiThread(() -> {
                            if (ok) {
                                cfg.put("usbStorage", true);
                                Storage.usbRoot = v.root();
                            } else {
                                notice("无法使用U盘", "无法在U盘上创建 StarDash 文件夹。");
                            }
                            rebuildSettings();
                        });
                    }).start();
                    return true;
                });
        if (usb) {
            LinearLayout row = rowBase(rec, "U盘", vol == null ? "未检测到外部存储，录像暂存在本机"
                    : "总容量 " + Ui.size(vol.total) + " · 剩余 " + Ui.size(vol.free));
            if (vol != null) {
                TextView format = Ui.button(this, "格式化U盘", Ui.CARD2, Ui.RED);
                format.setTextSize(17);
                format.setPadding(26, 10, 26, 10);
                format.setOnClickListener(v -> confirmFormat(vol));
                row.addView(format);
            }
        }
        if (usb && vol != null) {
            int max = vol.maxQuotaGb();
            stepRow(rec, "存储配额", "GB，最多 " + max + " GB（U盘容量减 1 GB），超出后自动删除最旧的未锁定片段",
                    cfg.usbQuotaGb(max), 1, max, max <= 16 ? 1 : 4, v -> cfg.put("usbQuotaGb", v));
        } else {
            stepRow(rec, "存储配额", "GB，超出后自动删除最旧的未锁定片段", cfg.quotaGb(), 8, 64, 4, v -> cfg.put("quotaGb", v));
        }
        rec.addView(Ui.text(this, usb ? "行车每 1 分钟一段，录完后转存到 U盘/StarDash" : "行车每 1 分钟一段，存放在 内部存储/StarDash",
                14, Ui.SUB, false), Ui.margins(Ui.lp(-1, -2), 0, 12, 0, 0));
    }

    private void confirmFormat(UsbStorage.Vol vol) {
        new AlertDialog.Builder(this, Ui.dialogTheme())
                .setTitle("格式化U盘")
                .setMessage("将把U盘（" + Ui.size(vol.total) + "）格式化为 FAT32，U盘上的所有文件（包括已转存的录像）都会被清除且无法恢复。确定格式化吗？")
                .setPositiveButton("格式化", (d, w) -> {
                    AlertDialog wait = new AlertDialog.Builder(this, Ui.dialogTheme())
                            .setMessage("正在格式化U盘，请勿拔出…")
                            .setCancelable(false)
                            .show();
                    new Thread(() -> {
                        String err = UsbStorage.format(getApplicationContext(), vol);
                        runOnUiThread(() -> {
                            wait.dismiss();
                            notice(err == null ? "格式化完成" : "格式化失败", err == null ? "U盘已格式化为 FAT32，并已创建 StarDash 文件夹。" : err);
                            rebuildSettings();
                        });
                    }).start();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    /** Rebuilds the settings page (rows appear or go) and keeps it scrolled where it was. */
    private void rebuildSettings() {
        if (page != 2 || isFinishing()) return;
        int y = settingsScroll == null ? 0 : settingsScroll.getScrollY();
        page = -1;
        show(2);
        scrollSettings(y);
    }

    private void scrollSettings(int y) {
        ScrollView sv = settingsScroll;
        if (sv != null) sv.post(() -> sv.scrollTo(0, y));
    }

    /** A message the user should not miss (a toast is easy to overlook while the page changes). */
    private void notice(String title, String message) {
        if (isFinishing()) return;
        new AlertDialog.Builder(this, Ui.dialogTheme())
                .setTitle(title)
                .setMessage(message)
                .setPositiveButton("知道了", null)
                .show();
    }

    private LinearLayout section(LinearLayout parent, String title) {
        parent.addView(Ui.text(this, title, 18, Ui.SUB, true), Ui.margins(Ui.lp(-1, -2), 8, parent.getChildCount() == 0 ? 0 : 28, 0, 12));
        LinearLayout card = Ui.card(this, LinearLayout.VERTICAL);
        parent.addView(card, Ui.margins(Ui.lp(1100, -2), 0, 0, 0, 0));
        return card;
    }

    private LinearLayout rowBase(LinearLayout card, String title, String sub) {
        if (card.getChildCount() > 0) card.addView(Ui.divider(this));
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, 18, 0, 18);
        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.addView(Ui.text(this, title, 20, Ui.TEXT, false));
        if (sub != null) texts.addView(Ui.text(this, sub, 14, Ui.SUB, false));
        row.addView(texts, Ui.lp(0, -2, 1));
        card.addView(row);
        return row;
    }

    private void switchRow(LinearLayout card, String title, String sub, boolean on, BoolSink sink) {
        LinearLayout row = rowBase(card, title, sub);
        Switch sw = new Switch(this);
        sw.setChecked(on);
        // The track is drawn faint, so on a white card the thumb carries the colour instead.
        int[][] states = {{android.R.attr.state_checked}, {}};
        int off = Color.rgb(146, 155, 168);
        sw.setThumbTintList(Ui.night ? ColorStateList.valueOf(Color.WHITE) : new ColorStateList(states, new int[]{Ui.GREEN, off}));
        sw.setTrackTintList(new ColorStateList(states, new int[]{Ui.GREEN, Ui.night ? Ui.LINE : off}));
        sw.setOnCheckedChangeListener((b, v) -> sink.set(v));
        row.addView(sw);
    }

    private void stepRow(LinearLayout card, String title, String sub, int value, int min, int max, int step, IntSink sink) {
        LinearLayout row = rowBase(card, title, sub);
        int[] cur = {value};
        TextView minus = Ui.button(this, "−", Ui.CARD2, Ui.TEXT);
        TextView plus = Ui.button(this, "+", Ui.CARD2, Ui.TEXT);
        minus.setPadding(26, 6, 26, 6);
        plus.setPadding(26, 6, 26, 6);
        TextView val = Ui.text(this, String.valueOf(value), 21, Ui.TEXT, true);
        val.setGravity(Gravity.CENTER);
        minus.setOnClickListener(v -> {
            cur[0] = Math.max(min, cur[0] - step);
            val.setText(String.valueOf(cur[0]));
            sink.set(cur[0]);
        });
        plus.setOnClickListener(v -> {
            cur[0] = Math.min(max, cur[0] + step);
            val.setText(String.valueOf(cur[0]));
            sink.set(cur[0]);
        });
        row.addView(minus);
        row.addView(val, Ui.lp(90, -2));
        row.addView(plus);
    }

    private void choiceRow(LinearLayout card, String title, String sub, String[] options, int selected, IntSink sink) {
        choiceRow(card, title, sub, options, selected, (IntCheck) i -> {
            sink.set(i);
            return true;
        });
    }

    private void choiceRow(LinearLayout card, String title, String sub, String[] options, int selected, IntCheck check) {
        LinearLayout row = rowBase(card, title, sub);
        List<TextView> chips = new ArrayList<>();
        for (int i = 0; i < options.length; i++) {
            final int index = i;
            TextView c = Ui.chip(this, options[i], i == selected, Ui.GREEN);
            c.setOnClickListener(v -> {
                if (!check.accept(index)) return;
                for (int j = 0; j < chips.size(); j++) {
                    chips.get(j).setTextColor(j == index ? Ui.ON_ACCENT : Ui.SUB);
                    chips.get(j).setBackground(j == index ? Ui.round(Ui.GREEN, 12) : Ui.outline(Ui.LINE, 12));
                }
            });
            chips.add(c);
            row.addView(c, Ui.margins(Ui.lp(-2, -2), 10, 0, 0, 0));
        }
    }

    // ------------------------------------------------------------------ signals

    /** One row of the signal page: name and number, what the app makes of the value, the raw value, last change. */
    private final class SignalRow {
        final int id;
        final TextView meaning, raw, age;
        boolean received = true;
        private Object last;
        private long changedAt;

        SignalRow(LinearLayout card, int id, String name) {
            this.id = id;
            if (card.getChildCount() > 0) card.addView(Ui.divider(MainActivity.this));
            LinearLayout row = new LinearLayout(MainActivity.this);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, 5, 0, 5);
            LinearLayout texts = new LinearLayout(MainActivity.this);
            texts.setOrientation(LinearLayout.VERTICAL);
            texts.addView(Ui.text(MainActivity.this, name, 18, Ui.TEXT, false));
            texts.addView(Ui.text(MainActivity.this, id == 0 ? "由其他信号推断" : String.format("0x%08x", id), 12, Ui.SUB, false));
            row.addView(texts, Ui.lp(0, -2, 1));
            meaning = Ui.text(MainActivity.this, "", 18, Ui.GREEN, true);
            row.addView(meaning, Ui.lp(180, -2));
            raw = Ui.text(MainActivity.this, "", 15, Ui.SUB, false);
            row.addView(raw, Ui.lp(130, -2));
            age = Ui.text(MainActivity.this, "", 14, Ui.SUB, false);
            age.setGravity(Gravity.RIGHT);
            row.addView(age, Ui.lp(120, -2));
            card.addView(row);
        }

        /** Shows a signal; returns whether it looks right. */
        boolean set(VehicleState v, Object value, boolean available, long changed) {
            String m = VehicleState.meaning(id, value);
            String problem = !available ? "读不到" : value == null ? "没有数据" : !received ? "没收到过" : m == null ? "未知数值" : null;
            meaning.setText(problem == null ? m : problem);
            meaning.setTextColor(problem == null ? Ui.GREEN : available ? Ui.AMBER : Ui.RED);
            raw.setText(value == null ? "" : "原始值 " + value);
            age(changed);
            return problem == null;
        }

        /** For signals the app does not subscribe to: notices changes itself. */
        void poll(Object value) {
            if (last != null && value != null && !value.equals(last)) changedAt = SystemClock.elapsedRealtime();
            last = value;
            meaning.setText(value == null ? "读不到" : !received ? "没收到过" : "有数据");
            meaning.setTextColor(value == null || !received ? Ui.SUB : Ui.GREEN);
            raw.setText(value == null ? "" : "原始值 " + value);
            age(changedAt);
        }

        private void age(long at) {
            long s = (SystemClock.elapsedRealtime() - at) / 1000;
            age.setText(at == 0 ? "未变化" : s < 60 ? s + " 秒前" : s < 3600 ? s / 60 + " 分钟前" : s / 3600 + " 小时前");
            age.setTextColor(at != 0 && s < 3 ? Ui.GREEN : Ui.SUB); // moved just now
        }
    }

    /** Live vehicle signals, to check on any car whether the app reads them right. */
    private View signalsPage() {
        ScrollView scroll = new ScrollView(this);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(col);
        TextView summary = Ui.text(this, "车辆信号", 18, Ui.SUB, true);
        col.addView(summary, Ui.margins(Ui.lp(-1, -2), 8, 0, 0, 12));
        LinearLayout both = new LinearLayout(this);
        LinearLayout left = Ui.card(this, LinearLayout.VERTICAL), right = Ui.card(this, LinearLayout.VERTICAL);
        left.setPadding(24, 12, 24, 12);
        right.setPadding(24, 12, 24, 12);
        both.addView(left, Ui.lp(0, -2, 1));
        both.addView(right, Ui.margins(Ui.lp(0, -2, 1), 20, 0, 0, 0));
        col.addView(both);

        int n = VehicleState.IDS.length, half = (n + 1 + VehicleState.BRAKE_IDS.length + 1) / 2;
        SignalRow[] rows = new SignalRow[n], brakes = new SignalRow[VehicleState.BRAKE_IDS.length];
        for (int i = 0; i < half; i++) rows[i] = new SignalRow(left, VehicleState.IDS[i], VehicleState.NAMES[i]);
        for (int i = half; i < n; i++) rows[i] = new SignalRow(right, VehicleState.IDS[i], VehicleState.NAMES[i]);
        SignalRow avh = new SignalRow(right, 0, "AutoHold");
        for (int i = 0; i < brakes.length; i++) {
            brakes[i] = new SignalRow(right, VehicleState.BRAKE_IDS[i], VehicleState.BRAKE_NAMES[i]);
        }
        int[] ticks = {0};
        tick(() -> {
            RecorderService s = RecorderService.instance;
            if (s == null) return;
            VehicleState v = s.vehicle;
            // Whether the car ever sent a signal is asked a few signals at a time, all of them on the first run.
            for (int i = 0; i < n + brakes.length; i++) {
                if (ticks[0] > 0 && i % 10 != ticks[0] % 10) continue;
                SignalRow r = i < n ? rows[i] : brakes[i - n];
                r.received = v.received(r.id);
            }
            ticks[0]++;
            int good = 0;
            for (SignalRow r : rows) if (r.set(v, v.raw(r.id), v.available(r.id), v.changedAt(r.id))) good++;
            for (SignalRow r : brakes) r.poll(v.read(r.id));
            boolean hold = v.autoHold();
            avh.meaning.setText(hold ? "工作中" : "未工作");
            avh.meaning.setTextColor(hold ? Ui.GREEN : Ui.SUB);
            summary.setText(!v.serviceOk() ? "车辆信号 · 这台车机没有车辆信号服务"
                    : good == n ? "车辆信号 · " + n + " 项都有数据；逐个操作，看显示和实际是否一致"
                    : "车辆信号 · " + n + " 项中有 " + (n - good) + " 项异常（黄色或红色）");
            summary.setTextColor(v.serviceOk() && good == n ? Ui.SUB : Ui.AMBER);
        }, 200);
        return scroll;
    }
}
