package com.lectordocs.app;

import org.xmlpull.v1.XmlPullParser;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** Convierte un .pptx (PowerPoint) a HTML: el texto, tablas e imágenes de cada diapositiva. */
final class PptxConverter {
    static final String CSS =
            ".slide{border:1px solid #ddd;border-radius:10px;padding:12px 16px;margin:0 0 18px;box-shadow:0 1px 3px rgba(0,0,0,.12)}" +
            ".sn{font-size:12px;color:#888;margin-bottom:6px}" +
            ".slide h3{margin:.2em 0 .5em}" +
            ".slide p{margin:.25em 0}" +
            "html.dark .slide{border-color:#333}";

    private static final Pattern SLIDE_NUM = Pattern.compile("ppt/slides/slide(\\d+)\\.xml");

    private final ZipFile zip;

    PptxConverter(ZipFile zip) {
        this.zip = zip;
    }

    String convert(String title) throws Exception {
        List<String> slides = new ArrayList<>();
        Map<String, String> presRels = Util.rels(zip, "ppt/_rels/presentation.xml.rels");
        XmlPullParser p = Util.parser(zip, "ppt/presentation.xml");
        if (p != null) {
            for (int ev = p.getEventType(); ev != XmlPullParser.END_DOCUMENT; ev = p.next()) {
                if (ev == XmlPullParser.START_TAG && Util.local(p.getName()).equals("sldId")) {
                    String rid = Util.attr(p, "r:id");
                    String target = rid != null ? presRels.get(rid) : null;
                    if (target != null) slides.add(Util.resolve("ppt/", target));
                }
            }
        }
        if (slides.isEmpty()) {
            List<int[]> found = new ArrayList<>();
            Enumeration<? extends ZipEntry> en = zip.entries();
            while (en.hasMoreElements()) {
                Matcher m = SLIDE_NUM.matcher(en.nextElement().getName());
                if (m.matches()) found.add(new int[]{Util.parseInt(m.group(1), 0)});
            }
            Collections.sort(found, (a, b) -> Integer.compare(a[0], b[0]));
            for (int[] f : found) slides.add("ppt/slides/slide" + f[0] + ".xml");
        }

        StringBuilder out = new StringBuilder(32 * 1024);
        for (int i = 0; i < slides.size(); i++) {
            out.append("<section class=\"slide\" id=\"d").append(i + 1).append("\"><div class=\"sn\">Diapositiva ")
                    .append(i + 1).append(" de ").append(slides.size()).append("</div>");
            renderSlide(slides.get(i), out);
            out.append("</section>");
        }
        if (slides.isEmpty()) out.append("<p class=\"note\">La presentación no tiene diapositivas.</p>");
        return Util.page(title, CSS, out.toString(), null);
    }

    private void renderSlide(String path, StringBuilder slide) throws Exception {
        XmlPullParser p = Util.parser(zip, path);
        if (p == null) return;
        Map<String, String> rels = Util.rels(zip, Util.relsPathFor(path));
        String dir = Util.dirOf(path);
        StringBuilder shape = null, para = null;
        boolean title = false, inT = false;
        int lvl = 0, skip = 0;
        for (int ev = p.getEventType(); ev != XmlPullParser.END_DOCUMENT; ev = p.next()) {
            if (skip > 0) {
                if (ev == XmlPullParser.START_TAG) skip++;
                else if (ev == XmlPullParser.END_TAG) skip--;
                continue;
            }
            StringBuilder target = shape != null ? shape : slide;
            if (ev == XmlPullParser.START_TAG) {
                String n = Util.local(p.getName());
                switch (n) {
                    case "Fallback": skip = 1; break;
                    case "sp": shape = new StringBuilder(); title = false; break;
                    case "ph": {
                        String type = Util.attr(p, "type");
                        if ("title".equals(type) || "ctrTitle".equals(type)) title = true;
                        break;
                    }
                    case "p": para = new StringBuilder(); lvl = 0; break;
                    case "pPr": lvl = Util.parseInt(Util.attr(p, "lvl"), 0); break;
                    case "t": inT = true; break;
                    case "br": if (para != null) para.append("<br>"); break;
                    case "tbl": target.append("<div class=\"tw\"><table>"); break;
                    case "tr": target.append("<tr>"); break;
                    case "tc": target.append("<td>"); break;
                    case "blip": {
                        String id = Util.attr(p, "r:embed");
                        String t = id != null ? rels.get(id) : null;
                        if (t != null && !t.contains("://")) {
                            String img = Util.resolve(dir, t);
                            String lower = img.toLowerCase(Locale.ROOT);
                            if (!lower.endsWith(".emf") && !lower.endsWith(".wmf")) {
                                target.append("<p><img alt=\"\" src=\"").append(Util.zipUrl(img)).append("\"></p>");
                            }
                        }
                        break;
                    }
                }
            } else if (ev == XmlPullParser.END_TAG) {
                String n = Util.local(p.getName());
                switch (n) {
                    case "t": inT = false; break;
                    case "p":
                        if (para != null) {
                            String c = para.toString().trim();
                            if (!c.isEmpty()) {
                                if (title) target.append("<h3>").append(c).append("</h3>");
                                else if (lvl > 0) target.append("<p style=\"margin-left:").append(lvl * 1.2f).append("em\">").append(c).append("</p>");
                                else target.append("<p>").append(c).append("</p>");
                            }
                        }
                        para = null;
                        break;
                    case "sp":
                        if (shape != null) slide.append(shape);
                        shape = null;
                        title = false;
                        break;
                    case "tbl": target.append("</table></div>"); break;
                    case "tr": target.append("</tr>"); break;
                    case "tc": target.append("</td>"); break;
                }
            } else if (ev == XmlPullParser.TEXT && inT && para != null) {
                para.append(Util.esc(p.getText()));
            }
        }
    }
}
