package com.nilsson.backend.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;

/** Hashes are stored in the database, so the same file must keep giving the same value. */
class DHashStabilityTest {

    @TempDir
    Path dir;

    @Test
    void sameInputGivesTheStoredHash() throws IOException {
        DHashService service = new DHashService();

        long[] hashes = {
                service.calculateDHash(noise("rgb.png", BufferedImage.TYPE_INT_RGB, 320, 200)),
                service.calculateDHash(noise("alpha.png", BufferedImage.TYPE_INT_ARGB, 101, 333)),
                service.calculateDHash(noise("gray.png", BufferedImage.TYPE_BYTE_GRAY, 64, 64)),
                service.calculateDHash(noise("photo.jpg", BufferedImage.TYPE_INT_RGB, 500, 375))
        };

        assertArrayEquals(new long[]{
                5949979215998126626L, -5174616068523945850L, -5416281808527473588L, 1464910250914880584L}, hashes);
    }

    /** Coloured blocks from a fixed seed, partly transparent where the type allows it. */
    private File noise(String name, int type, int width, int height) throws IOException {
        BufferedImage image = new BufferedImage(width, height, type);
        Graphics2D g = image.createGraphics();
        Random random = new Random(name.hashCode());
        for (int i = 0; i < 60; i++) {
            g.setColor(new Color(random.nextInt(256), random.nextInt(256), random.nextInt(256),
                    128 + random.nextInt(128)));
            g.fillRect(random.nextInt(width), random.nextInt(height),
                    1 + random.nextInt(width / 2), 1 + random.nextInt(height / 2));
        }
        g.dispose();
        File file = dir.resolve(name).toFile();
        ImageIO.write(image, name.substring(name.indexOf('.') + 1), file);
        return file;
    }
}
