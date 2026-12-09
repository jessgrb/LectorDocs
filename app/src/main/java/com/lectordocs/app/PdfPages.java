package com.lectordocs.app;

import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.pdf.PdfRenderer;
import android.os.ParcelFileDescriptor;
import android.util.LruCache;

import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.File;
import java.io.IOException;
import java.util.Locale;

/** Renderiza páginas de PDF bajo demanda con el motor nativo de Android (PdfRenderer). */
final class PdfPages implements Closeable {
    private final ParcelFileDescriptor pfd;
    private PdfRenderer renderer;
    final int count;
    private final float[] ratio;
    private final int width;
    private final LruCache<Integer, byte[]> cache = new LruCache<Integer, byte[]>(40 * 1024 * 1024) {
        @Override
        protected int sizeOf(Integer key, byte[] value) {
            return value.length;
        }
    };

    PdfPages(File f, int width) throws IOException {
        this.width = width;
        pfd = ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY);
        try {
            renderer = new PdfRenderer(pfd);
        } catch (SecurityException e) {
            closeQuietly();
            throw new IOException("El PDF está protegido con contraseña y no se puede abrir.");
        } catch (IOException | RuntimeException e) {
            closeQuietly();
            throw new IOException("El PDF está dañado o no es un PDF válido.");
        }
        count = renderer.getPageCount();
        ratio = new float[count];
        for (int i = 0; i < count; i++) {
            PdfRenderer.Page pg = renderer.openPage(i);
            ratio[i] = pg.getHeight() / (float) Math.max(1, pg.getWidth());
            pg.close();
        }
    }

    synchronized byte[] render(int i) {
        if (renderer == null || i < 0 || i >= count) return null;
        byte[] c = cache.get(i);
        if (c != null) return c;
        PdfRenderer.Page pg = null;
        Bitmap bmp = null;
        try {
            pg = renderer.openPage(i);
            int w = width;
            int h = Math.max(1, Math.round(w * ratio[i]));
            long px = (long) w * h;
            long max = 2600L * 2600L;
            if (px > max) {
                double s = Math.sqrt(max / (double) px);
                w = Math.max(1, (int) (w * s));
                h = Math.max(1, (int) (h * s));
            }
            bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            bmp.eraseColor(Color.WHITE);
            pg.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            bmp.compress(Bitmap.CompressFormat.JPEG, 92, bo);
            c = bo.toByteArray();
            cache.put(i, c);
            return c;
        } catch (Exception | OutOfMemoryError e) {
            cache.evictAll();
            return null;
        } finally {
            if (bmp != null) bmp.recycle();
            if (pg != null) {
                try {
                    pg.close();
                } catch (Exception ignored) {
                }
            }
        }
    }

    String html(String title) {
        StringBuilder b = new StringBuilder(count * 90);
        for (int i = 0; i < count; i++) {
            b.append("<div class=\"pg\" style=\"padding-top:")
                    .append(String.format(Locale.US, "%.4f", ratio[i] * 100f))
                    .append("%\"><img alt=\"\" data-src=\"pdf/").append(i).append(".jpg\"></div>");
        }
        b.append("<div id=\"ind\"></div>");
        String css = "body{max-width:none;padding:6px 0 40px;background:#525659}" +
                ".pg{position:relative;margin:0 6px 8px;background:#fff;box-shadow:0 1px 3px rgba(0,0,0,.45)}" +
                ".pg img{position:absolute;top:0;left:0;width:100%;height:100%}" +
                "#ind{position:fixed;bottom:14px;left:50%;transform:translateX(-50%);background:rgba(0,0,0,.7);" +
                "color:#fff;font:14px sans-serif;padding:5px 14px;border-radius:16px;opacity:0;transition:opacity .3s;pointer-events:none}" +
                "html.dark body{background:#1b1b1b}" +
                "html.dark .pg{background:#000}" +
                "html.dark .pg img{filter:invert(1) hue-rotate(180deg)}";
        String js = "(function(){" +
                "var pages=document.querySelectorAll('.pg'),total=pages.length,ind=document.getElementById('ind'),t=null;" +
                "function load(pg){var im=pg.firstChild;if(!im.getAttribute('src'))im.setAttribute('src',im.getAttribute('data-src'));}" +
                "function unload(pg){var im=pg.firstChild;if(im.getAttribute('src'))im.removeAttribute('src');}" +
                "if('IntersectionObserver' in window){var io=new IntersectionObserver(function(es){" +
                "for(var i=0;i<es.length;i++){if(es[i].isIntersecting)load(es[i].target);else unload(es[i].target);}}," +
                "{rootMargin:'2500px 0px'});for(var i=0;i<total;i++)io.observe(pages[i]);}" +
                "else{for(var j=0;j<total;j++)load(pages[j]);}" +
                "function cur(){if(!total)return 0;var y=window.scrollY+window.innerHeight/3,lo=0,hi=total-1;" +
                "while(lo<hi){var m=(lo+hi+1)>>1;if(pages[m].offsetTop<=y)lo=m;else hi=m-1;}return lo+1;}" +
                "function show(){ind.textContent=cur()+' / '+total;ind.style.opacity=1;clearTimeout(t);" +
                "t=setTimeout(function(){ind.style.opacity=0;},1300);}" +
                "window.addEventListener('scroll',show,{passive:true});" +
                "window.goPage=function(n){n=Math.max(1,Math.min(total,n|0));pages[n-1].scrollIntoView();show();};" +
                "window.curPage=cur;show();" +
                "})();";
        return Util.page(title, css, b.toString(), js);
    }

    private void closeQuietly() {
        try {
            pfd.close();
        } catch (IOException ignored) {
        }
    }

    @Override
    public synchronized void close() {
        if (renderer != null) {
            try {
                renderer.close();
            } catch (Exception ignored) {
            }
            renderer = null;
        }
        closeQuietly();
        cache.evictAll();
    }
}
