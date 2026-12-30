package com.terry.sketchpad.engine;

/** What can be done to a finished layer. */
public enum Effect {
    BLUR("Blur", 0.25f),
    SHARPEN("Sharper", 0.4f),
    SKETCH("Pencil sketch", 0.5f),
    GLOW("Glow", 0.4f),
    SHADOW("Shadow", 0.35f),
    OUTLINE("Outline", 0.25f),
    POSTER("Poster", 0.6f),
    PIXELS("Mosaic", 0.25f),
    LIGHT("Light", 0.65f),
    CONTRAST("Contrast", 0.65f),
    COLOURS("Colour strength", 0.8f),
    HUE("Other colours", 0.33f),
    GREY("Black and white", -1),
    OLD("Old photo", 1),
    NEGATIVE("Negative", -1),
    MIRROR("Mirror", -1),
    UPSIDE_DOWN("Upside down", -1);

    public final String label;
    /** Where the slider begins, 0 to 1; negative if there is nothing to choose. */
    public final float start;

    Effect(String label, float start) {
        this.label = label;
        this.start = start;
    }

    public boolean hasStrength() {
        return start >= 0;
    }

    /** Painted behind the layer, so a picture that fills the page hides it. */
    public boolean isBehind() {
        return this == GLOW || this == SHADOW || this == OUTLINE;
    }

    /** Painted in the brush colour. */
    public boolean usesColor() {
        return this == GLOW || this == OUTLINE;
    }
}
