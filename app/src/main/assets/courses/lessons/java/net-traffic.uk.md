# Трафік: підрахунок, стискання, обмеження

Застосунок раз на п'ять секунд питає сервер: «є новини?». Сервер відповідає двома байтами: `{}`. Скільки це за місяць? Здається, що ніскільки. Порахуймо:

```java run
int body = 2;                  // {}
int requestHeaders = 350;      // адреса, кукі, User-Agent...
int responseHeaders = 250;
int packets = 4 * 40;          // заголовки IP і TCP, підтвердження
int perPoll = body + requestHeaders + responseHeaders + packets;

long polls = 30L * 24 * 3600 / 5;
System.out.println("запитів: " + polls);
System.out.println("корисного: " + polls * body / 1_000_000.0 + " МБ");
System.out.println("насправді: " + polls * perPoll / 1_000_000 + " МБ");
```
```output
запитів: 518400
корисного: 1.0368 МБ
насправді: 395 МБ
```

Числа заголовків приблизні, але порядок саме такий: майже 400 мегабайтів, із яких корисний один. До того ж кожен запит будить радіомодуль, а це вже батарея. За трафік хтось платить, користувач грошима, а ви серверами, тож у цьому уроці навчимося його рахувати, зменшувати й обмежувати.

## Спершу поміряти

Оптимізувати наосліп немає сенсу. Щоб дізнатися, скільки байтів пройшло, нічого в програмі переписувати не треба, досить вставити в ланцюжок потоків свій шар. Таку матрьошку ви вже робили з шифром і лічильником викликів:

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

            System.out.println("надіслано " + out.count);
            System.out.println("отримано  " + in.count);
        }
    }
}
```
```output
надіслано 27
отримано  27
```

Два місця, де помиляються майже всі. У читанні треба зважити на −1, інакше кінець потоку відніме байт від лічильника. А в записі треба перевизначити метод із масивом: `FilterOutputStream` без цього віддає масив *по одному байту*. Результат був би правильний, а швидкість жахлива.

Лічильник рахує байти вашого протоколу. Заголовків IP, TCP і повторно надісланих пакетів він не бачить. Повну картину знає лише система: на Android її віддає клас `android.net.TrafficStats`, з розбивкою за застосунками.

## Стискання

Текст сповнений повторів. У JSON-списку з тисячі товарів слово `"price"` записано тисячу разів. **gzip** знаходить повторені шматки й замінює їх короткими посиланнями назад, а часті символи кодує коротше за рідкісні. Подивімося, що це дає на різних даних:

```java run
import java.io.*;
import java.util.*;
import java.util.zip.*;

public class Main {
    static byte[] gzip(byte[] data) throws IOException {
        var bytes = new ByteArrayOutputStream();
        try (var out = new GZIPOutputStream(bytes)) {
            out.write(data);
        }                                  // close дописує кінцівку!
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
        show("шум ", noise);
        show("ОК  ", "OK".getBytes());
        show("двічі", gzip(json.toString().getBytes()));
    }
}
```
```output any
JSON: 39781 -> 6195 (15%)
шум : 30000 -> 30028 (100%)
ОК  : 2 -> 22 (1100%)
двічі: 6195 -> 6211 (100%)
```

JSON схуд більш ніж у шість разів, і це типово для тексту з повторюваними назвами. Решта рядків показує межі.

- **Випадкові дані не стискаються.** Повторів немає, тож додається лише обгортка. Так само поводяться JPEG, MP4 і ZIP: їх уже стиснули.
- **Дрібне росте.** Обгортка gzip важить близько 20 байтів. Відповіді, менші за кількасот байтів, стискати марно.
- **Двічі не працює.** Перше стискання якраз і прибрало всі повтори.

У HTTP про стискання домовляються заголовками. Клієнт пише `Accept-Encoding: gzip`, сервер, якщо згоден, відповідає `Content-Encoding: gzip`. `HttpClient` із минулого уроку цього **не робить сам**: ви додаєте заголовок власноруч і самі загортаєте тіло в `GZIPInputStream`. `HttpURLConnection` на Android та OkHttp роблять усе непомітно.

> [!WARNING]
> Стиснене буває бомбою. Мегабайт нулів перетворюється на кілобайт, і в зворотний бік теж: відповідь на один мегабайт може розпакуватися в цілий гігабайт. Розпаковуючи чуже, рахуйте *вихідні* байти й зупиняйтеся на ліміті. `readAllBytes()` на чужому `GZIPInputStream` викликати не можна.

:::quiz
Сервер віддає фотографії JPEG і увімкнув для них gzip. Що він отримає?
- [ ] Удвічі менший трафік ціною процесорного часу
- [x] Той самий трафік і марно витрачений процесор
- [ ] Помилку, бо gzip працює лише з текстом
- [ ] Гіршу якість зображень
! JPEG уже стиснений, повторів у ньому практично не лишилося. gzip приймає будь-які байти й відновлює їх точно, тож ані помилки, ані втрати якості не буде. Просто марна праця з обох боків.
:::

## Не питати двічі: ETag

Найдешевший байт той, який не передавали. Логотип, список міст, довідник змінюються раз на місяць, а завантажують їх щодня. Тож сервер до відповіді додає `ETag`, мітку версії вмісту, зазвичай хеш. Наступного разу клієнт питає: «у мене версія `v7`, чи є новіша?». Якщо ні, приходить `304 Not Modified` **без тіла**.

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
            if (i == 3) etag = "\"v8\"";         // дані оновили
            var b = HttpRequest.newBuilder(uri);
            if (known != null) b.header("If-None-Match", known);
            var r = client.send(b.build(),
                    HttpResponse.BodyHandlers.ofByteArray());
            known = r.headers().firstValue("ETag").orElse(null);
            System.out.println(r.statusCode() + ", тіло "
                    + r.body().length + ", версія " + known);
        }
        server.stop(0);
    }
}
```
```output
200, тіло 50000, версія "v7"
304, тіло 0, версія "v7"
200, тіло 50000, версія "v8"
```

Ще краще, коли запиту немає зовсім. Заголовок `Cache-Control: max-age=3600` дозволяє клієнтові цілу годину користуватися своєю копією, нікого не питаючи.

## Обірвалося на 90%

Метро, тунель, і завантаження на 800 МБ зникло на останній хвилині. Починати знову боляче. HTTP уміє віддавати частину: клієнт пише `Range: bytes=700-`, сервер відповідає `206 Partial Content` і заголовком `Content-Range`, у якому каже, що саме прислав.

```java run jvm
import com.sun.net.httpserver.HttpServer;
import java.io.*;
import java.net.*;
import java.net.http.*;
import java.util.Arrays;

public class Main {
    static final byte[] FILE = "Дочитати до кінця".getBytes();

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
        saved.write(FILE, 0, 17);                // тут зв'язок урвався

        var request = HttpRequest.newBuilder(uri)
                .header("Range", "bytes=" + saved.size() + "-").build();
        var r = HttpClient.newHttpClient().send(request,
                HttpResponse.BodyHandlers.ofByteArray());
        System.out.println(r.statusCode() + " "
                + r.headers().firstValue("Content-Range").get());
        if (r.statusCode() == 200) saved.reset();   // Range не підтримано
        saved.write(r.body());
        System.out.println(saved.toString("UTF-8"));
        server.stop(0);
    }
}
```
```output
206 bytes 17-31/32
Дочитати до кінця
```

Рядок із перевіркою статусу 200 обов'язковий. Сервер має право проігнорувати `Range` і надіслати файл цілком. Якщо дописати його до наявної половини, вийде зіпсований файл. Є й інша пастка: поки ви їхали в метро, файл могли *замінити*. Щоб не склеїти половинки двох версій, разом із `Range` надсилають `If-Range` зі збереженим ETag. Якщо версія інша, сервер поверне 200 і весь новий файл.

:::quiz
Завантажено 700 байтів із 1000. На запит із `Range: bytes=700-` прийшла відповідь 200 і тіло на 1000 байтів. Що робити?
- [ ] Дописати тіло до наявних 700 байтів
- [ ] Дописати лише перші 300 байтів тіла
- [x] Викинути наявне й зберегти тіло як цілий файл
- [ ] Повторити запит, це помилка сервера
! Статус 200 означає «ось увесь ресурс»: сервер не підтримує `Range` або файл змінився. Обидві причини законні, повтор дасть те саме. Перші 300 байтів тіла це початок файлу, а не його хвіст.
:::

## Обмеження швидкості: відро з жетонами

Іноді треба навмисно сповільнитися: не забити канал фоновим завантаженням або не перевищити дозволених сервером 100 запитів на хвилину. Класичний спосіб зветься **token bucket**. Уявіть відро, куди з рівною швидкістю капають жетони. Кожен запит (або байт) забирає жетон. Порожньо, отже, чекай. Відро має дно й край: більше за місткість не накопичиш.

Чим це краще за «не більше 5 на секунду»? Відро дозволяє короткий *сплеск*, поки є запас, але в середньому тримає задану швидкість. Саме так поводиться живий користувач: тиша, а тоді три натискання поспіль.

Час у програмі передаємо параметром. Завдяки цьому приклад не спить і завжди дає однаковий результат:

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
        TokenBucket bucket = new TokenBucket(3, 2);   // 2 на секунду
        long[] times = {0, 10, 20, 30, 400, 600, 5000, 5001, 5002, 5003};
        for (long t : times) {
            System.out.println(t + " мс: "
                    + (bucket.tryTake(1, t) ? "пропустити" : "зачекай"));
        }
    }
}
```
```output
0 мс: пропустити
10 мс: пропустити
20 мс: пропустити
30 мс: зачекай
400 мс: зачекай
600 мс: пропустити
5000 мс: пропустити
5001 мс: пропустити
5002 мс: пропустити
5003 мс: зачекай
```

Перші три пройшли за рахунок запасу, далі доводиться чекати на крапання. За довгу паузу до 5000 мс накапало б майже дев'ять жетонів, але вмістилося три. Окремого потоку, що «капає», немає: досить порахувати, скільки накапало від минулого звернення.

Щоб обмежити швидкість завантаження, відро ставлять у декоратор: перед кожним `read` на `len` байтів забрати жетони, а якщо їх бракує, `Thread.sleep` на потрібний час.

> [!TIP]
> У робочому коді час беріть із `System.nanoTime()`, а не з `currentTimeMillis()`. Другий показує годинник, який користувач або мережа можуть перевести назад, і тоді відро «завмре» на годину.

## Ввічливість

Технічно ніщо не заважає вашій програмі питати чужий сервер тисячу разів на секунду. Але на тому боці теж люди, і рахунки за трафік. Кілька звичок, які цінують:

- кешуйте й надсилайте `If-None-Match`;
- питайте рідше, а краще попросіть сервер повідомити самому (для цього є WebSocket, Server-Sent Events, а на Android push-сповіщення);
- на `429` і `Retry-After` зупиняйтеся;
- називайте себе в `User-Agent`, щоб адміністратор знав, до кого писати;
- великі завантаження відкладайте до Wi-Fi. Android підкаже, чи платна мережа: `ConnectivityManager.isActiveNetworkMetered()`.

:::exercise Прогрес завантаження
Допишіть клас `ProgressInput`. Він знає загальний розмір і друкує рядок виду `50% (512 з 1024)` щоразу, коли прочитана частка вперше досягла *нової* чверті: 25, 50, 75 або 100%. Якщо одне читання перестрибнуло кілька чвертей, друкується лише найбільша досягнута. У дужках фактично прочитана кількість байтів. `HttpStream` у заготовці віддає не більше 300 байтів за раз.

@hint Чверть: `(int) (count * 4 / total)`. Тримайте поле `lastQuarter`.
@hint Друкуйте, якщо нова чверть більша за `lastQuarter`, відсоток це `quarter * 25`.
@hint Не забудьте: `n` може бути −1.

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
        System.out.println("готово");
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
                            + " з " + total + ")");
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
        System.out.println("готово");
    }

    public static void main(String[] args) throws IOException {
        download(2400);
        download(500);
    }
}
```
```output
25% (600 з 2400)
50% (1200 з 2400)
75% (1800 з 2400)
100% (2400 з 2400)
готово
50% (300 з 500)
100% (500 з 500)
готово
```
:::

## Підсумок

- Дрібні запити коштують не тіла, а заголовків. Рідше питати вигідніше, ніж менше відповідати.
- Байти рахує декоратор у ланцюжку потоків, без змін у решті коду.
- gzip чудово стискає текст і нічого не дає для вже стисненого. Розпаковуючи чуже, тримайте ліміт.
- ETag і 304 рятують від повторного завантаження, `Range` і 206 від завантаження спочатку.
- Відро з жетонами дозволяє сплески, але тримає середню швидкість.

Усі ці байти досі летять відкритим текстом: будь-хто в тій самій кав'ярні прочитає їх і навіть змінить. Час замкнути двері.
