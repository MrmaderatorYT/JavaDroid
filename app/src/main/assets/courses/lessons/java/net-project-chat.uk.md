# Проєкт: чат-сервер

Чат виглядає простим: хтось написав, усі прочитали. Насправді це чудовий іспит із усього розділу. Клієнтів багато, кожен говорить, коли заманеться, хтось пише повільно, хтось зникає в тунелі посеред слова, двоє хочуть того самого імені. І все це треба пережити, не впустивши розмову решти.

Будуватимемо поетапно, як справжній проєкт: спершу домовимося про мову, потім напишемо правила кімнати взагалі без мережі, тоді під'єднаємо сокети й наостанок навчимося красиво зупинятися. Кожен етап можна запустити.

## Крок 1. Протокол

Почнімо не з коду, а з домовленості. Чат текстовий, тому візьмемо кадрування рядками: один рядок UTF-8, один кадр. Перше слово каже, що це.

| Від клієнта | Значення |
|---|---|
| `NICK Іра` | хочу зватися так |
| `MSG привіт усім` | повідомлення для всіх |
| `WHO` | хто в кімнаті |
| `QUIT` | бувайте |

| Від сервера | Значення |
|---|---|
| `OK Іра` | ім'я прийнято |
| `ERR причина` | не вийшло, з'єднання живе |
| `JOIN Макс`, `LEFT Макс` | хтось прийшов, хтось пішов |
| `FROM Макс привіт` | повідомлення |
| `NAMES Іра Макс` | відповідь на WHO |
| `BYE` | сервер зачиняється |

Чому не слати готові фрази на зразок «Макс приєднався»? Бо клієнт на іншому кінці може бути програмою з кнопками й перекладом різними мовами. Протокол передає *події*, а показує їх клієнт.

Команди лягають на запечатаний інтерфейс і записи. Розбирач нічого не знає про мережу, отже, його легко перевірити:

```java run
public class Main {
    sealed interface Command { }
    record Nick(String name) implements Command { }
    record Msg(String text) implements Command { }
    record Who() implements Command { }
    record Quit() implements Command { }
    record Bad(String reason) implements Command { }

    static Command parse(String line) {
        String[] p = line.strip().split(" ", 2);
        String arg = p.length > 1 ? p[1].strip() : "";
        return switch (p[0]) {
            case "NICK" -> arg.matches("[\\p{L}\\d_]{1,12}")
                    ? new Nick(arg) : new Bad("погане ім'я");
            case "MSG" -> arg.isEmpty()
                    ? new Bad("порожнє повідомлення") : new Msg(arg);
            case "WHO" -> new Who();
            case "QUIT" -> new Quit();
            default -> new Bad("не розумію");
        };
    }

    public static void main(String[] args) {
        for (String line : new String[] {"NICK Іра",
                "NICK Іра FROM Адмін", "MSG  привіт усім ", "MSG",
                "WHO", "GET / HTTP/1.1"}) {
            System.out.println(line + " -> " + parse(line));
        }
    }
}
```
```output
NICK Іра -> Nick[name=Іра]
NICK Іра FROM Адмін -> Bad[reason=погане ім'я]
MSG  привіт усім  -> Msg[text=привіт усім]
MSG -> Bad[reason=порожнє повідомлення]
WHO -> Who[]
GET / HTTP/1.1 -> Bad[reason=не розумію]
```

Перевірка імені тут не примха. Ім'я з пробілом зламало б рядок `FROM ім'я текст`, а ім'я на пів мегабайта розіслалося б усім. Клас `\p{L}` пропускає літери будь-якої мови, тож Їжак і Ґалаґан проходять. Кривий ввід дає `Bad`, а не виняток: помилка клієнта для сервера звична подія.

## Крок 2. Кімната без мережі

Тепер серце чату: хто є і кому що розіслати. Знову без жодного сокета. Кімнаті байдуже, як саме повідомлення потрапить до людини, їй досить інтерфейсу з одним методом `send`:

```java run
import java.util.*;

public class Main {
    interface Member { void send(String line); }

    static class Room {
        private final Map<String, Member> members = new TreeMap<>();

        synchronized boolean join(String name, Member m) {
            if (members.putIfAbsent(name, m) != null) return false;
            m.send("OK " + name);
            members.forEach((other, x) -> {
                if (x != m) x.send("JOIN " + name);
            });
            return true;
        }
        synchronized void leave(String name) {
            if (members.remove(name) != null) all("LEFT " + name);
        }
        synchronized void say(String from, String text) {
            all("FROM " + from + " " + text);
        }
        synchronized String names() {
            return "NAMES " + String.join(" ", members.keySet());
        }
        private void all(String line) {
            members.values().forEach(m -> m.send(line));
        }
    }

    public static void main(String[] args) {
        Room room = new Room();
        room.join("Іра", s -> System.out.println("  до Іри:   " + s));
        room.join("Макс", s -> System.out.println("  до Макса: " + s));
        System.out.println("ще одна Іра: "
                + room.join("Іра", s -> { }));
        room.say("Макс", "привіт");
        room.leave("Іра");
        System.out.println(room.names());
    }
}
```
```output
  до Іри:   OK Іра
  до Макса: OK Макс
  до Іри:   JOIN Макс
ще одна Іра: false
  до Іри:   FROM Макс привіт
  до Макса: FROM Макс привіт
  до Макса: LEFT Іра
NAMES Макс
```

Зверніть увагу на слово `synchronized`. Скоро до кімнати звертатимуться десятки потоків водночас, а `TreeMap` до цього не готова. `synchronized` пускає до методів об'єкта лише один потік за раз, решта чекають під дверима. Докладно про це за два розділи, а поки зауважте корисний наслідок: перевірка «ім'я вільне» і додавання в мапу відбуваються як одна дія, тож двоє одночасних охочих стати Ірою не проскочать обоє.

Відправник отримує власне повідомлення так само, як усі. Це навмисно: порядок повідомлень визначає сервер, і всі учасники бачать їх в однаковому порядку.

:::quiz
Навіщо писати `Room` через інтерфейс `Member`, а не через `Socket`?
- [ ] Інтерфейси працюють швидше за сокети
- [ ] Так вимагає слово `synchronized`
- [x] Правила чату можна перевірити без мережі, а спосіб доставки змінити, не чіпаючи кімнати
- [ ] Лямбда не може звертатися до сокета
! Ми щойно перевірили вхід, відмову, розсилку й вихід у десятку рядків без портів і таймаутів. У наступному кроці спосіб доставки справді зміниться, а `Room` лишиться такою самою.
:::

## Крок 3. Сесія: людина на дроті

Кожному з'єднанню дамо об'єкт `Session`. Перша думка така: `send` просто пише в сокет. І вона небезпечна.

Уявіть, що Яна заїхала в тунель. Її TCP-буфер заповнився, і запис до неї *блокується*. Але `send` викликають зсередини `Room.say`, під замком кімнати. Отже, один застряглий клієнт зупиняє чат **усім**. Це найважливіша пастка проєкту, і вона не проявиться, доки всі тестують на одному столі.

Рішення: `send` не чіпає мережі. Він кладе рядок у **чергу** цього клієнта, а окремий потік спокійно пише з черги в сокет:

```text
           Room.say()
        ┌──────┼──────┐           offer(): миттєво
        ▼      ▼      ▼
     [черга][черга][черга ▓▓▓]
        │      │      │           окремий потік на клієнта
        ▼      ▼      ▼
      Іра    Макс    Яна (тунель)
```

Застрягла Яна гальмує лише власний потік. Але її черга росте, а пам'ять не гумова, тому черга має межу. Переповнилася, отже, клієнт безнадійно відстав, і з'єднання розриваємо. Краще втратити одного, ніж сервер.

```java
void send(String line) {
    if (!out.offer(line)) close();     // черга повна: прощавай
}

void writeLoop() {
    try (var writer = new BufferedWriter(new OutputStreamWriter(
            socket.getOutputStream(), UTF_8))) {
        String line;
        while ((line = out.take()) != END) {
            writer.write(line + "\n");
            if (out.isEmpty()) writer.flush();
        }
    } catch (IOException | InterruptedException e) {
        close();
    }
}
```

`ArrayBlockingQueue` створено саме для передавання між потоками: `offer` повертає `false`, якщо місця немає, а `take` чекає, поки щось з'явиться. Рядок `END` — це домовлений знак «більше не буде». Він порівнюється через `!=`, за посиланням, тож сплутати його з текстом користувача не вийде. А `flush` лише тоді, коли черга спорожніла: якщо повідомлень багато, вони поїдуть одним пакетом.

Отже, на клієнта припадає два потоки, читач і письменник. З потоками системи це було б марнотратством, а віртуальних не шкода.

## Крок 4. Усе разом

Тепер повна програма. Щоб побачити її в роботі без п'яти телефонів, внизу є `TestClient`: він надсилає рядок і чекає на відповідь. Сценарій іде крок за кроком, тому вивід завжди однаковий, хоча всередині працює вісім потоків.

```java run jvm
import java.io.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.*;
import static java.nio.charset.StandardCharsets.UTF_8;

public class Main {
    // ── кімната ───────────────────────────────────────────
    static class Room {
        private final Map<String, Session> members = new TreeMap<>();

        synchronized boolean join(String name, Session s) {
            if (members.putIfAbsent(name, s) != null) return false;
            s.send("OK " + name);
            for (Session x : members.values())
                if (x != s) x.send("JOIN " + name);
            return true;
        }
        synchronized void leave(String name) {
            if (members.remove(name) != null) all("LEFT " + name);
        }
        synchronized void say(String from, String text) {
            all("FROM " + from + " " + text);
        }
        synchronized String names() {
            return "NAMES " + String.join(" ", members.keySet());
        }
        /** Прощання: одним махом, щоб ніхто не вклинився. */
        synchronized void farewell() {
            all("BYE");
            all(Session.END);
            members.clear();
        }
        private void all(String line) {
            for (Session s : members.values()) s.send(line);
        }
    }

    // ── одне з'єднання ────────────────────────────────────
    static class Session {
        static final String END = new String("END");
        final Socket socket;
        final Room room;
        final BlockingQueue<String> out = new ArrayBlockingQueue<>(100);
        String name;

        Session(Socket socket, Room room) {
            this.socket = socket;
            this.room = room;
        }

        void send(String line) {
            if (!out.offer(line)) close();
        }
        void close() {
            try { socket.close(); } catch (IOException ignored) { }
        }

        void writeLoop() {
            try (var writer = new BufferedWriter(new OutputStreamWriter(
                    socket.getOutputStream(), UTF_8))) {
                String line;
                while ((line = out.take()) != END) {
                    writer.write(line + "\n");
                    if (out.isEmpty()) writer.flush();
                }
            } catch (IOException | InterruptedException e) {
                close();
            }
        }

        void readLoop() {
            try {
                socket.setSoTimeout(60_000);
                var in = new BufferedInputStream(socket.getInputStream());
                String line;
                while ((line = readLine(in)) != null && handle(line)) { }
            } catch (IOException e) {
                // обрив, таймаут, задовгий рядок: однаково прощаємося
            } finally {
                if (name != null) room.leave(name);
                send(END);
            }
        }

        static String readLine(InputStream in) throws IOException {
            var line = new ByteArrayOutputStream();
            int b;
            while ((b = in.read()) != '\n') {
                if (b == -1) return null;
                if (line.size() == 500) throw new IOException("задовгий");
                line.write(b);
            }
            return line.toString(UTF_8);
        }

        /** Повертає false, коли розмову закінчено. */
        boolean handle(String line) {
            String[] p = line.strip().split(" ", 2);
            String arg = p.length > 1 ? p[1].strip() : "";
            if (name == null && !p[0].equals("NICK")
                    && !p[0].equals("QUIT")) {
                send("ERR спершу NICK");
                return true;
            }
            switch (p[0]) {
                case "NICK" -> {
                    if (name != null) send("ERR ім'я вже є");
                    else if (!arg.matches("[\\p{L}\\d_]{1,12}"))
                        send("ERR погане ім'я");
                    else if (room.join(arg, this)) name = arg;
                    else send("ERR ім'я зайняте");
                }
                case "MSG" -> {
                    if (arg.isEmpty()) send("ERR порожньо");
                    else room.say(name, arg);
                }
                case "WHO" -> send(room.names());
                case "QUIT" -> { return false; }
                default -> send("ERR не розумію");
            }
            return true;
        }
    }

    // ── сервер ────────────────────────────────────────────
    static class ChatServer {
        final ServerSocket server;
        final Room room = new Room();
        final Set<Session> sessions = ConcurrentHashMap.newKeySet();
        final ExecutorService pool =
                Executors.newVirtualThreadPerTaskExecutor();

        ChatServer() throws IOException {
            server = new ServerSocket(0, 50,
                    InetAddress.getLoopbackAddress());
            pool.submit(this::acceptLoop);
        }

        void acceptLoop() {
            while (true) {
                try {
                    Session s = new Session(server.accept(), room);
                    sessions.add(s);
                    pool.submit(s::writeLoop);
                    pool.submit(() -> {
                        s.readLoop();
                        sessions.remove(s);
                    });
                } catch (IOException | RejectedExecutionException e) {
                    if (server.isClosed()) return;
                }
            }
        }

        void stop() throws Exception {
            server.close();                      // нових не приймаємо
            room.farewell();                     // дописати й закрити
            for (Session s : sessions)
                s.send(Session.END);             // хто ще без імені
            pool.shutdown();
            boolean clean = pool.awaitTermination(3, TimeUnit.SECONDS);
            for (Session s : sessions) s.close();
            System.out.println("усі потоки завершено: " + clean);
        }
    }

    // ── клієнт для перевірки ──────────────────────────────
    static class TestClient {
        final String label;
        final Socket socket;
        final BufferedReader in;
        TestClient(String label, int port) throws IOException {
            this.label = label;
            socket = new Socket(InetAddress.getLoopbackAddress(), port);
            socket.setSoTimeout(5000);
            in = new BufferedReader(new InputStreamReader(
                    socket.getInputStream(), UTF_8));
        }
        void send(String line) throws IOException {
            socket.getOutputStream().write((line + "\n").getBytes(UTF_8));
        }
        void hear() throws IOException {
            System.out.println(label + " < " + in.readLine());
        }
    }

    public static void main(String[] args) throws Exception {
        ChatServer chat = new ChatServer();
        int port = chat.server.getLocalPort();

        TestClient ira = new TestClient("Іра ", port);
        ira.send("MSG рано");
        ira.hear();
        ira.send("NICK Іра");
        ira.hear();

        TestClient max = new TestClient("Макс", port);
        max.send("NICK Іра");
        max.hear();
        max.send("NICK Макс");
        max.hear();
        ira.hear();

        max.send("MSG привіт усім!");
        max.hear();
        ira.hear();

        TestClient yana = new TestClient("Яна ", port);
        yana.send("NICK Яна");
        yana.hear();
        ira.hear();
        max.hear();
        yana.socket.close();                     // тунель
        ira.hear();
        max.hear();

        ira.send("WHO");
        ira.hear();
        chat.stop();
        ira.hear();
        max.hear();
        max.hear();
    }
}
```
```output
Іра  < ERR спершу NICK
Іра  < OK Іра
Макс < ERR ім'я зайняте
Макс < OK Макс
Іра  < JOIN Макс
Макс < FROM Макс привіт усім!
Іра  < FROM Макс привіт усім!
Яна  < OK Яна
Іра  < JOIN Яна
Макс < JOIN Яна
Іра  < LEFT Яна
Макс < LEFT Яна
Іра  < NAMES Іра Макс
усі потоки завершено: true
Іра  < BYE
Макс < BYE
Макс < null
```

Перечитайте вивід як історію. Яна не попрощалася, але інші дізналися, що вона пішла. Рядок `LEFT` з'являється завдяки `finally` у `readLoop`: хоч би як закінчилася розмова, командою `QUIT`, обривом чи таймаутом, прибирання відбудеться рівно в одному місці.

Останній рядок теж промовистий: після `BYE` клієнт бачить звичайний кінець потоку, а не `Connection reset`. Сервер попрощався ввічливо.

## Крок 5. Як правильно зупинитися

Найпростіше викликати `System.exit` і не морочитися. Тоді клієнти побачать обрив і не знатимуть, чи повертатися, а повідомлення з черг пропадуть. Подивіться, що робить `stop()`, і чому саме в такому порядку:

1. **Перестати приймати нових.** Закритий `ServerSocket` викидає `acceptLoop` із `accept()` винятком, і той, побачивши `isClosed()`, виходить.
2. **Попрощатися.** `BYE` та `END` стають у чергу *після* всього, що вже там лежить. Письменник дописує, закриває сокет, і від цього прокидається читач того самого клієнта. Усе прощання йде під замком кімнати одним методом `farewell`. Якби `BYE` розсилали звичайним циклом, перший клієнт устиг би вийти раніше, ніж черга дійшла до останнього, і той після `BYE` почув би ще й `LEFT`. Саме так поводилася перша версія цього коду, приблизно раз на кілька запусків.
3. **Дочекатися, але не вічно.** `awaitTermination` дає три секунди. Є завжди хтось у тунелі.
4. **Закрити силоміць** решту. Закриття сокета розблокує будь-який потік, що застряг на читанні чи записі.

Цей порядок (не приймати, доробити, дочекатися з лімітом, обірвати) годиться майже для будь-якого сервера, і ви зустрінете його ще не раз.

:::quiz
Що станеться, якщо в `Room.say` замість черги писати просто в сокет кожного учасника?
- [ ] Повідомлення приходитимуть у різному порядку
- [ ] Нічого, віртуальні потоки не блокуються
- [x] Один клієнт, що перестав читати, згодом зупинить розсилку для всіх, бо запис триває під замком кімнати
- [ ] Сервер одразу кине `SocketException`
! Коли буфери TCP заповняться, `write` чекатиме. Віртуальний потік чекає дешево, але замок кімнати він при цьому тримає, тож решта стоять за дверима. Винятку немає, з'єднання формально живе. Порядок якраз лишився б правильним.
:::

## Куди рости далі

Сервер уміщується в дві сотні рядків, а виживає в умовах, де навчальні приклади зазвичай падають. Що додати, якби він ішов у люди:

- **Серцебиття.** Зараз мовчазного клієнта сервер відключить за 60 секунд, хоч би він просто читав. Потрібна пара `PING` і `PONG`.
- **Обмеження темпу.** Відро з жетонами на кожну сесію зупинить того, хто надсилає тисячу повідомлень на секунду.
- **TLS.** Замініть `ServerSocket` на той, що дає `SSLContext`, решта коду не зміниться: потоки ті самі.
- **Історію.** Новому учасникові приємно побачити останні двадцять повідомлень. Для цього вистачить `ArrayDeque` у `Room`.
- **Справжній клієнт.** Йому потрібні два потоки: один читає сервер, другий клавіатуру.

:::exercise Приватні повідомлення
Додайте в кімнату команду `TO ім'я текст`. Напишіть метод `whisper(from, arg)`, де `arg` це все після слова `TO`, наприклад `Макс ходімо обідати`:

- якщо адресат є, він отримує `WHISPER відправник текст`, а відправник `SENT адресат`;
- якщо такого немає, відправник отримує `ERR немає ім'я`, де замість `ім'я` стоїть назване ім'я;
- якщо тексту немає або він порожній, відправник отримує `ERR порожньо`, незалежно від того, чи є адресат.

@hint `arg.split(" ", 2)` поділить на ім'я та решту. Масив може мати лише один елемент.
@hint Метод має бути `synchronized`, як усі інші: він читає `members`.

```java starter
import java.util.*;

public class Main {
    interface Member { void send(String line); }

    static class Room {
        private final Map<String, Member> members = new TreeMap<>();

        synchronized void join(String name) {
            members.put(name, line ->
                    System.out.println(name + " < " + line));
        }

        synchronized void whisper(String from, String arg) {
            // TODO
        }
    }

    public static void main(String[] args) {
        Room room = new Room();
        room.join("Іра");
        room.join("Макс");
        room.join("Яна");
        room.whisper("Іра", "Макс ходімо обідати");
        room.whisper("Яна", "Петро ти де?");
        room.whisper("Макс", "Іра");
        room.whisper("Макс", "Яна   ");
    }
}
```
```java solution
import java.util.*;

public class Main {
    interface Member { void send(String line); }

    static class Room {
        private final Map<String, Member> members = new TreeMap<>();

        synchronized void join(String name) {
            members.put(name, line ->
                    System.out.println(name + " < " + line));
        }

        synchronized void whisper(String from, String arg) {
            Member sender = members.get(from);
            String[] p = arg.split(" ", 2);
            if (p.length < 2 || p[1].isBlank()) {
                sender.send("ERR порожньо");
                return;
            }
            Member target = members.get(p[0]);
            if (target == null) {
                sender.send("ERR немає " + p[0]);
                return;
            }
            target.send("WHISPER " + from + " " + p[1].strip());
            sender.send("SENT " + p[0]);
        }
    }

    public static void main(String[] args) {
        Room room = new Room();
        room.join("Іра");
        room.join("Макс");
        room.join("Яна");
        room.whisper("Іра", "Макс ходімо обідати");
        room.whisper("Яна", "Петро ти де?");
        room.whisper("Макс", "Іра");
        room.whisper("Макс", "Яна   ");
    }
}
```
```output
Макс < WHISPER Іра ходімо обідати
Іра < SENT Макс
Яна < ERR немає Петро
Макс < ERR порожньо
Макс < ERR порожньо
```
:::

## Підсумок

- Проєкт починають із протоколу: які бувають кадри, хто що надсилає, що вважати помилкою.
- Правила кімнати відокремлено від мережі, тому їх можна перевірити без жодного сокета.
- Ніколи не пишіть у мережу, тримаючи замок. Між розсилкою та сокетом стоїть обмежена черга, а безнадійно повільного клієнта від'єднують.
- Прибирання живе в `finally`, тож усі види прощання закінчуються однаково.
- Зупинка має порядок: не приймати нових, доробити, дочекатися з лімітом, обірвати.

Ми кілька разів повірили на слово: `synchronized` пускає по одному, черга передає рядки між потоками, а віртуальних потоків не шкода. Наступні розділи розкажуть, що за цим стоїть, і почнуть із питання, навіщо програмі взагалі більше ніж один потік.
