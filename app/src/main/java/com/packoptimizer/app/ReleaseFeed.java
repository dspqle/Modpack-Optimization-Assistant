package com.packoptimizer.app;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 解析 GitHub Releases 的 Atom 订阅源（releases.atom）。
 * 不依赖第三方库，输出每条 Release 的标题、页面链接与纯文本更新说明。
 */
final class ReleaseFeed {

    private static final Pattern ENTRY = Pattern.compile("<entry\\b[^>]*>(.*?)</entry>", Pattern.DOTALL);
    private static final Pattern TITLE = Pattern.compile("<title\\b[^>]*>(.*?)</title>", Pattern.DOTALL);
    private static final Pattern LINK = Pattern.compile("<link\\b[^>]*?href=\"([^\"]+)\"");
    private static final Pattern CONTENT = Pattern.compile("<content\\b[^>]*>(.*?)</content>", Pattern.DOTALL);
    private static final Pattern HTML_TAGS = Pattern.compile("(?is)<[^>]+>");

    private ReleaseFeed() {}

    static final class Entry {
        final String title;
        final String url;
        final String notes;

        Entry(String title, String url, String notes) {
            this.title = title;
            this.url = url;
            this.notes = notes;
        }
    }

    static List<Entry> parse(String xml) {
        List<Entry> out = new ArrayList<>();
        if (xml == null || xml.isEmpty()) return out;
        Matcher entryMatcher = ENTRY.matcher(xml);
        while (entryMatcher.find()) {
            String block = entryMatcher.group(1);
            String titleRaw = matchGroup(TITLE, block);
            String title = titleRaw == null ? "" : decodeEntities(titleRaw).trim();

            String href = matchGroup(LINK, block);
            String url = href == null ? "" : decodeEntities(href).trim();

            String contentRaw = matchGroup(CONTENT, block);
            String html = contentRaw == null ? "" : decodeEntities(contentRaw);
            String notes = htmlToPlain(html);
            out.add(new Entry(title, url, notes));
        }
        return out;
    }

    /** Atom content 中存放的是 HTML 文本（已做 XML 转义），在这里转为可读纯文本 */
    static String htmlToPlain(String html) {
        if (html == null || html.isEmpty()) return "";
        String s = html.replace("\r\n", "\n").replace('\r', '\n');
        s = Pattern.compile("(?i)<br\\s*/?>").matcher(s).replaceAll("\n");
        s = Pattern.compile("(?i)</(p|div|h[1-6]|ul|ol|blockquote|pre|tr)\\s*>").matcher(s).replaceAll("\n");
        s = Pattern.compile("(?i)<li[^>]*>").matcher(s).replaceAll("• ");
        s = Pattern.compile("(?i)</li\\s*>").matcher(s).replaceAll("\n");
        s = HTML_TAGS.matcher(s).replaceAll("");
        s = decodeEntities(s);
        s = s.replace("\u00A0", " ");
        s = s.replaceAll("[ \\t]+\\n", "\n");
        s = s.replaceAll("\\n[ \\t]*\\n+", "\n");
        return s.trim();
    }

    private static String matchGroup(Pattern p, String text) {
        Matcher m = p.matcher(text);
        return m.find() ? m.group(1) : null;
    }

    private static String decodeEntities(String s) {
        if (s == null || s.indexOf('&') < 0) return s;
        StringBuilder out = new StringBuilder(s.length());
        int i = 0;
        int len = s.length();
        while (i < len) {
            char c = s.charAt(i);
            if (c != '&') {
                out.append(c);
                i++;
                continue;
            }
            int semi = s.indexOf(';', i + 1);
            if (semi < 0 || semi - i > 12) {
                out.append(c);
                i++;
                continue;
            }
            String name = s.substring(i + 1, semi);
            String rep = null;
            if ("amp".equals(name)) rep = "&";
            else if ("lt".equals(name)) rep = "<";
            else if ("gt".equals(name)) rep = ">";
            else if ("quot".equals(name)) rep = "\"";
            else if ("apos".equals(name)) rep = "'";
            else if ("nbsp".equals(name)) rep = "\u00A0";
            else if ("hellip".equals(name)) rep = "…";
            else if ("mdash".equals(name)) rep = "—";
            else if ("ndash".equals(name)) rep = "–";
            else if ("ldquo".equals(name)) rep = "“";
            else if ("rdquo".equals(name)) rep = "”";
            else if ("lsquo".equals(name)) rep = "‘";
            else if ("rsquo".equals(name)) rep = "’";
            else if (name.startsWith("#")) {
                try {
                    int cp;
                    if (name.startsWith("#x") || name.startsWith("#X")) {
                        cp = Integer.parseInt(name.substring(2), 16);
                    } else {
                        cp = Integer.parseInt(name.substring(1), 10);
                    }
                    if (cp > 0 && cp <= Character.MAX_CODE_POINT) {
                        rep = new String(Character.toChars(cp));
                    }
                } catch (NumberFormatException ignored) {
                }
            }
            if (rep != null) {
                out.append(rep);
                i = semi + 1;
            } else {
                out.append(c);
                i++;
            }
        }
        return out.toString();
    }
}
