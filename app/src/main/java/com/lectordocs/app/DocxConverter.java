package com.lectordocs.app;

import org.xmlpull.v1.XmlPullParser;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipFile;

/** Convierte un .docx (Word) a HTML: párrafos, títulos, formato, listas, tablas, imágenes y enlaces. */
final class DocxConverter {
    private static final Pattern HEADING = Pattern.compile("(?i)(heading|t[ií]tulo|titre|berschrift|titolo)\\s*(\\d)");

    private final ZipFile zip;
    private Map<String, String> rels = new HashMap<>();
    private final Map<String, String> styleNames = new HashMap<>();
    private final Map<String, String> styleNum = new HashMap<>();
    private final Map<String, Integer> styleIlvl = new HashMap<>();
    private final Map<String, String> styleBase = new HashMap<>();
    private final Map<String, String> numToAbs = new HashMap<>();
    private final Map<String, Lvl[]> absLevels = new HashMap<>();
    private final Map<String, int[]> counters = new HashMap<>();

    private final StringBuilder out = new StringBuilder(64 * 1024);
    private final Deque<Para> paras = new ArrayDeque<>();

    private static final class Lvl {
        String fmt = "decimal";
        String text = null;
        int start = 1;
    }

    private static final class Run {
        boolean b, i, u, s;
        String va, color, hl;
        int halfPts;

        String wrap(String t) {
            if (b) t = "<b>" + t + "</b>";
            if (i) t = "<i>" + t + "</i>";
            if (u) t = "<u>" + t + "</u>";
            if (s) t = "<s>" + t + "</s>";
            if ("superscript".equals(va)) t = "<sup>" + t + "</sup>";
            else if ("subscript".equals(va)) t = "<sub>" + t + "</sub>";
            StringBuilder st = new StringBuilder();
            if (color != null && color.matches("[0-9A-Fa-f]{6}") && !color.equalsIgnoreCase("000000")) {
                st.append("color:#").append(color).append(';');
            }
            if (hl != null && hl.matches("[A-Za-z]+") && !hl.equals("none")) {
                st.append("background:").append(hl.toLowerCase(Locale.ROOT)).append(';');
            }
            if (halfPts >= 28) {
                st.append("font-size:").append(String.format(Locale.US, "%.2f", halfPts / 24f)).append("em;");
            }
            if (st.length() > 0) t = "<span style=\"" + st + "\">" + t + "</span>";
            return t;
        }
    }

    private final class Para {
        final StringBuilder buf = new StringBuilder();
        String style, align, numId;
        int ilvl = 0;
        int indentTwips = 0;

        String render() {
            int h = headingLevel(style);
            String tag = h > 0 ? "h" + h : "div";
            StringBuilder st = new StringBuilder();
            if (align != null) {
                switch (align) {
                    case "center": st.append("text-align:center;"); break;
                    case "right": case "end": st.append("text-align:right;"); break;
                    case "both": case "distribute": st.append("text-align:justify;"); break;
                }
            }
            String prefix = null;
            if (numId == null && style != null) {
                String st2 = style;
                for (int k = 0; k < 6 && st2 != null; k++) {
                    if (styleNum.containsKey(st2)) {
                        numId = styleNum.get(st2);
                        Integer il = styleIlvl.get(st2);
                        if (il != null) ilvl = il;
                        break;
                    }
                    st2 = styleBase.get(st2);
                }
            }
            if (numId != null && !"0".equals(numId)) {
                prefix = listLabel(numId, ilvl);
                st.append("margin-left:").append(String.format(Locale.US, "%.1f", 1.4 * (ilvl + 1))).append("em;");
            } else if (indentTwips > 200) {
                st.append("margin-left:").append(String.format(Locale.US, "%.1f", Math.min(indentTwips / 240f, 12f))).append("em;");
            }
            String content = buf.length() == 0 ? "<br>" : buf.toString();
            if (prefix != null && !prefix.isEmpty()) {
                content = "<span class=\"lb\">" + Util.esc(prefix) + "</span> " + content;
            }
            StringBuilder b = new StringBuilder(content.length() + 64);
            b.append('<').append(tag);
            if (h == 0) b.append(" class=\"p\"");
            if (st.length() > 0) b.append(" style=\"").append(st).append('"');
            b.append('>').append(content).append("</").append(tag).append('>');
            return b.toString();
        }
    }

    DocxConverter(ZipFile zip) {
        this.zip = zip;
    }

    private StringBuilder sink() {
        return paras.isEmpty() ? out : paras.peek().buf;
    }

    private int headingLevel(String styleId) {
        if (styleId == null) return 0;
        String name = styleNames.get(styleId);
        String[] candidates = name != null ? new String[]{name, styleId} : new String[]{styleId};
        for (String c : candidates) {
            String lc = c.toLowerCase(Locale.ROOT);
            if (lc.equals("title") || lc.equals("título") || lc.equals("titulo")) return 1;
            if (lc.equals("subtitle") || lc.equals("subtítulo")) return 2;
            Matcher m = HEADING.matcher(c);
            if (m.find()) {
                int n = Util.parseInt(m.group(2), 0);
                if (n > 0) return Math.min(n, 6);
            }
        }
        return 0;
    }

    private String listLabel(String numId, int ilvl) {
        if (ilvl < 0) ilvl = 0;
        if (ilvl > 8) ilvl = 8;
        String abs = numToAbs.get(numId);
        Lvl[] lv = abs != null ? absLevels.get(abs) : null;
        int[] c = counters.get(numId);
        if (c == null) {
            c = new int[9];
            for (int k = 0; k < 9; k++) c[k] = (lv != null && lv[k] != null) ? lv[k].start - 1 : 0;
            counters.put(numId, c);
        }
        c[ilvl]++;
        for (int k = ilvl + 1; k < 9; k++) c[k] = (lv != null && lv[k] != null) ? lv[k].start - 1 : 0;
        Lvl L = lv != null ? lv[ilvl] : null;
        if (L == null) return "•";
        if ("bullet".equals(L.fmt)) return new String[]{"•", "◦", "▪"}[ilvl % 3];
        if ("none".equals(L.fmt)) return "";
        String t = L.text != null ? L.text : "%" + (ilvl + 1) + ".";
        for (int k = 0; k < 9; k++) {
            String key = "%" + (k + 1);
            if (t.contains(key)) {
                String f = (lv[k] != null) ? lv[k].fmt : "decimal";
                t = t.replace(key, formatNum(c[k], f));
            }
        }
        return t;
    }

    static String formatNum(int n, String fmt) {
        if (fmt == null) fmt = "decimal";
        switch (fmt) {
            case "lowerLetter": return letters(n).toLowerCase(Locale.ROOT);
            case "upperLetter": return letters(n);
            case "lowerRoman": return roman(n).toLowerCase(Locale.ROOT);
            case "upperRoman": return roman(n);
            case "decimalZero": return n < 10 ? "0" + n : String.valueOf(n);
            default: return String.valueOf(n);
        }
    }

    private static String letters(int n) {
        if (n <= 0) return String.valueOf(n);
        StringBuilder b = new StringBuilder();
        while (n > 0) {
            n--;
            b.insert(0, (char) ('A' + n % 26));
            n /= 26;
        }
        return b.toString();
    }

    private static String roman(int n) {
        if (n <= 0 || n >= 4000) return String.valueOf(n);
        int[] v = {1000, 900, 500, 400, 100, 90, 50, 40, 10, 9, 5, 4, 1};
        String[] s = {"M", "CM", "D", "CD", "C", "XC", "L", "XL", "X", "IX", "V", "IV", "I"};
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < v.length; i++) {
            while (n >= v[i]) {
                b.append(s[i]);
                n -= v[i];
            }
        }
        return b.toString();
    }

    private static boolean on(XmlPullParser p) {
        String v = Util.attr(p, "w:val");
        return v == null || !(v.equals("0") || v.equalsIgnoreCase("false") || v.equals("none"));
    }

    private void loadStyles() throws Exception {
        XmlPullParser p = Util.parser(zip, "word/styles.xml");
        if (p == null) return;
        String cur = null;
        for (int ev = p.getEventType(); ev != XmlPullParser.END_DOCUMENT; ev = p.next()) {
            if (ev == XmlPullParser.START_TAG) {
                String n = Util.local(p.getName());
                String v = Util.attr(p, "w:val");
                if (n.equals("style")) cur = Util.attr(p, "w:styleId");
                else if (cur != null && v != null) {
                    switch (n) {
                        case "name": styleNames.put(cur, v); break;
                        case "basedOn": styleBase.put(cur, v); break;
                        case "numId": styleNum.put(cur, v); break;
                        case "ilvl": styleIlvl.put(cur, Util.parseInt(v, 0)); break;
                    }
                }
            } else if (ev == XmlPullParser.END_TAG && Util.local(p.getName()).equals("style")) {
                cur = null;
            }
        }
    }

    private void loadNumbering() throws Exception {
        XmlPullParser p = Util.parser(zip, "word/numbering.xml");
        if (p == null) return;
        String curAbs = null, curNum = null;
        Lvl cur = null;
        for (int ev = p.getEventType(); ev != XmlPullParser.END_DOCUMENT; ev = p.next()) {
            if (ev == XmlPullParser.START_TAG) {
                String n = Util.local(p.getName());
                switch (n) {
                    case "abstractNum":
                        curAbs = Util.attr(p, "w:abstractNumId");
                        if (curAbs != null) absLevels.put(curAbs, new Lvl[9]);
                        break;
                    case "lvl":
                        if (curAbs != null) {
                            int il = Util.parseInt(Util.attr(p, "w:ilvl"), -1);
                            if (il >= 0 && il < 9) {
                                cur = new Lvl();
                                absLevels.get(curAbs)[il] = cur;
                            }
                        }
                        break;
                    case "start":
                        if (cur != null) cur.start = Util.parseInt(Util.attr(p, "w:val"), 1);
                        break;
                    case "numFmt":
                        if (cur != null) {
                            String v = Util.attr(p, "w:val");
                            if (v != null) cur.fmt = v;
                        }
                        break;
                    case "lvlText":
                        if (cur != null) cur.text = Util.attr(p, "w:val");
                        break;
                    case "num":
                        curNum = Util.attr(p, "w:numId");
                        break;
                    case "abstractNumId":
                        if (curNum != null) {
                            String v = Util.attr(p, "w:val");
                            if (v != null) numToAbs.put(curNum, v);
                        }
                        break;
                }
            } else if (ev == XmlPullParser.END_TAG) {
                String n = Util.local(p.getName());
                if (n.equals("lvl")) cur = null;
                else if (n.equals("abstractNum")) curAbs = null;
                else if (n.equals("num")) curNum = null;
            }
        }
    }

    private void appendImage(String relId, long cx) {
        String target = relId != null ? rels.get(relId) : null;
        if (target == null || target.contains("://")) return;
        String path = Util.resolve("word/", target);
        String lower = path.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".emf") || lower.endsWith(".wmf")) return;
        StringBuilder s = sink();
        s.append("<img alt=\"\" src=\"").append(Util.zipUrl(path)).append('"');
        if (cx > 0) s.append(" style=\"width:").append(cx / 9525).append("px\"");
        s.append('>');
    }

    String convert() throws Exception {
        rels = Util.rels(zip, "word/_rels/document.xml.rels");
        loadStyles();
        loadNumbering();
        XmlPullParser p = Util.parser(zip, "word/document.xml");
        if (p == null) throw new IllegalStateException("Documento de Word sin contenido.");

        Deque<Boolean> links = new ArrayDeque<>();
        Deque<Object[]> cells = new ArrayDeque<>();
        boolean inPPr = false, inRPr = false, inT = false;
        Run run = new Run();
        int skip = 0;
        long extCx = 0;

        for (int ev = p.getEventType(); ev != XmlPullParser.END_DOCUMENT; ev = p.next()) {
            if (skip > 0) {
                if (ev == XmlPullParser.START_TAG) skip++;
                else if (ev == XmlPullParser.END_TAG) skip--;
                continue;
            }
            if (ev == XmlPullParser.START_TAG) {
                String n = Util.local(p.getName());
                Para para = paras.peek();
                switch (n) {
                    case "Fallback": case "sectPr": case "footnoteReference": case "endnoteReference":
                    case "commentReference": case "instrText": case "delText":
                        skip = 1;
                        break;
                    case "p":
                        paras.push(new Para());
                        inPPr = false;
                        break;
                    case "pPr": inPPr = true; break;
                    case "pStyle": if (inPPr && para != null) para.style = Util.attr(p, "w:val"); break;
                    case "jc": if (inPPr && !inRPr && para != null) para.align = Util.attr(p, "w:val"); break;
                    case "ilvl": if (inPPr && para != null) para.ilvl = Util.parseInt(Util.attr(p, "w:val"), 0); break;
                    case "numId": if (inPPr && para != null) para.numId = Util.attr(p, "w:val"); break;
                    case "ind":
                        if (inPPr && !inRPr && para != null) {
                            String l = Util.attr(p, "w:left");
                            if (l == null) l = Util.attr(p, "w:start");
                            para.indentTwips = Util.parseInt(l, 0);
                        }
                        break;
                    case "r": run = new Run(); break;
                    case "rPr": inRPr = true; break;
                    case "b": if (inRPr && !inPPr) run.b = on(p); break;
                    case "i": if (inRPr && !inPPr) run.i = on(p); break;
                    case "u": if (inRPr && !inPPr) run.u = on(p); break;
                    case "strike": case "dstrike": if (inRPr && !inPPr) run.s = on(p); break;
                    case "vertAlign": if (inRPr && !inPPr) run.va = Util.attr(p, "w:val"); break;
                    case "color": if (inRPr && !inPPr) run.color = Util.attr(p, "w:val"); break;
                    case "highlight": if (inRPr && !inPPr) run.hl = Util.attr(p, "w:val"); break;
                    case "sz": if (inRPr && !inPPr) run.halfPts = Util.parseInt(Util.attr(p, "w:val"), 0); break;
                    case "t": inT = true; break;
                    case "tab": if (!inPPr) sink().append("&emsp;"); break;
                    case "br": case "cr": if (!inPPr) sink().append("<br>"); break;
                    case "noBreakHyphen": sink().append('-'); break;
                    case "hyperlink": {
                        String id = Util.attr(p, "r:id");
                        String target = id != null ? rels.get(id) : null;
                        if (target != null) {
                            sink().append("<a href=\"").append(Util.esc(target)).append("\">");
                            links.push(true);
                        } else {
                            links.push(false);
                        }
                        break;
                    }
                    case "drawing": extCx = 0; break;
                    case "extent": {
                        String cx = Util.attr(p, "cx");
                        try {
                            extCx = cx != null ? Long.parseLong(cx) : 0;
                        } catch (NumberFormatException e) {
                            extCx = 0;
                        }
                        break;
                    }
                    case "blip": appendImage(Util.attr(p, "r:embed"), extCx); break;
                    case "imagedata": appendImage(Util.attr(p, "r:id"), 0); break;
                    case "tbl": sink().append("<div class=\"tw\"><table>"); break;
                    case "tr": sink().append("<tr>"); break;
                    case "tc": {
                        StringBuilder s = sink();
                        s.append("<td");
                        cells.push(new Object[]{s, s.length()});
                        s.append('>');
                        break;
                    }
                    case "gridSpan": {
                        int span = Util.parseInt(Util.attr(p, "w:val"), 1);
                        if (span > 1 && !cells.isEmpty()) {
                            Object[] c = cells.peek();
                            ((StringBuilder) c[0]).insert((Integer) c[1], " colspan=\"" + span + "\"");
                        }
                        break;
                    }
                }
            } else if (ev == XmlPullParser.END_TAG) {
                String n = Util.local(p.getName());
                switch (n) {
                    case "p":
                        if (!paras.isEmpty()) {
                            Para done = paras.pop();
                            sink().append(done.render());
                        }
                        inPPr = false;
                        break;
                    case "pPr": inPPr = false; break;
                    case "rPr": inRPr = false; break;
                    case "t": inT = false; break;
                    case "hyperlink":
                        if (!links.isEmpty() && links.pop()) sink().append("</a>");
                        break;
                    case "tbl": sink().append("</table></div>"); break;
                    case "tr": sink().append("</tr>"); break;
                    case "tc":
                        if (!cells.isEmpty()) cells.pop();
                        sink().append("</td>");
                        break;
                }
            } else if (ev == XmlPullParser.TEXT && inT) {
                String t = p.getText();
                if (t != null && !t.isEmpty()) sink().append(run.wrap(Util.esc(t)));
            }
        }
        while (!paras.isEmpty()) {
            Para done = paras.pop();
            sink().append(done.render());
        }
        return out.toString();
    }
}
