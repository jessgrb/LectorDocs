package com.lectordocs.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.text.format.DateUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public class MainActivity extends Activity {
    private static final int REQ_OPEN = 1;
    private static final int M_CLEAR = 1, M_ABOUT = 2;

    private final List<Recents.Item> items = new ArrayList<>();
    private Adapter adapter;
    private TextView empty;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        boolean night = (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        int fg = night ? 0xFFE3E3E3 : 0xFF1D1D1F;
        int muted = night ? 0xFF9AA0A6 : 0xFF5F6368;

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(16), dp(16), 0);

        Button open = new Button(this);
        open.setText("Abrir documento");
        open.setAllCaps(false);
        open.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        open.setTextColor(Color.WHITE);
        open.setBackgroundResource(R.drawable.btn_primary);
        open.setStateListAnimator(null);
        open.setOnClickListener(v -> pick());
        root.addView(open, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(64)));

        TextView formats = new TextView(this);
        formats.setText("Lee " + DocLoader.SUPPORTED + "\nSin anuncios y sin acceso a internet.");
        formats.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        formats.setTextColor(muted);
        formats.setPadding(dp(4), dp(10), dp(4), dp(14));
        root.addView(formats);

        TextView header = new TextView(this);
        header.setText("Recientes");
        header.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        header.setTypeface(Typeface.DEFAULT_BOLD);
        header.setTextColor(fg);
        header.setPadding(dp(4), 0, 0, dp(6));
        root.addView(header);

        ListView list = new ListView(this);
        list.setDividerHeight(0);
        adapter = new Adapter(fg, muted);
        list.setAdapter(adapter);
        list.setOnItemClickListener((parent, view, pos, id) -> {
            Recents.Item it = items.get(pos);
            openViewer(Uri.parse(it.uri), it.name);
        });
        list.setOnItemLongClickListener((parent, view, pos, id) -> {
            Recents.Item it = items.get(pos);
            new AlertDialog.Builder(this)
                    .setTitle(it.name)
                    .setMessage("¿Quitar este documento de la lista de recientes? (El archivo no se borra.)")
                    .setPositiveButton("Quitar", (d, w) -> {
                        try {
                            getContentResolver().releasePersistableUriPermission(Uri.parse(it.uri), Intent.FLAG_GRANT_READ_URI_PERMISSION);
                        } catch (Exception ignored) {
                        }
                        Recents.remove(this, it.uri);
                        refresh();
                    })
                    .setNegativeButton("Cancelar", null)
                    .show();
            return true;
        });

        empty = new TextView(this);
        empty.setText("Aún no has abierto documentos.\nToca «Abrir documento» o usa «Abrir con…» desde tu gestor de archivos, WhatsApp o el correo.");
        empty.setGravity(Gravity.CENTER);
        empty.setTextColor(muted);
        empty.setPadding(dp(24), dp(40), dp(24), dp(24));

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        root.addView(empty, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(list, lp);
        setContentView(root);

        cleanCache();
    }

    @Override
    protected void onResume() {
        super.onResume();
        refresh();
    }

    private void refresh() {
        items.clear();
        items.addAll(Recents.load(this));
        adapter.notifyDataSetChanged();
        empty.setVisibility(items.isEmpty() ? View.VISIBLE : View.GONE);
    }

    private void pick() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        try {
            startActivityForResult(i, REQ_OPEN);
        } catch (Exception e) {
            new AlertDialog.Builder(this).setMessage("No se encontró un selector de archivos en este teléfono.")
                    .setPositiveButton("Aceptar", null).show();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_OPEN && resultCode == RESULT_OK && data != null && data.getData() != null) {
            Uri uri = data.getData();
            try {
                getContentResolver().takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
            } catch (Exception ignored) {
            }
            openViewer(uri, null);
        }
    }

    private void openViewer(Uri uri, String name) {
        Intent v = new Intent(this, ViewerActivity.class);
        v.setData(uri);
        if (name != null) v.putExtra(ViewerActivity.EXTRA_NAME, name);
        v.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        startActivity(v);
    }

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        menu.add(0, M_CLEAR, 0, "Borrar recientes");
        menu.add(0, M_ABOUT, 1, "Acerca de");
        return true;
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        if (item.getItemId() == M_CLEAR) {
            new AlertDialog.Builder(this)
                    .setMessage("¿Borrar toda la lista de recientes? Los archivos no se borran.")
                    .setPositiveButton("Borrar", (d, w) -> {
                        for (Recents.Item it : Recents.load(this)) {
                            try {
                                getContentResolver().releasePersistableUriPermission(Uri.parse(it.uri), Intent.FLAG_GRANT_READ_URI_PERMISSION);
                            } catch (Exception ignored) {
                            }
                        }
                        Recents.clear(this);
                        refresh();
                    })
                    .setNegativeButton("Cancelar", null)
                    .show();
            return true;
        }
        if (item.getItemId() == M_ABOUT) {
            String version = "";
            try {
                version = getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
            } catch (Exception ignored) {
            }
            new AlertDialog.Builder(this)
                    .setTitle("Lector Docs " + version)
                    .setMessage("Lector de documentos libre, sin anuncios ni rastreadores.\n\n"
                            + "La app no tiene permiso de internet: tus archivos nunca salen del teléfono.\n\n"
                            + "Formatos: " + DocLoader.SUPPORTED)
                    .setPositiveButton("Aceptar", null)
                    .show();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    /** Borra copias temporales de más de un día. */
    private void cleanCache() {
        new Thread(() -> {
            File dir = new File(getCacheDir(), "docs");
            File[] files = dir.listFiles();
            if (files == null) return;
            long limit = System.currentTimeMillis() - DateUtils.DAY_IN_MILLIS;
            for (File f : files) {
                if (f.lastModified() < limit) //noinspection ResultOfMethodCallIgnored
                    f.delete();
            }
        }).start();
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    static String badge(String kind) {
        if (kind == null) return "DOC";
        switch (kind) {
            case "pdf": return "PDF";
            case "docx": return "DOC";
            case "xlsx": return "XLS";
            case "pptx": return "PPT";
            case "odt": return "ODT";
            case "epub": return "EPUB";
            case "imagen": return "IMG";
            case "texto": return "TXT";
            default: return kind.isEmpty() ? "DOC" : kind.toUpperCase(Locale.ROOT);
        }
    }

    static int badgeColor(String kind) {
        if (kind == null) return 0xFF607D8B;
        switch (kind) {
            case "pdf": return 0xFFD93025;
            case "docx": case "odt": return 0xFF1A73E8;
            case "xlsx": return 0xFF188038;
            case "pptx": return 0xFFE8710A;
            case "epub": return 0xFF8E24AA;
            case "imagen": return 0xFF00897B;
            default: return 0xFF607D8B;
        }
    }

    private final class Adapter extends BaseAdapter {
        final int fg, muted;

        Adapter(int fg, int muted) {
            this.fg = fg;
            this.muted = muted;
        }

        @Override
        public int getCount() {
            return items.size();
        }

        @Override
        public Object getItem(int position) {
            return items.get(position);
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            LinearLayout row;
            TextView badge, title, sub;
            if (convertView instanceof LinearLayout) {
                row = (LinearLayout) convertView;
                badge = (TextView) row.getChildAt(0);
                LinearLayout texts = (LinearLayout) row.getChildAt(1);
                title = (TextView) texts.getChildAt(0);
                sub = (TextView) texts.getChildAt(1);
            } else {
                row = new LinearLayout(MainActivity.this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(dp(4), dp(10), dp(4), dp(10));
                badge = new TextView(MainActivity.this);
                badge.setGravity(Gravity.CENTER);
                badge.setTextColor(Color.WHITE);
                badge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
                badge.setTypeface(Typeface.DEFAULT_BOLD);
                row.addView(badge, new LinearLayout.LayoutParams(dp(44), dp(44)));
                LinearLayout texts = new LinearLayout(MainActivity.this);
                texts.setOrientation(LinearLayout.VERTICAL);
                texts.setPadding(dp(14), 0, 0, 0);
                title = new TextView(MainActivity.this);
                title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
                title.setTextColor(fg);
                title.setSingleLine(true);
                title.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
                sub = new TextView(MainActivity.this);
                sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
                sub.setTextColor(muted);
                texts.addView(title);
                texts.addView(sub);
                row.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            }
            Recents.Item it = items.get(position);
            badge.setText(badge(it.kind));
            GradientDrawable bg = new GradientDrawable();
            bg.setCornerRadius(dp(10));
            bg.setColor(badgeColor(it.kind));
            badge.setBackground(bg);
            title.setText(it.name);
            sub.setText(DateUtils.getRelativeTimeSpanString(it.time, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS));
            return row;
        }
    }
}
