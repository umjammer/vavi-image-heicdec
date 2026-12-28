[![Release](https://jitpack.io/v/umjammer/vavi-image-heicdec.svg)](https://jitpack.io/#umjammer/vavi-image-heicdec)
[![Java CI](https://github.com/umjammer/vavi-image-heicdec/actions/workflows/maven.yml/badge.svg)](https://github.com/umjammer/vavi-image-heicdec/actions/workflows/maven.yml)
[![CodeQL](https://github.com/umjammer/vavi-image-heicdec/actions/workflows/codeql.yml/badge.svg)](https://github.com/umjammer/vavi-image-heicdec/actions/workflows/codeql.yml)
![Java](https://img.shields.io/badge/Java-25-b07219)

# vavi-image-heicdec

<img alt="avif logo" src="src/test/resources/duke_avif.png" width="160" />

🖼️ decode-only library for HEIC/HEIF and AVIF still images in pure Java

this project is based on [heicdec](https://github.com/kjk/heicdec)

## Install

 * [maven](https://jitpack.io/#umjammer/vavi-image-heicdec)

## Usage

```java
BufferedImage image = ImageIO.read(Paths.get("/foo/bar.avif").toFile());
```

images are decoded by multiple threads (grid images, e.g. photos taken by iPhone, benefit most). to limit the number of threads,
set the system property `vavi.image.heicdec.threads` (`1`: single thread).

## References

- https://github.com/kjk/heicdec
- https://github.com/videolan/dav1d (ported version: 1.6.0)
- https://github.com/umjammer/vavi-image-avif (jna version) 

## TODO

---

<sub>image designed by @umjammer, drawn by nano banana</sub>
