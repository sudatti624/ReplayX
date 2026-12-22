package com.replaymod.render.rendering;

import com.replaymod.core.mixin.MinecraftAccessor;
import com.replaymod.core.versions.MCVer;
import com.replaymod.render.capturer.WorldRenderer;
import com.replaymod.render.frame.BitmapFrame;
import com.replaymod.render.processor.GlToAbsoluteDepthProcessor;
import com.replaymod.render.utils.RenderProfiler;
import net.minecraft.client.MinecraftClient;
import net.minecraft.util.crash.CrashException;
import net.minecraft.util.crash.CrashReport;
//#if MC < 26.3
import org.lwjgl.glfw.GLFW;
//#endif

import java.io.Closeable;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

import static com.replaymod.core.versions.MCVer.getMinecraft;
import static com.replaymod.render.ReplayModRender.LOGGER;

public class Pipeline<R extends Frame, P extends Frame> implements Runnable {

    private final WorldRenderer worldRenderer;
    private final FrameCapturer<R> capturer;
    private final FrameProcessor<R, P> processor;
    private final GlToAbsoluteDepthProcessor depthProcessor;
    private final ParallelSafeConsumer<P> consumer;
    private final int maxFramesInFlight;

    private volatile boolean abort;

    public Pipeline(WorldRenderer worldRenderer, FrameCapturer<R> capturer, FrameProcessor<R, P> processor, FrameConsumer<P> consumer) {
        this(worldRenderer, capturer, processor, consumer, Integer.MAX_VALUE);
    }

    /**
     * @param maxFramesInFlight Upper limit for how many frames may be processed (or wait for that) at the same time.
     */
    public Pipeline(WorldRenderer worldRenderer, FrameCapturer<R> capturer, FrameProcessor<R, P> processor, FrameConsumer<P> consumer, int maxFramesInFlight) {
        this.worldRenderer = worldRenderer;
        this.capturer = capturer;
        this.processor = processor;
        this.consumer = new ParallelSafeConsumer<>(consumer);
        this.maxFramesInFlight = maxFramesInFlight;

        float near = 0.05f;
        float far = getMinecraft().options.viewDistance * 16 * 4;
        this.depthProcessor = new GlToAbsoluteDepthProcessor(near, far);
    }

    @Override
    public synchronized void run() {
        int processors = Runtime.getRuntime().availableProcessors();
        int processThreads = Math.max(1, processors - 2); // One processor for the main thread and one for ffmpeg, sorry OS :(
        int framesInFlight = Math.min(maxFramesInFlight, processThreads + 2);
        ExecutorService processService = Executors.newFixedThreadPool(Math.min(processThreads, framesInFlight), runnable -> {
            Thread thread = new Thread(runnable, "replaymod-frame-processor");
            thread.setDaemon(true);
            return thread;
        });
        // Limits memory usage by blocking the main thread if frames are produced quicker than they can be consumed
        Semaphore freeSlots = new Semaphore(framesInFlight);

        boolean success = false;
        try {
            MinecraftClient mc = MCVer.getMinecraft();
            while (!capturer.isDone() && !abort) {
                //#if MC >= 26.3
                //$$ boolean shouldClose = mc.getWindow().shouldClose();
                //#else
                boolean shouldClose = GLFW.glfwWindowShouldClose(mc.getWindow().getHandle());
                //#endif
                if (shouldClose || ((MinecraftAccessor) mc).getCrashReporter() != null) {
                    break;
                }
                Map<Channel, R> rawFrame = capturer.process();
                if (rawFrame != null) {
                    long profile = RenderProfiler.begin();
                    freeSlots.acquireUninterruptibly();
                    RenderProfiler.end(RenderProfiler.Stage.QUEUE_WAIT, profile);
                    processService.submit(new ProcessTask(rawFrame, freeSlots));
                }
            }
            success = true;
        } finally {
            if (!success) {
                // An exception is about to be thrown, no point in finishing what we have already got
                consumer.fail();
            }

            processService.shutdown();
            try {
                processService.awaitTermination(Long.MAX_VALUE, TimeUnit.NANOSECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }

            // Always release everything, otherwise we would leak GPU memory and leave ffmpeg running
            long profile = RenderProfiler.begin();
            Throwable failure = null;
            for (Closeable closeable : new Closeable[]{ worldRenderer, capturer, processor, consumer }) {
                try {
                    closeable.close();
                } catch (Throwable t) {
                    if (failure == null) {
                        failure = t;
                    } else {
                        failure.addSuppressed(t);
                    }
                }
            }
            RenderProfiler.end(RenderProfiler.Stage.FINISH, profile);
            if (failure != null) {
                CrashReport crashReport = CrashReport.create(failure, "Cleaning up rendering pipeline");
                if (success) {
                    //noinspection ThrowFromFinallyBlock
                    throw new CrashException(crashReport);
                }
                LOGGER.error("Failed to clean up rendering pipeline:", failure);
            }
        }
    }

    public void cancel() {
        abort = true;
    }

    private class ProcessTask implements Runnable {
        private final Map<Channel, R> rawChannels;
        private final Semaphore freeSlots;

        public ProcessTask(Map<Channel, R> rawChannels, Semaphore freeSlots) {
            this.rawChannels = rawChannels;
            this.freeSlots = freeSlots;
        }

        @Override
        public void run() {
            try {
                long profile = RenderProfiler.begin();
                Map<Channel, P> processedChannels = new HashMap<>();
                for (Map.Entry<Channel, R> entry : rawChannels.entrySet()) {
                    P processedFrame = processor.process(entry.getValue());
                    if (entry.getKey() == Channel.DEPTH && processedFrame instanceof BitmapFrame) {
                        depthProcessor.process((BitmapFrame) processedFrame);
                    }
                    processedChannels.put(entry.getKey(), processedFrame);
                }
                RenderProfiler.end(RenderProfiler.Stage.PROCESS, profile);
                if (processedChannels.isEmpty()) {
                    return;
                }
                consumer.consume(processedChannels);
            } catch (Throwable t) {
                CrashReport crashReport = CrashReport.create(t, "Processing frame");
                MCVer.getMinecraft().setCrashReport(crashReport);
                // This frame will never arrive, so make sure that no one keeps waiting for it
                consumer.fail();
            } finally {
                freeSlots.release();
            }
        }
    }

    private static class ParallelSafeConsumer<P extends Frame> implements FrameConsumer<P> {
        private final FrameConsumer<P> inner;

        private int nextFrame;
        private boolean failed;
        private final Object lock = new Object();

        private ParallelSafeConsumer(FrameConsumer<P> inner) {
            this.inner = inner;
        }

        @Override
        public void consume(Map<Channel, P> channels) {
            if (inner.isParallelCapable()) {
                inner.consume(channels);
            } else {
                int frameId = channels.values().iterator().next().getFrameId();
                synchronized (lock) {
                    long profile = RenderProfiler.begin();
                    while (nextFrame != frameId && !failed) {
                        try {
                            lock.wait();
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                            return;
                        }
                    }
                    RenderProfiler.end(RenderProfiler.Stage.ORDER_WAIT, profile);
                    if (failed) {
                        return;
                    }
                    inner.consume(channels);
                    nextFrame++;
                    lock.notifyAll();
                }
            }
        }

        /** Discards all frames from now on. */
        private void fail() {
            synchronized (lock) {
                failed = true;
                lock.notifyAll();
            }
        }

        @Override
        public boolean isParallelCapable() {
            return true;
        }

        @Override
        public void close() throws IOException {
            inner.close();
        }
    }
}
