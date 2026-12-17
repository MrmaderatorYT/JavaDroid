package com.ccs.javadroid.swing;

import static org.junit.Assert.*;

import org.junit.Test;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Base64;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import javax.imageio.ImageIO;

/** Run on a desktop JDK against the guest bridge, never the Android bridge. */
public class SwingBridgeTest {
    @Test public void pngPreservesDimensionsAndArgbPixels() throws Exception {
        int[] pixels = {0xffff0000, 0x80402010, 0xff00ff00, 0x00000000};
        BufferedImage image = ImageIO.read(new ByteArrayInputStream(SwingBridge.encodePng(pixels, 2, 2)));
        assertNotNull(image);
        assertEquals(2, image.getWidth());
        assertEquals(2, image.getHeight());
        assertEquals(pixels[0], image.getRGB(0, 0));
        assertEquals(pixels[1], image.getRGB(1, 0));
        assertEquals(pixels[2], image.getRGB(0, 1));
        assertEquals(pixels[3], image.getRGB(1, 1));
        try { SwingBridge.encodePng(pixels, 1921, 1); fail("oversized frame"); }
        catch (java.io.IOException expected) { }
        try { SwingBridge.encodePng(pixels, 3, 2); fail("short pixel buffer"); }
        catch (java.io.IOException expected) { }
    }

    public static class FakeWindow {
        final CountDownLatch events = new CountDownLatch(4);
        volatile int x, y;
        volatile String text;
        volatile boolean enter, close;
        public void dispatchTouch(int x, int y) { this.x = x; this.y = y; events.countDown(); }
        public void dispatchText(String text) { this.text = text; events.countDown(); }
        public void dispatchEnter() { enter = true; events.countDown(); }
        public void dispatchClose() { close = true; events.countDown(); }
    }

    @Test public void eventsWaitForCompleteLinesAndDispatchUtf8() throws Exception {
        Path events = Files.createTempFile("javadroid-swing-events", ".txt");
        String old = System.getProperty("javadroid.swing.events");
        try {
            System.setProperty("javadroid.swing.events", events.toString());
            FakeWindow frame = new FakeWindow();
            SwingBridge.setCompatWindow(frame);
            Files.write(events, "CLICK:12".getBytes(StandardCharsets.US_ASCII), StandardOpenOption.APPEND);
            Thread.sleep(150);
            assertEquals(4L, frame.events.getCount());
            String text = Base64.getEncoder().encodeToString("Привіт\nWorld".getBytes(StandardCharsets.UTF_8));
            Files.write(events, (":34\nTEXT:" + text + "\nENTER\nCLOSE\n").getBytes(StandardCharsets.US_ASCII), StandardOpenOption.APPEND);
            assertTrue("Events were not delivered", frame.events.await(3, TimeUnit.SECONDS));
            assertEquals(12, frame.x);
            assertEquals(34, frame.y);
            assertEquals("Привіт\nWorld", frame.text);
            assertTrue(frame.enter);
            assertTrue(frame.close);
        } finally {
            SwingBridge.postClose();
            if (old == null) System.clearProperty("javadroid.swing.events");
            else System.setProperty("javadroid.swing.events", old);
            Files.deleteIfExists(events);
        }
    }

    @Test public void unicodeTextPrecedesFrameAndDoesNotLeakIntoNextFrame() throws Exception {
        PrintStream original = System.out;
        ByteArrayOutputStream captured = new ByteArrayOutputStream();
        try {
            System.setOut(new PrintStream(captured, true, "UTF-8"));
            int[] pixels = {0xff112233};
            assertTrue(SwingBridge.drawText(pixels, 1, 1, "Привіт 🌍", 2, 3, 14, 0xffabcdef));
            assertTrue(SwingBridge.drawTextClipped(pixels, 1, 1, "Текст", 7, 8, 12,
                    0xff123456, 1, 2, 3, 4));
            assertFalse(SwingBridge.drawTextClipped(pixels, 1, 1, "x", 0, 0, 12,
                    0xff000000, 0, 0, 0, 4));
            SwingBridge.postPixels("Тест", pixels, 1, 1);
            SwingBridge.postPixels("Тест", pixels, 1, 1);
            String output = captured.toString("UTF-8");
            String text = "SWING_TEXT:2:3:14:" + 0xffabcdef + ":"
                    + Base64.getEncoder().encodeToString("Привіт 🌍".getBytes(StandardCharsets.UTF_8));
            assertTrue(output.contains(text));
            assertTrue(output.indexOf(text) < output.indexOf("SWING_FRAME:"));
            assertEquals(output.indexOf(text), output.lastIndexOf(text));
            String clipped = "SWING_CLIPPED_TEXT:7:8:12:" + 0xff123456 + ":1:2:3:4:"
                    + Base64.getEncoder().encodeToString("Текст".getBytes(StandardCharsets.UTF_8));
            assertTrue(output.contains(clipped));
            assertTrue(output.indexOf(clipped) < output.indexOf("SWING_FRAME:"));
            assertEquals(output.indexOf(clipped), output.lastIndexOf(clipped));
        } finally {
            System.setOut(original);
        }
    }

    @Test public void waitReturnsWhenWindowCloses() throws Exception {
        SwingBridge.setCompatWindow(new FakeWindow());
        CountDownLatch finished = new CountDownLatch(1);
        Thread waiter = new Thread(() -> {
            try { SwingBridge.awaitWindowsClosed(); finished.countDown(); }
            catch (InterruptedException ex) { Thread.currentThread().interrupt(); }
        });
        waiter.start();
        assertFalse(finished.await(100, TimeUnit.MILLISECONDS));
        SwingBridge.postClose();
        assertTrue(finished.await(2, TimeUnit.SECONDS));
    }
}
