package com.dau.labmanagement.server.model.service.projection;

import com.dau.labmanagement.shared.protocol.projection.ProjectionConfig;
import com.dau.labmanagement.shared.protocol.VideoQuality;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.MemoryCacheImageOutputStream;

import java.awt.AWTException;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.Robot;
import java.awt.Toolkit;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;

/** Captures and compresses the teacher's primary screen. */
public final class ProjectionScreenCapture {

    private final Robot robot;
    private final int width;
    private final int height;

    public ProjectionScreenCapture() throws AWTException {
        this(ProjectionConfig.WIDTH, ProjectionConfig.HEIGHT);
    }

    public ProjectionScreenCapture(int width, int height) throws AWTException {
        VideoQuality.fromDimensions(width, height);
        this.width = width;
        this.height = height;
        robot = new Robot();
    }

    public byte[] capture() throws IOException {
        Rectangle bounds = new Rectangle(
                Toolkit.getDefaultToolkit().getScreenSize());

        BufferedImage source = robot.createScreenCapture(bounds);

        BufferedImage resized = new BufferedImage(
                width,
                height,
                BufferedImage.TYPE_INT_RGB);

        Graphics2D graphics = resized.createGraphics();

        try {
            graphics.setRenderingHint(
                    RenderingHints.KEY_INTERPOLATION,
                    RenderingHints.VALUE_INTERPOLATION_BILINEAR);

            double scale = Math.min(
                    (double) resized.getWidth() / source.getWidth(),
                    (double) resized.getHeight() / source.getHeight());

            int width = (int) (source.getWidth() * scale);
            int height = (int) (source.getHeight() * scale);

            graphics.drawImage(
                    source,
                    (resized.getWidth() - width) / 2,
                    (resized.getHeight() - height) / 2,
                    width, height, null);

        } finally {
            graphics.dispose();
            source.flush();
        }

        ImageWriter writer = ImageIO
                .getImageWritersByFormatName("jpeg").next();

        ByteArrayOutputStream bytes = new ByteArrayOutputStream();

        try (var output = new MemoryCacheImageOutputStream(bytes)) {
            writer.setOutput(output);

            ImageWriteParam parameters = writer.getDefaultWriteParam();

            parameters.setCompressionMode(
                    ImageWriteParam.MODE_EXPLICIT);

            parameters.setCompressionQuality(0.35f);

            writer.write(
                    null,
                    new IIOImage(resized, null, null),
                    parameters);

            output.flush();

        } finally {
            writer.dispose();
            resized.flush();
        }

        return bytes.toByteArray();
    }
}
