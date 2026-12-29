# Project: a parallel page crawler

A search engine begins with a program that opens a page, finds the links on it, opens those, finds new ones, and so on. Such a program is called a **crawler**. On a smaller scale crawlers check a site for broken links or make a copy of it.

For us it is an excellent exam on the whole chapter. The work consists almost entirely of waiting for the network, tasks spawn new tasks, pages link to one another in circles, some do not answer, and some answer with an error. And the server must not be bombarded with requests.

We will leave other people's sites alone and set up our own right inside the program. The plan is this:

1. a site, and downloading a single page;
2. a sequential crawl, so as to have the right answer;
3. a parallel crawl, and the question "when have we finished?";
4. errors, a limit, an overall deadline and cancellation;
5. everything together, over real HTTP.

## Step 1. A site and one page

We describe the graph of pages with an ordinary `Map`: an address and a list of links. The server turns it into HTML, and the client pulls the links back out with a regular expression.

```java run jvm
import com.sun.net.httpserver.HttpServer;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

public class Main {
    static final Map<String, List<String>> SITE = Map.of(
            "/", List.of("/books", "/about"),
            "/books", List.of("/", "/books/java"),
            "/about", List.of("/"),
            "/books/java", List.of("/books"));

    static String html(List<String> links) {
        StringBuilder page = new StringBuilder("<html>");
        for (String link : links) {
            page.append("<a href=\"").append(link).append("\">here</a>");
        }
        return page.append("</html>").toString();
    }

    static final Pattern HREF = Pattern.compile("href=\"([^\"]+)\"");

    static List<String> links(String html) {
        return HREF.matcher(html).results().map(m -> m.group(1)).toList();
    }

    public static void main(String[] args) throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress(
                InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", exchange -> {
            List<String> out = SITE.get(exchange.getRequestURI().getPath());
            byte[] body = html(out == null ? List.of() : out).getBytes("UTF-8");
            exchange.sendResponseHeaders(out == null ? 404 : 200, body.length);
            try (var stream = exchange.getResponseBody()) {
                stream.write(body);
            }
        });
        server.start();
        try {
            URI root = URI.create("http://127.0.0.1:"
                    + server.getAddress().getPort());
            HttpClient client = HttpClient.newHttpClient();
            for (String path : List.of("/books", "/nothing")) {
                HttpResponse<String> answer = client.send(
                        HttpRequest.newBuilder(root.resolve(path))
                                .timeout(Duration.ofSeconds(5)).build(),
                        HttpResponse.BodyHandlers.ofString());
                System.out.println(path + " → " + answer.statusCode()
                        + " " + links(answer.body()));
            }
        } finally {
            server.stop(0);
        }
    }
}
```
```output
/books → 200 [/, /books/java]
/nothing → 404 []
```

The server listens only on the loopback interface, so it cannot be seen from outside, and port 0 asks the system for any free one. All this is familiar from the chapter on networking.

> [!NOTE]
> Parsing arbitrary HTML with a regular expression is a bad idea: real pages have links in comments, various kinds of quotes, broken tags. For a site of our own it will do, but in real life people use a ready-made parser, such as the jsoup library.

## Step 2. First right, then fast

Let us separate the *crawl* from the *network*. The crawl does not care where a page came from, all it needs is a function "address → links". Let us call it `Fetcher`. Thanks to it the logic can be checked without a server, on a simple `Map`, and the program will be half as long.

A sequential crawl is a queue and a set of visited pages. Without the set we would go round in circles for ever: `/` → `/about` → `/`.

```java run
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

public class Main {
    interface Fetcher {
        List<String> fetch(String path) throws Exception;
    }

    static final Map<String, List<String>> SITE = Map.of(
            "/", List.of("/books", "/about"),
            "/books", List.of("/", "/books/java", "/books/sql"),
            "/about", List.of("/", "/books"),
            "/books/java", List.of("/books", "/books/sql"),
            "/books/sql", List.of("/books"));

    static Set<String> crawl(String start, Fetcher fetcher) throws Exception {
        Set<String> seen = new TreeSet<>(Set.of(start));
        Deque<String> queue = new ArrayDeque<>(seen);
        while (!queue.isEmpty()) {
            for (String link : fetcher.fetch(queue.removeFirst())) {
                if (seen.add(link)) queue.addLast(link);
            }
        }
        return seen;
    }

    public static void main(String[] args) throws Exception {
        int[] fetched = new int[1];
        Set<String> pages = crawl("/", path -> {
            fetched[0]++;
            return SITE.get(path);
        });
        System.out.println(pages);
        System.out.println("downloads: " + fetched[0]);
    }
}
```
```output
[/, /about, /books, /books/java, /books/sql]
downloads: 5
```

The line `if (seen.add(link))` does two jobs in one call: `add` returns `true` only if the element was not there yet. Remember it, for in a moment it will become decisive.

This crawl is correct and slow: if a page takes 100 ms to answer, a thousand pages will take almost two minutes, and the program will spend all that time waiting.

## Step 3. In parallel, and when to stop

Each page gets a virtual thread of its own. Found a new link, start another one. The set of visited pages is now shared, so we take `ConcurrentHashMap.newKeySet()`. But the stopping condition breaks.

"The queue is empty" no longer means "everything is done". Perhaps there is no queue because the last thread is just *reading* a page with a hundred new links on it.

```text
thread 1: / ────┐ found /books, /about
thread 2:       ├─ /books ──────────┐ found /books/java
thread 3:       ├─ /about ─┐        │
                           ↑        ├─ /books/java ──┐
               "nothing left"?      still going!     the end
```

We need to count unfinished tasks: plus one *before* the launch, minus one after completion. Zero means the end. This is what `Phaser` can do, with participants coming and going on the move:

```java run jvm
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Phaser;
import java.util.concurrent.atomic.AtomicInteger;

public class Main {
    static final Map<String, List<String>> SITE = Map.of(
            "/", List.of("/books", "/about"),
            "/books", List.of("/", "/books/java", "/books/sql"),
            "/about", List.of("/", "/books"),
            "/books/java", List.of("/books", "/books/sql"),
            "/books/sql", List.of("/books"));

    static final Set<String> seen = ConcurrentHashMap.newKeySet();
    static final Phaser pending = new Phaser(1);        // 1 is main
    static final AtomicInteger fetched = new AtomicInteger();

    static void visit(String path) {
        if (!seen.add(path)) return;            // already taken
        pending.register();                     // plus one, before launch
        Thread.startVirtualThread(() -> {
            try {
                Thread.sleep(20);               // the "network"
                fetched.incrementAndGet();
                for (String link : SITE.get(path)) visit(link);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                pending.arriveAndDeregister();  // minus one, no matter what
            }
        });
    }

    public static void main(String[] args) {
        visit("/");
        pending.arriveAndAwaitAdvance();        // wait until all have left
        System.out.println(new TreeSet<>(seen));
        System.out.println("downloads: " + fetched);
    }
}
```
```output
[/, /about, /books, /books/java, /books/sql]
downloads: 5
```

The answer is the same as the sequential one's. Two threads came across `/books/sql`, but `seen.add` is atomic, so only one of them got `true`, and it would be the same even if they had arrived at the same instant. Had we written `if (!seen.contains(path)) { seen.add(path); … }`, two threads arriving together could both pass the check and download the page twice. On our tiny site with its even delays you will hardly catch this, but on a real one you will.

The order in relation to `finally` is no accident either. We register the children *before* we leave ourselves. So the counter cannot touch zero while there is at least one unfinished branch.

:::quiz
In `visit` the line `pending.register()` was moved inside the new thread, as its first line. What can happen?
- [ ] Nothing, the thread will register before it starts working anyway
- [ ] Each page will be downloaded twice
- [x] The parent may leave before the child has had time to register, and `main` will decide that everything is finished
- [ ] `Phaser` will throw an exception because of an extra participant
! Time passes between the launch of a thread and its first line. If the parent calls `arriveAndDeregister()` in that moment, the counter drops to zero although the work is still going on. That is why the "plus one" is always done by whoever launches.
:::

### Why we go level by level from here

The "greedy" version has a subtle flaw that shows as soon as we want to limit the depth. Suppose two paths lead to `/x`, one of length 2 and one of length 5. Which thread gets there first is up to the network. If it is the one on the longer path, the page is marked with depth 5, its links end up beyond the limit, and we *do not visit* them. Next time it will be the other way round. The program will give different reports for the same site.

So we will go by **levels**: download all the pages of depth 0 in parallel, wait, collect the new links, then depth 1. We find each page by its shortest path, and the report is always the same. The price is that the slowest page of a level holds up the rest, so a timeout becomes compulsory.

And a pleasant surprise: the set `seen` is now changed only by the coordinator, between levels. A concurrent collection is no longer needed.

## Step 4. Errors, a limit, a deadline

A page may fail to open, and that is no reason to lose the rest. So a task returns not a list but an **outcome**, successful or not. We describe it with a `sealed` interface, so that `switch` forces us to consider both cases.

We add three more limits:

- a `Semaphore`: no more than a few requests at a time, so as not to finish off the server;
- `maxDepth`: how deep to go;
- `budget`: how much time is given for *everything*. When it runs out, we cancel what is unfinished and show what we managed to get.

```java run jvm
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;

public class Main {
    interface Fetcher {
        List<String> fetch(String path) throws Exception;
    }

    sealed interface Outcome {}
    record Page(List<String> links) implements Outcome {}
    record Failure(String reason) implements Outcome {}

    static class Crawler {
        private final Fetcher fetcher;
        private final Semaphore slots;
        private final int maxDepth;
        private final Duration budget;

        Crawler(Fetcher fetcher, int parallel, int maxDepth, Duration budget) {
            this.fetcher = fetcher;
            this.slots = new Semaphore(parallel);
            this.maxDepth = maxDepth;
            this.budget = budget;
        }

        SortedMap<String, Outcome> crawl(String start) throws InterruptedException {
            long deadline = System.nanoTime() + budget.toNanos();
            SortedMap<String, Outcome> report = new TreeMap<>();
            Set<String> seen = new HashSet<>(Set.of(start));
            List<String> level = List.of(start);

            for (int depth = 0; depth <= maxDepth && !level.isEmpty(); depth++) {
                Map<String, Outcome> done = fetchAll(level, deadline);
                report.putAll(done);
                List<String> next = new ArrayList<>();
                for (String path : level) {
                    if (done.get(path) instanceof Page page) {
                        for (String link : page.links()) {
                            if (seen.add(link)) next.add(link);
                        }
                    }
                }
                level = next;
            }
            return report;
        }

        private Map<String, Outcome> fetchAll(List<String> paths, long deadline)
                throws InterruptedException {
            Map<String, Outcome> result = new HashMap<>();
            try (var io = Executors.newVirtualThreadPerTaskExecutor()) {
                Map<String, Future<Outcome>> futures = new LinkedHashMap<>();
                for (String path : paths) {
                    futures.put(path, io.submit(() -> fetchOne(path)));
                }
                try {
                    for (var entry : futures.entrySet()) {
                        long left = Math.max(0, deadline - System.nanoTime());
                        result.put(entry.getKey(), await(entry.getValue(), left));
                    }
                } catch (InterruptedException e) {
                    io.shutdownNow();               // cancel the whole crawl
                    throw e;
                }
            }
            return result;
        }

        private Outcome await(Future<Outcome> future, long nanos)
                throws InterruptedException {
            try {
                return future.get(nanos, TimeUnit.NANOSECONDS);
            } catch (TimeoutException e) {
                future.cancel(true);
                return new Failure("out of time, cancelled");
            } catch (ExecutionException e) {
                return new Failure("failure: " + e.getCause());
            }
        }

        private Outcome fetchOne(String path) throws InterruptedException {
            slots.acquire();
            try {
                return new Page(fetcher.fetch(path));
            } catch (InterruptedException e) {
                throw e;                        // we were cancelled
            } catch (Exception e) {
                return new Failure(e.getMessage());
            } finally {
                slots.release();
            }
        }
    }

    static final Map<String, List<String>> SITE = Map.of(
            "/", List.of("/fast", "/slow", "/broken"),
            "/fast", List.of("/", "/deep"),
            "/slow", List.of("/never"),
            "/deep", List.of("/deeper"),
            "/deeper", List.of());

    static List<String> fake(String path) throws Exception {
        if (path.equals("/slow")) Thread.sleep(5_000);
        List<String> links = SITE.get(path);
        if (links == null) throw new IllegalStateException("no such page");
        return links;
    }

    public static void main(String[] args) throws InterruptedException {
        Crawler patient = new Crawler(path -> fake(path), 4, 1,
                Duration.ofMillis(600));
        patient.crawl("/").forEach((path, outcome) ->
                System.out.println(path + "  " + switch (outcome) {
                    case Page p -> "links: " + p.links().size();
                    case Failure f -> f.reason();
                }));
    }
}
```
```output
/  links: 3
/broken  no such page
/fast  links: 2
/slow  out of time, cancelled
```

The program finished in under a second, although `/slow` wanted five. Let us trace how that came about.

There is one deadline for the entire crawl, not one per page. Each `get` receives the *remainder*, and when that is used up, `get(0, …)` returns a ready result or throws a `TimeoutException` at once. Then `cancel(true)` interrupts the thread, `sleep` throws an `InterruptedException`, and `finally` returns the semaphore's permit. And only when all the threads have left does `close()` let us out of `fetchAll`. Not a single orphan: this is the same structured concurrency, assembled by hand.

The entire crawl can be cancelled too, by interrupting the thread that called `crawl`. The wait in `get` throws an `InterruptedException`, `shutdownNow()` interrupts all the downloads of the level, and the exception comes out once they have ended.

The page `/deep` is not in the report because `maxDepth` equals 1. And `/never` is not there because we never got an answer from `/slow`.

> [!WARNING]
> Notice the separate `catch (InterruptedException e) { throw e; }` before the general `catch (Exception e)`. Without it a cancellation would turn into an ordinary `Failure`, the thread would go on working, and the interruption would vanish. A broad `catch` is the commonest place for a cancellation to get lost.

:::quiz
Why does `fetchAll` give each `get` the *remainder* of the time and not the same 600 ms?
- [ ] Because `Future.get` does not accept the same value twice
- [ ] So that slow pages get more time
- [x] Otherwise the waits would add up: ten hung pages in a row would give six seconds
- [ ] So as not to overload the semaphore
! The `get` calls are made one after another. Each could use up its own 600 ms in full, and the overall limit would grow as many times as there are hung pages. A shared deadline makes the limit truly overall.
:::

## Step 5. Everything together, over HTTP

What remains is to replace the made-up `fake` with a real network. The crawl logic in `Crawler` does not change at all, and that is the reward for the `Fetcher` from step two. The network version adds two rules of its own: a response code other than 200 is an error, and a *single* page is given no more than a second and a half.

Are both limits really needed? Yes. The request timeout cuts off a single hung page, while the deadline limits the whole crawl, even if a thousand pages take a second each to answer.

```java run jvm
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;

public class Main {
    // ── The crawl: the same as in step 4 ───────────────────────
    interface Fetcher {
        List<String> fetch(String path) throws Exception;
    }

    sealed interface Outcome {}
    record Page(List<String> links) implements Outcome {}
    record Failure(String reason) implements Outcome {}

    record Crawler(Fetcher fetcher, Semaphore slots, int maxDepth,
                   Duration budget) {

        SortedMap<String, Outcome> crawl(String start) throws InterruptedException {
            long deadline = System.nanoTime() + budget.toNanos();
            SortedMap<String, Outcome> report = new TreeMap<>();
            Set<String> seen = new HashSet<>(Set.of(start));
            List<String> level = List.of(start);
            for (int depth = 0; depth <= maxDepth && !level.isEmpty(); depth++) {
                Map<String, Outcome> done = fetchAll(level, deadline);
                report.putAll(done);
                List<String> next = new ArrayList<>();
                for (String path : level) {
                    if (done.get(path) instanceof Page page) {
                        for (String link : page.links()) {
                            if (seen.add(link)) next.add(link);
                        }
                    }
                }
                level = next;
            }
            return report;
        }

        private Map<String, Outcome> fetchAll(List<String> paths, long deadline)
                throws InterruptedException {
            Map<String, Outcome> result = new HashMap<>();
            try (var io = Executors.newVirtualThreadPerTaskExecutor()) {
                Map<String, Future<Outcome>> futures = new LinkedHashMap<>();
                for (String path : paths) {
                    futures.put(path, io.submit(() -> fetchOne(path)));
                }
                try {
                    for (var entry : futures.entrySet()) {
                        long left = Math.max(0, deadline - System.nanoTime());
                        result.put(entry.getKey(), await(entry.getValue(), left));
                    }
                } catch (InterruptedException e) {
                    io.shutdownNow();               // cancel the whole crawl
                    throw e;
                }
            }
            return result;
        }

        private Outcome await(Future<Outcome> future, long nanos)
                throws InterruptedException {
            try {
                return future.get(nanos, TimeUnit.NANOSECONDS);
            } catch (TimeoutException e) {
                future.cancel(true);
                return new Failure("out of time, cancelled");
            } catch (ExecutionException e) {
                return new Failure("failure: " + e.getCause());
            }
        }

        private Outcome fetchOne(String path) throws InterruptedException {
            slots.acquire();
            try {
                return new Page(fetcher.fetch(path));
            } catch (InterruptedException e) {
                throw e;
            } catch (HttpTimeoutException e) {
                return new Failure("timeout");
            } catch (Exception e) {
                return new Failure(e.getMessage());
            } finally {
                slots.release();
            }
        }
    }

    // ── The network ────────────────────────────────────────────
    static final Pattern HREF = Pattern.compile("href=\"(/[^\"#]*)");

    static Fetcher overHttp(HttpClient client, URI root) {
        return path -> {
            HttpRequest request = HttpRequest.newBuilder(root.resolve(path))
                    .timeout(Duration.ofMillis(1_500)).build();
            HttpResponse<String> answer = client.send(request,
                    HttpResponse.BodyHandlers.ofString());
            if (answer.statusCode() != 200) {
                throw new IOException("code " + answer.statusCode());
            }
            return HREF.matcher(answer.body()).results()
                    .map(m -> m.group(1)).distinct().toList();
        };
    }

    // ── A site for experiments ─────────────────────────────────
    static final Map<String, List<String>> SITE = Map.of(
            "/", List.of("/books", "/about", "https://example.org/"),
            "/about", List.of("/", "/team#ceo"),
            "/books", List.of("/", "/books/1", "/books/2", "/books/99"),
            "/books/1", List.of("/books", "/books/2"),
            "/books/2", List.of("/books", "/report"),
            "/report", List.of("/"),                // hangs
            "/team", List.of("/crash"));

    static final AtomicInteger active = new AtomicInteger();
    static final AtomicInteger peak = new AtomicInteger();

    static HttpServer startSite(ExecutorService workers) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress(
                InetAddress.getLoopbackAddress(), 0), 0);
        server.setExecutor(workers);
        server.createContext("/", exchange -> {
            peak.accumulateAndGet(active.incrementAndGet(), Math::max);
            String path = exchange.getRequestURI().getPath();
            List<String> links = SITE.get(path);
            StringBuilder html = new StringBuilder();
            if (links != null) {
                for (String link : links) {
                    html.append("<a href=\"").append(link).append("\">here</a>");
                }
            }
            try {
                Thread.sleep(path.equals("/report") ? 10_000 : 10);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            active.decrementAndGet();
            int status = path.equals("/crash") ? 500 : links == null ? 404 : 200;
            byte[] body = html.toString().getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, body.length == 0 ? -1 : body.length);
            if (body.length > 0) exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        return server;
    }

    public static void main(String[] args) throws Exception {
        ExecutorService workers = Executors.newVirtualThreadPerTaskExecutor();
        HttpServer server = startSite(workers);
        try {
            URI root = URI.create("http://127.0.0.1:"
                    + server.getAddress().getPort());
            Crawler crawler = new Crawler(
                    overHttp(HttpClient.newHttpClient(), root),
                    new Semaphore(3), 5, Duration.ofSeconds(5));

            SortedMap<String, Outcome> report = crawler.crawl("/");
            int failures = 0;
            for (var entry : report.entrySet()) {
                String line = switch (entry.getValue()) {
                    case Page p -> "ok, links: " + p.links().size();
                    case Failure f -> {
                        failures++;
                        yield "ERROR: " + f.reason();
                    }
                };
                System.out.println(entry.getKey() + "  " + line);
            }
            System.out.println("pages: " + report.size()
                    + ", failed: " + failures);
            System.out.println("at most 3 at once: " + (peak.get() <= 3));
        } finally {
            server.stop(0);
            workers.shutdownNow();
        }
    }
}
```
```output
/  ok, links: 2
/about  ok, links: 2
/books  ok, links: 4
/books/1  ok, links: 2
/books/2  ok, links: 2
/books/99  ERROR: code 404
/crash  ERROR: code 500
/report  ERROR: timeout
/team  ok, links: 1
pages: 9, failed: 3
at most 3 at once: true
```

Run it several times. The order of the requests differs each time, but the report is the same to the letter, because it goes into the `TreeMap` sorted, and the levels do not depend on the speed of the network. A deterministic result from a nondeterministic execution is the mark of a well-designed parallel program. Such a program can be tested.

Small things that are easy to miss:

- the expression `/[^"#]*` takes only internal links and drops the tail `#ceo`, otherwise `/team` and `/team#ceo` would become two pages;
- `https://example.org/` is skipped on purpose: a crawler without the limit "this site only" would wander off across the internet;
- `finally` stops the server even if the crawl has failed. Server threads still asleep over `/report` are interrupted by `shutdownNow()`.

> [!TIP]
> Planning to crawl somebody else's site? Read its `robots.txt`, identify yourself honestly in the `User-Agent` header, keep to one or two simultaneous requests, make pauses, and stop if the server answers 429 or 503. Technically it is easy to send a thousand requests a second, but for a small site that is already an attack.

## What is made of what

| Need | Tool |
|---|---|
| Waiting for the network cheaply | virtual threads |
| Not downloading twice | the atomic `add` of a set |
| Knowing that everything is finished | a `Phaser`, or a crawl by levels |
| Not overloading the server | a `Semaphore` |
| Surviving failures | an `Outcome` instead of an exception |
| Not waiting for ever | a request timeout and a shared deadline |
| Leaving no orphans | `cancel(true)` and `close()` |

:::quiz
Why is an ordinary `HashSet` enough for the set `seen` in the class `Crawler`?
- [ ] Because `HashSet.add` is atomic
- [x] It is read and changed only by the thread that called `crawl`; the tasks return their data through `Future`
- [ ] Because there are few pages
- [ ] Because the semaphore lets threads through one at a time
! The downloading threads do not touch `seen` at all. They hand over a result, and the coordinator puts it in its place. Isolation is more reliable than any synchronisation. The semaphore here is for three, so it does not make threads take turns, and a `HashSet` is unsafe for several threads.
:::

:::exercise Who leads nowhere
The report says *which* pages are broken, but the owner of a site needs to know *where* the links to them are. Complete `brokenLinks(report)`: for each failed page collect the set of successful pages that link to it. Both levels are in alphabetical order.

The program prints lines in the format `/broken ← [/from, /another]`.

@hint Go through the report: if the value is a `Page page`, look at `page.links()`.
@hint Whether a link is broken can be seen from the report: `report.get(link) instanceof Failure`.
@hint Then the familiar `computeIfAbsent(link, x -> new TreeSet<>()).add(source)`.

```java starter
import java.util.List;
import java.util.Map;
import java.util.SortedMap;
import java.util.SortedSet;
import java.util.TreeMap;
import java.util.TreeSet;

public class Main {
    sealed interface Outcome {}
    record Page(List<String> links) implements Outcome {}
    record Failure(String reason) implements Outcome {}

    static SortedMap<String, SortedSet<String>> brokenLinks(
            Map<String, Outcome> report) {
        SortedMap<String, SortedSet<String>> result = new TreeMap<>();
        // TODO
        return result;
    }

    public static void main(String[] args) {
        Map<String, Outcome> report = Map.of(
                "/", new Page(List.of("/books", "/old")),
                "/books", new Page(List.of("/", "/books/99", "/old")),
                "/about", new Page(List.of("/", "/books")),
                "/old", new Failure("code 404"),
                "/books/99", new Failure("timeout"));
        brokenLinks(report).forEach((page, sources) ->
                System.out.println(page + " ← " + sources));
    }
}
```
```java solution
import java.util.List;
import java.util.Map;
import java.util.SortedMap;
import java.util.SortedSet;
import java.util.TreeMap;
import java.util.TreeSet;

public class Main {
    sealed interface Outcome {}
    record Page(List<String> links) implements Outcome {}
    record Failure(String reason) implements Outcome {}

    static SortedMap<String, SortedSet<String>> brokenLinks(
            Map<String, Outcome> report) {
        SortedMap<String, SortedSet<String>> result = new TreeMap<>();
        for (Map.Entry<String, Outcome> entry : report.entrySet()) {
            if (!(entry.getValue() instanceof Page page)) continue;
            for (String link : page.links()) {
                if (report.get(link) instanceof Failure) {
                    result.computeIfAbsent(link, x -> new TreeSet<>())
                            .add(entry.getKey());
                }
            }
        }
        return result;
    }

    public static void main(String[] args) {
        Map<String, Outcome> report = Map.of(
                "/", new Page(List.of("/books", "/old")),
                "/books", new Page(List.of("/", "/books/99", "/old")),
                "/about", new Page(List.of("/", "/books")),
                "/old", new Failure("code 404"),
                "/books/99", new Failure("timeout"));
        brokenLinks(report).forEach((page, sources) ->
                System.out.println(page + " ← " + sources));
    }
}
```
```output
/books/99 ← [/books]
/old ← [/, /books]
```
:::

> [!TIP]
> Want to take the project further? Add a retry for timeouts and 5xx codes, a pause between requests through a `ScheduledExecutorService`, or an overall limit on pages. Each of these changes will touch one place, and the rest will not notice.

## Summary

- First a sequential version that gives the right answer, then a parallel one, which now has something to be compared with.
- The crawl knows nothing about the network: `Fetcher` made it possible to check the logic on an ordinary `Map`.
- Parallel work that spawns new work needs a clear answer to the question "when is the end?": a counter of unfinished tasks, or levels.
- One page's error is data in the report, not a crash of the program.
- Two time limits, a concurrency limit and guaranteed clean-up make the program fit for use outside the laboratory too.

We have learned to make dozens of threads work as a single whole. Next we go down a floor and look at what actually executes all this code: how the JVM loads classes, lays objects out in memory and cleans up after us.
