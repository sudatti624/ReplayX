# ReplayX

ReplayX is an unofficial fork of [ReplayMod](https://github.com/ReplayMod/ReplayMod) for recording and replaying Minecraft sessions. It adds GPU-accelerated video export.

> **Note:** ReplayX is under development and may not work correctly.
>
> 開発中のため、正しく動作しない場合があります。

## Requirements

- Minecraft 1.21.11 with Fabric
- Java 21
- [FFmpeg](https://ffmpeg.org/) for video export

Other Minecraft versions in this repository come from ReplayMod and are not tested by ReplayX.

## Changes from ReplayMod

ReplayX is based on ReplayMod 2.6.28 and has been modified since 2026-12-22.

- **Hardware encoding:** Videos can be encoded with NVIDIA NVENC, AMD AMF or Intel Quick Sync Video, using H.264, HEVC or AV1.
- **Faster frame processing:** Color conversion, vertical flip and anti-aliasing downscale run on the GPU where possible, and frames are sent to FFmpeg with less overhead. This also helps when encoding on the CPU.
- **Better error handling:** If a hardware encoder fails, you can retry on the CPU. The game no longer crashes if FFmpeg stops during an export.
- **Bug fix:** Opening the YouTube upload screen more than once no longer crashes the game.

## Hardware encoding

Hardware encoding is enabled by default for the "MP4 - Custom Bitrate" preset. You can change the encoder, codec, quality and speed under "Encoding Settings" in the render settings.

Each encoder is tested before it is used. If "Automatic" finds none that works, the video is encoded on the CPU. Your FFmpeg build must include the encoder you want to use.

If you customize the command line arguments, they are used unchanged and the encoding settings have no effect.

### Known limitations

- Drawing the world is not faster, so scenes which are slow to draw benefit less.
- AMF and hardware AV1 encoding have not been tested on supported hardware. Shader mods and Sodium have not been tested either.
- Conversion to NV12 on the GPU needs the default render method, a 4:2:0 preset, a width divisible by 4 and an even height. Other videos are converted by FFmpeg.
- Anti-aliasing on the GPU uses an area average instead of FFmpeg's bicubic filter, so edges can look slightly different.

### Profiling

Start the game with `-Dreplaymod.render.profile=true` to log the time spent in each rendering stage.

## Build

Use JDK 21 and the included Gradle wrapper. The multi-version preprocessor also needs JDKs 8, 16 and 17. If Gradle cannot detect them, set `org.gradle.java.installations.paths` to their comma-separated installation directories.

```sh
git submodule update --init --recursive
./gradlew :1.21.11:build
```

On Windows, use `gradlew.bat`. The distribution JAR is in `versions/1.21.11/build/libs/`. Use the `replayx-` JAR without a classifier.

## Credits

- Original project: [ReplayMod](https://github.com/ReplayMod/ReplayMod)
- Original authors: CrushedPixel and johni0702
- Upstream contributors: [ReplayMod contributors](https://github.com/ReplayMod/ReplayMod/graphs/contributors)
- ReplayX maintainer: sudatti624

## License

[GNU General Public License, version 3 or later](LICENSE.md) (GPL-3.0-or-later).
