package com.lectordocs.app;

import android.app.ActionBar;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Parcelable;
import android.provider.OpenableColumns;
import android.text.InputType;
import android.text.format.Formatter;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ProgressBar;
import android.widget.SearchView;
import android.widget.Toast;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Collections;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class ViewerActivity extends Activity {
    static final String EXTRA_NAME = "com.lectordocs.app.NAME";
    /** Dominio reservado que nunca sale a internet: todo se sirve desde la propia app. */
    static final String HOST = "appassets.androidplatform.net";
    static final String BASE = "https://" + HOST + "/";

    private static final int M_SEARCH = 1, M_DARK = 2, M_BIGGER = 3, M_SMALLER = 4, M_GOTO = 5,
            M_SHARE = 6, M_OPENWITH = 7, M_INFO = 8;

    private WebView web;
    private ProgressBar progress;
    private volatile Doc doc;
    private volatile boolean dark;
    private Uri uri;
    private String name = "Documento";
    private String mime;
    private File cached;
    private SharedPreferences prefs;
    private boolean restored;
    private final ExecutorService exec = Executors.newSingleThreadExecutor();
    private final Handler ui = new Handler(Looper.getMainLooper());

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences("lector", MODE_PRIVATE);
        boolean systemNight = (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        dark = prefs.contains("dark") ? prefs.getBoolean("dark", false) : systemNight;

        FrameLayout root = new FrameLayout(this);
        web = new WebView(this);
        root.addView(web, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        progress = new ProgressBar(this);
        root.addView(progress, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
        setContentView(root);

        ActionBar ab = getActionBar();
        if (ab != null) ab.setDisplayHomeAsUpEnabled(true);

        setupWebView();

        uri = extractUri(getIntent());
        if (uri == null) {
            show(DocLoader.error(name, "No se recibió ningún archivo."));
            return;
        }
        String extraName = getIntent().getStringExtra(EXTRA_NAME);
        String qn = queryName(uri);
        name = qn != null ? qn : (extraName != null ? extraName : fallbackName(uri));
        setTitle(name);
        try {
            mime = getContentResolver().getType(uri);
        } catch (Exception ignored) {
        }
        try {
            getContentResolver().takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
        } catch (Exception ignored) {
        }
        final int renderWidth = renderWidth();
        exec.execute(() -> load(renderWidth));
    }

    private void setupWebView() {
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setSupportZoom(true);
        s.setBuiltInZoomControls(true);
        s.setDisplayZoomControls(false);
        s.setUseWideViewPort(true);
        s.setLoadWithOverviewMode(false);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        s.setTextZoom(prefs.getInt("textZoom", 100));
        web.setBackgroundColor(dark ? 0xFF121212 : 0xFFFFFFFF);
        web.setWebViewClient(new WebViewClient() {
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                return intercept(request.getUrl());
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                Uri u = request.getUrl();
                if (HOST.equals(u.getHost())) return false;
                openExternal(u);
                return true;
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                restorePosition();
            }
        });
        web.setFindListener((active, count, done) -> {
            if (!done) return;
            ActionBar ab = getActionBar();
            if (ab != null) ab.setSubtitle(count == 0 ? "Sin resultados" : (active + 1) + " de " + count);
        });
    }

    private WebResourceResponse intercept(Uri u) {
        if (!HOST.equals(u.getHost())) return empty(403);
        Doc d = doc;
        String path = u.getPath();
        if (d == null || path == null) return empty(404);
        if (path.startsWith("/")) path = path.substring(1);
        try {
            WebResourceResponse r = d.serve(path, dark);
            return r != null ? r : empty(404);
        } catch (Exception e) {
            return empty(404);
        }
    }

    private static WebResourceResponse empty(int code) {
        return new WebResourceResponse("text/plain", "utf-8", code, code == 403 ? "Forbidden" : "Not Found",
                Collections.<String, String>emptyMap(), new ByteArrayInputStream(new byte[0]));
    }

    private int renderWidth() {
        DisplayMetrics dm = getResources().getDisplayMetrics();
        int w = Math.min(dm.widthPixels, dm.heightPixels);
        return Math.max(1000, Math.min(2200, Math.round(w * 1.75f)));
    }

    private void load(int renderWidth) {
        Doc d;
        try {
            cached = copyToCache(uri);
            d = DocLoader.load(cached, name, mime, renderWidth);
        } catch (SecurityException e) {
            d = DocLoader.error(name, "Ya no hay permiso para leer este archivo. Vuelve a abrirlo con «Abrir documento».");
        } catch (FileNotFoundException e) {
            d = DocLoader.error(name, "El archivo ya no existe o no se puede leer. Vuelve a abrirlo con «Abrir documento».");
        } catch (OutOfMemoryError e) {
            d = DocLoader.error(name, "El archivo es demasiado grande para la memoria del teléfono.");
        } catch (Throwable e) {
            String msg = e.getMessage();
            d = DocLoader.error(name, msg != null && !msg.isEmpty() ? msg : "Error al leer el archivo (" + e.getClass().getSimpleName() + ").");
        }
        final Doc result = d;
        ui.post(() -> {
            if (isFinishing() || isDestroyed()) {
                result.close();
                return;
            }
            show(result);
        });
    }

    private void show(Doc d) {
        doc = d;
        progress.setVisibility(View.GONE);
        applyBackground();
        web.loadUrl(BASE + "index.html");
        invalidateOptionsMenu();
        if (!d.isError() && uri != null) Recents.add(this, uri.toString(), name, d.kind);
    }

    private void applyBackground() {
        Doc d = doc;
        boolean pdf = d != null && d.isPdf();
        web.setBackgroundColor(dark ? (pdf ? 0xFF1B1B1B : 0xFF121212) : (pdf ? 0xFF525659 : 0xFFFFFFFF));
    }

    private File copyToCache(Uri u) throws Exception {
        File dir = new File(getCacheDir(), "docs");
        //noinspection ResultOfMethodCallIgnored
        dir.mkdirs();
        String ext = Util.ext(name);
        File out = new File(dir, Integer.toHexString(u.toString().hashCode()) + (ext.isEmpty() ? "" : "." + ext));
        try (InputStream in = getContentResolver().openInputStream(u)) {
            if (in == null) throw new FileNotFoundException();
            try (OutputStream os = new FileOutputStream(out)) {
                byte[] buf = new byte[65536];
                int n;
                while ((n = in.read(buf)) > 0) os.write(buf, 0, n);
            }
        }
        return out;
    }

    @SuppressWarnings("deprecation")
    private static Uri extractUri(Intent i) {
        if (i == null) return null;
        if (i.getData() != null) return i.getData();
        if (Intent.ACTION_SEND.equals(i.getAction())) {
            Parcelable p = i.getParcelableExtra(Intent.EXTRA_STREAM);
            if (p instanceof Uri) return (Uri) p;
        }
        return null;
    }

    private String queryName(Uri u) {
        if ("content".equals(u.getScheme())) {
            try (Cursor c = getContentResolver().query(u, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
                if (c != null && c.moveToFirst()) {
                    String n = c.getString(0);
                    if (n != null && !n.isEmpty()) return n;
                }
            } catch (Exception ignored) {
            }
        }
        return null;
    }

    private static String fallbackName(Uri u) {
        String s = u.getLastPathSegment();
        if (s == null || s.isEmpty()) return "Documento";
        int i = s.lastIndexOf('/');
        return i >= 0 ? s.substring(i + 1) : s;
    }

    private String posKey() {
        return "pos:" + (uri != null ? uri.toString() : "");
    }

    private void savePosition() {
        Doc d = doc;
        if (d == null || d.isError() || uri == null) return;
        final String key = posKey();
        web.evaluateJavascript("(function(){var h=document.documentElement.scrollHeight;return h>0?window.scrollY/h:0;})()", v -> {
            try {
                prefs.edit().putFloat(key, Float.parseFloat(v)).apply();
            } catch (Exception ignored) {
            }
        });
    }

    private void restorePosition() {
        if (restored) return;
        Doc d = doc;
        if (d == null || d.isError()) return;
        restored = true;
        float f = prefs.getFloat(posKey(), 0f);
        if (f > 0.001f && f < 1f) {
            web.evaluateJavascript("window.scrollTo(0," + f + "*document.documentElement.scrollHeight);", null);
        }
    }

    private void openExternal(Uri u) {
        new AlertDialog.Builder(this)
                .setTitle("Abrir enlace externo")
                .setMessage(u.toString())
                .setPositiveButton("Abrir", (dlg, w) -> {
                    try {
                        startActivity(new Intent(Intent.ACTION_VIEW, u));
                    } catch (ActivityNotFoundException e) {
                        Toast.makeText(this, "No hay ninguna app para abrir este enlace.", Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton("Cancelar", null)
                .show();
    }

    // ---------- Menú ----------

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        Doc d = doc;
        boolean ready = d != null && !d.isError();

        MenuItem search = menu.add(0, M_SEARCH, 0, "Buscar");
        search.setIcon(R.drawable.ic_search);
        search.setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM | MenuItem.SHOW_AS_ACTION_COLLAPSE_ACTION_VIEW);
        SearchView sv = new SearchView(this);
        sv.setQueryHint("Buscar en el documento");
        sv.setOnQueryTextListener(new SearchView.OnQueryTextListener() {
            @Override
            public boolean onQueryTextSubmit(String q) {
                web.findNext(true);
                return true;
            }

            @Override
            public boolean onQueryTextChange(String q) {
                if (q.isEmpty()) {
                    web.clearMatches();
                    ActionBar ab = getActionBar();
                    if (ab != null) ab.setSubtitle(null);
                } else {
                    web.findAllAsync(q);
                }
                return true;
            }
        });
        search.setActionView(sv);
        search.setOnActionExpandListener(new MenuItem.OnActionExpandListener() {
            @Override
            public boolean onMenuItemActionExpand(MenuItem item) {
                return true;
            }

            @Override
            public boolean onMenuItemActionCollapse(MenuItem item) {
                web.clearMatches();
                ActionBar ab = getActionBar();
                if (ab != null) ab.setSubtitle(null);
                return true;
            }
        });
        search.setVisible(ready && !d.isPdf() && !"imagen".equals(d.kind));

        MenuItem night = menu.add(0, M_DARK, 1, "Modo noche");
        night.setIcon(R.drawable.ic_night);
        night.setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM);
        night.setVisible(ready);

        if (ready && d.isPdf()) {
            menu.add(0, M_GOTO, 2, "Ir a la página…");
        } else if (ready && !"imagen".equals(d.kind)) {
            menu.add(0, M_BIGGER, 3, "Letra más grande");
            menu.add(0, M_SMALLER, 4, "Letra más pequeña");
        }
        if (uri != null) {
            menu.add(0, M_SHARE, 5, "Compartir");
            menu.add(0, M_OPENWITH, 6, "Abrir con otra app");
            menu.add(0, M_INFO, 7, "Información del archivo");
        }
        return true;
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        switch (item.getItemId()) {
            case android.R.id.home:
                finish();
                return true;
            case M_DARK:
                dark = !dark;
                prefs.edit().putBoolean("dark", dark).apply();
                web.evaluateJavascript("document.documentElement.className='" + (dark ? "dark" : "") + "';", null);
                applyBackground();
                Toast.makeText(this, dark ? "Modo noche activado" : "Modo noche desactivado", Toast.LENGTH_SHORT).show();
                return true;
            case M_BIGGER:
            case M_SMALLER: {
                int z = web.getSettings().getTextZoom() + (item.getItemId() == M_BIGGER ? 10 : -10);
                z = Math.max(60, Math.min(250, z));
                web.getSettings().setTextZoom(z);
                prefs.edit().putInt("textZoom", z).apply();
                Toast.makeText(this, "Tamaño de letra: " + z + "%", Toast.LENGTH_SHORT).show();
                return true;
            }
            case M_GOTO:
                askPage();
                return true;
            case M_SHARE: {
                Intent s = new Intent(Intent.ACTION_SEND);
                s.setType(mime != null ? mime : "*/*");
                s.putExtra(Intent.EXTRA_STREAM, uri);
                s.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                startChooser(s, "Compartir");
                return true;
            }
            case M_OPENWITH: {
                Intent v = new Intent(Intent.ACTION_VIEW);
                v.setDataAndType(uri, mime != null ? mime : "*/*");
                v.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                startChooser(v, "Abrir con");
                return true;
            }
            case M_INFO:
                showInfo();
                return true;
        }
        return super.onOptionsItemSelected(item);
    }

    private void startChooser(Intent i, String title) {
        try {
            startActivity(Intent.createChooser(i, title));
        } catch (Exception e) {
            Toast.makeText(this, "No hay ninguna app disponible.", Toast.LENGTH_SHORT).show();
        }
    }

    private void askPage() {
        Doc d = doc;
        if (d == null || d.pdf == null) return;
        final int total = d.pdf.count;
        EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_NUMBER);
        input.setHint("1 – " + total);
        FrameLayout box = new FrameLayout(this);
        int pad = Math.round(20 * getResources().getDisplayMetrics().density);
        box.setPadding(pad, pad / 2, pad, 0);
        box.addView(input);
        new AlertDialog.Builder(this)
                .setTitle("Ir a la página (" + total + " en total)")
                .setView(box)
                .setPositiveButton("Ir", (dlg, w) -> {
                    int n = Util.parseInt(input.getText().toString(), -1);
                    if (n > 0) web.evaluateJavascript("window.goPage&&goPage(" + n + ");", null);
                })
                .setNegativeButton("Cancelar", null)
                .show();
        input.requestFocus();
    }

    private void showInfo() {
        Doc d = doc;
        StringBuilder b = new StringBuilder();
        b.append("Nombre: ").append(name);
        if (d != null && !d.isError()) b.append("\nTipo: ").append(MainActivity.badge(d.kind));
        if (mime != null) b.append("\nMIME: ").append(mime);
        File f = cached;
        if (f != null && f.exists()) b.append("\nTamaño: ").append(Formatter.formatShortFileSize(this, f.length()));
        if (d != null && d.pdf != null) b.append("\nPáginas: ").append(d.pdf.count);
        new AlertDialog.Builder(this).setTitle("Información").setMessage(b.toString())
                .setPositiveButton("Aceptar", null).show();
    }

    @Override
    protected void onPause() {
        super.onPause();
        savePosition();
    }

    @Override
    protected void onDestroy() {
        exec.shutdownNow();
        Doc d = doc;
        doc = null;
        if (d != null) d.close();
        web.stopLoading();
        web.destroy();
        if (isFinishing() && cached != null) //noinspection ResultOfMethodCallIgnored
            cached.delete();
        super.onDestroy();
    }
}
