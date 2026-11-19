/*
 * Copyright (c) 2026 by Naohide Sano, All rights reserved.
 *
 * Programmed by Naohide Sano
 */

package vavi.image.heicdec.imageio;

import java.awt.image.BufferedImage;
import java.awt.image.DataBufferByte;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import javax.imageio.ImageReadParam;
import javax.imageio.ImageReader;
import javax.imageio.ImageTypeSpecifier;
import javax.imageio.metadata.IIOMetadata;
import javax.imageio.spi.ImageReaderSpi;
import javax.imageio.stream.ImageInputStream;

import vavi.image.heicdec.Heic;
import vavi.image.heicdec.HeicContext;
import vavi.image.heicdec.HeicDoc;


/**
 * HeicImageReader — Java ImageIO {@link ImageReader} for HEIC, HEIF, and AVIF images.
 *
 * @author <a href="mailto:umjammer@gmail.com">Naohide Sano</a> (nsano)
 */
public class HeicImageReader extends ImageReader {

    private HeicContext ctx;
    private HeicDoc doc;
    private Heic.ImageInfo imageInfo;
    private Heic.SequenceInfo sequenceInfo;
    private String lastError;

    public HeicImageReader(ImageReaderSpi originatingProvider) {
        super(originatingProvider);
    }

    private void ensureOpened() throws IOException {
        if (doc != null) return;
        if (!(input instanceof ImageInputStream iis)) {
            throw new IllegalStateException("Input is not an ImageInputStream");
        }
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        byte[] buf = new byte[16384];
        int n;
        while ((n = iis.read(buf)) >= 0) {
            if (n > 0) baos.write(buf, 0, n);
        }
        byte[] data = baos.toByteArray();
        lastError = null;
        ctx = new HeicContext((sev, msg) -> {
            if (sev == Heic.Severity.ERROR || sev == Heic.Severity.FATAL) {
                lastError = msg;
            }
        });
        doc = HeicDoc.open(ctx, data, data.length);
        if (doc == null) {
            throw new IOException("Failed to open HEIC/HEIF/AVIF document"
                    + (lastError != null ? ": " + lastError : ""));
        }
        imageInfo = doc.info();
        if (imageInfo == null) {
            throw new IOException("Failed to read HEIC/HEIF/AVIF image info");
        }
        Heic.SequenceInfo si = new Heic.SequenceInfo();
        if (doc.sequenceInfo(si) == 0 && si.frameCount > 0) {
            sequenceInfo = si;
        } else {
            sequenceInfo = null;
        }
    }

    @Override
    public int getNumImages(boolean allowSearch) throws IOException {
        ensureOpened();
        return sequenceInfo != null ? sequenceInfo.frameCount : 1;
    }

    private void checkIndex(int imageIndex) throws IOException {
        int count = getNumImages(true);
        if (imageIndex < 0 || imageIndex >= count) {
            throw new IndexOutOfBoundsException("imageIndex=" + imageIndex + ", numImages=" + count);
        }
    }

    @Override
    public int getWidth(int imageIndex) throws IOException {
        checkIndex(imageIndex);
        return imageInfo.width;
    }

    @Override
    public int getHeight(int imageIndex) throws IOException {
        checkIndex(imageIndex);
        return imageInfo.height;
    }

    @Override
    public Iterator<ImageTypeSpecifier> getImageTypes(int imageIndex) throws IOException {
        checkIndex(imageIndex);
        List<ImageTypeSpecifier> types = new ArrayList<>();
        if (imageInfo.hasAlpha) {
            types.add(ImageTypeSpecifier.createFromBufferedImageType(BufferedImage.TYPE_4BYTE_ABGR));
            types.add(ImageTypeSpecifier.createFromBufferedImageType(BufferedImage.TYPE_INT_ARGB));
        } else {
            types.add(ImageTypeSpecifier.createFromBufferedImageType(BufferedImage.TYPE_3BYTE_BGR));
            types.add(ImageTypeSpecifier.createFromBufferedImageType(BufferedImage.TYPE_INT_RGB));
        }
        return types.iterator();
    }

    @Override
    public IIOMetadata getStreamMetadata() {
        return null;
    }

    @Override
    public IIOMetadata getImageMetadata(int imageIndex) {
        return null;
    }

    private static BufferedImage toBufferedImage(Heic.Image img, boolean hasAlpha) {
        int w = img.width;
        int h = img.height;
        if (hasAlpha) {
            BufferedImage bi = new BufferedImage(w, h, BufferedImage.TYPE_4BYTE_ABGR);
            byte[] dst = ((DataBufferByte) bi.getRaster().getDataBuffer()).getData();
            byte[] src = img.data;
            int stride = img.stride;
            for (int y = 0; y < h; y++) {
                int sRow = y * stride;
                int dRow = y * w * 4;
                for (int x = 0; x < w; x++) {
                    int sp = sRow + x * 4;
                    int dp = dRow + x * 4;
                    dst[dp] = src[sp + 3];     // A
                    dst[dp + 1] = src[sp];     // B
                    dst[dp + 2] = src[sp + 1]; // G
                    dst[dp + 3] = src[sp + 2]; // R
                }
            }
            return bi;
        } else {
            BufferedImage bi = new BufferedImage(w, h, BufferedImage.TYPE_3BYTE_BGR);
            byte[] dst = ((DataBufferByte) bi.getRaster().getDataBuffer()).getData();
            byte[] src = img.data;
            int stride = img.stride;
            int rowBytes = w * 3;
            for (int y = 0; y < h; y++) {
                System.arraycopy(src, y * stride, dst, y * rowBytes, rowBytes);
            }
            return bi;
        }
    }

    @Override
    public BufferedImage read(int imageIndex, ImageReadParam param) throws IOException {
        checkIndex(imageIndex);
        boolean hasAlpha = imageInfo.hasAlpha;
        Heic.Format fmt = hasAlpha ? Heic.Format.BGRA : Heic.Format.BGR;
        Heic.Image decoded;
        if (sequenceInfo != null) {
            decoded = doc.decodeSequenceFrame(imageIndex, fmt);
        } else {
            decoded = doc.decode(fmt);
        }
        if (decoded == null) {
            throw new IOException("Failed to decode image " + imageIndex
                    + (lastError != null ? ": " + lastError : ""));
        }
        return toBufferedImage(decoded, hasAlpha);
    }

    @Override
    public boolean readerSupportsThumbnails() {
        return true;
    }

    @Override
    public int getNumThumbnails(int imageIndex) throws IOException {
        checkIndex(imageIndex);
        return (imageIndex == 0 && imageInfo.hasThumbnail) ? 1 : 0;
    }

    @Override
    public BufferedImage readThumbnail(int imageIndex, int thumbnailIndex) throws IOException {
        checkIndex(imageIndex);
        if (imageIndex != 0 || thumbnailIndex != 0 || !imageInfo.hasThumbnail) {
            throw new IndexOutOfBoundsException("thumbnailIndex=" + thumbnailIndex);
        }
        Heic.Image thumb = doc.decodeThumbnail(Heic.Format.BGR);
        if (thumb == null) {
            throw new IOException("Failed to decode thumbnail");
        }
        return toBufferedImage(thumb, false);
    }

    @Override
    public void setInput(Object input, boolean seekForwardOnly, boolean ignoreMetadata) {
        super.setInput(input, seekForwardOnly, ignoreMetadata);
        resetState();
    }

    @Override
    public void dispose() {
        resetState();
        super.dispose();
    }

    private void resetState() {
        if (doc != null) {
            doc.close();
            doc = null;
        }
        ctx = null;
        imageInfo = null;
        sequenceInfo = null;
        lastError = null;
    }
}
