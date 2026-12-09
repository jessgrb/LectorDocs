package com.lectordocs.app;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Texto plano, Markdown, CSV, JSON, HTML y RTF. */
final class TextConverter {
    private TextConverter() {}

    static final int MAX_CHARS = 4_000_000;

    /** ¿Parece texto? (sin bytes nulos en los primeros 8 KB) */
    static boolean looksText(File f) throws IOException {
        byte[] b = new byte[8192];
        int n;
        try (InputStream in = new FileInputStream(f)) {
            n = in.read(b);
        }
        if (n <= 0) return true;
        if (n >= 2 && ((b[0] == (byte) 0xFF && b[1] == (byte) 0xFE) || (b[0] == (byte) 0xFE && b[1] == (byte) 0xFF))) return true;
        int ctrl = 0;
        for (int i = 0; i < n; i++) {
            int c = b[i] & 0xFF;
            if (c == 0) return false;
            if (c < 9 || (c > 13 && c < 32 && c != 27)) ctrl++;
        }
        return ctrl < n / 50 + 1;
    }

    static String decode(byte[] b) {
        if (b.length >= 3 && b[0] == (byte) 0xEF && b[1] == (byte) 0xBB && b[2] == (byte) 0xBF) {
            return new String(b, 3, b.length - 3, StandardCharsets.UTF_8);
        }
        if (b.length >= 2 && b[0] == (byte) 0xFF && b[1] == (byte) 0xFE) {
            return new String(b, 2, b.length - 2, StandardCharsets.UTF_16LE);
        }
        if (b.length >= 2 && b[0] == (byte) 0xFE && b[1] == (byte) 0xFF) {
            return new String(b, 2, b.length - 2, StandardCharsets.UTF_16BE);
        }
        try {
            return StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(b)).toString();
        } catch (CharacterCodingException e) {
            Charset cp;
            try {
                cp = Charset.forName("windows-1252");
            } catch (Exception ex) {
                cp = StandardCharsets.ISO_8859_1;
            }
            return new String(b, cp);
        }
    }

    static String convert(byte[] data, String ext, String mime, String title) {
        String text = decode(data);
        boolean truncated = false;
        if (text.length() > MAX_CHARS) {
            text = text.substring(0, MAX_CHARS);
            truncated = true;
        }
        String body;
        String css = null;
        if (mime == null) mime = "";
        if (ext.equals("rtf") || mime.contains("rtf") || text.startsWith("{\\rtf")) {
            body = paragraphs(rtfToText(text));
        } else if (ext.equals("md") || ext.equals("markdown") || mime.contains("markdown")) {
            body = markdown(text);
        } else if (ext.equals("csv") || ext.equals("tsv") || mime.contains("csv") || mime.contains("tab-separated")) {
            body = csv(text, ext.equals("tsv") ? '\t' : 0);
            css = "body{max-width:none;padding:8px}table{font-size:14px}td{white-space:nowrap}tr:first-child td{font-weight:bold;background:rgba(127,127,127,.12)}";
        } else if (ext.equals("json") || mime.contains("json")) {
            body = "<pre>" + Util.esc(prettyJson(text)) + "</pre>";
        } else if (ext.equals("html") || ext.equals("htm") || ext.equals("xhtml") || mime.contains("html")) {
            body = html(text);
        } else {
            body = "<pre>" + Util.esc(text) + "</pre>";
        }
        if (truncated) body += "<p class=\"note\">El archivo es muy grande: se muestra solo el principio.</p>";
        return Util.page(title, css, body, null);
    }

    private static String paragraphs(String text) {
        StringBuilder b = new StringBuilder(text.length() + 1024);
        for (String line : text.split("\n", -1)) {
            b.append("<div class=\"p\">");
            if (line.trim().isEmpty()) b.append("<br>");
            else b.append(Util.esc(line).replace("\t", "&emsp;"));
            b.append("</div>");
        }
        return b.toString();
    }

    private static String prettyJson(String t) {
        String s = t.trim();
        try {
            if (s.startsWith("{")) return new JSONObject(s).toString(2);
            if (s.startsWith("[")) return new JSONArray(s).toString(2);
        } catch (Exception ignored) {
        }
        return t;
    }

    private static final Pattern HTML_BODY = Pattern.compile("(?is)<body[^>]*>(.*?)(</body>|$)");
    private static final Pattern HTML_DANGER = Pattern.compile("(?is)<script\\b.*?</script>|<iframe\\b.*?</iframe>|<object\\b.*?</object>|<embed\\b[^>]*>|<link\\b[^>]*>|<meta\\b[^>]*>|<base\\b[^>]*>");
    private static final Pattern HTML_EVENTS = Pattern.compile("(?i)\\son\\w+\\s*=\\s*(\"[^\"]*\"|'[^']*'|[^\\s>]+)");
    private static final Pattern HTML_JSURL = Pattern.compile("(?i)javascript:");

    private static String html(String t) {
        Matcher m = HTML_BODY.matcher(t);
        String body = m.find() ? m.group(1) : t;
        body = HTML_DANGER.matcher(body).replaceAll("");
        body = HTML_EVENTS.matcher(body).replaceAll("");
        body = HTML_JSURL.matcher(body).replaceAll("");
        return body;
    }

    // ---------- CSV ----------
    static String csv(String text, char forced) {
        char d = forced;
        if (d == 0) {
            int nl = text.indexOf('\n');
            String first = nl >= 0 ? text.substring(0, nl) : text;
            int c = count(first, ','), s = count(first, ';'), tb = count(first, '\t');
            d = tb > c && tb > s ? '\t' : (s > c ? ';' : ',');
        }
        List<List<String>> rows = new ArrayList<>();
        List<String> row = new ArrayList<>();
        StringBuilder cell = new StringBuilder();
        boolean q = false;
        int maxRows = 5000;
        for (int i = 0; i < text.length() && rows.size() < maxRows; i++) {
            char ch = text.charAt(i);
            if (q) {
                if (ch == '"') {
                    if (i + 1 < text.length() && text.charAt(i + 1) == '"') {
                        cell.append('"');
                        i++;
                    } else q = false;
                } else cell.append(ch);
            } else if (ch == '"') {
                q = true;
            } else if (ch == d) {
                row.add(cell.toString());
                cell.setLength(0);
            } else if (ch == '\n') {
                row.add(cell.toString());
                cell.setLength(0);
                rows.add(row);
                row = new ArrayList<>();
            } else if (ch != '\r') {
                cell.append(ch);
            }
        }
        if (cell.length() > 0 || !row.isEmpty()) {
            row.add(cell.toString());
            rows.add(row);
        }
        StringBuilder b = new StringBuilder("<div class=\"tw\"><table>");
        for (List<String> r : rows) {
            b.append("<tr>");
            for (String c : r) b.append("<td>").append(Util.esc(c)).append("</td>");
            b.append("</tr>");
        }
        b.append("</table></div>");
        if (rows.size() >= maxRows) b.append("<p class=\"note\">Se muestran solo las primeras ").append(maxRows).append(" filas.</p>");
        return b.toString();
    }

    private static int count(String s, char c) {
        int n = 0;
        for (int i = 0; i < s.length(); i++) if (s.charAt(i) == c) n++;
        return n;
    }

    // ---------- Markdown (subconjunto) ----------
    private static final Pattern MD_HEADING = Pattern.compile("^(#{1,6})\\s+(.*?)\\s*#*\\s*$");
    private static final Pattern MD_LIST = Pattern.compile("^\\s*([-*+]|\\d+[.)])\\s+(.*)$");
    private static final Pattern MD_HR = Pattern.compile("^\\s*([-*_])(\\s*\\1){2,}\\s*$");
    private static final Pattern MD_CODE = Pattern.compile("`([^`]+)`");
    private static final Pattern MD_BOLD = Pattern.compile("(\\*\\*|__)(.+?)\\1");
    private static final Pattern MD_ITALIC = Pattern.compile("(?<![\\w*])([*_])(?!\\s)(.+?)(?<!\\s)\\1(?![\\w*])");
    private static final Pattern MD_IMAGE = Pattern.compile("!\\[([^\\]]*)\\]\\(([^)\\s]+)[^)]*\\)");
    private static final Pattern MD_LINK = Pattern.compile("\\[([^\\]]+)\\]\\(([^)\\s]+)[^)]*\\)");

    static String inline(String raw) {
        String s = Util.esc(raw);
        // Protege el código en línea
        List<String> codes = new ArrayList<>();
        Matcher cm = MD_CODE.matcher(s);
        StringBuffer sb = new StringBuffer();
        while (cm.find()) {
            codes.add(cm.group(1));
            cm.appendReplacement(sb, Matcher.quoteReplacement("\u0000" + (codes.size() - 1) + "\u0000"));
        }
        cm.appendTail(sb);
        s = sb.toString();
        s = MD_IMAGE.matcher(s).replaceAll("[$1]");
        s = MD_LINK.matcher(s).replaceAll("<a href=\"$2\">$1</a>");
        s = MD_BOLD.matcher(s).replaceAll("<b>$2</b>");
        s = MD_ITALIC.matcher(s).replaceAll("<i>$2</i>");
        for (int i = 0; i < codes.size(); i++) {
            s = s.replace("\u0000" + i + "\u0000", "<code>" + codes.get(i) + "</code>");
        }
        return s;
    }

    static String markdown(String text) {
        StringBuilder out = new StringBuilder(text.length() + 2048);
        StringBuilder para = new StringBuilder();
        String list = null; // "ul" / "ol"
        boolean code = false, quote = false;
        for (String line : text.replace("\r", "").split("\n", -1)) {
            if (line.trim().startsWith("```")) {
                flush(out, para);
                list = closeList(out, list);
                if (quote) { out.append("</blockquote>"); quote = false; }
                out.append(code ? "</code></pre>" : "<pre><code>");
                code = !code;
                continue;
            }
            if (code) {
                out.append(Util.esc(line)).append('\n');
                continue;
            }
            if (line.trim().isEmpty()) {
                flush(out, para);
                list = closeList(out, list);
                if (quote) { out.append("</blockquote>"); quote = false; }
                continue;
            }
            Matcher m;
            if ((m = MD_HEADING.matcher(line)).matches()) {
                flush(out, para);
                list = closeList(out, list);
                int l = m.group(1).length();
                out.append("<h").append(l).append('>').append(inline(m.group(2))).append("</h").append(l).append('>');
            } else if (MD_HR.matcher(line).matches()) {
                flush(out, para);
                list = closeList(out, list);
                out.append("<hr>");
            } else if ((m = MD_LIST.matcher(line)).matches()) {
                flush(out, para);
                String want = Character.isDigit(m.group(1).charAt(0)) ? "ol" : "ul";
                if (!want.equals(list)) {
                    list = closeList(out, list);
                    out.append('<').append(want).append('>');
                    list = want;
                }
                out.append("<li>").append(inline(m.group(2))).append("</li>");
            } else if (line.startsWith(">")) {
                flush(out, para);
                list = closeList(out, list);
                if (!quote) { out.append("<blockquote>"); quote = true; }
                out.append("<div>").append(inline(line.replaceFirst("^>\\s?", ""))).append("</div>");
            } else {
                if (list != null) list = closeList(out, list);
                if (para.length() > 0) para.append(line.endsWith("  ") ? "<br>" : " ");
                para.append(inline(line.trim()));
            }
        }
        flush(out, para);
        closeList(out, list);
        if (code) out.append("</code></pre>");
        if (quote) out.append("</blockquote>");
        return out.toString();
    }

    private static void flush(StringBuilder out, StringBuilder para) {
        if (para.length() > 0) {
            out.append("<p>").append(para).append("</p>");
            para.setLength(0);
        }
    }

    private static String closeList(StringBuilder out, String list) {
        if (list != null) out.append("</").append(list).append('>');
        return null;
    }

    // ---------- RTF (solo texto) ----------
    private static final String[] RTF_SKIP = {"fonttbl", "colortbl", "stylesheet", "info", "pict", "object",
            "header", "headerl", "headerr", "headerf", "footer", "footerl", "footerr", "footerf", "footnote",
            "listtable", "listoverridetable", "rsidtbl", "generator", "xmlnstbl", "themedata",
            "colorschememapping", "datastore", "latentstyles", "pgdsctbl", "filetbl", "revtbl", "fldinst", "bkmkstart", "bkmkend"};

    static String rtfToText(String rtf) {
        StringBuilder out = new StringBuilder(rtf.length() / 2);
        Deque<Boolean> stack = new ArrayDeque<>();
        boolean skip = false;
        int uc = 1, toSkip = 0;
        int n = rtf.length(), i = 0;
        while (i < n) {
            char c = rtf.charAt(i);
            if (c == '{') {
                stack.push(skip);
                i++;
            } else if (c == '}') {
                skip = stack.isEmpty() ? false : stack.pop();
                i++;
            } else if (c == '\\') {
                i++;
                if (i >= n) break;
                char c2 = rtf.charAt(i);
                if (Character.isLetter(c2)) {
                    int s = i;
                    while (i < n && Character.isLetter(rtf.charAt(i))) i++;
                    String word = rtf.substring(s, i);
                    int ps = i;
                    if (i < n && (rtf.charAt(i) == '-' || Character.isDigit(rtf.charAt(i)))) {
                        i++;
                        while (i < n && Character.isDigit(rtf.charAt(i))) i++;
                    }
                    String param = rtf.substring(ps, i);
                    if (i < n && rtf.charAt(i) == ' ') i++;
                    boolean isSkip = false;
                    for (String k : RTF_SKIP) {
                        if (k.equals(word)) {
                            isSkip = true;
                            break;
                        }
                    }
                    if (isSkip) {
                        skip = true;
                        continue;
                    }
                    if (word.equals("uc")) {
                        uc = Util.parseInt(param, 1);
                        continue;
                    }
                    if (skip) continue;
                    switch (word) {
                        case "par": case "line": case "sect": case "page": case "row": out.append('\n'); break;
                        case "tab": case "cell": out.append('\t'); break;
                        case "emdash": out.append('—'); break;
                        case "endash": out.append('–'); break;
                        case "bullet": out.append('•'); break;
                        case "lquote": out.append('‘'); break;
                        case "rquote": out.append('’'); break;
                        case "ldblquote": out.append('“'); break;
                        case "rdblquote": out.append('”'); break;
                        case "u": {
                            int v = Util.parseInt(param, 0);
                            if (v < 0) v += 65536;
                            out.append((char) v);
                            toSkip = uc;
                            break;
                        }
                    }
                } else if (c2 == '\'') {
                    if (i + 2 < n) {
                        String hex = rtf.substring(i + 1, i + 3);
                        i += 3;
                        if (!skip) {
                            if (toSkip > 0) toSkip--;
                            else {
                                try {
                                    byte bt = (byte) Integer.parseInt(hex, 16);
                                    out.append(new String(new byte[]{bt}, Charset.forName("windows-1252")));
                                } catch (Exception ignored) {
                                }
                            }
                        }
                    } else i = n;
                } else if (c2 == '*') {
                    skip = true;
                    i++;
                } else if (c2 == '\\' || c2 == '{' || c2 == '}') {
                    if (!skip) out.append(c2);
                    i++;
                } else if (c2 == '~') {
                    if (!skip) out.append('\u00A0');
                    i++;
                } else if (c2 == '_') {
                    if (!skip) out.append('-');
                    i++;
                } else if (c2 == '\n' || c2 == '\r') {
                    if (!skip) out.append('\n');
                    i++;
                } else {
                    i++;
                }
            } else if (c == '\r' || c == '\n') {
                i++;
            } else {
                if (!skip) {
                    if (toSkip > 0) toSkip--;
                    else out.append(c);
                }
                i++;
            }
        }
        return out.toString().trim();
    }
}
