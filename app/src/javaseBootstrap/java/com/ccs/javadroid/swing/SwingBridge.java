package com.ccs.javadroid.swing;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.zip.CRC32;
import java.util.zip.DeflaterOutputStream;

/** Transport between a patched Swing window in Java SE and its Android viewer. */
public final class SwingBridge {
    private static final String PREFIX = "\u001eJAVADROID:";
    private static final int MAX_DIMENSION = 1920;
    private static final int MAX_PIXELS = 4_000_000;
    private static final int MAX_EVENT_LENGTH = 8 * 1024 * 1024;
    private static volatile Object window;
    private static boolean monitorStarted;
    private static String lastTitle;
    private static final ThreadLocal<List<String>> TEXT = ThreadLocal.withInitial(ArrayList::new);

    private SwingBridge() {}

    public static synchronized void setCompatWindow(Object frame) {
        window = frame;
        if (monitorStarted) return;
        String path = System.getProperty("javadroid.swing.events");
        if (path == null || path.isEmpty()) {
            System.out.println("Swing viewer input is unavailable: event file is not configured.");
            return;
        }
        monitorStarted = true;
        Thread monitor = new Thread(() -> readEvents(new File(path)), "Swing viewer input");
        monitor.setDaemon(true);
        monitor.start();
    }

    public static void postPixels(String title, int[] pixels, int width, int height) {
        List<String> textCommands = TEXT.get();
        try {
            byte[] png = encodePng(pixels, width, height);
            synchronized (SwingBridge.class) {
                String actualTitle = title == null ? "" : title;
                if (!actualTitle.equals(lastTitle)) {
                    emit("SWING_TITLE:" + base64(actualTitle));
                    lastTitle = actualTitle;
                }
                for (String command : textCommands) emit(command);
                emit("SWING_FRAME:" + Base64.getEncoder().encodeToString(png));
            }
        } catch (Exception error) {
            System.out.println("Swing viewer could not encode a frame: " + error);
        } finally {
            TEXT.remove();
        }
    }

    /** Records Unicode text for the viewer to paint over this thread's next frame. */
    public static boolean drawText(int[] pixels, int width, int height, String text,
                                   int x, int baseline, int size, int color) {
        if (!canDrawText(pixels, width, height, text, size)) return false;
        List<String> commands = TEXT.get();
        commands.add("SWING_TEXT:" + x + ":" + baseline + ":" + size + ":" + color + ":" + base64(text));
        return true;
    }

    /** Records Unicode text clipped to an image-space rectangle for the next frame. */
    public static boolean drawTextClipped(int[] pixels, int width, int height, String text,
                                          int x, int baseline, int size, int color,
                                          int clipX, int clipY, int clipWidth, int clipHeight) {
        if (clipWidth <= 0 || clipHeight <= 0 || !canDrawText(pixels, width, height, text, size)) return false;
        List<String> commands = TEXT.get();
        commands.add("SWING_CLIPPED_TEXT:" + x + ":" + baseline + ":" + size + ":" + color + ":"
                + clipX + ":" + clipY + ":" + clipWidth + ":" + clipHeight + ":" + base64(text));
        return true;
    }

    private static boolean canDrawText(int[] pixels, int width, int height, String text, int size) {
        if (text == null || pixels == null || width <= 0 || height <= 0
                || width > MAX_DIMENSION || height > MAX_DIMENSION
                || (long) width * height > MAX_PIXELS || pixels.length < (long) width * height
                || size <= 0 || text.length() > 65536) return false;
        return TEXT.get().size() < 4096;
    }

    public static void showKeyboard(String text, boolean multiline) {
        emit("SWING_INPUT:" + multiline + ":" + base64(text == null ? "" : text));
    }

    public static synchronized void postClose() {
        window = null;
        lastTitle = null;
        emit("SWING_CLOSE");
        SwingBridge.class.notifyAll();
    }

    /** Waits for the currently displayed compatibility window to close. */
    public static synchronized void awaitWindowsClosed() throws InterruptedException {
        while (window != null) SwingBridge.class.wait();
    }

    private static String base64(String text) {
        return Base64.getEncoder().encodeToString(text.getBytes(StandardCharsets.UTF_8));
    }
    private static void emit(String message) {
        // One println call prevents interleaving between viewer protocol messages.
        System.out.println(PREFIX + message);
    }

    /** Encodes straight ARGB pixels as a standards-compliant RGBA PNG without AWT. */
    public static byte[] encodePng(int[] pixels, int width, int height) throws IOException {
        long count = (long) width * height;
        if (width <= 0 || height <= 0 || width > MAX_DIMENSION || height > MAX_DIMENSION
                || count > MAX_PIXELS || pixels == null || pixels.length < count)
            throw new IOException("Invalid Swing frame dimensions or pixels");
        ByteArrayOutputStream data = new ByteArrayOutputStream();
        try (DeflaterOutputStream compressed = new DeflaterOutputStream(data)) {
            byte[] row = new byte[1 + width * 4];
            for (int y = 0; y < height; y++) {
                row[0] = 0; // PNG filter: none
                int position = 1;
                for (int x = 0; x < width; x++) {
                    int color = pixels[y * width + x];
                    row[position++] = (byte) (color >>> 16);
                    row[position++] = (byte) (color >>> 8);
                    row[position++] = (byte) color;
                    row[position++] = (byte) (color >>> 24);
                }
                compressed.write(row);
            }
        }
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        DataOutputStream png = new DataOutputStream(bytes);
        png.write(new byte[]{(byte) 137, 80, 78, 71, 13, 10, 26, 10});
        ByteArrayOutputStream headerBytes = new ByteArrayOutputStream(13);
        DataOutputStream header = new DataOutputStream(headerBytes);
        header.writeInt(width); header.writeInt(height);
        header.writeByte(8); header.writeByte(6); // 8-bit RGBA
        header.writeByte(0); header.writeByte(0); header.writeByte(0);
        writeChunk(png, "IHDR", headerBytes.toByteArray());
        writeChunk(png, "IDAT", data.toByteArray());
        writeChunk(png, "IEND", new byte[0]);
        png.flush();
        return bytes.toByteArray();
    }

    private static void writeChunk(DataOutputStream out, String type, byte[] payload) throws IOException {
        byte[] name = type.getBytes(StandardCharsets.US_ASCII);
        CRC32 crc = new CRC32(); crc.update(name); crc.update(payload);
        out.writeInt(payload.length); out.write(name); out.write(payload); out.writeInt((int) crc.getValue());
    }

    private static void readEvents(File path) {
        long position = 0;
        StringBuilder pending = new StringBuilder();
        boolean discard = false;
        boolean reported = false;
        for (;;) {
            if (window == null) {
                try { Thread.sleep(50); }
                catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); return; }
                continue;
            }
            try (RandomAccessFile input = new RandomAccessFile(path, "r")) {
                if (input.length() < position) { position = 0; pending.setLength(0); discard = false; }
                input.seek(position);
                int c;
                while ((c = input.read()) != -1) {
                    position++;
                    if (c == '\n') {
                        if (!discard) dispatch(pending.toString());
                        pending.setLength(0); discard = false;
                    } else if (!discard) {
                        if (pending.length() >= MAX_EVENT_LENGTH) { pending.setLength(0); discard = true; }
                        else if (c != '\r') pending.append((char)c);
                    }
                }
                reported = false;
            } catch (IOException error) {
                if (!reported) {
                    System.out.println("Swing viewer input is unavailable: " + error.getMessage());
                    reported = true;
                }
            }
            try { Thread.sleep(50); }
            catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); return; }
        }
    }

    private static void dispatch(String event) {
        Object target = window;
        if (target == null) return;
        try {
            if (event.startsWith("CLICK:")) {
                String[] coordinates = event.substring(6).split(":", -1);
                if (coordinates.length != 2) throw new IllegalArgumentException("invalid coordinates");
                invoke(target, "dispatchTouch", new Class<?>[]{int.class, int.class},
                        Integer.parseInt(coordinates[0]), Integer.parseInt(coordinates[1]));
            } else if (event.startsWith("TEXT:")) {
                String text = new String(Base64.getDecoder().decode(event.substring(5)), StandardCharsets.UTF_8);
                invoke(target, "dispatchText", new Class<?>[]{String.class}, text);
            } else if (event.equals("ENTER")) invoke(target, "dispatchEnter", new Class<?>[0]);
            else if (event.equals("CLOSE")) invoke(target, "dispatchClose", new Class<?>[0]);
        } catch (Exception error) {
            System.out.println("Swing viewer input failed: " + error);
        }
    }

    private static void invoke(Object target, String name, Class<?>[] types, Object... args) throws Exception {
        Method method = target.getClass().getMethod(name, types);
        method.invoke(target, args);
    }
}
