package com.replaymod.render.utils;

import java.util.concurrent.atomic.LongAdder;

import static com.replaymod.render.ReplayModRender.LOGGER;

/**
 * Measures how much time is spent in each stage of the rendering pipeline.
 * Disabled unless Minecraft is launched with {@code -Dreplaymod.render.profile=true}. Because {@link #ENABLED} is a
 * constant, the JIT removes all of these calls when it is disabled.
 */
public final class RenderProfiler {
    public static final boolean ENABLED = Boolean.getBoolean("replaymod.render.profile");

    public enum Stage {
        // Main thread, WORLD includes CONVERT
        GUI, UPDATE, WORLD, CONVERT, READBACK, QUEUE_WAIT,
        // Worker threads
        PROCESS, ORDER_WAIT, PREVIEW, WRITE,
        // Main thread, once at the end
        FINISH;

        private final LongAdder nanos = new LongAdder();
        private final LongAdder calls = new LongAdder();
    }

    private RenderProfiler() {}

    public static long begin() {
        return ENABLED ? System.nanoTime() : 0;
    }

    public static void end(Stage stage, long begin) {
        if (ENABLED) {
            stage.nanos.add(System.nanoTime() - begin);
            stage.calls.increment();
        }
    }

    public static void reset() {
        if (ENABLED) {
            for (Stage stage : Stage.values()) {
                stage.nanos.reset();
                stage.calls.reset();
            }
        }
    }

    public static void report(int frames) {
        if (ENABLED) {
            LOGGER.info("Render profile for {} frames:", frames);
            for (Stage stage : Stage.values()) {
                double millis = stage.nanos.sum() / 1e6;
                LOGGER.info(String.format("  %-10s total %9.1f ms, per frame %7.3f ms, calls %d",
                        stage, millis, millis / Math.max(1, frames), stage.calls.sum()));
            }
        }
    }
}
