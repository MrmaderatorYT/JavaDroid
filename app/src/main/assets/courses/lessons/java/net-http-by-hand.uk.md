# HTTP власними руками

Браузер, застосунок банку, розумна лампочка й оновлення вашого телефона розмовляють однією мовою. Вона настільки проста, що для першої розмови вистачить сокета й двох рядків тексту. Запустімо сервер, який відповідає всім однаково, і подивімося на байти, що справді ходять мережею:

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

Це і є весь HTTP/1.1. Решта уроку про те, що означає кожен рядок, де ховаються пастки, і як із цього виростає справжній сервер.

## Анатомія запиту й відповіді

```text
GET /search?q=java HTTP/1.1   ← метод, шлях, версія
Host: example.com             ← заголовки
Accept: text/html
                              ← порожній рядок: кінець заголовків
[тіло, якщо є]

HTTP/1.1 404 Not Found        ← версія, статус, пояснення
Content-Length: 9             ← заголовки

Not found                     ← тіло
```

Рядки закінчуються парою `\r\n`, спадок телетайпів, у яких каретка й папір рухалися окремо. Назви заголовків нечутливі до регістру: `content-length` і `Content-Length` це одне й те саме. Заголовок `Host` в HTTP/1.1 обов'язковий, бо на одній IP-адресі може жити багато сайтів, і сервер мусить знати, про який ідеться.

**Метод** каже, чого хоче клієнт:

- `GET` — дай. Нічого не змінює.
- `POST` — прийми й оброби. Створити замовлення, надіслати повідомлення.
- `PUT` — поклади саме це за цією адресою, замінивши старе.
- `DELETE` — видали.
- `HEAD` — як GET, але без тіла, самі заголовки.

**Статус** відповідає одним числом, і важить насамперед перша цифра:

| Клас | Сенс | Приклади |
|---|---|---|
| 1xx | зачекай, ще не все | 101 перехід на інший протокол |
| 2xx | вийшло | 200 OK, 201 створено, 204 без вмісту |
| 3xx | шукай деінде | 301 переїхало, 304 не змінилося |
| 4xx | винен клієнт | 400, 401, 403, 404, 429 забагато запитів |
| 5xx | винен сервер | 500, 502, 503 перевантажено |

Поділ на 4xx і 5xx має практичну вагу. Повторювати той самий запит після 404 марно, він поганий сам. Після 503 є сенс спробувати за хвилину. Сервер, який на власну помилку відповідає `200 OK` із текстом «сталася помилка», обманює всіх, хто на цей поділ покладається.

HTTP не має пам'яті: кожен запит самодостатній, і сервер не зобов'язаний пам'ятати попередній. Якщо треба впізнати користувача, клієнт щоразу надсилає щось про себе, наприклад кукі або токен.

## Де закінчується тіло

Знайома вже проблема кадрування. Заголовки в HTTP розділені рядками, а от тіло може бути чим завгодно. Є три способи.

**Content-Length.** Довжина попереду, і саме в *байтах*. У нашому прикладі 12, хоча літер у «Привіт» шість. Хто пише `body.length()` замість довжини масиву байтів, той бачить обрізаний український текст.

**Chunked.** А якщо сервер генерує відповідь на ходу й довжини ще не знає? Тоді він пише заголовок `Transfer-Encoding: chunked` і передає тіло шматками. Перед кожним іде його розмір у шістнадцятковому вигляді, а нульовий шматок означає кінець:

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
            System.out.println("шматок на " + size);
            if (size == 0) {
                line(in);                  // завершальний порожній рядок
                return body.toByteArray();
            }
            byte[] part = in.readNBytes(size);
            if (part.length < size) throw new EOFException();
            body.write(part);
            line(in);                      // \r\n після шматка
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
шматок на 7
шматок на 12
шматок на 0
Univer
sity in Java
```

Межі шматків нічого не означають, їх вибрав сервер на власний розсуд. (Нам для навчання `size` можна не обмежувати, а справжній сервер зобов'язаний.)

**Закриття з'єднання.** Немає ні довжини, ні chunked, і тілом вважають усе до кінця потоку. Так жив HTTP/1.0. Недолік помітний: обрив на середині має такий самий вигляд, як нормальний кінець.

:::quiz
Сервер відповів `Content-Length: 5` і передав тіло «Київ» в UTF-8. Що побачить клієнт?
- [ ] «Київ», бо в слові 4 літери, а 5 із запасом
- [ ] Виняток через неправильну довжину
- [x] Дві літери та пошкоджений символ
- [ ] «Київ» і ще один пробіл
! «Київ» займає 8 байтів. Клієнт чесно прочитає 5: це «Ки» та половина літери «ї». Ще гірше, що решта три байти лишаться в з'єднанні, і якщо воно збережене, клієнт прийме їх за початок наступної відповіді.
:::

## Одне з'єднання, багато запитів

Рукостискання коштує цілий RTT, тож HTTP/1.1 за замовчуванням лишає з'єднання відкритим для наступних запитів (**keep-alive**). Хто хоче закінчити, пише `Connection: close`. Для сервера це означає цикл усередині циклу: зовнішній приймає з'єднання, внутрішній читає з одного з'єднання запит за запитом. І саме тому довжина тіла має бути бездоганною: помилка на байт зіпсує всі наступні обміни.

Тепер маємо все, щоб скласти справжній сервер із маршрутами. Клієнт у прикладі надсилає два запити одним з'єднанням:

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
                throw new EOFException("обірваний рядок");
            }
            if (out.size() > 8000) throw new IOException("задовгий рядок");
            if (b != '\r') out.write(b);
        }
        return out.toString(UTF_8);
    }

    static Request read(InputStream in) throws IOException {
        String start = line(in);
        if (start == null) return null;            // клієнт пішов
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
        if (length > 100_000) throw new IOException("завелике тіло");
        byte[] body = in.readNBytes(length);
        if (body.length < length) throw new EOFException("обірване тіло");
        return new Request(parts[0], parts[1], headers,
                new String(body, UTF_8));
    }

    static Response route(Request r) {
        return switch (r.method() + " " + r.path()) {
            case "GET /" -> new Response(200, "Головна");
            case "POST /echo" -> new Response(200, r.body());
            default -> new Response(404, "Немає " + r.path());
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
            System.out.println("розмову перервано: " + e.getMessage());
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
                    + "Host: x\r\ncontent-length: 8\r\n\r\nЛуна"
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
Content-Length: 8

ЛунаHTTP/1.1 404 Not Found
Content-Type: text/plain; charset=utf-8
Content-Length: 16

Немає /nope
```

Подивіться, як після «Луна» без жодного розриву починається друга відповідь. Людині важко, а клієнтові байдуже: він відрахує вісім байтів і знатиме, що далі новий статусний рядок.

Перша відповідь прийшла на запит, який разом із другим надіслали одним махом. Це дозволено стандартом і зветься конвеєром (pipelining). На практиці браузери його не використовують: відповіді мусять іти в порядку запитів, тож одна повільна затримує всі інші. HTTP/2 вирішив це інакше, поділивши одне з'єднання на багато незалежних потоків двійкових кадрів. Методи, статуси й заголовки при цьому лишилися ті самі.

:::quiz
Навіщо `TreeMap` із `String.CASE_INSENSITIVE_ORDER` для заголовків?
- [ ] Щоб заголовки у відповіді йшли за абеткою, як вимагає HTTP
- [x] Щоб `Content-Length` і `content-length` були одним ключем
- [ ] Бо `HashMap` не можна використовувати в багатопотоковому сервері
- [ ] Щоб не допустити двох заголовків із різними значеннями
! Назви заголовків нечутливі до регістру, і клієнт у прикладі навмисно пише `content-length` малими. Зі звичайною `HashMap` сервер вирішив би, що тіла немає, і прийняв би «Луна» за початок наступного запиту. Порядку заголовків HTTP не вимагає.
:::

## Чого нашому серверу бракує

Він справжній, браузер на цьому самому телефоні відкриє його сторінки, якщо сервер працюватиме довше. Проте випускати його в інтернет рано.

- Запит без двокрапки в заголовку або з одним словом у першому рядку покладе обробник винятком `StringIndexOutOfBoundsException` чи `ArrayIndexOutOfBoundsException`. Те саме з нечисловим або від'ємним `Content-Length`. Правильна відповідь: `400 Bad Request`.
- Кількість заголовків не обмежено.
- Якщо маршрут віддаватиме файли, згадайте обхід шляху з уроку про `Path`.
- Якщо вставляти у *відповідь* заголовок із тексту користувача, символи `\r\n` усередині дозволять йому дописати власні заголовки й навіть тіло. Це ін'єкція заголовків, і її лікують, забороняючи переноси рядка у значеннях.

> [!WARNING]
> Запит із `Content-Length` і `Transfer-Encoding: chunked` одночасно — привід закрити з'єднання. Якщо перед вашим сервером стоїть інший (проксі) і вони по-різному вирішать, де кінець тіла, нападник сховає в «тілі» одного запиту ще один. Атака зветься request smuggling і росте саме з неточного кадрування.

Тому HTTP-сервер пишуть власноруч, щоб *зрозуміти*, а в роботу беруть готовий.

## Готовий сервер у JDK

У JDK є невеликий сервер, пакет `com.sun.net.httpserver`. Попри `com.sun` у назві, це офіційний підтримуваний API. Для тестів, внутрішніх інструментів і навчання його цілком вистачає. На Android його немає, тож приклад виконується на вбудованій HotSpot:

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
        server.createContext("/time", x -> reply(x, 200, "обід"));
        server.createContext("/", x -> reply(x, 404, "немає"));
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
200 обід
404 немає
```

Розбір, keep-alive, chunked і коректне кадрування він бере на себе. Якщо передати в `sendResponseHeaders` нуль замість довжини, відповідь піде шматками.

:::exercise Розбір адреси запиту
Напишіть `parse(String target)`, що розбирає другу частину першого рядка запиту, наприклад `/search?q=java+core&page=2`. Метод має надрукувати шлях, а потім по рядку на кожен параметр у порядку появи: два пробіли, назва, ` = `, значення. Назви й значення треба розкодувати: `+` означає пробіл, а `%D0%AF` це байти UTF-8. Параметр без `=` має порожнє значення.

@hint Шлях і параметри розділяє перший `?`, параметри між собою `&`.
@hint `URLDecoder.decode(text, StandardCharsets.UTF_8)` розкодує і `+`, і `%XX`.
@hint Спершу ділити, потім розкодовувати! Інакше `%26` стане `&` і розріже значення навпіл.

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

## Підсумок

- HTTP/1.1 — це текстовий рядок запиту чи статусу, заголовки, порожній рядок і тіло.
- Перша цифра статусу каже, хто винен: 4xx клієнт, 5xx сервер.
- Кінець тіла визначає `Content-Length` у байтах або chunked. Помилка в довжині руйнує всі наступні обміни в з'єднанні.
- З'єднання живе між запитами, тож сервер має цикл запитів усередині циклу з'єднань.
- Власний сервер чудово вчить, але відкритий світові код має пережити ще й навмисно зіпсовані запити.

Ми зрозуміли мову зсередини. Тепер можна з чистим сумлінням довірити її готовому клієнту й попросити від нього значно більшого.
