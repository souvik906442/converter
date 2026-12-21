package com.example.converter;

import android.content.ContentValues;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ImageDecoder;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.provider.MediaStore;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

/** ডকুমেন্ট স্ক্যানার: ছবি তোলো/বাছো → কিনারা ঠিক করো (পার্সপেক্টিভ সোজা) → ফিল্টার → পাতা জোড়ো → PDF */
public class ScanActivity extends BaseActivity {
    static final int REQ_CAM = 11, REQ_PICK = 12;
    static final int MAX_SRC = 3000, MAX_OUT = 2200;

    final ArrayDeque<Uri> queue = new ArrayDeque<>();
    final List<byte[]> pageJpgs = new ArrayList<>();
    Uri camUri;
    Uri lastUri;
    String lastMime;

    Bitmap srcBmp;        // বাছা ছবি (ঘোরানো হতে পারে)
    Bitmap warped;        // কিনারা কেটে সোজা করা (ফিল্টার ছাড়া)
    Bitmap filtered;      // ফিল্টারসহ
    int filter = 1;

    ScanCropView cropView;
    LinearLayout cropCard, previewCard, pagesCard, pagesList;
    ImageView preview;
    TextView status, pagesTitle;
    EditText sizeBox;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        buildScreen(2, "ডকুমেন্ট স্ক্যানার", "ছবি তোলো • কিনারা ঠিক করো • পরিষ্কার PDF বানাও");

        // --- ছবি
        LinearLayout c1 = card();
        c1.addView(section("📷 ছবি"));
        Button cam = btn("📷 ক্যামেরায় তোলো", 0xFF00C6FF, 0xFF0072FF);
        cam.setOnClickListener(v -> openCamera());
        c1.addView(cam);
        Button gal = btn("🖼 গ্যালারি / অন্য অ্যাপ থেকে বাছাই করো", 0xFF11998E, 0xFF38EF7D);
        gal.setOnClickListener(v -> {
            Intent g = new Intent(Intent.ACTION_GET_CONTENT);
            g.addCategory(Intent.CATEGORY_OPENABLE);
            g.setType("image/*");
            g.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
            startActivityForResult(Intent.createChooser(g, "ছবি কোথা থেকে বাছবে?"), REQ_PICK);
        });
        c1.addView(gal);
        c1.addView(body("কাগজ সমান আলোয়, ফাঁকা টেবিলের ওপর রেখে ওপর থেকে তোলো। একসাথে অনেক ছবি বাছলে একটা একটা করে আসবে।", 12));
        root.addView(c1);

        // --- কিনারা ঠিক করা
        cropCard = card();
        cropCard.setVisibility(View.GONE);
        cropCard.addView(section("✂️ কাগজের চার কোণা টেনে ঠিক করো"));
        cropView = new ScanCropView(this);
        LinearLayout.LayoutParams cvlp = new LinearLayout.LayoutParams(-1, dp(420));
        cvlp.bottomMargin = dp(8);
        cropCard.addView(cropView, cvlp);
        LinearLayout r1 = new LinearLayout(this);
        Button rot = btn("↻ ঘোরাও", 0x33FFFFFF, 0x33FFFFFF);
        LinearLayout.LayoutParams l1 = new LinearLayout.LayoutParams(0, -2, 1f);
        l1.rightMargin = dp(6);
        rot.setLayoutParams(l1);
        rot.setOnClickListener(v -> rotateSrc());
        Button auto = btn("🔍 অটো কিনারা", 0x33FFFFFF, 0x33FFFFFF);
        LinearLayout.LayoutParams l2 = new LinearLayout.LayoutParams(0, -2, 1f);
        l2.leftMargin = dp(6);
        auto.setLayoutParams(l2);
        auto.setOnClickListener(v -> {
            if (srcBmp != null) cropView.setBitmap(srcBmp, detectCorners(srcBmp));
        });
        r1.addView(rot);
        r1.addView(auto);
        cropCard.addView(r1);
        Button cut = btn("✅ কাটো ও সোজা করো", 0xFF8E2DE2, 0xFFE100FF);
        LinearLayout.LayoutParams cutlp = new LinearLayout.LayoutParams(-1, -2);
        cutlp.topMargin = dp(8);
        cut.setLayoutParams(cutlp);
        cut.setOnClickListener(v -> doCut());
        cropCard.addView(cut);
        root.addView(cropCard);

        // --- প্রিভিউ + ফিল্টার
        previewCard = card();
        previewCard.setVisibility(View.GONE);
        previewCard.addView(section("🎨 ফিল্টার"));
        previewCard.addView(chips(new String[]{"মূল রঙ", "✨ উজ্জ্বল", "B&W", "ধূসর"}, filter, idx -> {
            filter = idx;
            applyFilterAsync();
        }));
        preview = new ImageView(this);
        preview.setScaleType(ImageView.ScaleType.FIT_CENTER);
        preview.setBackground(rounded(0x22FFFFFF, 0x66FFFFFF, 1, 14));
        preview.setPadding(dp(6), dp(6), dp(6), dp(6));
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(-1, dp(420));
        plp.topMargin = dp(10);
        previewCard.addView(preview, plp);
        LinearLayout r2 = new LinearLayout(this);
        Button back = btn("↩ আবার কাটো", 0x33FFFFFF, 0x33FFFFFF);
        LinearLayout.LayoutParams l3 = new LinearLayout.LayoutParams(0, -2, 1f);
        l3.rightMargin = dp(6);
        back.setLayoutParams(l3);
        back.setOnClickListener(v -> {
            previewCard.setVisibility(View.GONE);
            cropCard.setVisibility(View.VISIBLE);
        });
        Button add = btn("➕ পাতা যোগ করো", 0xFF11998E, 0xFF38EF7D);
        LinearLayout.LayoutParams l4 = new LinearLayout.LayoutParams(0, -2, 1f);
        l4.leftMargin = dp(6);
        add.setLayoutParams(l4);
        add.setOnClickListener(v -> addPage());
        r2.addView(back);
        r2.addView(add);
        LinearLayout.LayoutParams r2lp = new LinearLayout.LayoutParams(-1, -2);
        r2lp.topMargin = dp(10);
        previewCard.addView(r2, r2lp);
        root.addView(previewCard);

        // --- পাতার তালিকা + সেভ
        pagesCard = card();
        pagesCard.setVisibility(View.GONE);
        pagesTitle = section("📄 পাতা");
        pagesCard.addView(pagesTitle);
        pagesList = new LinearLayout(this);
        pagesList.setOrientation(LinearLayout.VERTICAL);
        pagesCard.addView(pagesList);

        TextView sl = body("PDF-এর সাইজ লিমিট (KB) — খালি রাখলে লিমিট নেই", 13);
        sl.setPadding(0, dp(12), 0, dp(4));
        pagesCard.addView(sl);
        sizeBox = new EditText(this);
        sizeBox.setHint("যেমন 300");
        sizeBox.setInputType(InputType.TYPE_CLASS_NUMBER);
        sizeBox.setTextColor(Color.WHITE);
        sizeBox.setHintTextColor(0x88FFFFFF);
        sizeBox.setBackground(rounded(0x30FFFFFF, 0x66FFFFFF, 1, 14));
        sizeBox.setPadding(dp(14), dp(10), dp(14), dp(10));
        pagesCard.addView(sizeBox);

        LinearLayout r3 = new LinearLayout(this);
        Button pdf = btn("📄 PDF সেভ", 0xFFFF512F, 0xFFF09819);
        LinearLayout.LayoutParams l5 = new LinearLayout.LayoutParams(0, -2, 1f);
        l5.rightMargin = dp(6);
        pdf.setLayoutParams(l5);
        pdf.setOnClickListener(v -> savePdf());
        Button jpg = btn("🖼 JPG সেভ", 0xFF11998E, 0xFF38EF7D);
        LinearLayout.LayoutParams l6 = new LinearLayout.LayoutParams(0, -2, 1f);
        l6.leftMargin = dp(6);
        jpg.setLayoutParams(l6);
        jpg.setOnClickListener(v -> saveJpgs());
        r3.addView(pdf);
        r3.addView(jpg);
        LinearLayout.LayoutParams r3lp = new LinearLayout.LayoutParams(-1, -2);
        r3lp.topMargin = dp(12);
        pagesCard.addView(r3, r3lp);
        Button sh = btn("📤 শেয়ার", 0xFF00C6FF, 0xFF0072FF);
        sh.setOnClickListener(v -> share(lastUri, lastMime == null ? "*/*" : lastMime));
        pagesCard.addView(sh);
        root.addView(pagesCard);

        status = body("সেভ হবে: Download/Converter", 12);
        root.addView(status);
    }

    // ---------- ছবি নেওয়া ----------
    void openCamera() {
        try {
            ContentValues v = new ContentValues();
            v.put(MediaStore.Images.Media.DISPLAY_NAME, "scan_" + System.currentTimeMillis() + ".jpg");
            v.put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg");
            v.put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/Scan");
            camUri = getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, v);
            if (camUri == null) { toast("ক্যামেরা খোলা যায়নি"); return; }
            Intent i = new Intent(MediaStore.ACTION_IMAGE_CAPTURE);
            i.putExtra(MediaStore.EXTRA_OUTPUT, camUri);
            startActivityForResult(i, REQ_CAM);
        } catch (Exception e) {
            toast("ক্যামেরা খোলা যায়নি — গ্যালারি থেকে বাছাই করো");
        }
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        if (req == REQ_CAM) {
            if (res == RESULT_OK && camUri != null) {
                queue.add(camUri);
                nextFromQueue();
            } else if (camUri != null) {
                try { getContentResolver().delete(camUri, null, null); } catch (Exception ignored) { }
                camUri = null;
            }
            return;
        }
        if (req != REQ_PICK || res != RESULT_OK || data == null) return;
        if (data.getClipData() != null) {
            for (int i = 0; i < data.getClipData().getItemCount(); i++) queue.add(data.getClipData().getItemAt(i).getUri());
        } else if (data.getData() != null) queue.add(data.getData());
        nextFromQueue();
    }

    void nextFromQueue() {
        Uri u = queue.poll();
        if (u == null) {
            cropCard.setVisibility(View.GONE);
            previewCard.setVisibility(View.GONE);
            return;
        }
        try {
            ImageDecoder.Source src = ImageDecoder.createSource(getContentResolver(), u);
            Bitmap bmp = ImageDecoder.decodeBitmap(src, (decoder, info, s) -> {
                decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
                int m = Math.max(info.getSize().getWidth(), info.getSize().getHeight());
                if (m > MAX_SRC) {
                    float f = MAX_SRC / (float) m;
                    decoder.setTargetSize(Math.round(info.getSize().getWidth() * f), Math.round(info.getSize().getHeight() * f));
                }
            });
            if (u.equals(camUri)) {
                try { getContentResolver().delete(camUri, null, null); } catch (Exception ignored) { }
                camUri = null;
            }
            srcBmp = bmp;
            cropView.setBitmap(bmp, detectCorners(bmp));
            previewCard.setVisibility(View.GONE);
            cropCard.setVisibility(View.VISIBLE);
            sv.post(() -> sv.smoothScrollTo(0, cropCard.getTop()));
        } catch (Exception e) {
            toast("ছবি খোলা যায়নি");
            nextFromQueue();
        }
    }

    void rotateSrc() {
        if (srcBmp == null) return;
        Matrix m = new Matrix();
        m.postRotate(90);
        Bitmap r = Bitmap.createBitmap(srcBmp, 0, 0, srcBmp.getWidth(), srcBmp.getHeight(), m, true);
        srcBmp = r;
        cropView.setBitmap(r, detectCorners(r));
    }

    // ---------- কাগজের কিনারা অনুমান ----------
    /** উজ্জ্বল (কাগজ) অংশের সবচেয়ে বড় টুকরো খুঁজে তার চার প্রান্ত। না পেলে ছবির কিনারার একটু ভেতরে */
    float[] detectCorners(Bitmap b) {
        int W = b.getWidth(), H = b.getHeight();
        float[] def = {W * 0.04f, H * 0.04f, W * 0.96f, H * 0.04f, W * 0.96f, H * 0.96f, W * 0.04f, H * 0.96f};
        try {
            float s = 200f / Math.max(W, H);
            int sw = Math.max(8, Math.round(W * s)), sh = Math.max(8, Math.round(H * s));
            Bitmap sm = Bitmap.createScaledBitmap(b, sw, sh, true);
            int n = sw * sh;
            int[] px = new int[n];
            sm.getPixels(px, 0, sw, 0, 0, sw, sh);
            int[] lum = new int[n];
            int[] hist = new int[256];
            for (int i = 0; i < n; i++) {
                int c = px[i];
                int l = (int) (0.299f * Color.red(c) + 0.587f * Color.green(c) + 0.114f * Color.blue(c));
                lum[i] = l;
                hist[l]++;
            }
            // Otsu
            double sum = 0;
            for (int i = 0; i < 256; i++) sum += i * (double) hist[i];
            double sumB = 0, wB = 0, best = -1;
            int thr = 128;
            for (int t = 0; t < 256; t++) {
                wB += hist[t];
                if (wB == 0) continue;
                double wF = n - wB;
                if (wF == 0) break;
                sumB += t * (double) hist[t];
                double mB = sumB / wB, mF = (sum - sumB) / wF;
                double v = wB * wF * (mB - mF) * (mB - mF);
                if (v > best) { best = v; thr = t; }
            }
            // সবচেয়ে বড় উজ্জ্বল টুকরো (৪-পাশ)
            int[] label = new int[n];
            int[] stack = new int[n];
            int bestLabel = 0, bestSize = 0, cur = 0;
            for (int i = 0; i < n; i++) {
                if (label[i] != 0 || lum[i] <= thr) continue;
                cur++;
                int sp = 0, size = 0;
                stack[sp++] = i;
                label[i] = cur;
                while (sp > 0) {
                    int p = stack[--sp];
                    size++;
                    int x = p % sw, y = p / sw;
                    if (x > 0 && label[p - 1] == 0 && lum[p - 1] > thr) { label[p - 1] = cur; stack[sp++] = p - 1; }
                    if (x < sw - 1 && label[p + 1] == 0 && lum[p + 1] > thr) { label[p + 1] = cur; stack[sp++] = p + 1; }
                    if (y > 0 && label[p - sw] == 0 && lum[p - sw] > thr) { label[p - sw] = cur; stack[sp++] = p - sw; }
                    if (y < sh - 1 && label[p + sw] == 0 && lum[p + sw] > thr) { label[p + sw] = cur; stack[sp++] = p + sw; }
                }
                if (size > bestSize) { bestSize = size; bestLabel = cur; }
            }
            if (bestSize < n * 0.2 || bestSize > n * 0.97) return def;
            int tl = -1, tr = -1, br = -1, bl = -1;
            int mnS = Integer.MAX_VALUE, mxS = Integer.MIN_VALUE, mxD = Integer.MIN_VALUE, mnD = Integer.MAX_VALUE;
            for (int i = 0; i < n; i++) {
                if (label[i] != bestLabel) continue;
                int x = i % sw, y = i / sw;
                int a = x + y, d = x - y;
                if (a < mnS) { mnS = a; tl = i; }
                if (a > mxS) { mxS = a; br = i; }
                if (d > mxD) { mxD = d; tr = i; }
                if (d < mnD) { mnD = d; bl = i; }
            }
            int[] idx = {tl, tr, br, bl};
            float[] out = new float[8];
            for (int k = 0; k < 4; k++) {
                out[2 * k] = Math.min(W, Math.max(0, (idx[k] % sw + 0.5f) / s));
                out[2 * k + 1] = Math.min(H, Math.max(0, (idx[k] / sw + 0.5f) / s));
            }
            // চতুর্ভুজের ক্ষেত্রফল খুব ছোট হলে ডিফল্ট
            double area = 0;
            for (int k = 0; k < 4; k++) {
                int k2 = (k + 1) % 4;
                area += out[2 * k] * out[2 * k2 + 1] - out[2 * k2] * out[2 * k + 1];
            }
            area = Math.abs(area) / 2.0;
            if (area < W * (double) H * 0.15) return def;
            return out;
        } catch (Throwable t) {
            return def;
        }
    }

    // ---------- কাটা + সোজা করা ----------
    void doCut() {
        if (srcBmp == null) return;
        final float[] c = cropView.getCorners();
        final Bitmap src = srcBmp;
        status.setText("কাটা হচ্ছে…");
        new Thread(() -> {
            Bitmap w = null;
            try { w = warp(src, c); } catch (Throwable t) { w = null; }
            final Bitmap res = w;
            runOnUiThread(() -> {
                if (res == null) { status.setText("কাটা যায়নি, কোণাগুলো আবার ঠিক করো"); return; }
                warped = res;
                cropCard.setVisibility(View.GONE);
                previewCard.setVisibility(View.VISIBLE);
                applyFilterAsync();
                sv.post(() -> sv.smoothScrollTo(0, previewCard.getTop()));
            });
        }).start();
    }

    static double dist(float[] c, int a, int b) {
        return Math.hypot(c[2 * a] - c[2 * b], c[2 * a + 1] - c[2 * b + 1]);
    }

    /** চার কোণা থেকে সোজা আয়তক্ষেত্রে (perspective) */
    Bitmap warp(Bitmap src, float[] c) {
        double wTop = dist(c, 0, 1), wBot = dist(c, 3, 2), hL = dist(c, 0, 3), hR = dist(c, 1, 2);
        double ow = (wTop + wBot) / 2, oh = (hL + hR) / 2;
        if (ow < 16 || oh < 16) throw new IllegalArgumentException("too small");
        double f = Math.min(1.0, MAX_OUT / Math.max(ow, oh));
        int w = (int) Math.round(ow * f), h = (int) Math.round(oh * f);
        float[] dst = {0, 0, w, 0, w, h, 0, h};
        Matrix m = new Matrix();
        if (!m.setPolyToPoly(c, 0, dst, 0, 4)) throw new IllegalArgumentException("bad quad");
        Bitmap out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(out);
        cv.drawColor(Color.WHITE);
        Paint p = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
        cv.drawBitmap(src, m, p);
        return out;
    }

    // ---------- ফিল্টার ----------
    void applyFilterAsync() {
        final Bitmap base = warped;
        if (base == null) return;
        final int mode = filter;
        status.setText("ফিল্টার লাগছে…");
        new Thread(() -> {
            Bitmap r = null;
            try { r = applyFilter(base, mode); } catch (Throwable t) { r = base; }
            final Bitmap res = r;
            runOnUiThread(() -> {
                if (base != warped) return;
                filtered = res;
                preview.setImageBitmap(res);
                status.setText("সেভ হবে: Download/Converter");
            });
        }).start();
    }

    /** ছায়া সরিয়ে কাগজ সাদা ও লেখা গাঢ় করে: প্রতি পিক্সেল ÷ আশপাশের কাগজের উজ্জ্বলতা */
    Bitmap applyFilter(Bitmap src, int mode) {
        if (mode == 0) return src;
        final int w = src.getWidth(), h = src.getHeight();
        // পটভূমির উজ্জ্বলতা: ছোট করে (≈১/১৬), লেখা মুছতে max-filter, তারপর blur
        int sw = Math.max(2, w / 16), sh = Math.max(2, h / 16);
        Bitmap small = Bitmap.createScaledBitmap(src, sw, sh, true);
        int[] sp = new int[sw * sh];
        small.getPixels(sp, 0, sw, 0, 0, sw, sh);
        float[] sl = new float[sw * sh];
        for (int i = 0; i < sl.length; i++) {
            int c = sp[i];
            sl[i] = 0.299f * Color.red(c) + 0.587f * Color.green(c) + 0.114f * Color.blue(c);
        }
        float[] mx = new float[sl.length];
        for (int y = 0; y < sh; y++)
            for (int x = 0; x < sw; x++) {
                float m = 0;
                for (int dy = -2; dy <= 2; dy++)
                    for (int dx = -2; dx <= 2; dx++) {
                        int yy = Math.max(0, Math.min(sh - 1, y + dy)), xx = Math.max(0, Math.min(sw - 1, x + dx));
                        float v = sl[yy * sw + xx];
                        if (v > m) m = v;
                    }
                mx[y * sw + x] = m;
            }
        int[] bp = new int[sw * sh];
        for (int y = 0; y < sh; y++)
            for (int x = 0; x < sw; x++) {
                float sum = 0;
                int cnt = 0;
                for (int dy = -2; dy <= 2; dy++)
                    for (int dx = -2; dx <= 2; dx++) {
                        int yy = Math.max(0, Math.min(sh - 1, y + dy)), xx = Math.max(0, Math.min(sw - 1, x + dx));
                        sum += mx[yy * sw + xx];
                        cnt++;
                    }
                int g = Math.max(1, Math.min(255, Math.round(sum / cnt)));
                bp[y * sw + x] = 0xFF000000 | (g << 16) | (g << 8) | g;
            }
        Bitmap bgSmall = Bitmap.createBitmap(bp, sw, sh, Bitmap.Config.ARGB_8888);
        Bitmap bg = Bitmap.createScaledBitmap(bgSmall, w, h, true);
        int[] px = new int[w * h];
        int[] bgp = new int[w * h];
        src.getPixels(px, 0, w, 0, 0, w, h);
        bg.getPixels(bgp, 0, w, 0, 0, w, h);
        for (int i = 0; i < px.length; i++) {
            int c = px[i];
            float b = Math.max(1, bgp[i] & 0xFF);
            int r = Color.red(c), g = Color.green(c), bl = Color.blue(c);
            if (mode == 1) {
                float k = 255f / b;
                r = lv(r * k);
                g = lv(g * k);
                bl = lv(bl * k);
                px[i] = 0xFF000000 | (r << 16) | (g << 8) | bl;
            } else {
                float l = (0.299f * r + 0.587f * g + 0.114f * bl) / b;   // কাগজ ≈ ১, লেখা < ১
                float v;
                if (mode == 2) v = smooth((l - 0.50f) / 0.30f);
                else v = Math.max(0f, Math.min(1f, (l - 0.30f) / 0.62f));
                int gg = Math.round(v * 255f);
                px[i] = 0xFF000000 | (gg << 16) | (gg << 8) | gg;
            }
        }
        bg.recycle();
        bgSmall.recycle();
        small.recycle();
        return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888);
    }

    /** কাগজ সাদা, কালো বিন্দু একটু ওপরে টেনে নিয়ে কনট্রাস্ট */
    static int lv(float v) {
        float t = (v - 25f) / (235f - 25f);
        return Math.round(Math.max(0f, Math.min(1f, t)) * 255f);
    }

    static float smooth(float t) {
        t = Math.max(0f, Math.min(1f, t));
        return t * t * (3f - 2f * t);
    }

    // ---------- পাতা ----------
    void addPage() {
        if (filtered == null) return;
        pageJpgs.add(PdfMaker.jpeg(filtered, 90));
        warped = null;
        filtered = null;
        preview.setImageBitmap(null);
        previewCard.setVisibility(View.GONE);
        refreshPages();
        if (!queue.isEmpty()) nextFromQueue();
        else sv.post(() -> sv.smoothScrollTo(0, pagesCard.getTop()));
    }

    void refreshPages() {
        pagesList.removeAllViews();
        pagesCard.setVisibility(pageJpgs.isEmpty() ? View.GONE : View.VISIBLE);
        pagesTitle.setText("📄 পাতা (" + pageJpgs.size() + "টি)");
        for (int i = 0; i < pageJpgs.size(); i++) {
            final int idx = i;
            LinearLayout row = new LinearLayout(this);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, dp(4), 0, dp(4));
            ImageView iv = new ImageView(this);
            iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
            iv.setBackground(rounded(0x22FFFFFF, 0x66FFFFFF, 1, 8));
            byte[] j = pageJpgs.get(i);
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inSampleSize = 4;
            iv.setImageBitmap(BitmapFactory.decodeByteArray(j, 0, j.length, o));
            row.addView(iv, new LinearLayout.LayoutParams(dp(70), dp(90)));
            TextView t = body("  পাতা " + (i + 1), 14);
            row.addView(t, new LinearLayout.LayoutParams(0, -2, 1f));
            TextView up = mini("↑"), dn = mini("↓"), rm = mini("✕");
            up.setOnClickListener(v -> { if (idx > 0) { pageJpgs.add(idx - 1, pageJpgs.remove(idx)); refreshPages(); } });
            dn.setOnClickListener(v -> { if (idx < pageJpgs.size() - 1) { pageJpgs.add(idx + 1, pageJpgs.remove(idx)); refreshPages(); } });
            rm.setOnClickListener(v -> { pageJpgs.remove(idx); refreshPages(); });
            row.addView(up);
            row.addView(dn);
            row.addView(rm);
            pagesList.addView(row);
        }
    }

    static int[] dimsOf(byte[] j) {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(j, 0, j.length, o);
        return new int[]{o.outWidth, o.outHeight};
    }

    // ---------- সেভ ----------
    void savePdf() {
        if (pageJpgs.isEmpty()) { toast("আগে পাতা যোগ করো"); return; }
        long kb = 0;
        try { kb = Long.parseLong(sizeBox.getText().toString().trim()); } catch (Exception ignored) { }
        final long target = kb * 1024;
        final List<byte[]> src = new ArrayList<>(pageJpgs);
        status.setText("PDF বানানো হচ্ছে…");
        new Thread(() -> {
            Uri uri = null;
            String msg;
            try {
                int n = src.size();
                long left = target > 0 ? Math.max(2000L * n, target - 1500) : 0;
                int pl = n;
                List<byte[]> outJ = new ArrayList<>();
                List<int[]> dims = new ArrayList<>();
                for (int i = 0; i < n; i++) {
                    byte[] j = src.get(i);
                    if (left > 0) {
                        long per = Math.max(2000L, left / Math.max(1, pl));
                        if (j.length > per) {
                            Bitmap b = BitmapFactory.decodeByteArray(j, 0, j.length);
                            j = PdfMaker.fit(b, per, 25);
                            b.recycle();
                        }
                        left -= j.length;
                        pl--;
                    }
                    outJ.add(j);
                    dims.add(dimsOf(j));
                }
                byte[] pdf = PdfMaker.buildPdf(outJ, dims);
                uri = saveDownload("Scan_" + System.currentTimeMillis() + ".pdf", "application/pdf", pdf);
                msg = uri != null ? "সেভ হয়েছে: Download/Converter (" + (pdf.length / 1024) + " KB)" : "সেভ করা যায়নি";
            } catch (Throwable t) {
                msg = "PDF বানানো যায়নি";
            }
            final String m = msg;
            final Uri u = uri;
            runOnUiThread(() -> {
                status.setText(m);
                if (u != null) { lastUri = u; lastMime = "application/pdf"; }
                toast(m);
            });
        }).start();
    }

    void saveJpgs() {
        if (pageJpgs.isEmpty()) { toast("আগে পাতা যোগ করো"); return; }
        final List<byte[]> src = new ArrayList<>(pageJpgs);
        status.setText("JPG সেভ হচ্ছে…");
        new Thread(() -> {
            int ok = 0;
            Uri last = null;
            long ts = System.currentTimeMillis();
            for (int i = 0; i < src.size(); i++) {
                Uri u = saveDownload("Scan_" + ts + "_" + (i + 1) + ".jpg", "image/jpeg", src.get(i));
                if (u != null) { ok++; last = u; }
            }
            final int n = ok;
            final Uri lu = last;
            runOnUiThread(() -> {
                String m = n > 0 ? n + "টি JPG সেভ হয়েছে: Download/Converter" : "সেভ করা যায়নি";
                status.setText(m);
                if (lu != null) { lastUri = lu; lastMime = "image/jpeg"; }
                toast(m);
            });
        }).start();
    }
}
