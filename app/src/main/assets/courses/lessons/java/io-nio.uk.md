# NIO: буфери та канали

У файлі на мільйон записів треба змінити один. Кожен запис має 16 байтів, отже, потрібне місце відоме до байта: номер × 16. Потік `InputStream` тут безпорадний: він тече від початку до кінця, а щоб записати, доведеться переписати весь файл. Хочеться стрибнути в середину, поправити чотири байти й піти.

Саме так працюють бази даних, і для цього в Java 1.4 з'явився пакет `java.nio` (new I/O, давно вже не новий). У ньому інша модель:

- **канал** (channel) — двобічне з'єднання з файлом чи мережею;
- **буфер** (buffer) — ділянка пам'яті, з якої канал пише і в яку читає.

Потік віддає байти вам у руки. Канал завжди працює через буфер, і поки ви не подружитеся з буфером, NIO здаватиметься примхливим.

## ByteBuffer: масив із трьома мітками

`ByteBuffer` це масив байтів і три числа, що описують, де ви зараз:

- **capacity** — місткість, стала;
- **position** — індекс наступного байта, який буде прочитано чи записано;
- **limit** — межа, до якої можна дійти.

Завжди виконується `0 ≤ position ≤ limit ≤ capacity`. Погляньмо, як мітки рухаються:

```java run jvm
import java.nio.ByteBuffer;

public class Main {
    static void show(String step, ByteBuffer b) {
        System.out.println(step + ": pos=" + b.position()
                + " lim=" + b.limit() + " cap=" + b.capacity());
    }

    public static void main(String[] args) {
        ByteBuffer buf = ByteBuffer.allocate(8);
        show("новий    ", buf);
        buf.put((byte) 'J').put((byte) 'V').put((byte) 'M');
        show("після put", buf);
        buf.flip();
        show("flip     ", buf);
        System.out.println((char) buf.get());
        show("після get", buf);
        buf.compact();
        show("compact  ", buf);
        buf.clear();
        show("clear    ", buf);
    }
}
```
```output
новий    : pos=0 lim=8 cap=8
після put: pos=3 lim=8 cap=8
flip     : pos=0 lim=3 cap=8
J
після get: pos=1 lim=3 cap=8
compact  : pos=2 lim=8 cap=8
clear    : pos=0 lim=8 cap=8
```

Те саме картинками:

```text
після put      [J][V][M][ ][ ][ ][ ][ ]
                         ▲pos           ▲limit

flip()         [J][V][M][ ][ ][ ][ ][ ]
                ▲pos     ▲limit

після get()    [J][V][M][ ][ ][ ][ ][ ]
                   ▲pos  ▲limit

compact()      [V][M][M][ ][ ][ ][ ][ ]
                      ▲pos              ▲limit
```

Буфер живе у двох режимах, хоча жоден прапорець про це не каже. Коли ви його *наповнюєте*, position вказує на перше вільне місце. Коли *вичерпуєте*, вона вказує на перший непрочитаний байт. Перехід між режимами робить `flip()`: ставить limit туди, де зупинилося наповнення, а position на початок.

Далі є два шляхи назад до наповнення:

- `clear()` забуває все. Попри назву, байтів він не стирає, а лише пересуває мітки;
- `compact()` зсуває непрочитаний залишок на початок і ставить position за ним. Потрібен, коли з буфера забрали не все, а канал готовий дати ще.

Забутий `flip()` є помилкою номер один у NIO. Програма просить канал записати буфер, а той записує *порожнє місце* від position до limit:

```java run jvm
import java.nio.ByteBuffer;

public class Main {
    public static void main(String[] args) {
        ByteBuffer buf = ByteBuffer.allocate(6);
        buf.put("abc".getBytes());
        // забули flip()
        byte[] wrong = new byte[buf.remaining()];
        buf.get(wrong);
        System.out.println(java.util.Arrays.toString(wrong));

        buf.clear();
        buf.put("abc".getBytes()).flip();
        byte[] right = new byte[buf.remaining()];
        buf.get(right);
        System.out.println(java.util.Arrays.toString(right));
    }
}
```
```output
[0, 0, 0]
[97, 98, 99]
```

`remaining()` це різниця limit − position, тобто «скільки ще можна». Спроба вийти за межу дає `BufferUnderflowException` при читанні та `BufferOverflowException` при записі.

:::quiz
Буфер місткістю 100 наповнили 40 байтами, викликали `flip()` і прочитали 10. Скільки дасть `remaining()` після `compact()`?
- [ ] 30, бо стільки байтів лишилося прочитати
- [ ] 90, бо звільнилося місце від прочитаних
- [x] 70, бо після `compact` буфер знов у режимі наповнення
- [ ] 100, бо `compact` готує буфер до нового використання
! Після `compact` 30 непрочитаних байтів лежать на початку, position = 30, limit = 100. `remaining()` тепер каже, скільки ще можна *покласти*: 70. Відповідь «30» була б правильною до `compact`.
:::

## Числа в буфері

`ByteBuffer` уміє те саме, що `DataOutputStream`, і трохи більше. Порядок байтів можна вибрати, а писати й читати можна за **абсолютним** індексом, не рухаючи position:

```java run
import java.nio.*;

public class Main {
    static String hex(ByteBuffer b) {
        StringBuilder s = new StringBuilder();
        for (byte x : b.array()) s.append(String.format("%02x ", x));
        return s.toString().trim();
    }

    public static void main(String[] args) {
        ByteBuffer buf = ByteBuffer.allocate(8);
        System.out.println(buf.order());
        buf.putInt(1000);
        buf.order(ByteOrder.LITTLE_ENDIAN).putInt(1000);
        System.out.println(hex(buf));

        buf.putInt(0, 7);            // абсолютний індекс
        System.out.println(hex(buf) + "  pos=" + buf.position());
    }
}
```
```output
BIG_ENDIAN
00 00 03 e8 e8 03 00 00
07 00 00 00 e8 03 00 00  pos=8
```

## FileChannel: стрибок у середину

Тепер є чим розв'язати задачу з початку уроку. `FileChannel` читає й пише за вказаною позицією у файлі. Запис складатиметься з `int id`, `int balance` і `long updated`, разом 16 байтів:

```java run jvm
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import static java.nio.file.StandardOpenOption.*;

public class Main {
    static final int SIZE = 16;

    static void write(FileChannel ch, int n, int id, int balance)
            throws IOException {
        ByteBuffer b = ByteBuffer.allocate(SIZE);
        b.putInt(id).putInt(balance).putLong(0L).flip();
        long at = (long) n * SIZE;
        while (b.hasRemaining()) at += ch.write(b, at);
    }

    static int balance(FileChannel ch, int n) throws IOException {
        ByteBuffer b = ByteBuffer.allocate(4);
        long at = (long) n * SIZE + 4;
        while (b.hasRemaining()) {
            int got = ch.read(b, at);
            if (got < 0) throw new java.io.EOFException();
            at += got;
        }
        return b.flip().getInt();
    }

    public static void main(String[] args) throws IOException {
        Path file = Files.createTempFile("bank", ".dat");
        try (FileChannel ch = FileChannel.open(file, READ, WRITE)) {
            for (int i = 0; i < 1000; i++) write(ch, i, i, 100);
            write(ch, 777, 777, 5000);          // лише 16 байтів
            System.out.println(balance(ch, 776));
            System.out.println(balance(ch, 777));
            System.out.println("розмір " + ch.size());
        } finally {
            Files.delete(file);
        }
    }
}
```
```output
100
5000
розмір 16000
```

Обидва цикли `while` стоять не для краси. Канал, як і потік, не обіцяє обробити весь буфер за раз. Для звичайних файлів майже завжди обробить, для мережі ні, тож краще одразу звикнути. А множення `(long) n * SIZE` робимо в `long`, бо файл цілком може перевищити 2 ГБ, де `int` переповниться.

Канал має ще одну приємну можливість: приймати відразу *кілька* буферів. `channel.write(new ByteBuffer[] {header, body})` запише їх поспіль одним викликом (**gathering write**), а читання в масив буферів розкладе дані по черзі (**scattering read**). Заголовок і тіло мережевого повідомлення часто готують різні частини програми, і копіювати їх в один масив уже не треба:

```java run jvm
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import static java.nio.file.StandardOpenOption.*;

public class Main {
    public static void main(String[] args) throws Exception {
        Path file = Files.createTempFile("message", ".bin");
        try (FileChannel ch = FileChannel.open(file, READ, WRITE)) {
            ByteBuffer body = ByteBuffer.wrap("hello".getBytes());
            ByteBuffer header = ByteBuffer.allocate(4)
                    .putInt(body.remaining()).flip();
            ByteBuffer[] message = {header, body};
            while (body.hasRemaining()) ch.write(message);
            System.out.println("у файлі " + ch.size());

            ch.position(0);
            ByteBuffer head = ByteBuffer.allocate(4);
            ByteBuffer rest = ByteBuffer.allocate(100);
            ByteBuffer[] parts = {head, rest};
            while (ch.read(parts) != -1) { }
            System.out.println("довжина " + head.flip().getInt());
            rest.flip();
            System.out.println("тіло    " + new String(
                    rest.array(), 0, rest.remaining()));
        } finally {
            Files.delete(file);
        }
    }
}
```
```output
у файлі 9
довжина 5
тіло    hello
```

Перші чотири байти файлу заповнили `head` до краю, і читання само перейшло до наступного буфера. Зверніть увагу, що тут методи `write` і `read` викликано без позиції: тоді канал користується власною, яку рухає сам, а повертаємо ми її через `ch.position(0)`.

## Дві купи: heap і direct

`ByteBuffer.allocate(n)` створює звичайний масив у купі Java. `ByteBuffer.allocateDirect(n)` бере пам'ять *поза* купою. Навіщо?

Ядру треба дати адресу, яка не зміниться, доки триває системний виклик, а збирач сміття має право пересунути масив у будь-яку мить. Тому при запису з масиву JVM спершу копіює байти в проміжний прямий буфер, а вже його віддає ядру. Прямий буфер від початку лежить нерухомо, і зайве копіювання зникає.

| | `allocate` | `allocateDirect` |
|---|---|---|
| Де лежить | у купі | поза купою |
| Створення | дешеве | помітно дорожче |
| Ввід-вивід | через проміжну копію | напряму |
| `array()` | працює | `UnsupportedOperationException` |
| Звільнення | разом із об'єктом | коли збирач прибере обгортку |

Останній рядок пояснює правило користування: прямий буфер створюють один раз і тримають довго. Пам'ять поза купою теж має межу (типово вона дорівнює найбільшому розміру купи). Уперлися в неї, і JVM сама запускає збирання сміття, сподіваючись звільнити покинуті буфери, а це довга пауза. Якщо ж на буфери ще хтось посилається, звільняти нічого, і скінчиться це `OutOfMemoryError: Cannot reserve … bytes of direct buffer memory`, хоча сама купа буде майже порожня.

## Файл, що прикидається пам'яттю

Можна піти ще далі й попросити операційну систему **відобразити** файл у пам'ять (memory mapping). Метод `map` поверне буфер, читання з якого читає файл, а запис змінює його. Окремих системних викликів на кожне звернення немає: ядро підвантажує сторінки файлу тоді, коли ви до них доторкнулися.

```java run
import java.nio.MappedByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import static java.nio.file.StandardOpenOption.*;

public class Main {
    public static void main(String[] args) throws Exception {
        Path file = Files.createTempFile("map", ".dat");
        try (FileChannel ch = FileChannel.open(file, READ, WRITE)) {
            MappedByteBuffer map = ch.map(
                    FileChannel.MapMode.READ_WRITE, 0, 1024);
            map.putInt(512, 42);
            map.force();
        }
        byte[] all = Files.readAllBytes(file);
        System.out.println(all.length + " " + all[515]);
        Files.delete(file);
    }
}
```
```output
1024 42
```

Число лягло в байти 512–515, старшим уперед, тож 42 опинилося в останньому. Файл сам виріс до 1024 байтів, бо ми відобразили більше, ніж у ньому було.

Відображення чудове для великих файлів із випадковим доступом: пошукові індекси, словники, бази. Ціна теж є. Помилка диска прийде не як `IOException`, а несподівано, під час звичайного `get`. Розмір одного відображення обмежений 2 ГБ, бо індекси буфера мають тип `int`. А зняти відображення `MappedByteBuffer` вручну не можна, воно живе, доки збирач не прибере об'єкт. (Новий API пам'яті `MemorySegment`, фінальний з Java 22, цих двох обмежень позбувся.)

## Копіювання без копіювання

Щоб віддати файл у мережу звичним циклом, байти подорожують так: диск → кеш ядра → ваш масив → буфер сокета в ядрі → мережева карта. Ваш масив у цьому ланцюжку нічого не змінює, лише змушує двічі перетнути межу ядра. `transferTo` каже ядру переслати дані самостійно:

```text
цикл read/write              transferTo

ядро   ► ваш масив           ядро: кеш файлу
          │                         │
ядро   ◄──┘                         ▼
                             ядро: сокет
```

Техніка називається **zero-copy**, на ній тримається роздавання файлів у багатьох веб-серверах і брокерах повідомлень. Копіювання двох файлів виглядає так:

```java run
import java.nio.channels.FileChannel;
import java.nio.file.*;
import static java.nio.file.StandardOpenOption.*;

public class Main {
    static void copy(Path from, Path to) throws Exception {
        try (FileChannel in = FileChannel.open(from, READ);
             FileChannel out = FileChannel.open(to, WRITE)) {
            long done = 0, size = in.size();
            while (done < size) {
                done += in.transferTo(done, size - done, out);
            }
        }
    }

    public static void main(String[] args) throws Exception {
        Path a = Files.createTempFile("a", ".bin");
        Path b = Files.createTempFile("b", ".bin");
        Files.write(a, new byte[300_000]);
        copy(a, b);
        System.out.println(Files.size(b));
        Files.delete(a);
        Files.delete(b);
    }
}
```
```output
300000
```

І знову цикл, з тієї самої причини: `transferTo` повертає, скільки *насправді* передано. Для щоденного копіювання файлів є `Files.copy`, який сам вибере найкращий спосіб.

> [!TIP]
> Чи треба тепер усе писати на каналах? Ні. Прочитати конфігурацію чи журнал простіше й не повільніше звичайними потоками та `Files`. NIO виправдовує себе, коли потрібен довільний доступ, дуже великі файли, або неблокувальна мережа, про яку буде окремий урок.

:::quiz
Чому прямі буфери не варто створювати на кожен запит?
- [ ] Вони займають удвічі більше місця за звичайні
- [ ] Їх можна використати лише один раз
- [x] Створення дороге, а звільнення залежить від збирача сміття, який не бачить тиску на пам'ять поза купою
- [ ] Збирач сміття пересуває їх, і адреса стає хибною
! Об'єкт-обгортка крихітний, тож купа майже порожня й збирач не поспішає, а поза купою вже зайнято гігабайт. Тому прямі буфери використовують повторно. Пересувати їх якраз ніхто не буде, заради цього вони й існують.
:::

:::exercise Таблиця рекордів
Файл зберігає результати гри: `int count` на початку, а далі `count` значень `int`. Допишіть методи, працюючи лише через `FileChannel` з абсолютними позиціями:

- `add(ch, score)` дописує значення в кінець і збільшує `count`;
- `raise(ch, index, bonus)` додає `bonus` до значення з номером `index` (від нуля), не чіпаючи решти.

Допоміжні `getInt` і `putInt` уже готові.

@hint Значення з номером `i` лежить за адресою `4 + 4L * i`.
@hint У `add` спершу запишіть значення, а вже потім новий `count`: якщо програма впаде посередині, файл лишиться цілим.

```java starter jvm
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import static java.nio.file.StandardOpenOption.*;

public class Main {
    static int getInt(FileChannel ch, long at) throws IOException {
        ByteBuffer b = ByteBuffer.allocate(4);
        while (b.hasRemaining()) {
            int n = ch.read(b, at + b.position());
            if (n < 0) throw new java.io.EOFException();
        }
        return b.flip().getInt();
    }

    static void putInt(FileChannel ch, long at, int v)
            throws IOException {
        ByteBuffer b = ByteBuffer.allocate(4).putInt(v).flip();
        while (b.hasRemaining()) ch.write(b, at + b.position());
    }

    static void add(FileChannel ch, int score) throws IOException {
        // TODO
    }

    static void raise(FileChannel ch, int index, int bonus)
            throws IOException {
        // TODO
    }

    public static void main(String[] args) throws IOException {
        Path file = Files.createTempFile("scores", ".dat");
        try (FileChannel ch = FileChannel.open(file, READ, WRITE)) {
            putInt(ch, 0, 0);
            add(ch, 120);
            add(ch, 95);
            add(ch, 300);
            raise(ch, 1, 1000);
            int count = getInt(ch, 0);
            System.out.println("усього " + count);
            for (int i = 0; i < count; i++)
                System.out.println(getInt(ch, 4 + 4L * i));
            System.out.println("байтів " + ch.size());
        } finally {
            Files.delete(file);
        }
    }
}
```
```java solution jvm
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import static java.nio.file.StandardOpenOption.*;

public class Main {
    static int getInt(FileChannel ch, long at) throws IOException {
        ByteBuffer b = ByteBuffer.allocate(4);
        while (b.hasRemaining()) {
            int n = ch.read(b, at + b.position());
            if (n < 0) throw new java.io.EOFException();
        }
        return b.flip().getInt();
    }

    static void putInt(FileChannel ch, long at, int v)
            throws IOException {
        ByteBuffer b = ByteBuffer.allocate(4).putInt(v).flip();
        while (b.hasRemaining()) ch.write(b, at + b.position());
    }

    static void add(FileChannel ch, int score) throws IOException {
        int count = getInt(ch, 0);
        putInt(ch, 4 + 4L * count, score);
        putInt(ch, 0, count + 1);
    }

    static void raise(FileChannel ch, int index, int bonus)
            throws IOException {
        long at = 4 + 4L * index;
        putInt(ch, at, getInt(ch, at) + bonus);
    }

    public static void main(String[] args) throws IOException {
        Path file = Files.createTempFile("scores", ".dat");
        try (FileChannel ch = FileChannel.open(file, READ, WRITE)) {
            putInt(ch, 0, 0);
            add(ch, 120);
            add(ch, 95);
            add(ch, 300);
            raise(ch, 1, 1000);
            int count = getInt(ch, 0);
            System.out.println("усього " + count);
            for (int i = 0; i < count; i++)
                System.out.println(getInt(ch, 4 + 4L * i));
            System.out.println("байтів " + ch.size());
        } finally {
            Files.delete(file);
        }
    }
}
```
```output
усього 3
120
1095
300
байтів 16
```
:::

## Підсумок

- Канал з'єднує з файлом чи мережею, а дані завжди йдуть через буфер.
- Буфер має position, limit і capacity. `flip` перемикає з наповнення на вичерпування, `clear` і `compact` повертають назад.
- `FileChannel` читає та пише за позицією, тож змінити запис у середині файлу коштує стільки ж, скільки на початку.
- Прямі буфери прибирають зайве копіювання, але дорогі у створенні. Відображення в пам'ять зручне для великих файлів, `transferTo` для пересилання.
- Канали не обіцяють обробити все за раз, тому поряд із ними завжди стоїть цикл.

Ми вручну розкладали поля об'єкта на байти. Java вміє робити це сама, для цілих графів об'єктів, однією командою. Чому досвідчені розробники цієї команди бояться, розкаже наступний урок.
