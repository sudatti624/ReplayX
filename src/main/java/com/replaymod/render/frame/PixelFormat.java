package com.replaymod.render.frame;

/**
 * Memory layout of the color channel of a frame.
 */
public enum PixelFormat {
    /** Four bytes per pixel. */
    BGRA,
    /** Full resolution Y plane followed by one interleaved UV plane at half the horizontal and vertical resolution. */
    NV12;

    public int getFrameBytes(int width, int height) {
        return this == NV12 ? width * height * 3 / 2 : width * height * 4;
    }

    public String getFFmpegName() {
        return this == NV12 ? "nv12" : "bgra";
    }
}
