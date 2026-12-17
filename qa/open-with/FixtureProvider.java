package com.aqlam.openwithfixture;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.graphics.Paint;
import android.graphics.pdf.PdfDocument;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

public class FixtureProvider extends ContentProvider {
    @Override public boolean onCreate() { return true; }

    @Override public String getType(Uri uri) {
        return "text".equals(uri.getLastPathSegment()) ? "text/plain" : "application/pdf";
    }

    @Override public Cursor query(Uri uri, String[] fields, String sel, String[] args, String sort) {
        MatrixCursor cursor = new MatrixCursor(new String[]{"_display_name", "_size"});
        String mode = uri.getLastPathSegment();
        String title = "text".equals(mode) ? "Open With Text.txt"
                : "fake".equals(mode) ? "Not A Book.pdf" : "Open With PDF.pdf";
        cursor.addRow(new Object[]{title, null});
        return cursor;
    }

    @Override public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        if (!"r".equals(mode)) throw new FileNotFoundException();
        String kind = uri.getLastPathSegment();
        File file = new File(getContext().getCacheDir(), "book-" + kind);
        try (FileOutputStream stream = new FileOutputStream(file)) {
            if ("pdf".equals(kind)) {
                PdfDocument pdf = new PdfDocument();
                try {
                    PdfDocument.Page page = pdf.startPage(new PdfDocument.PageInfo.Builder(300, 440, 1).create());
                    Paint ink = new Paint();
                    ink.setTextSize(38);
                    page.getCanvas().drawText("QA PDF", 20, 100, ink);
                    pdf.finishPage(page);
                    pdf.writeTo(stream);
                } finally {
                    pdf.close();
                }
            } else {
                stream.write("AQLAM_OPEN_WITH_TEXT".getBytes(StandardCharsets.UTF_8));
            }
        } catch (IOException e) {
            throw new FileNotFoundException(e.toString());
        }
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY);
    }
    @Override public Uri insert(Uri uri, ContentValues values) { throw new UnsupportedOperationException(); }
    @Override public int delete(Uri uri, String s, String[] a) { throw new UnsupportedOperationException(); }
    @Override public int update(Uri uri, ContentValues v, String s, String[] a) {
        throw new UnsupportedOperationException();
    }
}
