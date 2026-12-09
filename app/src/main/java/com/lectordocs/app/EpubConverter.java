package com.lectordocs.app;

import android.net.Uri;

import org.xmlpull.v1.XmlPullParser;

import java.util.ArrayList;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** Convierte un .epub (libro electrónico) en una sola página HTML con todos los capítulos. */
final class EpubConverter {
    private EpubConverter() {}

    static final String CSS = ".ch{border-bottom:1px solid rgba(127,127,127,.3);padding-bottom:1.5em;margin-bottom:1.5em}" +
            "body{font-family:Georgia,'Noto Serif',serif;font-size:18px;line-height:1.65}" +
            "p{margin:0 0 .8em}";

    private static final Pattern BODY = Pattern.compile("(?is)<body[^>]*>(.*)</body>");
    private static final Pattern SCRIPT = Pattern.compile("(?is)<script\\b.*?</script>|<style\\b.*?</style>|<link\\b[^>]*>");
    private static final Pattern EVENT = Pattern.compile("(?i)\\son\\w+\\s*=\\s*(\"[^\"]*\"|'[^']*')");
    private static final Pattern ATTR = Pattern.compile("(?i)\\b(src|href|xlink:href|poster)\\s*=\\s*([\"'])(.*?)\\2");
    private static final Pattern SELF_CLOSING = Pattern.compile(
            "(?i)<((?!(?:br|hr|img|input|meta|link|col|area|base|wbr|source|embed|param|track)\\b)[a-z][\\w:-]*)(\\s[^<>]*?)?\\s*/>");

    static String convert(ZipFile zip, String fallbackTitle) throws Exception {
        String opf = null;
        XmlPullParser p = Util.parser(zip, "META-INF/container.xml");
        if (p != null) {
            for (int ev = p.getEventType(); ev != XmlPullParser.END_DOCUMENT && opf == null; ev = p.next()) {
                if (ev == XmlPullParser.START_TAG && Util.local(p.getName()).equals("rootfile")) {
                    opf = Util.attr(p, "full-path");
                }
            }
        }
        if (opf == null) {
            Enumeration<? extends ZipEntry> en = zip.entries();
            while (en.hasMoreElements()) {
                String n = en.nextElement().getName();
                if (n.toLowerCase().endsWith(".opf")) {
                    opf = n;
                    break;
                }
            }
        }
        if (opf == null) throw new IllegalStateException("EPUB sin índice de contenido (.opf).");
        String base = Util.dirOf(opf);

        Map<String, String> manifest = new HashMap<>();
        List<String> spine = new ArrayList<>();
        String title = null;
        boolean inTitle = false;
        p = Util.parser(zip, opf);
        if (p == null) throw new IllegalStateException("No se encontró " + opf);
        for (int ev = p.getEventType(); ev != XmlPullParser.END_DOCUMENT; ev = p.next()) {
            if (ev == XmlPullParser.START_TAG) {
                String n = Util.local(p.getName());
                if (n.equals("item")) {
                    String id = Util.attr(p, "id"), href = Util.attr(p, "href");
                    if (id != null && href != null) manifest.put(id, href);
                } else if (n.equals("itemref")) {
                    String idref = Util.attr(p, "idref");
                    if (idref != null) spine.add(idref);
                } else if (n.equals("title") && title == null) {
                    inTitle = true;
                }
            } else if (ev == XmlPullParser.END_TAG) {
                if (Util.local(p.getName()).equals("title")) inTitle = false;
            } else if (ev == XmlPullParser.TEXT && inTitle && title == null) {
                String t = p.getText().trim();
                if (!t.isEmpty()) title = t;
            }
        }

        List<String> paths = new ArrayList<>();
        Map<String, Integer> chapterIndex = new HashMap<>();
        for (String idref : spine) {
            String href = manifest.get(idref);
            if (href == null) continue;
            String path = Util.resolve(base, Uri.decode(href));
            chapterIndex.put(path, paths.size());
            paths.add(path);
        }

        StringBuilder out = new StringBuilder(256 * 1024);
        for (int i = 0; i < paths.size(); i++) {
            String path = paths.get(i);
            String x = Util.readEntryString(zip, path);
            if (x == null) continue;
            Matcher bm = BODY.matcher(x);
            String body = bm.find() ? bm.group(1) : x;
            body = SCRIPT.matcher(body).replaceAll("");
            body = EVENT.matcher(body).replaceAll("");
            body = fixSelfClosing(body);
            body = rewrite(body, Util.dirOf(path), chapterIndex);
            out.append("<section class=\"ch\" id=\"c").append(i).append("\">").append(body).append("</section>");
        }
        if (paths.isEmpty()) out.append("<p class=\"note\">El libro no tiene capítulos legibles.</p>");
        return Util.page(title != null ? title : fallbackTitle, CSS, out.toString(), null);
    }

    static String fixSelfClosing(String s) {
        Matcher m = SELF_CLOSING.matcher(s);
        StringBuilder b = new StringBuilder(s.length() + 256);
        int last = 0;
        while (m.find()) {
            b.append(s, last, m.start());
            String tag = m.group(1);
            String attrs = m.group(2) != null ? m.group(2) : "";
            b.append('<').append(tag).append(attrs).append("></").append(tag).append('>');
            last = m.end();
        }
        b.append(s, last, s.length());
        return b.toString();
    }

    static String rewrite(String body, String dir, Map<String, Integer> chapters) {
        Matcher m = ATTR.matcher(body);
        StringBuilder b = new StringBuilder(body.length() + 1024);
        int last = 0;
        while (m.find()) {
            b.append(body, last, m.start());
            String attr = m.group(1), q = m.group(2), val = m.group(3).trim();
            String repl;
            if (val.isEmpty() || val.startsWith("#") || val.contains(":")) {
                repl = val;
            } else {
                String frag = null, pathPart = val;
                int h = val.indexOf('#');
                if (h >= 0) {
                    frag = val.substring(h + 1);
                    pathPart = val.substring(0, h);
                }
                int qm = pathPart.indexOf('?');
                if (qm >= 0) pathPart = pathPart.substring(0, qm);
                String resolved = Util.resolve(dir, Uri.decode(pathPart));
                Integer ch = chapters.get(resolved);
                if (attr.equalsIgnoreCase("href") && ch != null) {
                    repl = "#" + (frag != null && !frag.isEmpty() ? frag : "c" + ch);
                } else {
                    repl = Util.zipUrl(resolved) + (frag != null ? "#" + frag : "");
                }
            }
            b.append(attr).append('=').append(q).append(repl).append(q);
            last = m.end();
        }
        b.append(body, last, body.length());
        return b.toString();
    }
}
