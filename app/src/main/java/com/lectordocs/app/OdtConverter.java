package com.lectordocs.app;

import org.xmlpull.v1.XmlPullParser;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.zip.ZipFile;

/** Convierte un .odt (LibreOffice / OpenDocument) a HTML. */
final class OdtConverter {
    private OdtConverter() {}

    static String convert(ZipFile zip) throws Exception {
        XmlPullParser p = Util.parser(zip, "content.xml");
        if (p == null) throw new IllegalStateException("Documento OpenDocument sin contenido.");
        StringBuilder out = new StringBuilder(32 * 1024);
        Deque<String> closers = new ArrayDeque<>();
        boolean inBody = false;
        int skip = 0;
        for (int ev = p.getEventType(); ev != XmlPullParser.END_DOCUMENT; ev = p.next()) {
            if (skip > 0) {
                if (ev == XmlPullParser.START_TAG) skip++;
                else if (ev == XmlPullParser.END_TAG) skip--;
                continue;
            }
            if (ev == XmlPullParser.START_TAG) {
                String n = p.getName();
                if (!inBody) {
                    if ("office:text".equals(n)) inBody = true;
                    continue;
                }
                switch (n) {
                    case "text:h": {
                        int l = Math.max(1, Math.min(6, Util.parseInt(Util.attr(p, "text:outline-level"), 1)));
                        out.append("<h").append(l).append('>');
                        closers.push("</h" + l + ">");
                        break;
                    }
                    case "text:p": out.append("<div class=\"p\">"); closers.push("</div>"); break;
                    case "text:list": out.append("<ul>"); closers.push("</ul>"); break;
                    case "text:list-item": case "text:list-header": out.append("<li>"); closers.push("</li>"); break;
                    case "text:a": {
                        String href = Util.attr(p, "xlink:href");
                        if (href != null) {
                            out.append("<a href=\"").append(Util.esc(href)).append("\">");
                            closers.push("</a>");
                        } else closers.push("");
                        break;
                    }
                    case "text:s": {
                        int c = Math.min(200, Util.parseInt(Util.attr(p, "text:c"), 1));
                        for (int i = 0; i < c; i++) out.append("&nbsp;");
                        closers.push("");
                        break;
                    }
                    case "text:tab": out.append("&emsp;"); closers.push(""); break;
                    case "text:line-break": out.append("<br>"); closers.push(""); break;
                    case "table:table": out.append("<div class=\"tw\"><table>"); closers.push("</table></div>"); break;
                    case "table:table-row": out.append("<tr>"); closers.push("</tr>"); break;
                    case "table:table-cell": {
                        int span = Util.parseInt(Util.attr(p, "table:number-columns-spanned"), 1);
                        out.append(span > 1 ? "<td colspan=\"" + span + "\">" : "<td>");
                        closers.push("</td>");
                        break;
                    }
                    case "draw:image": {
                        String href = Util.attr(p, "xlink:href");
                        if (href != null && !href.contains(":")) {
                            out.append("<img alt=\"\" src=\"").append(Util.zipUrl(Util.resolve("", href))).append("\">");
                        }
                        skip = 1;
                        break;
                    }
                    case "table:covered-table-cell": case "office:annotation": case "text:note":
                    case "text:tracked-changes": case "svg:title": case "svg:desc": case "office:forms":
                    case "text:sequence-decls": case "table:table-columns": case "table:table-column":
                        skip = 1;
                        break;
                    default:
                        closers.push("");
                }
            } else if (ev == XmlPullParser.END_TAG) {
                if (!inBody) continue;
                if ("office:text".equals(p.getName())) {
                    inBody = false;
                    continue;
                }
                if (!closers.isEmpty()) out.append(closers.pop());
            } else if (ev == XmlPullParser.TEXT && inBody) {
                out.append(Util.esc(p.getText()));
            }
        }
        return out.toString();
    }
}
