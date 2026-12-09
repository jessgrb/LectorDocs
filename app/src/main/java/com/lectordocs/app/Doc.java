package com.lectordocs.app;

import android.webkit.WebResourceResponse;

import java.io.ByteArrayInputStream;
import java.io.Closeable;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** Documento ya convertido: una página HTML más los recursos que necesita (imágenes, páginas de PDF...). */
final class Doc implements Closeable {
    final String kind;      // "pdf", "docx", "xlsx", "pptx", "odt", "epub", "texto", "imagen", "error"
    final String html;
    ZipFile zip;
    PdfPages pdf;
    File rawFile;
    String rawMime;

    Doc(String kind, String html) {
        this.kind = kind;
        this.html = html;
    }

    boolean isError() {
        return "error".equals(kind);
    }

    boolean isPdf() {
        return pdf != null;
    }

    WebResourceResponse serve(String path, boolean dark) throws IOException {
        if (path.equals("index.html")) {
            String h = html.replaceFirst(Util.DARK, dark ? "dark" : "");
            return resp("text/html", "utf-8", new ByteArrayInputStream(h.getBytes(StandardCharsets.UTF_8)));
        }
        if (path.startsWith("z/") && zip != null) {
            ZipEntry e = zip.getEntry(path.substring(2));
            if (e == null) return null;
            return resp(Util.mimeFor(e.getName()), null, zip.getInputStream(e));
        }
        if (path.startsWith("pdf/") && pdf != null) {
            int dot = path.indexOf('.');
            if (dot < 0) return null;
            int idx = Util.parseInt(path.substring(4, dot), -1);
            byte[] b = pdf.render(idx);
            if (b == null) return null;
            return resp("image/jpeg", null, new ByteArrayInputStream(b));
        }
        if (path.equals("file") && rawFile != null) {
            return resp(rawMime != null ? rawMime : "application/octet-stream", null, new FileInputStream(rawFile));
        }
        return null;
    }

    static WebResourceResponse resp(String mime, String enc, InputStream in) {
        WebResourceResponse r = new WebResourceResponse(mime, enc, in);
        Map<String, String> h = new HashMap<>();
        h.put("Cache-Control", "no-store");
        h.put("Access-Control-Allow-Origin", "*");
        r.setResponseHeaders(h);
        return r;
    }

    @Override
    public void close() {
        if (zip != null) {
            try {
                zip.close();
            } catch (IOException ignored) {
            }
            zip = null;
        }
        if (pdf != null) {
            pdf.close();
            pdf = null;
        }
    }
}
