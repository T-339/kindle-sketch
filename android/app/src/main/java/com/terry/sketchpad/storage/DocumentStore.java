package com.terry.sketchpad.storage;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

import com.terry.sketchpad.engine.Document;
import com.terry.sketchpad.engine.Layer;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

/**
 * The app's own file format: a zip with document.json and one PNG per layer.
 *
 * A save never touches the last good file until the new one is safely on the
 * flash storage, so losing power halfway costs at most the newest strokes.
 */
public final class DocumentStore {
    private static final int FORMAT = 1;
    private static final int MAX_SIDE = 4096;

    private DocumentStore() {
    }

    /**
     * A drawing as it was at one moment, ready to be written by another thread
     * while drawing goes on. Only layers changed since the last save are copied
     * and compressed again; for the others the PNG from last time is reused.
     */
    public static final class Snapshot {
        private static final class Part {
            Layer layer;
            int version;
            byte[] png;
            Bitmap copy;        // set when png is not known yet
        }

        private final String description;
        private final List<Part> parts = new ArrayList<Part>();
        private Bitmap small;

        /** Call on the thread that draws. */
        public Snapshot(Document d) throws IOException {
            description = describe(d);
            try {
                for (Layer layer : d.layers) {
                    Part p = new Part();
                    p.layer = layer;
                    p.version = layer.version();
                    p.png = layer.savedPng();
                    parts.add(p);
                    if (p.png == null) {
                        p.copy = layer.bitmap.copy(Bitmap.Config.ARGB_8888, false);
                        if (p.copy == null) {
                            throw new OutOfMemoryError("no room to copy a layer");
                        }
                    }
                }
                small = d.thumbnail();
            } catch (OutOfMemoryError e) {
                release();
                throw e;
            }
        }

        /** Layers that had to be copied. */
        public int changedLayers() {
            int n = 0;
            for (Part p : parts) {
                n += p.copy != null ? 1 : 0;
            }
            return n;
        }

        private void release() {
            for (Part p : parts) {
                if (p.copy != null) {
                    p.copy.recycle();
                    p.copy = null;
                }
            }
            if (small != null) {
                small.recycle();
                small = null;
            }
        }

        /** Writes the file. Can be called once. */
        public void write(File file) throws IOException {
            try {
                for (Part p : parts) {
                    if (p.copy != null) {
                        ByteArrayOutputStream out = new ByteArrayOutputStream(65536);
                        if (!p.copy.compress(Bitmap.CompressFormat.PNG, 100, out)) {
                            throw new IOException("could not compress a layer");
                        }
                        p.png = out.toByteArray();
                        p.copy.recycle();
                        p.copy = null;
                        p.layer.setSavedPng(p.version, p.png);
                    }
                }
                writeZip(file);
                writeThumbnail(thumbnailOf(file));
            } finally {
                release();
            }
        }

        /** For the gallery only, so failing here does no harm. */
        private void writeThumbnail(File file) {
            try {
                FileOutputStream out = new FileOutputStream(file);
                try {
                    small.compress(Bitmap.CompressFormat.JPEG, 90, out);
                } finally {
                    out.close();
                }
            } catch (IOException e) {
                file.delete();
            }
        }

        private void writeZip(File file) throws IOException {
            File temporary = new File(file.getPath() + ".tmp");
            FileOutputStream raw = new FileOutputStream(temporary);
            try {
                ZipOutputStream zip = new ZipOutputStream(new BufferedOutputStream(raw, 32768));
                zip.setLevel(1);        // the PNGs are compressed already
                zip.putNextEntry(new ZipEntry("document.json"));
                zip.write(description.getBytes("UTF-8"));
                zip.closeEntry();
                for (int i = 0; i < parts.size(); i++) {
                    zip.putNextEntry(new ZipEntry("layers/" + i + ".png"));
                    zip.write(parts.get(i).png);
                    zip.closeEntry();
                }
                zip.finish();
                zip.flush();
                raw.getFD().sync();
            } finally {
                raw.close();
            }
            replace(file, temporary);
        }
    }

    public static void save(Document d, File file) throws IOException {
        new Snapshot(d).write(file);
    }

    private static void replace(File file, File temporary) throws IOException {
        File backup = backupOf(file);
        if (file.exists() && !file.renameTo(backup)) {
            throw new IOException("could not keep a backup");
        }
        if (!temporary.renameTo(file)) {
            backup.renameTo(file);
            throw new IOException("could not finish saving");
        }
    }

    private static File backupOf(File file) {
        return new File(file.getPath() + ".bak");
    }

    public static File thumbnailOf(File file) {
        return new File(file.getPath().replaceAll("\\.sketch$", "") + ".jpg");
    }

    /** Deletes a drawing and all that belongs to it. */
    static void delete(File file) throws IOException {
        File[] all = {file, backupOf(file), thumbnailOf(file), new File(file.getPath() + ".tmp"),
                new File(file.getPath() + ".damaged")};
        for (File f : all) {
            if (f.exists() && !f.delete()) {
                throw new IOException("could not delete " + f.getName());
            }
        }
    }

    /** The backup goes first: until the last step the drawing is still found in the old place. */
    static void move(File from, File to) throws IOException {
        if (backupOf(from).exists() && !backupOf(from).renameTo(backupOf(to))
                || from.exists() && !from.renameTo(to)) {
            throw new IOException("could not move the drawing");
        }
    }

    public static boolean exists(File file) {
        return file.exists() || backupOf(file).exists();
    }

    /** Opens the file, or the previous save if the newest one is damaged. */
    public static Document load(File file) throws IOException {
        try {
            return read(file);
        } catch (IOException damaged) {
            if (backupOf(file).exists()) {
                Document d = read(backupOf(file));
                // Keep the damaged file for rescue; the next save would replace it.
                file.renameTo(new File(file.getPath() + ".damaged"));
                return d;
            }
            throw damaged;
        }
    }

    private static String describe(Document d) throws IOException {
        try {
            JSONArray layers = new JSONArray();
            for (int i = 0; i < d.layers.size(); i++) {
                Layer layer = d.layers.get(i);
                layers.put(new JSONObject().put("name", layer.name).put("opacity", layer.opacity)
                        .put("visible", layer.visible)
                        .put("locked", layer.locked).put("picture", layer.picture).put("file", "layers/" + i + ".png"));
            }
            return new JSONObject().put("format", FORMAT).put("width", d.width)
                    .put("height", d.height).put("paper", d.paper).put("active", d.active)
                    .put("created", d.created).put("modified", System.currentTimeMillis())
                    .put("layers", layers).toString();
        } catch (JSONException e) {
            throw new IOException("could not describe the drawing", e);
        }
    }

    private static Document read(File file) throws IOException {
        ZipFile zip = new ZipFile(file);
        try {
            JSONObject json = new JSONObject(new String(bytes(zip, "document.json"), "UTF-8"));
            if (json.getInt("format") > FORMAT) {
                throw new IOException("made by a newer version of the app");
            }
            Document d = new Document(json.getInt("width"), json.getInt("height"));
            if (d.width < 1 || d.height < 1 || d.width > MAX_SIDE || d.height > MAX_SIDE) {
                throw new IOException("bad size");
            }
            d.paper = json.getInt("paper");
            d.created = json.getLong("created");
            JSONArray layers = json.getJSONArray("layers");
            for (int i = 0; i < layers.length(); i++) {
                JSONObject l = layers.getJSONObject(i);
                byte[] png = bytes(zip, l.getString("file"));
                Layer layer = new Layer(picture(png, d), l.getString("name"));
                layer.setSavedPng(layer.version(), png);
                layer.opacity = (float) l.getDouble("opacity");
                layer.visible = l.getBoolean("visible");
                layer.locked = l.optBoolean("locked");
                layer.picture = l.optBoolean("picture");
                d.layers.add(layer);
            }
            if (d.layers.isEmpty()) {
                throw new IOException("no layers");
            }
            d.active = Math.max(0, Math.min(d.layers.size() - 1, json.getInt("active")));
            return d;
        } catch (JSONException e) {
            throw new IOException("damaged description", e);
        } finally {
            zip.close();
        }
    }

    private static Bitmap picture(byte[] png, Document d) throws IOException {
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inMutable = true;
        options.inScaled = false;
        options.inPreferredConfig = Bitmap.Config.ARGB_8888;
        Bitmap b = BitmapFactory.decodeByteArray(png, 0, png.length, options);
        if (b == null || b.getWidth() != d.width || b.getHeight() != d.height) {
            throw new IOException("damaged layer");
        }
        if (!b.isMutable() || b.getConfig() != Bitmap.Config.ARGB_8888) {
            b = b.copy(Bitmap.Config.ARGB_8888, true);
        }
        b.setHasAlpha(true);    // a full layer decodes as opaque, which stops the eraser
        return b;
    }

    private static byte[] bytes(ZipFile zip, String name) throws IOException {
        ZipEntry entry = zip.getEntry(name);
        if (entry == null) {
            throw new IOException("missing " + name);
        }
        InputStream in = zip.getInputStream(entry);
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream(Math.max(1024, (int) entry.getSize()));
            byte[] buffer = new byte[16384];
            int n;
            while ((n = in.read(buffer)) > 0) {
                out.write(buffer, 0, n);
            }
            return out.toByteArray();
        } finally {
            in.close();
        }
    }
}
