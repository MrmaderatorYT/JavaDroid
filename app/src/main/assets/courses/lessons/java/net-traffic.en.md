# Traffic: counting, compression, throttling

Every five seconds an app asks the server: "any news?". The server responds with two bytes: `{}`. How much is that per month? It feels like nothing at all. Let us calculate:

```java run
int body = 2;                  // {}
int requestHeaders = 350;      // address, cookies, User-Agent...
int responseHeaders = 250;
int packets = 4 * 40;          // IP and TCP headers, ACKs
int perPoll = body + requestHeaders + responseHeaders + packets;

long polls = 30L * 24 * 3600 / 5;
System.out.println("requests: " + polls);
System.out.println("useful:   " + polls * body / 1_000_000.0 + " MB");
System.out.println("in fact:  " + polls * perPoll / 1_000_000 + " MB");
```
```output
requests: 518400
useful:   1.0368 MB
in fact:  395 MB
```

The header sizes are approximate, but the order of magnitude is right: nearly 400 megabytes, one of which is useful. On top of that, every request wakes up the radio module, and that costs battery. Somebody pays for traffic, the user with money and you with servers, so in this lesson we learn to count it, reduce it and limit it.

## Measure first

There is no point in optimising blindly. To find out how many bytes went through, you do not have to rewrite anything in the program: it is enough to insert a layer of your own into the chain of streams. You have already built such Russian dolls with a cipher and with a counter of calls:

```java run jvm
import java.io.*;
import java.net.*;

public class Main {
    static class CountingInput extends FilterInputStream {
        long count;
        CountingInput(InputStream in) { super(in); }
        @Override public int read() throws IOException {
            int b = super.read();
            if (b != -1) count++;
            return b;
        }
        @Override public int read(byte[] b, int off, int len)
                throws IOException {
            int n = super.read(b, off, len);
            if (n > 0) count += n;
            return n;
        }
    }

    static class CountingOutput extends FilterOutputStream {
        long count;
        CountingOutput(OutputStream out) { super(out); }
        @Override public void write(int b) throws IOException {
            out.write(b);
            count++;
        }
        @Override public void write(byte[] b, int off, int len)
                throws IOException {
            out.write(b, off, len);
            count += len;
        }
    }

    public static void main(String[] args) throws IOException {
        InetAddress local = InetAddress.getLoopbackAddress();
        try (ServerSocket server = new ServerSocket(0, 50, local);
             Socket client = new Socket(local, server.getLocalPort());
             Socket peer = server.accept()) {
            var out = new CountingOutput(client.getOutputStream());
            var in = new CountingInput(client.getInputStream());

            out.write("GET / HTTP/1.1\r\nHost: x\r\n\r\n".getBytes());
            peer.getOutputStream().write(
                    "HTTP/1.1 204 No Content\r\n\r\n".getBytes());
            peer.shutdownOutput();
            in.transferTo(OutputStream.nullOutputStream());

            System.out.println("sent     " + out.count);
            System.out.println("received " + in.count);
        }
    }
}
```
```output
sent     27
received 27
```

There are two places where nearly everybody goes wrong. When reading, you have to allow for −1, otherwise the end of the stream takes a byte off the counter. When writing, you have to override the method with an array: without that, `FilterOutputStream` passes the array on *one byte at a time*. The result would be right and the speed dreadful.

The counter counts the bytes of your protocol. It does not see IP and TCP headers or retransmitted packets. Only the system knows the full picture: on Android it is available from the class `android.net.TrafficStats`, broken down by app.

## Compression

Text is full of repetition. In a JSON list of a thousand products the word `"price"` is written a thousand times. **gzip** finds the repeated pieces and replaces them with short references back, and it encodes frequent characters more briefly than rare ones. Let us see what that gives for different data:

```java run
import java.io.*;
import java.util.*;
import java.util.zip.*;

public class Main {
    static byte[] gzip(byte[] data) throws IOException {
        var bytes = new ByteArrayOutputStream();
        try (var out = new GZIPOutputStream(bytes)) {
            out.write(data);
        }                                  // close writes the trailer!
        return bytes.toByteArray();
    }

    static void show(String name, byte[] data) throws IOException {
        int packed = gzip(data).length;
        System.out.println(name + ": " + data.length + " -> " + packed
                + " (" + 100 * packed / data.length + "%)");
    }

    public static void main(String[] args) throws IOException {
        Random random = new Random(1);
        StringBuilder json = new StringBuilder("[");
        for (int i = 0; i < 1000; i++) {
            json.append("{\"id\":").append(i)
                    .append(",\"price\":").append(random.nextInt(100_000))
                    .append(",\"inStock\":true},");
        }
        byte[] noise = new byte[30_000];
        random.nextBytes(noise);

        show("JSON", json.toString().getBytes());
        show("noise", noise);
        show("OK  ", "OK".getBytes());
        show("twice", gzip(json.toString().getBytes()));
    }
}
```
```output any
JSON: 39781 -> 6195 (15%)
noise: 30000 -> 30028 (100%)
OK  : 2 -> 22 (1100%)
twice: 6195 -> 6211 (100%)
```

The JSON slimmed down more than sixfold, which is typical of text with repeating names. The other lines show the limits.

- **Random data does not compress.** There is no repetition, so only the wrapper is added. JPEG, MP4 and ZIP behave the same way: they have been compressed already.
- **Small things grow.** The gzip wrapper weighs about 20 bytes. Compressing responses of less than a few hundred bytes is pointless.
- **Twice does not work.** The first compression has removed all the repetition.

In HTTP, compression is agreed on with headers. The client writes `Accept-Encoding: gzip`, and the server, if it agrees, responds with `Content-Encoding: gzip`. The `HttpClient` from the last lesson does **not do this by itself**: you add the header by hand and wrap the body in a `GZIPInputStream` yourself. `HttpURLConnection` on Android and OkHttp do it all behind the scenes.

> [!WARNING]
> Compressed data can be a bomb. A megabyte of zeros turns into a kilobyte, and it works the other way round too: a response of one megabyte can unpack into a whole gigabyte. When you unpack something from a stranger, count the *output* bytes and stop at a limit. Never call `readAllBytes()` on a stranger's `GZIPInputStream`.

:::quiz
A server serves JPEG photos and has turned on gzip for them. What will it get?
- [ ] Half the traffic at the price of processor time
- [x] The same traffic and a processor working in vain
- [ ] An error, because gzip works only with text
- [ ] Poorer image quality
! JPEG is compressed already, and there is practically no repetition left in it. gzip accepts any bytes and restores them exactly, so there will be neither an error nor a loss of quality. Just wasted work on both sides.
:::

## Not asking twice: ETag

The cheapest byte is the one that was never sent. A logo, a list of cities or a reference table changes once a month and is downloaded every day. So the server adds an `ETag` to its response, a label for the version of the contents, usually a hash. Next time the client asks: "I have version `v7`, is there a newer one?". If not, `304 Not Modified` arrives **without a body**.

```java run jvm
import com.sun.net.httpserver.HttpServer;
import java.net.*;
import java.net.http.*;

public class Main {
    static String etag = "\"v7\"";
    static byte[] content = new byte[50_000];

    static HttpServer start() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress(
                InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/cities", x -> {
            x.getResponseHeaders().set("ETag", etag);
            if (etag.equals(x.getRequestHeaders()
                    .getFirst("If-None-Match"))) {
                x.sendResponseHeaders(304, -1);
            } else {
                x.sendResponseHeaders(200, content.length);
                x.getResponseBody().write(content);
            }
            x.close();
        });
        server.start();
        return server;
    }

    public static void main(String[] args) throws Exception {
        HttpServer server = start();
        HttpClient client = HttpClient.newHttpClient();
        URI uri = URI.create("http://127.0.0.1:"
                + server.getAddress().getPort() + "/cities");
        String known = null;
        for (int i = 1; i <= 3; i++) {
            if (i == 3) etag = "\"v8\"";         // the data was updated
            var b = HttpRequest.newBuilder(uri);
            if (known != null) b.header("If-None-Match", known);
            var r = client.send(b.build(),
                    HttpResponse.BodyHandlers.ofByteArray());
            known = r.headers().firstValue("ETag").orElse(null);
            System.out.println(r.statusCode() + ", body "
                    + r.body().length + ", version " + known);
        }
        server.stop(0);
    }
}
```
```output
200, body 50000, version "v7"
304, body 0, version "v7"
200, body 50000, version "v8"
```

It is better still when there is no request at all. The header `Cache-Control: max-age=3600` allows the client to use its own copy for a whole hour without asking anybody.

## Cut off at 90%

The underground, a tunnel, and an 800 MB download is gone in its last minute. Starting again hurts. HTTP can hand over a part: the client writes `Range: bytes=700-`, and the server responds with `206 Partial Content` and a `Content-Range` header saying what exactly it has sent.

```java run jvm
import com.sun.net.httpserver.HttpServer;
import java.io.*;
import java.net.*;
import java.net.http.*;
import java.util.Arrays;

public class Main {
    static final byte[] FILE = "Read it through to the very end!".getBytes();

    static HttpServer start() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress(
                InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/file", x -> {
            String range = x.getRequestHeaders().getFirst("Range");
            int from = range == null ? 0 : Integer.parseInt(
                    range.substring("bytes=".length(),
                            range.length() - 1));
            byte[] part = Arrays.copyOfRange(FILE, from, FILE.length);
            if (range != null) x.getResponseHeaders().set(
                    "Content-Range", "bytes " + from + "-"
                    + (FILE.length - 1) + "/" + FILE.length);
            x.sendResponseHeaders(range == null ? 200 : 206, part.length);
            x.getResponseBody().write(part);
            x.close();
        });
        server.start();
        return server;
    }

    public static void main(String[] args) throws Exception {
        HttpServer server = start();
        URI uri = URI.create("http://127.0.0.1:"
                + server.getAddress().getPort() + "/file");
        var saved = new ByteArrayOutputStream();
        saved.write(FILE, 0, 17);                // the connection broke here

        var request = HttpRequest.newBuilder(uri)
                .header("Range", "bytes=" + saved.size() + "-").build();
        var r = HttpClient.newHttpClient().send(request,
                HttpResponse.BodyHandlers.ofByteArray());
        System.out.println(r.statusCode() + " "
                + r.headers().firstValue("Content-Range").get());
        if (r.statusCode() == 200) saved.reset();   // Range not supported
        saved.write(r.body());
        System.out.println(saved.toString("UTF-8"));
        server.stop(0);
    }
}
```
```output
206 bytes 17-31/32
Read it through to the very end!
```

The line that checks for the status 200 is mandatory. The server has the right to ignore `Range` and send the whole file. Append that to the half you already have, and you get a corrupted file. There is another trap too: while you were on the underground, the file may have been *replaced*. To avoid gluing together halves of two versions, send `If-Range` with the saved ETag along with `Range`. If the version is different, the server will return 200 and the whole new file.

:::quiz
700 bytes of 1000 have been downloaded. The request with `Range: bytes=700-` got a response of 200 and a body of 1000 bytes. What should you do?
- [ ] Append the body to the 700 bytes you have
- [ ] Append only the first 300 bytes of the body
- [x] Throw away what you have and save the body as the whole file
- [ ] Repeat the request, it is a server error
! The status 200 means "here is the entire resource": the server does not support `Range`, or the file has changed. Both reasons are legitimate, and a repeat will give the same. The first 300 bytes of the body are the start of the file, not its tail.
:::

## Limiting the speed: a token bucket

Sometimes you need to slow down on purpose: to keep a background download from clogging the channel, or to stay within the 100 requests per minute a server allows. The classic way is called a **token bucket**. Imagine a bucket into which tokens drip at a steady rate. Each request (or byte) takes a token. If the bucket is empty, wait. The bucket has a bottom and a rim: you cannot save up more than its capacity.

Why is this better than "no more than 5 per second"? The bucket allows a short *burst* while there is a reserve, but keeps to the given rate on average. That is just how a live user behaves: silence, and then three taps in a row.

We pass the time into the program as a parameter. Thanks to that the example does not sleep and always gives the same result:

```java run
public class Main {
    static class TokenBucket {
        final double capacity, perSecond;
        double tokens;
        long last;
        TokenBucket(double capacity, double perSecond) {
            this.capacity = capacity;
            this.perSecond = perSecond;
            this.tokens = capacity;
        }
        boolean tryTake(int n, long nowMs) {
            tokens = Math.min(capacity,
                    tokens + (nowMs - last) / 1000.0 * perSecond);
            last = nowMs;
            if (tokens < n) return false;
            tokens -= n;
            return true;
        }
    }

    public static void main(String[] args) {
        TokenBucket bucket = new TokenBucket(3, 2);   // 2 per second
        long[] times = {0, 10, 20, 30, 400, 600, 5000, 5001, 5002, 5003};
        for (long t : times) {
            System.out.println(t + " ms: "
                    + (bucket.tryTake(1, t) ? "let through" : "wait"));
        }
    }
}
```
```output
0 ms: let through
10 ms: let through
20 ms: let through
30 ms: wait
400 ms: wait
600 ms: let through
5000 ms: let through
5001 ms: let through
5002 ms: let through
5003 ms: wait
```

The first three got through thanks to the reserve, after that they have to wait for the drips. During the long pause up to 5000 ms almost nine tokens would have dripped in, but only three fitted. There is no separate thread doing the "dripping": it is enough to calculate how many have dripped since the last access.

To limit the speed of a download, put the bucket into a decorator: before each `read` of `len` bytes take the tokens, and if there are not enough, `Thread.sleep` for as long as needed.

> [!TIP]
> In production code take the time from `System.nanoTime()`, not from `currentTimeMillis()`. The latter shows a clock that the user or the network can set back, and then the bucket will "freeze" for an hour.

## Politeness

Technically nothing stops your program from asking somebody else's server a thousand times a second. But there are people on that side too, and bills for traffic. A few habits that are appreciated:

- cache, and send `If-None-Match`;
- ask less often, or better still, have the server notify you itself (that is what WebSocket, Server-Sent Events and, on Android, push notifications are for);
- stop when you see `429` and `Retry-After`;
- identify yourself in `User-Agent`, so that the administrator knows whom to write to;
- put off large downloads until there is Wi-Fi. Android will tell you whether the network is metered: `ConnectivityManager.isActiveNetworkMetered()`.

:::exercise Download progress
Complete the class `ProgressInput`. It knows the total size and prints a line such as `50% (512 of 1024)` each time the share read so far first reaches a *new* quarter: 25, 50, 75 or 100%. If one read jumps over several quarters, only the largest one reached is printed. In the brackets is the actual number of bytes read. The `HttpStream` in the starter gives out at most 300 bytes at a time.

@hint The quarter: `(int) (count * 4 / total)`. Keep a field `lastQuarter`.
@hint Print if the new quarter is greater than `lastQuarter`; the percentage is `quarter * 25`.
@hint Do not forget: `n` may be −1.

```java starter
import java.io.*;

public class Main {
    static class ProgressInput extends FilterInputStream {
        final long total;
        long count;
        ProgressInput(InputStream in, long total) {
            super(in);
            this.total = total;
        }
        @Override public int read(byte[] b, int off, int len)
                throws IOException {
            return super.read(b, off, len);   // TODO
        }
    }

    static class HttpStream extends ByteArrayInputStream {
        HttpStream(int size) { super(new byte[size]); }
        @Override public synchronized int read(byte[] b, int off, int len) {
            return super.read(b, off, Math.min(len, 300));
        }
    }

    static void download(int size) throws IOException {
        var in = new ProgressInput(new HttpStream(size), size);
        byte[] buffer = new byte[8192];
        while (in.read(buffer, 0, buffer.length) != -1) { }
        System.out.println("done");
    }

    public static void main(String[] args) throws IOException {
        download(2400);
        download(500);
    }
}
```
```java solution
import java.io.*;

public class Main {
    static class ProgressInput extends FilterInputStream {
        final long total;
        long count;
        int lastQuarter;
        ProgressInput(InputStream in, long total) {
            super(in);
            this.total = total;
        }
        @Override public int read(byte[] b, int off, int len)
                throws IOException {
            int n = super.read(b, off, len);
            if (n > 0) {
                count += n;
                int quarter = (int) (count * 4 / total);
                if (quarter > lastQuarter) {
                    lastQuarter = quarter;
                    System.out.println(quarter * 25 + "% (" + count
                            + " of " + total + ")");
                }
            }
            return n;
        }
    }

    static class HttpStream extends ByteArrayInputStream {
        HttpStream(int size) { super(new byte[size]); }
        @Override public synchronized int read(byte[] b, int off, int len) {
            return super.read(b, off, Math.min(len, 300));
        }
    }

    static void download(int size) throws IOException {
        var in = new ProgressInput(new HttpStream(size), size);
        byte[] buffer = new byte[8192];
        while (in.read(buffer, 0, buffer.length) != -1) { }
        System.out.println("done");
    }

    public static void main(String[] args) throws IOException {
        download(2400);
        download(500);
    }
}
```
```output
25% (600 of 2400)
50% (1200 of 2400)
75% (1800 of 2400)
100% (2400 of 2400)
done
50% (300 of 500)
100% (500 of 500)
done
```
:::

## Summary

- The cost of small requests is in the headers, not in the body. Asking less often pays better than responding with less.
- Bytes are counted by a decorator in the chain of streams, with no changes to the rest of the code.
- gzip compresses text superbly and gives nothing for data already compressed. When you unpack something from a stranger, keep a limit.
- ETag and 304 save you from downloading again, `Range` and 206 from downloading from the start.
- A token bucket allows bursts but keeps to an average rate.

All these bytes are still flying in the clear: anyone in the same café can read them, and even change them. It is time to lock the door.
