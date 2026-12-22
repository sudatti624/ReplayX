package com.replaymod.render;

import com.replaymod.core.versions.MCVer;
import com.replaymod.render.encoder.EncoderProbe;
import com.replaymod.render.encoder.EncoderSettings;
import com.replaymod.render.frame.BitmapFrame;
import com.replaymod.render.frame.PixelFormat;
import com.replaymod.render.rendering.Channel;
import com.replaymod.render.rendering.FrameConsumer;
import com.replaymod.render.rendering.VideoRenderer;
import com.replaymod.render.utils.ByteBufferPool;
import com.replaymod.render.utils.RenderProfiler;
import com.replaymod.render.utils.StreamPipe;
import de.johni0702.minecraft.gui.utils.lwjgl.ReadableDimension;
import net.minecraft.util.crash.CrashReport;
import net.minecraft.util.crash.CrashReportSection;
import org.apache.commons.exec.CommandLine;
import org.apache.commons.io.FileUtils;
import org.apache.commons.io.output.TeeOutputStream;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static com.replaymod.render.ReplayModRender.LOGGER;
import static org.apache.commons.lang3.Validate.isTrue;

public class FFmpegWriter implements FrameConsumer<BitmapFrame> {

    // Each write to the pipe is a system call, so using small chunks is slow. Larger ones no longer fit in the CPU cache.
    private static final int WRITE_CHUNK_SIZE = 256 * 1024;
    private static final long EXIT_TIMEOUT_NANOS = TimeUnit.SECONDS.toNanos(30);

    private final VideoRenderer renderer;
    private final RenderSettings settings;
    private final Process process;
    private final OutputStream outputStream;
    private final byte[] writeBuffer = new byte[WRITE_CHUNK_SIZE];
    private final PixelFormat format;
    private final int width, height;
    private final StreamPipe[] logPipes;
    private final OutputStream exportLogOut;
    private final String commandArgs;
    private volatile boolean aborted;
    private String hardwareEncoder;

    private ByteArrayOutputStream ffmpegLog = new ByteArrayOutputStream(4096);

    public FFmpegWriter(final VideoRenderer renderer) throws IOException {
        this.renderer = renderer;
        this.settings = renderer.getRenderSettings();
        this.format = renderer.getPixelFormat();
        // NV12 frames have already been scaled down to their final size on the GPU
        boolean scaled = format == PixelFormat.NV12;
        this.width = scaled ? settings.getTargetVideoWidth() : settings.getVideoWidth();
        this.height = scaled ? settings.getTargetVideoHeight() : settings.getVideoHeight();

        File outputFolder = settings.getOutputFile().getParentFile();
        FileUtils.forceMkdir(outputFolder);
        String fileName = settings.getOutputFile().getName();

        String executable = settings.getExportCommandOrDefault();
        commandArgs = chooseArguments(executable)
                    .replace("%WIDTH%", String.valueOf(width))
                    .replace("%HEIGHT%", String.valueOf(height))
                    .replace("%FPS%", String.valueOf(settings.getFramesPerSecond()))
                    .replace("%FILENAME%", fileName)
                    .replace("%BITRATE%", String.valueOf(settings.getBitRate()))
                    .replace("%FILTERS%", scaled ? "" : settings.getVideoFilters());

        LOGGER.info("Starting {} with args: {}", executable, commandArgs);
        String[] cmdline;
        try {
            cmdline = new CommandLine(executable).addArguments(commandArgs, false).toStrings();
        } catch (IllegalArgumentException e) {
            LOGGER.error("Failed to parse ffmpeg command line:", e);
            throw new FFmpegStartupException(settings, e.getLocalizedMessage());
        }
        try {
            process = new ProcessBuilder(cmdline).directory(outputFolder).start();
        } catch (IOException e) {
            throw new NoFFmpegException(e);
        }
        File exportLogFile = new File(MCVer.getMinecraft().runDirectory, "export.log");
        exportLogOut = new TeeOutputStream(new FileOutputStream(exportLogFile), ffmpegLog);
        logPipes = new StreamPipe[]{
                new StreamPipe(process.getInputStream(), exportLogOut),
                new StreamPipe(process.getErrorStream(), exportLogOut),
        };
        for (StreamPipe pipe : logPipes) {
            pipe.start();
        }
        outputStream = process.getOutputStream();
    }

    /**
     * Unless the user has customized the arguments, pick ones which are suitable for the frame format and make use of
     * hardware encoders.
     */
    private String chooseArguments(String executable) throws FFmpegStartupException {
        if (!settings.hasDefaultExportArguments()) {
            return settings.getExportArguments();
        }
        RenderSettings.EncodingPreset preset = settings.getEncodingPreset();
        if (!preset.hasEncoderSettings()) {
            return preset.getValue(format);
        }

        EncoderSettings encoderSettings = settings.getEncoderSettings();
        if (encoderSettings.isHardwareAcceleration()) {
            StringBuilder log = new StringBuilder();
            for (EncoderSettings.Encoder encoder : encoderSettings.getEncoder().getCandidates()) {
                String codecArgs = encoderSettings.getHardwareArguments(encoder);
                String name = encoder.getFFmpegName(encoderSettings.getCodec());
                EncoderProbe.Result result = EncoderProbe.probe(executable,
                        codecArgs.replace("%BITRATE%", String.valueOf(settings.getBitRate())),
                        settings.getTargetVideoWidth(), settings.getTargetVideoHeight());
                if (result.success) {
                    hardwareEncoder = name;
                    return preset.getValue(format, codecArgs);
                }
                if (result.notStarted) {
                    break; // not a problem with the encoder, starting ffmpeg below will fail in the same way
                }
                log.append(name).append(":\n").append(result.log).append('\n');
            }
            if (log.length() > 0) {
                if (encoderSettings.getEncoder() != EncoderSettings.Encoder.AUTO) {
                    throw new FFmpegStartupException(settings, log.toString(), true);
                }
                LOGGER.warn("No usable hardware encoder found, using software encoder instead:\n{}", log);
            }
        }
        return preset.getValue(format, encoderSettings.getSoftwareArguments());
    }

    @Override
    public void close() throws IOException {
        try {
            outputStream.close();
        } catch (IOException e) {
            LOGGER.debug("Closing ffmpeg input:", e); // ffmpeg is already gone, handled below
        }

        // Slow encoders may still have a lot of frames to go, so only give up if there is no more progress
        boolean exited = false;
        try {
            int logSize = ffmpegLog.size();
            long lastProgress = System.nanoTime();
            while (!(exited = process.waitFor(100, TimeUnit.MILLISECONDS))) {
                if (ffmpegLog.size() != logSize) {
                    logSize = ffmpegLog.size();
                    lastProgress = System.nanoTime();
                } else if (System.nanoTime() - lastProgress > EXIT_TIMEOUT_NANOS) {
                    break;
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        process.destroy();
        joinLogPipes();
        exportLogOut.close();

        if (aborted || renderer.hasFailed()) {
            return;
        }
        if (!exited || process.exitValue() != 0) {
            String log = ffmpegLog.toString();
            if (exited && isOutputComplete(log)) {
                // The video is fine, do not make the user render it again
                LOGGER.warn("FFmpeg exited with code {} after finishing the video:\n{}", process.exitValue(), log);
                return;
            }
            String message = exited ? "FFmpeg exited with code " + process.exitValue() : "FFmpeg did not exit in time";
            LOGGER.error("{}:\n{}", message, log);
            renderer.setFailure(hardwareEncoder != null
                    ? new FFmpegStartupException(settings, log, true)
                    : new IOException(message + ", see export.log for details."));
        }
    }

    /** Whether ffmpeg has printed its final statistics ("Lsize") and has not reported any errors. */
    private static boolean isOutputComplete(String log) {
        String lower = log.toLowerCase(Locale.ROOT);
        return log.contains("Lsize=") && !lower.contains("error") && !lower.contains("failed") && !lower.contains("invalid");
    }

    private void joinLogPipes() {
        try {
            for (StreamPipe pipe : logPipes) {
                pipe.join(1000);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private void write(ByteBuffer buffer) throws IOException {
        while (buffer.hasRemaining()) {
            int length = Math.min(buffer.remaining(), writeBuffer.length);
            buffer.get(writeBuffer, 0, length);
            outputStream.write(writeBuffer, 0, length);
        }
    }

    @Override
    public void consume(Map<Channel, BitmapFrame> channels) {
        BitmapFrame frame = channels.get(Channel.BRGA);
        try {
            checkSize(frame.getSize());
            isTrue(frame.getFormat() == format, "Format has to be %s but was %s", format, frame.getFormat());
            long profile = RenderProfiler.begin();
            write(frame.getByteBuffer());
            RenderProfiler.end(RenderProfiler.Stage.WRITE, profile);
        } catch (Throwable t) {
            if (aborted) {
                return;
            }
            if (renderer.hasFailed()) {
                return; // already being handled
            }
            // If the pipe broke, ffmpeg is about to exit. Give it a chance to tell us why.
            try {
                process.waitFor(2, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            if (!process.isAlive()) {
                joinLogPipes();
                if (hardwareEncoder != null) {
                    // Can fail at any time (e.g. driver reset), the user should be able to fall back to software
                    renderer.setFailure(new FFmpegStartupException(settings, ffmpegLog.toString(), true));
                    return;
                }
            }
            try {
                // Check whether this is a failure right at the beginning of the rendering process
                // or at some later point (ffmpeg won't print the output file until the first frame
                // has been written to stdin, so we can't already check for invalid args in <init>).
                getVideoFile();
            } catch (FFmpegStartupException e) {
                // Possibly invalid ffmpeg arguments
                renderer.setFailure(e);
                return;
            }
            if (!process.isAlive()) {
                // E.g. disk full, that is no reason to crash the game
                renderer.setFailure(new IOException("FFmpeg exited unexpectedly, see export.log for details.", t));
                return;
            }
            CrashReport report = CrashReport.create(t, "Exporting frame");
            CrashReportSection exportDetails = report.addElement("Export details");
            exportDetails.add("Export command", settings::getExportCommand);
            exportDetails.add("Export args", commandArgs::toString);
            MCVer.getMinecraft().setCrashReport(report);
        } finally {
            channels.values().forEach(it -> ByteBufferPool.release(it.getByteBuffer()));
        }
    }

    @Override
    public boolean isParallelCapable() {
        return false;
    }

    private void checkSize(ReadableDimension size) {
        isTrue(size.getWidth() == width, "Width has to be %d but was %d", width, size.getWidth());
        isTrue(size.getHeight() == height, "Height has to be %d but was %d", height, size.getHeight());
    }

    public void abort() {
        aborted = true;
    }

    public File getVideoFile() throws FFmpegStartupException {
        String log = ffmpegLog.toString();
        for (String line : log.split("\n")) {
            if (line.startsWith("Output #0")) {
                String fileName = line.substring(line.indexOf(", to '") + 6, line.lastIndexOf('\''));
                return new File(settings.getOutputFile().getParentFile(), fileName);
            }
        }
        throw new FFmpegStartupException(settings, log);
    }

    public static class NoFFmpegException extends IOException {
        public NoFFmpegException(Throwable cause) {
            super(cause);
        }
    }

    public static class FFmpegStartupException extends IOException {
        private final RenderSettings settings;
        private final String log;
        private final boolean hardwareEncoder;

        public FFmpegStartupException(RenderSettings settings, String log) {
            this(settings, log, false);
        }

        public FFmpegStartupException(RenderSettings settings, String log, boolean hardwareEncoder) {
            super(hardwareEncoder ? "Hardware encoder failed" : "FFmpeg failed to start");
            this.settings = settings;
            this.log = log;
            this.hardwareEncoder = hardwareEncoder;
        }

        /** Whether a hardware encoder was in use, i.e. switching to a software encoder might help. */
        public boolean isHardwareEncoder() {
            return hardwareEncoder;
        }

        public RenderSettings getSettings() {
            return settings;
        }

        public String getLog() {
            return log;
        }
    }
}
