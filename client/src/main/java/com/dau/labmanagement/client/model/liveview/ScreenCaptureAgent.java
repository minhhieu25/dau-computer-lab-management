package com.dau.labmanagement.client.model.liveview;

import com.dau.labmanagement.shared.protocol.VideoQuality;

import java.awt.AWTException;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.Robot;
import java.awt.Toolkit;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.MemoryCacheImageOutputStream;

public final class ScreenCaptureAgent {

    public static final int WIDTH = 854;
    public static final int HEIGHT = 480;
    public static final int FPS = 5;

    private final Robot robot;
    private final Rectangle screenBounds;
    private final int width;
    private final int height;

    public ScreenCaptureAgent() throws AWTException {
        this(VideoQuality.P480);
    }

    public ScreenCaptureAgent(VideoQuality quality) throws AWTException {
        if (quality == null) {
            throw new IllegalArgumentException("Video quality is required");
        }
        width = quality.width();
        height = quality.height();
        robot = new Robot();
        screenBounds = new Rectangle(
                Toolkit.getDefaultToolkit().getScreenSize());
    }

    public byte[] captureJpeg() throws IOException {
        BufferedImage source =
                robot.createScreenCapture(screenBounds);

        BufferedImage resized = new BufferedImage(
                width, height, BufferedImage.TYPE_INT_RGB);

        Graphics2D graphics = resized.createGraphics();

        try {
            graphics.setRenderingHint(
                    RenderingHints.KEY_INTERPOLATION,
                    RenderingHints.VALUE_INTERPOLATION_BILINEAR);

            graphics.drawImage(
                    source, 0, 0, WIDTH, HEIGHT, null);
        } finally {
            graphics.dispose();
        }

        ImageWriter writer =
                ImageIO.getImageWritersByFormatName("jpeg").next();

        ByteArrayOutputStream output =
                new ByteArrayOutputStream();

        try (MemoryCacheImageOutputStream imageOutput =
                     new MemoryCacheImageOutputStream(output)) {

            writer.setOutput(imageOutput);

            ImageWriteParam parameters =
                    writer.getDefaultWriteParam();

            parameters.setCompressionMode(
                    ImageWriteParam.MODE_EXPLICIT);

            parameters.setCompressionQuality(0.25f);

            writer.write(
                    null,
                    new IIOImage(resized, null, null),
                    parameters);

            imageOutput.flush();

        } finally {
            writer.dispose();
        }

        return output.toByteArray();
    }
}