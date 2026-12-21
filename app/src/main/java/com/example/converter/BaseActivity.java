package com.example.converter;

import android.app.Activity;
import android.content.ContentValues;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.os.Environment;
import android.provider.MediaStore;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.OutputStream;
import java.util.function.IntConsumer;

/** স্ক্যান / PDF টুলস ট্যাবের কমন UI ও সেভ হেল্পার (Converter-এর স্টাইলের সাথে মেলানো) */
abstract class BaseActivity extends Activity {
    static final int ACCENT = 0xFFFFD166;

    ScrollView sv;
    LinearLayout root;

    /** ব্যাকগ্রাউন্ড + ট্যাব বার + টাইটেল সহ স্ক্রিন বানায়; কার্ডগুলো root-এ যোগ করতে হবে */
    void buildScreen(int tab, String title, String subtitle) {
        if (getActionBar() != null) getActionBar().hide();
        getWindow().setStatusBarColor(0xFF1A1446);
        getWindow().setNavigationBarColor(0xFF0B3A8C);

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
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(20), dp(16), dp(28));
        sv.addView(root);
        frame.addView(sv, new FrameLayout.LayoutParams(-1, -1));

        root.addView(TabBar.make(this, tab));
        TextView t = new TextView(this);
        t.setText(title);
        t.setTextSize(28);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setTextColor(Color.WHITE);
        root.addView(t);
        TextView s = body(subtitle, 13);
        s.setPadding(0, 0, 0, dp(16));
        root.addView(s);
        setContentView(frame);
    }

    // ---------- সেভ / শেয়ার ----------
    /** Download/Converter-এ ফাইল সেভ করে; সফল হলে Uri, না হলে null */
    Uri saveDownload(String name, String mime, byte[] data) {
        try {
            ContentValues v = new ContentValues();
            v.put(MediaStore.Downloads.DISPLAY_NAME, name);
            v.put(MediaStore.Downloads.MIME_TYPE, mime);
            v.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/Converter");
            Uri uri = getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
            if (uri == null) return null;
            try (OutputStream os = getContentResolver().openOutputStream(uri)) {
                if (os == null) return null;
                os.write(data);
            }
            return uri;
        } catch (Exception e) {
            return null;
        }
    }

    void share(Uri uri, String mime) {
        if (uri == null) { toast("আগে সেভ করো, তারপর শেয়ার"); return; }
        try {
            Intent it = new Intent(Intent.ACTION_SEND);
            it.setType(mime);
            it.putExtra(Intent.EXTRA_STREAM, uri);
            it.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(Intent.createChooser(it, "শেয়ার করো"));
        } catch (Exception e) {
            toast("শেয়ার করা যায়নি");
        }
    }

    void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_LONG).show(); }

    // ---------- UI helper ----------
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

    /** পাশাপাশি ছোট ছোট বোতাম (গ্রিডের সারির জন্য) */
    TextView mini(String t) {
        TextView v = new TextView(this);
        v.setText(t);
        v.setTextSize(17);
        v.setTextColor(Color.WHITE);
        v.setGravity(Gravity.CENTER);
        v.setBackground(rounded(0x44FFFFFF, 0x66FFFFFF, 1, 12));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(46), dp(40));
        lp.rightMargin = dp(6);
        v.setLayoutParams(lp);
        return v;
    }

    /** একাধিক অপশনের টগল সারি */
    LinearLayout chips(String[] labels, int sel, IntConsumer cb) {
        LinearLayout row = new LinearLayout(this);
        row.setPadding(dp(4), dp(4), dp(4), dp(4));
        row.setBackground(rounded(0x30FFFFFF, 0x66FFFFFF, 1, 18));
        final TextView[] t = new TextView[labels.length];
        for (int i = 0; i < labels.length; i++) {
            final int idx = i;
            TextView v = new TextView(this);
            v.setText(labels[i]);
            v.setGravity(Gravity.CENTER);
            v.setTextSize(13);
            v.setTypeface(Typeface.DEFAULT_BOLD);
            v.setPadding(dp(2), dp(10), dp(2), dp(10));
            t[i] = v;
            v.setOnClickListener(x -> { paintChips(t, idx); cb.accept(idx); });
            row.addView(v, new LinearLayout.LayoutParams(0, -2, 1f));
        }
        paintChips(t, sel);
        return row;
    }

    void paintChips(TextView[] t, int sel) {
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
