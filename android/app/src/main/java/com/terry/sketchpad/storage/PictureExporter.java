package com.terry.sketchpad.storage;

import android.content.Context;
import android.graphics.Bitmap;
import android.media.MediaScannerConnection;
import android.os.Environment;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** Saves finished pictures where the Gallery and a PC can see them. */
public final class PictureExporter {
    private PictureExporter() {
    }

    public static File exportPng(Context context, Bitmap picture) throws IOException {
        if (!Environment.MEDIA_MOUNTED.equals(Environment.getExternalStorageState())) {
            throw new IOException("the tablet's storage is not available; "
                    + "if it is plugged into a PC, unplug it and try again");
        }
        File folder = new File(Environment.getExternalStoragePublicDirectory(
                Environment.DIRECTORY_PICTURES), "Sketchbook");
        if (!folder.isDirectory() && !folder.mkdirs()) {
            throw new IOException("could not create the folder " + folder);
        }
        String base = "Sketch " + new SimpleDateFormat("yyyy-MM-dd HH.mm.ss", Locale.US).format(new Date());
        File file = new File(folder, base + ".png");
        for (int n = 2; file.exists(); n++) {
            file = new File(folder, base + " (" + n + ").png");
        }
        FileOutputStream out = new FileOutputStream(file);
        boolean done = false;
        try {
            done = picture.compress(Bitmap.CompressFormat.PNG, 100, out);
            out.getFD().sync();
        } finally {
            out.close();
            if (!done) {
                file.delete();
            }
        }
        if (!done) {
            throw new IOException("the picture could not be written");
        }
        MediaScannerConnection.scanFile(context.getApplicationContext(),
                new String[]{file.getPath()}, new String[]{"image/png"}, null);
        return file;
    }
}
