package com.replaymod.render.capturer;

import com.replaymod.render.RenderSettings;
import com.replaymod.render.frame.OpenGlFrame;
import com.replaymod.render.frame.PixelFormat;
import com.replaymod.render.rendering.Channel;
import com.replaymod.render.rendering.Frame;
import com.replaymod.render.utils.ByteBufferPool;
import com.replaymod.render.utils.PixelBufferObject;
import com.replaymod.render.utils.RenderProfiler;
import de.johni0702.minecraft.gui.utils.lwjgl.Dimension;
import de.johni0702.minecraft.gui.utils.lwjgl.ReadableDimension;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.HashMap;
import java.util.Map;

//#if MC >= 26.2
//$$ import com.mojang.blaze3d.buffers.GpuBufferSlice;
//#endif

//#if MC>=12105
//#if MC<12106
//$$ import com.mojang.blaze3d.buffers.BufferType;
//$$ import com.mojang.blaze3d.buffers.BufferUsage;
//#endif
//$$ import com.mojang.blaze3d.buffers.GpuBuffer;
//$$ import com.mojang.blaze3d.systems.CommandEncoder;
//$$ import com.mojang.blaze3d.systems.GpuDevice;
//$$ import com.mojang.blaze3d.systems.RenderSystem;
//$$ import com.mojang.blaze3d.textures.GpuTexture;
//#endif

public abstract class PboOpenGlFrameCapturer<F extends Frame, D extends Enum<D> & CaptureData>
        extends OpenGlFrameCapturer<F, D> {
    private final boolean withDepth;
    private final D[] data;
    private final PixelFormat format;
    private final ReadableDimension outputSize;
    private final int colorBytes;
    //#if MC>=12111 && MC<26.1
    //$$ private GpuFrameConverter converter;
    //$$ private boolean converterInitialized;
    //#endif
    //#if MC>=12105
    //$$ private GpuBuffer pbo, otherPBO;
    //#else
    private PixelBufferObject pbo, otherPBO;
    //#endif

    public PboOpenGlFrameCapturer(WorldRenderer worldRenderer, RenderInfo renderInfo, Class<D> type, int framePixels) {
        super(worldRenderer, renderInfo);

        withDepth = renderInfo.getRenderSettings().isDepthMap();
        data = type.getEnumConstants();
        format = renderInfo.getPixelFormat();
        if (format == PixelFormat.NV12) {
            RenderSettings settings = renderInfo.getRenderSettings();
            outputSize = new Dimension(settings.getTargetVideoWidth(), settings.getTargetVideoHeight());
            colorBytes = format.getFrameBytes(outputSize.getWidth(), outputSize.getHeight());
        } else {
            outputSize = frameSize;
            colorBytes = framePixels * 4;
        }
        int bufferSize = (colorBytes + (withDepth ? framePixels * 4 /* float */ : 0)) * data.length;
        //#if MC>=12106
        //$$ pbo = RenderSystem.getDevice().createBuffer(null, GpuBuffer.USAGE_COPY_DST | GpuBuffer.USAGE_MAP_READ, bufferSize);
        //$$ otherPBO = RenderSystem.getDevice().createBuffer(null, GpuBuffer.USAGE_COPY_DST | GpuBuffer.USAGE_MAP_READ, bufferSize);
        //#elseif MC>=12105
        //$$ pbo = RenderSystem.getDevice().createBuffer(null, BufferType.PIXEL_PACK, BufferUsage.STREAM_READ, bufferSize);
        //$$ otherPBO = RenderSystem.getDevice().createBuffer(null, BufferType.PIXEL_PACK, BufferUsage.STREAM_READ, bufferSize);
        //#else
        pbo = new PixelBufferObject(bufferSize, PixelBufferObject.Usage.READ);
        otherPBO = new PixelBufferObject(bufferSize, PixelBufferObject.Usage.READ);
        //#endif
    }

    protected abstract F create(OpenGlFrame[] from);

    private void swapPBOs() {
        //#if MC>=12105
        //$$ GpuBuffer old = pbo;
        //#else
        PixelBufferObject old = pbo;
        //#endif
        pbo = otherPBO;
        otherPBO = old;
    }

    @Override
    public boolean isDone() {
        return framesDone >= renderInfo.getTotalFrames() + 2;
    }

    private F readColorFromPbo(ByteBuffer pboBuffer) {
        //#if MC>=12111 && MC<26.1
        //$$ if (converter != null) {
        //$$     return readFromPbo(pboBuffer, colorBytes, outputSize, format, false, data.length == 1);
        //$$ }
        //#endif
        boolean swapRB =
                //#if MC>=12105
                //$$ true;
                //#else
                false;
                //#endif
        return readFromPbo(pboBuffer, colorBytes, outputSize, format, swapRB, false);
    }

    private F readDepthFromPbo(ByteBuffer pboBuffer) {
        return readFromPbo(pboBuffer, getFrameWidth() * getFrameHeight() * 4, frameSize, PixelFormat.BGRA, false, false);
    }

    private F readFromPbo(ByteBuffer pboBuffer, int frameBufferSize, ReadableDimension size, PixelFormat format, boolean swapRB, boolean topDown) {
        OpenGlFrame[] frames = new OpenGlFrame[data.length];
        for (int i = 0; i < frames.length; i++) {
            ByteBuffer frameBuffer = ByteBufferPool.allocate(frameBufferSize);
            pboBuffer.limit(pboBuffer.position() + frameBufferSize);
            if (swapRB) {
                for (int j = 0; j < frameBufferSize; j += 4) {
                    byte r = pboBuffer.get();
                    byte g = pboBuffer.get();
                    byte b = pboBuffer.get();
                    byte a = pboBuffer.get();
                    frameBuffer.put(b);
                    frameBuffer.put(g);
                    frameBuffer.put(r);
                    frameBuffer.put(a);
                }
            } else {
                frameBuffer.put(pboBuffer);
            }
            frameBuffer.rewind();
            frames[i] = new OpenGlFrame(framesDone - 2, size, 4, frameBuffer, format, topDown);
        }
        return create(frames);
    }

    @Override
    public Map<Channel, F> process() {
        Map<Channel, F> channels = null;

        if (framesDone > 1) {
            // Read pbo to memory
            long profile = RenderProfiler.begin();
            //#if MC>=12105
            //#if MC >= 26.2
            //$$ try (GpuBufferSlice.MappedView view = pbo.map(true, false)) {
            //#elseif MC>=12106
            //$$ try (GpuBuffer.MappedView view = RenderSystem.getDevice().createCommandEncoder().mapBuffer(pbo, true, false)) {
            //#else
            //$$ try (GpuBuffer.ReadView view = RenderSystem.getDevice().createCommandEncoder().readBuffer(pbo)) {
            //#endif
            //$$     channels = new HashMap<>();
            //$$     channels.put(Channel.BRGA, readColorFromPbo(view.data()));
            //$$     if (withDepth) {
            //$$         channels.put(Channel.DEPTH, readDepthFromPbo(view.data()));
            //$$     }
            //$$ }
            //#else
            pbo.bind();
            ByteBuffer pboBuffer = pbo.mapReadOnly();

            channels = new HashMap<>();
            channels.put(Channel.BRGA, readColorFromPbo(pboBuffer));
            if (withDepth) {
                channels.put(Channel.DEPTH, readDepthFromPbo(pboBuffer));
            }

            pbo.unmap();
            pbo.unbind();
            //#endif
            RenderProfiler.end(RenderProfiler.Stage.READBACK, profile);
        }

        if (framesDone < renderInfo.getTotalFrames()) {
            long profile = RenderProfiler.begin();
            float partialTicks = renderInfo.updateForNextFrame();
            RenderProfiler.end(RenderProfiler.Stage.UPDATE, profile);
            // Then fill it again
            for (D data : this.data) {
                profile = RenderProfiler.begin();
                renderFrame(framesDone, partialTicks, data);
                RenderProfiler.end(RenderProfiler.Stage.WORLD, profile);
            }
        } else {
            //#if MC >= 26.2
            //$$ RenderSystem.getDevice().createCommandEncoder().submit();
            //#endif
        }

        framesDone++;
        swapPBOs();
        return channels;
    }

    @Override
    protected OpenGlFrame captureFrame(int frameId, D captureData) {
        //#if MC>=12105
        //$$ long profile = RenderProfiler.begin();
        //$$ int offset = captureData.ordinal() * colorBytes;
        //$$ GpuTexture colorTexture = frameBuffer().getColorAttachment();
        //#if MC>=12111 && MC<26.1
        //$$ if (!converterInitialized) {
        //$$     converterInitialized = true;
        //$$     // Only flip if there is a single image per frame, otherwise the processor needs to assemble them anyway
        //$$     converter = format == PixelFormat.NV12
        //$$             ? GpuFrameConverter.createNv12(outputSize.getWidth(), outputSize.getHeight(), getFrameHeight() / outputSize.getHeight())
        //$$             : GpuFrameConverter.createBgra(getFrameWidth(), getFrameHeight(), data.length == 1);
        //$$ }
        //$$ if (converter != null) {
        //$$     colorTexture = converter.convert(frameBuffer().getColorAttachmentView());
        //$$ }
        //#endif
        //$$ CommandEncoder cmd = RenderSystem.getDevice().createCommandEncoder();
        //$$ cmd.copyTextureToBuffer(colorTexture, pbo, offset, () -> {}, 0);
        //$$ if (withDepth) {
        //$$     offset = data.length * colorBytes + captureData.ordinal() * getFrameWidth() * getFrameHeight() * 4;
        //$$     cmd.copyTextureToBuffer(frameBuffer().getDepthAttachment(), pbo, offset, () -> {}, 0);
        //$$ }
        //$$ RenderProfiler.end(RenderProfiler.Stage.CONVERT, profile);
        //#else
        pbo.bind();

        int offset = captureData.ordinal() * getFrameWidth() * getFrameHeight() * 4;
        frameBuffer().beginWrite(true);
        GL11.glReadPixels(0, 0, getFrameWidth(), getFrameHeight(), GL12.GL_BGRA, GL11.GL_UNSIGNED_BYTE, offset);
        if (withDepth) {
            offset += data.length * getFrameWidth() * getFrameHeight() * 4;
            GL11.glReadPixels(0, 0, getFrameWidth(), getFrameHeight(), GL11.GL_DEPTH_COMPONENT, GL11.GL_FLOAT, offset);
        }
        frameBuffer().endWrite();

        pbo.unbind();
        //#endif
        return null;
    }

    @Override
    public void close() throws IOException {
        super.close();
        pbo.close();
        otherPBO.close();
        //#if MC>=12111 && MC<26.1
        //$$ if (converter != null) {
        //$$     converter.close();
        //$$     converter = null;
        //$$ }
        //#endif
    }
}
