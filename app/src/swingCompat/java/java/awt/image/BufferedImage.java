package java.awt.image;

import java.awt.Graphics;
import java.awt.VirtualGraphics2D;

public class BufferedImage {
    public static final int TYPE_INT_RGB = 1;
    public static final int TYPE_INT_ARGB = 2;

    private final int width;
    private final int height;
    private final int[] pixels;

    public BufferedImage(int width, int height, int imageType) {
        this.width = Math.max(1, width);
        this.height = Math.max(1, height);
        this.pixels = new int[this.width * this.height];
        // default background white
        for (int i = 0; i < pixels.length; i++) {
            pixels[i] = 0xFFF0F0F0;
        }
    }

    public int getWidth() {
        return width;
    }

    public int getHeight() {
        return height;
    }

    public void setRGB(int x, int y, int rgb) {
        if (x >= 0 && x < width && y >= 0 && y < height) {
            pixels[y * width + x] = rgb;
        }
    }

    public int getRGB(int x, int y) {
        if (x >= 0 && x < width && y >= 0 && y < height) {
            return pixels[y * width + x];
        }
        return 0;
    }

    public int[] getRGB(int startX, int startY, int w, int h, int[] rgbArray, int offset, int scansize) {
        if (rgbArray == null) {
            rgbArray = new int[offset + h * scansize];
        }
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                rgbArray[offset + y * scansize + x] = getRGB(startX + x, startY + y);
            }
        }
        return rgbArray;
    }

    public int[] getPixels() {
        return pixels;
    }

    public Graphics createGraphics() {
        return new VirtualGraphics2D(this);
    }
}
