package com.dau.labmanagement.client.model.liveview;

import org.junit.jupiter.api.Test;

import java.awt.Color;
import java.awt.image.BufferedImage;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ScreenCaptureAgentTest {

    @Test
    void scalesTheEntireCaptureToTheSelectedQuality() {
        BufferedImage source =
                new BufferedImage(16, 9, BufferedImage.TYPE_INT_RGB);
        source.setRGB(15, 8, Color.BLUE.getRGB());

        BufferedImage resized =
                ScreenCaptureAgent.resizeForQuality(source, 1280, 720);

        assertEquals(1280, resized.getWidth());
        assertEquals(720, resized.getHeight());
        assertEquals(Color.BLUE.getRGB(), resized.getRGB(1279, 719));

        source.flush();
        resized.flush();
    }
}
