/*
 * Copyright (c) 2026 by Naohide Sano, All rights reserved.
 *
 * Programmed by Naohide Sano
 */

package vavi.image.heicdec;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;


/**
 * HeicDecTest.
 *
 * @author <a href="mailto:umjammer@gmail.com">Naohide Sano</a> (nsano)
 * @version 0.00 2026-11-19 nsano initial version <br>
 */
class HeicDecTest {

    private static final Path TESTDATA_DIR = Paths.get("tmp/imazen-heic/testdata");
    private static final Path ORACLE_BIN = Paths.get("tmp/heic_test");

    private static final Set<String> EXPECT_FAIL = Set.of(
            "iovl_badver.heic",
            "iovl_huge_canvas.heic"
    );

    static boolean corpusExists() {
        return Files.isDirectory(TESTDATA_DIR) && Files.isExecutable(ORACLE_BIN);
    }

    private record PpmImage(int width, int height, byte[] rgb) {}

    private static PpmImage readPpm(Path path) throws IOException {
        byte[] data = Files.readAllBytes(path);
        int[] pos = {0};
        String magic = nextToken(data, pos);
        if (!"P6".equals(magic)) {
            throw new IOException("Not a P6 PPM: " + magic);
        }
        int width = Integer.parseInt(nextToken(data, pos));
        int height = Integer.parseInt(nextToken(data, pos));
        int maxVal = Integer.parseInt(nextToken(data, pos));
        if (maxVal != 255) {
            throw new IOException("Unexpected maxval: " + maxVal);
        }
        if (pos[0] + 1 < data.length && data[pos[0]] == '\r' && data[pos[0] + 1] == '\n') {
            pos[0] += 2;
        } else if (pos[0] < data.length && (data[pos[0]] & 0xFF) <= 32) {
            pos[0]++;
        }
        int n = width * height * 3;
        byte[] rgb = Arrays.copyOfRange(data, pos[0], pos[0] + n);
        return new PpmImage(width, height, rgb);
    }

    private static String nextToken(byte[] data, int[] pos) {
        while (true) {
            while (pos[0] < data.length && (data[pos[0]] & 0xFF) <= 32) {
                pos[0]++;
            }
            if (pos[0] >= data.length || data[pos[0]] != '#') {
                break;
            }
            while (pos[0] < data.length && data[pos[0]] != '\n') {
                pos[0]++;
            }
        }
        StringBuilder sb = new StringBuilder();
        while (pos[0] < data.length && (data[pos[0]] & 0xFF) > 32) {
            sb.append((char) (data[pos[0]++] & 0xFF));
        }
        return sb.toString();
    }

    @Test
    @EnabledIf("corpusExists")
    void testCorpusMatchesOracle() throws Exception {
        List<Path> files;
        try (Stream<Path> s = Files.walk(TESTDATA_DIR)) {
            files = s.filter(Files::isRegularFile)
                    .filter(p -> {
                        String name = p.getFileName().toString();
                        return name.endsWith(".heic") || name.endsWith(".heif");
                    })
                    .sorted()
                    .toList();
        }

        List<String> failures = new ArrayList<>();
        int passed = 0;

        Path tmpPpm = Paths.get("tmp/oracle_out.ppm");
        for (Path file : files) {
            String name = file.getFileName().toString();
            byte[] fileBytes = Files.readAllBytes(file);
            List<String> errs = new ArrayList<>();
            HeicContext ctx = new HeicContext((sev, msg) -> errs.add(sev + ": " + msg));

            if (EXPECT_FAIL.contains(name)) {
                HeicDoc doc = HeicDoc.open(ctx, fileBytes, fileBytes.length);
                Heic.Image img = doc != null ? doc.decode(Heic.Format.RGB) : null;
                if (img != null) {
                    failures.add(name + ": expected fail, but decoded " + img.width + "x" + img.height);
                } else {
                    passed++;
                }
                continue;
            }

            Process p = new ProcessBuilder(ORACLE_BIN.toString(), "-out", tmpPpm.toString(), file.toString())
                    .redirectErrorStream(true)
                    .start();
            String oracleOut = new String(p.getInputStream().readAllBytes());
            int exit = p.waitFor();
            if (exit != 0) {
                failures.add(name + ": oracle failed with exit " + exit + ": " + oracleOut);
                continue;
            }
            PpmImage expected = readPpm(tmpPpm);

            try {
                HeicDoc doc = HeicDoc.open(ctx, fileBytes, fileBytes.length);
                if (doc == null) {
                    failures.add(name + ": HeicDoc.open returned null. Errors: " + errs);
                    continue;
                }
                Heic.Image actual = doc.decode(Heic.Format.RGB);
                if (actual == null) {
                    failures.add(name + ": doc.decode returned null. Errors: " + errs);
                    continue;
                }
                if (actual.width != expected.width || actual.height != expected.height) {
                    failures.add(name + ": dimension mismatch: actual " + actual.width + "x" + actual.height
                            + " vs expected " + expected.width + "x" + expected.height);
                    continue;
                }
                byte[] actualRgb = new byte[actual.width * actual.height * 3];
                for (int y = 0; y < actual.height; y++) {
                    System.arraycopy(actual.data, y * actual.stride, actualRgb, y * actual.width * 3, actual.width * 3);
                }
                if (!Arrays.equals(actualRgb, expected.rgb)) {
                    int diffCount = 0;
                    int maxDiff = 0;
                    int firstIdx = -1;
                    for (int i = 0; i < actualRgb.length; i++) {
                        int d = Math.abs((actualRgb[i] & 0xFF) - (expected.rgb[i] & 0xFF));
                        if (d > 0) {
                            if (firstIdx < 0) firstIdx = i;
                            diffCount++;
                            if (d > maxDiff) maxDiff = d;
                        }
                    }
                    failures.add(name + ": pixel mismatch! diffCount=" + diffCount + "/" + actualRgb.length
                            + " maxDiff=" + maxDiff + " firstIdx=" + firstIdx
                            + " (actual=" + (actualRgb[firstIdx] & 0xFF) + " expected=" + (expected.rgb[firstIdx] & 0xFF) + ")");
                    continue;
                }
                passed++;
            } catch (Throwable t) {
                failures.add(name + ": exception " + t + " at " + (t.getStackTrace().length > 0 ? t.getStackTrace()[0] : ""));
            }
        }

        System.out.println("Corpus verification: passed=" + passed + ", failed=" + failures.size());
        for (String f : failures) {
            System.out.println("  FAIL: " + f);
        }
        assertTrue(failures.isEmpty(), "Failures:\n" + String.join("\n", failures));
    }

    @Test
    @EnabledIf("corpusExists")
    void testMetadataAndAuxiliaryFeatures() throws Exception {
        HeicContext ctx = new HeicContext(null);

        // EXIF
        byte[] exifFile = Files.readAllBytes(TESTDATA_DIR.resolve("features/exif.heic"));
        HeicDoc exifDoc = HeicDoc.open(ctx, exifFile, exifFile.length);
        assertNotNull(exifDoc);
        assertTrue(exifDoc.info().hasExif);
        byte[] exifData = exifDoc.exif();
        assertNotNull(exifData);
        assertEquals(220, exifData.length);
        assertTrue((exifData[0] == 'I' && exifData[1] == 'I') || (exifData[0] == 'M' && exifData[1] == 'M'));

        // XMP
        byte[] xmpFile = Files.readAllBytes(TESTDATA_DIR.resolve("features/xmp.heic"));
        HeicDoc xmpDoc = HeicDoc.open(ctx, xmpFile, xmpFile.length);
        assertNotNull(xmpDoc);
        assertTrue(xmpDoc.info().hasXmp);
        byte[] xmpData = xmpDoc.xmp();
        assertNotNull(xmpData);
        assertTrue(xmpData.length > 0);
        assertTrue(new String(xmpData).contains("xmp"));

        // Thumbnail (compared against oracle -thumbnail)
        Path thumbPath = TESTDATA_DIR.resolve("features/thumb.heic");
        byte[] thumbFile = Files.readAllBytes(thumbPath);
        HeicDoc thumbDoc = HeicDoc.open(ctx, thumbFile, thumbFile.length);
        assertNotNull(thumbDoc);
        assertTrue(thumbDoc.info().hasThumbnail);
        Heic.Image thumbImg = thumbDoc.decodeThumbnail(Heic.Format.RGB);
        assertNotNull(thumbImg);
        Path tmpThumbPpm = Paths.get("tmp/oracle_thumb.ppm");
        Process pThumb = new ProcessBuilder(ORACLE_BIN.toString(), "-thumbnail", "-out", tmpThumbPpm.toString(), thumbPath.toString())
                .redirectErrorStream(true).start();
        assertEquals(0, pThumb.waitFor());
        PpmImage expectedThumb = readPpm(tmpThumbPpm);
        assertEquals(expectedThumb.width, thumbImg.width);
        assertEquals(expectedThumb.height, thumbImg.height);
        assertArrayEquals(expectedThumb.rgb, thumbImg.data);

        // Gain map (Apple HDR)
        byte[] hdrFile = Files.readAllBytes(TESTDATA_DIR.resolve("apple-hdr/hdr-sample.heic"));
        HeicDoc hdrDoc = HeicDoc.open(ctx, hdrFile, hdrFile.length);
        assertNotNull(hdrDoc);
        assertTrue(hdrDoc.info().hasGainMap);
        Heic.Image gainMap = hdrDoc.decodeGainMap(Heic.Format.RGB);
        assertNotNull(gainMap);
        assertTrue(gainMap.width > 0);
        assertTrue(gainMap.height > 0);

        // Formats (RGBA, BGRA, BGR) + Abort + Memory Limit
        byte[] alphaFile = Files.readAllBytes(TESTDATA_DIR.resolve("features/alpha.heic"));
        HeicDoc alphaDoc = HeicDoc.open(ctx, alphaFile, alphaFile.length);
        assertNotNull(alphaDoc);
        assertTrue(alphaDoc.info().hasAlpha);
        Heic.Image rgbaImg = alphaDoc.decode(Heic.Format.RGBA);
        Heic.Image bgraImg = alphaDoc.decode(Heic.Format.BGRA);
        assertNotNull(rgbaImg);
        assertNotNull(bgraImg);
        for (int i = 0; i < rgbaImg.width * rgbaImg.height * 4; i += 4) {
            assertEquals(rgbaImg.data[i], bgraImg.data[i + 2]);
            assertEquals(rgbaImg.data[i + 1], bgraImg.data[i + 1]);
            assertEquals(rgbaImg.data[i + 2], bgraImg.data[i]);
            assertEquals(rgbaImg.data[i + 3], bgraImg.data[i + 3]);
        }

        // Cooperative Abort
        Heic.Abort ab = new Heic.Abort();
        ab.request();
        assertNull(alphaDoc.decodeAbortable(Heic.Format.RGB, ab));

        // Memory Limit
        HeicContext limCtx = new HeicContext(null);
        Heic.Limits lim = new Heic.Limits();
        lim.maxMemoryBytes = 4096;
        limCtx.setLimits(lim);
        Heic.Frame f = new Heic.Frame();
        assertEquals(-1, limCtx.frameAlloc(f, 64, 64, 8, 1));
        lim.maxMemoryBytes = 1024 * 1024;
        limCtx.setLimits(lim);
        assertEquals(0, limCtx.frameAlloc(f, 64, 64, 8, 1));
        limCtx.frameFree(f);
    }

    static boolean avifCorpusExists() {
        return Files.isDirectory(Paths.get("tmp/avif_test")) && Files.isExecutable(ORACLE_BIN);
    }

    @Test
    @EnabledIf("avifCorpusExists")
    void testAvifMatchesOracle() throws Exception {
        List<Path> files;
        try (Stream<Path> s = Files.list(Paths.get("tmp/avif_test"))) {
            files = s.filter(Files::isRegularFile)
                    .filter(p -> p.getFileName().toString().endsWith(".avif"))
                    .sorted()
                    .toList();
        }
        assertFalse(files.isEmpty());

        List<String> failures = new ArrayList<>();
        int passed = 0;
        Path tmpPpm = Paths.get("tmp/oracle_avif.ppm");

        for (Path file : files) {
            String name = file.getFileName().toString();
            Process p = new ProcessBuilder(ORACLE_BIN.toString(), "-out", tmpPpm.toString(), file.toString())
                    .redirectErrorStream(true)
                    .start();
            String oracleOut = new String(p.getInputStream().readAllBytes());
            int exit = p.waitFor();
            if (exit != 0) {
                failures.add(name + ": oracle failed exit=" + exit + " " + oracleOut);
                continue;
            }
            PpmImage expected = readPpm(tmpPpm);

            byte[] fileBytes = Files.readAllBytes(file);
            List<String> errs = new ArrayList<>();
            HeicContext ctx = new HeicContext((sev, msg) -> errs.add(sev + ": " + msg));
            try {
                HeicDoc doc = HeicDoc.open(ctx, fileBytes, fileBytes.length);
                if (doc == null) {
                    failures.add(name + ": open returned null: " + errs);
                    continue;
                }
                Heic.Image actual = doc.decode(Heic.Format.RGB);
                if (actual == null) {
                    failures.add(name + ": decode returned null: " + errs);
                    continue;
                }
                if (actual.width != expected.width || actual.height != expected.height) {
                    failures.add(name + ": dims " + actual.width + "x" + actual.height
                            + " != " + expected.width + "x" + expected.height);
                    continue;
                }
                byte[] actualRgb = new byte[actual.width * actual.height * 3];
                for (int y = 0; y < actual.height; y++) {
                    System.arraycopy(actual.data, y * actual.stride, actualRgb, y * actual.width * 3, actual.width * 3);
                }
                if (!Arrays.equals(actualRgb, expected.rgb)) {
                    int diffCount = 0;
                    int maxDiff = 0;
                    int firstIdx = -1;
                    for (int i = 0; i < actualRgb.length; i++) {
                        int d = Math.abs((actualRgb[i] & 0xFF) - (expected.rgb[i] & 0xFF));
                        if (d > 0) {
                            if (firstIdx < 0) firstIdx = i;
                            diffCount++;
                            if (d > maxDiff) maxDiff = d;
                        }
                    }
                    failures.add(name + ": pixel mismatch diffCount=" + diffCount + "/" + actualRgb.length
                            + " maxDiff=" + maxDiff + " firstIdx=" + firstIdx
                            + " (actual=" + (actualRgb[firstIdx] & 0xFF) + " expected=" + (expected.rgb[firstIdx] & 0xFF) + ")");
                    continue;
                }
                passed++;
            } catch (Throwable t) {
                t.printStackTrace();
                failures.add(name + ": exception " + t + " at " + (t.getStackTrace().length > 0 ? t.getStackTrace()[0] : ""));
            }
        }

        System.out.println("AVIF verification: passed=" + passed + ", failed=" + failures.size());
        for (String f : failures) {
            System.out.println("  FAIL: " + f);
        }
        assertTrue(failures.isEmpty(), "AVIF failures:\n" + String.join("\n", failures));
    }

    /** grid tiles decoded by multiple threads must be the same as ones decoded by a single thread */
    @Test
    @EnabledIf("corpusExists")
    void testGridThreads() throws Exception {
        for (String name : List.of("features/grid.heic", "features/nokia_grid3x2.heic", "apple-hdr/hdr-sample.heic")) {
            byte[] data = Files.readAllBytes(TESTDATA_DIR.resolve(name));

            HeicContext single = new HeicContext(null);
            single.maxThreads = 1;
            Heic.Image expected = HeicDoc.open(single, data, data.length).decode(Heic.Format.RGB);
            assertNotNull(expected, name);

            HeicContext multi = new HeicContext(null);
            multi.maxThreads = 8;
            Heic.Image actual = HeicDoc.open(multi, data, data.length).decode(Heic.Format.RGB);
            assertNotNull(actual, name);

            assertEquals(expected.width, actual.width, name);
            assertEquals(expected.height, actual.height, name);
            assertArrayEquals(expected.data, actual.data, name);
            assertEquals(single.liveBytes, multi.liveBytes, name);
        }
    }

    /** AV1 images decoded by multiple threads must be the same as ones decoded by a single thread */
    @Test
    void testAv1Threads() throws Exception {
        byte[] data = Files.readAllBytes(Path.of("src/test/resources/kimono.avif"));

        HeicContext single = new HeicContext(null);
        single.maxThreads = 1;
        HeicContext multi = new HeicContext(null);
        multi.maxThreads = 8;
        for (Heic.Format format : Heic.Format.values()) {
            Heic.Image expected = HeicDoc.open(single, data, data.length).decode(format);
            assertNotNull(expected);
            for (int i = 0; i < 5; i++) {
                Heic.Image actual = HeicDoc.open(multi, data, data.length).decode(format);
                assertNotNull(actual);
                assertArrayEquals(expected.data, actual.data, format.name());
            }
        }
    }

    @Test
    @EnabledIf("corpusExists")
    void testImageIOSpi() throws Exception {
        // Verify ImageIO SPI registration by format name and MIME type
        Iterator<ImageReader> heicReaders = ImageIO.getImageReadersByFormatName("heic");
        assertTrue(heicReaders.hasNext());
        Iterator<ImageReader> avifReaders = ImageIO.getImageReadersByMIMEType("image/avif");
        assertTrue(avifReaders.hasNext());

        // Read HEIC via ImageIO.read
        BufferedImage heicImg = ImageIO.read(TESTDATA_DIR.resolve("features/single.heic").toFile());
        assertNotNull(heicImg);
        assertEquals(48, heicImg.getWidth());
        assertEquals(48, heicImg.getHeight());

        // Read HEIC with alpha via ImageIO.read
        BufferedImage alphaImg = ImageIO.read(TESTDATA_DIR.resolve("features/alpha.heic").toFile());
        assertNotNull(alphaImg);
        assertTrue(alphaImg.getColorModel().hasAlpha());

        // Read uncompressed HEIF via ImageIO.read
        BufferedImage unciImg = ImageIO.read(TESTDATA_DIR.resolve("libheif-examples/uncompressed_comp_RGB.heif").toFile());
        assertNotNull(unciImg);
        assertTrue(unciImg.getWidth() > 0 && unciImg.getHeight() > 0);

        // Read thumbnail via ImageReader API
        try (ImageInputStream iis = ImageIO.createImageInputStream(TESTDATA_DIR.resolve("features/thumb.heic").toFile())) {
            Iterator<ImageReader> readers = ImageIO.getImageReaders(iis);
            assertTrue(readers.hasNext());
            ImageReader reader = readers.next();
            try {
                reader.setInput(iis);
                assertEquals(1, reader.getNumImages(true));
                assertTrue(reader.readerSupportsThumbnails());
                assertEquals(1, reader.getNumThumbnails(0));
                BufferedImage thumb = reader.readThumbnail(0, 0);
                assertNotNull(thumb);
                assertEquals(16, thumb.getWidth());
            } finally {
                reader.dispose();
            }
        }

        // Read AVIF via ImageIO.read if present
        Path avifPath = Paths.get("tmp/avif_test/8bit_420.avif");
        if (Files.exists(avifPath)) {
            BufferedImage avifImg = ImageIO.read(avifPath.toFile());
            assertNotNull(avifImg);
            assertEquals(48, avifImg.getWidth());
            assertEquals(48, avifImg.getHeight());
        }
    }
}
