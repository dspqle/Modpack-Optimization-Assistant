package com.packoptimizer.app;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 版本号比较工具：支持 v1.2-beta、1.2.0、v1.2-rc1 等常见 GitHub Release 标签/标题。
 * 主版本号按 主.次.修订 逐段比较；主版本相同时 alpha < beta < rc < 正式版。
 */
final class VersionComparator {

    private static final Pattern TAG = Pattern.compile(
            "^[vV]?(\\d+(?:\\.\\d+){0,2})(?:[-_.]?([A-Za-z]+)(?:[-_.]?(\\d+))?)?(?:\\+.*)?$");

    /** 用于从 Release 标题等文本中提取版本号 */
    private static final Pattern IN_TEXT = Pattern.compile(
            "(?i)(?<![0-9A-Za-z])v?\\d+(?:\\.\\d+){1,2}"
                    + "(?:[-_.](?:alpha|beta|rc|pre|preview|dev|snapshot|release)(?:[-_.]?\\d+)?)?"
                    + "(?![0-9A-Za-z]|[._-]\\d|[-_.][A-Za-z])");

    private VersionComparator() {}

    /** candidate 是否严格高于 current；任一版本无法解析时返回 false */
    static boolean isNewer(String candidate, String current) {
        Version a = extract(candidate);
        Version b = extract(current);
        if (a == null || b == null) return false;
        return compare(a, b) > 0;
    }

    /** 从完整版本号或包含版本号的文本（如 Release 标题）中提取版本 */
    static Version extract(String text) {
        if (text == null) return null;
        Version direct = parse(text);
        if (direct != null) return direct;
        Matcher m = IN_TEXT.matcher(text);
        while (m.find()) {
            Version v = parse(m.group());
            if (v != null) return v;
        }
        return null;
    }

    static Version parse(String raw) {
        if (raw == null) return null;
        String s = raw.trim();
        if (s.isEmpty()) return null;
        Matcher m = TAG.matcher(s);
        if (!m.matches()) return null;
        int[] nums = new int[3];
        String[] parts = m.group(1).split("\\.");
        for (int i = 0; i < parts.length && i < 3; i++) {
            try {
                nums[i] = Integer.parseInt(parts[i]);
            } catch (NumberFormatException e) {
                return null;
            }
        }
        String suffix = m.group(2) == null ? "" : m.group(2).toLowerCase(Locale.ROOT);
        int rank;
        if (suffix.isEmpty() || "release".equals(suffix) || "stable".equals(suffix)) {
            rank = 4;
        } else if ("rc".equals(suffix)) {
            rank = 3;
        } else if ("beta".equals(suffix) || "pre".equals(suffix) || "preview".equals(suffix)) {
            rank = 2;
        } else if ("alpha".equals(suffix) || "dev".equals(suffix) || "snapshot".equals(suffix)) {
            rank = 1;
        } else {
            return null;
        }
        int stageNum = 0;
        if (m.group(3) != null) {
            try {
                stageNum = Integer.parseInt(m.group(3));
            } catch (NumberFormatException e) {
                return null;
            }
        }
        return new Version(s, nums[0], nums[1], nums[2], rank, stageNum);
    }

    private static int compare(Version a, Version b) {
        if (a.major != b.major) return Integer.compare(a.major, b.major);
        if (a.minor != b.minor) return Integer.compare(a.minor, b.minor);
        if (a.patch != b.patch) return Integer.compare(a.patch, b.patch);
        if (a.rank != b.rank) return Integer.compare(a.rank, b.rank);
        return Integer.compare(a.stageNum, b.stageNum);
    }

    static final class Version implements Comparable<Version> {
        final String raw;
        final int major;
        final int minor;
        final int patch;
        /** 1=alpha/dev/snapshot, 2=beta/pre/preview, 3=rc, 4=正式版 */
        final int rank;
        final int stageNum;

        Version(String raw, int major, int minor, int patch, int rank, int stageNum) {
            this.raw = raw;
            this.major = major;
            this.minor = minor;
            this.patch = patch;
            this.rank = rank;
            this.stageNum = stageNum;
        }

        @Override
        public int compareTo(Version other) {
            return compare(this, other);
        }
    }
}
