package com.example.converter;

import android.content.Intent;
import android.content.res.ColorStateList;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.pdf.PdfRenderer;
import android.net.Uri;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.tom_roush.pdfbox.android.PDFBoxResourceLoader;
import com.tom_roush.pdfbox.pdmodel.PDDocument;
import com.tom_roush.pdfbox.pdmodel.PDPage;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

/** PDF টুলস: পাতা বাছো • ঘোরাও • ওলটপালট • মুছো • আলাদা করো — তারপর নতুন PDF সেভ */
public class PdfToolsActivity extends BaseActivity {
    static final int REQ_PDF = 21;

    static class Item {
        int src;            // মূল PDF-এর পাতা নম্বর (০ থেকে)
        int rot;            // অতিরিক্ত ঘূর্ণন (ডিগ্রি, ঘড়ির কাঁটার দিকে)
        boolean sel;
        Bitmap thumb;
        ImageView iv;
    }

    final List<Item> items = new ArrayList<>();
    File work;
    String baseName = "document";
    int gen = 0;
    Uri lastUri;

    LinearLayout listCard, listView;
    TextView fileInfo, listTitle, status;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        buildScreen(3, "PDF টুলস", "পাতা বাছাই • ঘোরানো • সাজানো • মোছা • আলাদা করা");

        LinearLayout c1 = card();
        c1.addView(section("📑 PDF ফাইল"));
        Button pick = btn("PDF বাছাই করো", 0xFF00C6FF, 0xFF0072FF);
        pick.setOnClickListener(v -> {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("application/pdf");
            startActivityForResult(i, REQ_PDF);
        });
        c1.addView(pick);
        Button other = btn("🖼 অন্য অ্যাপ থেকে PDF বাছাই করো", 0xFF11998E, 0xFF38EF7D);
        other.setOnClickListener(v -> {
            Intent g = new Intent(Intent.ACTION_GET_CONTENT);
            g.addCategory(Intent.CATEGORY_OPENABLE);
            g.setType("application/pdf");
            startActivityForResult(Intent.createChooser(g, "PDF কোথা থেকে বাছবে?"), REQ_PDF);
        });
        c1.addView(other);
        fileInfo = body("কোনো PDF বাছাই হয়নি", 14);
        fileInfo.setPadding(0, dp(10), 0, 0);
        c1.addView(fileInfo);
        root.addView(c1);

        listCard = card();
        listCard.setVisibility(View.GONE);
        listTitle = section("📄 পাতা");
        listCard.addView(listTitle);
        listCard.addView(body("বাঁয়ের বক্সে টিক দিয়ে পাতা বাছো। ↑↓ সরানো, ⟳ ঘোরানো, ✕ মোছা।", 12));

        LinearLayout r1 = new LinearLayout(this);
        Button all = btn("সব বাছো", 0x33FFFFFF, 0x33FFFFFF);
        LinearLayout.LayoutParams a1 = new LinearLayout.LayoutParams(0, -2, 1f);
        a1.rightMargin = dp(6);
        all.setLayoutParams(a1);
        all.setOnClickListener(v -> {
            boolean any = false;
            for (Item it : items) if (!it.sel) { any = true; break; }
            for (Item it : items) it.sel = any;
            rebuild();
        });
        Button keep = btn("বাছাইগুলো রাখো", 0xFF11998E, 0xFF38EF7D);
        LinearLayout.LayoutParams a2 = new LinearLayout.LayoutParams(0, -2, 1f);
        a2.leftMargin = dp(3);
        a2.rightMargin = dp(3);
        keep.setLayoutParams(a2);
        keep.setOnClickListener(v -> {
            List<Item> k = new ArrayList<>();
            for (Item it : items) if (it.sel) k.add(it);
            if (k.isEmpty()) { toast("আগে পাতা বাছো"); return; }
            items.clear();
            items.addAll(k);
            for (Item it : items) it.sel = false;
            rebuild();
        });
        Button del = btn("বাছাইগুলো মুছো", 0xFFFF5F6D, 0xFFFFC371);
        LinearLayout.LayoutParams a3 = new LinearLayout.LayoutParams(0, -2, 1f);
        a3.leftMargin = dp(6);
        del.setLayoutParams(a3);
        del.setOnClickListener(v -> {
            List<Item> k = new ArrayList<>();
            for (Item it : items) if (!it.sel) k.add(it);
            if (k.size() == items.size()) { toast("আগে পাতা বাছো"); return; }
            if (k.isEmpty()) { toast("সব পাতা মোছা যাবে না"); return; }
            items.clear();
            items.addAll(k);
            rebuild();
        });
        r1.addView(all);
        r1.addView(keep);
        r1.addView(del);
        LinearLayout.LayoutParams r1lp = new LinearLayout.LayoutParams(-1, -2);
        r1lp.topMargin = dp(8);
        listCard.addView(r1, r1lp);

        listView = new LinearLayout(this);
        listView.setOrientation(LinearLayout.VERTICAL);
        listCard.addView(listView);

        Button save = btn("💾 PDF সেভ (এই ক্রমে)", 0xFFFF512F, 0xFFF09819);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(-1, -2);
        slp.topMargin = dp(12);
        save.setLayoutParams(slp);
        save.setOnClickListener(v -> saveAll(false));
        listCard.addView(save);
        Button split = btn("✂ প্রতিটি পাতা আলাদা PDF-এ", 0xFF8E2DE2, 0xFFE100FF);
        split.setOnClickListener(v -> saveAll(true));
        listCard.addView(split);
        Button sh = btn("📤 শেয়ার", 0xFF00C6FF, 0xFF0072FF);
        sh.setOnClickListener(v -> share(lastUri, "application/pdf"));
        listCard.addView(sh);
        root.addView(listCard);

        status = body("সেভ হবে: Download/Converter", 12);
        root.addView(status);
    }

    // ---------- PDF লোড ----------
    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        if (req != REQ_PDF || res != RESULT_OK || data == null || data.getData() == null) return;
        loadPdf(data.getData());
    }

    String displayName(Uri u) {
        try (Cursor c = getContentResolver().query(u, null, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                int i = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (i >= 0) {
                    String n = c.getString(i);
                    if (n != null) {
                        int dot = n.lastIndexOf('.');
                        return dot > 0 ? n.substring(0, dot) : n;
                    }
                }
            }
        } catch (Exception ignored) { }
        return "document";
    }

    void loadPdf(final Uri uri) {
        final int g = ++gen;
        items.clear();
        rebuild();
        fileInfo.setText("PDF পড়া হচ্ছে…");
        baseName = displayName(uri);
        new Thread(() -> {
            try {
                File f = new File(getCacheDir(), "work_" + g + ".pdf");
                try (InputStream in = getContentResolver().openInputStream(uri);
                     FileOutputStream out = new FileOutputStream(f)) {
                    if (in == null) throw new IllegalStateException("no stream");
                    byte[] buf = new byte[65536];
                    int n;
                    while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                }
                final int count;
                try (ParcelFileDescriptor pfd = ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY);
                     PdfRenderer r = new PdfRenderer(pfd)) {
                    count = r.getPageCount();
                    final List<Item> fresh = new ArrayList<>();
                    for (int i = 0; i < count; i++) { Item it = new Item(); it.src = i; fresh.add(it); }
                    runOnUiThread(() -> {
                        if (g != gen) return;
                        work = f;
                        items.addAll(fresh);
                        fileInfo.setText(baseName + " — " + count + " পাতা");
                        rebuild();
                    });
                    // থাম্বনেইল একটা একটা করে
                    for (int i = 0; i < count; i++) {
                        if (g != gen) return;
                        PdfRenderer.Page pg = r.openPage(i);
                        int tw = 240;
                        int th = Math.max(1, Math.round(tw * pg.getHeight() / (float) pg.getWidth()));
                        Bitmap bm = Bitmap.createBitmap(tw, th, Bitmap.Config.ARGB_8888);
                        bm.eraseColor(Color.WHITE);
                        pg.render(bm, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
                        pg.close();
                        final int idx = i;
                        final Bitmap tb = bm;
                        runOnUiThread(() -> {
                            if (g != gen) return;
                            for (Item it : items) {
                                if (it.src == idx) {
                                    it.thumb = tb;
                                    if (it.iv != null) it.iv.setImageBitmap(tb);
                                }
                            }
                        });
                    }
                }
            } catch (Throwable t) {
                runOnUiThread(() -> {
                    if (g != gen) return;
                    fileInfo.setText("এই PDF খোলা যায়নি (পাসওয়ার্ড দেওয়া বা নষ্ট হতে পারে)");
                    toast("PDF খোলা যায়নি");
                });
            }
        }).start();
    }

    // ---------- তালিকা ----------
    void rebuild() {
        listView.removeAllViews();
        listCard.setVisibility(items.isEmpty() ? View.GONE : View.VISIBLE);
        listTitle.setText("📄 পাতা (" + items.size() + "টি)");
        for (int i = 0; i < items.size(); i++) {
            final int pos = i;
            final Item it = items.get(i);
            LinearLayout row = new LinearLayout(this);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, dp(6), 0, dp(6));

            CheckBox cb = new CheckBox(this);
            cb.setChecked(it.sel);
            cb.setButtonTintList(ColorStateList.valueOf(ACCENT));
            cb.setOnCheckedChangeListener((v, on) -> it.sel = on);
            row.addView(cb, new LinearLayout.LayoutParams(-2, -2));

            ImageView iv = new ImageView(this);
            iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
            iv.setBackground(rounded(0x22FFFFFF, 0x66FFFFFF, 1, 8));
            iv.setRotation(it.rot);
            if (it.thumb != null) iv.setImageBitmap(it.thumb);
            it.iv = iv;
            row.addView(iv, new LinearLayout.LayoutParams(dp(84), dp(84)));

            LinearLayout col = new LinearLayout(this);
            col.setOrientation(LinearLayout.VERTICAL);
            col.setPadding(dp(10), 0, 0, 0);
            TextView t = body("পাতা " + (pos + 1), 14);
            t.setTypeface(null, android.graphics.Typeface.BOLD);
            col.addView(t);
            col.addView(body("মূল: " + (it.src + 1) + (it.rot != 0 ? "  ⟳" + it.rot + "°" : ""), 11));
            LinearLayout btns = new LinearLayout(this);
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(-2, -2);
            blp.topMargin = dp(6);
            TextView up = mini("↑"), dn = mini("↓"), rt = mini("⟳"), rm = mini("✕");
            up.setOnClickListener(v -> { if (pos > 0) { items.add(pos - 1, items.remove(pos)); rebuild(); } });
            dn.setOnClickListener(v -> { if (pos < items.size() - 1) { items.add(pos + 1, items.remove(pos)); rebuild(); } });
            rt.setOnClickListener(v -> { it.rot = (it.rot + 90) % 360; rebuild(); });
            rm.setOnClickListener(v -> {
                if (items.size() <= 1) { toast("সব পাতা মোছা যাবে না"); return; }
                items.remove(pos);
                rebuild();
            });
            btns.addView(up);
            btns.addView(dn);
            btns.addView(rt);
            btns.addView(rm);
            col.addView(btns, blp);
            row.addView(col, new LinearLayout.LayoutParams(0, -2, 1f));
            listView.addView(row);
        }
    }

    // ---------- সেভ ----------
    void saveAll(final boolean eachPage) {
        if (items.isEmpty() || work == null) return;
        // আলাদা করার সময়: কিছু বাছা থাকলে শুধু সেগুলো, নইলে সব
        final List<Item> snap = new ArrayList<>();
        if (eachPage) {
            for (Item it : items) if (it.sel) snap.add(it);
            if (snap.isEmpty()) snap.addAll(items);
        } else snap.addAll(items);
        final File wf = work;
        final String bn = baseName;
        status.setText("PDF বানানো হচ্ছে…");
        new Thread(() -> {
            String msg;
            Uri last = null;
            try {
                if (!eachPage) {
                    byte[] pdf = build(wf, snap);
                    last = saveDownload(bn + "_edited.pdf", "application/pdf", pdf);
                    msg = last != null ? "সেভ হয়েছে: Download/Converter/" + bn + "_edited.pdf (" + (pdf.length / 1024) + " KB)" : "সেভ করা যায়নি";
                } else {
                    int ok = 0;
                    for (Item it : snap) {
                        List<Item> one = new ArrayList<>();
                        one.add(it);
                        byte[] pdf = build(wf, one);
                        Uri u = saveDownload(bn + "_p" + (it.src + 1) + ".pdf", "application/pdf", pdf);
                        if (u != null) { ok++; last = u; }
                    }
                    msg = ok + "টি আলাদা PDF সেভ হয়েছে: Download/Converter";
                }
            } catch (Throwable t) {
                msg = "PDF বানানো যায়নি";
            }
            final String m = msg;
            final Uri lu = last;
            runOnUiThread(() -> {
                status.setText(m);
                if (lu != null) lastUri = lu;
                toast(m);
            });
        }).start();
    }

    /** আসল পাতা অক্ষত রেখে (লেখা সিলেক্ট করা যায়) নতুন PDF; না পারলে ছবি করে */
    byte[] build(File f, List<Item> list) throws Exception {
        try {
            return buildPdfBox(f, list);
        } catch (Throwable t) {
            return buildRaster(f, list);
        }
    }

    byte[] buildPdfBox(File f, List<Item> list) throws Exception {
        PDFBoxResourceLoader.init(getApplicationContext());
        PDDocument src = null, out = null;
        try {
            src = PDDocument.load(f);
            out = new PDDocument();
            for (Item it : list) {
                PDPage p = src.getPage(it.src);
                PDPage np = out.importPage(p);
                np.setRotation(((p.getRotation() + it.rot) % 360 + 360) % 360);
            }
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            out.save(bo);
            return bo.toByteArray();
        } finally {
            if (out != null) try { out.close(); } catch (Exception ignored) { }
            if (src != null) try { src.close(); } catch (Exception ignored) { }
        }
    }

    /** ফলব্যাক: পাতাগুলো ছবি করে নতুন PDF (লেখা আর সিলেক্ট করা যাবে না) */
    byte[] buildRaster(File f, List<Item> list) throws Exception {
        List<byte[]> jpgs = new ArrayList<>();
        List<int[]> dims = new ArrayList<>();
        try (ParcelFileDescriptor pfd = ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY);
             PdfRenderer r = new PdfRenderer(pfd)) {
            for (Item it : list) {
                PdfRenderer.Page pg = r.openPage(it.src);
                float sc = Math.min(3f, 2000f / Math.max(pg.getWidth(), pg.getHeight()));
                Bitmap bm = Bitmap.createBitmap(Math.round(pg.getWidth() * sc), Math.round(pg.getHeight() * sc), Bitmap.Config.ARGB_8888);
                bm.eraseColor(Color.WHITE);
                pg.render(bm, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT);
                pg.close();
                if (it.rot != 0) {
                    Matrix m = new Matrix();
                    m.postRotate(it.rot);
                    Bitmap rb = Bitmap.createBitmap(bm, 0, 0, bm.getWidth(), bm.getHeight(), m, true);
                    bm.recycle();
                    bm = rb;
                }
                byte[] j = PdfMaker.jpeg(bm, 85);
                jpgs.add(j);
                dims.add(new int[]{bm.getWidth(), bm.getHeight()});
                bm.recycle();
            }
        }
        return PdfMaker.buildPdf(jpgs, dims);
    }
}
