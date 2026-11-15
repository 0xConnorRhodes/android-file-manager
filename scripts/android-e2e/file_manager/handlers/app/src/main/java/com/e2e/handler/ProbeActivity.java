package com.e2e.handler;

import android.app.Activity;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.widget.TextView;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

public class ProbeActivity extends Activity {
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        TextView tv = new TextView(this);
        tv.setTextSize(22);
        Uri uri = getIntent().getData();
        String type = getIntent().getType();
        String read = "";
        try (InputStream in = getContentResolver().openInputStream(uri)) {
            byte[] buf = new byte[64];
            int n = in.read(buf);
            read = " readable, first " + n + " bytes: " + new String(buf, 0, Math.max(0, n), StandardCharsets.ISO_8859_1).replaceAll("[^\\x20-\\x7e]", ".");
        } catch (Exception e) {
            read = " UNREADABLE: " + e.getMessage();
        }
        tv.setText("OPENED-BY=" + getPackageName() + "\naction=" + getIntent().getAction()
            + "\ntype=" + type + "\ndata=" + uri + read);
        tv.setBackgroundColor(Color.WHITE);
        setContentView(tv);
    }
}
