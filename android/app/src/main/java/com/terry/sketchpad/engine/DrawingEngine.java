package com.terry.sketchpad.engine;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.Rect;

import java.util.ArrayList;
import java.util.List;

/**
 * Draws strokes and manages layers. Knows nothing about views or touch.
 *
 * A stroke is painted at full strength on a separate sheet and shown over its
 * layer. When it is finished the sheet is blended into the layer once, so a
 * see-through stroke does not get darker where it crosses itself.
 */
public final class DrawingEngine implements StrokeSmoother.Sink {
    private static final int TILE = UndoHistory.TILE;

    public final BrushBox brushes;
    public final ShapeBox shapes = new ShapeBox();
    private final StrokeSmoother smoother = new StrokeSmoother(0.8f);
    private final StrokePainter painter = new StrokePainter();
    private final PorterDuffXfermode rubOut = new PorterDuffXfermode(PorterDuff.Mode.DST_OUT);
    private final Paint blend = new Paint();
    private final Paint paper = new Paint();
    private final Paint wipe = new Paint();
    private final Rect dirty = new Rect();      // changed by the current call
    private final Rect piece = new Rect();
    private final int maxLayers;
    private final int undoBytes;

    private Document document;
    private UndoHistory history;
    private Bitmap sheet;                       // the stroke in progress; otherwise empty
    private Canvas sheetCanvas;
    private boolean[] touched;                  // squares of the sheet that were painted on
    private int columns;
    private Brush brush;                        // of the stroke in progress
    private boolean drawing;
    private Shape shape;                        // being pulled up instead of a free stroke, or null
    private final float[] from = new float[2], to = new float[2];
    private final Rect shapeArea = new Rect();  // all that the shape covers now
    private boolean shapeStale;                 // the sheet does not show its newest form yet
    private Bitmap ghost;                       // the page before, shown faintly; not part of the drawing
    private int changes;
    private Layer previewed;                    // shown differently for a while, but not changed
    private Bitmap preview;
    private final Matrix previewPlace = new Matrix();
    private boolean previewFine;

    public DrawingEngine(Document document, BrushBox brushes) {
        this(document, brushes, Runtime.getRuntime().maxMemory());
    }

    /** @param memory how much the app may use, which decides how many layers fit */
    DrawingEngine(Document document, BrushBox brushes, long memory) {
        this.brushes = brushes;
        wipe.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.CLEAR));
        long page = document.width * document.height * 4L;
        // Half for layers, less the sheet and a copy being saved. The rest is for undo and slack.
        maxLayers = (int) Math.max(3, Math.min(12, (memory / 2 - 2 * page) / page));
        undoBytes = (int) Math.min(24L << 20, memory / 6);
        setDocument(document);
    }

    public void setDocument(Document document) {
        this.document = document;
        history = new UndoHistory(undoBytes);
        drawing = false;
        setGhost(null);
        previewed = null;
        if (sheet == null || sheet.getWidth() != document.width || sheet.getHeight() != document.height) {
            sheet = document.sheet();
            sheetCanvas = new Canvas(sheet);
        }
        columns = (document.width + TILE - 1) / TILE;
        touched = new boolean[columns * ((document.height + TILE - 1) / TILE)];
    }

    /** Lets go of the drawing and its undo steps, to make room before the next one is opened. */
    public void close() {
        discard();
        Document none = new Document(document.width, document.height);
        none.layers.add(new Layer(sheet, ""));
        none.activeLayer().locked = true;
        setDocument(none);
    }

    public Document document() { return document; }
    public boolean isDrawing() { return drawing; }
    public boolean canUndo() { return history.canUndo(); }
    public boolean canRedo() { return history.canRedo(); }
    public int maxLayers() { return Math.max(maxLayers, document.layers.size()); }
    /** Rises with every change; used to know whether saving is needed. */
    public int changes() { return changes; }

    // ----- strokes; each method returns the page area to redraw -----

    /** Does nothing if the active layer is hidden or locked: ask isDrawing() afterwards. */
    public Rect begin(float x, float y) {
        if (drawing) {
            finishEarly();
        }
        dirty.setEmpty();
        Layer layer = document.activeLayer();
        if (!layer.visible || layer.locked) {
            return dirty;
        }
        brush = brushes.current().copy();       // changing settings must not affect this stroke
        history.begin(layer);
        drawing = true;
        shape = shapes.active() && !brushes.erasing() ? shapes.shape() : null;
        if (shape != null) {
            from[0] = x;
            from[1] = y;
            shapes.toGrid(from);
            shapeArea.setEmpty();
            pull(x, y);
            return dirty;
        }
        smoother.begin(x, y, brush.steadiness());
        painter.begin(sheetCanvas, brush, brushes.color(), x, y);
        painter.bounds(x, y, x, y, x, y, piece);
        touch(piece);
        return dirty;
    }

    public Rect move(float x, float y) {
        dirty.setEmpty();
        if (drawing && shape != null) {
            pull(x, y);
        } else if (drawing) {
            smoother.add(x, y, this);
        }
        return dirty;
    }

    public Rect finish(float x, float y) {
        dirty.setEmpty();
        if (drawing && shape != null) {
            pull(x, y);
            if (Math.hypot(to[0] - from[0], to[1] - from[1]) < 2) {
                return discard();       // a mere tap is not a shape
            }
            paintShape();
            drawing = false;
            rememberTouched();
            putDownSheet(true);
            history.commit();
            changes++;
        } else if (drawing) {
            smoother.end(x, y, this);
            if (!smoother.moved()) {
                painter.tap(x, y);
            }
            drawing = false;
            putDownSheet(true);
            history.commit();
            changes++;
        }
        return dirty;
    }

    /** Ends the stroke where the last sample was, for when the touch is taken away. */
    public Rect finishEarly() {
        return shape != null ? finish(to[0], to[1]) : finish(smoother.lastX(), smoother.lastY());
    }

    /** Takes back the unfinished stroke. */
    public Rect discard() {
        dirty.setEmpty();
        if (drawing) {
            drawing = false;
            putDownSheet(false);
            history.abandon();
        }
        return dirty;
    }

    // ----- shapes: painted afresh, from start to end, whenever the finger has moved -----

    private void pull(float x, float y) {
        to[0] = x;
        to[1] = y;
        shapes.toGrid(to);
        if (shapes.regular) {
            shape.straighten(from[0], from[1], to, shapes.snaps() ? 45 : 15);
        }
        dirty.union(shapeArea);
        boundsOf(shape.outline(from[0], from[1], to[0], to[1], brush.size()), shapeArea);
        dirty.union(shapeArea);
        // Painting waits until it is shown: several positions can arrive before that.
        shapeStale = true;
    }

    private void boundsOf(float[] p, Rect out) {
        out.setEmpty();
        for (int i = 0; i < p.length; i += 2) {
            StrokePainter.bounds(brush, p[i], p[i + 1], p[i], p[i + 1], p[i], p[i + 1], piece);
            out.union(piece);
        }
    }

    private void paintShape() {
        if (!shapeStale) {
            return;
        }
        shapeStale = false;
        for (int i = 0; i < touched.length; i++) {
            if (touched[i]) {
                touched[i] = false;
                sheetCanvas.drawRect(square(i), wipe);
            }
        }
        float[] p = shape.outline(from[0], from[1], to[0], to[1], brush.size());
        if (shape.closed && shapes.filled) {
            Path inside = new Path();
            inside.moveTo(p[0], p[1]);
            for (int i = 2; i < p.length; i += 2) {
                inside.lineTo(p[i], p[i + 1]);
            }
            Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
            fill.setColor(brushes.color());
            sheetCanvas.drawPath(inside, fill);
            mark(shapeArea);
        }
        painter.begin(sheetCanvas, brush, brushes.color(), p[0], p[1]);
        painter.outline(p);
        for (int i = 2; i < p.length; i += 2) {         // in short pieces: a slanting line touches few squares
            float dx = p[i] - p[i - 2], dy = p[i + 1] - p[i - 1];
            int n = 1 + (int) (Math.hypot(dx, dy) / (TILE / 2));
            for (int k = 0; k < n; k++) {
                float ax = p[i - 2] + dx * k / n, ay = p[i - 1] + dy * k / n;
                float bx = p[i - 2] + dx * (k + 1) / n, by = p[i - 1] + dy * (k + 1) / n;
                StrokePainter.bounds(brush, ax, ay, ax, ay, bx, by, piece);
                mark(piece);
            }
        }
    }

    /** Only now is it known which squares the shape will change. */
    private void rememberTouched() {
        for (int i = 0; i < touched.length; i++) {
            if (touched[i]) {
                history.willChange(square(i));
            }
        }
    }

    private Rect square(int i) {
        int left = i % columns * TILE, top = i / columns * TILE;
        piece.set(left, top, Math.min(document.width, left + TILE), Math.min(document.height, top + TILE));
        return piece;
    }

    @Override public void curve(float x0, float y0, float cx, float cy, float x1, float y1) {
        painter.bounds(x0, y0, cx, cy, x1, y1, piece);
        painter.curve(x0, y0, cx, cy, x1, y1);
        touch(piece);
    }

    private void touch(Rect area) {
        dirty.union(area);
        history.willChange(area);       // done along the way, so that lifting the finger is quick
        mark(area);
    }

    private void mark(Rect area) {
        int right = Math.min(document.width, area.right), bottom = Math.min(document.height, area.bottom);
        for (int y = Math.max(0, area.top) / TILE; y * TILE < bottom; y++) {
            for (int x = Math.max(0, area.left) / TILE; x * TILE < right; x++) {
                touched[y * columns + x] = true;
            }
        }
    }

    /** Empties the sheet, first blending it into the layer if keep is true. */
    private void putDownSheet(boolean keep) {
        Canvas target = keep ? new Canvas(document.activeLayer().bitmap) : null;
        prepareBlend();
        for (int i = 0; i < touched.length; i++) {
            if (!touched[i]) {
                continue;
            }
            touched[i] = false;
            square(i);
            if (keep) {
                target.drawBitmap(sheet, piece, piece, blend);
            }
            sheetCanvas.drawRect(piece, wipe);
            dirty.union(piece);
        }
        blend.setXfermode(null);
    }

    private void prepareBlend() {
        blend.setAlpha(Math.round(brush.opacity() * 255));
        blend.setXfermode(brush.tool == Brush.Tool.ERASER ? rubOut : null);
    }

    // ----- showing the page -----

    /** Draws paper, layers and the stroke in progress. */
    public void drawPage(Canvas c, boolean smooth) {
        paper.setColor(document.paper);
        c.drawRect(0, 0, document.width, document.height, paper);
        drawLayers(c, smooth);
    }

    /** The layers without paper, so that something can be shown beneath them. */
    public void drawLayers(Canvas c, boolean smooth) {
        blend.setFilterBitmap(smooth);
        int ghostAt = ghostPlace();
        for (int i = 0; i < document.layers.size(); i++) {
            Layer layer = document.layers.get(i);
            if (i == ghostAt) {
                drawGhost(c);
            }
            if (!layer.visible) {
                continue;
            }
            int alpha = Math.round(layer.opacity * 255);
            if (layer == previewed) {
                blend.setAlpha(alpha);
                blend.setFilterBitmap(previewFine);
                blend.setAntiAlias(previewFine);
                int all = c.save();
                c.clipRect(0, 0, document.width, document.height);
                c.drawBitmap(preview, previewPlace, blend);
                c.restoreToCount(all);
                blend.setAntiAlias(false);
                blend.setFilterBitmap(smooth);
            } else if (drawing && i == document.active) {
                drawActive(c, layer, alpha);
            } else {
                blend.setAlpha(alpha);
                c.drawBitmap(layer.bitmap, 0, 0, blend);
            }
        }
        if (ghostAt == document.layers.size()) {
            drawGhost(c);
        }
        blend.setFilterBitmap(false);
    }

    /** In front of imported pictures, which would hide it, and behind the drawing. */
    private int ghostPlace() {
        int at = 0;
        for (int i = 0; i < document.layers.size(); i++) {
            at = document.layers.get(i).picture ? i + 1 : at;
        }
        return at;
    }

    private void drawGhost(Canvas c) {
        if (ghost != null) {
            blend.setAlpha(255);
            c.drawBitmap(ghost, 0, 0, blend);
        }
    }

    /** Another page to show behind this one, made with ghostOf(); null for none. */
    public void setGhost(Bitmap ghost) {
        if (this.ghost != null && this.ghost != ghost) {
            this.ghost.recycle();
        }
        this.ghost = ghost;
    }

    public boolean hasGhost() {
        return ghost != null;
    }

    /** What was drawn on a page, faint and in blue, so that it is not taken for one's own lines. */
    public static Bitmap ghostOf(Document d) {
        Bitmap result = d.sheet();
        addGhost(result, d, false);
        return result;
    }

    /** @param after in green, for a page that comes later */
    public static void addGhost(Bitmap result, Document d, boolean after) {
        Bitmap drawing = d.flatten(Document.Look.DRAWING_CLEAR);
        Paint p = new Paint();
        // From blue or green for black to white for white.
        p.setColorFilter(new ColorMatrixColorFilter(after ? new float[]{
                0.27f, 0.53f, 0.06f, 0, 35,
                0.10f, 0.19f, 0.02f, 0, 175,
                0.22f, 0.43f, 0.05f, 0, 75,
                0, 0, 0, 0.4f, 0} : new float[]{
                0.27f, 0.53f, 0.06f, 0, 35,
                0.19f, 0.37f, 0.04f, 0, 105,
                0.05f, 0.09f, 0.01f, 0, 215,
                0, 0, 0, 0.4f, 0}));
        new Canvas(result).drawBitmap(drawing, 0, 0, p);
        drawing.recycle();
    }

    private void drawActive(Canvas c, Layer layer, int alpha) {
        // Layer and stroke must be joined before the layer's own opacity applies.
        if (shape != null) {
            paintShape();
        }
        boolean apart = alpha < 255 || brush.tool == Brush.Tool.ERASER;
        int restore = c.save();
        c.clipRect(0, 0, document.width, document.height);
        if (apart) {
            c.saveLayerAlpha(0, 0, document.width, document.height, alpha, Canvas.ALL_SAVE_FLAG);
        }
        blend.setAlpha(255);
        c.drawBitmap(layer.bitmap, 0, 0, blend);
        prepareBlend();
        c.drawBitmap(sheet, 0, 0, blend);
        blend.setXfermode(null);
        if (hasTail()) {
            painter.line(c, smoother.midX(), smoother.midY(), smoother.lastX(), smoother.lastY());
        }
        c.restoreToCount(restore);
    }

    /**
     * The last bit of line up to the finger is drawn straight to the screen,
     * and replaced by the smooth curve when the next sample arrives. Only for
     * solid lines: on a see-through one the overlap would show.
     */
    private boolean hasTail() {
        return shape == null && painter.isPlainLine() && brush.opacity() > 0.99f;
    }

    /** Area of that last bit; empty if there is none. */
    public void tailBounds(Rect out) {
        if (drawing && hasTail()) {
            painter.bounds(smoother.midX(), smoother.midY(), smoother.lastX(), smoother.lastY(),
                    smoother.lastX(), smoother.lastY(), out);
        } else {
            out.setEmpty();
        }
    }

    // ----- undo -----

    public Rect undo() {
        finishEarly();
        return changed(history.undo());
    }

    public Rect redo() {
        finishEarly();
        return changed(history.redo());
    }

    private Rect changed(Rect area) {
        if (!area.isEmpty()) {
            changes++;
        }
        return area;
    }

    // ----- layers; these return false when they could not be done -----

    public void selectLayer(int index) {
        finishEarly();
        document.active = Math.max(0, Math.min(document.layers.size() - 1, index));
        changes++;
    }

    public boolean addLayer() {
        finishEarly();
        Bitmap b = document.layers.size() < maxLayers() ? newSheet() : null;
        return b != null && insert(new Layer(b, freeName()));
    }

    public boolean duplicateLayer() {
        finishEarly();
        Bitmap b = document.layers.size() < maxLayers() ? newSheet() : null;
        if (b == null) {
            return false;
        }
        Layer from = document.activeLayer();
        new Canvas(b).drawBitmap(from.bitmap, 0, 0, null);
        Layer copy = like(from, b, from.name.endsWith(" copy") ? from.name : from.name + " copy");
        return insert(copy);
    }

    private boolean insert(Layer layer) {
        List<Layer> after = new ArrayList<Layer>(document.layers);
        after.add(document.active + 1, layer);
        change(after, document.active + 1);
        return true;
    }

    // ----- showing a layer differently before it is changed -----

    /**
     * Shows another picture in place of a layer's own.
     *
     * @param b    null to show the layer itself again. Stays the caller's.
     * @param fine smooth but slower
     */
    public void setPreview(Layer layer, Bitmap b, Matrix place, boolean fine) {
        previewed = b == null ? null : layer;
        preview = b;
        previewPlace.set(place);
        previewFine = fine;
    }

    /** Gives a layer new pixels, as a step that can be undone. Returns false if memory is short. */
    public boolean replacePixels(Layer layer, Bitmap pixels) {
        finishEarly();
        history.begin(layer);
        while (true) {
            try {
                history.willChange(new Rect(0, 0, document.width, document.height));
                break;
            } catch (OutOfMemoryError e) {
                if (!history.dropOldest()) {
                    history.abandon();
                    return false;
                }
            }
        }
        Paint p = new Paint();
        p.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.SRC));
        new Canvas(layer.bitmap).drawBitmap(pixels, 0, 0, p);
        history.commit();
        changes++;
        return true;
    }

    /** The layer an effect is meant for: the chosen one, or the picture if that one is still empty. */
    public Layer effectTarget() {
        Layer active = document.activeLayer();
        return Effects.used(active.bitmap).isEmpty() ? document.layers.get(cutTarget()) : active;
    }

    /** Moves, turns or resizes what is on a layer, as one step for undo. */
    public boolean transformLayer(Layer from, Matrix place) {
        finishEarly();
        Bitmap b = newSheet();
        if (b == null) {
            return false;
        }
        drawFinely(new Canvas(b), from.bitmap, place);
        List<Layer> after = new ArrayList<Layer>(document.layers);
        after.set(after.indexOf(from), like(from, b, from.name));
        change(after, document.active);
        return true;
    }

    // ----- imported pictures -----

    /** Puts a picture in front of everything, on a layer of its own, for a collage. */
    public boolean addPiece(Bitmap picture, Matrix place) {
        finishEarly();
        Bitmap b = document.layers.size() < maxLayers() ? newSheet() : null;
        if (b == null) {
            return false;
        }
        drawFinely(new Canvas(b), picture, place);
        int n = 1;
        for (int i = 0; i < document.layers.size(); i++) {
            if (document.layers.get(i).name.equals("Piece " + n)) {
                n++;
                i = -1;                 // from the start again, with the next number
            }
        }
        List<Layer> after = new ArrayList<Layer>(document.layers);
        after.add(new Layer(b, "Piece " + n));
        change(after, after.size() - 1);
        return true;
    }

    public static final float FAINT = 0.35f;

    /**
     * Puts a picture faintly behind the drawing, locked, and leaves a layer
     * above it ready to draw on.
     *
     * @param place where the picture goes on the page
     */
    public boolean addPicture(Bitmap picture, Matrix place) {
        finishEarly();
        int at = 0;
        for (int i = 0; i < document.layers.size(); i++) {
            at = document.layers.get(i).picture ? i + 1 : at;       // in front of earlier pictures
        }
        List<Layer> after = new ArrayList<Layer>(document.layers);
        Layer drawOn = document.activeLayer().locked ? null : document.activeLayer();
        for (int i = at; i < after.size() && drawOn == null; i++) {
            drawOn = after.get(i).locked ? null : after.get(i);
        }
        if (after.size() + (drawOn == null ? 2 : 1) > maxLayers()) {
            return false;
        }
        Bitmap b = newSheet();
        Bitmap empty = b == null || drawOn != null ? null : newSheet();
        if (b == null || drawOn == null && empty == null) {
            return false;
        }
        drawFinely(new Canvas(b), picture, place);
        Layer layer = new Layer(b, "Picture");
        layer.picture = true;
        layer.locked = true;
        layer.opacity = FAINT;
        after.add(at, layer);
        if (drawOn == null) {
            drawOn = new Layer(empty, freeName());
            after.add(at + 1, drawOn);
        }
        change(after, after.indexOf(drawOn));
        return true;
    }

    /** Halves a large picture first as often as needed; shrinking in one go would lose fine lines. */
    private static void drawFinely(Canvas c, Bitmap picture, Matrix place) {
        Paint fine = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
        Matrix m = new Matrix(place);
        Bitmap b = picture;
        while (m.mapRadius(1) <= 0.5f && Math.min(b.getWidth(), b.getHeight()) > 1) {
            Bitmap half;
            try {
                half = Bitmap.createScaledBitmap(b, b.getWidth() / 2, b.getHeight() / 2, true);
            } catch (OutOfMemoryError e) {
                break;
            }
            m.preScale(b.getWidth() / (float) half.getWidth(), b.getHeight() / (float) half.getHeight());
            if (b != picture) {
                b.recycle();
            }
            b = half;
        }
        c.drawBitmap(b, m, fine);
        if (b != picture) {
            b.recycle();
        }
    }

    /** The layer "Cut out" is meant for: the chosen one, or else the picture in front. */
    public int cutTarget() {
        Layer active = document.activeLayer();
        if (!active.picture) {
            for (int i = document.layers.size() - 1; i >= 0; i--) {
                Layer l = document.layers.get(i);
                if (l.picture && l.visible) {
                    return i;
                }
            }
        }
        return document.active;
    }

    /**
     * Splits a layer in two, as one step for undo.
     *
     * @param mask   ALPHA_8, page size: what belongs to the figure
     * @param behind what the layer looks like without it, or null to leave a gap
     */
    public boolean cutOut(int index, Bitmap mask, Bitmap behind) {
        finishEarly();
        if (document.layers.size() + 1 > maxLayers()) {
            return false;
        }
        Layer from = document.layers.get(index);
        Bitmap figure = newSheet();
        Bitmap rest = figure == null ? null : behind != null ? behind : newSheet();
        if (rest == null) {
            return false;
        }
        Canvas c = new Canvas(figure);
        c.drawBitmap(mask, 0, 0, null);
        Paint p = new Paint();
        p.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.SRC_IN));
        c.drawBitmap(from.bitmap, 0, 0, p);
        if (behind == null) {
            c = new Canvas(rest);
            c.drawBitmap(from.bitmap, 0, 0, null);
            c.drawBitmap(mask, 0, 0, eraseWith());
        }
        Layer a = like(from, rest, from.name), b = like(from, figure, "Cut-out");
        // Out of the way at first, so that the result can be seen.
        b.visible = !from.picture;
        List<Layer> after = new ArrayList<Layer>(document.layers);
        after.set(index, a);
        after.add(index + 1, b);
        int active = document.active;
        change(after, active > index ? active + 1 : active);
        return true;
    }

    /**
     * Cuts a layer with scissors, as one step for undo.
     *
     * @param inside true to keep only what the mask covers, false to make a hole there
     */
    public boolean cutLayer(int index, Bitmap mask, boolean inside) {
        finishEarly();
        Bitmap b = newSheet();
        if (b == null) {
            return false;
        }
        Layer from = document.layers.get(index);
        Canvas c = new Canvas(b);
        if (inside) {       // the mask first: drawn later, it would leave alone what is outside it
            c.drawBitmap(mask, 0, 0, null);
            Paint p = new Paint();
            p.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.SRC_IN));
            c.drawBitmap(from.bitmap, 0, 0, p);
        } else {
            c.drawBitmap(from.bitmap, 0, 0, null);
            c.drawBitmap(mask, 0, 0, eraseWith());
        }
        List<Layer> after = new ArrayList<Layer>(document.layers);
        after.set(index, like(from, b, from.name));
        change(after, document.active);
        return true;
    }

    private Paint eraseWith() {
        Paint p = new Paint();
        p.setXfermode(rubOut);
        return p;
    }

    private static Layer like(Layer from, Bitmap b, String name) {
        Layer l = new Layer(b, name);
        l.opacity = from.opacity;
        l.visible = from.visible;
        l.locked = from.locked;
        l.picture = from.picture;
        return l;
    }

    private String freeName() {
        for (int n = document.layers.size() + 1; ; n++) {
            boolean taken = false;
            for (Layer l : document.layers) {
                taken |= l.name.equals("Layer " + n);
            }
            if (!taken) {
                return "Layer " + n;
            }
        }
    }

    public boolean deleteLayer() {
        finishEarly();
        if (document.layers.size() < 2) {
            return false;
        }
        List<Layer> after = new ArrayList<Layer>(document.layers);
        after.remove(document.active);
        change(after, Math.max(0, document.active - 1));
        return true;
    }

    /** @param by +1 moves the layer up, in front of the next one; -1 down */
    public boolean moveLayer(int by) {
        finishEarly();
        int to = document.active + by;
        if (to < 0 || to >= document.layers.size()) {
            return false;
        }
        List<Layer> after = new ArrayList<Layer>(document.layers);
        after.add(to, after.remove(document.active));
        change(after, to);
        return true;
    }

    /** Hidden layers cannot be merged down: their content would vanish unnoticed. */
    public boolean canMergeDown() {
        return document.active > 0 && document.activeLayer().visible
                && document.layers.get(document.active - 1).visible;
    }

    public boolean mergeDown() {
        finishEarly();
        return canMergeDown() && merge(document.active - 1, document.active);
    }

    /** Joins all visible layers into one. Hidden ones stay as they are. */
    public boolean mergeVisible() {
        finishEarly();
        return merge(0, document.layers.size() - 1);
    }

    private boolean merge(int from, int to) {
        List<Layer> after = new ArrayList<Layer>(document.layers);
        List<Layer> parts = new ArrayList<Layer>();
        for (int i = from; i <= to; i++) {
            if (document.layers.get(i).visible) {
                parts.add(document.layers.get(i));
            }
        }
        Bitmap b = parts.size() < 2 ? null : newSheet();
        if (b == null) {
            return false;
        }
        Canvas c = new Canvas(b);
        Paint p = new Paint();
        for (Layer l : parts) {
            p.setAlpha(Math.round(l.opacity * 255));
            c.drawBitmap(l.bitmap, 0, 0, p);
        }
        // A new layer, not a changed one, so that undo only has to swap the list.
        Layer merged = new Layer(b, parts.get(0).name);
        int at = after.indexOf(parts.get(parts.size() - 1)) - (parts.size() - 1);
        after.removeAll(parts);
        after.add(at, merged);
        change(after, at);
        return true;
    }

    private void change(List<Layer> after, int active) {
        history.changeLayers(document, after, active);
        changes++;
    }

    /** Empties the active layer. */
    public Rect clear() {
        finishEarly();
        Layer layer = document.activeLayer();
        if (layer.locked) {
            return new Rect();
        }
        Rect all = new Rect(0, 0, document.width, document.height);
        history.begin(layer);
        history.willChange(all);
        layer.bitmap.eraseColor(0);
        history.commit();
        return changed(all);
    }

    /** Opacity, visibility and names are set directly and are not undo steps. */
    public void setLayerOpacity(float opacity) {
        document.activeLayer().opacity = Math.max(0f, Math.min(1f, opacity));
        changes++;
    }

    public void setLayerVisible(int index, boolean visible) {
        finishEarly();
        document.layers.get(index).visible = visible;
        changes++;
    }

    public void setLayerLocked(boolean locked) {
        finishEarly();
        document.activeLayer().locked = locked;
        changes++;
    }

    public void renameLayer(String name) {
        String n = name.trim();
        if (!n.isEmpty()) {
            document.activeLayer().name = n.length() > 40 ? n.substring(0, 40) : n;
            changes++;
        }
    }

    /** Makes room by giving up old undo steps if memory is short. Null if that fails. */
    private Bitmap newSheet() {
        while (true) {
            try {
                return document.sheet();
            } catch (OutOfMemoryError e) {
                if (!history.dropOldest()) {
                    return null;
                }
            }
        }
    }
}
