package com.lectordocs.app;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.zip.ZipFile;

/** Detecta el tipo de archivo y lo convierte en un {@link Doc}. */
final class DocLoader {
    private DocLoader() {}

    static final String SUPPORTED = "PDF, Word (.docx), Excel (.xlsx), PowerPoint (.pptx), OpenDocument (.odt), "
            + "EPUB, RTF, TXT, Markdown, CSV, JSON, HTML e imágenes.";

    static Doc load(File f, String name, String mime, int renderWidth) throws Exception {
        String ext = Util.ext(name);
        if (mime == null) mime = "";
        byte[] head = head(f);

        // PDF
        if (startsWith(head, "%PDF") || ext.equals("pdf") || mime.equals("application/pdf")) {
            PdfPages pages = new PdfPages(f, renderWidth);
            Doc d = new Doc("pdf", pages.html(name));
            d.pdf = pages;
            return d;
        }

        // Formatos basados en ZIP
        if (head.length >= 4 && head[0] == 'P' && head[1] == 'K' && head[2] == 3 && head[3] == 4) {
            ZipFile z = new ZipFile(f);
            try {
                Doc d;
                if (z.getEntry("word/document.xml") != null) {
                    d = new Doc("docx", Util.page(name, null, new DocxConverter(z).convert(), null));
                } else if (z.getEntry("xl/workbook.xml") != null) {
                    d = new Doc("xlsx", new XlsxConverter(z).convert(name));
                } else if (z.getEntry("ppt/presentation.xml") != null) {
                    d = new Doc("pptx", new PptxConverter(z).convert(name));
                } else if (z.getEntry("META-INF/container.xml") != null && z.getEntry("content.xml") == null) {
                    d = new Doc("epub", EpubConverter.convert(z, name));
                } else if (z.getEntry("content.xml") != null) {
                    String mt = Util.readEntryString(z, "mimetype");
                    if (mt != null && !mt.contains("opendocument.text")) {
                        throw new IOException("Este archivo OpenDocument (" + mt.trim() + ") no es compatible. Solo se leen documentos de texto (.odt).");
                    }
                    d = new Doc("odt", Util.page(name, null, OdtConverter.convert(z), null));
                } else {
                    throw new IOException("Es un archivo comprimido (ZIP) que no es un documento compatible.");
                }
                d.zip = z;
                return d;
            } catch (Exception e) {
                z.close();
                throw e;
            }
        }

        // Formatos antiguos de Office (binarios)
        if (head.length >= 4 && (head[0] & 0xFF) == 0xD0 && (head[1] & 0xFF) == 0xCF && (head[2] & 0xFF) == 0x11 && (head[3] & 0xFF) == 0xE0) {
            String what = ext.equals("xls") ? "Excel 97-2003 (.xls)" : ext.equals("ppt") ? "PowerPoint 97-2003 (.ppt)" : "Word 97-2003 (.doc)";
            String to = ext.equals("xls") ? ".xlsx" : ext.equals("ppt") ? ".pptx" : ".docx";
            throw new IOException("El formato " + what + " es antiguo y no es compatible. Ábrelo en Office o Google Docs y guárdalo como " + to + ".");
        }

        // Imágenes
        if (Util.isImageExt(ext) || mime.startsWith("image/")) {
            Doc d = new Doc("imagen", Util.page(name,
                    "body{max-width:none;padding:0;background:#111}.iv{min-height:100vh;display:flex;align-items:center;justify-content:center}",
                    "<div class=\"iv\"><img alt=\"\" src=\"file\"></div>", null));
            d.rawFile = f;
            d.rawMime = mime.startsWith("image/") ? mime : Util.mimeFor(name);
            return d;
        }

        // Texto
        if (TextConverter.looksText(f)) {
            byte[] data = Util.readAll(new FileInputStream(f));
            return new Doc("texto", TextConverter.convert(data, ext, mime, name));
        }

        throw new IOException("Formato no compatible. Esta app lee: " + SUPPORTED);
    }

    static Doc error(String name, String message) {
        return new Doc("error", Util.errorPage(name, message));
    }

    private static byte[] head(File f) throws IOException {
        byte[] b = new byte[8];
        int n;
        try (InputStream in = new FileInputStream(f)) {
            n = in.read(b);
        }
        if (n <= 0) return new byte[0];
        if (n < 8) {
            byte[] r = new byte[n];
            System.arraycopy(b, 0, r, 0, n);
            return r;
        }
        return b;
    }

    private static boolean startsWith(byte[] b, String s) {
        if (b.length < s.length()) return false;
        for (int i = 0; i < s.length(); i++) if (b[i] != s.charAt(i)) return false;
        return true;
    }
}
