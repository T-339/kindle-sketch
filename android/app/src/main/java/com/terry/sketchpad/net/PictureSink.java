package com.terry.sketchpad.net;

/** Shows the live picture. All methods are called on one network thread. */
public interface PictureSink {
    /** A picture of this size follows; the old one is out of date. */
    void newPicture(int width, int height);

    /** Part of the picture: 16-bit 565 pixels, low byte first, row by row. The array is reused. */
    void piece(int x, int y, int width, int height, byte[] pixels);

    /**
     * Everything that changed has been delivered.
     *
     * @param part where the picture belongs on the surface: left, top, right, bottom, 0..1
     * @param cursorX the PC's cursor in picture pixels, or -1 when it is elsewhere
     * @param penMs strokes up to this moment are in the picture (see BridgeClient.penTime)
     */
    void pictureDone(float[] part, int cursorX, int cursorY, long penMs);

    /** There is nothing to show now. */
    void noPicture();
}
