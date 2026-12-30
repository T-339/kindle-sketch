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

    /** A new file named after the date, in Pictures/Sketchbook. */
    public static File exportPng(Context context, Bitmap picture) throws IOException {
        String base = "Sketch " + new SimpleDateFormat("yyyy-MM-dd HH.mm.ss", Locale.US).format(new Date());
        File folder = folder(null);
        File file = new File(folder, base + ".png");
        for (int n = 2; file.exists(); n++) {
            file = new File(folder, base + " (" + n + ").png");
        }
        write(context, picture, file);
        return file;
    }

    /** A new folder in Pictures/Sketchbook for the pages of one sketchbook. */
    public static File newFolder(String name) throws IOException {
        return folder(newFile(name, ""));
    }

    /** A name not used yet, in Pictures/Sketchbook. Does not create the file. */
    public static File newFile(String name, String ending) throws IOException {
        String safe = safe(name);
        File folder = folder(null);
        File result = new File(folder, safe + ending);
        for (int n = 2; result.exists(); n++) {
            result = new File(folder, safe + " (" + n + ")" + ending);
        }
        return result;
    }

    private static String safe(String name) {
        String s = name.replaceAll("[^\\p{L}\\p{N} _-]", "_").trim();
        return s.isEmpty() ? "Pages" : s;
    }

    /** Lets the Gallery know about a new file. */
    static void announce(Context context, File file, String type) {
        MediaScannerConnection.scanFile(context.getApplicationContext(),
                new String[]{file.getPath()}, new String[]{type}, null);
    }

    private static File folder(File inside) throws IOException {
        if (!Environment.MEDIA_MOUNTED.equals(Environment.getExternalStorageState())) {
            throw new IOException("the tablet's storage is not available; "
                    + "if it is plugged into a PC, unplug it and try again");
        }
        File folder = new File(Environment.getExternalStoragePublicDirectory(
                Environment.DIRECTORY_PICTURES), "Sketchbook");
        folder = inside == null ? folder : inside;
        if (!folder.isDirectory() && !folder.mkdirs()) {
            throw new IOException("could not create the folder " + folder);
        }
        return folder;
    }

    public static void write(Context context, Bitmap picture, File file) throws IOException {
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
        announce(context, file, "image/png");
    }
}
