package com.packoptimizer.app;

import android.content.Context;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Set;

/**
 * 已导入的优化方案压缩包存储。
 * 导入校验通过后保留原始 zip，优化时按目标类型释放其中全部文件。
 */
public final class PlanPackage {

    private static final String FILE_NAME = "plan_package.zip";

    private PlanPackage() {}

    public static File file(Context ctx) {
        File dir = new File(ctx.getFilesDir(), "plan_package");
        if (!dir.exists()) dir.mkdirs();
        return new File(dir, FILE_NAME);
    }

    public static void save(Context ctx, byte[] data) throws IOException {
        File target = file(ctx);
        File parent = target.getParentFile();
        if (parent != null) parent.mkdirs();
        File tmp = new File(parent, FILE_NAME + ".tmp");
        try (FileOutputStream os = new FileOutputStream(tmp)) {
            os.write(data);
        }
        if (target.exists()) target.delete();
        if (!tmp.renameTo(target)) {
            try (FileInputStream in = new FileInputStream(tmp);
                 FileOutputStream os = new FileOutputStream(target)) {
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) os.write(buf, 0, n);
            }
            tmp.delete();
        }
    }

    /** 直接从已下载到本地的方案 zip 保存（优先移动，避免大文件重复复制） */
    public static void saveFromFile(Context ctx, File src) throws IOException {
        if (src == null || !src.isFile()) throw new IOException("方案压缩包不存在");
        File target = file(ctx);
        File parent = target.getParentFile();
        if (parent != null) parent.mkdirs();
        File tmp = new File(parent, FILE_NAME + ".tmp");
        if (tmp.exists()) tmp.delete();
        if (!src.renameTo(tmp)) {
            try (FileInputStream in = new FileInputStream(src);
                 FileOutputStream os = new FileOutputStream(tmp)) {
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) os.write(buf, 0, n);
            }
        }
        if (target.exists()) target.delete();
        if (!tmp.renameTo(target)) {
            try (FileInputStream in = new FileInputStream(tmp);
                 FileOutputStream os = new FileOutputStream(target)) {
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) os.write(buf, 0, n);
            }
            tmp.delete();
        }
    }

    public static boolean exists(Context ctx) {
        File f = file(ctx);
        return f.isFile() && f.length() > 0;
    }

    public static void clear(Context ctx) {
        File f = file(ctx);
        if (f.exists()) f.delete();
        File tmp = new File(f.getParentFile(), FILE_NAME + ".tmp");
        if (tmp.exists()) tmp.delete();
    }

    /**
     * 将方案 zip 中的全部文件释放到工作目录：
     * prefix 为空时直接释放到目录根（已安装实例），prefix 为 "overrides/" 时释放到整合包 zip 的 overrides 目录。
     * 若方案 zip 根目录（或 overrides/）存在 disabled.json，则解析其中的模组名称并在目标实例中检索，
     * 命中的 .jar 会重命名为 .jar.disabled（旧路径写入 removedOut 供远端/SAF 删除）。
     * 返回相对工作目录的变更路径集合（含重命名后的新路径），同名文件会被覆盖。
     */
    public static Set<String> releaseToWorkDir(Context ctx, File workDir, String prefix) throws IOException {
        return releaseToWorkDir(ctx, workDir, prefix, null, null);
    }

    public static Set<String> releaseToWorkDir(Context ctx, File workDir, String prefix,
                                               OptimizerEngine.Callback cb, Set<String> removedOut)
            throws IOException {
        File zip = file(ctx);
        String pfx = prefix == null ? "" : prefix;
        byte[] disabledJson = DisabledMods.readFromZip(zip);
        Set<String> released;
        try (InputStream is = new FileInputStream(zip)) {
            released = ZipHelper.extractReplacing(is, workDir, pfx);
        }
        if (disabledJson != null) {
            String cleanPfx = pfx;
            while (cleanPfx.startsWith("/")) cleanPfx = cleanPfx.substring(1);
            while (cleanPfx.endsWith("/")) cleanPfx = cleanPfx.substring(0, cleanPfx.length() - 1);
            File baseDir = cleanPfx.isEmpty() ? workDir : new File(workDir, cleanPfx);
            // 实例模式只检索实例根目录；整合包 zip 模式下模组可能位于根目录或 overrides/
            java.util.List<File> bases = new java.util.ArrayList<>();
            bases.add(workDir);
            if (!baseDir.equals(workDir) && new File(baseDir, "mods").isDirectory()) bases.add(baseDir);
            for (File b : bases) {
                DisabledMods.Result dr = DisabledMods.apply(workDir, b, disabledJson, cb);
                for (DisabledMods.Rename r : dr.renames) {
                    released.add(r.newRel);
                    if (removedOut != null) removedOut.add(r.oldRel);
                }
            }
        }
        return released;
    }
}
