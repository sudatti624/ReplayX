//#if MC<26.1
package com.replaymod.render.capturer;

import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.platform.DepthTestFunction;
import com.mojang.blaze3d.systems.GpuDevice;
import com.mojang.blaze3d.systems.RenderPass;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.FilterMode;
import com.mojang.blaze3d.textures.GpuTexture;
import com.mojang.blaze3d.textures.GpuTextureView;
import com.mojang.blaze3d.textures.TextureFormat;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.replaymod.core.ReplayMod;
import com.replaymod.render.frame.PixelFormat;
import net.minecraft.client.render.VertexFormats;
import net.minecraft.util.Identifier;

import java.io.Closeable;
import java.util.HashMap;
import java.util.Map;
import java.util.OptionalInt;

import static com.replaymod.render.ReplayModRender.LOGGER;

/**
 * Converts rendered frames to the format expected by their consumer before they are transferred to the CPU.
 */
public class GpuFrameConverter implements Closeable {
    private static final Map<String, RenderPipeline> PIPELINES = new HashMap<>();

    private final RenderPipeline pipeline;
    private final GpuTexture texture;
    private final GpuTextureView view;

    private GpuFrameConverter(RenderPipeline pipeline, int width, int height) {
        this.pipeline = pipeline;

        GpuDevice device = RenderSystem.getDevice();
        this.texture = device.createTexture("ReplayMod frame conversion",
                GpuTexture.USAGE_RENDER_ATTACHMENT | GpuTexture.USAGE_COPY_SRC, TextureFormat.RGBA8, width, height, 1, 1);
        this.view = device.createTextureView(texture);
    }

    /**
     * Whether frames can be converted to {@link PixelFormat#NV12} on the GPU.
     * @param width Width of the video
     * @param height Height of the video
     * @param factor How much larger than the video the rendered frames are
     */
    public static boolean supportsNv12(int width, int height, int factor) {
        return width % 4 == 0 && height % 2 == 0
                && height / 2 * 3 <= RenderSystem.getDevice().getMaxTextureSize()
                && isValid(nv12Pipeline(factor));
    }

    public static GpuFrameConverter createNv12(int width, int height, int factor) {
        return new GpuFrameConverter(nv12Pipeline(factor), width / 4, height / 2 * 3);
    }

    /**
     * @param flip Whether to return the top row first
     * @return the converter or {@code null} if it is not supported
     */
    public static GpuFrameConverter createBgra(int width, int height, boolean flip) {
        RenderPipeline pipeline = PIPELINES.computeIfAbsent("convert_bgra" + (flip ? "_flip" : ""), name -> {
            RenderPipeline.Builder builder = builder(name, "convert_bgra");
            return (flip ? builder.withShaderDefine("FLIP") : builder).build();
        });
        return isValid(pipeline) ? new GpuFrameConverter(pipeline, width, height) : null;
    }

    private static RenderPipeline nv12Pipeline(int factor) {
        return PIPELINES.computeIfAbsent("convert_nv12_x" + factor, name ->
                builder(name, "convert_nv12").withShaderDefine("FACTOR", factor).build());
    }

    private static RenderPipeline.Builder builder(String name, String shader) {
        return RenderPipeline.builder()
                .withLocation(Identifier.of(ReplayMod.MOD_ID, "pipeline/" + name))
                .withVertexShader("core/screenquad")
                .withFragmentShader(Identifier.of(ReplayMod.MOD_ID, "core/" + shader))
                .withSampler("InSampler")
                .withDepthTestFunction(DepthTestFunction.NO_DEPTH_TEST)
                .withDepthWrite(false)
                .withColorWrite(true, true)
                .withoutBlend()
                .withCull(false)
                .withVertexFormat(VertexFormats.EMPTY, VertexFormat.DrawMode.TRIANGLES);
    }

    private static boolean isValid(RenderPipeline pipeline) {
        try {
            if (RenderSystem.getDevice().precompilePipeline(pipeline).isValid()) {
                return true;
            }
            LOGGER.warn("Failed to compile {}, frames will be converted on the CPU instead.", pipeline.getLocation());
        } catch (RuntimeException e) {
            LOGGER.warn("Failed to compile " + pipeline.getLocation() + ", frames will be converted on the CPU instead.", e);
        }
        return false;
    }

    /** Converts the given texture. The result is valid until the next call. */
    public GpuTexture convert(GpuTextureView source) {
        try (RenderPass pass = RenderSystem.getDevice().createCommandEncoder()
                .createRenderPass(() -> "ReplayMod frame conversion", view, OptionalInt.empty())) {
            pass.setPipeline(pipeline);
            pass.bindTexture("InSampler", source, RenderSystem.getSamplerCache().get(FilterMode.NEAREST));
            pass.draw(0, 3);
        }
        return texture;
    }

    @Override
    public void close() {
        view.close();
        texture.close();
    }
}
//#endif
