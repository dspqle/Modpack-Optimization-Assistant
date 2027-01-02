package com.packoptimizer.app;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

/**
 * mclo.gs（https://github.com/aternosorg/mclogs）日志上传客户端：
 * 通过公开 API POST https://api.mclo.gs/1/log 上传日志文本并返回短链接。
 */
public final class MclogsUploader {

    public static final String SITE_URL = "https://mclo.gs/";
    public static final String API_URL = "https://api.mclo.gs/1/log";
    /** mclo.gs 单条日志上限：10 MiB / 25000 行 */
    private static final int MAX_BYTES = 10 * 1024 * 1024;
    private static final int MAX_LINES = 25000;
    private static final int MAX_RESPONSE_BYTES = 256 * 1024;

    public static final class Result {
        public final String url;
        public final String raw;

        Result(String url, String raw) {
            this.url = url;
            this.raw = raw;
        }
    }

    private MclogsUploader() {}

    public static Result upload(String content) throws IOException {
        if (content == null || content.trim().isEmpty()) {
            throw new IOException("日志内容为空");
        }
        String payload = prepare(content);
        byte[] body = ("content=" + URLEncoder.encode(payload, "UTF-8"))
                .getBytes(StandardCharsets.UTF_8);
        HttpURLConnection conn = null;
        try {
            URL url = new URL(API_URL);
            conn = (HttpURLConnection) url.openConnection();
            conn.setConnectTimeout(10000);
            conn.setReadTimeout(30000);
            conn.setRequestMethod("POST");
            conn.setDoOutput(true);
            conn.setFixedLengthStreamingMode(body.length);
            conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8");
            conn.setRequestProperty("Accept", "application/json");
            conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android) PackOptimizer-Android");
            try (OutputStream os = conn.getOutputStream()) {
                os.write(body);
                os.flush();
            }
            int code = conn.getResponseCode();
            InputStream in = code >= 200 && code < 300
                    ? conn.getInputStream() : conn.getErrorStream();
            String resp = readLimited(in, MAX_RESPONSE_BYTES);
            JSONObject jo = null;
            try {
                jo = new JSONObject(resp);
            } catch (Throwable ignored) {
            }
            boolean ok = code >= 200 && code < 300 && jo != null && jo.optBoolean("success", false);
            if (!ok) {
                String err = jo == null ? "" : jo.optString("error", "");
                if (err == null || err.trim().isEmpty()) err = "HTTP " + code;
                throw new IOException(err.trim());
            }
            String link = jo.optString("url", "");
            if (link == null || link.trim().isEmpty()) {
                throw new IOException("上传结果缺少链接");
            }
            return new Result(link.trim(), jo.optString("raw", ""));
        } finally {
            if (conn != null) {
                try {
                    conn.disconnect();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    /** 归一化换行并裁剪到 mclo.gs 的行数 / 字节上限（超出时保留末尾最新内容） */
    private static String prepare(String content) {
        String s = content.replace("\r\n", "\n").replace('\r', '\n');
        if (s.length() > MAX_LINES * 2) {
            String[] lines = s.split("\n", -1);
            if (lines.length > MAX_LINES) {
                StringBuilder sb = new StringBuilder();
                for (int i = lines.length - MAX_LINES; i < lines.length; i++) {
                    if (sb.length() > 0) sb.append('\n');
                    sb.append(lines[i]);
                }
                s = sb.toString();
            }
        }
        byte[] bytes = s.getBytes(StandardCharsets.UTF_8);
        if (bytes.length > MAX_BYTES) {
            s = new String(bytes, bytes.length - MAX_BYTES, MAX_BYTES, StandardCharsets.UTF_8);
            int cut = s.indexOf('\n');
            if (cut >= 0 && cut + 1 < s.length()) s = s.substring(cut + 1);
        }
        return s;
    }

    private static String readLimited(InputStream in, int maxBytes) throws IOException {
        if (in == null) return "";
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (InputStream stream = in) {
            byte[] buf = new byte[8192];
            int n, total = 0;
            while (total < maxBytes && (n = stream.read(buf)) != -1) {
                int keep = Math.min(n, maxBytes - total);
                out.write(buf, 0, keep);
                total += keep;
            }
        }
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }
}
