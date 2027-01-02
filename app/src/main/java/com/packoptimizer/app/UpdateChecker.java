package com.packoptimizer.app;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.widget.Toast;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 应用启动时检查 GitHub Releases：
 * 读取 dspqle/Modpack-Optimization-Assistant 的 Releases Atom 源，
 * 若存在版本号高于当前版本的正式版或预发布版，则弹出更新窗口；
 * 无网络或接口异常时静默忽略，不打断启动流程。
 */
public final class UpdateChecker {

    public static final String REPO = "dspqle/Modpack-Optimization-Assistant";
    private static final String RELEASES_ATOM =
            "https://github.com/" + REPO + "/releases.atom";
    private static final int MAX_FEED_BYTES = 2 * 1024 * 1024;
    private static final int MAX_NOTES_CHARS = 5000;

    private static final AtomicBoolean CHECKING = new AtomicBoolean(false);

    private UpdateChecker() {}

    /** 在每次启动进入主界面时调用；同一时刻只允许一次检查，失败静默 */
    public static void checkOnLaunch(Activity activity) {
        startCheck(activity, false);
    }

    /** 关于页「检测更新」手动触发：失败与已是最新版本均给出提示 */
    public static void checkManually(Activity activity) {
        startCheck(activity, true);
    }

    private static void startCheck(Activity activity, boolean manual) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) return;
        final Context appContext = activity.getApplicationContext();
        if (!CHECKING.compareAndSet(false, true)) {
            if (manual) {
                Toast.makeText(appContext, R.string.update_checking, Toast.LENGTH_SHORT).show();
            }
            return;
        }
        if (manual) {
            Toast.makeText(appContext, R.string.update_checking, Toast.LENGTH_SHORT).show();
        }

        final Activity host = activity;
        final String currentVersion = currentVersion(activity);
        Thread t = new Thread(() -> {
            ReleaseInfo latest = null;
            boolean failed = false;
            try {
                latest = fetchLatest(currentVersion);
            } catch (Throwable ignored) {
                failed = true;
            } finally {
                CHECKING.set(false);
            }
            final ReleaseInfo info = latest;
            final boolean didFail = failed;
            host.runOnUiThread(() -> {
                if (host.isFinishing() || host.isDestroyed()) return;
                if (info != null) {
                    showUpdateDialog(host, currentVersion, info);
                    return;
                }
                if (!manual) return;
                if (didFail) {
                    Toast.makeText(appContext, R.string.update_check_failed, Toast.LENGTH_SHORT).show();
                } else {
                    Toast.makeText(appContext,
                            host.getString(R.string.update_check_latest, withPrefix(currentVersion)),
                            Toast.LENGTH_SHORT).show();
                }
            });
        }, "update-check");
        t.setDaemon(true);
        t.start();
    }

    private static void showUpdateDialog(Activity host, String currentVersion, ReleaseInfo info) {
        String notes = info.notes == null ? "" : info.notes.trim();
        if (notes.isEmpty()) {
            notes = "本次发布包含新的更新内容，建议前往 GitHub Releases 查看并下载最新版本。";
        }
        String versionLine = "当前版本 " + withPrefix(currentVersion)
                + "  →  最新版本 " + withPrefix(info.version);
        MiuixDialog.showUpdate(host, "发现新版本", versionLine, notes,
                "暂不更新", null,
                "前往更新", () -> showUpdateChannelDialog(host, currentVersion, info));
    }

    /** 「前往更新」后让用户选择 GitHub Releases 或网盘获取更新（网盘展开百度 / 夸克） */
    private static void showUpdateChannelDialog(Activity host, String currentVersion, ReleaseInfo info) {
        String message = "当前版本 " + withPrefix(currentVersion)
                + "  →  最新版本 " + withPrefix(info.version)
                + "\n\n" + host.getString(R.string.update_channel_hint);
        MiuixDialog.showUpdateChannels(host,
                host.getString(R.string.update_choose_channel), message,
                host.getString(R.string.update_channel_github),
                () -> openUrl(host, host.getString(R.string.github_releases_url)),
                host.getString(R.string.update_channel_netdisk),
                () -> openUrl(host, host.getString(R.string.app_update_netdisk_url)),
                () -> openUrl(host, host.getString(R.string.app_update_netdisk_url_quark)));
    }

    private static ReleaseInfo fetchLatest(String currentVersion) throws Exception {
        VersionComparator.Version current = VersionComparator.extract(currentVersion);
        if (current == null) throw new IllegalStateException("unrecognized current version");
        HttpURLConnection conn = null;
        try {
            URL url = new URL(RELEASES_ATOM);
            conn = (HttpURLConnection) url.openConnection();
            conn.setConnectTimeout(6000);
            conn.setReadTimeout(10000);
            conn.setRequestMethod("GET");
            conn.setInstanceFollowRedirects(true);
            conn.setRequestProperty("Accept", "application/atom+xml, application/xml;q=0.9, */*;q=0.8");
            conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android) PackOptimizer-Android");
            if (conn.getResponseCode() != HttpURLConnection.HTTP_OK) {
                throw new IllegalStateException("unexpected HTTP status");
            }

            String xml = readLimited(conn.getInputStream(), MAX_FEED_BYTES);
            List<ReleaseFeed.Entry> entries = ReleaseFeed.parse(xml);
            if (entries.isEmpty()) throw new IllegalStateException("empty releases feed");
            ReleaseInfo best = null;
            VersionComparator.Version bestVersion = null;
            for (ReleaseFeed.Entry e : entries) {
                String versionText = resolveVersion(e);
                if (versionText == null) continue;
                VersionComparator.Version v = VersionComparator.extract(versionText);
                if (v == null || v.compareTo(current) <= 0) continue;
                if (best == null || v.compareTo(bestVersion) > 0) {
                    // 选择版本号最高的 Release；版本相同的较早条目保留
                    String notes = e.notes == null ? "" : e.notes;
                    if (notes.length() > MAX_NOTES_CHARS) {
                        notes = notes.substring(0, MAX_NOTES_CHARS)
                                + "\n\n……（内容较长，已截断，完整更新日志请前往 GitHub Releases 查看）";
                    }
                    best = new ReleaseInfo(normalizeVersion(versionText), notes, e.url);
                    bestVersion = v;
                }
            }
            if (best != null && (best.url == null || best.url.isEmpty())) {
                best = new ReleaseInfo(best.version, best.notes,
                        "https://github.com/" + REPO + "/releases");
            }
            return best;
        } finally {
            if (conn != null) {
                try {
                    conn.disconnect();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    /** 优先从 Release 标题取版本号，取不到再从标签 URL 取 */
    private static String resolveVersion(ReleaseFeed.Entry e) {
        if (e == null) return null;
        if (VersionComparator.extract(e.title) != null) return e.title;
        String tag = tagFromUrl(e.url);
        if (tag != null && VersionComparator.extract(tag) != null) return tag;
        return null;
    }

    private static String tagFromUrl(String url) {
        if (url == null) return null;
        String marker = "/releases/tag/";
        int i = url.indexOf(marker);
        if (i < 0) return null;
        String tag = url.substring(i + marker.length());
        int cut = tag.indexOf('?');
        if (cut >= 0) tag = tag.substring(0, cut);
        cut = tag.indexOf('/');
        if (cut >= 0) tag = tag.substring(0, cut);
        try {
            return URLDecoder.decode(tag, StandardCharsets.UTF_8.name());
        } catch (Throwable t) {
            return tag;
        }
    }

    private static String normalizeVersion(String text) {
        VersionComparator.Version v = VersionComparator.extract(text);
        return v == null ? text.trim() : v.raw;
    }

    private static String withPrefix(String version) {
        if (version == null) return "";
        String s = version.trim();
        if (s.isEmpty()) return s;
        return (s.charAt(0) == 'v' || s.charAt(0) == 'V') ? s : "v" + s;
    }

    private static String readLimited(InputStream in, int maxBytes) throws Exception {
        if (in == null) return "";
        StringBuilder sb = new StringBuilder();
        try (InputStream stream = in;
             BufferedReader reader = new BufferedReader(
                     new InputStreamReader(stream, StandardCharsets.UTF_8))) {
            char[] buf = new char[8192];
            int n;
            while ((n = reader.read(buf)) > 0) {
                sb.append(buf, 0, n);
                if (sb.length() * 2L > maxBytes) break;
            }
        }
        return sb.toString();
    }

    private static String currentVersion(Activity activity) {
        try {
            String v = activity.getPackageManager()
                    .getPackageInfo(activity.getPackageName(), 0).versionName;
            if (v != null && !v.trim().isEmpty()) return v.trim();
        } catch (Throwable ignored) {
        }
        return PlanImporter.CURRENT_APP_VERSION;
    }

    private static void openUrl(Activity activity, String url) {
        try {
            Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            activity.startActivity(i);
        } catch (Throwable t) {
            Toast.makeText(activity, "无法打开浏览器，请手动前往 GitHub Releases 或网盘查看更新",
                    Toast.LENGTH_LONG).show();
        }
    }

    private static final class ReleaseInfo {
        final String version;
        final String notes;
        final String url;

        ReleaseInfo(String version, String notes, String url) {
            this.version = version;
            this.notes = notes;
            this.url = url;
        }
    }
}
