package com.packoptimizer.app;

import android.content.Context;
import android.content.SharedPreferences;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;

/**
 * CurseForge 整合包私有目录存储：
 * - files/curse_pack/modpack.zip         从方案 zip 同级目录复制出的整合包 zip
 * - files/curse_pack/downloads/          解析并下载的模组 / 资源包 / 光影（不下载游戏本体）
 * - files/curse_pack/resolved_manifest.json  解析后的 manifest（对应 curseforge-dl 输出）
 */
public final class CursePackStore {

    private static final String DIR_NAME = "curse_pack";
    private static final String ZIP_NAME = "modpack.zip";
    private static final String RESOLVED_NAME = "resolved_manifest.json";
    private static final String PREFS = "pack_optimizer_ui";
    private static final String KEY_API = "cf_api_key";

    private CursePackStore() {}

    public static File dir(Context ctx) {
        return new File(ctx.getFilesDir(), DIR_NAME);
    }

    public static File zipFile(Context ctx) {
        return new File(dir(ctx), ZIP_NAME);
    }

    public static File downloadsDir(Context ctx) {
        return new File(dir(ctx), "downloads");
    }

    public static File resolvedManifest(Context ctx) {
        return new File(dir(ctx), RESOLVED_NAME);
    }

    public static boolean exists(Context ctx) {
        File f = zipFile(ctx);
        return f.isFile() && f.length() > 0;
    }

    /** 把复制出的 CurseForge 整合包 zip 保存到应用私有目录（临时文件 + 重命名，避免半截文件） */
    public static void saveZipFromFile(Context ctx, File src) throws IOException {
        if (src == null || !src.isFile() || src.length() <= 0) throw new IOException("整合包压缩包不存在");
        File dir = dir(ctx);
        if (!dir.exists() && !dir.mkdirs()) throw new IOException("无法创建私有目录");
        File target = zipFile(ctx);
        File tmp = new File(dir, ZIP_NAME + ".tmp");
        if (tmp.exists()) tmp.delete();
        try (FileInputStream in = new FileInputStream(src);
             FileOutputStream out = new FileOutputStream(tmp)) {
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        } catch (IOException e) {
            tmp.delete();
            throw e;
        }
        if (target.exists() && !target.delete()) {
            tmp.delete();
            throw new IOException("无法替换旧的整合包压缩包");
        }
        if (!tmp.renameTo(target)) {
            try (FileInputStream in = new FileInputStream(tmp);
                 FileOutputStream out = new FileOutputStream(target)) {
                byte[] buf = new byte[65536];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            }
            tmp.delete();
        }
    }

    /** 清空整合包 zip、已下载资源与解析结果 */
    public static void clear(Context ctx) {
        ZipHelper.deleteRecursive(dir(ctx));
    }

    public static String readApiKey(Context ctx) {
        SharedPreferences sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String k = sp.getString(KEY_API, "");
        return k == null ? "" : k.trim();
    }

    public static void saveApiKey(Context ctx, String key) {
        String k = key == null ? "" : key.trim();
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_API, k).apply();
    }
}
