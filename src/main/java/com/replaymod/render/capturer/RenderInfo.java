package com.replaymod.render.capturer;

import com.replaymod.render.RenderSettings;
import com.replaymod.render.frame.PixelFormat;
import de.johni0702.minecraft.gui.utils.lwjgl.ReadableDimension;

public interface RenderInfo {
    ReadableDimension getFrameSize();

    int getFramesDone();

    int getTotalFrames();

    float updateForNextFrame();

    RenderSettings getRenderSettings();

    /**
     * The format in which frames should be captured.
     * If this is {@link PixelFormat#NV12}, frames are also scaled down to the target size.
     */
    default PixelFormat getPixelFormat() {
        return PixelFormat.BGRA;
    }
}
