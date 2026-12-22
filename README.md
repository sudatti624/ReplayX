# ReplayX

ReplayX is an unofficial fork of [ReplayMod](https://github.com/ReplayMod/ReplayMod) for recording and replaying Minecraft sessions.

## Development status

Initial fork setup. This version modifies the project metadata and build configuration as of 2026-12-22.

## Target

Minecraft 1.21.11 on Fabric, with Java 21.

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
