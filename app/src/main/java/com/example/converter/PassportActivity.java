package com.example.converter;

import android.app.Activity;
import android.content.ContentValues;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ImageDecoder;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.pdf.PdfDocument;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.provider.MediaStore;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtSession;
import ai.onnxruntime.NodeInfo;
import ai.onnxruntime.TensorInfo;

import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.segmentation.Segmentation;
import com.google.mlkit.vision.segmentation.Segmenter;
import com.google.mlkit.vision.segmentation.selfie.SelfieSegmenterOptions;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.util.Collections;
import java.util.function.IntConsumer;

/** পাসপোর্ট সাইজ ফটো: ক্রপ + ব্যাকগ্রাউন্ড (সাদা / আকাশি) + একটা ফটো বা A4 শিট সেভ */
public class PassportActivity extends Activity {
    static final int ACCENT = 0xFFFFD166;
    static final int SKY = 0xFF87CEEB;
    // A4 @ 300 DPI
    static final int PAGE_W = 2480, PAGE_H = 3508, MARGIN = 59, GAP = 24;

    ScrollView sv;
    PassportCropView cropView;
    ImageView resultView;
    ProgressBar spin;
    TextView hint, tvCopies, status;
    LinearLayout resultCard;
    Button cropBtn;

    Bitmap source, cropped, finalPhoto;
    float[] mask;
    boolean is35 = true, sky = false;
    int copies = 21;
    Segmenter segmenter;
    OrtEnvironment ortEnv;       // ভালো মডেল (silueta, ONNX) — না চললে ML Kit
    OrtSession ortSession;
    boolean ortFailed;
    OrtSession hdSession;        // HD (AI upscale) মডেল
    boolean hdFailed;
    Bitmap hdPhoto;              // HD করা ছবি (থাকলে "১টা ফটো সেভ"-এ এটা যায়)
    Bitmap srcMask;           // পুরো ছবির mask (grayscale)
    boolean segRunning, segFailed, pendingCrop;
    int segGen = 0;
    int edge = 50;            // 0..100, কিনারা কতটা ভেতরে টানবে
    boolean online = false;
    boolean maskIsAlpha = false;
    Uri lastUri;          // সবশেষ সেভ করা ফাইল (শেয়ারের জন্য)
    String lastMime;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        if (getActionBar() != null) getActionBar().hide();
        getWindow().setStatusBarColor(0xFF1A1446);
        getWindow().setNavigationBarColor(0xFF0B3A8C);

        segmenter = Segmentation.getClient(new SelfieSegmenterOptions.Builder()
                .setDetectorMode(SelfieSegmenterOptions.SINGLE_IMAGE_MODE).build());
        online = false;   // remove.bg বন্ধ হয়ে গেছে, তাই সবসময় অফলাইন (ফোনে)

        FrameLayout frame = new FrameLayout(this);
        frame.setBackground(new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{0xFF1A1446, 0xFF5B1FA8, 0xFF0B6FD6}));
        FrameLayout.LayoutParams o1 = new FrameLayout.LayoutParams(dp(300), dp(300), Gravity.TOP | Gravity.END);
        o1.topMargin = dp(-40);
        o1.rightMargin = dp(-90);
        frame.addView(orb(0xFFFF4D8D, 300), o1);
        FrameLayout.LayoutParams o2 = new FrameLayout.LayoutParams(dp(320), dp(320), Gravity.CENTER_VERTICAL | Gravity.START);
        o2.leftMargin = dp(-140);
        frame.addView(orb(0xFF00E5FF, 320), o2);

        sv = new ScrollView(this);
        sv.setBackgroundColor(Color.TRANSPARENT);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(20), dp(16), dp(28));
        sv.addView(root);
        frame.addView(sv, new FrameLayout.LayoutParams(-1, -1));

        root.addView(TabBar.make(this, 1));

        TextView title = new TextView(this);
        title.setText("পাসপোর্ট ফটো");
        title.setTextSize(28);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(Color.WHITE);
        root.addView(title);
        TextView sub = body("ক্রপ • ব্যাকগ্রাউন্ড বদল • A4 শিট", 13);
        sub.setPadding(0, 0, 0, dp(16));
        root.addView(sub);

        // --- ছবি
        LinearLayout c1 = card();
        c1.addView(section("📷 ছবি"));
        Button pick = btn("ছবি বাছাই করো", 0xFF00C6FF, 0xFF0072FF);
        pick.setOnClickListener(v -> {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("image/*");
            startActivityForResult(i, 2);
        });
        c1.addView(pick);
        Button gallery = btn("🖼 গ্যালারি / অন্য অ্যাপ থেকে ছবি বাছাই করো", 0xFF11998E, 0xFF38EF7D);
        gallery.setOnClickListener(v -> {
            Intent g = new Intent(Intent.ACTION_GET_CONTENT);
            g.addCategory(Intent.CATEGORY_OPENABLE);
            g.setType("image/*");
            startActivityForResult(Intent.createChooser(g, "ছবি কোথা থেকে বাছবে?"), 2);
        });
        c1.addView(gallery);
        root.addView(c1);

        // --- সাইজ
        LinearLayout c2 = card();
        c2.addView(section("📐 পাসপোর্ট সাইজ"));
        c2.addView(seg("35×45 mm", "2×2 inch", 0, idx -> {
            is35 = (idx == 0);
            cropView.setAspect(photoW(), photoH());
            resultCard.setVisibility(View.GONE);
            clampCopies();
        }));
        root.addView(c2);

        // --- ক্রপ
        LinearLayout c3 = card();
        c3.addView(section("✂️ ক্রপ"));
        c3.addView(body("আঙুল দিয়ে ছবি সরাও, দুই আঙুলে জুম করো। মুখ ফ্রেমের মাঝে রাখো।", 12));
        FrameLayout box = new FrameLayout(this);
        box.setBackground(rounded(0xFF111111, 0x66FFFFFF, 1, 14));
        cropView = new PassportCropView(this);
        cropView.setAspect(photoW(), photoH());
        box.addView(cropView, new FrameLayout.LayoutParams(-1, -1));
        hint = body("আগে ছবি বাছাই করো", 14);
        box.addView(hint, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
        spin = new ProgressBar(this);
        spin.setVisibility(View.GONE);
        box.addView(spin, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(-1, dp(440));
        blp.topMargin = dp(10);
        c3.addView(box, blp);
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(-1, -2);
        mlp.topMargin = dp(10);
        c3.addView(body("ব্যাকগ্রাউন্ড ফোনেই আলাদা হবে — ইন্টারনেট বা key লাগবে না।", 12));
        cropBtn = btn("ক্রপ করো ➜ ব্যাকগ্রাউন্ড বদলাও", 0xFF8E2DE2, 0xFFE100FF);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(-1, -2);
        clp.topMargin = dp(10);
        cropBtn.setLayoutParams(clp);
        cropBtn.setOnClickListener(v -> onCrop());
        c3.addView(cropBtn);
        root.addView(c3);

        // --- রেজাল্ট
        resultCard = card();
        resultCard.setVisibility(View.GONE);
        resultCard.addView(section("✅ রেজাল্ট"));
        resultView = new ImageView(this);
        resultView.setScaleType(ImageView.ScaleType.FIT_CENTER);
        resultView.setBackground(rounded(0x22FFFFFF, 0x66FFFFFF, 1, 14));
        resultView.setPadding(dp(8), dp(8), dp(8), dp(8));
        resultCard.addView(resultView, new LinearLayout.LayoutParams(-1, dp(320)));

        TextView l1 = body("ব্যাকগ্রাউন্ড", 13);
        l1.setPadding(0, dp(12), 0, dp(6));
        resultCard.addView(l1);
        resultCard.addView(seg("সাদা (White)", "আকাশি (Sky Blue)", 0, idx -> {
            sky = (idx == 1);
            refreshResult();
        }));

        TextView l3 = body("কিনারা ঠিক করো — শুধু অফলাইন মোডে (দাগ থাকলে ডানে, চুল/কাঁধ কাটা গেলে বামে)", 12);
        l3.setPadding(0, dp(12), 0, dp(2));
        resultCard.addView(l3);
        SeekBar edgeBar = new SeekBar(this);
        edgeBar.setMax(100);
        edgeBar.setProgress(edge);
        edgeBar.setProgressTintList(ColorStateList.valueOf(ACCENT));
        edgeBar.setThumbTintList(ColorStateList.valueOf(ACCENT));
        edgeBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar sb, int p, boolean user) { }
            @Override public void onStartTrackingTouch(SeekBar sb) { }
            @Override public void onStopTrackingTouch(SeekBar sb) {
                edge = sb.getProgress();
                refreshResult();
            }
        });
        resultCard.addView(edgeBar);

        TextView l2 = body("A4 শিটে কপির সংখ্যা", 13);
        l2.setPadding(0, dp(12), 0, dp(6));
        resultCard.addView(l2);
        LinearLayout stepper = new LinearLayout(this);
        stepper.setGravity(Gravity.CENTER_VERTICAL);
        Button minus = btn("−", 0x33FFFFFF, 0x33FFFFFF);
        Button plus = btn("+", 0x33FFFFFF, 0x33FFFFFF);
        tvCopies = body("", 15);
        tvCopies.setGravity(Gravity.CENTER);
        minus.setOnClickListener(v -> { copies--; clampCopies(); });
        plus.setOnClickListener(v -> { copies++; clampCopies(); });
        stepper.addView(minus, new LinearLayout.LayoutParams(dp(64), -2));
        stepper.addView(tvCopies, new LinearLayout.LayoutParams(0, -2, 1f));
        stepper.addView(plus, new LinearLayout.LayoutParams(dp(64), -2));
        resultCard.addView(stepper);

        Button hdBtn = btn("✨ HD করো (AI upscale)", 0xFF7F00FF, 0xFFE100FF);
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(-1, -2);
        hlp.topMargin = dp(14);
        hdBtn.setLayoutParams(hlp);
        hdBtn.setOnClickListener(v -> doHd());
        resultCard.addView(hdBtn);
        TextView hdNote = body("HD করলে ছবি ৪ গুণ বড় ও পরিষ্কার হয়। শুধু \"১টা ফটো সেভ\"-এ HD ছবি যায়; A4 শিট নির্দিষ্ট মাপেই থাকে।", 12);
        hdNote.setPadding(0, dp(4), 0, 0);
        resultCard.addView(hdNote);

        // সারি ১: ১টা ফটো (JPG) | A4 শিট (JPG)
        LinearLayout saveRow = new LinearLayout(this);
        Button saveOne = btn("১টা ফটো সেভ", 0xFF11998E, 0xFF38EF7D);
        LinearLayout.LayoutParams s1 = new LinearLayout.LayoutParams(0, -2, 1f);
        s1.rightMargin = dp(6);
        saveOne.setLayoutParams(s1);
        saveOne.setOnClickListener(v -> saveOne());
        Button saveSheet = btn("A4 শিট (JPG)", 0xFFFF512F, 0xFFF09819);
        LinearLayout.LayoutParams s2 = new LinearLayout.LayoutParams(0, -2, 1f);
        s2.leftMargin = dp(6);
        saveSheet.setLayoutParams(s2);
        saveSheet.setOnClickListener(v -> saveSheet());
        saveRow.addView(saveOne);
        saveRow.addView(saveSheet);
        LinearLayout.LayoutParams srl = new LinearLayout.LayoutParams(-1, -2);
        srl.topMargin = dp(14);
        resultCard.addView(saveRow, srl);

        // সারি ২: A4 শিট (PDF) | শেয়ার
        LinearLayout saveRow2 = new LinearLayout(this);
        Button savePdfBtn = btn("A4 শিট (PDF)", 0xFF8E2DE2, 0xFFE100FF);
        LinearLayout.LayoutParams s3 = new LinearLayout.LayoutParams(0, -2, 1f);
        s3.rightMargin = dp(6);
        savePdfBtn.setLayoutParams(s3);
        savePdfBtn.setOnClickListener(v -> saveSheetPdf());
        Button shareBtn = btn("📤 শেয়ার", 0xFF00C6FF, 0xFF0072FF);
        LinearLayout.LayoutParams s4 = new LinearLayout.LayoutParams(0, -2, 1f);
        s4.leftMargin = dp(6);
        shareBtn.setLayoutParams(s4);
        shareBtn.setOnClickListener(v -> shareLast());
        saveRow2.addView(savePdfBtn);
        saveRow2.addView(shareBtn);
        LinearLayout.LayoutParams srl2 = new LinearLayout.LayoutParams(-1, -2);
        srl2.topMargin = dp(8);
        resultCard.addView(saveRow2, srl2);

        status = body("JPG: Pictures/PassportPhoto • PDF: Download/PassportPhoto", 12);
        status.setPadding(0, dp(8), 0, 0);
        resultCard.addView(status);
        root.addView(resultCard);

        clampCopies();
        setContentView(frame);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (segmenter != null) segmenter.close();
        try { if (ortSession != null) ortSession.close(); } catch (Exception ignored) { }
        try { if (hdSession != null) hdSession.close(); } catch (Exception ignored) { }
    }

    // ---------- সাইজ ----------
    int photoW() { return is35 ? 413 : 600; }   // 35 mm / 2 inch @300dpi
    int photoH() { return is35 ? 531 : 600; }   // 45 mm / 2 inch @300dpi
    int maxCols() { return (PAGE_W - 2 * MARGIN + GAP) / (photoW() + GAP); }
    int maxRows() { return (PAGE_H - 2 * MARGIN + GAP) / (photoH() + GAP); }
    int maxCopies() { return maxCols() * maxRows(); }

    void clampCopies() {
        int mx = maxCopies();
        copies = Math.max(1, Math.min(copies, mx));
        tvCopies.setText(copies + "  (সর্বোচ্চ " + mx + ")");
    }

    // ---------- ছবি লোড ----------
    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        if (req != 2 || res != RESULT_OK || data == null || data.getData() == null) return;
        loadImage(data.getData());
    }

    void loadImage(Uri uri) {
        try {
            ImageDecoder.Source src = ImageDecoder.createSource(getContentResolver(), uri);
            Bitmap bmp = ImageDecoder.decodeBitmap(src, (decoder, info, s) -> {
                decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
                int m = Math.max(info.getSize().getWidth(), info.getSize().getHeight());
                if (m > 2400) {
                    float f = 2400f / m;
                    decoder.setTargetSize(Math.round(info.getSize().getWidth() * f),
                            Math.round(info.getSize().getHeight() * f));
                }
            });
            source = bmp;
            cropView.setBitmap(bmp);
            cropView.setAspect(photoW(), photoH());
            hint.setVisibility(View.GONE);
            resultCard.setVisibility(View.GONE);
            srcMask = null;
            segFailed = false;
            segRunning = false;
            pendingCrop = false;
            segGen++;
            spin.setVisibility(View.GONE);
            if (!online) startSegmentation(bmp);
        } catch (Exception e) {
            toast("ছবি খোলা যায়নি");
        }
    }

    // ---------- ক্রপ + ব্যাকগ্রাউন্ড আলাদা ----------
    /** ছবি বাছাই করলেই পুরো ছবিতে ব্যাকগ্রাউন্ড আলাদা করা শুরু (মডেল পুরো মানুষটাকে দেখতে পায়, তাই ভালো হয়) */
    void startSegmentation(final Bitmap bmp) {
        srcMask = null;
        segFailed = false;
        segRunning = true;
        pendingCrop = false;
        final int gen = ++segGen;
        spin.setVisibility(View.VISIBLE);
        int m = Math.max(bmp.getWidth(), bmp.getHeight());
        final Bitmap small = (m > 1024)
                ? Bitmap.createScaledBitmap(bmp, Math.round(bmp.getWidth() * 1024f / m),
                        Math.round(bmp.getHeight() * 1024f / m), true)
                : bmp;
        // আগে ভালো মডেল (silueta); কোনো কারণে না চললে ML Kit
        new Thread(() -> {
            Bitmap om = null;
            try { om = onnxMask(small); } catch (Throwable t) { om = null; }
            final Bitmap fm = om;
            runOnUiThread(() -> {
                if (gen != segGen) return;
                if (fm != null) {
                    srcMask = fm;
                    segRunning = false;
                    spin.setVisibility(View.GONE);
                    if (pendingCrop) onCrop();
                } else {
                    runMlKit(small, gen);
                }
            });
        }).start();
    }

    /** silueta (U2-Net ছোট সংস্করণ) দিয়ে mask — কিনারা অনেক মসৃণ, চুলও ভালো আসে */
    synchronized Bitmap onnxMask(Bitmap small) {
        if (ortFailed) return null;
        try {
            if (ortSession == null) {
                byte[] model = readBytes(getAssets().open("silueta.onnx"));
                ortEnv = OrtEnvironment.getEnvironment();
                ortSession = ortEnv.createSession(model, new OrtSession.SessionOptions());
            }
            final int S = 320;
            Bitmap in = Bitmap.createScaledBitmap(small, S, S, true);
            int[] px = new int[S * S];
            in.getPixels(px, 0, S, 0, 0, S, S);
            float[] data = new float[3 * S * S];
            for (int i = 0; i < S * S; i++) {
                int c = px[i];
                data[i] = (Color.red(c) / 255f - 0.485f) / 0.229f;
                data[S * S + i] = (Color.green(c) / 255f - 0.456f) / 0.224f;
                data[2 * S * S + i] = (Color.blue(c) / 255f - 0.406f) / 0.225f;
            }
            String inName = ortSession.getInputNames().iterator().next();
            float[] m = new float[S * S];
            try (OnnxTensor t = OnnxTensor.createTensor(ortEnv, FloatBuffer.wrap(data), new long[]{1, 3, S, S});
                 OrtSession.Result res = ortSession.run(Collections.singletonMap(inName, t))) {
                float[][][][] o = (float[][][][]) res.get(0).getValue();
                for (int y = 0; y < S; y++) System.arraycopy(o[0][0][y], 0, m, y * S, S);
            }
            float mn = Float.MAX_VALUE, mx = -Float.MAX_VALUE;
            for (float v : m) { if (v < mn) mn = v; if (v > mx) mx = v; }
            float rg = Math.max(1e-6f, mx - mn);
            int[] gp = new int[S * S];
            for (int i = 0; i < S * S; i++) {
                int g = Math.round(Math.max(0f, Math.min(1f, (m[i] - mn) / rg)) * 255f);
                gp[i] = 0xFF000000 | (g << 16) | (g << 8) | g;
            }
            Bitmap mb = Bitmap.createBitmap(gp, S, S, Bitmap.Config.ARGB_8888);
            return Bitmap.createScaledBitmap(mb, small.getWidth(), small.getHeight(), true);
        } catch (Throwable t) {
            ortFailed = true;
            return null;
        }
    }

    void runMlKit(final Bitmap small, final int gen) {
        segmenter.process(InputImage.fromBitmap(small, 0))
                .addOnSuccessListener(mk -> {
                    if (gen != segGen) return;
                    ByteBuffer bb = mk.getBuffer();
                    bb.rewind();
                    FloatBuffer fb = bb.asFloatBuffer();
                    int mw = mk.getWidth(), mh = mk.getHeight();
                    int n = mw * mh;
                    float[] arr = new float[n];
                    fb.get(arr, 0, Math.min(n, fb.remaining()));
                    int[] px = new int[n];
                    for (int i = 0; i < n; i++) {
                        int g = Math.round(Math.max(0f, Math.min(1f, arr[i])) * 255f);
                        px[i] = 0xFF000000 | (g << 16) | (g << 8) | g;
                    }
                    srcMask = Bitmap.createBitmap(px, mw, mh, Bitmap.Config.ARGB_8888);
                    segRunning = false;
                    spin.setVisibility(View.GONE);
                    if (pendingCrop) onCrop();
                })
                .addOnFailureListener(e -> {
                    if (gen != segGen) return;
                    segFailed = true;
                    segRunning = false;
                    spin.setVisibility(View.GONE);
                    toast("ব্যাকগ্রাউন্ড আলাদা করা যায়নি, শুধু ক্রপ হবে");
                    if (pendingCrop) onCrop();
                });
    }

    void onCrop() {
        if (source == null) {
            toast("আগে ছবি বাছাই করো");
            return;
        }
        if (!segRunning && srcMask == null && !segFailed) {
            startSegmentation(source);
            pendingCrop = true;
            return;
        }
        if (segRunning) {
            pendingCrop = true;
            spin.setVisibility(View.VISIBLE);
            toast("একটু অপেক্ষা করো, ব্যাকগ্রাউন্ড বিশ্লেষণ চলছে");
            return;
        }
        pendingCrop = false;
        int w = photoW(), h = photoH();
        Bitmap bmp = cropView.getCrop(w, h);
        if (bmp == null) return;
        cropped = bmp;
        mask = null;
        maskIsAlpha = false;
        if (srcMask != null) {
            Bitmap mb = cropView.getCropOf(srcMask, w, h);
            if (mb != null) {
                int[] px = new int[w * h];
                mb.getPixels(px, 0, w, 0, 0, w, h);
                mask = new float[w * h];
                for (int i = 0; i < px.length; i++) mask[i] = ((px[i] >> 16) & 0xFF) / 255f;
                // মডেলের mask ছোট (২৫৬px) তাই কিনারা এবড়োখেবড়ো; আসল ছবির কিনারা ধরে মসৃণ করি
                mask = guidedRefine(cropped, mask, w, h);
            }
        }
        cropDone();
    }

    byte[] readBytes(InputStream is) throws Exception {
        if (is == null) return new byte[0];
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = is.read(buf)) > 0) bo.write(buf, 0, n);
        is.close();
        return bo.toByteArray();
    }

    void cropDone() {
        spin.setVisibility(View.GONE);
        cropBtn.setEnabled(true);
        refreshResult();
        resultCard.setVisibility(View.VISIBLE);
        clampCopies();
        sv.post(() -> sv.smoothScrollTo(0, resultCard.getTop()));
    }

    /** Guided filter: mask-এর কিনারা ছবির আসল কিনারা (চুল, কাঁধ) ধরে মসৃণ করে */
    float[] guidedRefine(Bitmap photo, float[] p, int w, int h) {
        int n = w * h;
        int[] px = new int[n];
        photo.getPixels(px, 0, w, 0, 0, w, h);
        float[] I = new float[n];
        for (int i = 0; i < n; i++) {
            int c = px[i];
            I[i] = (0.299f * Color.red(c) + 0.587f * Color.green(c) + 0.114f * Color.blue(c)) / 255f;
        }
        int r = Math.max(6, Math.round(Math.min(w, h) * 0.02f));
        float eps = 4e-4f;
        float[] mI = box(I, w, h, r);
        float[] mP = box(p, w, h, r);
        float[] ii = new float[n], ip = new float[n];
        for (int i = 0; i < n; i++) { ii[i] = I[i] * I[i]; ip[i] = I[i] * p[i]; }
        float[] mII = box(ii, w, h, r);
        float[] mIP = box(ip, w, h, r);
        float[] a = new float[n], b = new float[n];
        for (int i = 0; i < n; i++) {
            float var = mII[i] - mI[i] * mI[i];
            float cov = mIP[i] - mI[i] * mP[i];
            a[i] = cov / (var + eps);
            b[i] = mP[i] - a[i] * mI[i];
        }
        float[] mA = box(a, w, h, r);
        float[] mB = box(b, w, h, r);
        float[] out = new float[n];
        for (int i = 0; i < n; i++) {
            float v = mA[i] * I[i] + mB[i];
            out[i] = Math.max(0f, Math.min(1f, v));
        }
        return out;
    }

    /** box blur (গড়), কিনারায় সীমা ধরে */
    float[] box(float[] src, int w, int h, int r) {
        float[] tmp = new float[w * h];
        float[] out = new float[w * h];
        for (int y = 0; y < h; y++) {
            double sum = 0;
            int base = y * w;
            int lo = 0, hi = Math.min(r, w - 1);
            for (int x = lo; x <= hi; x++) sum += src[base + x];
            for (int x = 0; x < w; x++) {
                int a = Math.max(0, x - r), z = Math.min(w - 1, x + r);
                tmp[base + x] = (float) (sum / (z - a + 1));
                if (x + r + 1 <= w - 1) sum += src[base + x + r + 1];
                if (x - r >= 0) sum -= src[base + x - r];
            }
        }
        for (int x = 0; x < w; x++) {
            double sum = 0;
            int hi = Math.min(r, h - 1);
            for (int y = 0; y <= hi; y++) sum += tmp[y * w + x];
            for (int y = 0; y < h; y++) {
                int a = Math.max(0, y - r), z = Math.min(h - 1, y + r);
                out[y * w + x] = (float) (sum / (z - a + 1));
                if (y + r + 1 <= h - 1) sum += tmp[(y + r + 1) * w + x];
                if (y - r >= 0) sum -= tmp[(y - r) * w + x];
            }
        }
        return out;
    }

    float[] resizeMask(float[] src, int sw, int sh, int dw, int dh) {
        if (sw == dw && sh == dh) return src;
        float[] out = new float[dw * dh];
        for (int y = 0; y < dh; y++) {
            int sy = Math.min(y * sh / dh, sh - 1);
            for (int x = 0; x < dw; x++) {
                int sx = Math.min(x * sw / dw, sw - 1);
                out[y * dw + x] = src[sy * sw + sx];
            }
        }
        return out;
    }

    void refreshResult() {
        if (cropped == null) return;
        hdPhoto = null;
        finalPhoto = (mask == null) ? cropped : composite(cropped, mask, sky ? SKY : Color.WHITE);
        resultView.setImageBitmap(finalPhoto);
    }

    Bitmap composite(Bitmap fg, float[] mk, int bg) {
        int w = fg.getWidth(), h = fg.getHeight();
        int n = w * h;
        int[] px = new int[n];
        fg.getPixels(px, 0, w, 0, 0, w, h);
        int br = Color.red(bg), bgG = Color.green(bg), bb = Color.blue(bg);
        float lo = 0.2f + 0.6f * edge / 100f;
        float[] al = new float[n];
        float[] outside = new float[n];
        for (int i = 0; i < n; i++) {
            float a = maskIsAlpha ? mk[i] : (mk[i] - lo) / 0.3f;
            a = Math.max(0f, Math.min(1f, a));
            if (!maskIsAlpha) a = a * a * (3f - 2f * a);   // কিনারা একটু মসৃণ
            al[i] = a;
            outside[i] = 1f - a;
        }
        // কিনারার হলদে/পুরনো ব্যাকগ্রাউন্ডের রঙ সরাই: কিনারার পিক্সেলে ভেতরের (চুল/কাঁধ/মুখ) রঙ বসাই
        float[] near = box(outside, w, h, 6);
        float[] deepOut = box(outside, w, h, 10);
        float[] deep = new float[n];
        for (int i = 0; i < n; i++) deep[i] = deepOut[i] < 0.003f ? 1f : 0f;
        float[] den = box(deep, w, h, 16);
        float[][] fc = new float[3][];
        for (int k = 0; k < 3; k++) {
            float[] v = new float[n];
            int sh = 16 - 8 * k;                 // R=16, G=8, B=0
            for (int i = 0; i < n; i++) v[i] = ((px[i] >> sh) & 0xFF) * deep[i];
            fc[k] = box(v, w, h, 16);
        }
        for (int i = 0; i < n; i++) {
            int p = px[i];
            float a = al[i];
            float t = Math.min(1f, near[i] * 6f);
            float d = den[i];
            float[] c = {Color.red(p), Color.green(p), Color.blue(p)};
            if (t > 0f && d > 0.01f) {
                float fr = fc[0][i] / d, fgc = fc[1][i] / d, fb = fc[2][i] / d;
                // ভেতরটা গাঢ় (চুল) হলে কিনারা আরও কালোর দিকে টানি, যে রঙই লেগে থাকুক
                float lum = 0.299f * fr + 0.587f * fgc + 0.114f * fb;
                float dk = (lum < 90f) ? 0.7f : 1f;
                c[0] = c[0] * (1f - t) + fr * dk * t;
                c[1] = c[1] * (1f - t) + fgc * dk * t;
                c[2] = c[2] * (1f - t) + fb * dk * t;
            }
            int r = Math.round(c[0] * a + br * (1f - a));
            int g = Math.round(c[1] * a + bgG * (1f - a));
            int bl = Math.round(c[2] * a + bb * (1f - a));
            px[i] = Color.rgb(Math.max(0, Math.min(255, r)), Math.max(0, Math.min(255, g)), Math.max(0, Math.min(255, bl)));
        }
        return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888);
    }

    // ---------- HD (AI upscale) ----------
    void doHd() {
        if (finalPhoto == null) return;
        final Bitmap p = finalPhoto;
        status.setText("HD করা হচ্ছে… একটু সময় লাগবে");
        new Thread(() -> {
            Bitmap r = null;
            try { r = aiUpscale(p); } catch (Throwable t) { r = null; }
            final boolean ai = r != null;
            if (r == null) {
                try { r = Bitmap.createScaledBitmap(p, p.getWidth() * 3, p.getHeight() * 3, true); }
                catch (Throwable t) { r = null; }
            }
            final Bitmap res = r;
            runOnUiThread(() -> {
                if (res == null) { status.setText("HD করা যায়নি"); return; }
                if (p != finalPhoto) return;   // এর মধ্যে ছবি বদলে গেছে
                hdPhoto = res;
                resultView.setImageBitmap(res);
                status.setText(ai ? "HD হয়েছে (" + res.getWidth() + "×" + res.getHeight() + ") — এখন \"১টা ফটো সেভ\" চাপো"
                        : "AI মডেল চলেনি, সাধারণ ৩x বড় করা হয়েছে (" + res.getWidth() + "×" + res.getHeight() + ")");
            });
        }).start();
    }

    /** Real-ESRGAN (compact) ONNX দিয়ে টাইল ধরে upscale। না চললে null */
    synchronized Bitmap aiUpscale(Bitmap src) {
        if (hdFailed) return null;
        try {
            OrtEnvironment env = OrtEnvironment.getEnvironment();
            if (hdSession == null) {
                byte[] model = readBytes(getAssets().open("hd.onnx"));
                hdSession = env.createSession(model, new OrtSession.SessionOptions());
            }
            String inName = hdSession.getInputNames().iterator().next();
            int T = 128;
            NodeInfo ni = hdSession.getInputInfo().get(inName);
            if (ni != null && ni.getInfo() instanceof TensorInfo) {
                long[] sh = ((TensorInfo) ni.getInfo()).getShape();
                if (sh.length == 4 && sh[2] > 0 && sh[3] > 0) {
                    if (sh[2] != sh[3]) throw new IllegalStateException("non-square input");
                    T = (int) sh[2];
                }
            }
            final int pad = Math.min(10, T / 4);
            final int C = T - 2 * pad;
            final int W = src.getWidth(), H = src.getHeight();
            int[] px = new int[W * H];
            src.getPixels(px, 0, W, 0, 0, W, H);
            int s = 0;
            int[] out = null;
            int OW = 0;
            for (int cy = 0; cy < H; cy += C) {
                for (int cx = 0; cx < W; cx += C) {
                    float[] data = new float[3 * T * T];
                    for (int ty = 0; ty < T; ty++) {
                        int sy = Math.max(0, Math.min(H - 1, cy - pad + ty));
                        for (int tx = 0; tx < T; tx++) {
                            int sx = Math.max(0, Math.min(W - 1, cx - pad + tx));
                            int c = px[sy * W + sx];
                            int i = ty * T + tx;
                            data[i] = Color.red(c) / 255f;
                            data[T * T + i] = Color.green(c) / 255f;
                            data[2 * T * T + i] = Color.blue(c) / 255f;
                        }
                    }
                    try (OnnxTensor t = OnnxTensor.createTensor(env, FloatBuffer.wrap(data), new long[]{1, 3, T, T});
                         OrtSession.Result res = hdSession.run(Collections.singletonMap(inName, t))) {
                        float[][][][] o = (float[][][][]) res.get(0).getValue();
                        if (out == null) {
                            s = o[0][0].length / T;
                            if (s < 1) throw new IllegalStateException("bad scale");
                            OW = W * s;
                            out = new int[OW * H * s];
                        }
                        int cw = Math.min(C, W - cx), ch = Math.min(C, H - cy);
                        for (int yy = 0; yy < ch * s; yy++) {
                            int oy = pad * s + yy;
                            int row = (cy * s + yy) * OW + cx * s;
                            for (int xx = 0; xx < cw * s; xx++) {
                                int ox = pad * s + xx;
                                int r = Math.round(Math.max(0f, Math.min(1f, o[0][0][oy][ox])) * 255f);
                                int g = Math.round(Math.max(0f, Math.min(1f, o[0][1][oy][ox])) * 255f);
                                int b = Math.round(Math.max(0f, Math.min(1f, o[0][2][oy][ox])) * 255f);
                                out[row + xx] = 0xFF000000 | (r << 16) | (g << 8) | b;
                            }
                        }
                    }
                }
            }
            if (out == null) return null;
            return Bitmap.createBitmap(out, OW, H * s, Bitmap.Config.ARGB_8888);
        } catch (Throwable t) {
            hdFailed = true;
            return null;
        }
    }

    // ---------- A4 শিট ----------
    Bitmap buildSheet(Bitmap photo, int n) {
        int w = photo.getWidth(), h = photo.getHeight();
        int rows = (int) Math.ceil(n / (float) maxCols());
        int cols = (int) Math.ceil(n / (float) rows);
        Bitmap sheet = Bitmap.createBitmap(PAGE_W, PAGE_H, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(sheet);
        c.drawColor(Color.WHITE);
        int totalW = cols * w + (cols - 1) * GAP;
        int totalH = rows * h + (rows - 1) * GAP;
        int x0 = (PAGE_W - totalW) / 2;
        int y0 = (PAGE_H - totalH) / 2;
        Paint line = new Paint();
        line.setColor(0xFFBBBBBB);
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeWidth(1f);
        for (int i = 0; i < n; i++) {
            int r = i / cols, col = i % cols;
            float x = x0 + col * (w + GAP);
            float y = y0 + r * (h + GAP);
            c.drawBitmap(photo, x, y, null);
            c.drawRect(x, y, x + w, y + h, line);   // কাটার দাগ
        }
        return sheet;
    }

    // ---------- সেভ ----------
    void saveOne() {
        if (finalPhoto == null) return;
        toastSaved(saveJpeg(hdPhoto != null ? hdPhoto : finalPhoto, "passport_" + System.currentTimeMillis()));
    }

    void saveSheet() {
        if (finalPhoto == null) return;
        clampCopies();
        final Bitmap p = finalPhoto;
        final int n = copies;
        status.setText("শিট বানানো হচ্ছে…");
        new Thread(() -> {
            boolean ok;
            try {
                Bitmap sheet = buildSheet(p, n);
                ok = saveJpeg(sheet, "passport_sheet_" + System.currentTimeMillis());
                sheet.recycle();
            } catch (Throwable t) {
                ok = false;
            }
            final boolean r = ok;
            runOnUiThread(() -> toastSaved(r));
        }).start();
    }

    void toastSaved(boolean ok) { toastSavedAt(ok, "Pictures/PassportPhoto"); }

    void toastSavedAt(boolean ok, String where) {
        status.setText(ok ? "সেভ হয়েছে: " + where + " (এখন শেয়ার করতে পারো)" : "সেভ করা যায়নি");
        toast(ok ? where + " ফোল্ডারে সেভ হয়েছে" : "সেভ করা যায়নি");
    }

    boolean saveJpeg(Bitmap bmp, String name) {
        try {
            ContentValues v = new ContentValues();
            v.put(MediaStore.Images.Media.DISPLAY_NAME, name + ".jpg");
            v.put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg");
            v.put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/PassportPhoto");
            Uri uri = getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, v);
            if (uri == null) return false;
            try (OutputStream os = getContentResolver().openOutputStream(uri)) {
                if (os == null) return false;
                bmp.compress(Bitmap.CompressFormat.JPEG, 100, os);
            }
            lastUri = uri;
            lastMime = "image/jpeg";
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    // ---------- PDF (A4, প্রিন্টে ঠিক মাপ আসে) ----------
    void saveSheetPdf() {
        if (finalPhoto == null) return;
        clampCopies();
        final Bitmap p = finalPhoto;
        final int n = copies;
        status.setText("PDF বানানো হচ্ছে…");
        new Thread(() -> {
            boolean ok;
            try {
                Bitmap sheet = buildSheet(p, n);
                ok = savePdf(sheet, "passport_sheet_" + System.currentTimeMillis());
                sheet.recycle();
            } catch (Throwable t) {
                ok = false;
            }
            final boolean r = ok;
            runOnUiThread(() -> toastSavedAt(r, "Download/PassportPhoto"));
        }).start();
    }

    boolean savePdf(Bitmap sheet, String name) {
        PdfDocument doc = new PdfDocument();
        try {
            // A4 = 595 x 842 pt; শিটের ছবি পুরো পাতায় বসে, তাই 100% প্রিন্টে ৩৫×৪৫ মিমি ঠিক থাকে
            PdfDocument.PageInfo info = new PdfDocument.PageInfo.Builder(595, 842, 1).create();
            PdfDocument.Page page = doc.startPage(info);
            Paint fp = new Paint(Paint.FILTER_BITMAP_FLAG);
            page.getCanvas().drawBitmap(sheet, null, new RectF(0, 0, 595, 842), fp);
            doc.finishPage(page);

            ContentValues v = new ContentValues();
            v.put(MediaStore.Downloads.DISPLAY_NAME, name + ".pdf");
            v.put(MediaStore.Downloads.MIME_TYPE, "application/pdf");
            v.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/PassportPhoto");
            Uri uri = getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
            if (uri == null) return false;
            try (OutputStream os = getContentResolver().openOutputStream(uri)) {
                if (os == null) return false;
                doc.writeTo(os);
            }
            lastUri = uri;
            lastMime = "application/pdf";
            return true;
        } catch (Exception e) {
            return false;
        } finally {
            doc.close();
        }
    }

    // ---------- শেয়ার (সবশেষ সেভ করা ফাইল) ----------
    void shareLast() {
        if (lastUri == null) {
            toast("আগে সেভ করো, তারপর শেয়ার");
            return;
        }
        try {
            Intent it = new Intent(Intent.ACTION_SEND);
            it.setType(lastMime == null ? "*/*" : lastMime);
            it.putExtra(Intent.EXTRA_STREAM, lastUri);
            it.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(Intent.createChooser(it, "শেয়ার করো"));
        } catch (Exception e) {
            toast("শেয়ার করা যায়নি");
        }
    }

    void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_LONG).show(); }

    // ---------- UI helper (Converter-এর স্টাইলের সাথে মেলানো) ----------
    int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    GradientDrawable rounded(int fill, int stroke, int strokeDp, int radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(dp(radiusDp));
        if (strokeDp > 0) g.setStroke(dp(strokeDp), stroke);
        return g;
    }

    View orb(int color, int sizeDp) {
        View v = new View(this);
        GradientDrawable g = new GradientDrawable();
        g.setGradientType(GradientDrawable.RADIAL_GRADIENT);
        g.setGradientRadius(dp(sizeDp) / 2f);
        g.setColors(new int[]{(color & 0x00FFFFFF) | 0xB0000000, color & 0x00FFFFFF});
        v.setBackground(g);
        return v;
    }

    LinearLayout card() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(dp(16), dp(14), dp(16), dp(16));
        c.setBackground(rounded(0x30FFFFFF, 0x66FFFFFF, 1, 22));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = dp(14);
        c.setLayoutParams(lp);
        return c;
    }

    TextView section(String t) {
        TextView v = new TextView(this);
        v.setText(t);
        v.setTextSize(15);
        v.setTypeface(Typeface.DEFAULT_BOLD);
        v.setTextColor(ACCENT);
        v.setPadding(0, 0, 0, dp(8));
        return v;
    }

    TextView body(String t, int sp) {
        TextView v = new TextView(this);
        v.setText(t);
        v.setTextSize(sp);
        v.setTextColor(0xDDFFFFFF);
        return v;
    }

    Button btn(String t, int c1, int c2) {
        Button b = new Button(this);
        b.setText(t);
        b.setAllCaps(false);
        b.setTextColor(Color.WHITE);
        b.setTextSize(15);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setStateListAnimator(null);
        b.setPadding(dp(12), dp(12), dp(12), dp(12));
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, new int[]{c1, c2});
        g.setCornerRadius(dp(16));
        g.setStroke(dp(1), 0x55FFFFFF);
        b.setBackground(new RippleDrawable(ColorStateList.valueOf(0x55FFFFFF), g, rounded(0xFFFFFFFF, 0, 0, 16)));
        return b;
    }

    /** দুই অপশনের টগল (segmented) */
    LinearLayout seg(String a, String b, int sel, IntConsumer cb) {
        LinearLayout row = new LinearLayout(this);
        row.setPadding(dp(4), dp(4), dp(4), dp(4));
        row.setBackground(rounded(0x30FFFFFF, 0x66FFFFFF, 1, 18));
        final TextView[] t = new TextView[2];
        String[] labels = {a, b};
        for (int i = 0; i < 2; i++) {
            final int idx = i;
            TextView v = new TextView(this);
            v.setText(labels[i]);
            v.setGravity(Gravity.CENTER);
            v.setTextSize(14);
            v.setTypeface(Typeface.DEFAULT_BOLD);
            v.setPadding(dp(6), dp(10), dp(6), dp(10));
            t[i] = v;
            v.setOnClickListener(x -> {
                paintSeg(t, idx);
                cb.accept(idx);
            });
            row.addView(v, new LinearLayout.LayoutParams(0, -2, 1f));
        }
        paintSeg(t, sel);
        return row;
    }

    void paintSeg(TextView[] t, int sel) {
        for (int i = 0; i < t.length; i++) {
            if (i == sel) {
                t[i].setBackground(rounded(ACCENT, 0, 0, 14));
                t[i].setTextColor(0xFF1A1446);
            } else {
                t[i].setBackground(null);
                t[i].setTextColor(Color.WHITE);
            }
        }
    }
}
