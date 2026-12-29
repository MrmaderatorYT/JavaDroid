# HttpClient: requests, responses, async

In the last lesson the client put together the line `GET /hello HTTP/1.1` by itself. To do the same for a real site, we would have to add TLS, redirects, chunked encoding, compression, reuse of connections and timeouts. All of that has already been written. Since Java 11 the standard library has `java.net.http.HttpClient`:

```java run jvm
import com.sun.net.httpserver.HttpServer;
import java.net.*;
import java.net.http.*;

public class Main {
    static HttpServer start() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress(
                InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/hello", x -> {
            byte[] body = "Welcome!".getBytes("UTF-8");
            x.getResponseHeaders().set("Content-Type",
                    "text/plain; charset=utf-8");
            x.sendResponseHeaders(200, body.length);
            x.getResponseBody().write(body);
            x.close();
        });
        server.start();
        return server;
    }

    public static void main(String[] args) throws Exception {
        HttpServer server = start();
        String base = "http://127.0.0.1:" + server.getAddress().getPort();

        HttpClient client = HttpClient.newHttpClient();
        HttpRequest request = HttpRequest.newBuilder(
                URI.create(base + "/hello")).build();
        HttpResponse<String> response = client.send(request,
                HttpResponse.BodyHandlers.ofString());

        System.out.println(response.statusCode());
        System.out.println(response.body());
        System.out.println(response.headers()
                .firstValue("content-length").orElse("?"));
        server.stop(0);
    }
}
```
```output
200
Welcome!
8
```

The server in these examples is a practice one and lives on your own device, so we are not contacting anyone outside. Replace the address with a real one, and the client code will not change.

> [!NOTE]
> Android has no package `java.net.http`. The de facto standard there is the OkHttp library, and the system itself still contains the old `HttpURLConnection`, which we will come back to at the end of the lesson. The ideas are the same everywhere: timeouts, retries, statuses.

## Three leading characters

- `HttpClient` keeps a pool of open connections, the settings and the cookies. It is expensive, thread-safe, and there should be **one per application**. Creating it for every request means starting with a handshake each time.
- `HttpRequest` is an immutable description of a request. It can be sent as many times as you like.
- `HttpResponse<T>` is a status, headers and a body of type `T`. Which type that is, is decided by the *body handler*.

A handler is chosen by the size and purpose of the response: `ofString()` and `ofByteArray()` gather everything in memory, `ofFile(path)` writes straight to disk, `ofInputStream()` and `ofLines()` hand it over bit by bit, `discarding()` throws it away. For a file of a hundred megabytes the first two are a bad idea.

A more complex request is built with the same builder:

```java
HttpRequest create = HttpRequest.newBuilder(URI.create(base + "/notes"))
        .header("Content-Type", "application/json")
        .header("Accept", "application/json")
        .timeout(Duration.ofSeconds(10))
        .POST(HttpRequest.BodyPublishers.ofString("{\"text\":\"honey\"}"))
        .build();
```

> [!WARNING]
> A status of 404 or 500 **is not an exception**. `send` throws an `IOException` only when no response was received at all: no connection, a break, time ran out. If the server responded with anything whatsoever, the method has completed successfully, and checking `statusCode()` is up to you. A program that forgets this parses an error page as if it were data.

:::quiz
`client.send(...)` returned a response without an exception. What does that guarantee?
- [ ] The status is 200
- [ ] The status is within 2xx, because for the rest the client throws an `HttpException`
- [x] Only that the server sent a valid HTTP response
- [ ] The operation on the server was carried out
! An exception means "the conversation did not take place". "It took place, but I was refused" is read from the status. There is no class `HttpException` in this API. And whether the operation was carried out is, once again, stated by the status, and even that is on the server's conscience.
:::

## Timeouts

As with sockets, there are two of them, and by default **neither is set**:

```java run jvm
import com.sun.net.httpserver.HttpServer;
import java.net.*;
import java.net.http.*;
import java.time.Duration;

public class Main {
    public static void main(String[] args) throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress(
                InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/fast", x -> {
            x.sendResponseHeaders(204, -1);
            x.close();
        });
        server.createContext("/slow", x -> {
            try { Thread.sleep(1200); } catch (InterruptedException e) { }
            x.sendResponseHeaders(204, -1);
            x.close();
        });
        server.start();

        String base = "http://127.0.0.1:" + server.getAddress().getPort();
        HttpClient client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10)).build();
        var fast = HttpRequest.newBuilder(URI.create(base + "/fast"))
                .timeout(Duration.ofSeconds(30)).build();
        var slow = HttpRequest.newBuilder(URI.create(base + "/slow"))
                .timeout(Duration.ofMillis(400)).build();
        var discard = HttpResponse.BodyHandlers.discarding();
        try {
            System.out.println(client.send(fast, discard).statusCode());
            client.send(slow, discard);
        } catch (HttpConnectTimeoutException e) {
            System.out.println("could not connect");
        } catch (HttpTimeoutException e) {
            System.out.println("connected, but the response came too late");
        }
        server.stop(0);
    }
}
```
```output
204
connected, but the response came too late
```

The order of the `catch` blocks matters: `HttpConnectTimeoutException` is a subclass of `HttpTimeoutException`, so the more precise one comes first. The difference is useful in practice as well. If we could not connect, the server never saw the request, and repeating is safe. If the response was late, the request may have been carried out. We will return to this in a moment.

## Several requests at once

A screen in an app shows a profile, news and weather from three addresses, 200 ms each. One after another that makes 600 ms. But during that time the program *does* nothing, it waits. And you can wait for three things at once. The method `sendAsync` returns immediately and gives you a `CompletableFuture`, a promise of a future result. These will get a lesson of their own, and for now two methods are enough: `thenApply` says what to do with the result when it appears, `join` waits for it.

```java run jvm
import com.sun.net.httpserver.HttpServer;
import java.net.*;
import java.net.http.*;
import java.util.*;
import java.util.concurrent.*;

public class Main {
    public static void main(String[] args) throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress(
                InetAddress.getLoopbackAddress(), 0), 0);
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.createContext("/", x -> {
            try { Thread.sleep(200); } catch (InterruptedException e) { }
            byte[] body = ("data " + x.getRequestURI().getPath())
                    .getBytes("UTF-8");
            x.sendResponseHeaders(200, body.length);
            x.getResponseBody().write(body);
            x.close();
        });
        server.start();
        String base = "http://127.0.0.1:" + server.getAddress().getPort();
        HttpClient client = HttpClient.newHttpClient();

        long start = System.nanoTime();
        List<CompletableFuture<String>> futures = new ArrayList<>();
        for (String path : List.of("/profile", "/news", "/weather")) {
            var request = HttpRequest.newBuilder(
                    URI.create(base + path)).build();
            futures.add(client.sendAsync(request,
                            HttpResponse.BodyHandlers.ofString())
                    .thenApply(HttpResponse::body));
        }
        for (var f : futures) System.out.println(f.join());
        long ms = (System.nanoTime() - start) / 1_000_000;
        System.out.println("in " + ms + " ms");
        server.stop(0);
    }
}
```
```output any
data /profile
data /news
data /weather
in 262 ms
```

The time is roughly that of the longest request, not the sum. Notice the two *separate* loops: in the first one all the requests start, in the second we wait. If `join()` stood right after `sendAsync`, the next request would not begin until the previous one had ended, and the asynchrony would come down to a fancy way of writing a plain `send`.

It is not worth overdoing, either. A thousand simultaneous requests to one server look like an attack, and it will respond with `429 Too Many Requests` or simply block you.

> [!DEEP]
> By default the client offers HTTP/2 and falls back to HTTP/1.1 if the server does not know it. In HTTP/2 all three requests would travel over *one* connection, in interleaved pieces. For `https` the agreement is reached during the TLS handshake (the ALPN extension), so no extra round trips are needed. You can find out what was agreed with `response.version()`.

## Redirects and cookies

A response of 301 or 302 says "look at the address in the `Location` header". A browser goes there by itself, and `HttpClient` by default does **not**: you get the status 302, and whether to go on is for you to decide. This is how you turn it on:

```java
HttpClient client = HttpClient.newBuilder()
        .followRedirects(HttpClient.Redirect.NORMAL)
        .cookieHandler(new CookieManager())
        .build();
```

`NORMAL` follows redirects except for the dangerous one from `https` to `http`. What you should not do is write a loop of your own without a limit: two servers can send you to each other for ever.

The second line turns on **cookies**. The server sends a header `Set-Cookie: session=abc`, the client stores it and adds `Cookie: session=abc` to every later request to the same site. That is how HTTP, which has no memory, acquires one. `CookieManager` keeps cookies only in the memory of the process, and after a restart they have to be obtained anew.

## Repeating: when you may and when you may not

A mobile network is unreliable, so you will have to repeat requests. Imagine: you sent "transfer 100 hryvnias" and got a timeout. Should you repeat? Remember the lesson on UDP: silence does not say *what* was lost, the request or the response.

A request is called **idempotent** if carrying it out twice is the same as carrying it out once. "Set the volume to 5" is idempotent, "turn the volume up by 1" is not. According to the standard, `GET`, `HEAD`, `PUT` and `DELETE` must be like that. `POST` does not promise it, so it must not be repeated automatically.

If you need to repeat a `POST` as well, the client makes up a unique **idempotency key** and sends it with every attempt. The server remembers the keys it has carried out. That is the whole trick, and here it is together with a server that "loses" the response the first time:

```java run jvm
import com.sun.net.httpserver.HttpServer;
import java.net.*;
import java.net.http.*;
import java.time.Duration;
import java.util.*;

public class Main {
    static int balance = 1000;
    static int calls = 0;
    static final Set<String> done = new HashSet<>();

    static HttpServer start() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress(
                InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/pay", x -> {
            String key = x.getRequestHeaders()
                    .getFirst("Idempotency-Key");
            if (done.add(key)) balance -= 100;
            if (++calls == 1) {         // done, but the response "got lost"
                x.sendResponseHeaders(503, -1);
            } else {
                x.sendResponseHeaders(204, -1);
            }
            x.close();
        });
        server.start();
        return server;
    }

    public static void main(String[] args) throws Exception {
        HttpServer server = start();
        HttpClient client = HttpClient.newHttpClient();
        String key = UUID.randomUUID().toString();   // one per operation
        URI uri = URI.create("http://127.0.0.1:"
                + server.getAddress().getPort() + "/pay");
        try {
            for (int attempt = 1; attempt <= 3; attempt++) {
                HttpRequest pay = HttpRequest.newBuilder(uri)
                        .header("Idempotency-Key", key)
                        .timeout(Duration.ofSeconds(10))
                        .POST(HttpRequest.BodyPublishers.noBody())
                        .build();
                int status = client.send(pay, HttpResponse
                        .BodyHandlers.discarding()).statusCode();
                System.out.println("attempt " + attempt + ": " + status);
                if (status < 500) break;
                Thread.sleep(50L << attempt);
            }
        } finally {
            server.stop(0);
        }
        System.out.println("balance " + balance);
    }
}
```
```output
attempt 1: 503
attempt 2: 204
balance 900
```

The server received two requests and took the money once. Remove the check `done.add(key)`, and the person will pay twice.

### A pause that grows

The `Thread.sleep(50L << attempt)` in the example is no accident. If the server went down under load, immediate retries from thousands of clients will not let it get back up. So the pause **doubles** each time (exponential backoff): 100, 200, 400 ms. And a random share is added to it (**jitter**), so that clients that got an error at the same time do not come back at the same time. Otherwise they hit the server in waves, marching in step.

The number of attempts is limited. Repeating makes sense after a timeout, a break, 429 and 502–504. After 400, 401 or 404 you will hear nothing new. If the server sent a `Retry-After` header, obey it rather than a formula of your own.

:::quiz
An app sent `POST /orders` and got an `HttpTimeoutException`. There is no idempotency key. Which behaviour is best?
- [ ] Repeat at once: a timeout means the request did not arrive
- [ ] Repeat with a doubling pause until it works
- [x] Do not repeat blindly, but first check with a `GET` whether the order has appeared
- [ ] Do nothing and show the user a success message
! The request may have arrived and the response may have been late, so a blind repeat risks creating a second order. A doubling pause spares the server but does not protect against a duplicate. `GET` is idempotent, so you can use it to find out the truth as many times as you like.
:::

## HttpURLConnection: a veteran

On Android without libraries you will have to deal with a class from 1997. It works, it is just awkward:

```java
HttpURLConnection c = (HttpURLConnection) new URL(address)
        .openConnection();
c.setConnectTimeout(3000);
c.setReadTimeout(5000);
c.setRequestMethod("POST");
c.setDoOutput(true);
try (OutputStream out = c.getOutputStream()) {
    out.write(json.getBytes(StandardCharsets.UTF_8));
}
int status = c.getResponseCode();
InputStream in = status < 400 ? c.getInputStream() : c.getErrorStream();
```

What you need to know about its character:

- the request sets off not at `openConnection()` but when you first ask about the response;
- for a status of 400 and above `getInputStream()` throws an `IOException`, and the body of the error is in `getErrorStream()`, which may even be `null`;
- the body has to be read to the end and closed, otherwise the connection will not return to the pool;
- it follows redirects by itself but does not cross between `http` and `https`.

:::exercise A sensible retry
Write `call(int[] answers)`, which models retries. The array contains the statuses with which the server responds to the 1st, 2nd, … attempts (there are always enough of them). The rules:

- no more than 4 attempts in all;
- repeat for the statuses 429, 502, 503, 504, stop after any other;
- before a repeat there is a pause: 100 ms, then twice as long each time. Do not really sleep, just print `pause N`;
- every attempt prints `attempt K: S`, where S is the status;
- at the end print `success` if the last status is within 200–299, otherwise `failure`.

@hint A loop over the attempt number and a variable `pause = 100` that you multiply by 2.
@hint After the last, fourth attempt there must be no pause.

```java starter
public class Main {
    static boolean retryable(int status) {
        return false;   // TODO
    }

    static void call(int[] answers) {
        // TODO
    }

    public static void main(String[] args) {
        call(new int[] {503, 429, 200});
        call(new int[] {404, 200});
        call(new int[] {500});
        call(new int[] {503, 503, 503, 502, 200});
    }
}
```
```java solution
public class Main {
    static boolean retryable(int status) {
        return status == 429 || status >= 502 && status <= 504;
    }

    static void call(int[] answers) {
        int pause = 100;
        int status = 0;
        for (int attempt = 1; attempt <= 4; attempt++) {
            status = answers[attempt - 1];
            System.out.println("attempt " + attempt + ": " + status);
            if (!retryable(status) || attempt == 4) break;
            System.out.println("pause " + pause);
            pause *= 2;
        }
        System.out.println(status / 100 == 2 ? "success" : "failure");
    }

    public static void main(String[] args) {
        call(new int[] {503, 429, 200});
        call(new int[] {404, 200});
        call(new int[] {500});
        call(new int[] {503, 503, 503, 502, 200});
    }
}
```
```output
attempt 1: 503
pause 100
attempt 2: 429
pause 200
attempt 3: 200
success
attempt 1: 404
failure
attempt 1: 500
failure
attempt 1: 503
pause 100
attempt 2: 503
pause 200
attempt 3: 503
pause 400
attempt 4: 502
failure
```
:::

## Summary

- One `HttpClient` per application: it holds the pool of connections.
- An exception means the conversation did not take place. A refusal by the server is read from `statusCode()`.
- Always set the timeouts for connecting and for the response: by default there are none.
- `sendAsync` runs requests in parallel; first start them all, then wait.
- It is safe to repeat only idempotent requests or requests with a key, and always with a growing pause and a random addition.

The requests are flying, but nobody has asked yet how much they weigh. For a user with a 5 GB plan that is no trifle at all.
