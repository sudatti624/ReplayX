package com.replaymod.render.encoder;

import com.replaymod.render.utils.StreamPipe;
import org.apache.commons.exec.CommandLine;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

import static com.replaymod.render.ReplayModRender.LOGGER;

/**
 * Determines which hardware encoders can actually be used.
 * That ffmpeg lists an encoder only means that it was compiled with support for it, it does not mean that there is a
 * suitable GPU and driver. So instead we ask ffmpeg to encode a few frames and check whether that succeeds.
 */
public class EncoderProbe {
    private static final int TIMEOUT_SECONDS = 15;
    private static final Map<String, Result> CACHE = new ConcurrentHashMap<>();

    /** Quick check with a small video, used to find out which options to offer to the user. May block. */
    public static boolean isAvailable(String executable, EncoderSettings.Encoder encoder, EncoderSettings.Codec codec) {
        for (EncoderSettings.Encoder candidate : encoder.getCandidates()) {
            String args = "-c:v " + candidate.getFFmpegName(codec) + " -pix_fmt nv12";
            if (probe(executable, args, 640, 360).success) {
                return true;
            }
        }
        return false;
    }

    /** Checks whether ffmpeg can encode a video of the given size with exactly the given arguments. May block. */
    public static Result probe(String executable, String encoderArguments, int width, int height) {
        String args = "-hide_banner -nostdin -loglevel error -f lavfi -i color=black:size=" + width + "x" + height
                + ":rate=30 -frames:v 3 -an " + encoderArguments + " -f null -";
        String key = executable + '\n' + args;
        Result result = CACHE.get(key);
        if (result == null) {
            result = run(executable, args);
            LOGGER.debug("Probed encoder ({}): {}", encoderArguments, result.success ? "available" : result.log);
            // Failures may be temporary (e.g. too many concurrent sessions), so only cache them for the quick check.
            if (result.success || width == 640 && height == 360) {
                CACHE.put(key, result);
            }
        }
        return result;
    }

    private static Result run(String executable, String args) {
        Process process = null;
        try {
            process = new ProcessBuilder(new CommandLine(executable).addArguments(args, false).toStrings())
                    .redirectErrorStream(true)
                    .start();
            process.getOutputStream().close();
            ByteArrayOutputStream log = new ByteArrayOutputStream();
            StreamPipe pipe = new StreamPipe(process.getInputStream(), log);
            pipe.setDaemon(true);
            pipe.start();
            if (!process.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                return new Result(false, "Timed out after " + TIMEOUT_SECONDS + " seconds.");
            }
            pipe.join(1000);
            return new Result(process.exitValue() == 0, log.toString());
        } catch (IOException | IllegalArgumentException e) {
            return new Result(false, true, e.toString());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new Result(false, e.toString());
        } finally {
            if (process != null) {
                process.destroyForcibly();
            }
        }
    }

    public static class Result {
        public final boolean success;
        /** The executable could not be started at all. */
        public final boolean notStarted;
        public final String log;

        private Result(boolean success, String log) {
            this(success, false, log);
        }

        private Result(boolean success, boolean notStarted, String log) {
            this.success = success;
            this.notStarted = notStarted;
            this.log = log;
        }
    }
}
