# HttpClient: запити, відповіді, асинхронність

У минулому уроці клієнт сам складав рядок `GET /hello HTTP/1.1`. Щоб зробити те саме для справжнього сайту, довелося б додати TLS, перенаправлення, chunked, стиснення, повторне використання з'єднань і таймаути. Усе це вже написано. З Java 11 у стандартній бібліотеці є `java.net.http.HttpClient`:

```java run jvm
import com.sun.net.httpserver.HttpServer;
import java.net.*;
import java.net.http.*;

public class Main {
    static HttpServer start() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress(
                InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/hello", x -> {
            byte[] body = "Вітаю!".getBytes("UTF-8");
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
Вітаю!
11
```

Сервер у прикладах навчальний і живе у вашому ж пристрої, тож нікуди назовні ми не звертаємося. Замініть адресу на справжню, і код клієнта не зміниться.

> [!NOTE]
> На Android пакета `java.net.http` немає. Там стандартом де-факто є бібліотека OkHttp, а в самій системі живе старий `HttpURLConnection`, до якого ми повернемося наприкінці уроку. Ідеї однакові скрізь: таймаути, повтори, статуси.

## Три дійові особи

- `HttpClient` — тримає пул відкритих з'єднань, налаштування й кукі. Він дорогий, потокобезпечний і має бути **один на застосунок**. Створювати його на кожен запит означає щоразу починати з рукостискання.
- `HttpRequest` — незмінний опис запиту. Його можна надсилати скільки завгодно разів.
- `HttpResponse<T>` — статус, заголовки й тіло типу `T`. Який саме тип, вирішує *обробник тіла*.

Обробник вибирають за розміром і призначенням відповіді: `ofString()` і `ofByteArray()` збирають усе в пам'ять, `ofFile(path)` пише просто на диск, `ofInputStream()` і `ofLines()` віддають потроху, `discarding()` викидає. Для файлу на сто мегабайтів перші два варіанти погана ідея.

Складніший запит будують тим самим будівельником:

```java
HttpRequest create = HttpRequest.newBuilder(URI.create(base + "/notes"))
        .header("Content-Type", "application/json")
        .header("Accept", "application/json")
        .timeout(Duration.ofSeconds(10))
        .POST(HttpRequest.BodyPublishers.ofString("{\"text\":\"мед\"}"))
        .build();
```

> [!WARNING]
> Статус 404 чи 500 **не є винятком**. `send` кидає `IOException`, лише коли відповіді не отримано зовсім: не з'єдналися, обірвалося, вийшов час. Якщо сервер відповів хоч щось, метод завершився успішно, і перевіряти `statusCode()` треба самому. Програма, що забула про це, розбирає сторінку помилки як дані.

:::quiz
`client.send(...)` повернув відповідь без винятку. Що це гарантує?
- [ ] Статус дорівнює 200
- [ ] Статус у межах 2xx, бо на решту клієнт кидає `HttpException`
- [x] Лише те, що сервер надіслав коректну HTTP-відповідь
- [ ] Операцію на сервері виконано
! Виняток означає «розмова не відбулася». «Відбулася, але мені відмовили» читають зі статусу. Класу `HttpException` у цьому API немає. А чи виконано операцію, каже знов-таки статус, та й то на совість сервера.
:::

## Таймаути

Їх, як і в сокетах, два, і типово **обох немає**:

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
            System.out.println("не з'єдналися");
        } catch (HttpTimeoutException e) {
            System.out.println("з'єдналися, але відповідь запізнилася");
        }
        server.stop(0);
    }
}
```
```output
204
з'єдналися, але відповідь запізнилася
```

Порядок блоків `catch` важить: `HttpConnectTimeoutException` є підкласом `HttpTimeoutException`, тож точніший стоїть першим. Різниця корисна й на практиці. Не з'єдналися, отже, сервер запиту не бачив і повторити безпечно. Відповідь запізнилася, отже, запит міг бути й виконаний. До цього ми зараз повернемося.

## Кілька запитів одночасно

Екран застосунку показує профіль, новини й погоду з трьох адрес, по 200 мс кожна. Підряд це 600 мс. Але протягом цього часу програма нічого не *робить*, вона чекає. Чекати можна й на трьох одразу. Метод `sendAsync` повертається негайно й дає `CompletableFuture`, обіцянку майбутнього результату. Про них буде окремий урок, а поки вистачить двох методів: `thenApply` каже, що зробити з результатом, коли він з'явиться, `join` чекає на нього.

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
            byte[] body = ("дані " + x.getRequestURI().getPath())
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
        System.out.println("за " + ms + " мс");
        server.stop(0);
    }
}
```
```output any
дані /profile
дані /news
дані /weather
за 262 мс
```

Час приблизно дорівнює найдовшому запиту, а не сумі. Зверніть увагу на два *окремі* цикли: у першому всі запити стартують, у другому ми чекаємо. Якби `join()` стояв одразу після `sendAsync`, наступний запит не почався б до кінця попереднього, і асинхронність звелася б до красивого запису звичайного `send`.

Не варто й перебирати міру. Тисяча одночасних запитів до одного сервера схожа на атаку, і він відповість `429 Too Many Requests` або просто заблокує вас.

> [!DEEP]
> Клієнт за замовчуванням пропонує HTTP/2 і відступає до HTTP/1.1, якщо сервер його не знає. В HTTP/2 усі три запити пішли б *одним* з'єднанням, упереміш шматками. Для `https` домовленість відбувається ще під час рукостискання TLS (розширення ALPN), тож додаткових обмінів не потрібно. Дізнатися, на чому зійшлися, можна через `response.version()`.

## Перенаправлення та кукі

Відповідь 301 чи 302 каже «шукай за адресою із заголовка `Location`». Браузер піде туди сам, а `HttpClient` за замовчуванням **ні**: ви отримаєте статус 302, а йти далі чи ні, вирішуватимете самі. Вмикають це так:

```java
HttpClient client = HttpClient.newBuilder()
        .followRedirects(HttpClient.Redirect.NORMAL)
        .cookieHandler(new CookieManager())
        .build();
```

`NORMAL` піде за перенаправленнями, окрім небезпечного з `https` на `http`. Те, чого не варто робити, — написати власний цикл без обмеження: два сервери можуть посилати вас один до одного вічно.

Другий рядок вмикає **кукі** (cookie). Сервер надсилає заголовок `Set-Cookie: session=abc`, клієнт зберігає це й додає `Cookie: session=abc` до кожного наступного запиту на той самий сайт. Так безпам'ятний HTTP отримує пам'ять. `CookieManager` тримає кукі лише в пам'яті процесу, після перезапуску їх треба здобувати знову.

## Повтор: коли можна, а коли ні

Мобільна мережа ненадійна, тож повторювати запити доведеться. Уявіть: ви надіслали «переказати 100 гривень» і дістали таймаут. Чи повторювати? Пригадайте урок про UDP: тиша не каже, *що* загубилося, запит чи відповідь.

Запит називають **ідемпотентним**, якщо виконати його двічі це те саме, що один раз. «Встановити гучність 5» ідемпотентний, «збільшити гучність на 1» ні. За стандартом такими мають бути `GET`, `HEAD`, `PUT` і `DELETE`. `POST` цього не обіцяє, тому автоматично повторювати його не можна.

Якщо треба повторювати й `POST`, клієнт вигадує унікальний **ключ ідемпотентності** й надсилає його з кожною спробою. Сервер запам'ятовує виконані ключі. Ось і весь фокус, разом із сервером, що перший раз «губить» відповідь:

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
            if (++calls == 1) {         // виконали, та «загубили» відповідь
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
        String key = UUID.randomUUID().toString();   // один на операцію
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
                System.out.println("спроба " + attempt + ": " + status);
                if (status < 500) break;
                Thread.sleep(50L << attempt);
            }
        } finally {
            server.stop(0);
        }
        System.out.println("баланс " + balance);
    }
}
```
```output
спроба 1: 503
спроба 2: 204
баланс 900
```

Сервер отримав два запити, а гроші списав один раз. Приберіть перевірку `done.add(key)`, і людина заплатить двічі.

### Пауза, що росте

`Thread.sleep(50L << attempt)` у прикладі не випадковий. Якщо сервер упав від навантаження, негайні повтори тисяч клієнтів не дадуть йому піднятися. Тому пауза щоразу **подвоюється** (exponential backoff): 100, 200, 400 мс. І до неї додають випадкову частку (**jitter**), щоб клієнти, які отримали помилку одночасно, не повернулися одночасно. Інакше вони б'ють у сервер хвилями, строєм.

Кількість спроб обмежують. Повторювати є сенс після таймауту, обриву, 429 та 502–504. Після 400, 401 чи 404 нового не почуєте. Якщо сервер надіслав заголовок `Retry-After`, слухайтеся його, а не власної формули.

:::quiz
Застосунок надіслав `POST /orders` і отримав `HttpTimeoutException`. Ключа ідемпотентності немає. Яка поведінка найкраща?
- [ ] Повторити одразу: таймаут означає, що запит не дійшов
- [ ] Повторити з подвоєною паузою, доки не вийде
- [x] Не повторювати наосліп, а спершу перевірити запитом `GET`, чи з'явилося замовлення
- [ ] Нічого не робити й показати користувачеві успіх
! Запит міг дійти, а запізнитися могла відповідь, тож сліпий повтор ризикує створити друге замовлення. Подвоєна пауза береже сервер, але від дубліката не захищає. `GET` ідемпотентний, ним можна з'ясувати правду скільки завгодно разів.
:::

## HttpURLConnection: ветеран

На Android без бібліотек доведеться мати справу з класом із 1997 року. Він працює, просто незручний:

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

Що треба знати про його характер:

- запит вирушає не при `openConnection()`, а коли ви вперше спитаєте про відповідь;
- на статус від 400 `getInputStream()` кидає `IOException`, а тіло помилки лежить у `getErrorStream()`, який може бути й `null`;
- тіло треба дочитати до кінця й закрити, інакше з'єднання не повернеться до пулу;
- на перенаправлення він іде сам, але між `http` та `https` не переходить.

:::exercise Розумний повтор
Напишіть `call(int[] answers)`, що моделює повтори. Масив містить статуси, якими сервер відповідає на 1-шу, 2-гу, … спроби (їх завжди вистачає). Правила:

- усього не більше 4 спроб;
- статуси 429, 502, 503, 504 повторюємо, після будь-якого іншого зупиняємося;
- перед повтором пауза: 100 мс, далі щоразу вдвічі довша. Не спіть насправді, лише надрукуйте `пауза N`;
- кожна спроба друкує `спроба K: статус`;
- наприкінці `успіх`, якщо останній статус у межах 200–299, інакше `невдача`.

@hint Цикл за номером спроби та змінна `pause = 100`, яку множите на 2.
@hint Після останньої, четвертої спроби паузи вже не має бути.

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
            System.out.println("спроба " + attempt + ": " + status);
            if (!retryable(status) || attempt == 4) break;
            System.out.println("пауза " + pause);
            pause *= 2;
        }
        System.out.println(status / 100 == 2 ? "успіх" : "невдача");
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
спроба 1: 503
пауза 100
спроба 2: 429
пауза 200
спроба 3: 200
успіх
спроба 1: 404
невдача
спроба 1: 500
невдача
спроба 1: 503
пауза 100
спроба 2: 503
пауза 200
спроба 3: 503
пауза 400
спроба 4: 502
невдача
```
:::

## Підсумок

- Один `HttpClient` на застосунок: він тримає пул з'єднань.
- Виняток означає, що розмова не відбулася. Відмову сервера читають зі `statusCode()`.
- Таймаути на з'єднання й на відповідь задавайте завжди: типово їх немає.
- `sendAsync` запускає запити паралельно; спершу стартують усі, потім чекають.
- Повторювати безпечно лише ідемпотентні запити або запити з ключем, і обов'язково з паузою, що росте, та випадковою добавкою.

Запити літають, але ніхто ще не спитав, скільки вони важать. Для користувача з пакетом на 5 ГБ це зовсім не дрібниця.
