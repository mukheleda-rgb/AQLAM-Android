package com.aqlam.openwithfixture;

import android.app.Activity;
import android.content.ClipData;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.widget.TextView;

/** Runs as a separate app and sends the same typed intent and transient grant as a file manager. */
public class FilesActivity extends Activity {
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        TextView view = new TextView(this);
        view.setText("Open-with fixture origin");
        view.setGravity(android.view.Gravity.CENTER);
        setContentView(view);
        if (state != null) return;
        String mode = getIntent().getStringExtra("mode");
        if (mode == null) return;
        Uri uri = Uri.parse("content://com.aqlam.openwithfixture.files/" + mode);
        Intent viewBook = new Intent(Intent.ACTION_VIEW)
                .setPackage("com.aqlam.reader")
                .setDataAndType(uri, mode.equals("text") ? "text/plain" : "application/pdf");
        if (!mode.equals("nogrant")) {
            viewBook.setClipData(ClipData.newRawUri("Synthetic book", uri));
            viewBook.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        }
        startActivity(viewBook);
    }
}
