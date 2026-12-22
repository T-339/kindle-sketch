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

    public static void save(Document d, File file) throws IOException {
        File temporary = new File(file.getPath() + ".tmp");
        FileOutputStream raw = new FileOutputStream(temporary);
        try {
            ZipOutputStream zip = new ZipOutputStream(new BufferedOutputStream(raw, 32768));
            zip.setLevel(1);        // the PNGs are compressed already
            zip.putNextEntry(new ZipEntry("document.json"));
            zip.write(describe(d).getBytes("UTF-8"));
            zip.closeEntry();
            for (int i = 0; i < d.layers.size(); i++) {
                zip.putNextEntry(new ZipEntry("layers/" + i + ".png"));
                if (!d.layers.get(i).bitmap.compress(Bitmap.CompressFormat.PNG, 100, zip)) {
                    throw new IOException("could not write layer " + i);
                }
                zip.closeEntry();
            }
            zip.finish();
            zip.flush();
            raw.getFD().sync();
        } finally {
            raw.close();
        }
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
                        .put("visible", layer.visible).put("file", "layers/" + i + ".png"));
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
                Layer layer = new Layer(picture(bytes(zip, l.getString("file")), d), l.getString("name"));
                layer.opacity = (float) l.getDouble("opacity");
                layer.visible = l.getBoolean("visible");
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
