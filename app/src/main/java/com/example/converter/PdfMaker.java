package com.example.converter;

import android.graphics.Bitmap;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;

/** JPEG সাইজ-ফিট ও সরল PDF বানানোর হেল্পার (স্ক্যান / PDF টুলসের জন্য) */
final class PdfMaker {
    private PdfMaker() { }

    static byte[] jpeg(Bitmap b, int q) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        b.compress(Bitmap.CompressFormat.JPEG, q, o);
        return o.toByteArray();
    }

    /** আধা আধা করে নামিয়ে ছোট করে — লেখা ধারালো থাকে */
    static Bitmap scaleDown(Bitmap src, int nw, int nh) {
        Bitmap cur = src;
        while (cur.getWidth() / 2 >= nw && cur.getHeight() / 2 >= nh) {
            Bitmap h = Bitmap.createScaledBitmap(cur, cur.getWidth() / 2, cur.getHeight() / 2, true);
            if (cur != src) cur.recycle();
            cur = h;
        }
        if (cur.getWidth() == nw && cur.getHeight() == nh) return cur;
        Bitmap r = Bitmap.createScaledBitmap(cur, nw, nh, true);
        if (cur != src) cur.recycle();
        return r;
    }

    private static byte[] bestQuality(Bitmap bmp, long target, int lo, int hi) {
        byte[] best = null;
        while (lo <= hi) {
            int mid = (lo + hi) / 2;
            byte[] t = jpeg(bmp, mid);
            if (t.length <= target) { best = t; lo = mid + 1; } else hi = mid - 1;
        }
        return best;
    }

    /** target বাইটের মধ্যে JPEG; quality qmin-এর নিচে নামার আগে pixel কমায় */
    static byte[] fit(Bitmap src, long target, int qmin) {
        byte[] first = jpeg(src, 90);
        if (target <= 0 || first.length <= target) return first;
        Bitmap bmp = src;
        boolean own = false;
        double scale = 1.0;
        try {
            for (int i = 0; i < 14; i++) {
                byte[] best = bestQuality(bmp, target, qmin, 90);
                if (best != null) return best;
                byte[] atMin = jpeg(bmp, qmin);
                double f = Math.sqrt((double) target / Math.max(1, atMin.length)) * 0.96;
                if (f > 0.92) f = 0.92;
                if (f < 0.5) f = 0.5;
                scale *= f;
                int nw = (int) Math.round(src.getWidth() * scale), nh = (int) Math.round(src.getHeight() * scale);
                if (nw < 32 || nh < 32) break;
                Bitmap n = scaleDown(src, nw, nh);
                if (own) bmp.recycle();
                bmp = n;
                own = true;
            }
            byte[] best = bestQuality(bmp, target, 5, qmin - 1);
            return best != null ? best : jpeg(bmp, 5);
        } finally {
            if (own) bmp.recycle();
        }
    }

    private static void w(ByteArrayOutputStream o, String s) throws IOException {
        o.write(s.getBytes(StandardCharsets.ISO_8859_1));
    }

    /** প্রতিটা JPEG একটা পাতা; পাতার প্রস্থ 595pt, উচ্চতা ছবির অনুপাতে */
    static byte[] buildPdf(List<byte[]> jpgs, List<int[]> dims) throws IOException {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        int n = jpgs.size();
        int[] off = new int[3 + 3 * n];
        w(o, "%PDF-1.4\n");
        off[1] = o.size();
        w(o, "1 0 obj\n<< /Type /Catalog /Pages 2 0 R >>\nendobj\n");
        off[2] = o.size();
        StringBuilder kids = new StringBuilder();
        for (int i = 0; i < n; i++) kids.append(3 + 3 * i).append(" 0 R ");
        w(o, "2 0 obj\n<< /Type /Pages /Kids [" + kids + "] /Count " + n + " >>\nendobj\n");
        for (int i = 0; i < n; i++) {
            int[] d = dims.get(i);
            float pw = 595f, ph = 595f * d[1] / d[0];
            int pg = 3 + 3 * i, ct = pg + 1, im = pg + 2;
            off[pg] = o.size();
            w(o, String.format(Locale.US, "%d 0 obj\n<< /Type /Page /Parent 2 0 R /MediaBox [0 0 %.2f %.2f] /Resources << /XObject << /Im0 %d 0 R >> >> /Contents %d 0 R >>\nendobj\n", pg, pw, ph, im, ct));
            String cs = String.format(Locale.US, "q %.2f 0 0 %.2f 0 0 cm /Im0 Do Q", pw, ph);
            off[ct] = o.size();
            w(o, ct + " 0 obj\n<< /Length " + cs.length() + " >>\nstream\n" + cs + "\nendstream\nendobj\n");
            off[im] = o.size();
            byte[] j = jpgs.get(i);
            w(o, im + " 0 obj\n<< /Type /XObject /Subtype /Image /Width " + d[0] + " /Height " + d[1]
                    + " /ColorSpace /DeviceRGB /BitsPerComponent 8 /Filter /DCTDecode /Length " + j.length + " >>\nstream\n");
            o.write(j);
            w(o, "\nendstream\nendobj\n");
        }
        int xref = o.size();
        int cnt = 3 + 3 * n;
        w(o, "xref\n0 " + cnt + "\n0000000000 65535 f \n");
        for (int i = 1; i < cnt; i++) w(o, String.format(Locale.US, "%010d 00000 n \n", off[i]));
        w(o, "trailer\n<< /Size " + cnt + " /Root 1 0 R >>\nstartxref\n" + xref + "\n%%EOF\n");
        return o.toByteArray();
    }
}
