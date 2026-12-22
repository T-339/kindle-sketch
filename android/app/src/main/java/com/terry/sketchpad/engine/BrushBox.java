package com.terry.sketchpad.engine;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/** Every tool with its own settings, plus presets, the colour and recent colours. */
public final class BrushBox {
    public static final class Preset {
        public final String name;
        public final Brush brush;
        public final boolean own;       // made by the user, so it can be deleted

        Preset(String name, Brush brush, boolean own) {
            this.name = name;
            this.brush = brush;
            this.own = own;
        }
    }

    private static final int MAX_RECENT = 8;
    private static final int MAX_OWN = 30;

    private final Map<Brush.Tool, Brush> brushes = new EnumMap<Brush.Tool, Brush>(Brush.Tool.class);
    private final List<Preset> presets = new ArrayList<Preset>();
    private final List<Integer> recent = new ArrayList<Integer>();
    private Brush.Tool tool = Brush.Tool.PEN;
    private Brush.Tool paintTool = Brush.Tool.PEN;      // what to go back to after erasing
    private int color = 0xFF20242A;

    public BrushBox() {
        for (Brush.Tool t : Brush.Tool.values()) {
            brushes.put(t, new Brush(t));
        }
        builtIn("Fine pen", Brush.Tool.PEN, 2, 1f, 0, 0.2f);
        builtIn("Pen", Brush.Tool.PEN, 5, 1f, 0, 0.2f);
        builtIn("Thick pen", Brush.Tool.PEN, 16, 1f, 0, 0.3f);
        builtIn("Lettering", Brush.Tool.PEN, 9, 1f, 0, 0.8f);
        builtIn("Pencil", Brush.Tool.PENCIL, 5, 0.9f, 0, 0.1f);
        builtIn("Shading pencil", Brush.Tool.PENCIL, 28, 0.6f, 0, 0.1f);
        builtIn("Marker", Brush.Tool.MARKER, 30, 0.5f, 0, 0.2f);
        builtIn("Highlighter", Brush.Tool.MARKER, 50, 0.3f, 0, 0.5f);
        builtIn("Soft brush", Brush.Tool.SOFT, 50, 0.8f, 1f, 0.2f);
        builtIn("Paint brush", Brush.Tool.SOFT, 34, 1f, 0.35f, 0.2f);
        builtIn("Airbrush", Brush.Tool.SOFT, 150, 0.35f, 1f, 0.2f);
    }

    private void builtIn(String name, Brush.Tool t, float size, float opacity, float soft, float steady) {
        presets.add(new Preset(name, new Brush(t, size, opacity, soft, steady), false));
    }

    public Brush current() { return brushes.get(tool); }
    public Brush.Tool tool() { return tool; }
    public Brush.Tool paintTool() { return paintTool; }
    public boolean erasing() { return tool == Brush.Tool.ERASER; }

    public void choose(Brush.Tool t) {
        tool = t;
        if (t != Brush.Tool.ERASER) {
            paintTool = t;
        }
    }

    public int color() { return color; }

    /** Choosing a colour means wanting to paint, so it puts the eraser away. */
    public void setColor(int c) {
        color = c | 0xFF000000;
        tool = paintTool;
    }

    /** Newest first. Holds colours that were drawn with, not every one looked at. */
    public List<Integer> recent() { return recent; }

    public void colorUsed() {
        recent.remove(Integer.valueOf(color));
        recent.add(0, color);
        while (recent.size() > MAX_RECENT) {
            recent.remove(recent.size() - 1);
        }
    }

    public List<Preset> presets() { return presets; }

    public void use(Preset p) {
        brushes.put(p.brush.tool, p.brush.copy());
        choose(p.brush.tool);
    }

    /** Returns false when there are too many already. */
    public boolean addPreset(String name) {
        int own = 0;
        for (Preset p : presets) {
            own += p.own ? 1 : 0;
        }
        if (own >= MAX_OWN || erasing()) {
            return false;
        }
        presets.add(own, new Preset(name, current().copy(), true));     // own ones come first
        return true;
    }

    public void deletePreset(Preset p) {
        if (p.own) {
            presets.remove(p);
        }
    }

    public String save() {
        try {
            JSONArray tools = new JSONArray(), own = new JSONArray(), colors = new JSONArray();
            for (Brush b : brushes.values()) {
                tools.put(b.toJson());
            }
            for (Preset p : presets) {
                if (p.own) {
                    own.put(new JSONObject().put("name", p.name).put("brush", p.brush.toJson()));
                }
            }
            for (int c : recent) {
                colors.put(c);
            }
            return new JSONObject().put("tool", tool.name()).put("paintTool", paintTool.name())
                    .put("color", color).put("brushes", tools).put("presets", own)
                    .put("recent", colors).toString();
        } catch (JSONException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    /** Restores what save() wrote. Anything damaged keeps its default. */
    public static BrushBox restore(String saved) {
        BrushBox box = new BrushBox();
        try {
            JSONObject o = new JSONObject(saved);
            JSONArray tools = o.getJSONArray("brushes");
            for (int i = 0; i < tools.length(); i++) {
                Brush b = Brush.fromJson(tools.getJSONObject(i));
                box.brushes.put(b.tool, b);
            }
            JSONArray own = o.getJSONArray("presets");
            for (int i = 0; i < own.length() && i < MAX_OWN; i++) {
                JSONObject p = own.getJSONObject(i);
                box.presets.add(i, new Preset(p.getString("name"),
                        Brush.fromJson(p.getJSONObject("brush")), true));
            }
            JSONArray colors = o.getJSONArray("recent");
            for (int i = 0; i < colors.length() && i < MAX_RECENT; i++) {
                box.recent.add(colors.getInt(i) | 0xFF000000);
            }
            box.color = o.getInt("color") | 0xFF000000;
            box.choose(Brush.Tool.valueOf(o.getString("paintTool")));
            box.choose(Brush.Tool.valueOf(o.getString("tool")));
        } catch (JSONException | IllegalArgumentException damaged) {
            // Keep what was read so far.
        }
        return box;
    }
}
