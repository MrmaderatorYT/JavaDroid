# Неблокувальний ввід-вивід: Selector

У 1999 році інженер Ден Кегель поставив запитання, яке отримало назву **C10k**: чи може один сервер тримати десять тисяч з'єднань одночасно? Заліза вже вистачало. Не вистачало способу писати програми.

Пригадайте наш сервер на сокетах: одне з'єднання, один потік виконання. Більшість часу кожен потік нічого не робить, а стоїть на `read()` і чекає, поки людина щось напише. Але навіть бездіяльний потік операційної системи коштує: йому відведено стек (зазвичай до мегабайта адрес), ядро веде за ним облік, а перемикання між тисячами з'їдає процесор. Десять тисяч офіціантів, кожен із яких стоїть біля свого столика й мовчки дивиться, чи не допив гість.

Один офіціант, який ходить залом і підходить туди, де підняли руку, впорався б краще. Цей урок про нього.

## Читання, яке не чекає

Канали з уроку про NIO мають режим, якого немає в `Socket`: **неблокувальний**. У ньому `read` ніколи не чекає. Немає даних, поверне нуль:

```java run jvm
import java.net.*;
import java.nio.ByteBuffer;
import java.nio.channels.*;

public class Main {
    public static void main(String[] args) throws Exception {
        var address = new InetSocketAddress(
                InetAddress.getLoopbackAddress(), 0);
        try (ServerSocketChannel server =
                     ServerSocketChannel.open().bind(address);
             SocketChannel client =
                     SocketChannel.open(server.getLocalAddress());
             SocketChannel peer = server.accept()) {

            peer.configureBlocking(false);
            ByteBuffer buf = ByteBuffer.allocate(16);
            System.out.println("read = " + peer.read(buf));

            client.write(ByteBuffer.wrap(new byte[] {1, 2, 3}));
            int n;
            while ((n = peer.read(buf)) == 0) Thread.onSpinWait();
            System.out.println("read = " + n);

            client.shutdownOutput();
            while ((n = peer.read(buf)) == 0) Thread.onSpinWait();
            System.out.println("read = " + n);
        }
    }
}
```
```output
read = 0
read = 3
read = -1
```

Три відповіді, три різні значення: 0 «поки що нічого», додатне «ось дані», −1 «більше не буде». У блокувальному режимі нуль нам майже не траплявся, а тепер стане звичним.

Можна було б обходити в циклі всі десять тисяч каналів і питати кожен. Але цикл `while` у прикладі якраз показує, чому це погано: він крутиться вхолосту й спалює процесор на 100%, навіть коли ніхто нічого не пише. Потрібен хтось, хто *сам скаже*, у кого підняли руку.

## Selector

Ядро знає, на які з'єднання прийшли дані, адже воно їх і приймає. Системні виклики `epoll` (Linux, Android) та `kqueue` (macOS) дозволяють запитати: «ось тисяча з'єднань, розбуди мене, коли бодай одне готове, і скажи які». У Java цей механізм зветься `Selector`:

```text
канал A ─┐
канал B ─┤   ┌──────────┐   select()   ┌──────────────┐
канал C ─┼──►│ Selector │ ───────────► │ готові: B, D │
канал D ─┤   └──────────┘   один потік └──────────────┘
  ...   ─┘                  чекає на всіх
```

Канал **реєструють** у селекторі й кажуть, яка подія цікавить:

- `OP_ACCEPT` — прийшов новий клієнт (для серверного каналу);
- `OP_READ` — є що читати, або співрозмовник закрився;
- `OP_WRITE` — у буфері сокета є місце, можна писати;
- `OP_CONNECT` — завершилося вихідне під'єднання.

Реєстрація повертає `SelectionKey`, зв'язок між каналом і селектором. До ключа можна причепити будь-який об'єкт, **attachment**. Зазвичай це стан конкретної розмови: недочитаний буфер, ім'я користувача.

## Відлуння на одному потоці

Ось повний сервер. Він обслуговує скільки завгодно клієнтів одним потоком виконання. Прочитайте спершу `loop`, а потім решту:

```java run jvm
import java.io.IOException;
import java.net.*;
import java.nio.ByteBuffer;
import java.nio.channels.*;
import java.util.Iterator;

public class Main {
    static volatile boolean stopping;

    static void loop(Selector selector) throws IOException {
        while (!stopping) {
            selector.select();                  // спимо, поки тихо
            Iterator<SelectionKey> it =
                    selector.selectedKeys().iterator();
            while (it.hasNext()) {
                SelectionKey key = it.next();
                it.remove();                    // обов'язково!
                if (!key.isValid()) continue;
                if (key.isAcceptable()) accept(key);
                else serve(key);
            }
        }
    }

    static void accept(SelectionKey key) throws IOException {
        SocketChannel client =
                ((ServerSocketChannel) key.channel()).accept();
        if (client == null) return;
        client.configureBlocking(false);
        client.register(key.selector(), SelectionKey.OP_READ,
                ByteBuffer.allocate(256));
    }

    static void serve(SelectionKey key) {
        SocketChannel channel = (SocketChannel) key.channel();
        ByteBuffer buf = (ByteBuffer) key.attachment();
        try {
            if (key.isReadable() && channel.read(buf) == -1) {
                channel.close();
                return;
            }
            buf.flip();
            channel.write(buf);                 // скільки влізе
            boolean left = buf.hasRemaining();
            buf.compact();
            key.interestOps(left ? SelectionKey.OP_WRITE
                                 : SelectionKey.OP_READ);
        } catch (IOException e) {
            try { channel.close(); } catch (IOException ignored) { }
        }
    }

    public static void main(String[] args) throws Exception {
        Selector selector = Selector.open();
        ServerSocketChannel server = ServerSocketChannel.open()
                .bind(new InetSocketAddress(
                        InetAddress.getLoopbackAddress(), 0), 200);
        server.configureBlocking(false);
        server.register(selector, SelectionKey.OP_ACCEPT);
        Thread thread = new Thread(() -> {
            try {
                loop(selector);
            } catch (IOException e) {
                System.out.println("збій циклу: " + e.getMessage());
            }
        });
        thread.start();

        Socket[] clients = new Socket[100];
        for (int i = 0; i < clients.length; i++) {
            clients[i] = new Socket(InetAddress.getLoopbackAddress(),
                    server.socket().getLocalPort());
            clients[i].setSoTimeout(5000);
        }
        for (int i = 0; i < clients.length; i++)
            clients[i].getOutputStream().write(i);
        int right = 0;
        for (int i = 0; i < clients.length; i++) {
            if (clients[i].getInputStream().read() == i) right++;
            clients[i].close();
        }
        System.out.println("клієнтів " + clients.length
                + ", правильних відповідей " + right);

        stopping = true;
        selector.wakeup();                      // прокинься й вийди
        thread.join();
        selector.close();
        server.close();
    }
}
```
```output
клієнтів 100, правильних відповідей 100
```

Сто з'єднань відкрито *одночасно*, і всіма опікується один потік. Різниця з попередніми серверами в тому, що читання й запис більше не диктують порядок дій. Програма стала **керованою подіями**: не «прочитай, тоді напиши», а «якщо сталося ось це, зроби ось те». Розберімо місця, де найчастіше помиляються.

### it.remove()

Селектор *додає* готові ключі в множину `selectedKeys`, але ніколи сам їх не прибирає. Забули видалити, і на наступному колі побачите старий ключ знову, хоча події вже немає.

### Зупинка

Закрити селектор з іншого потоку просто посеред його роботи спокусливо, але тоді множина ключів зникне під руками в циклу, і він інколи падатиме з `ConcurrentModificationException` чи `CancelledKeyException`. Тому ми чемно просимо: піднімаємо прапорець `stopping`, будимо сплячий `select()` методом `wakeup()`, чекаємо, поки потік вийде сам, і аж тоді закриваємо. Слово `volatile` гарантує, що зміну прапорця побачить інший потік; чому без нього це не гарантовано, розповість розділ про синхронізацію.

### Недописане

`channel.write(buf)` у неблокувальному режимі запише стільки, скільки вміщається в буфер сокета в ядрі. Якщо клієнт читає повільно, це може бути частина або нуль. Перевіримо, що буде, коли клієнт не читає зовсім:

```java run jvm
import java.net.*;
import java.nio.ByteBuffer;
import java.nio.channels.*;

public class Main {
    public static void main(String[] args) throws Exception {
        try (ServerSocketChannel server = ServerSocketChannel.open()
                .bind(new InetSocketAddress(
                        InetAddress.getLoopbackAddress(), 0));
             SocketChannel lazy =
                     SocketChannel.open(server.getLocalAddress());
             SocketChannel peer = server.accept()) {
            peer.configureBlocking(false);
            ByteBuffer big = ByteBuffer.allocate(20_000_000);
            int n = peer.write(big);
            System.out.println("записано все: " + (n == 20_000_000));
            System.out.println("лишилося щось: " + big.hasRemaining());
        }
    }
}
```
```output
записано все: false
лишилося щось: true
```

Решту треба зберегти й дописати, коли звільниться місце. Саме про це сповіщає `OP_WRITE`. Але тримати цю подію ввімкненою постійно не можна: місце в буфері є майже *завжди*, тож `select()` повертатиметься негайно, і ми знову крутитимемося вхолосту. Тому наш сервер вмикає `OP_WRITE`, лише коли лишився хвіст, а дописавши, повертається до `OP_READ`.

Зауважте приємний побічний ефект: поки хвіст не дописано, сервер не читає від цього клієнта нового. Його буфер заповниться, TCP загальмує клієнта, і пам'ять сервера не росте. Це **зворотний тиск** (backpressure).

:::quiz
Сервер зареєстрував усі канали одразу на `OP_READ | OP_WRITE`. Працює правильно, але навіть без клієнтської активності процесор завантажений на 100%. Чому?
- [ ] `select()` перевіряє кожен канал у циклі
- [x] Канал майже завжди готовий до запису, тож `select()` ніколи не засинає
- [ ] Дві події на один канал суперечать одна одній
- [ ] Забули викликати `it.remove()`
! `OP_WRITE` означає «є місце в буфері сокета», а воно є весь час, доки ми нічого не надсилаємо. Подію вмикають лише тоді, коли є недописаний залишок. Без `it.remove()` теж бувають дивні повтори, але причина тут очевидніша й закладена в самій реєстрації.
:::

### Не можна затримуватися

Один потік на всіх означає, що затримка однієї розмови зупиняє **всіх**. Жодного запиту до бази, читання великого файлу, `Thread.sleep` чи важких обчислень усередині циклу. Таку роботу віддають у пул потоків, а коли результат готовий, повертають його циклові й будять селектор тим самим `wakeup()`, який перериває `select()`, навіть якщо подій немає.

### Стан замість стека

Поміркуйте, як тут прочитати кадр «довжина плюс вміст». У блокувальному коді це два рядки: `readInt`, `readFully`. А тут прийшло два байти довжини з чотирьох, і потік мусить піти до інших клієнтів. Де він був, треба *записати*: скільки прочитано, чого чекаємо. У блокувальному коді все це безкоштовно зберігав стек потоку. Тепер це ваша робота, і саме звідси походить слава NIO як складного.

Для кадрів ви вже маєте заготовку: декодер із уроку про протоколи, якому можна «згодовувати» частини довільного розміру. Достатньо причепити його до ключа.

## А як же віртуальні потоки

У Java 21 з'явилася третя відповідь на C10k. Пам'ятаєте `Thread.startVirtualThread` із сервера на сокетах? Такий потік не прив'язаний до потоку системи. Коли він стає на `read()`, JVM знімає його з процесора, а канал реєструє… у власному селекторі, на тому самому `epoll`. Прийдуть дані, і потік продовжить із того ж місця. Тобто цикл подій, який ви щойно писали руками, JVM тепер крутить за вас, а код лишається простим і послідовним.

| | Потік системи на з'єднання | Selector | Віртуальні потоки |
|---|---|---|---|
| Код | простий | складний, стан вручну | простий |
| Тисячі з'єднань | дорого | так | так |
| Блокувальні виклики | можна | заборонено | можна |
| Стек при помилці | повна історія | лише поточна подія | повна історія |
| Де є | скрізь | скрізь | JDK 21 і новіші |

Отже, для нового сервера на Java 21 беріть віртуальні потоки. `Selector` лишається всередині бібліотек, які вичавлюють максимум, а також там, де потоків має бути рівно один.

> [!NOTE]
> Навіть якщо ви ніколи не напишете `Selector` самі, ви користуєтеся ним щодня. На цій моделі стоять **Netty** (а на ній чимало серверів, баз і мережевих бібліотек світу Java), nginx, Redis, Node.js. Коли документація Node каже «не блокуйте цикл подій», ви тепер точно знаєте, який це цикл і чому.

:::quiz
Команда переписує сервер із `Selector` на віртуальні потоки. Що справді спроститься?
- [ ] Зникне потреба в таймаутах і обробці обривів
- [x] Стан розмови знову житиме в локальних змінних, а не в причеплених об'єктах
- [ ] Повідомлення TCP отримають межі, тож декодер не потрібен
- [ ] Кожен клієнт працюватиме на окремому ядрі процесора
! Віртуальний потік зберігає свій стек, поки чекає, тож «де я зупинився» знову пам'ятає сама JVM. Мережа при цьому не змінилася: таймаути, обриви й кадрування лишаються. А ядер стільки ж, скільки й було.
:::

> [!DEEP]
> Канал повідомляє про *готовність*, а не про завершення: «можеш читати», і читаєте ви самі. Є й інша модель: «ось буфер, поклади туди дані й поклич мене, коли готово». У Java її втілює `AsynchronousSocketChannel` (NIO.2, з Java 7), а в ядрі Linux новіший `io_uring`. Широкого вжитку в прикладному коді Java вона не здобула: код виходить ще заплутаніший.

:::exercise Рядки з уламків
Кожне з'єднання надсилає рядки, що закінчуються `\n`, але селектор віддає їх уламками й упереміш. Допишіть метод `onRead`: він додає уламок до незавершеного рядка *цього* з'єднання, і для кожного рядка, що завершився, друкує `ім'я: рядок`. Стан кожного з'єднання зберігайте в його об'єкті `Connection`, як в attachment. Коли `part` дорівнює `null`, з'єднання закрито: якщо лишився незавершений хвіст, надрукуйте `ім'я: обірвано [хвіст]`.

@hint У `Connection` стане в пригоді поле `StringBuilder tail`.
@hint Цикл: шукайте `\n` через `tail.indexOf("\n")`, друкуйте все до нього й видаляйте `tail.delete(0, i + 1)`.

```java starter jvm
import java.util.*;

public class Main {
    static class Connection {
        final String name;
        // TODO: стан розмови
        Connection(String name) { this.name = name; }
    }

    static void onRead(Connection c, String part) {
        System.out.println(c.name + ": " + part);   // TODO
    }

    public static void main(String[] args) {
        Connection a = new Connection("Аня");
        Connection b = new Connection("Богдан");
        onRead(a, "при");
        onRead(b, "добрий день\nяк спра");
        onRead(a, "віт\n");
        onRead(b, "ви?\n\nє хто?\nбу");
        onRead(a, null);
        onRead(b, null);
    }
}
```
```java solution jvm
import java.util.*;

public class Main {
    static class Connection {
        final String name;
        final StringBuilder tail = new StringBuilder();
        Connection(String name) { this.name = name; }
    }

    static void onRead(Connection c, String part) {
        if (part == null) {
            if (!c.tail.isEmpty())
                System.out.println(c.name + ": обірвано [" + c.tail + "]");
            return;
        }
        c.tail.append(part);
        int end;
        while ((end = c.tail.indexOf("\n")) >= 0) {
            System.out.println(c.name + ": " + c.tail.substring(0, end));
            c.tail.delete(0, end + 1);
        }
    }

    public static void main(String[] args) {
        Connection a = new Connection("Аня");
        Connection b = new Connection("Богдан");
        onRead(a, "при");
        onRead(b, "добрий день\nяк спра");
        onRead(a, "віт\n");
        onRead(b, "ви?\n\nє хто?\nбу");
        onRead(a, null);
        onRead(b, null);
    }
}
```
```output
Богдан: добрий день
Аня: привіт
Богдан: як справи?
Богдан: 
Богдан: є хто?
Богдан: обірвано [бу]
```
:::

## Підсумок

- Потік системи на кожне з'єднання дорогий, коли з'єднань тисячі, а більшість мовчить.
- У неблокувальному режимі `read` повертає 0, якщо даних ще немає, а `write` може записати лише частину.
- `Selector` чекає на події багатьох каналів одразу. Ключі прибирають вручну, `OP_WRITE` вмикають лише для недописаного залишку.
- Цикл подій не можна блокувати, а стан кожної розмови доводиться зберігати явно.
- Віртуальні потоки ховають цей самий механізм усередині JVM і повертають простий послідовний код.

Ви пройшли шлях від одного байта до тисячі з'єднань. Лишилося зібрати все в одну програму: наступний урок цілком присвячено чату.
