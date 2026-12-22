package com.terry.sketchpad.engine;

import org.json.JSONException;
import org.json.JSONObject;

/** One drawing tool with its settings. Sizes are in page pixels. */
public final class Brush {
    public enum Tool {
        PEN("Pen", 5, 1f, 0f),
        PENCIL("Pencil", 6, 0.9f, 0f),
        MARKER("Marker", 30, 0.5f, 0f),
        SOFT("Soft brush", 50, 0.8f, 1f),
        ERASER("Eraser", 40, 1f, 0f);

        public final String label;
        final float size, opacity, softness;

        Tool(String label, float size, float opacity, float softness) {
            this.label = label;
            this.size = size;
            this.opacity = opacity;
            this.softness = softness;
        }

        /** Only these have an edge that can be made soft. */
        public boolean hasSoftness() {
            return this == SOFT || this == ERASER;
        }
    }

    public static final float MIN_SIZE = 1f, MAX_SIZE = 200f;
    public static final float MIN_OPACITY = 0.05f;

    public final Tool tool;
    private float size, opacity, softness, steadiness;

    public Brush(Tool tool) {
        this(tool, tool.size, tool.opacity, tool.softness, 0.2f);
    }

    public Brush(Tool tool, float size, float opacity, float softness, float steadiness) {
        this.tool = tool;
        setSize(size);
        setOpacity(opacity);
        setSoftness(softness);
        setSteadiness(steadiness);
    }

    public Brush copy() {
        return new Brush(tool, size, opacity, softness, steadiness);
    }

    public float size() { return size; }
    /** How much one stroke covers, however often it crosses itself. */
    public float opacity() { return opacity; }
    /** 0 is a sharp edge, 1 fades from the middle. */
    public float softness() { return softness; }
    /** 0 follows the finger exactly, 1 irons out the most wobble. */
    public float steadiness() { return steadiness; }

    public void setSize(float v) { size = clamp(v, MIN_SIZE, MAX_SIZE); }
    public void setOpacity(float v) { opacity = clamp(v, MIN_OPACITY, 1f); }
    public void setSoftness(float v) { softness = tool.hasSoftness() ? clamp(v, 0f, 1f) : 0f; }
    public void setSteadiness(float v) { steadiness = clamp(v, 0f, 1f); }

    private static float clamp(float v, float min, float max) {
        return v >= min ? Math.min(v, max) : min;       // NaN gives min
    }

    public JSONObject toJson() throws JSONException {
        return new JSONObject().put("tool", tool.name()).put("size", size).put("opacity", opacity)
                .put("softness", softness).put("steadiness", steadiness);
    }

    public static Brush fromJson(JSONObject o) throws JSONException {
        Tool tool;
        try {
            tool = Tool.valueOf(o.getString("tool"));
        } catch (IllegalArgumentException unknown) {
            throw new JSONException("unknown tool");
        }
        return new Brush(tool, (float) o.getDouble("size"), (float) o.getDouble("opacity"),
                (float) o.getDouble("softness"), (float) o.getDouble("steadiness"));
    }
}
