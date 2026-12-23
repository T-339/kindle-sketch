package com.terry.sketchpad.storage;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import android.media.ExifInterface;
import android.net.Uri;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;

/** Reads a picture chosen by the user, upright and no larger than is useful. */
public final class PictureImporter {
    private static final int MAX_SIDE = 2048;

    private PictureImporter() {
    }

    public static Bitmap read(Context context, Uri source) throws IOException {
        // A copy, because Android 4.4 can read the camera's orientation only from a file.
        File copy = File.createTempFile("import", null, context.getCacheDir());
        try {
            InputStream in;
            try {
                in = context.getContentResolver().openInputStream(source);
            } catch (SecurityException e) {
                throw new IOException("the other app did not allow it", e);
            }
            if (in == null) {
                throw new IOException("the picture could not be opened");
            }
            FileOutputStream out = new FileOutputStream(copy);
            try {
                Library.pour(in, out);
            } finally {
                out.close();
            }
            return read(copy);
        } finally {
            copy.delete();
        }
    }

    static Bitmap read(File file) throws IOException {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(file.getPath(), o);
        if (o.outWidth < 1 || o.outHeight < 1) {
            throw new IOException("this is not a picture the tablet can read");
        }
        o.inJustDecodeBounds = false;
        o.inScaled = false;
        o.inPreferredConfig = Bitmap.Config.ARGB_8888;
        o.inSampleSize = 1;
        while (Math.max(o.outWidth, o.outHeight) / o.inSampleSize > MAX_SIDE) {
            o.inSampleSize *= 2;
        }
        for (int tries = 0; ; tries++) {
            try {
                Bitmap b = BitmapFactory.decodeFile(file.getPath(), o);
                if (b == null) {
                    throw new IOException("the picture is damaged");
                }
                return upright(b, orientation(file));
            } catch (OutOfMemoryError e) {
                if (tries == 2) {
                    throw new IOException("there is not enough memory for it", e);
                }
                o.inSampleSize *= 2;
            }
        }
    }

    private static int orientation(File file) {
        try {
            return new ExifInterface(file.getPath()).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL);
        } catch (IOException none) {
            return ExifInterface.ORIENTATION_NORMAL;
        }
    }

    static Bitmap upright(Bitmap b, int orientation) {
        Matrix m = new Matrix();
        switch (orientation) {
            case ExifInterface.ORIENTATION_FLIP_HORIZONTAL: m.setScale(-1, 1); break;
            case ExifInterface.ORIENTATION_ROTATE_180: m.setRotate(180); break;
            case ExifInterface.ORIENTATION_FLIP_VERTICAL: m.setScale(1, -1); break;
            case ExifInterface.ORIENTATION_TRANSPOSE: m.setRotate(90); m.postScale(-1, 1); break;
            case ExifInterface.ORIENTATION_ROTATE_90: m.setRotate(90); break;
            case ExifInterface.ORIENTATION_TRANSVERSE: m.setRotate(-90); m.postScale(-1, 1); break;
            case ExifInterface.ORIENTATION_ROTATE_270: m.setRotate(-90); break;
            default: return b;
        }
        Bitmap turned = Bitmap.createBitmap(b, 0, 0, b.getWidth(), b.getHeight(), m, false);
        if (turned != b) {
            b.recycle();
        }
        return turned;
    }
}
