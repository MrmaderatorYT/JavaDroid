package com.ccs.javadroid.debug.jdwp;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

/**
 * The Java Debug Wire Protocol: numbered commands, answers, and events.
 *
 * <p>Any thread may send. Answers are matched to questions by a reader thread,
 * so one thread can wait for a method to return while another deals with the
 * classes that method causes to load.</p>
 */
final class JdwpConnection implements Closeable {

    private static final byte[] HELLO = "JDWP-Handshake".getBytes(StandardCharsets.US_ASCII);
    private static final int FLAG_REPLY = 0x80;

    /** The VM understood the question and declined. */
    static final class Refused extends IOException {
        final int code;

        Refused(int code) {
            super(name(code));
            this.code = code;
        }

        private static String name(int code) {
            switch (code) {
                case 10: return "The thread has ended";
                case 13: return "The thread is not paused";
                case 20: return "The object no longer exists";
                case 30: return "The frame is no longer there";
                case 99: return "Not supported by this virtual machine";
                case 101: return "Compiled without debug information";
                case 112: return "The program has ended";
                default: return "Debugger error " + code;
            }
        }
    }

    /** Widths of the VM's identifiers, which differ between 32 and 64 bits. */
    private volatile int fieldSize = 8, methodSize = 8, objectSize = 8, typeSize = 8, frameSize = 8;

    private final Socket socket;
    private final DataInputStream in;
    private final DataOutputStream out;
    private final AtomicInteger ids = new AtomicInteger();
    private final Map<Integer, CompletableFuture<In>> waiting = new ConcurrentHashMap<>();
    private volatile boolean closed;

    JdwpConnection(Socket socket) throws IOException {
        this.socket = socket;
        socket.setTcpNoDelay(true);
        in = new DataInputStream(new BufferedInputStream(socket.getInputStream()));
        out = new DataOutputStream(socket.getOutputStream());
        out.write(HELLO);
        byte[] answer = new byte[HELLO.length];
        in.readFully(answer);
        if (!Arrays.equals(answer, HELLO)) throw new IOException("Not a Java virtual machine");
    }

    /**
     * @param events called on the reader thread, which must not wait for answers
     * @param gone   called once, when the VM has hung up
     */
    void start(Consumer<In> events, Runnable gone) {
        Thread reader = new Thread(() -> {
            try {
                while (true) {
                    int length = in.readInt(), id = in.readInt(), flags = in.readUnsignedByte();
                    int code = in.readUnsignedShort();
                    byte[] body = new byte[length - 11];
                    in.readFully(body);
                    if ((flags & FLAG_REPLY) == 0) {
                        if (code == (64 << 8 | 100)) events.accept(new In(body));
                        continue;
                    }
                    CompletableFuture<In> question = waiting.remove(id);
                    if (question == null) continue;
                    if (code != 0) question.completeExceptionally(new Refused(code));
                    else question.complete(new In(body));
                }
            } catch (IOException | RuntimeException ended) {
                close();
                gone.run();
            }
        }, "jdwp-reader");
        reader.setDaemon(true);
        reader.start();
    }

    void readSizes() throws IOException {
        In sizes = ask(1, 7, new Out());
        fieldSize = sizes.integer();
        methodSize = sizes.integer();
        objectSize = sizes.integer();
        typeSize = sizes.integer();
        frameSize = sizes.integer();
    }

    CompletableFuture<In> send(int set, int command, Out body) throws IOException {
        CompletableFuture<In> answer = new CompletableFuture<>();
        int id = ids.incrementAndGet();
        waiting.put(id, answer);
        byte[] bytes = body.bytes.toByteArray();
        ByteArrayOutputStream packet = new ByteArrayOutputStream(bytes.length + 11);
        DataOutputStream p = new DataOutputStream(packet);
        p.writeInt(bytes.length + 11);
        p.writeInt(id);
        p.writeByte(0);
        p.writeByte(set);
        p.writeByte(command);
        p.write(bytes);
        synchronized (out) {
            if (closed) throw new IOException("The program has ended");
            out.write(packet.toByteArray());
            out.flush();
        }
        // Closed between the check and the reader failing everything waiting.
        if (closed) answer.completeExceptionally(new IOException("The program has ended"));
        return answer;
    }

    In ask(int set, int command, Out body) throws IOException {
        return await(send(set, command, body), 10);
    }

    static In await(CompletableFuture<In> answer, int seconds) throws IOException {
        try {
            return answer.get(seconds, TimeUnit.SECONDS);
        } catch (ExecutionException e) {
            if (e.getCause() instanceof IOException) throw (IOException) e.getCause();
            throw new IOException(e.getCause());
        } catch (TimeoutException e) {
            throw new IOException("No answer from the program in " + seconds + " s");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Interrupted");
        }
    }

    @Override public void close() {
        closed = true;
        try {
            socket.close();
        } catch (IOException ignored) {
            // It is closed either way.
        }
        for (CompletableFuture<In> w : waiting.values()) {
            w.completeExceptionally(new IOException("The program has ended"));
        }
        waiting.clear();
    }

    // ── Reading and writing ─────────────────────────────────────────────────

    final class In {
        private final byte[] data;
        private int at;

        In(byte[] data) { this.data = data; }

        /** The same packet from its beginning. */
        In again() { return new In(data); }

        int octet() { return data[at++] & 0xFF; }
        int integer() { return (int) number(4); }
        long whole() { return number(8); }
        long object() { return number(objectSize); }
        long type() { return number(typeSize); }
        long method() { return number(methodSize); }
        long field() { return number(fieldSize); }
        long frame() { return number(frameSize); }

        String text() {
            int length = integer();
            String s = new String(data, at, length, StandardCharsets.UTF_8);
            at += length;
            return s;
        }

        Location location() { return new Location(octet(), type(), method(), whole()); }

        /** A value with its tag in front. */
        Object value() { return value(octet()); }

        Object value(int tag) {
            switch (tag) {
                case 'B': return (byte) number(1);
                case 'Z': return number(1) != 0;
                case 'C': return (char) number(2);
                case 'S': return (short) number(2);
                case 'I': return (int) number(4);
                case 'J': return number(8);
                case 'F': return Float.intBitsToFloat((int) number(4));
                case 'D': return Double.longBitsToDouble(number(8));
                case 'V': return null;
                default:
                    long id = object();
                    return id == 0 ? null : new Remote(tag, id);
            }
        }

        private long number(int size) {
            long n = 0;
            for (int i = 0; i < size; i++) n = n << 8 | data[at++] & 0xFF;
            return n;
        }
    }

    Out out() { return new Out(); }

    final class Out {
        private final ByteArrayOutputStream bytes = new ByteArrayOutputStream();

        Out octet(int v) { bytes.write(v); return this; }
        Out integer(int v) { return number(v, 4); }
        Out object(long v) { return number(v, objectSize); }
        Out type(long v) { return number(v, typeSize); }
        Out method(long v) { return number(v, methodSize); }
        Out field(long v) { return number(v, fieldSize); }
        Out frame(long v) { return number(v, frameSize); }

        Out text(String s) {
            byte[] b = s.getBytes(StandardCharsets.UTF_8);
            integer(b.length);
            bytes.write(b, 0, b.length);
            return this;
        }

        Out location(Location l) { return octet(l.tag).type(l.type).method(l.method).number(l.index, 8); }

        /** A box, a {@link Remote} or null, with its tag in front. */
        Out value(Object v) {
            if (v == null) return octet('L').object(0);
            if (v instanceof Remote) return octet(((Remote) v).tag).object(((Remote) v).id);
            if (v instanceof Boolean) return octet('Z').octet((Boolean) v ? 1 : 0);
            if (v instanceof Character) return octet('C').number((Character) v, 2);
            if (v instanceof Byte) return octet('B').octet((Byte) v);
            if (v instanceof Short) return octet('S').number((Short) v, 2);
            if (v instanceof Integer) return octet('I').integer((Integer) v);
            if (v instanceof Long) return octet('J').number((Long) v, 8);
            if (v instanceof Float) return octet('F').integer(Float.floatToIntBits((Float) v));
            if (v instanceof Double) return octet('D').number(Double.doubleToLongBits((Double) v), 8);
            throw new IllegalArgumentException(v.getClass().getName());
        }

        private Out number(long v, int size) {
            for (int i = size - 1; i >= 0; i--) bytes.write((int) (v >>> 8 * i));
            return this;
        }
    }

    /** An object in the other process. */
    static final class Remote {
        final int tag;
        final long id;

        Remote(int tag, long id) {
            this.tag = tag;
            this.id = id;
        }

        @Override public boolean equals(Object o) { return o instanceof Remote && ((Remote) o).id == id; }
        @Override public int hashCode() { return Long.hashCode(id); }
    }

    static final class Location {
        final int tag;
        final long type;
        final long method;
        final long index;

        Location(int tag, long type, long method, long index) {
            this.tag = tag;
            this.type = type;
            this.method = method;
            this.index = index;
        }
    }
}
