package com.dau.labmanagement.shared.protocol;

/** Supported screen capture resolutions. */
public enum VideoQuality {
    P480(854, 480, "480p"),
    P720(1280, 720, "720p");

    private final int width;
    private final int height;
    private final String label;

    VideoQuality(int width, int height, String label) {
        this.width = width;
        this.height = height;
        this.label = label;
    }

    public int width() {
        return width;
    }

    public int height() {
        return height;
    }

    public String label() {
        return label;
    }

    public static VideoQuality fromDimensions(int width, int height) {
        for (VideoQuality quality : values()) {
            if (quality.width == width && quality.height == height) {
                return quality;
            }
        }
        throw new IllegalArgumentException(
                "Unsupported video resolution: " + width + "x" + height);
    }
}
