# Проєкт: паралельний збирач сторінок

Пошукова система починається з програми, яка відкриває сторінку, знаходить на ній посилання, відкриває їх, знаходить нові — і так далі. Таку програму називають **збирачем** (crawler). Меншого масштабу збирачі перевіряють, чи немає на сайті битих посилань, або роблять його копію.

Для нас це чудовий іспит за весь розділ. Робота майже повністю складається з очікування мережі, завдання породжують нові завдання, сторінки посилаються одна на одну по колу, деякі не відповідають, а деякі відповідають помилкою. І сервер не можна закидати запитами.

Чужі сайти чіпати не будемо: підіймемо власний просто в програмі. План такий:

1. сайт і завантаження однієї сторінки;
2. послідовний обхід, щоб мати правильну відповідь;
3. паралельний обхід і питання «коли ми закінчили?»;
4. помилки, ліміт, загальний дедлайн і скасування;
5. усе разом, через справжній HTTP.

## Крок 1. Сайт і одна сторінка

Граф сторінок опишемо звичайною `Map`: адреса і список посилань. Сервер перетворить її на HTML, а клієнт витягне посилання назад регулярним виразом.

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
            page.append("<a href=\"").append(link).append("\">тут</a>");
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

Сервер слухає лише петлю (loopback), тобто ззовні його не видно, а порт 0 просить систему дати будь-який вільний. Усе це знайоме з розділу про мережу.

> [!NOTE]
> Розбирати довільний HTML регулярним виразом — погана ідея: справжні сторінки мають посилання в коментарях, лапки різних видів, розірвані теги. Для нашого власного сайту вистачить, а в житті беруть готовий парсер, наприклад бібліотеку jsoup.

## Крок 2. Спочатку правильно, потім швидко

Відокремимо *обхід* від *мережі*. Обходу байдуже, звідки взялася сторінка, йому потрібна лише функція «адреса → посилання». Назвімо її `Fetcher`. Завдяки цьому логіку можна перевіряти без сервера, на простій `Map`, і програма буде вдвічі коротша.

Послідовний обхід — це черга й множина відвіданих. Без множини ми б вічно ходили колом `/` → `/about` → `/`.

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
        System.out.println("завантажень: " + fetched[0]);
    }
}
```
```output
[/, /about, /books, /books/java, /books/sql]
завантажень: 5
```

Рядок `if (seen.add(link))` робить дві справи одним викликом: `add` повертає `true`, лише якщо елемента ще не було. Запам'ятайте його, бо за мить він стане вирішальним.

Цей обхід правильний і повільний: якщо сторінка відповідає 100 мс, тисяча сторінок забере майже дві хвилини, і весь цей час програма чекатиме.

## Крок 3. Паралельно, і коли зупинитися

Кожна сторінка отримує власний віртуальний потік. Знайшли нове посилання — запустили ще один. Множина відвіданих тепер спільна, тож беремо `ConcurrentHashMap.newKeySet()`. А от умова зупинки ламається.

«Черга порожня» більше не означає «все зроблено». Можливо, черги немає, бо останній потік саме *читає* сторінку, на якій сто нових посилань.

```text
потік 1: / ────┐ знайшов /books, /about
потік 2:       ├─ /books ──────────┐ знайшов /books/java
потік 3:       ├─ /about ─┐        │
                          ↑        ├─ /books/java ──┐
              «нічого немає»?      ще триває!       кінець
```

Треба рахувати незавершені завдання: плюс один *перед* запуском, мінус один після завершення. Нуль — кінець. Це вміє `Phaser`, у якому учасники приходять і йдуть на ходу:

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
    static final Phaser pending = new Phaser(1);        // 1 — це main
    static final AtomicInteger fetched = new AtomicInteger();

    static void visit(String path) {
        if (!seen.add(path)) return;            // хтось уже взяв
        pending.register();                     // плюс один, до запуску
        Thread.startVirtualThread(() -> {
            try {
                Thread.sleep(20);               // «мережа»
                fetched.incrementAndGet();
                for (String link : SITE.get(path)) visit(link);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                pending.arriveAndDeregister();  // мінус один, за будь-яких умов
            }
        });
    }

    public static void main(String[] args) {
        visit("/");
        pending.arriveAndAwaitAdvance();        // чекаємо, доки всі вийдуть
        System.out.println(new TreeSet<>(seen));
        System.out.println("завантажень: " + fetched);
    }
}
```
```output
[/, /about, /books, /books/java, /books/sql]
завантажень: 5
```

Відповідь та сама, що й у послідовного. На `/books/sql` натрапили два потоки, але `seen.add` атомарний, тож `true` дістався лише одному, і так було б, навіть якби вони прийшли тієї самої миті. Якби ми написали `if (!seen.contains(path)) { seen.add(path); … }`, два потоки, що прийшли разом, могли б обидва пройти перевірку й завантажити сторінку двічі. На нашому крихітному сайті з рівними затримками ви цього майже не впіймаєте, а на справжньому впіймаєте.

Порядок у `finally` теж неспроста. Дітей ми реєструємо *до* того, як самі виходимо. Тому лічильник не може торкнутися нуля, доки є хоч одна незавершена гілка.

:::quiz
У `visit` рядок `pending.register()` перенесли всередину нового потоку, першим рядком. Що може статися?
- [ ] Нічого, потік однаково зареєструється до роботи
- [ ] Кожна сторінка завантажиться двічі
- [x] Батько може вийти раніше, ніж дитина встигне зареєструватися, і `main` вирішить, що все скінчено
- [ ] `Phaser` кине виняток через зайвого учасника
! Між запуском потоку та його першим рядком минає час. Якщо батько за цю мить викличе `arriveAndDeregister()`, лічильник упаде до нуля, хоча робота триває. Тому «плюс один» завжди робить той, хто запускає.
:::

### Чому далі підемо рівнями

У «жадібного» варіанта є тонка вада, яка проявиться, щойно ми захочемо обмежити глибину. Нехай до `/x` ведуть два шляхи: довжиною 2 і довжиною 5. Який потік дійде першим, вирішує мережа. Якщо довший, сторінку буде позначено глибиною 5, її посилання опиняться за межею, і ми їх *не відвідаємо*. Наступного разу все буде навпаки. Програма даватиме різні звіти для того самого сайту.

Тому підемо **рівнями**: паралельно завантажуємо всі сторінки глибини 0, чекаємо, збираємо нові посилання, далі глибина 1. Кожну сторінку знаходимо найкоротшим шляхом, і звіт завжди однаковий. Ціна — найповільніша сторінка рівня затримує решту, тож таймаут стає обов'язковим.

І приємна несподіванка: множину `seen` тепер змінює лише координатор, між рівнями. Конкурентна колекція вже не потрібна.

## Крок 4. Помилки, ліміт, дедлайн

Сторінка може не відкритися, і це не привід губити решту. Отже, завдання повертає не список, а **результат**, успішний або ні. Опишемо його `sealed`-інтерфейсом, щоб `switch` змусив нас розглянути обидва випадки.

Додамо ще три межі:

- `Semaphore` — не більше кількох одночасних запитів, щоб не добивати сервер;
- `maxDepth` — як глибоко йти;
- `budget` — скільки часу дано на *все*. Час вийшов — незавершене скасовуємо, а що встигли, показуємо.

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
                    io.shutdownNow();               // скасували весь обхід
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
                return new Failure("не встигли, скасовано");
            } catch (ExecutionException e) {
                return new Failure("збій: " + e.getCause());
            }
        }

        private Outcome fetchOne(String path) throws InterruptedException {
            slots.acquire();
            try {
                return new Page(fetcher.fetch(path));
            } catch (InterruptedException e) {
                throw e;                        // нас скасували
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
        if (links == null) throw new IllegalStateException("немає сторінки");
        return links;
    }

    public static void main(String[] args) throws InterruptedException {
        Crawler patient = new Crawler(path -> fake(path), 4, 1,
                Duration.ofMillis(600));
        patient.crawl("/").forEach((path, outcome) ->
                System.out.println(path + "  " + switch (outcome) {
                    case Page p -> "посилань " + p.links().size();
                    case Failure f -> f.reason();
                }));
    }
}
```
```output
/  посилань 3
/broken  немає сторінки
/fast  посилань 2
/slow  не встигли, скасовано
```

Програма закінчилася менш ніж за секунду, хоча `/slow` хотіла п'ять. Простежмо, як це вийшло.

Дедлайн один на весь обхід, а не на сторінку. Кожен `get` отримує *залишок*, і коли він вичерпаний, `get(0, …)` поверне готовий результат або одразу кине `TimeoutException`. Далі `cancel(true)` перериває потік, `sleep` кидає `InterruptedException`, `finally` повертає дозвіл семафора. І лише коли всі потоки вийшли, `close()` відпускає нас із `fetchAll`. Жодної сироти: це та сама структурована конкурентність, зібрана вручну.

Скасувати можна й увесь обхід, перервавши потік, що викликав `crawl`. Очікування в `get` кине `InterruptedException`, `shutdownNow()` перерве всі завантаження рівня, і виняток вийде назовні, коли вони закінчаться.

Сторінки `/deep` у звіті немає, бо `maxDepth` дорівнює 1. А `/never` немає, бо ми не дочекалися `/slow`.

> [!WARNING]
> Зверніть увагу на окремий `catch (InterruptedException e) { throw e; }` перед загальним `catch (Exception e)`. Без нього скасування перетворилося б на звичайний `Failure`, потік продовжив би роботу, а переривання зникло. Широкий `catch` — найпоширеніше місце, де губиться скасування.

:::quiz
Навіщо в `fetchAll` давати кожному `get` *залишок* часу, а не однакові 600 мс?
- [ ] Бо `Future.get` не приймає однакових значень двічі
- [ ] Щоб повільні сторінки отримали більше часу
- [x] Інакше очікування складалися б: десять завислих сторінок поспіль дали б шість секунд
- [ ] Щоб не перевантажувати семафор
! `get` викликаються по черзі. Кожен зі своїми 600 мс міг би вичерпати їх повністю, і загальна межа зросла б у стільки разів, скільки завислих сторінок. Спільний дедлайн робить межу справді загальною.
:::

## Крок 5. Усе разом, через HTTP

Лишилося замінити вигадану `fake` на справжню мережу. Логіка обходу в `Crawler` не зміниться взагалі, і це нагорода за `Fetcher` із другого кроку. Мережевий варіант додає два власні правила: код відповіді, відмінний від 200, — помилка, а на *одну* сторінку дано не більше ніж півтори секунди.

Чи справді потрібні обидві межі? Так. Таймаут запиту відтинає одну зависшу сторінку, дедлайн обмежує весь обхід, навіть якщо тисяча сторінок відповідає по секунді.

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
    // ── Обхід: той самий, що в кроці 4 ─────────────────────────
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
                    io.shutdownNow();               // скасували весь обхід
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
                return new Failure("не встигли, скасовано");
            } catch (ExecutionException e) {
                return new Failure("збій: " + e.getCause());
            }
        }

        private Outcome fetchOne(String path) throws InterruptedException {
            slots.acquire();
            try {
                return new Page(fetcher.fetch(path));
            } catch (InterruptedException e) {
                throw e;
            } catch (HttpTimeoutException e) {
                return new Failure("таймаут");
            } catch (Exception e) {
                return new Failure(e.getMessage());
            } finally {
                slots.release();
            }
        }
    }

    // ── Мережа ─────────────────────────────────────────────────
    static final Pattern HREF = Pattern.compile("href=\"(/[^\"#]*)");

    static Fetcher overHttp(HttpClient client, URI root) {
        return path -> {
            HttpRequest request = HttpRequest.newBuilder(root.resolve(path))
                    .timeout(Duration.ofMillis(1_500)).build();
            HttpResponse<String> answer = client.send(request,
                    HttpResponse.BodyHandlers.ofString());
            if (answer.statusCode() != 200) {
                throw new IOException("код " + answer.statusCode());
            }
            return HREF.matcher(answer.body()).results()
                    .map(m -> m.group(1)).distinct().toList();
        };
    }

    // ── Сайт для дослідів ──────────────────────────────────────
    static final Map<String, List<String>> SITE = Map.of(
            "/", List.of("/books", "/about", "https://example.org/"),
            "/about", List.of("/", "/team#ceo"),
            "/books", List.of("/", "/books/1", "/books/2", "/books/99"),
            "/books/1", List.of("/books", "/books/2"),
            "/books/2", List.of("/books", "/report"),
            "/report", List.of("/"),                // зависає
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
                    html.append("<a href=\"").append(link).append("\">тут</a>");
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
                    case Page p -> "ок, посилань " + p.links().size();
                    case Failure f -> {
                        failures++;
                        yield "ПОМИЛКА: " + f.reason();
                    }
                };
                System.out.println(entry.getKey() + "  " + line);
            }
            System.out.println("сторінок " + report.size()
                    + ", з помилками " + failures);
            System.out.println("не більше 3 водночас: " + (peak.get() <= 3));
        } finally {
            server.stop(0);
            workers.shutdownNow();
        }
    }
}
```
```output
/  ок, посилань 2
/about  ок, посилань 2
/books  ок, посилань 4
/books/1  ок, посилань 2
/books/2  ок, посилань 2
/books/99  ПОМИЛКА: код 404
/crash  ПОМИЛКА: код 500
/report  ПОМИЛКА: таймаут
/team  ок, посилань 1
сторінок 9, з помилками 3
не більше 3 водночас: true
```

Запустіть кілька разів. Порядок запитів щоразу інший, а звіт однаковий до літери, бо в `TreeMap` він потрапляє відсортованим, а рівні не залежать від швидкості мережі. Детермінований результат за недетермінованого виконання — ознака добре спроєктованої паралельної програми. Таку можна тестувати.

Дрібниці, які легко проґавити:

- вираз `/[^"#]*` бере лише внутрішні посилання й відкидає хвіст `#ceo`, інакше `/team` і `/team#ceo` стали б двома сторінками;
- `https://example.org/` навмисно пропущено: збирач без межі «лише цей сайт» пішов би гуляти інтернетом;
- `finally` зупиняє сервер, навіть якщо обхід упав. Потоки сервера, що досі сплять над `/report`, перериває `shutdownNow()`.

> [!TIP]
> Збираєтеся обходити чужий сайт? Прочитайте його `robots.txt`, назвіться чесно в заголовку `User-Agent`, тримайте один-два одночасні запити, робіть паузи й зупиняйтеся, якщо сервер відповідає 429 або 503. Технічно відправити тисячу запитів за секунду легко, а для маленького сайту це вже напад.

## Що з чого зроблено

| Потреба | Інструмент |
|---|---|
| Чекати на мережу дешево | віртуальні потоки |
| Не завантажити двічі | атомарний `add` множини |
| Дізнатися, що все скінчено | `Phaser` або обхід рівнями |
| Не перевантажити сервер | `Semaphore` |
| Пережити збої | `Outcome` замість винятку |
| Не чекати вічно | таймаут запиту й спільний дедлайн |
| Не лишити сиріт | `cancel(true)` і `close()` |

:::quiz
Чому множині `seen` у класі `Crawler` вистачає звичайного `HashSet`?
- [ ] Бо `HashSet.add` атомарний
- [x] Її читає й змінює тільки потік, що викликав `crawl`; завдання повертають дані через `Future`
- [ ] Бо сторінок мало
- [ ] Бо семафор пускає потоки по черзі
! Потоки, які завантажують, не торкаються `seen` узагалі. Вони віддають результат, а розкладає його координатор. Ізоляція надійніша за будь-яку синхронізацію. Семафор тут на трьох, тож черговості він не дає, а `HashSet` для кількох потоків небезпечний.
:::

:::exercise Хто веде в нікуди
Звіт каже, *які* сторінки зламані, а власникові сайту треба знати, *де* стоять посилання на них. Допишіть `brokenLinks(report)`: для кожної невдалої сторінки зберіть множину успішних сторінок, що на неї посилаються. Обидва рівні впорядковані за абеткою.

Програма друкує рядки у форматі `/зламана ← [/звідки, /ще]`.

@hint Ідіть звітом: якщо значення — `Page page`, перегляньте `page.links()`.
@hint Чи зламане посилання, видно зі звіту: `report.get(link) instanceof Failure`.
@hint Далі знайоме `computeIfAbsent(link, x -> new TreeSet<>()).add(source)`.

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
                "/old", new Failure("код 404"),
                "/books/99", new Failure("таймаут"));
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
                "/old", new Failure("код 404"),
                "/books/99", new Failure("таймаут"));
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
> Хочете розвинути проєкт? Додайте повтор для таймаутів і кодів 5xx, паузу між запитами через `ScheduledExecutorService` або загальний ліміт сторінок. Кожна з цих змін торкнеться одного місця, а решта не помітить.

## Підсумок

- Спершу послідовна версія, яка дає правильну відповідь, потім паралельна, яку є з чим порівняти.
- Обхід нічого не знає про мережу: `Fetcher` дозволив перевіряти логіку на звичайній `Map`.
- Паралельна робота, що породжує нову, потребує чіткої відповіді на питання «коли кінець»: лічильник незавершених або рівні.
- Помилка однієї сторінки — це дані у звіті, а не аварія програми.
- Дві межі часу, межа одночасності й гарантоване прибирання роблять програму придатною не лише для лабораторії.

Ми навчилися змушувати десятки потоків працювати як одне ціле. Далі спустимося поверхом нижче й подивимося, що ж виконує весь цей код: як JVM завантажує класи, розкладає об'єкти в пам'яті та прибирає за нами.
