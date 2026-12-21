package com.nilsson.backend.service;

import net.coobird.thumbnailator.util.exif.ExifUtils;
import net.coobird.thumbnailator.util.exif.Orientation;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.ImageTypeSpecifier;
import javax.imageio.stream.ImageInputStream;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.util.Iterator;

/** The way to decode a whole image for indexing: within a memory budget sized from the heap. */
final class ImageDecoder {

    private static final MemoryBudget BUDGET = new MemoryBudget(Runtime.getRuntime().maxMemory() / 2);

    /** What the copies made while hashing and resizing take per pixel, on top of the image. */
    private static final int WORKING_BYTES_PER_PIXEL = 6;

    private ImageDecoder() {
    }

    /** The pixels as stored, and the EXIF orientation of a JPEG (null if it has none). */
    record Decoded(BufferedImage image, Orientation orientation) {
    }

    interface Use<T> {
        T apply(Decoded decoded) throws IOException;
    }

    static <T> T decode(File file, Use<T> use) throws IOException {
        return decode(file, BUDGET, use);
    }

    /** Holds its share of the budget until {@code use} returns. */
    static <T> T decode(File file, MemoryBudget budget, Use<T> use) throws IOException {
        try (ImageInputStream in = ImageIO.createImageInputStream(file)) {
            Iterator<ImageReader> readers = in == null ? null : ImageIO.getImageReaders(in);
            if (readers == null || !readers.hasNext()) {
                throw new IOException("Unsupported or unreadable image: " + file.getName());
            }
            ImageReader reader = readers.next();
            try {
                reader.setInput(in);
                long pixels = (long) reader.getWidth(0) * reader.getHeight(0);
                long needed = pixels * (bytesPerPixel(reader) + WORKING_BYTES_PER_PIXEL);
                try (MemoryBudget.Reservation reservation = budget.reserve(needed)) {
                    if (reservation == null) {
                        throw new IOException("Image is too large to decode: " + pixels + " pixels");
                    }
                    return use.apply(new Decoded(reader.read(0), orientation(reader)));
                }
            } finally {
                reader.dispose();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new InterruptedIOException("Interrupted while waiting to decode " + file.getName());
        }
    }

    private static int bytesPerPixel(ImageReader reader) throws IOException {
        Iterator<ImageTypeSpecifier> types = reader.getImageTypes(0);
        return types.hasNext() ? (types.next().getColorModel().getPixelSize() + 7) / 8 : 4;
    }

    private static Orientation orientation(ImageReader reader) {
        try {
            return "JPEG".equalsIgnoreCase(reader.getFormatName()) ? ExifUtils.getExifOrientation(reader, 0) : null;
        } catch (Exception e) {
            return null; // broken EXIF: show the image as stored, as Thumbnailator does
        }
    }
}
