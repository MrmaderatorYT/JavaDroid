# Протокол, кадрування та таймаути

Сервер із минулого уроку має три слабкі місця, і кожне з них здатне покласти його одним клієнтом. Клієнт може надіслати рядок без кінця, і `readLine()` збиратиме його, доки не скінчиться пам'ять. Може під'єднатися й замовкнути, і сервер чекатиме до наступного року. Може зникнути посеред слова, бо людина зайшла в ліфт.

Зла воля для цього не потрібна, досить звичайного мобільного інтернету. У цьому уроці ми навчимося домовлятися про межі повідомлень, не довіряти чужим числам і не чекати вічно.

## Де закінчується повідомлення

TCP віддає суцільний струмок байтів. Правило, за яким його ділять на повідомлення, називають **кадруванням** (framing), а окреме повідомлення **кадром**. Способів, по суті, два.

**Розділювач.** Кадр триває до умовного знака, наприклад `\n`. Так працюють HTTP-заголовки, SMTP, IRC. Такий протокол можна читати очима й набирати руками. Проблема з'являється, коли розділювач трапляється *всередині* даних. Його доводиться забороняти або екранувати, а для картинки, де будь-який байт законний, це незручно.

**Довжина попереду.** Спершу йде число фіксованого розміру, а за ним рівно стільки байтів. Вміст може бути будь-яким, а одержувач наперед знає, скільки пам'яті готувати. Зате людина без інструментів такий протокол не прочитає, і якщо одного разу збитися з ліку, відновитися вже неможливо.

| | Розділювач | Довжина |
|---|---|---|
| Двійкові дані | треба екранувати | будь-які |
| Читання людиною | легко | потрібен дамп |
| Розмір відомий наперед | ні | так |
| Помилка на один байт | зіпсує одне повідомлення | зіпсує все далі |

Напишімо другий варіант. Кадр складається з `int` та вмісту:

```java run
import java.io.*;

public class Main {
    static final int MAX = 1024;

    static void writeFrame(DataOutputStream out, byte[] body)
            throws IOException {
        out.writeInt(body.length);
        out.write(body);
        out.flush();
    }

    static byte[] readFrame(DataInputStream in) throws IOException {
        int length = in.readInt();
        if (length < 0 || length > MAX) {
            throw new IOException("неприпустима довжина " + length);
        }
        byte[] body = new byte[length];
        in.readFully(body);
        return body;
    }

    public static void main(String[] args) throws IOException {
        var wire = new ByteArrayOutputStream();
        var out = new DataOutputStream(wire);
        writeFrame(out, "перший\nз двох рядків".getBytes("UTF-8"));
        writeFrame(out, new byte[0]);
        writeFrame(out, "третій".getBytes("UTF-8"));

        var in = new DataInputStream(
                new ByteArrayInputStream(wire.toByteArray()));
        for (int i = 0; i < 3; i++) {
            byte[] body = readFrame(in);
            System.out.println(body.length + ": "
                    + new String(body, "UTF-8").replace('\n', '/'));
        }
    }
}
```
```output
37: перший/з двох рядків
0: 
12: третій
```

Порожній кадр теж кадр, а символ нового рядка всередині нікому не заважає.

У `readFrame` є дві деталі, варті уваги.

### readFully замість read

`in.read(body)` може повернути менше, ніж просили. `readFully` читає, доки масив не заповниться, а якщо з'єднання обірвалося раніше, кидає `EOFException`. Різниця з `readNBytes` саме тут: той на кінці потоку мовчки поверне коротший масив, а для протоколу «недочитаний кадр» є помилкою, і мовчати про неї не можна.

### Ліміт перед виділенням пам'яті

Довжину прислав співрозмовник, а йому вірити не можна. Приберіть перевірку, і вистачить чотирьох байтів `7f ff ff ff`, щоб ваш сервер спробував виділити 2 ГБ. Від'ємне число дасть `NegativeArraySizeException`. А ще такі «довжини» прилітають узагалі без злого наміру: хтось відкрив ваш порт браузером. Подивіться, що тоді побачить сервер:

```java run
byte[] http = "GET / HTTP/1.1\r\n".getBytes(StandardCharsets.US_ASCII);
var in = new DataInputStream(new ByteArrayInputStream(http));
int length = in.readInt();
System.out.println("довжина кадру: " + length);
System.out.println("у hex: " + Integer.toHexString(length));
```
```output
довжина кадру: 1195725856
у hex: 47455420
```

Понад мільярд! А `47 45 54 20` це просто літери «GET » в ASCII. Якщо колись побачите в журналі дивну довжину 1195725856, ви вже знаєте, хто приходив.

:::quiz
Чому перевірка `length > MAX` має стояти *до* `new byte[length]`, а не після читання?
- [ ] Після читання масив уже не можна звільнити
- [x] Сам намір виділити пам'ять під чуже число вже може зупинити сервер через `OutOfMemoryError`
- [ ] `readFully` не працює з масивами, більшими за `MAX`
- [ ] Так вимагає специфікація TCP
! Нападникові не треба надсилати два гігабайти, досить чотирьох байтів із великим числом. Пам'ять виділяють ще до того, як прийде перший байт вмісту. Те саме стосується будь-якого розміру, який назвав співрозмовник: кількості елементів, ширини картинки, розміру після розпакування.
:::

З рядками проблема та сама: `BufferedReader.readLine()` ліміту не має. Для мережі пишуть власне читання, яке рахує символи й вчасно відмовляється:

```java
static String readLine(InputStream in, int max) throws IOException {
    var line = new ByteArrayOutputStream();
    int b;
    while ((b = in.read()) != '\n') {
        if (b == -1) throw new EOFException("рядок обірвано");
        if (line.size() == max) throw new IOException("задовгий рядок");
        if (b != '\r') line.write(b);
    }
    return line.toString(StandardCharsets.UTF_8);
}
```

Потік `in` тут має бути буферизований, інакше кожен байт коштуватиме системного виклику.

## Не чекати вічно

`read()` чекає, доки не прийдуть дані. Якщо сервер на тому боці завис або зник Wi-Fi, чекатиме без кінця: за замовчуванням таймауту **немає**. Їх треба два, і вони різні.

```java
Socket s = new Socket();                       // ще не з'єднаний
s.connect(new InetSocketAddress(host, port), 3000);   // 3 с
s.setSoTimeout(5000);                          // 5 с на кожен read
```

Перший обмежує рукостискання. Конструктор `new Socket(host, port)` такого параметра не має, тож у справжньому коді його краще уникати: система чекатиме стільки, скільки налаштовано в ній, а це може бути й дві хвилини. Другий обмежує кожне окреме читання.

```java run jvm
import java.io.*;
import java.net.*;

public class Main {
    public static void main(String[] args) throws IOException {
        InetAddress local = InetAddress.getLoopbackAddress();
        try (ServerSocket server = new ServerSocket(0, 50, local);
             Socket client = new Socket()) {
            client.connect(new InetSocketAddress(local,
                    server.getLocalPort()), 1000);
            client.setSoTimeout(150);
            Socket peer = server.accept();
            try {
                client.getInputStream().read();
            } catch (SocketTimeoutException e) {
                System.out.println("тиша, " + e.getMessage());
            }
            peer.getOutputStream().write(7);    // відповів, та пізно
            System.out.println("а з'єднання живе: "
                    + client.getInputStream().read());
            peer.close();
        }
    }
}
```
```output
тиша, Read timed out
а з'єднання живе: 7
```

Після таймауту сокет не зламаний, і формально можна читати далі. Але на рівні протоколу обережно: якщо таймаут стався посеред кадру, частину байтів уже забрано, і ви більше не знаєте, де починається наступний. Зазвичай єдине розумне рішення — закрити з'єднання й під'єднатися знову.

> [!WARNING]
> `setSoTimeout` обмежує *один* `read`, а не весь запит. Клієнт, який надсилає по байту щочотири секунди, ніколи не порушить п'ятисекундного таймауту, хоч і триматиме вас цілу добу. Є навіть така атака, Slowloris. Для важливих запитів додатково перевіряйте загальний час: запам'ятайте `System.nanoTime()` на початку й перед кожним читанням ставте таймаут рівним залишку.

## Словник мережевих нещасть

Кожен виняток каже щось своє, і від цього залежить, що робити далі:

| Виняток | Що сталося | Чи є сенс повторити |
|---|---|---|
| `UnknownHostException` | ім'я не перетворилося на адресу | згодом, чи є мережа? |
| `ConnectException` | комп'ютер є, на порту ніхто не слухає | так, сервер міг перезапускатися |
| `SocketTimeoutException` | тиша довша за дозволену | так, якщо запит безпечно повторити |
| `EOFException` | співрозмовник пішов посеред кадру | так, з новим з'єднанням |
| `SocketException: Connection reset` | з'єднання обірвано примусово | так, з новим з'єднанням |
| `SocketException: Broken pipe` | пишете в уже закрите з'єднання | так, з новим з'єднанням |

«Повторити» в останній колонці має застереження: якщо запит щось змінює, сервер міг виконати його ще до обриву. Коли повтор безпечний, а коли ні, розберемо в уроці про `HttpClient`.

Різниця між ввічливим закриттям і обривом цікава. Звичайний `close()` надсилає FIN, і ви читаєте −1. А якщо прилетів пакет RST («я не знаю такого з'єднання»), читання кидає `Connection reset`. Таке буває, коли комп'ютер на тому боці перезавантажився й забув про розмову, коли фаєрвол дорогою викинув її зі своєї таблиці або коли сокет закрили, не дочитавши надісланого. (Якщо програму просто вбито, її сокети закриває ядро, і зазвичай ви побачите звичайний FIN.) Викличмо обрив навмисно: `setSoLinger(true, 0)` наказує замість FIN надіслати RST.

```java run jvm
import java.io.*;
import java.net.*;

public class Main {
    static void ending(boolean rude) throws IOException {
        InetAddress local = InetAddress.getLoopbackAddress();
        try (ServerSocket server = new ServerSocket(0, 50, local);
             Socket client = new Socket(local, server.getLocalPort())) {
            client.setSoTimeout(1000);
            Socket peer = server.accept();
            if (rude) peer.setSoLinger(true, 0);
            peer.close();
            System.out.println("read = " + client.getInputStream().read());
        } catch (SocketException e) {
            System.out.println("обрив: " + e.getMessage());
        }
    }

    public static void main(String[] args) throws IOException {
        ending(false);
        ending(true);
    }
}
```
```output
read = -1
обрив: Connection reset
```

У справжньому коді `setSoLinger(true, 0)` не потрібен, тут він лише допоміг показати обрив без вимикання комп'ютера.

## Серцебиття

Лишається найпідступніший випадок. Телефон клієнта розрядився. Пакета FIN ніхто не надіслав, бо нікому. Сервер, який лише *слухає*, про це **ніколи не дізнається**: з погляду TCP мовчання цілком законне, з'єднання може мовчати тижнями. Таке з'єднання звуть напіввідкритим.

Тому довгоживучі протоколи мають **серцебиття** (heartbeat): коли довго тихо, сторона надсилає коротке «ти тут?» і чекає на «тут». Кілька пропусків поспіль, і з'єднання вважають мертвим. Ось клієнт, що перевіряє мовчазний сервер:

```java run jvm
import java.io.*;
import java.net.*;

public class Main {
    static final int PONG = 2, PING = 1;

    static void listen(Socket s) throws IOException {
        s.setSoTimeout(100);
        int missed = 0;
        while (true) {
            try {
                int b = s.getInputStream().read();
                if (b == -1) return;
                System.out.println(b == PONG ? "живий" : "дані " + b);
                missed = 0;
            } catch (SocketTimeoutException e) {
                if (missed == 2) {
                    System.out.println("вважаємо мертвим");
                    return;
                }
                missed++;
                System.out.println("ping " + missed);
                s.getOutputStream().write(PING);
            }
        }
    }

    public static void main(String[] args) throws IOException {
        InetAddress local = InetAddress.getLoopbackAddress();
        try (ServerSocket server = new ServerSocket(0, 50, local);
             Socket s = new Socket(local, server.getLocalPort());
             Socket peer = server.accept()) {
            peer.getOutputStream().write(42);
            listen(s);          // peer більше нічого не скаже
        }
    }
}
```
```output
дані 42
ping 1
ping 2
вважаємо мертвим
```

Є й готовий `setKeepAlive(true)` на рівні TCP, але типово він перевіряє лише після двох годин тиші, і протокольному серцебиттю не заміна. На мобільному пристрої частоту вибирайте помірковано: кожен ping будить радіомодуль і витрачає батарею.

:::quiz
Чат-сервер тримає 500 з'єднань, хоча людей онлайн близько сотні. Помилок у журналі немає. Що найімовірніше?
- [ ] Клієнти відкривають по п'ять з'єднань заради швидкості
- [x] 400 клієнтів зникли без FIN, а сервер лише чекає на `read()` без таймауту й серцебиття
- [ ] Черга backlog не встигає звільнятися
- [ ] Збирач сміття ще не прибрав закритих сокетів
! Якби клієнт закрив з'єднання, `read()` повернув би −1. Мобільні клієнти часто зникають мовчки, і TCP сам по собі цього не помітить, доки сервер не спробує щось надіслати. Backlog стосується лише ще не прийнятих з'єднань.
:::

## Дрібні пакети й алгоритм Нейґла

Подивіться ще раз на `writeFrame`: два записи, чотири байти довжини й тіло. Якщо сокет не буферизований, це дві окремі передачі, і тут можна втрапити в цікаву халепу. **Алгоритм Нейґла** в TCP не поспішає відправляти дрібний шматок, поки не підтверджено попередній. А одержувач зі свого боку *відкладає* підтвердження на десятки мілісекунд, сподіваючись причепити його до відповіді. Кожен економить, і разом вони вміють додати до 40 і навіть до 200 мс затримки на порожньому місці.

Ліків два:

- зберіть кадр у буфер і відправте одним записом: `new DataOutputStream(new BufferedOutputStream(...))` та один `flush()` на кадр. Це правильно майже завжди;
- вимкніть Нейґла: `socket.setTcpNoDelay(true)`. Так роблять ігри, термінали, бази даних та майже всі HTTP-бібліотеки.

Друге без першого означає, що чотири байти довжини поїдуть окремим пакетом, де самі заголовки IP і TCP займають не менше 40 байтів.

:::exercise Кадри зі шматочків
Дані приходять довільними частинами. Напишіть декодер, який їх накопичує й віддає готові кадри. Кадр: один байт довжини (0–127), за ним стільки байтів ASCII-тексту. Метод `feed(byte[] part)` повертає список кадрів, які *завершилися* завдяки цій частині; недоотриманий хвіст чекає на наступний виклик.

@hint Тримайте поле `ByteArrayOutputStream` або `byte[] rest` із необробленими байтами.
@hint У циклі: якщо накопичено хоча б 1 байт і не менше ніж `1 + довжина`, виріжте кадр через `new String(all, pos + 1, length)` і посуньте `pos`.
@hint Наприкінці збережіть залишок: `rest = Arrays.copyOfRange(all, pos, all.length)`.

```java starter
import java.util.*;

public class Main {
    static class Decoder {
        private byte[] rest = new byte[0];

        List<String> feed(byte[] part) {
            List<String> frames = new ArrayList<>();
            // TODO
            return frames;
        }
    }

    static byte[] bytes(int... values) {
        byte[] result = new byte[values.length];
        for (int i = 0; i < result.length; i++)
            result[i] = (byte) values[i];
        return result;
    }

    public static void main(String[] args) {
        Decoder d = new Decoder();
        System.out.println(d.feed(bytes(2, 'h')));
        System.out.println(d.feed(bytes('i', 3, 'y', 'o', 'u', 1)));
        System.out.println(d.feed(bytes()));
        System.out.println(d.feed(bytes('!', 0, 2, 'o')));
        System.out.println(d.feed(bytes('k')));
    }
}
```
```java solution
import java.util.*;

public class Main {
    static class Decoder {
        private byte[] rest = new byte[0];

        List<String> feed(byte[] part) {
            List<String> frames = new ArrayList<>();
            byte[] all = Arrays.copyOf(rest, rest.length + part.length);
            System.arraycopy(part, 0, all, rest.length, part.length);
            int pos = 0;
            while (pos < all.length && all.length - pos > all[pos]) {
                int length = all[pos];
                frames.add(new String(all, pos + 1, length));
                pos += 1 + length;
            }
            rest = Arrays.copyOfRange(all, pos, all.length);
            return frames;
        }
    }

    static byte[] bytes(int... values) {
        byte[] result = new byte[values.length];
        for (int i = 0; i < result.length; i++)
            result[i] = (byte) values[i];
        return result;
    }

    public static void main(String[] args) {
        Decoder d = new Decoder();
        System.out.println(d.feed(bytes(2, 'h')));
        System.out.println(d.feed(bytes('i', 3, 'y', 'o', 'u', 1)));
        System.out.println(d.feed(bytes()));
        System.out.println(d.feed(bytes('!', 0, 2, 'o')));
        System.out.println(d.feed(bytes('k')));
    }
}
```
```output
[]
[hi, you]
[]
[!, ]
[ok]
```
:::

## Підсумок

- Межі повідомлень визначає протокол: розділювачем або довжиною попереду.
- Кадр читають через `readFully`, а довжину перевіряють до виділення пам'яті. Чужим числам не вірять.
- Таймаутів щонайменше два, на з'єднання й на читання; типово обох немає. Повільного співрозмовника зупинить лише загальний ліміт часу.
- −1 означає ввічливе закриття, `Connection reset` обрив, а тиша не означає нічого. Щоб відрізнити тишу від смерті, потрібне серцебиття.
- Кадр відправляйте одним записом, а для діалогів вмикайте `setTcpNoDelay(true)`.

TCP дав нам порядок і надійність. Подивімося тепер, як живеться без них, і чому дехто обирає це свідомо.
