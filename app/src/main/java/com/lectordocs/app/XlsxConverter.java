package com.lectordocs.app;

import org.xmlpull.v1.XmlPullParser;

import java.math.BigDecimal;
import java.math.MathContext;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.GregorianCalendar;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TimeZone;
import java.util.zip.ZipFile;

/** Convierte un .xlsx (Excel) a tablas HTML, una por hoja. */
final class XlsxConverter {
    static final int MAX_ROWS = 3000;
    static final int MAX_COLS = 200;

    static final String CSS =
            "body{max-width:none;padding:8px 8px 56px}" +
            ".tabs{position:sticky;top:0;z-index:2;background:#fff;padding:6px 0;margin-bottom:4px;white-space:nowrap;overflow-x:auto}" +
            ".tabs a{display:inline-block;padding:4px 12px;margin-right:6px;border-radius:14px;background:#e8f0fe;text-decoration:none;font-size:14px}" +
            "h2{font-size:18px;margin:16px 0 6px}" +
            "table.xl{font-size:14px}" +
            "table.xl td{white-space:nowrap;max-width:420px;overflow:hidden;text-overflow:ellipsis}" +
            "table.xl td.n{text-align:right}" +
            "table.xl th{background:#f1f3f4;color:#5f6368;font-weight:normal;text-align:center;font-size:12px}" +
            "html.dark .tabs{background:#121212}html.dark .tabs a{background:#263238}" +
            "html.dark table.xl th{background:#222;color:#aaa}";

    private final ZipFile zip;
    private final List<String> shared = new ArrayList<>();
    private final Set<Integer> dateStyles = new HashSet<>();

    XlsxConverter(ZipFile zip) {
        this.zip = zip;
    }

    String convert(String title) throws Exception {
        loadShared();
        loadStyles();
        Map<String, String> rels = Util.rels(zip, "xl/_rels/workbook.xml.rels");
        List<String[]> sheets = new ArrayList<>();
        XmlPullParser p = Util.parser(zip, "xl/workbook.xml");
        if (p != null) {
            for (int ev = p.getEventType(); ev != XmlPullParser.END_DOCUMENT; ev = p.next()) {
                if (ev == XmlPullParser.START_TAG && Util.local(p.getName()).equals("sheet")) {
                    String name = Util.attr(p, "name");
                    String rid = Util.attr(p, "r:id");
                    String target = rid != null ? rels.get(rid) : null;
                    if (target != null) sheets.add(new String[]{name != null ? name : "Hoja", Util.resolve("xl/", target)});
                }
            }
        }
        if (sheets.isEmpty()) sheets.add(new String[]{"Hoja1", "xl/worksheets/sheet1.xml"});

        StringBuilder out = new StringBuilder(64 * 1024);
        if (sheets.size() > 1) {
            out.append("<div class=\"tabs\">");
            for (int i = 0; i < sheets.size(); i++) {
                out.append("<a href=\"#s").append(i).append("\">").append(Util.esc(sheets.get(i)[0])).append("</a>");
            }
            out.append("</div>");
        }
        for (int i = 0; i < sheets.size(); i++) {
            out.append("<h2 id=\"s").append(i).append("\">").append(Util.esc(sheets.get(i)[0])).append("</h2>");
            renderSheet(sheets.get(i)[1], out);
        }
        return Util.page(title, CSS, out.toString(), null);
    }

    private void loadShared() throws Exception {
        XmlPullParser p = Util.parser(zip, "xl/sharedStrings.xml");
        if (p == null) return;
        StringBuilder sb = null;
        boolean inT = false;
        int phonetic = 0;
        for (int ev = p.getEventType(); ev != XmlPullParser.END_DOCUMENT; ev = p.next()) {
            if (ev == XmlPullParser.START_TAG) {
                String n = Util.local(p.getName());
                if (n.equals("si")) sb = new StringBuilder();
                else if (n.equals("rPh")) phonetic++;
                else if (n.equals("t")) inT = true;
            } else if (ev == XmlPullParser.END_TAG) {
                String n = Util.local(p.getName());
                if (n.equals("si")) {
                    shared.add(sb != null ? sb.toString() : "");
                    sb = null;
                } else if (n.equals("rPh")) phonetic--;
                else if (n.equals("t")) inT = false;
            } else if (ev == XmlPullParser.TEXT && inT && phonetic == 0 && sb != null) {
                sb.append(p.getText());
            }
        }
    }

    private static boolean isDateFormat(String code) {
        if (code == null) return false;
        String c = code.replaceAll("\"[^\"]*\"", "").replaceAll("\\[[^\\]]*\\]", "").toLowerCase(Locale.ROOT);
        return c.contains("d") || c.contains("y") || c.contains("h:") || c.contains("mmm") || c.contains("m/");
    }

    private static boolean builtinDate(int id) {
        return (id >= 14 && id <= 22) || (id >= 27 && id <= 36) || (id >= 45 && id <= 47) || (id >= 50 && id <= 58);
    }

    private void loadStyles() throws Exception {
        XmlPullParser p = Util.parser(zip, "xl/styles.xml");
        if (p == null) return;
        Set<Integer> customDate = new HashSet<>();
        boolean inXfs = false;
        int idx = 0;
        for (int ev = p.getEventType(); ev != XmlPullParser.END_DOCUMENT; ev = p.next()) {
            if (ev == XmlPullParser.START_TAG) {
                String n = Util.local(p.getName());
                if (n.equals("numFmt")) {
                    int id = Util.parseInt(Util.attr(p, "numFmtId"), -1);
                    if (isDateFormat(Util.attr(p, "formatCode"))) customDate.add(id);
                } else if (n.equals("cellXfs")) {
                    inXfs = true;
                    idx = 0;
                } else if (n.equals("xf") && inXfs) {
                    int id = Util.parseInt(Util.attr(p, "numFmtId"), 0);
                    if (builtinDate(id) || customDate.contains(id)) dateStyles.add(idx);
                    idx++;
                }
            } else if (ev == XmlPullParser.END_TAG && Util.local(p.getName()).equals("cellXfs")) {
                inXfs = false;
            }
        }
    }

    static int colIndex(String ref) {
        int c = 0;
        boolean any = false;
        for (int i = 0; i < ref.length(); i++) {
            char ch = ref.charAt(i);
            if (ch >= 'A' && ch <= 'Z') {
                c = c * 26 + (ch - 'A' + 1);
                any = true;
            } else if (ch >= 'a' && ch <= 'z') {
                c = c * 26 + (ch - 'a' + 1);
                any = true;
            } else break;
        }
        return any ? c - 1 : -1;
    }

    static String colName(int idx) {
        StringBuilder b = new StringBuilder();
        int n = idx + 1;
        while (n > 0) {
            n--;
            b.insert(0, (char) ('A' + n % 26));
            n /= 26;
        }
        return b.toString();
    }

    static String number(String v) {
        try {
            BigDecimal bd = new BigDecimal(v.trim()).round(new MathContext(12));
            String s = bd.stripTrailingZeros().toPlainString();
            return s.equals("-0") ? "0" : s;
        } catch (Exception e) {
            return v;
        }
    }

    static String date(String v) {
        try {
            double d = Double.parseDouble(v.trim());
            Calendar cal = new GregorianCalendar(TimeZone.getTimeZone("UTC"));
            cal.clear();
            cal.set(1899, Calendar.DECEMBER, 30, 0, 0, 0);
            long ms = cal.getTimeInMillis() + Math.round(d * 86400000d);
            boolean hasTime = Math.abs(d - Math.floor(d)) > 1e-9;
            String pattern = d < 1 ? "HH:mm" : (hasTime ? "dd/MM/yyyy HH:mm" : "dd/MM/yyyy");
            SimpleDateFormat f = new SimpleDateFormat(pattern, Locale.US);
            f.setTimeZone(TimeZone.getTimeZone("UTC"));
            return f.format(new Date(ms));
        } catch (Exception e) {
            return v;
        }
    }

    private String format(String type, String v, int style) {
        if (type == null) type = "n";
        switch (type) {
            case "s": {
                int i = Util.parseInt(v, -1);
                return (i >= 0 && i < shared.size()) ? shared.get(i) : "";
            }
            case "b": return "1".equals(v.trim()) ? "VERDADERO" : "FALSO";
            case "inlineStr": case "str": case "e": return v;
            default:
                if (v.isEmpty()) return "";
                return dateStyles.contains(style) ? date(v) : number(v);
        }
    }

    private void renderSheet(String path, StringBuilder out) throws Exception {
        XmlPullParser p = Util.parser(zip, path);
        if (p == null) {
            out.append("<p class=\"note\">(Hoja vacía)</p>");
            return;
        }
        List<List<String>> rows = new ArrayList<>();
        List<Integer> rowNums = new ArrayList<>();
        List<boolean[]> numeric = new ArrayList<>();
        List<String> cur = null;
        boolean[] curNum = null;
        int rowNum = 0, nextCol = 0, col = 0, style = 0, maxCol = -1;
        String type = null;
        StringBuilder val = new StringBuilder();
        boolean inCell = false, inV = false, inT = false, truncated = false;
        int phonetic = 0;

        for (int ev = p.getEventType(); ev != XmlPullParser.END_DOCUMENT; ev = p.next()) {
            if (ev == XmlPullParser.START_TAG) {
                String n = Util.local(p.getName());
                switch (n) {
                    case "row":
                        rowNum = Util.parseInt(Util.attr(p, "r"), rowNum + 1);
                        cur = new ArrayList<>();
                        curNum = new boolean[MAX_COLS];
                        nextCol = 0;
                        break;
                    case "c": {
                        String ref = Util.attr(p, "r");
                        col = ref != null ? colIndex(ref) : nextCol;
                        if (col < 0) col = nextCol;
                        type = Util.attr(p, "t");
                        style = Util.parseInt(Util.attr(p, "s"), 0);
                        val.setLength(0);
                        inCell = true;
                        break;
                    }
                    case "v": inV = true; break;
                    case "t": if (inCell) inT = true; break;
                    case "rPh": phonetic++; break;
                }
            } else if (ev == XmlPullParser.END_TAG) {
                String n = Util.local(p.getName());
                switch (n) {
                    case "v": inV = false; break;
                    case "t": inT = false; break;
                    case "rPh": phonetic--; break;
                    case "c":
                        inCell = false;
                        if (cur != null && col < MAX_COLS) {
                            String d = format(type, val.toString(), style);
                            while (cur.size() <= col) cur.add("");
                            cur.set(col, d);
                            if (!d.isEmpty()) {
                                if (col > maxCol) maxCol = col;
                                boolean isNum = type == null || "n".equals(type);
                                curNum[col] = isNum;
                            }
                        }
                        nextCol = col + 1;
                        break;
                    case "row":
                        if (cur != null) {
                            boolean any = false;
                            for (String s : cur) {
                                if (!s.isEmpty()) {
                                    any = true;
                                    break;
                                }
                            }
                            if (any) {
                                rows.add(cur);
                                rowNums.add(rowNum);
                                numeric.add(curNum);
                            }
                        }
                        cur = null;
                        break;
                }
                if (rows.size() >= MAX_ROWS) {
                    truncated = true;
                    break;
                }
            } else if (ev == XmlPullParser.TEXT && inCell && (inV || inT) && phonetic == 0) {
                val.append(p.getText());
            }
        }

        if (rows.isEmpty()) {
            out.append("<p class=\"note\">(Hoja vacía)</p>");
            return;
        }
        out.append("<div class=\"tw\"><table class=\"xl\"><tr><th></th>");
        for (int c = 0; c <= maxCol; c++) out.append("<th>").append(colName(c)).append("</th>");
        out.append("</tr>");
        for (int r = 0; r < rows.size(); r++) {
            List<String> row = rows.get(r);
            boolean[] nums = numeric.get(r);
            out.append("<tr><th>").append(rowNums.get(r)).append("</th>");
            for (int c = 0; c <= maxCol; c++) {
                String s = c < row.size() ? row.get(c) : "";
                out.append(nums[c] ? "<td class=\"n\">" : "<td>").append(Util.esc(s)).append("</td>");
            }
            out.append("</tr>");
        }
        out.append("</table></div>");
        if (truncated) {
            out.append("<p class=\"note\">Se muestran solo las primeras ").append(MAX_ROWS).append(" filas de esta hoja.</p>");
        }
    }
}
