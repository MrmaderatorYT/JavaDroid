# Проєкт: HTTP-сервер з маршрутизацією

У розділі про мережу ми вже відповідали на HTTP-запити власноруч. Той сервер мав три вади, з якими в люди не випускають: маршрути лежали в одному `switch`, будь-який кривий запит валив його винятком, а зупинити його можна було тільки разом із програмою.

Цього разу збудуємо маленький вебфреймворк. Наприкінці застосунок описуватиметься ось так, і це весь його код:

```java
var router = new Router()
        .on("GET", "/notes", r -> json(200, notes.values()))
        .on("GET", "/notes/{id}", r -> json(200, find(r)))
        .on("POST", "/notes", r -> json(201, add(r.body())));
var server = new Server(router);
```

Так само описують маршрути Javalin, Express, функціональний варіант Spring та десятки інших. Коли ви напишете це самі, жоден із них не здаватиметься чарівним.

Розділимо роботу на частини, кожну з яких можна перевірити окремо, без мережі:

```text
 байти ──▶ парсер ──▶ Request ──▶ Router ──▶ обробник
                                                │
 байти ◀── запис  ◀── Response ◀────────────────┘
```

## Крок 1. Парсер, який нікому не вірить

Парсер стоїть обличчям до всього інтернету, тож його завдання — не так прочитати добрий запит, як гідно пережити поганий. Кожну помилку клієнта перетворимо на виняток із кодом статусу:

```java
static class HttpError extends RuntimeException {
    final int status;
    HttpError(int status, String message) {
        super(message);
        this.status = status;
    }
}
```

Тепер межі. Рядок без кінця, мільйон заголовків, тіло на два гігабайти — усе це дешеві способи забрати в сервера пам'ять. Обмежимо кожну величину *до* того, як під неї щось виділяти. Парсер приймає `InputStream`, а не сокет, і завдяки цьому перевіряється на масивах байтів:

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
            if (b == -1) throw new EOFException("запит обірвано");
            if (out.size() == MAX_LINE) {
                throw new HttpError(431, "задовгий рядок");
            }
            if (b != '\r') out.write(b);
        }
        return out.toString(UTF_8);
    }

    static Request parse(InputStream in) throws IOException {
        String[] start = line(in).split(" ");
        if (start.length != 3 || !start[1].startsWith("/")
                || !start[2].startsWith("HTTP/1.")) {
            throw new HttpError(400, "це не HTTP");
        }
        var headers = new TreeMap<String, String>(
                String.CASE_INSENSITIVE_ORDER);
        String h;
        int count = 0;
        while (!(h = line(in)).isEmpty()) {
            if (++count > MAX_HEADERS) {
                throw new HttpError(431, "забагато заголовків");
            }
            int colon = h.indexOf(':');
            if (colon < 1) throw new HttpError(400, "кривий заголовок");
            headers.put(h.substring(0, colon),
                    h.substring(colon + 1).trim());
        }
        int length = bodyLength(headers);
        byte[] body = in.readNBytes(length);
        if (body.length < length) throw new EOFException("пів тіла");
        return new Request(start[0], start[1], headers,
                new String(body, UTF_8));
    }

    static int bodyLength(Map<String, String> headers) {
        if (headers.containsKey("Transfer-Encoding")) {
            throw new HttpError(501, "chunked не вмію");
        }
        String text = headers.getOrDefault("Content-Length", "0");
        if (!text.matches("\\d{1,18}")) {
            throw new HttpError(400, "крива довжина тіла");
        }
        long length = Long.parseLong(text);
        if (length > MAX_BODY) throw new HttpError(413, "завелике тіло");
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
            System.out.println("клієнт зник");
        }
    }

    public static void main(String[] args) throws IOException {
        probe("GET / HTTP/1.1\r\nHost: x\r\n\r\n");
        probe("POST /a HTTP/1.1\r\ncontent-length: 8\r\n\r\nКава");
        probe("ПРИВІТ\r\n\r\n");
        probe("GET / HTTP/1.1\r\nбез двокрапки\r\n\r\n");
        probe("GET / HTTP/1.1\r\nContent-Length: -5\r\n\r\n");
        probe("GET / HTTP/1.1\r\nContent-Length: 2000000000\r\n\r\n");
        probe("GET /" + "a".repeat(5_000) + " HTTP/1.1\r\n\r\n");
        probe("GET / HT");
        probe("POST /a HTTP/1.1\r\nContent-Length: 9\r\n\r\nпів");
    }
}
```
```output
GET / []
POST /a [Кава]
400 це не HTTP
400 кривий заголовок
400 крива довжина тіла
413 завелике тіло
431 задовгий рядок
клієнт зник
клієнт зник
```

Дев'ять випадків, і лише два з них добрі. Приблизно така пропорція й має бути в тестах коду, що дивиться назовні.

Дві перевірки легко забути. Рядки заголовків рахує окремий лічильник, бо розмір карти не росте, коли клієнт без кінця шле *той самий* заголовок. А `readNBytes` на обірваному з'єднанні не кидає винятку, лише повертає менше, ніж просили. Без порівняння довжин ми зберегли б половину нотатки й відповіли, що все гаразд.

Зверніть увагу на `Transfer-Encoding`. Ми не вміємо chunked, і чесна відмова 501 набагато безпечніша за мовчання. Проігнорувавши заголовок, сервер вирішив би, що тіла немає, а за keep-alive ще й прийняв би це тіло за початок наступного запиту.

## Крок 2. Router: шлях стає методом

Маршрут — це метод, шаблон шляху й код, який треба виконати. Код передамо лямбдою, для неї потрібен функціональний інтерфейс:

```java
interface Handler {
    Response handle(Request request) throws Exception;
}
```

`throws Exception` звільняє авторів обробників від зайвих `try`: усе, що вилетить, перехопить сервер в одному місці.

Шаблон `/notes/{id}` ріжемо за рискою й порівнюємо з шляхом шматок за шматком. Звичайний шматок має збігтися, а шматок у фігурних дужках приймає будь-що й запам'ятовує його під іменем. Маршрути й обробники поки що спростимо до рядків:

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
            return pathKnown ? "405 не той метод" : "404 немає";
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
                .on("GET", "/notes", v -> "усі нотатки")
                .on("GET", "/notes/{id}", v -> "нотатка " + v.get("id"))
                .on("GET", "/users/{user}/notes/{id}", v ->
                        v.get("user") + ", нотатка " + v.get("id"));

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
GET /notes -> усі нотатки
GET /notes/17 -> нотатка 17
GET /users/olia/notes/3 -> olia, нотатка 3
DELETE /notes/17 -> 405 не той метод
GET /nothing -> 404 немає
GET /notes/17/x -> 404 немає
```

Різниця між 404 і 405 дрібна, але цінна для того, хто пише клієнта. «Такої адреси немає» і «адреса є, але видаляти тут не можна» ведуть до різних виправлень. (Стандарт вимагає додавати до 405 заголовок `Allow` з переліком дозволених методів, ми для стислості його пропустимо.)

Метод `on` повертає `this`, тому виклики можна нанизувати. І ще: маршрути додають лише до запуску сервера, а потім тільки читають. Тож звичайного `ArrayList` досить, якщо потоки стартують *після* того, як список заповнено. Старт потоку, як ви пам'ятаєте, створює happens-before.

:::quiz
Маршрути додано в такому порядку: `GET /notes/{id}`, потім `GET /notes/latest`. Що відповість наш `Router` на `GET /notes/latest`?
- [ ] Виконає другий, бо точний збіг сильніший
- [x] Виконає перший із `id = "latest"`
- [ ] Поверне 405, бо маршрути конфліктують
- [ ] Виконає обидва по черзі
! Ми йдемо списком і зупиняємося на першому, що підійшов, а `{id}` приймає будь-який текст. Старшинства ми не запроваджували. Дорослі фреймворки або сортують маршрути від точних до загальних, або прямо кажуть у документації, що порядок важливий.
:::

## Крок 3. Відповідь у JSON

Клієнти чекають JSON. У роботі ви візьмете Gson або Jackson, а нам вистачить двадцяти рядків: рядок, число, список, карта — і рекурсія.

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
        note.put("text", "Він сказав: \"ні\"\nі пішов");
        note.put("tags", List.of("дім", "робота"));
        note.put("done", false);
        note.put("due", null);
        System.out.println(json(note));
    }
}
```
```output
{"id":1,"text":"Він сказав: \"ні\"\nі пішов","tags":["дім","робота"],"done":false,"due":null}
```

Екранування — не дрібниця. Без нього лапка в тексті нотатки обірве рядок, а зловмисна нотатка зможе дописати у відповідь власні поля. Це ще один родич ін'єкцій із попередніх уроків. (Для `NaN` та нескінченності в JSON слова немає, тож справжня бібліотека тут відмовляється. Наші числа цілі.)

## Крок 4. Сервер: приймати, відповідати, зупинятися

Залишилося з'єднати все із сокетом. Головний цикл приймає з'єднання й віддає кожне власному віртуальному потоку. Обробник чекає на мережу, а віртуальні потоки саме для чекання і створені.

Уся робота з помилками зібрана в одному місці:

- `HttpError` — клієнт помилився, повертаємо його статус і пояснення;
- будь-який інший `Exception` — винні ми, повертаємо 500 *без подробиць*, а подробиці пишемо в журнал;
- `IOException` під час розмови — клієнт зник, відповідати нікому.

> [!WARNING]
> Текст внутрішнього винятку назовні не віддають. `duplicate key in table users_v2` чи шлях до файла допоможуть не користувачеві, а тому, хто шукає, як вас зламати. Клієнтові досить знати, що помилка на вашому боці.

Окремо подумаймо про зупинку. Просто вбити процес означає обірвати відповіді на півслові. **Коректна зупинка** (graceful shutdown) іде трьома кроками: перестати приймати нових, дочекатися, доки договорять ті, хто вже всередині, але чекати не вічно. Перший крок робить `ServerSocket.close()`: метод `accept`, що спить в іншому потоці, прокинеться з `SocketException`.

Щоб зупинка була простою, наш сервер закриває з'єднання після кожної відповіді й чесно каже про це заголовком `Connection: close`. З keep-alive довелося б окремо стежити за клієнтами, які тримають лінію й мовчать.

Ось програма цілком. Наприкінці вона сама себе перевіряє справжнім `HttpClient`, а для навмисно зіпсованого запиту бере голий сокет, бо `HttpClient` таких надсилати не вміє.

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
    // ---------- повідомлення ----------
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

    // ---------- розбір ----------
    static class Parser {
        static final int MAX_LINE = 4_000, MAX_HEADERS = 50;
        static final int MAX_BODY = 10_000;

        static String line(InputStream in) throws IOException {
            var out = new ByteArrayOutputStream();
            int b;
            while ((b = in.read()) != '\n') {
                if (b == -1) throw new EOFException();
                if (out.size() == MAX_LINE) {
                    throw new HttpError(431, "задовгий рядок");
                }
                if (b != '\r') out.write(b);
            }
            return out.toString(UTF_8);
        }

        static Request parse(InputStream in) throws IOException {
            String[] start = line(in).split(" ");
            if (start.length != 3 || !start[1].startsWith("/")
                    || !start[2].startsWith("HTTP/1.")) {
                throw new HttpError(400, "це не HTTP");
            }
            var headers = new TreeMap<String, String>(
                    String.CASE_INSENSITIVE_ORDER);
            String h;
            int count = 0;
            while (!(h = line(in)).isEmpty()) {
                if (++count > MAX_HEADERS) {
                    throw new HttpError(431, "забагато заголовків");
                }
                int colon = h.indexOf(':');
                if (colon < 1) {
                    throw new HttpError(400, "кривий заголовок");
                }
                headers.put(h.substring(0, colon),
                        h.substring(colon + 1).trim());
            }
            if (headers.containsKey("Transfer-Encoding")) {
                throw new HttpError(501, "chunked не вмію");
            }
            String size = headers.getOrDefault("Content-Length", "0");
            if (!size.matches("\\d{1,18}")) {
                throw new HttpError(400, "крива довжина");
            }
            if (Long.parseLong(size) > MAX_BODY) {
                throw new HttpError(413, "завелике тіло");
            }
            int length = Integer.parseInt(size);
            byte[] body = in.readNBytes(length);
            if (body.length < length) throw new EOFException();
            String path = start[1].split("\\?", 2)[0];
            return new Request(start[0], path,
                    new String(body, UTF_8), Map.of());
        }
    }

    // ---------- маршрути ----------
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
            throw pathKnown ? new HttpError(405, "не той метод")
                    : new HttpError(404, "немає " + r.path());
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

    // ---------- сервер ----------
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
                client.close();     // прийшов у мить зупинки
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
                // клієнт зник: відповідати вже нікому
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
                System.out.println("  [журнал] " + e);
                return json(500, Map.of("error", "помилка сервера"));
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
            socket.close();                     // 1. нових не беремо
            workers.shutdown();
            try {                               // 2. чекаємо своїх
                if (!workers.awaitTermination(5, TimeUnit.SECONDS)) {
                    workers.shutdownNow();      // 3. але не вічно
                }
                acceptor.join(1_000);
            } catch (InterruptedException e) {
                workers.shutdownNow();
                Thread.currentThread().interrupt();
            }
        }
    }

    // ---------- застосунок ----------
    static class Notes {
        private final Map<Integer, String> all =
                new ConcurrentSkipListMap<>();
        private final AtomicInteger nextId = new AtomicInteger(1);

        Map<String, Object> add(String text) {
            if (text.isBlank()) throw new HttpError(400, "порожньо");
            int id = nextId.getAndIncrement();
            all.put(id, text);
            return note(id, text);
        }
        Map<String, Object> find(String idText) {
            int id;
            try {
                id = Integer.parseInt(idText);
            } catch (NumberFormatException e) {
                throw new HttpError(400, "id має бути числом");
            }
            String text = all.get(id);
            if (text == null) throw new HttpError(404, "немає " + id);
            return note(id, text);
        }
        private static Map<String, Object> note(int id, String text) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", id);
            m.put("text", text);
            return m;
        }
    }

    // ---------- перевірка ----------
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
                    return json(200, "встиг");
                })
                .on("GET", "/boom", r -> {
                    throw new IllegalStateException("секретна таблиця");
                });

        HttpClient client = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1).build();
        Server server = new Server(router);
        URI base = URI.create("http://127.0.0.1:" + server.port());

        show(client, base, "POST", "/notes", "купити \"каву\"");
        show(client, base, "POST", "/notes", " ");
        show(client, base, "GET", "/notes/1", "");
        show(client, base, "GET", "/notes/99", "");
        show(client, base, "GET", "/notes/abc", "");
        show(client, base, "DELETE", "/notes", "");
        show(client, base, "GET", "/nowhere", "");
        show(client, base, "GET", "/boom", "");

        try (Socket raw = new Socket("127.0.0.1", server.port())) {
            raw.getOutputStream().write("абракадабра\r\n".getBytes(UTF_8));
            String reply = new String(
                    raw.getInputStream().readAllBytes(), UTF_8);
            System.out.println("сирий запит -> " + reply.split(" ")[1]);
        }

        List<CompletableFuture<Integer>> many = new ArrayList<>();
        for (int i = 0; i < 40; i++) {
            many.add(client.sendAsync(
                    request(base, "POST", "/notes", "нотатка " + i),
                    HttpResponse.BodyHandlers.ofString())
                    .thenApply(HttpResponse::statusCode));
        }
        long created = many.stream().map(CompletableFuture::join)
                .filter(s -> s == 201).count();
        System.out.println("паралельно створено: " + created
                + ", усього: " + notes.all.size());

        var slow = client.sendAsync(request(base, "GET", "/slow", ""),
                HttpResponse.BodyHandlers.ofString());
        entered.await(5, TimeUnit.SECONDS); // запит уже всередині
        server.close();
        System.out.println("після зупинки: " + slow.join().body());
        try {
            show(client, base, "GET", "/notes", "");
        } catch (IOException e) {
            System.out.println("сервер більше не приймає");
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
POST /notes -> 201 {"id":1,"text":"купити \"каву\""}
POST /notes -> 400 {"error":"порожньо"}
GET /notes/1 -> 200 {"id":1,"text":"купити \"каву\""}
GET /notes/99 -> 404 {"error":"немає 99"}
GET /notes/abc -> 400 {"error":"id має бути числом"}
DELETE /notes -> 405 {"error":"не той метод"}
GET /nowhere -> 404 {"error":"немає /nowhere"}
  [журнал] java.lang.IllegalStateException: секретна таблиця
GET /boom -> 500 {"error":"помилка сервера"}
сирий запит -> 400
паралельно створено: 40, усього: 41
після зупинки: "встиг"
сервер більше не приймає
```

Після числа статусу замість слів на кшталт `OK` ми пишемо риску: пояснення призначене людям, програми дивляться лише на число.

Погляньте на два останні рядки. Повільний запит уже був усередині, коли ми викликали `close()`, і все одно дістав відповідь. Новому клієнтові відмовили одразу. Саме так сервери оновлюють посеред дня, і ніхто цього не помічає.

:::quiz
Чому `acceptor` — платформний потік, а розмови ведуть віртуальні?
- [ ] `ServerSocket.accept` не працює у віртуальному потоці
- [ ] Платформний потік приймає з'єднання швидше
- [x] Він один, живе довго й не дає JVM завершитися; а розмов багато, і вони здебільшого чекають
- [ ] Віртуальні потоки не можуть створювати інших потоків
! Технічно `accept` чудово працює і у віртуальному потоці. Але віртуальні потоки завжди daemon: якби `main` скінчився, сервер зник би разом із ними. Один звичайний потік нічого не коштує й тримає програму живою. А для тисяч розмов важить саме дешевизна чекання.
:::

## Чого ще бракує

Сервер працює, проте перед справжнім інтернетом варто додати ще дещо. Це не вади коду, а наступні кроки.

- **Обмеження одночасних розмов.** Віртуальних потоків може бути мільйон, а пам'яті на мільйон запитів немає. `Semaphore` перед `submit`, і зайвим відповідаємо 503.
- **Повільні клієнти.** `setSoTimeout` обмежує *кожне* читання. Хто надсилає по байту на дві секунди, той триматиме потік годинами. Потрібен ще й загальний строк на запит.
- **Декодування шляху.** `/notes/%D0%BA` ми не розкодовуємо. Робити це треба *після* поділу за `/`, інакше `%2F` перетвориться на зайвий розділювач.
- **Шифрування.** Зазвичай TLS бере на себе проксі попереду, наприклад nginx, а він говорить із вами звичайним HTTP.

> [!DEEP]
> Якщо закрити сокет, поки в ньому лежать непрочитані байти, TCP надішле не ввічливе «кінець», а різке RST, і клієнт може втратити навіть ту відповідь, яку ви встигли написати. Наш сервер ризикує цим, коли відповідає 413 на половині завантаження. Справжні сервери спершу закривають свій бік для запису (`shutdownOutput`), потім недовго дочитують і викидають залишок і лише тоді кладуть слухавку.

:::exercise Охоронець на вході
Обробник — це функція, а функцію можна загорнути в іншу функцію. Так додають перевірку прав, журнал чи замір часу, не торкаючись самих обробників. Таку обгортку звуть middleware або фільтром.

Напишіть два методи:

- `requireToken(String token, Handler next)` повертає обробник, який пропускає запит далі, якщо `request.token()` дорівнює `token`, а інакше відповідає `401 потрібен токен`, не викликаючи `next`;
- `logged(Handler next)` повертає обробник, який викликає `next`, друкує `шлях -> статус` і повертає ту саму відповідь.

У `main` вони вже з'єднані. Подумайте, чому відмову видно в журналі.

@hint `Handler` — функціональний інтерфейс, тож повернути можна лямбду: `return request -> { … };`
@hint `request.token()` буває `null`, тому порівнюйте як `token.equals(request.token())`.
@hint У `logged` відповідь збережіть у змінну: її треба і надрукувати, і повернути.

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
        Handler secret = r -> new Response(200, "рецепт борщу");
        Handler app = logged(requireToken("слон", secret));

        System.out.println(app.handle(
                new Request("/plan", "слон")).body());
        System.out.println(app.handle(
                new Request("/plan", null)).body());
        System.out.println(app.handle(
                new Request("/plan2", "миша")).body());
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
                : new Response(401, "потрібен токен");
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
        Handler secret = r -> new Response(200, "рецепт борщу");
        Handler app = logged(requireToken("слон", secret));

        System.out.println(app.handle(
                new Request("/plan", "слон")).body());
        System.out.println(app.handle(
                new Request("/plan", null)).body());
        System.out.println(app.handle(
                new Request("/plan2", "миша")).body());
    }
}
```
```output
/plan -> 200
рецепт борщу
/plan -> 401
потрібен токен
/plan2 -> 401
потрібен токен
```
:::

## Підсумок

- Парсер, маршрутизатор і обробники — окремі частини, які перевіряються без мережі. Мережевий код лишився тонким.
- Кожну величину, яку диктує клієнт, обмежено до виділення пам'яті, а кожен поганий запит має свій статус.
- Помилки обробляє одне місце: 4xx із поясненням, 5xx без подробиць, але із записом у журнал.
- Обробник — це лямбда, тож права, журнал і заміри додаються обгортками.
- Коректна зупинка: не приймати нових, дочекатися своїх, поставити межу.

Нотатки нашого сервера зникають, щойно він зупиниться. Останній проєкт це виправить: напишемо сховище, яке пам'ятає все, навіть якщо живлення вимкнули посеред запису.
