package com.packoptimizer.app;

import android.content.ContentResolver;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;

import androidx.documentfile.provider.DocumentFile;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/** SAF 目录、ZIP 压缩包与本地工作目录之间的读写工具 */
public final class ZipHelper {

    private static final long MAX_SINGLE_FILE = 250L * 1024 * 1024; // 单个文件上限 250MB
    private static final Set<String> COPY_DIRS = new HashSet<>(java.util.Arrays.asList(
            "mods", "config", "versions", "defaultconfigs", "resourcepacks", "shaderpacks"));
    private static final Set<String> COPY_ROOT_FILES = new HashSet<>(java.util.Arrays.asList(
            "options.txt", "version.json", "manifest.json", "mods.toml"));
    private static final Set<String> SKIP_DIRS = new HashSet<>(java.util.Arrays.asList(
            "saves", "world", "logs", "crash-reports", ".git", "backups", "cache"));

    private ZipHelper() {}

    /** 将用户选择的 SAF 目录或 ZIP 文件载入本地工作目录，返回显示名称 */
    public static String loadToWorkDir(Context ctx, Uri uri, File workDir) throws IOException {
        deleteRecursive(workDir);
        workDir.mkdirs();
        String name = displayName(ctx, uri);
        DocumentFile doc = DocumentFile.fromTreeUri(ctx, uri);
        if (doc != null && doc.isDirectory()) {
            copyTree(ctx, doc, workDir, "");
            return name;
        }
        // 单文件：ZIP / MRPACK
        try (InputStream is = ctx.getContentResolver().openInputStream(uri)) {
            if (is == null) throw new IOException("无法读取所选文件");
            unzip(is, workDir);
        }
        // mrpack 的模组与配置在 overrides/ 目录内
        File overrides = new File(workDir, "overrides");
        if (overrides.isDirectory()) {
            File[] children = overrides.listFiles();
            if (children != null) {
                for (File c : children) {
                    File target = new File(workDir, c.getName());
                    if (!target.exists()) moveRecursive(c, target);
                }
            }
        }
        return name;
    }

    public static String displayName(Context ctx, Uri uri) {
        String result = null;
        try {
            ContentResolver cr = ctx.getContentResolver();
            try (Cursor c = cr.query(uri, new String[]{DocumentsContract.Document.COLUMN_DISPLAY_NAME}, null, null, null)) {
                if (c != null && c.moveToFirst()) result = c.getString(0);
            }
        } catch (Exception ignored) {
        }
        if (result == null) result = uri.getLastPathSegment();
        return result == null ? "整合包" : result;
    }

    private static void copyTree(Context ctx, DocumentFile from, File to, String rel) throws IOException {
        if (!from.isDirectory()) return;
        DocumentFile[] children = from.listFiles();
        if (children == null) return;
        for (DocumentFile child : children) {
            String n = child.getName();
            if (n == null) continue;
            String childRel = rel.isEmpty() ? n : rel + "/" + n;
            if (child.isDirectory()) {
                if (SKIP_DIRS.contains(n.toLowerCase())) continue;
                if (!rel.isEmpty() && !COPY_DIRS.contains(rel)) continue;
                File destDir = new File(to, n);
                destDir.mkdirs();
                copyTree(ctx, child, destDir, childRel);
            } else if (child.isFile()) {
                boolean rootOk = rel.isEmpty() && COPY_ROOT_FILES.contains(n.toLowerCase());
                boolean inAllowedDir = COPY_DIRS.contains(rel);
                if (!rootOk && !inAllowedDir) continue;
                if (child.length() > MAX_SINGLE_FILE) continue;
                File dest = new File(to, n);
                try (InputStream is = ctx.getContentResolver().openInputStream(child.getUri());
                     OutputStream os = new FileOutputStream(dest)) {
                    if (is == null) continue;
                    copy(is, os);
                }
            }
        }
    }

    /** 把工作目录内变更/新增的文件写回 SAF 目录 */
    public static void writeBackToTree(Context ctx, Uri treeUri, File workDir, Set<String> changed) throws IOException {
        DocumentFile root = DocumentFile.fromTreeUri(ctx, treeUri);
        if (root == null || !root.isDirectory()) throw new IOException("目录授权已失效，请重新选择整合包文件夹");
        for (String rel : changed) {
            File local = new File(workDir, rel);
            if (!local.isFile()) continue;
            String[] parts = rel.split("/");
            DocumentFile dir = root;
            for (int i = 0; i < parts.length - 1; i++) {
                DocumentFile next = dir.findFile(parts[i]);
                if (next == null) next = dir.createDirectory(parts[i]);
                if (next == null) throw new IOException("无法创建目录: " + parts[i]);
                dir = next;
            }
            String fileName = parts[parts.length - 1];
            DocumentFile existing = dir.findFile(fileName);
            if (existing != null && existing.isFile()) existing.delete();
            DocumentFile target = dir.createFile("application/octet-stream", fileName);
            if (target == null) throw new IOException("无法写入文件: " + rel);
            try (InputStream is = new FileInputStream(local);
                 OutputStream os = ctx.getContentResolver().openOutputStream(target.getUri())) {
                copy(is, os);
            }
        }
    }

    /** 删除 SAF 目录中的指定文件（用于 disabled.json 重命名后移除旧的 .jar） */
    public static void deleteFromTree(Context ctx, Uri treeUri, Set<String> relPaths) throws IOException {
        if (relPaths == null || relPaths.isEmpty()) return;
        DocumentFile root = DocumentFile.fromTreeUri(ctx, treeUri);
        if (root == null || !root.isDirectory()) throw new IOException("目录授权已失效，请重新选择整合包文件夹");
        for (String rel : relPaths) {
            if (rel == null || rel.isEmpty() || rel.startsWith("/") || rel.contains("..")) continue;
            String[] parts = rel.split("/");
            DocumentFile dir = root;
            boolean ok = true;
            for (int i = 0; i < parts.length - 1; i++) {
                DocumentFile next = dir.findFile(parts[i]);
                if (next == null || !next.isDirectory()) {
                    ok = false;
                    break;
                }
                dir = next;
            }
            if (!ok) continue;
            DocumentFile existing = dir.findFile(parts[parts.length - 1]);
            if (existing != null && existing.isFile()) existing.delete();
        }
    }

    public static void unzip(InputStream is, File dest) throws IOException {
        dest.mkdirs();
        try (ZipInputStream zis = new ZipInputStream(new BufferedInputStream(is))) {
            ZipEntry e;
            byte[] buf = new byte[8192];
            while ((e = zis.getNextEntry()) != null) {
                File out = new File(dest, safePath(e.getName()));
                if (e.isDirectory()) {
                    out.mkdirs();
                } else {
                    File parent = out.getParentFile();
                    if (parent != null) parent.mkdirs();
                    try (OutputStream os = new BufferedOutputStream(new FileOutputStream(out))) {
                        int n;
                        while ((n = zis.read(buf)) > 0) os.write(buf, 0, n);
                    }
                }
                zis.closeEntry();
            }
        }
    }

    /**
     * 将 zip 内全部文件释放到目标目录，覆盖同名文件。
     * prefix 会加到压缩包内每个相对路径之前（例如 "<prefix>config/x.toml"）。
     * 返回实际写入的相对路径集合（不含目录项）。
     */
    public static Set<String> extractReplacing(InputStream is, File destDir, String prefix) throws IOException {
        Set<String> written = new HashSet<>();
        if (prefix == null) prefix = "";
        while (prefix.startsWith("/")) prefix = prefix.substring(1);
        if (!prefix.isEmpty() && !prefix.endsWith("/")) prefix = prefix + "/";
        destDir.mkdirs();
        try (ZipInputStream zis = new ZipInputStream(new BufferedInputStream(is))) {
            ZipEntry e;
            byte[] buf = new byte[8192];
            while ((e = zis.getNextEntry()) != null) {
                String rel = safePath(e.getName());
                if (rel.isEmpty()) continue;
                // 方案 zip 若为 Curse/整合包导出结构，实际文件位于 overrides/ 下，释放时剥离该层前缀
                if (rel.startsWith("overrides/")) rel = rel.substring("overrides/".length());
                if (rel.isEmpty()) continue;
                // disabled.json 是方案控制文件，由 DisabledMods 解析后执行，不释放到实例目录
                if (rel.equalsIgnoreCase(DisabledMods.FILE_NAME)) continue;
                String fullRel = prefix + rel;
                File out = new File(destDir, fullRel);
                if (e.isDirectory()) {
                    if (!out.exists()) out.mkdirs();
                } else {
                    File parent = out.getParentFile();
                    if (parent != null) parent.mkdirs();
                    if (out.exists() && out.isDirectory()) deleteRecursive(out);
                    try (OutputStream os = new BufferedOutputStream(new FileOutputStream(out, false))) {
                        int n;
                        while ((n = zis.read(buf)) > 0) os.write(buf, 0, n);
                    }
                    written.add(fullRel);
                }
                zis.closeEntry();
            }
        }
        return written;
    }

    public static void zipDir(File srcDir, File outZip, Set<String> includePrefixes) throws IOException {
        List<File> files = new ArrayList<>();
        collectFiles(srcDir, srcDir, files);
        File parent = outZip.getParentFile();
        if (parent != null) parent.mkdirs();
        try (ZipOutputStream zos = new ZipOutputStream(new BufferedOutputStream(new FileOutputStream(outZip)))) {
            byte[] buf = new byte[8192];
            for (File f : files) {
                String rel = srcDir.toPath().relativize(f.toPath()).toString().replace(File.separatorChar, '/');
                boolean ok = includePrefixes == null || includePrefixes.isEmpty();
                if (!ok) {
                    for (String p : includePrefixes) if (rel.startsWith(p)) ok = true;
                }
                if (!ok) continue;
                zos.putNextEntry(new ZipEntry(rel));
                try (InputStream is = new FileInputStream(f)) {
                    int n;
                    while ((n = is.read(buf)) > 0) zos.write(buf, 0, n);
                }
                zos.closeEntry();
            }
        }
    }

    private static void collectFiles(File root, File dir, List<File> out) {
        File[] list = dir.listFiles();
        if (list == null) return;
        for (File f : list) {
            if (f.isDirectory()) collectFiles(root, f, out);
            else out.add(f);
        }
    }

    private static String safePath(String entry) {
        String p = entry.replace('\\', '/');
        while (p.startsWith("/")) p = p.substring(1);
        if (p.contains("..")) throw new IllegalArgumentException("非法压缩包路径: " + entry);
        return p;
    }

    private static void copy(InputStream is, OutputStream os) throws IOException {
        byte[] buf = new byte[8192];
        int n;
        while ((n = is.read(buf)) > 0) os.write(buf, 0, n);
    }

    public static void deleteRecursive(File f) {
        if (f == null || !f.exists()) return;
        File[] list = f.listFiles();
        if (list != null) for (File c : list) deleteRecursive(c);
        f.delete();
    }

    private static void moveRecursive(File from, File to) throws IOException {
        if (from.isDirectory()) {
            to.mkdirs();
            File[] list = from.listFiles();
            if (list != null) for (File c : list) moveRecursive(c, new File(to, c.getName()));
            from.delete();
        } else {
            File parent = to.getParentFile();
            if (parent != null) parent.mkdirs();
            Files.move(from.toPath(), to.toPath());
        }
    }
}
