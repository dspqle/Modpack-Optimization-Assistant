package com.packoptimizer.app;

import android.content.Context;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;

/** 扫描结果磁盘缓存：后台静默扫描写入，进入页面时可立即恢复上次结果 */
public final class ScanCache {

    private static final String FILE_NAME = "rust_scan_cache.tsv";
    private static final long MAX_BYTES = 32L * 1024 * 1024;

    private ScanCache() {}

    public static File file(Context c) {
        return new File(c.getFilesDir(), FILE_NAME);
    }

    public static void save(Context c, String raw) {
        if (c == null || raw == null || raw.isEmpty()) return;
        File target = file(c);
        File tmp = new File(c.getFilesDir(), FILE_NAME + ".tmp");
        try {
            byte[] data = raw.getBytes(StandardCharsets.UTF_8);
            try (FileOutputStream os = new FileOutputStream(tmp)) {
                os.write(data);
            }
            if (target.exists() && !target.delete()) {
                // 继续尝试覆盖
            }
            if (!tmp.renameTo(target)) {
                try (FileOutputStream os = new FileOutputStream(target)) {
                    os.write(data);
                }
                //noinspection ResultOfMethodCallIgnored
                tmp.delete();
            }
        } catch (Throwable ignored) {
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
        }
    }

    public static RustScanner.Result load(Context c) {
        if (c == null) return null;
        File f = file(c);
        try {
            if (!f.isFile() || f.length() <= 0 || f.length() > MAX_BYTES) return null;
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            try (FileInputStream is = new FileInputStream(f)) {
                while ((n = is.read(buf)) > 0) bos.write(buf, 0, n);
            }
            RustScanner.Result r = RustScanner.parse(new String(bos.toByteArray(), StandardCharsets.UTF_8));
            return r.ok ? r : null;
        } catch (Throwable t) {
            return null;
        }
    }

    public static void clear(Context c) {
        if (c == null) return;
        //noinspection ResultOfMethodCallIgnored
        file(c).delete();
    }
}
