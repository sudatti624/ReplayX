package com.replaymod.render.frame;

import com.replaymod.render.rendering.Frame;
import de.johni0702.minecraft.gui.utils.lwjgl.ReadableDimension;

import java.nio.ByteBuffer;

public class OpenGlFrame implements Frame {
    private final int frameId;
    private final ReadableDimension size;
    private final int bytesPerPixel;
    private final ByteBuffer byteBuffer;
    private final PixelFormat format;
    private final boolean topDown;

    public OpenGlFrame(int frameId, ReadableDimension size, int bytesPerPixel, ByteBuffer byteBuffer) {
        this(frameId, size, bytesPerPixel, byteBuffer, PixelFormat.BGRA, false);
    }

    public OpenGlFrame(int frameId, ReadableDimension size, int bytesPerPixel, ByteBuffer byteBuffer, PixelFormat format, boolean topDown) {
        this.frameId = frameId;
        this.size = size;
        this.bytesPerPixel = bytesPerPixel;
        this.byteBuffer = byteBuffer;
        this.format = format;
        this.topDown = topDown;
    }

    public int getFrameId() {
        return this.frameId;
    }

    public ReadableDimension getSize() {
        return this.size;
    }

    public int getBytesPerPixel() {
        return bytesPerPixel;
    }

    public ByteBuffer getByteBuffer() {
        return this.byteBuffer;
    }

    public PixelFormat getFormat() {
        return format;
    }

    /**
     * Whether the first row in the buffer is the top one. OpenGL by default starts with the bottom one.
     */
    public boolean isTopDown() {
        return topDown;
    }
}
