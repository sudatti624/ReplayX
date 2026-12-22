package com.replaymod.render.encoder;

import net.minecraft.client.resource.language.I18n;

/**
 * User-facing options which control how the "MP4 - Custom Bitrate" preset is encoded.
 * Getters never return {@code null}, even if the settings were read from a file with missing or unknown values.
 */
public class EncoderSettings {
    /**
     * Whether these options are available for the current Minecraft version. If they are not, videos are always encoded
     * with the arguments of the encoding preset.
     */
    public static final boolean SUPPORTED =
            //#if MC>=12111 && MC<26.1
            //$$ true;
            //#else
            false;
            //#endif

    /** Hardware encoders, in the order in which they are tried by {@link #AUTO}. */
    public enum Encoder {
        AUTO(null), NVENC("nvenc"), AMF("amf"), QSV("qsv");

        private final String suffix;

        Encoder(String suffix) {
            this.suffix = suffix;
        }

        public String getFFmpegName(Codec codec) {
            return codec.hardwarePrefix + "_" + suffix;
        }

        public Encoder[] getCandidates() {
            return this == AUTO ? new Encoder[]{ NVENC, AMF, QSV } : new Encoder[]{ this };
        }

        @Override
        public String toString() {
            return translate("encoder", this);
        }
    }

    public enum Codec {
        H264("h264", "libx264", ""),
        HEVC("hevc", "libx265", " -tag:v hvc1"), // many players reject the "hev1" tag which ffmpeg uses by default
        AV1("av1", "libsvtav1", "");

        private final String hardwarePrefix;
        private final String softwareName;
        private final String outputArguments;

        Codec(String hardwarePrefix, String softwareName, String outputArguments) {
            this.hardwarePrefix = hardwarePrefix;
            this.softwareName = softwareName;
            this.outputArguments = outputArguments;
        }

        @Override
        public String toString() {
            return translate("codec", this);
        }
    }

    public enum Quality {
        /** Use the bitrate configured in the render settings. */
        BITRATE, HIGH, MEDIUM, LOW;

        @Override
        public String toString() {
            return translate("quality", this);
        }
    }

    public enum Speed {
        FAST, BALANCED, SLOW;

        @Override
        public String toString() {
            return translate("speed", this);
        }
    }

    private static String translate(String type, Enum<?> value) {
        return I18n.translate("replayx.gui.rendersettings." + type + "." + value.name().toLowerCase(java.util.Locale.ROOT));
    }

    private final boolean hardwareAcceleration;
    private final Encoder encoder;
    private final Codec codec;
    private final Quality quality;
    private final Speed speed;

    public EncoderSettings() {
        this(true, Encoder.AUTO, Codec.H264, Quality.BITRATE, Speed.BALANCED);
    }

    public EncoderSettings(boolean hardwareAcceleration, Encoder encoder, Codec codec, Quality quality, Speed speed) {
        this.hardwareAcceleration = hardwareAcceleration;
        this.encoder = encoder;
        this.codec = codec;
        this.quality = quality;
        this.speed = speed;
    }

    public EncoderSettings withHardwareAcceleration(boolean hardwareAcceleration) {
        return new EncoderSettings(hardwareAcceleration, encoder, codec, quality, speed);
    }

    public boolean isHardwareAcceleration() {
        return SUPPORTED && hardwareAcceleration;
    }

    public Encoder getEncoder() {
        return encoder == null ? Encoder.AUTO : encoder;
    }

    public Codec getCodec() {
        return codec == null ? Codec.H264 : codec;
    }

    public Quality getQuality() {
        return quality == null ? Quality.BITRATE : quality;
    }

    public Speed getSpeed() {
        return speed == null ? Speed.BALANCED : speed;
    }

    /**
     * Returns the ffmpeg video codec arguments for encoding on the CPU.
     * The default settings result in the same arguments as the MP4_CUSTOM preset.
     */
    public String getSoftwareArguments() {
        Codec codec = getCodec();
        String args = "-c:v " + codec.softwareName;
        switch (codec) {
            case H264:
                args += pickSpeed(" -preset veryfast", "", " -preset slow") + pickQuality("-crf ", 17, 21, 26);
                break;
            case HEVC:
                args += pickSpeed(" -preset veryfast", "", " -preset slow") + pickQuality("-crf ", 19, 23, 28);
                break;
            case AV1:
                args += pickSpeed(" -preset 10", " -preset 8", " -preset 5") + pickQuality("-crf ", 20, 28, 38);
                break;
        }
        return args + " -pix_fmt yuv420p" + codec.outputArguments;
    }

    /**
     * Returns the ffmpeg video codec arguments for encoding with the given hardware encoder.
     */
    public String getHardwareArguments(Encoder encoder) {
        Codec codec = getCodec();
        String args = "-c:v " + encoder.getFFmpegName(codec);
        // AV1 uses a different scale for its quantizer
        int offset = codec == Codec.AV1 ? 7 : 0;
        switch (encoder) {
            case NVENC:
                args += pickSpeed(" -preset p2", " -preset p4", " -preset p6") + " -tune hq -rc vbr"
                        + pickQuality("-b:v 0 -cq ", 19 + offset, 23 + offset, 29 + offset);
                break;
            case AMF:
                String qp = getQuality() == Quality.HIGH ? "18" : getQuality() == Quality.MEDIUM ? "22" : "28";
                args += pickSpeed(" -quality speed", " -quality balanced", " -quality quality")
                        + (getQuality() == Quality.BITRATE ? " -b:v %BITRATE%" : " -rc cqp -qp_i " + qp + " -qp_p " + qp);
                break;
            case QSV:
                args += pickSpeed(" -preset veryfast", " -preset medium", " -preset slower")
                        + pickQuality("-global_quality ", 18 + offset, 22 + offset, 28 + offset);
                break;
            default:
                throw new IllegalArgumentException("Not a specific encoder: " + encoder);
        }
        return args + " -pix_fmt nv12" + codec.outputArguments;
    }

    private String pickSpeed(String fast, String balanced, String slow) {
        switch (getSpeed()) {
            case FAST: return fast;
            case SLOW: return slow;
            default: return balanced;
        }
    }

    private String pickQuality(String arg, int high, int medium, int low) {
        switch (getQuality()) {
            case HIGH: return " " + arg + high;
            case MEDIUM: return " " + arg + medium;
            case LOW: return " " + arg + low;
            default: return " -b:v %BITRATE%";
        }
    }

    @Override
    public String toString() {
        return "EncoderSettings{" +
                "hardwareAcceleration=" + hardwareAcceleration +
                ", encoder=" + name(encoder) +
                ", codec=" + name(codec) +
                ", quality=" + name(quality) +
                ", speed=" + name(speed) +
                '}';
    }

    private static String name(Enum<?> value) {
        return value == null ? "null" : value.name();
    }
}
