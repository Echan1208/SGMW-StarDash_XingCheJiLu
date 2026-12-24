package com.sgmwstarlight.stardash;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.MediaMetadataRetriever;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import android.view.View;
import android.widget.ImageView;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.Arrays;

/**
 * Clip thumbnails: one frame per file, decoded with the hardware decoder and kept as JPEG on disk
 * (at most 10 MB, oldest-used dropped first) and as bitmaps in memory.
 * What is on screen comes first: only thumbnails whose cell is attached to the window are queued, the
 * newest request is served first, and a cell scrolled away is dropped from the queue, so scrolling down
 * does not wait for everything that was passed on the way.
 */
final class Thumbs {
    static final int W = 400, H = 315;
    private static final long DISK_LIMIT = 10L << 20;
    private static final int WORKERS = 2;
    private final File dir;
    private final LruCache<String, Bitmap> memory = new LruCache<String, Bitmap>(64 * W * H * 4) {
        @Override
        protected int sizeOf(String key, Bitmap value) {
            return value.getByteCount();
        }
    };
    private final Handler main = new Handler(Looper.getMainLooper());

    /** A queued thumbnail for one cell. */
    private static final class Job {
        final ImageView view;
        final File clip;
        final String key;

        Job(ImageView view, File clip, String key) {
            this.view = view;
            this.clip = clip;
            this.key = key;
        }
    }

    /** Newest first. Guarded by itself. */
    private final ArrayDeque<Job> queue = new ArrayDeque<>();
    private long diskBytes = -1;

    Thumbs(Context c) {
        dir = new File(c.getCacheDir(), "thumbs");
        dir.mkdirs();
        for (int i = 0; i < WORKERS; i++) {
            Thread t = new Thread(this::work, "Thumbs" + i);
            t.setPriority(Thread.NORM_PRIORITY - 1);
            t.setDaemon(true);
            t.start();
        }
    }

    void load(ImageView view, File clip) {
        String key = clip.getName();
        view.setTag(key);
        Bitmap cached = memory.get(key);
        if (cached != null) {
            view.setImageBitmap(cached);
            return;
        }
        view.setImageDrawable(null);
        Job job = new Job(view, clip, key);
        // Queue it while the cell is on screen; take it out again if the cell goes away first.
        view.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override
            public void onViewAttachedToWindow(View v) {
                push(job);
            }

            @Override
            public void onViewDetachedFromWindow(View v) {
                synchronized (queue) {
                    queue.remove(job);
                }
                v.removeOnAttachStateChangeListener(this);
            }
        });
        if (view.isAttachedToWindow()) push(job);
    }

    private void push(Job job) {
        synchronized (queue) {
            queue.remove(job);
            queue.addFirst(job);
            queue.notifyAll();
        }
    }

    private void work() {
        while (true) {
            Job job;
            synchronized (queue) {
                while (queue.isEmpty()) {
                    try {
                        queue.wait();
                    } catch (InterruptedException ignored) {
                    }
                }
                job = queue.pollFirst();
            }
            if (!job.key.equals(job.view.getTag())) continue; // the cell shows another clip now
            Bitmap b = memory.get(job.key);
            if (b == null) b = fromDisk(job.key);
            if (b == null) b = extract(job.clip, job.key);
            if (b == null) continue;
            memory.put(job.key, b);
            Bitmap result = b;
            main.post(() -> {
                if (job.key.equals(job.view.getTag())) job.view.setImageBitmap(result);
            });
        }
    }

    private Bitmap fromDisk(String key) {
        File f = new File(dir, key + ".jpg");
        if (!f.exists()) return null;
        f.setLastModified(System.currentTimeMillis()); // recently used: kept longer by the 10 MB limit
        return BitmapFactory.decodeFile(f.getPath());
    }

    private Bitmap extract(File clip, String key) {
        MediaMetadataRetriever r = new MediaMetadataRetriever();
        try {
            r.setDataSource(clip.getPath());
            Bitmap b = frameAt(r, 1_000_000);
            if (b == null) b = frameAt(r, 0);
            if (b == null) return null;
            File out = new File(dir, key + ".jpg");
            try (FileOutputStream o = new FileOutputStream(out)) {
                b.compress(Bitmap.CompressFormat.JPEG, 82, o);
            }
            keepDiskLimit(out.length());
            return b;
        } catch (RuntimeException | IOException e) {
            return null;
        } finally {
            try {
                r.release();
            } catch (IOException | RuntimeException ignored) {
            }
        }
    }

    private static Bitmap frameAt(MediaMetadataRetriever r, long us) {
        int near = MediaMetadataRetriever.OPTION_CLOSEST_SYNC;
        if (Build.VERSION.SDK_INT >= 27) return r.getScaledFrameAtTime(us, near, W, H);
        Bitmap full = r.getFrameAtTime(us, near);
        return full == null ? null : Bitmap.createScaledBitmap(full, W, H, true);
    }

    /** Keeps the JPEG cache at 10 MB, dropping the least recently used thumbnails. */
    private synchronized void keepDiskLimit(long added) {
        if (diskBytes < 0) {
            diskBytes = 0;
            File[] all = dir.listFiles();
            if (all != null) for (File f : all) diskBytes += f.length();
        } else {
            diskBytes += added;
        }
        if (diskBytes <= DISK_LIMIT) return;
        File[] all = dir.listFiles();
        if (all == null) return;
        Arrays.sort(all, (a, b) -> Long.compare(a.lastModified(), b.lastModified()));
        for (File f : all) {
            if (diskBytes <= DISK_LIMIT * 9 / 10) break;
            long len = f.length();
            if (f.delete()) diskBytes -= len;
        }
    }

    /** Drops cached thumbnails whose clips no longer exist (pruned or deleted). */
    void trim(java.util.Set<String> alive) {
        new Thread(() -> {
            File[] files = dir.listFiles();
            if (files == null) return;
            for (File f : files) {
                String name = f.getName();
                if (name.endsWith(".jpg") && !alive.contains(name.substring(0, name.length() - 4))) f.delete();
            }
            synchronized (Thumbs.this) {
                diskBytes = -1; // recount on the next write
            }
        }, "ThumbsTrim").start();
    }
}
