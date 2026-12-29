# Project: an HTTP server with routing

In the chapter on networking we already answered HTTP requests by hand. That server had three faults you cannot go out in public with: the routes lay in a single `switch`, any malformed request brought it down with an exception, and it could only be stopped together with the program.

This time we will build a small web framework. By the end an application will be described like this, and this is all its code:

```java
var router = new Router()
        .on("GET", "/notes", r -> json(200, notes.values()))
        .on("GET", "/notes/{id}", r -> json(200, find(r)))
        .on("POST", "/notes", r -> json(201, add(r.body())));
var server = new Server(router);
```

Javalin, Express, the functional variant of Spring and dozens of others describe routes in the same way. Once you have written this yourself, none of them will seem like magic.

Let us divide the work into parts, each of which can be tested separately, without a network:

```text
 bytes ──▶ parser ──▶ Request ──▶ Router ──▶ handler
                                                │
 bytes ◀── writer ◀── Response ◀────────────────┘
```

## Step 1. A parser that trusts nobody

The parser stands facing the entire internet, so its job is less to read a good request than to survive a bad one with dignity. We will turn every client mistake into an exception with a status code:

```java
static class HttpError extends RuntimeException {
    final int status;
    HttpError(int status, String message) {
        super(message);
        this.status = status;
    }
}
```

Now the limits. A line with no end, a million headers, a two-gigabyte body: all of these are cheap ways to take away a server's memory. We limit every quantity *before* allocating anything for it. The parser accepts an `InputStream`, not a socket, and so it can be tested on byte arrays:

```java run
import java.io.*;
import java.util.*;
import static java.nio.charset.StandardCharsets.UTF_8;

public class Main {
    record Request(String method, String path,
                   Map<String, String> headers, String body) { }

    static class HttpError extends RuntimeException {
        final int status;
        HttpError(int status, String message) {
            super(message);
            this.status = status;
        }
    }

    static final int MAX_LINE = 4_000;
    static final int MAX_HEADERS = 50;
    static final int MAX_BODY = 10_000;

    static String line(InputStream in) throws IOException {
        var out = new ByteArrayOutputStream();
        int b;
        while ((b = in.read()) != '\n') {
            if (b == -1) throw new EOFException("request cut off");
            if (out.size() == MAX_LINE) {
                throw new HttpError(431, "line too long");
            }
            if (b != '\r') out.write(b);
        }
        return out.toString(UTF_8);
    }

    static Request parse(InputStream in) throws IOException {
        String[] start = line(in).split(" ");
        if (start.length != 3 || !start[1].startsWith("/")
                || !start[2].startsWith("HTTP/1.")) {
            throw new HttpError(400, "not HTTP");
        }
        var headers = new TreeMap<String, String>(
                String.CASE_INSENSITIVE_ORDER);
        String h;
        int count = 0;
        while (!(h = line(in)).isEmpty()) {
            if (++count > MAX_HEADERS) {
                throw new HttpError(431, "too many headers");
            }
            int colon = h.indexOf(':');
            if (colon < 1) throw new HttpError(400, "malformed header");
            headers.put(h.substring(0, colon),
                    h.substring(colon + 1).trim());
        }
        int length = bodyLength(headers);
        byte[] body = in.readNBytes(length);
        if (body.length < length) throw new EOFException("half a body");
        return new Request(start[0], start[1], headers,
                new String(body, UTF_8));
    }

    static int bodyLength(Map<String, String> headers) {
        if (headers.containsKey("Transfer-Encoding")) {
            throw new HttpError(501, "no chunked support");
        }
        String text = headers.getOrDefault("Content-Length", "0");
        if (!text.matches("\\d{1,18}")) {
            throw new HttpError(400, "bad body length");
        }
        long length = Long.parseLong(text);
        if (length > MAX_BODY) throw new HttpError(413, "body too large");
        return (int) length;
    }

    static void probe(String wire) throws IOException {
        try {
            var r = parse(new ByteArrayInputStream(wire.getBytes(UTF_8)));
            System.out.println(r.method() + " " + r.path()
                    + " [" + r.body() + "]");
        } catch (HttpError e) {
            System.out.println(e.status + " " + e.getMessage());
        } catch (EOFException e) {
            System.out.println("client gone");
        }
    }

    public static void main(String[] args) throws IOException {
        probe("GET / HTTP/1.1\r\nHost: x\r\n\r\n");
        probe("POST /a HTTP/1.1\r\ncontent-length: 5\r\n\r\nCafé");
        probe("HELLO\r\n\r\n");
        probe("GET / HTTP/1.1\r\nno colon here\r\n\r\n");
        probe("GET / HTTP/1.1\r\nContent-Length: -5\r\n\r\n");
        probe("GET / HTTP/1.1\r\nContent-Length: 2000000000\r\n\r\n");
        probe("GET /" + "a".repeat(5_000) + " HTTP/1.1\r\n\r\n");
        probe("GET / HT");
        probe("POST /a HTTP/1.1\r\nContent-Length: 9\r\n\r\nhalf");
    }
}
```
```output
GET / []
POST /a [Café]
400 not HTTP
400 malformed header
400 bad body length
413 body too large
431 line too long
client gone
client gone
```

Nine cases, and only two of them are good. That is roughly the proportion there should be in tests of code that faces the outside world.

Two checks are easy to forget. Header lines are counted by a separate counter, because the size of the map does not grow when a client endlessly sends *the same* header. And `readNBytes` does not throw on a broken connection, it only returns less than was asked for. Without comparing the lengths we would save half a note and answer that all is well.

Note `Transfer-Encoding`. We do not support chunked, and an honest 501 refusal is far safer than silence. Had it ignored the header, the server would have decided that there is no body, and with keep-alive it would also have taken that body for the start of the next request.

## Step 2. Router: a path becomes a method

A route is a method, a path pattern and the code to run. We pass the code as a lambda, and for that we need a functional interface:

```java
interface Handler {
    Response handle(Request request) throws Exception;
}
```

`throws Exception` frees the authors of handlers from needless `try` blocks: whatever flies out will be caught by the server in one place.

We cut the pattern `/notes/{id}` at the slashes and compare it with the path piece by piece. An ordinary piece has to match, while a piece in curly braces accepts anything and remembers it under a name. For now we simplify routes and handlers to strings:

```java run
import java.util.*;
import java.util.function.*;

public class Main {
    static class Router {
        private record Route(String method, String[] parts,
                Function<Map<String, String>, String> handler) { }
        private final List<Route> routes = new ArrayList<>();

        Router on(String method, String pattern,
                  Function<Map<String, String>, String> handler) {
            routes.add(new Route(method, pattern.split("/"), handler));
            return this;
        }

        String dispatch(String method, String path) {
            boolean pathKnown = false;
            for (Route route : routes) {
                var vars = match(route.parts(), path.split("/"));
                if (vars == null) continue;
                if (route.method().equals(method)) {
                    return route.handler().apply(vars);
                }
                pathKnown = true;
            }
            return pathKnown ? "405 wrong method" : "404 not found";
        }

        private static Map<String, String> match(
                String[] pattern, String[] path) {
            if (pattern.length != path.length) return null;
            Map<String, String> vars = new HashMap<>();
            for (int i = 0; i < path.length; i++) {
                String p = pattern[i];
                if (p.startsWith("{") && p.endsWith("}")) {
                    vars.put(p.substring(1, p.length() - 1), path[i]);
                } else if (!p.equals(path[i])) {
                    return null;
                }
            }
            return vars;
        }
    }

    public static void main(String[] args) {
        Router router = new Router()
                .on("GET", "/notes", v -> "all notes")
                .on("GET", "/notes/{id}", v -> "note " + v.get("id"))
                .on("GET", "/users/{user}/notes/{id}", v ->
                        v.get("user") + ", note " + v.get("id"));

        for (String request : List.of("GET /notes", "GET /notes/17",
                "GET /users/olia/notes/3", "DELETE /notes/17",
                "GET /nothing", "GET /notes/17/x")) {
            String[] r = request.split(" ");
            System.out.println(request + " -> "
                    + router.dispatch(r[0], r[1]));
        }
    }
}
```
```output
GET /notes -> all notes
GET /notes/17 -> note 17
GET /users/olia/notes/3 -> olia, note 3
DELETE /notes/17 -> 405 wrong method
GET /nothing -> 404 not found
GET /notes/17/x -> 404 not found
```

The difference between 404 and 405 is small but valuable to whoever is writing the client. "There is no such address" and "the address exists, but you cannot delete here" lead to different fixes. (The standard requires a 405 to carry an `Allow` header listing the permitted methods; we skip it for brevity.)

The method `on` returns `this`, so calls can be chained. One more thing: routes are added only before the server starts, and after that they are only read. So an ordinary `ArrayList` is enough, provided the threads start *after* the list has been filled. Starting a thread, as you remember, creates a happens-before.

:::quiz
Routes were added in this order: `GET /notes/{id}`, then `GET /notes/latest`. What will our `Router` answer to `GET /notes/latest`?
- [ ] It runs the second, because an exact match is stronger
- [x] It runs the first with `id = "latest"`
- [ ] It returns 405, because the routes conflict
- [ ] It runs both in turn
! We go through the list and stop at the first one that fits, and `{id}` accepts any text. We never introduced any precedence. Grown-up frameworks either sort routes from the exact to the general or say outright in the documentation that the order matters.
:::

## Step 3. An answer in JSON

Clients expect JSON. At work you would take Gson or Jackson, but twenty lines or so will do for us: a string, a number, a list, a map, and recursion.

```java run
import java.util.*;
import java.util.stream.*;

public class Main {
    static String json(Object value) {
        return switch (value) {
            case null -> "null";
            case Number n -> n.toString();
            case Boolean b -> b.toString();
            case Map<?, ?> m -> m.entrySet().stream()
                    .map(e -> quote("" + e.getKey()) + ":"
                            + json(e.getValue()))
                    .collect(Collectors.joining(",", "{", "}"));
            case Collection<?> c -> c.stream().map(Main::json)
                    .collect(Collectors.joining(",", "[", "]"));
            default -> quote(value.toString());
        };
    }

    static String quote(String s) {
        StringBuilder out = new StringBuilder("\"");
        for (char c : s.toCharArray()) {
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                default -> {
                    if (c < ' ') {
                        out.append("\\u00").append(c < 16 ? "0" : "")
                                .append(Integer.toHexString(c));
                    } else {
                        out.append(c);
                    }
                }
            }
        }
        return out.append('"').toString();
    }

    public static void main(String[] args) {
        Map<String, Object> note = new LinkedHashMap<>();
        note.put("id", 1);
        note.put("text", "He said: \"no\"\nand left");
        note.put("tags", List.of("home", "work"));
        note.put("done", false);
        note.put("due", null);
        System.out.println(json(note));
    }
}
```
```output
{"id":1,"text":"He said: \"no\"\nand left","tags":["home","work"],"done":false,"due":null}
```

Escaping is no trifle. Without it a quote in the text of a note would cut the string short, and a malicious note could add fields of its own to the answer. This is one more relative of the injections from the previous lessons. (JSON has no word for `NaN` and infinity, so a real library refuses at this point. Our numbers are whole.)

## Step 4. The server: accept, answer, stop

What remains is to connect everything to a socket. The main loop accepts connections and hands each to a virtual thread of its own. A handler waits for the network, and waiting is exactly what virtual threads were made for.

All the work with errors is gathered in one place:

- `HttpError`: the client made a mistake, and we return its status and an explanation;
- any other `Exception`: the fault is ours, and we return 500 *without details* and write the details to the log;
- an `IOException` during the conversation: the client is gone, there is nobody to answer.

> [!WARNING]
> The text of an internal exception is not given out. `duplicate key in table users_v2` or a path to a file will help not the user but whoever is looking for a way to break into your system. It is enough for the client to know that the error is on your side.

Stopping deserves separate thought. Simply killing the process means cutting answers off in mid-word. A **graceful shutdown** goes in three steps: stop accepting new clients, wait until those already inside have finished talking, but do not wait forever. The first step is done by `ServerSocket.close()`: the `accept` method sleeping in another thread wakes up with a `SocketException`.

To keep stopping simple, our server closes the connection after every answer and honestly says so with the header `Connection: close`. With keep-alive we would have to keep separate track of clients that hold the line and say nothing.

Here is the whole program. At the end it tests itself with a real `HttpClient`, and for a deliberately spoilt request it takes a bare socket, because `HttpClient` cannot send such things.

```java run jvm
import java.io.*;
import java.net.*;
import java.net.http.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.stream.*;
import static java.nio.charset.StandardCharsets.UTF_8;

public class Main {
    // ---------- messages ----------
    record Request(String method, String path, String body,
                   Map<String, String> vars) { }

    record Response(int status, String json) { }

    interface Handler {
        Response handle(Request request) throws Exception;
    }

    static class HttpError extends RuntimeException {
        final int status;
        HttpError(int status, String message) {
            super(message);
            this.status = status;
        }
    }

    // ---------- parsing ----------
    static class Parser {
        static final int MAX_LINE = 4_000, MAX_HEADERS = 50;
        static final int MAX_BODY = 10_000;

        static String line(InputStream in) throws IOException {
            var out = new ByteArrayOutputStream();
            int b;
            while ((b = in.read()) != '\n') {
                if (b == -1) throw new EOFException();
                if (out.size() == MAX_LINE) {
                    throw new HttpError(431, "line too long");
                }
                if (b != '\r') out.write(b);
            }
            return out.toString(UTF_8);
        }

        static Request parse(InputStream in) throws IOException {
            String[] start = line(in).split(" ");
            if (start.length != 3 || !start[1].startsWith("/")
                    || !start[2].startsWith("HTTP/1.")) {
                throw new HttpError(400, "not HTTP");
            }
            var headers = new TreeMap<String, String>(
                    String.CASE_INSENSITIVE_ORDER);
            String h;
            int count = 0;
            while (!(h = line(in)).isEmpty()) {
                if (++count > MAX_HEADERS) {
                    throw new HttpError(431, "too many headers");
                }
                int colon = h.indexOf(':');
                if (colon < 1) {
                    throw new HttpError(400, "malformed header");
                }
                headers.put(h.substring(0, colon),
                        h.substring(colon + 1).trim());
            }
            if (headers.containsKey("Transfer-Encoding")) {
                throw new HttpError(501, "no chunked support");
            }
            String size = headers.getOrDefault("Content-Length", "0");
            if (!size.matches("\\d{1,18}")) {
                throw new HttpError(400, "bad length");
            }
            if (Long.parseLong(size) > MAX_BODY) {
                throw new HttpError(413, "body too large");
            }
            int length = Integer.parseInt(size);
            byte[] body = in.readNBytes(length);
            if (body.length < length) throw new EOFException();
            String path = start[1].split("\\?", 2)[0];
            return new Request(start[0], path,
                    new String(body, UTF_8), Map.of());
        }
    }

    // ---------- routes ----------
    static class Router {
        private record Route(String method, String[] parts,
                             Handler handler) { }
        private final List<Route> routes = new ArrayList<>();

        Router on(String method, String pattern, Handler handler) {
            routes.add(new Route(method, pattern.split("/"), handler));
            return this;
        }

        Response dispatch(Request r) throws Exception {
            boolean pathKnown = false;
            for (Route route : routes) {
                var vars = match(route.parts(), r.path().split("/"));
                if (vars == null) continue;
                if (route.method().equals(r.method())) {
                    return route.handler().handle(new Request(
                            r.method(), r.path(), r.body(), vars));
                }
                pathKnown = true;
            }
            throw pathKnown ? new HttpError(405, "wrong method")
                    : new HttpError(404, "not found: " + r.path());
        }

        static Map<String, String> match(String[] pattern,
                                         String[] path) {
            if (pattern.length != path.length) return null;
            Map<String, String> vars = new HashMap<>();
            for (int i = 0; i < path.length; i++) {
                String p = pattern[i];
                if (p.startsWith("{")) {
                    vars.put(p.substring(1, p.length() - 1), path[i]);
                } else if (!p.equals(path[i])) return null;
            }
            return vars;
        }
    }

    // ---------- JSON ----------
    static Response json(int status, Object value) {
        return new Response(status, toJson(value));
    }

    static String toJson(Object value) {
        return switch (value) {
            case null -> "null";
            case Number n -> n.toString();
            case Boolean b -> b.toString();
            case Map<?, ?> m -> m.entrySet().stream()
                    .map(e -> toJson("" + e.getKey()) + ":"
                            + toJson(e.getValue()))
                    .collect(Collectors.joining(",", "{", "}"));
            case Collection<?> c -> c.stream().map(Main::toJson)
                    .collect(Collectors.joining(",", "[", "]"));
            default -> {
                var out = new StringBuilder("\"");
                for (char c : value.toString().toCharArray()) {
                    if (c == '"' || c == '\\') out.append('\\');
                    if (c >= ' ') out.append(c);
                    else out.append("\\u00").append(c < 16 ? "0" : "")
                            .append(Integer.toHexString(c));
                }
                yield out.append('"').toString();
            }
        };
    }

    // ---------- server ----------
    static class Server implements AutoCloseable {
        private final Router router;
        private final ServerSocket socket;
        private final ExecutorService workers =
                Executors.newVirtualThreadPerTaskExecutor();
        private final Thread acceptor;

        Server(Router router) throws IOException {
            this.router = router;
            socket = new ServerSocket(0, 50,
                    InetAddress.getLoopbackAddress());
            acceptor = Thread.ofPlatform().name("acceptor")
                    .start(this::acceptLoop);
        }

        int port() { return socket.getLocalPort(); }

        private void acceptLoop() {
            while (!socket.isClosed()) {
                try {
                    greet(socket.accept());
                } catch (IOException e) {
                    if (!socket.isClosed()) {
                        System.out.println("accept: " + e);
                    }
                }
            }
        }

        private void greet(Socket client) throws IOException {
            try {
                workers.submit(() -> talk(client));
            } catch (RejectedExecutionException e) {
                client.close();     // arrived at the moment of shutdown
            }
        }

        private void talk(Socket client) {
            try (client) {
                client.setSoTimeout(3_000);
                var in = new BufferedInputStream(
                        client.getInputStream());
                Response response = answer(in);
                write(client.getOutputStream(), response);
            } catch (IOException e) {
                // client gone: nobody left to answer
            }
        }

        private Response answer(InputStream in) throws IOException {
            try {
                return router.dispatch(Parser.parse(in));
            } catch (HttpError e) {
                return json(e.status, Map.of("error", e.getMessage()));
            } catch (IOException e) {
                throw e;
            } catch (Exception e) {
                System.out.println("  [log] " + e);
                return json(500, Map.of("error", "server error"));
            }
        }

        private void write(OutputStream out, Response r)
                throws IOException {
            byte[] body = r.json().getBytes(UTF_8);
            String head = "HTTP/1.1 " + r.status() + " -\r\n"
                    + "Content-Type: application/json\r\n"
                    + "Content-Length: " + body.length + "\r\n"
                    + "Connection: close\r\n\r\n";
            var all = new ByteArrayOutputStream();
            all.write(head.getBytes(UTF_8));
            all.write(body);
            out.write(all.toByteArray());
            out.flush();
        }

        @Override
        public void close() throws IOException {
            socket.close();                     // 1. no new ones
            workers.shutdown();
            try {                               // 2. wait for our own
                if (!workers.awaitTermination(5, TimeUnit.SECONDS)) {
                    workers.shutdownNow();      // 3. but not forever
                }
                acceptor.join(1_000);
            } catch (InterruptedException e) {
                workers.shutdownNow();
                Thread.currentThread().interrupt();
            }
        }
    }

    // ---------- application ----------
    static class Notes {
        private final Map<Integer, String> all =
                new ConcurrentSkipListMap<>();
        private final AtomicInteger nextId = new AtomicInteger(1);

        Map<String, Object> add(String text) {
            if (text.isBlank()) throw new HttpError(400, "empty");
            int id = nextId.getAndIncrement();
            all.put(id, text);
            return note(id, text);
        }
        Map<String, Object> find(String idText) {
            int id;
            try {
                id = Integer.parseInt(idText);
            } catch (NumberFormatException e) {
                throw new HttpError(400, "id must be a number");
            }
            String text = all.get(id);
            if (text == null) throw new HttpError(404, "not found: " + id);
            return note(id, text);
        }
        private static Map<String, Object> note(int id, String text) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", id);
            m.put("text", text);
            return m;
        }
    }

    // ---------- testing ----------
    public static void main(String[] args) throws Exception {
        Notes notes = new Notes();
        var entered = new CountDownLatch(1);
        Router router = new Router()
                .on("GET", "/notes", r -> json(200, notes.all.values()))
                .on("POST", "/notes",
                        r -> json(201, notes.add(r.body())))
                .on("GET", "/notes/{id}",
                        r -> json(200, notes.find(r.vars().get("id"))))
                .on("GET", "/slow", r -> {
                    entered.countDown();
                    Thread.sleep(200);
                    return json(200, "made it");
                })
                .on("GET", "/boom", r -> {
                    throw new IllegalStateException("secret table");
                });

        HttpClient client = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1).build();
        Server server = new Server(router);
        URI base = URI.create("http://127.0.0.1:" + server.port());

        show(client, base, "POST", "/notes", "buy \"coffee\"");
        show(client, base, "POST", "/notes", " ");
        show(client, base, "GET", "/notes/1", "");
        show(client, base, "GET", "/notes/99", "");
        show(client, base, "GET", "/notes/abc", "");
        show(client, base, "DELETE", "/notes", "");
        show(client, base, "GET", "/nowhere", "");
        show(client, base, "GET", "/boom", "");

        try (Socket raw = new Socket("127.0.0.1", server.port())) {
            raw.getOutputStream().write("abracadabra\r\n".getBytes(UTF_8));
            String reply = new String(
                    raw.getInputStream().readAllBytes(), UTF_8);
            System.out.println("raw request -> " + reply.split(" ")[1]);
        }

        List<CompletableFuture<Integer>> many = new ArrayList<>();
        for (int i = 0; i < 40; i++) {
            many.add(client.sendAsync(
                    request(base, "POST", "/notes", "note " + i),
                    HttpResponse.BodyHandlers.ofString())
                    .thenApply(HttpResponse::statusCode));
        }
        long created = many.stream().map(CompletableFuture::join)
                .filter(s -> s == 201).count();
        System.out.println("created in parallel: " + created
                + ", total: " + notes.all.size());

        var slow = client.sendAsync(request(base, "GET", "/slow", ""),
                HttpResponse.BodyHandlers.ofString());
        entered.await(5, TimeUnit.SECONDS); // the request is already inside
        server.close();
        System.out.println("after shutdown: " + slow.join().body());
        try {
            show(client, base, "GET", "/notes", "");
        } catch (IOException e) {
            System.out.println("server no longer accepts");
        }
    }

    static HttpRequest request(URI base, String method, String path,
                               String body) {
        return HttpRequest.newBuilder(base.resolve(path))
                .timeout(java.time.Duration.ofSeconds(5))
                .method(method, body.isEmpty()
                        ? HttpRequest.BodyPublishers.noBody()
                        : HttpRequest.BodyPublishers.ofString(body))
                .build();
    }

    static void show(HttpClient client, URI base, String method,
                     String path, String body) throws Exception {
        var response = client.send(request(base, method, path, body),
                HttpResponse.BodyHandlers.ofString());
        System.out.println(method + " " + path + " -> "
                + response.statusCode() + " " + response.body());
    }
}
```
```output
POST /notes -> 201 {"id":1,"text":"buy \"coffee\""}
POST /notes -> 400 {"error":"empty"}
GET /notes/1 -> 200 {"id":1,"text":"buy \"coffee\""}
GET /notes/99 -> 404 {"error":"not found: 99"}
GET /notes/abc -> 400 {"error":"id must be a number"}
DELETE /notes -> 405 {"error":"wrong method"}
GET /nowhere -> 404 {"error":"not found: /nowhere"}
  [log] java.lang.IllegalStateException: secret table
GET /boom -> 500 {"error":"server error"}
raw request -> 400
created in parallel: 40, total: 41
after shutdown: "made it"
server no longer accepts
```

After the status number we write a dash instead of words like `OK`: the explanation is meant for people, and programs look only at the number.

Look at the last two lines. The slow request was already inside when we called `close()`, and it still got its answer. A new client was refused at once. This is how servers are updated in the middle of the day without anyone noticing.

:::quiz
Why is `acceptor` a platform thread, while the conversations are held by virtual ones?
- [ ] `ServerSocket.accept` does not work in a virtual thread
- [ ] A platform thread accepts connections faster
- [x] There is one of it, it lives long and keeps the JVM from ending, while there are many conversations and they mostly wait
- [ ] Virtual threads cannot create other threads
! Technically `accept` works perfectly well in a virtual thread too. But virtual threads are always daemons: if `main` ended, the server would vanish together with them. One ordinary thread costs nothing and keeps the program alive. And for thousands of conversations it is the cheapness of waiting that counts.
:::

## What is still missing

The server works, yet before it meets the real internet a few more things are worth adding. They are not defects in the code but next steps.

- **A limit on simultaneous conversations.** There can be a million virtual threads, but there is no memory for a million requests. Put a `Semaphore` before `submit` and answer 503 to the surplus.
- **Slow clients.** `setSoTimeout` limits *each* read. Whoever sends one byte every two seconds will hold a thread for hours. An overall deadline for the request is needed as well.
- **Decoding the path.** We do not decode `/notes/caf%C3%A9`. This has to be done *after* splitting on `/`, otherwise `%2F` turns into an extra separator.
- **Encryption.** TLS is usually taken on by a proxy in front, nginx for example, which talks to you in plain HTTP.

> [!DEEP]
> If you close a socket while unread bytes still lie in it, TCP sends not a polite "the end" but an abrupt RST, and the client may lose even the answer you had time to write. Our server risks this when it answers 413 halfway through an upload. Real servers first close their own side for writing (`shutdownOutput`), then for a short while read the remainder and throw it away, and only then hang up.

:::exercise A guard at the entrance
A handler is a function, and a function can be wrapped in another function. This is how permission checks, a log or timing are added without touching the handlers themselves. Such a wrapper is called middleware or a filter.

Write two methods:

- `requireToken(String token, Handler next)` returns a handler that lets the request through if `request.token()` equals `token`, and otherwise answers `401 token required` (status 401, body `token required`) without calling `next`;
- `logged(Handler next)` returns a handler that calls `next`, prints `path -> status` and returns that same response.

In `main` they are already connected. Think about why the refusal shows up in the log.

@hint `Handler` is a functional interface, so you can return a lambda: `return request -> { … };`
@hint `request.token()` can be `null`, so compare as `token.equals(request.token())`.
@hint In `logged`, store the response in a variable: it has to be both printed and returned.

```java starter
public class Main {
    record Request(String path, String token) { }
    record Response(int status, String body) { }
    interface Handler { Response handle(Request request); }

    static Handler requireToken(String token, Handler next) {
        return next;            // TODO
    }

    static Handler logged(Handler next) {
        return next;            // TODO
    }

    public static void main(String[] args) {
        Handler secret = r -> new Response(200, "borscht recipe");
        Handler app = logged(requireToken("elephant", secret));

        System.out.println(app.handle(
                new Request("/plan", "elephant")).body());
        System.out.println(app.handle(
                new Request("/plan", null)).body());
        System.out.println(app.handle(
                new Request("/plan2", "mouse")).body());
    }
}
```
```java solution
public class Main {
    record Request(String path, String token) { }
    record Response(int status, String body) { }
    interface Handler { Response handle(Request request); }

    static Handler requireToken(String token, Handler next) {
        return request -> token.equals(request.token())
                ? next.handle(request)
                : new Response(401, "token required");
    }

    static Handler logged(Handler next) {
        return request -> {
            Response response = next.handle(request);
            System.out.println(request.path() + " -> "
                    + response.status());
            return response;
        };
    }

    public static void main(String[] args) {
        Handler secret = r -> new Response(200, "borscht recipe");
        Handler app = logged(requireToken("elephant", secret));

        System.out.println(app.handle(
                new Request("/plan", "elephant")).body());
        System.out.println(app.handle(
                new Request("/plan", null)).body());
        System.out.println(app.handle(
                new Request("/plan2", "mouse")).body());
    }
}
```
```output
/plan -> 200
borscht recipe
/plan -> 401
token required
/plan2 -> 401
token required
```
:::

## Summary

- The parser, the router and the handlers are separate parts that are tested without a network. The network code has stayed thin.
- Every quantity dictated by the client is limited before memory is allocated, and every bad request has its own status.
- Errors are handled in one place: 4xx with an explanation, 5xx without details but with an entry in the log.
- A handler is a lambda, so permissions, logging and timing are added as wrappers.
- Graceful shutdown: accept no new clients, wait for your own, set a limit.

Our server's notes vanish as soon as it stops. The last project will fix that: we will write a store that remembers everything, even if the power is cut in the middle of a write.
