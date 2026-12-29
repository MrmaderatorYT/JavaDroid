# HTTP by hand

A browser, a banking app, a smart light bulb and your phone's updates all speak the same language. It is so simple that a socket and two lines of text are enough for a first conversation. Let us start a server that gives everybody the same answer and look at the bytes that really travel over the network:

```java run jvm
import java.io.*;
import java.net.*;

public class Main {
    public static void main(String[] args) throws IOException {
        InetAddress local = InetAddress.getLoopbackAddress();
        try (ServerSocket server = new ServerSocket(0, 50, local);
             Socket client = new Socket(local, server.getLocalPort());
             Socket peer = server.accept()) {

            client.getOutputStream().write("""
                    GET /hello HTTP/1.1\r
                    Host: localhost\r
                    \r
                    """.getBytes("UTF-8"));

            BufferedReader in = new BufferedReader(
                    new InputStreamReader(peer.getInputStream()));
            String line;
            while (!(line = in.readLine()).isEmpty())
                System.out.println("> " + line);

            peer.getOutputStream().write("""
                    HTTP/1.1 200 OK\r
                    Content-Type: text/plain; charset=utf-8\r
                    Content-Length: 12\r
                    \r
                    Привіт""".getBytes("UTF-8"));
            peer.shutdownOutput();
            new BufferedReader(new InputStreamReader(
                    client.getInputStream(), "UTF-8"))
                    .lines().forEach(l -> System.out.println("< " + l));
        }
    }
}
```
```output
> GET /hello HTTP/1.1
> Host: localhost
< HTTP/1.1 200 OK
< Content-Type: text/plain; charset=utf-8
< Content-Length: 12
< 
< Привіт
```

That is all there is to HTTP/1.1 (the body is our old friend from the lesson on encodings, the Ukrainian for "Hi"). The rest of the lesson is about what each line means, where the traps are hidden, and how a real server grows out of this.

## The anatomy of a request and a response

```text
GET /search?q=java HTTP/1.1   ← method, path, version
Host: example.com             ← headers
Accept: text/html
                              ← empty line: end of headers
[body, if any]

HTTP/1.1 404 Not Found        ← version, status, explanation
Content-Length: 9             ← headers

Not found                     ← body
```

Lines end with the pair `\r\n`, a legacy of teletypes, in which the carriage and the paper moved separately. Header names are case-insensitive: `content-length` and `Content-Length` are the same thing. In HTTP/1.1 the `Host` header is mandatory, because many sites can live at one IP address, and the server has to know which of them is meant.

The **method** says what the client wants:

- `GET`: give me this. Changes nothing.
- `POST`: accept this and process it. Create an order, send a message.
- `PUT`: put exactly this at this address, replacing what was there.
- `DELETE`: delete it.
- `HEAD`: like GET but without the body, just the headers.

The **status** answers with a single number, and what matters first of all is its first digit:

| Class | Meaning | Examples |
|---|---|---|
| 1xx | wait, that is not all yet | 101 switching to another protocol |
| 2xx | it worked | 200 OK, 201 created, 204 no content |
| 3xx | look elsewhere | 301 moved, 304 not modified |
| 4xx | the client is at fault | 400, 401, 403, 404, 429 too many requests |
| 5xx | the server is at fault | 500, 502, 503 overloaded |

The division into 4xx and 5xx has practical weight. Repeating the same request after a 404 is useless, the request itself is bad. After a 503 it makes sense to try again in a minute. A server that responds to its own failure with `200 OK` and the text "an error occurred" deceives everyone who relies on this division.

HTTP has no memory: every request is self-contained, and the server is not obliged to remember the previous one. If a user has to be recognised, the client sends something about itself every time, a cookie or a token for example.

## Where the body ends

This is the framing problem we already know. Headers in HTTP are separated by lines, but the body can be anything at all. There are three ways.

**Content-Length.** The length up front, and it is in *bytes*. In our example it is 12, although "Привіт" has only six letters. Anyone who writes `body.length()` instead of the length of the byte array will get truncated text as soon as it goes beyond plain English.

**Chunked.** What if the server generates the response on the fly and does not know the length yet? Then it writes the header `Transfer-Encoding: chunked` and sends the body in chunks. Each is preceded by its size in hexadecimal, and a zero chunk means the end:

```java run jvm
import java.io.*;

public class Main {
    static String line(InputStream in) throws IOException {
        StringBuilder s = new StringBuilder();
        int b;
        while ((b = in.read()) != '\n') {
            if (b == -1) throw new EOFException();
            if (b != '\r') s.append((char) b);
        }
        return s.toString();
    }

    static byte[] readChunked(InputStream in) throws IOException {
        var body = new ByteArrayOutputStream();
        while (true) {
            int size = Integer.parseInt(line(in), 16);
            System.out.println("chunk of " + size);
            if (size == 0) {
                line(in);                  // the final empty line
                return body.toByteArray();
            }
            byte[] part = in.readNBytes(size);
            if (part.length < size) throw new EOFException();
            body.write(part);
            line(in);                      // \r\n after the chunk
        }
    }

    public static void main(String[] args) throws IOException {
        String wire = "7\r\nUniver\n\r\nC\r\nsity in Java\r\n0\r\n\r\n";
        byte[] body = readChunked(
                new ByteArrayInputStream(wire.getBytes("US-ASCII")));
        System.out.println(new String(body, "US-ASCII"));
    }
}
```
```output
chunk of 7
chunk of 12
chunk of 0
Univer
sity in Java
```

The boundaries of the chunks mean nothing, the server chose them at its own discretion. (While learning, we may leave `size` unlimited; a real server is obliged to limit it.)

**Closing the connection.** There is neither a length nor chunked encoding, and everything up to the end of the stream counts as the body. That is how HTTP/1.0 lived. The drawback is obvious: a break in the middle looks just like a normal end.

:::quiz
A server responded with `Content-Length: 5` and sent the body "Київ" (Kyiv) in UTF-8. What will the client see?
- [ ] "Київ", because the word has 4 letters, and 5 leaves some to spare
- [ ] An exception because of the wrong length
- [x] Two letters and a damaged character
- [ ] "Київ" and one more space
! "Київ" takes 8 bytes. The client honestly reads 5: that is "Ки" and half of the letter "ї". What is worse, the other three bytes stay in the connection, and if it is kept open, the client will take them for the start of the next response.
:::

## One connection, many requests

A handshake costs a whole RTT, so by default HTTP/1.1 leaves the connection open for further requests (**keep-alive**). Whoever wants to finish writes `Connection: close`. For a server this means a loop within a loop: the outer one accepts connections, the inner one reads request after request from one connection. And this is exactly why the length of the body has to be impeccable: an error of one byte spoils every exchange that follows.

Now we have everything we need to put together a real server with routes. The client in the example sends two requests over one connection:

```java run jvm
import java.io.*;
import java.net.*;
import java.util.*;
import static java.nio.charset.StandardCharsets.UTF_8;

public class Main {
    record Request(String method, String path,
                   Map<String, String> headers, String body) { }
    record Response(int status, String body) { }

    static String line(InputStream in) throws IOException {
        var out = new ByteArrayOutputStream();
        int b;
        while ((b = in.read()) != '\n') {
            if (b == -1) {
                if (out.size() == 0) return null;
                throw new EOFException("line cut off");
            }
            if (out.size() > 8000) throw new IOException("line too long");
            if (b != '\r') out.write(b);
        }
        return out.toString(UTF_8);
    }

    static Request read(InputStream in) throws IOException {
        String start = line(in);
        if (start == null) return null;            // the client left
        String[] parts = start.split(" ");
        Map<String, String> headers =
                new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        String h;
        while ((h = line(in)) != null && !h.isEmpty()) {
            int colon = h.indexOf(':');
            headers.put(h.substring(0, colon),
                    h.substring(colon + 1).trim());
        }
        int length = Integer.parseInt(
                headers.getOrDefault("Content-Length", "0"));
        if (length > 100_000) throw new IOException("body too large");
        byte[] body = in.readNBytes(length);
        if (body.length < length) throw new EOFException("body cut off");
        return new Request(parts[0], parts[1], headers,
                new String(body, UTF_8));
    }

    static Response route(Request r) {
        return switch (r.method() + " " + r.path()) {
            case "GET /" -> new Response(200, "Home");
            case "POST /echo" -> new Response(200, r.body());
            default -> new Response(404, "Nothing at " + r.path());
        };
    }

    static void write(OutputStream out, Response r) throws IOException {
        byte[] body = r.body().getBytes(UTF_8);
        String head = "HTTP/1.1 " + r.status()
                + (r.status() == 200 ? " OK" : " Not Found") + "\r\n"
                + "Content-Type: text/plain; charset=utf-8\r\n"
                + "Content-Length: " + body.length + "\r\n\r\n";
        out.write(head.getBytes(UTF_8));
        out.write(body);
        out.flush();
    }

    static void talk(Socket socket) {
        try (socket) {
            socket.setSoTimeout(5000);
            var in = new BufferedInputStream(socket.getInputStream());
            var out = new BufferedOutputStream(socket.getOutputStream());
            Request r;
            while ((r = read(in)) != null) {
                Response answer = route(r);
                System.out.println(r.method() + " " + r.path()
                        + " -> " + answer.status());
                write(out, answer);
                if ("close".equalsIgnoreCase(
                        r.headers().get("connection"))) return;
            }
        } catch (IOException e) {
            System.out.println("conversation broken off: " + e.getMessage());
        }
    }

    public static void main(String[] args) throws Exception {
        InetAddress local = InetAddress.getLoopbackAddress();
        try (ServerSocket server = new ServerSocket(0, 50, local);
             Socket client = new Socket(local, server.getLocalPort())) {
            Socket peer = server.accept();
            Thread thread = new Thread(() -> talk(peer));
            thread.start();
            client.getOutputStream().write(("POST /echo HTTP/1.1\r\n"
                    + "Host: x\r\ncontent-length: 4\r\n\r\nEcho"
                    + "GET /nope HTTP/1.1\r\nHost: x\r\n"
                    + "Connection: close\r\n\r\n").getBytes(UTF_8));
            String all = new String(
                    client.getInputStream().readAllBytes(), UTF_8);
            thread.join();
            System.out.println("---");
            System.out.println(all.replace("\r", ""));
        }
    }
}
```
```output
POST /echo -> 200
GET /nope -> 404
---
HTTP/1.1 200 OK
Content-Type: text/plain; charset=utf-8
Content-Length: 4

EchoHTTP/1.1 404 Not Found
Content-Type: text/plain; charset=utf-8
Content-Length: 16

Nothing at /nope
```

See how the second response begins right after "Echo" without any break. That is hard on a person, but the client does not care: it counts off four bytes and knows that a new status line comes next.

The first response came to a request that was sent together with the second one in a single go. The standard allows this and calls it pipelining. In practice browsers do not use it: responses must come in the order of the requests, so one slow response holds up all the others. HTTP/2 solved this differently, by dividing one connection into many independent streams of binary frames. The methods, statuses and headers stayed the same.

:::quiz
What is the `TreeMap` with `String.CASE_INSENSITIVE_ORDER` for in the headers?
- [ ] So that the headers in the response go in alphabetical order, as HTTP requires
- [x] So that `Content-Length` and `content-length` are one key
- [ ] Because `HashMap` cannot be used in a multithreaded server
- [ ] To rule out two headers with different values
! Header names are case-insensitive, and the client in the example deliberately writes `content-length` in lower case. With an ordinary `HashMap` the server would decide that there is no body and take "Echo" for the start of the next request. HTTP does not prescribe an order of headers.
:::

## What our server lacks

It is real: a browser on this very phone would open its pages if the server ran for longer. But it is too early to let it out onto the internet.

- A request with no colon in a header, or with a single word in the first line, will bring down the handler with a `StringIndexOutOfBoundsException` or an `ArrayIndexOutOfBoundsException`. The same goes for a non-numeric or negative `Content-Length`. The right response is `400 Bad Request`.
- The number of headers is not limited.
- If a route serves files, remember path traversal from the lesson on `Path`.
- If you put user-supplied text into a header of the *response*, the characters `\r\n` inside it will let the user add headers of their own and even a body. This is header injection, and it is cured by forbidding line breaks in values.

> [!WARNING]
> A request with both `Content-Length` and `Transfer-Encoding: chunked` is a reason to close the connection. If another server (a proxy) stands in front of yours and the two decide differently where the body ends, an attacker will hide a second request in the "body" of the first. The attack is called request smuggling, and it grows precisely out of sloppy framing.

That is why you write an HTTP server by hand in order to *understand*, and take a ready-made one for work.

## The ready-made server in the JDK

The JDK has a small server, the package `com.sun.net.httpserver`. Despite the `com.sun` in its name, it is an official, supported API. For tests, internal tools and learning it is quite enough. Android does not have it, so the example runs on the embedded HotSpot:

```java run jvm
import com.sun.net.httpserver.*;
import java.io.*;
import java.net.*;

public class Main {
    static void reply(HttpExchange x, int status, String text)
            throws IOException {
        byte[] body = text.getBytes("UTF-8");
        x.getResponseHeaders().set("Content-Type",
                "text/plain; charset=utf-8");
        x.sendResponseHeaders(status, body.length);
        try (OutputStream out = x.getResponseBody()) {
            out.write(body);
        }
    }

    public static void main(String[] args) throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress(
                InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/time", x -> reply(x, 200, "noon"));
        server.createContext("/", x -> reply(x, 404, "nothing here"));
        server.start();

        String base = "http://127.0.0.1:" + server.getAddress().getPort();
        for (String path : new String[] {"/time", "/space"}) {
            var c = (HttpURLConnection) URI.create(base + path)
                    .toURL().openConnection();
            int status = c.getResponseCode();
            InputStream in = status < 400
                    ? c.getInputStream() : c.getErrorStream();
            System.out.println(status + " "
                    + new String(in.readAllBytes(), "UTF-8"));
        }
        server.stop(0);
    }
}
```
```output
200 noon
404 nothing here
```

It takes parsing, keep-alive, chunked encoding and correct framing upon itself. If you pass zero instead of a length to `sendResponseHeaders`, the response will go out in chunks.

:::exercise Parsing the request target
Write `parse(String target)`, which takes apart the second part of a request's first line, for example `/search?q=java+core&page=2`. The method must print the path and then one line for each parameter in order of appearance: two spaces, the name, ` = `, the value. Names and values have to be decoded: `+` means a space, and `%D0%AF` is the UTF-8 bytes of the letter Я. A parameter without `=` has an empty value.

@hint The path and the parameters are separated by the first `?`, the parameters from one another by `&`.
@hint `URLDecoder.decode(text, StandardCharsets.UTF_8)` decodes both `+` and `%XX`.
@hint Split first, decode afterwards! Otherwise `%26` becomes `&` and cuts the value in two.

```java starter
import java.net.URLDecoder;
import static java.nio.charset.StandardCharsets.UTF_8;

public class Main {
    static void parse(String target) {
        System.out.println(target);   // TODO
    }

    public static void main(String[] args) {
        parse("/");
        parse("/search?q=java+core&page=2");
        parse("/find?name=%D0%AF%D0%BD%D0%B0&debug&pair=a%26b%3Dc");
    }
}
```
```java solution
import java.net.URLDecoder;
import static java.nio.charset.StandardCharsets.UTF_8;

public class Main {
    static void parse(String target) {
        int q = target.indexOf('?');
        System.out.println(q < 0 ? target : target.substring(0, q));
        if (q < 0) return;
        for (String pair : target.substring(q + 1).split("&")) {
            int eq = pair.indexOf('=');
            String name = eq < 0 ? pair : pair.substring(0, eq);
            String value = eq < 0 ? "" : pair.substring(eq + 1);
            System.out.println("  " + URLDecoder.decode(name, UTF_8)
                    + " = " + URLDecoder.decode(value, UTF_8));
        }
    }

    public static void main(String[] args) {
        parse("/");
        parse("/search?q=java+core&page=2");
        parse("/find?name=%D0%AF%D0%BD%D0%B0&debug&pair=a%26b%3Dc");
    }
}
```
```output
/
/search
  q = java core
  page = 2
/find
  name = Яна
  debug = 
  pair = a&b=c
```
:::

## Summary

- HTTP/1.1 is a text line with the request or the status, headers, an empty line and a body.
- The first digit of the status says who is at fault: 4xx the client, 5xx the server.
- The end of the body is determined by `Content-Length` in bytes or by chunked encoding. A mistake in the length ruins every later exchange on the connection.
- A connection lives on between requests, so a server has a loop of requests inside a loop of connections.
- A server of your own is an excellent teacher, but code open to the world also has to survive requests that were damaged on purpose.

We have understood the language from the inside. Now we can entrust it to a ready-made client with a clear conscience, and ask a good deal more of it.
