/*
 * Copyright (c) 2026 by Naohide Sano, All rights reserved.
 *
 * Programmed by Naohide Sano
 */

package vavi.image.heicdec.imageio;

import java.io.IOException;
import java.util.Locale;
import javax.imageio.ImageReader;
import javax.imageio.spi.ImageReaderSpi;
import javax.imageio.stream.ImageInputStream;

import vavi.image.heicdec.Heic;


/**
 * HeicImageReaderSpi — Java ImageIO SPI for HEIC, HEIF, and AVIF images.
 *
 * @author <a href="mailto:umjammer@gmail.com">Naohide Sano</a> (nsano)
 */
public class HeicImageReaderSpi extends ImageReaderSpi {

    private static final String VENDOR_NAME = "vavi";
    private static final String VERSION = "0.0.1";
    private static final String[] NAMES = { "heic", "heif", "avif", "HEIC", "HEIF", "AVIF" };
    private static final String[] SUFFIXES = { "heic", "heif", "avif" };
    private static final String[] MIME_TYPES = {
            "image/heic", "image/heif", "image/avif",
            "image/heic-sequence", "image/heif-sequence", "image/avif-sequence"
    };
    private static final String READER_CLASS_NAME = HeicImageReader.class.getName();

    private static final int[] SUPPORTED_BRANDS = {
            Heic.fcc('h', 'e', 'i', 'c'),
            Heic.fcc('h', 'e', 'i', 'x'),
            Heic.fcc('h', 'e', 'v', 'c'),
            Heic.fcc('h', 'e', 'v', 'x'),
            Heic.fcc('h', 'e', 'i', 'm'),
            Heic.fcc('h', 'e', 'i', 's'),
            Heic.fcc('h', 'e', 'v', 'm'),
            Heic.fcc('h', 'e', 'v', 's'),
            Heic.fcc('m', 'i', 'f', '1'),
            Heic.fcc('m', 'i', 'f', '2'),
            Heic.fcc('m', 'i', 'f', '3'),
            Heic.fcc('m', 's', 'f', '1'),
            Heic.fcc('a', 'v', 'i', 'f'),
            Heic.fcc('a', 'v', 'i', 's'),
    };

    public HeicImageReaderSpi() {
        super(
                VENDOR_NAME,
                VERSION,
                NAMES,
                SUFFIXES,
                MIME_TYPES,
                READER_CLASS_NAME,
                new Class<?>[] { ImageInputStream.class },
                null,
                false,
                null, null, null, null,
                false,
                null, null, null, null
        );
    }

    private static boolean isSupportedBrand(int brand) {
        for (int b : SUPPORTED_BRANDS) {
            if (b == brand) return true;
        }
        return false;
    }

    @Override
    public boolean canDecodeInput(Object source) throws IOException {
        if (!(source instanceof ImageInputStream stream)) {
            return false;
        }
        byte[] header = new byte[64];
        stream.mark();
        int read;
        try {
            read = stream.read(header);
        } finally {
            stream.reset();
        }
        if (read < 12) return false;

        int boxSize = Heic.rb32(header, 0);
        int boxType = Heic.readFcc(header, 4);
        if (boxType != Heic.BOX_FTYP) return false;
        if (boxSize < 12) return false;

        int majorBrand = Heic.readFcc(header, 8);
        if (isSupportedBrand(majorBrand)) return true;

        int limit = Math.min(boxSize, read);
        for (int off = 16; off + 4 <= limit; off += 4) {
            int compat = Heic.readFcc(header, off);
            if (isSupportedBrand(compat)) return true;
        }
        return false;
    }

    @Override
    public ImageReader createReaderInstance(Object extension) {
        return new HeicImageReader(this);
    }

    @Override
    public String getDescription(Locale locale) {
        return "Pure Java HEIC/HEIF/AVIF Image Reader (heicdec + dav1d)";
    }
}
