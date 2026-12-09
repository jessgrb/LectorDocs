package com.lectordocs.app;

import android.net.Uri;
import android.text.TextUtils;
import android.util.Xml;
import android.webkit.MimeTypeMap;

import org.xmlpull.v1.XmlPullParser;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** Utilidades comunes: HTML, XML dentro de ZIP y rutas. */
final class Util {
    private Util() {}

    /** Marcador que se sustituye por "dark" o "" al servir la página. */
    static final String DARK = "LDDARKCLASS";

    static final String BASE_CSS =
            "html{-webkit-text-size-adjust:100%}" +
            "body{margin:0 auto;padding:16px 18px 56px;max-width:860px;font-family:Roboto,'Noto Sans',sans-serif;" +
            "font-size:16px;line-height:1.55;color:#1d1d1f;background:#fff;overflow-wrap:break-word}" +
            "h1,h2,h3,h4,h5,h6{line-height:1.25;margin:1em 0 .5em}" +
            ".p{margin:0 0 .6em;min-height:1em}" +
            "img{max-width:100%;height:auto}" +
            "a{color:#1a5fb4}" +
            ".tw{overflow-x:auto;margin:.6em 0}" +
            "table{border-collapse:collapse}" +
            "td,th{border:1px solid #c8c8c8;padding:4px 8px;vertical-align:top}" +
            "td .p,td p{margin:0}" +
            "pre{white-space:pre-wrap;font-family:'Roboto Mono',monospace;font-size:14px;line-height:1.45}" +
            "code{font-family:monospace;background:rgba(127,127,127,.15);padding:0 3px;border-radius:3px}" +
            "blockquote{border-left:4px solid #bbb;margin:.6em 0;padding:.2em 1em;color:#555}" +
            ".lb{display:inline-block;min-width:1.4em}" +
            ".note{color:#888;font-style:italic;margin:1em 0}" +
            ".err{padding:48px 8px;text-align:center;color:#555}" +
            ".err h2{color:#b3261e}" +
            "html.dark body{background:#121212;color:#e3e3e3}" +
            "html.dark a{color:#8ab4f8}" +
            "html.dark td,html.dark th{border-color:#444}" +
            "html.dark blockquote{color:#aaa;border-color:#555}" +
            "html.dark [style*=color]{color:inherit!important}" +
            "html.dark [style*=background]{background:transparent!important}" +
            "html.dark img{filter:brightness(.85)}";

    static String page(String title, String extraCss, String body, String script) {
        StringBuilder b = new StringBuilder(body.length() + 4096);
        b.append("<!DOCTYPE html><html class=\"").append(DARK).append("\"><head><meta charset=\"utf-8\">")
                .append("<meta name=\"viewport\" content=\"width=device-width, initial-scale=1, minimum-scale=1, maximum-scale=8\">")
                .append("<title>").append(esc(title)).append("</title><style>")
                .append(BASE_CSS).append(extraCss == null ? "" : extraCss)
                .append("</style></head><body>").append(body);
        if (script != null) b.append("<script>").append(script).append("</script>");
        b.append("</body></html>");
        return b.toString();
    }

    static String errorPage(String title, String message) {
        return page(title, null, "<div class=\"err\"><h2>No se pudo abrir el archivo</h2><p>"
                + esc(message) + "</p></div>", null);
    }

    static String esc(CharSequence s) {
        if (s == null) return "";
        StringBuilder b = new StringBuilder(s.length() + 16);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '<': b.append("&lt;"); break;
                case '>': b.append("&gt;"); break;
                case '&': b.append("&amp;"); break;
                case '"': b.append("&quot;"); break;
                default: b.append(c);
            }
        }
        return b.toString();
    }

    /** Ruta de un recurso del ZIP lista para usarse en src="..." */
    static String zipUrl(String path) {
        return "z/" + Uri.encode(path, "/");
    }

    static String local(String name) {
        int i = name.indexOf(':');
        return i >= 0 ? name.substring(i + 1) : name;
    }

    /**
     * Lee un atributo. Si el nombre trae prefijo (p. ej. "r:id") busca primero coincidencia exacta y luego
     * cualquier atributo con prefijo y el mismo nombre local; sin prefijo solo acepta atributos sin prefijo.
     */
    static String attr(XmlPullParser p, String name) {
        int n = p.getAttributeCount();
        for (int i = 0; i < n; i++) {
            if (name.equals(p.getAttributeName(i))) return p.getAttributeValue(i);
        }
        boolean wantPrefix = name.indexOf(':') >= 0;
        String loc = local(name);
        for (int i = 0; i < n; i++) {
            String an = p.getAttributeName(i);
            boolean hasPrefix = an.indexOf(':') >= 0;
            if (hasPrefix == wantPrefix && local(an).equals(loc)) return p.getAttributeValue(i);
        }
        return null;
    }

    static int parseInt(String s, int def) {
        if (s == null) return def;
        try {
            return Integer.parseInt(s.trim());
        } catch (NumberFormatException e) {
            return def;
        }
    }

    static byte[] readAll(InputStream in) throws IOException {
        try {
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
            return bo.toByteArray();
        } finally {
            in.close();
        }
    }

    static String readEntryString(ZipFile z, String name) throws IOException {
        ZipEntry e = z.getEntry(name);
        if (e == null) return null;
        return new String(readAll(z.getInputStream(e)), StandardCharsets.UTF_8);
    }

    static XmlPullParser parser(ZipFile z, String name) throws Exception {
        ZipEntry e = z.getEntry(name);
        if (e == null) return null;
        byte[] data = readAll(z.getInputStream(e));
        XmlPullParser p = Xml.newPullParser();
        p.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false);
        p.setInput(new ByteArrayInputStream(data), null);
        return p;
    }

    /** Lee un archivo .rels (Id -> Target). */
    static Map<String, String> rels(ZipFile z, String relsPath) throws Exception {
        Map<String, String> m = new HashMap<>();
        XmlPullParser p = parser(z, relsPath);
        if (p == null) return m;
        for (int ev = p.getEventType(); ev != XmlPullParser.END_DOCUMENT; ev = p.next()) {
            if (ev == XmlPullParser.START_TAG && "Relationship".equals(local(p.getName()))) {
                String id = attr(p, "Id");
                String target = attr(p, "Target");
                if (id != null && target != null) m.put(id, target);
            }
        }
        return m;
    }

    static String dirOf(String path) {
        int i = path.lastIndexOf('/');
        return i >= 0 ? path.substring(0, i + 1) : "";
    }

    static String relsPathFor(String part) {
        int i = part.lastIndexOf('/');
        String dir = i >= 0 ? part.substring(0, i + 1) : "";
        String file = i >= 0 ? part.substring(i + 1) : part;
        return dir + "_rels/" + file + ".rels";
    }

    /** Resuelve una ruta relativa dentro del ZIP (sin "/" inicial). */
    static String resolve(String baseDir, String rel) {
        if (rel == null) return null;
        int q = rel.indexOf('#');
        if (q >= 0) rel = rel.substring(0, q);
        rel = rel.replace('\\', '/');
        String path = rel.startsWith("/") ? rel.substring(1) : baseDir + rel;
        ArrayList<String> st = new ArrayList<>();
        for (String s : path.split("/")) {
            if (s.isEmpty() || s.equals(".")) continue;
            if (s.equals("..")) {
                if (!st.isEmpty()) st.remove(st.size() - 1);
            } else {
                st.add(s);
            }
        }
        return TextUtils.join("/", st);
    }

    static String ext(String name) {
        if (name == null) return "";
        int i = name.lastIndexOf('.');
        if (i < 0 || i == name.length() - 1) return "";
        String e = name.substring(i + 1).toLowerCase(Locale.ROOT);
        return e.matches("[a-z0-9]{1,8}") ? e : "";
    }

    static String mimeFor(String path) {
        String e = ext(path);
        switch (e) {
            case "svg": return "image/svg+xml";
            case "xhtml": case "html": case "htm": return "text/html";
            case "css": return "text/css";
            case "jpg": case "jpeg": return "image/jpeg";
            case "png": return "image/png";
            case "gif": return "image/gif";
            case "webp": return "image/webp";
            case "bmp": return "image/bmp";
        }
        String m = MimeTypeMap.getSingleton().getMimeTypeFromExtension(e);
        return m != null ? m : "application/octet-stream";
    }

    static boolean isImageExt(String e) {
        switch (e) {
            case "jpg": case "jpeg": case "png": case "gif": case "webp": case "bmp": case "svg": case "heic": case "heif":
                return true;
            default:
                return false;
        }
    }
}
