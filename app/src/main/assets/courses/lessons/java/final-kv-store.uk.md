# Проєкт: сховище ключ-значення з журналом

Збережімо налаштування застосунку: карта «ключ → значення» і файл. Перше, що спадає на думку, — після кожної зміни переписати файл цілком:

```java
void put(String key, String value) throws IOException {
    map.put(key, value);
    Files.writeString(file, toText(map));
}
```

Працює бездоганно, доки хтось не витягне батарею. `Files.writeString` спершу обрізає файл до нуля, а потім наповнює. Якщо живлення зникло між цими діями, на диску лежить порожній файл. Ви змінювали одне налаштування, а втратили *всі*. І ще дрібниця: заради десяти байтів переписується вся база, хай там сотня мегабайтів.

Напишемо сховище, яке не боїться зникнення в будь-яку мить. Воно буде мініатюрою справжнього: за тією самою схемою збудовано **Bitcask**, рушій розподіленої бази Riak, а споріднені ідеї працюють у Kafka, Cassandra і в журналах майже всіх баз даних.

## Ідея: ніколи не правити, лише дописувати

Уся хитрість в одному правилі: записане не змінюють. Нове значення ключа просто дописують у кінець. Видалення теж дописують, як особливу позначку. Файл стає **журналом** (log) усього, що сталося:

```text
 початок                                             кінець
┌───────────┬───────────┬───────────┬───────────┬─────────▶
│ кава = 45 │ чай = 30  │ кава = 50 │ чай ✗     │  далі…
└───────────┴───────────┴───────────┴───────────┴─────────▶
   застаріло   застаріло    чинне     видалено
```

Якщо запис обірвався, постраждати може тільки *останній* шматок. Усе, що було раніше, ніхто не чіпав. А ще дописування — найшвидше, що вміє диск: жодних стрибків, один суцільний потік.

Читати такий файл від початку заради одного ключа було б повільно. Тому в пам'яті живе **індекс**: карта «ключ → де у файлі лежить його чинне значення». Ключі в пам'яті, значення на диску. Знайти будь-що коштує одного звернення до `HashMap` і одного читання.

## Крок 1. Запис, який уміє довести свою цілість

Як після аварії відрізнити цілий запис від обірваного? Довжина підкаже, що байтів забракло. Але диск міг записати частину сторінок, а інші лишити зі старим сміттям, тоді довжина на місці, а вміст ні. Тому кожен запис несе контрольну суму, **CRC32**:

```text
┌────────┬──────────┬──────────┬─────────┬───────────┐
│ CRC32  │ довжина  │ довжина  │  ключ   │ значення  │
│ 4 байти│ ключа, 4 │ знач., 4 │  UTF-8  │   UTF-8   │
└────────┴──────────┴──────────┴─────────┴───────────┘
          ╰────────── усе це під сумою ─────────────╯
```

Довжина значення −1 означатиме «ключ видалено». Таку позначку звуть надгробком (tombstone).

```java run
import java.nio.ByteBuffer;
import java.util.zip.CRC32;
import static java.nio.charset.StandardCharsets.UTF_8;

public class Main {
    static final int HEADER = 12;

    static byte[] encode(String key, String value) {
        byte[] k = key.getBytes(UTF_8);
        byte[] v = value == null ? new byte[0] : value.getBytes(UTF_8);
        ByteBuffer b = ByteBuffer.allocate(HEADER + k.length + v.length);
        b.putInt(0);                        // місце під суму
        b.putInt(k.length).putInt(value == null ? -1 : v.length);
        b.put(k).put(v);
        b.putInt(0, crc(b.array()));
        return b.array();
    }

    /** Сума всього, крім перших чотирьох байтів. */
    static int crc(byte[] record) {
        CRC32 crc = new CRC32();
        crc.update(record, 4, record.length - 4);
        return (int) crc.getValue();
    }

    static boolean valid(byte[] record) {
        return ByteBuffer.wrap(record).getInt() == crc(record);
    }

    public static void main(String[] args) {
        byte[] record = encode("кава", "50");
        System.out.println("байтів: " + record.length);
        System.out.println("цілий: " + valid(record));
        record[HEADER + 8] = '9';           // було 50, стало 90
        System.out.println("після підміни: " + valid(record));
        System.out.println("надгробок: "
                + encode("кава", null).length + " байтів");
    }
}
```
```output
байтів: 22
цілий: true
після підміни: false
надгробок: 20 байтів
```

Чотири літери «кава» — це 8 байтів, «50» — ще 2, і 12 на заголовок. Останній `putInt(0, …)` вписує суму на початок, на заздалегідь лишене місце: з двома аргументами метод пише за вказаною адресою й не рухає позиції.

> [!NOTE]
> CRC32 ловить *випадкові* пошкодження і нічого не вартий проти навмисних: підібрати інший текст із тією самою сумою неважко. Проти зловмисника потрібен HMAC, а від збоїв носія CRC вистачає, і рахується він майже безкоштовно.

:::quiz
Що станеться, якщо в контрольну суму включити лише ключ і значення, а довжини не захистити?
- [ ] Нічого, пошкоджена довжина не впливає на вміст
- [x] Зіпсована довжина змусить читати не ті байти, і добре, якщо сума випадково не збіжиться
- [ ] CRC32 працює тільки з даними, довшими за заголовок
- [ ] Запис стане коротшим, а захист лишиться тим самим
! Довжина визначає, *що саме* ми читатимемо й де почнеться наступний запис. Скажімо, байти ключа й значення лишилися ті самі, а межа між ними посунулася: «кава» + «50» та «кав» + «а50» мають однакову суму вмісту. Тому захищають усе, від чого залежить тлумачення.
:::

## Крок 2. Журнал, індекс і відновлення

Відкриваючи файл, сховище читає його від початку й відбудовує індекс: значення замінює попереднє, надгробок прибирає ключ. Щойно трапився запис, якому не можна вірити, читання зупиняють, а хвіст відрізають. Ось серце цього кроку:

```java
long position = 0;
while (true) {
    Entry e = readEntry(position);          // null, якщо зіпсовано
    if (e == null) break;
    if (e.deleted()) index.remove(e.key());
    else index.put(e.key(), new Slot(e.valuePosition(), e.valueLength()));
    position += e.size();
}
channel.truncate(position);
end = position;
```

Чому хвіст треба саме *відрізати*, а не просто не зважати на нього? Бо наступний запис ляже після нього. Тоді при новому відкритті читання зупиниться на тому самому смітті, і все дописане пізніше стане невидимим, хоч воно ціле.

> [!WARNING]
> Правило «зупинись на першому зіпсованому» правильне для обірваного *хвоста*. Якщо ж пошкоджено запис посередині, а після нього йдуть цілі, це вже не наслідок вимкнення, а хворий диск. Мовчки відрізати половину бази тоді не можна. Справжні сховища в такому разі відмовляються відкриватися й кличуть людину. Наше для простоти цього не розрізняє.

## Крок 3. Чи справді воно на диску

Метод `write` повернувся. Дані збережено? Ні. Операційна система поклала їх у свій кеш у пам'яті й запише на диск, коли їй буде зручно, можливо, через кілька секунд. Якщо впаде ваша *програма*, нічого страшного: кеш належить системі й нікуди не дінеться. Якщо вимкнеться *світло*, він зникне.

```text
 програма ──write──▶ кеш системи ──колись──▶ диск
                          │
                          └──force()── просто зараз ──▶ диск
```

Змусити систему записати все негайно можна викликом `channel.force(false)`, у світі Unix це `fsync`. Коштує він від часток мілісекунди до десятків, тобто в тисячі разів більше за сам запис. Звідси вічний торг, і чесне сховище віддає вибір користувачеві: надійність після *кожного* запису чи швидкість із ризиком утратити останні секунди. Бази даних знають і третій шлях, *group commit*: зібрати записи кількох клієнтів і викликати `force` один раз на всіх.

## Крок 4. Прибирання

Журнал росте вічно. Якщо лічильник відвідувань змінювали мільйон разів, у файлі мільйон записів, з яких потрібен один. Тому інколи роблять **ущільнення** (compaction): переписують у новий файл лише чинні значення, а потім підміняють старий.

Підміна — найнебезпечніша мить, і порядок дій тут суворий:

1. записати новий файл *поруч*, під іншим іменем;
2. викликати для нього `force`, щоб він справді був на диску;
3. перейменувати поверх старого з `ATOMIC_MOVE`.

Перейменування в межах одної теки неподільне: після аварії на місці буде або старий файл, або новий, але ніколи не половина. Якщо переставити кроки 2 і 3, можна дістати нове ім'я з порожнім вмістом. А цей самий прийом рятує і той наївний `put`, з якого ми почали.

> [!DEEP]
> Ім'я файла зберігається не у файлі, а в теці, і тека теж кешується. Найобережніші програми після перейменування викликають `fsync` і для неї: у Linux можна відкрити теку через `FileChannel.open(dir, READ)` і покликати `force(true)`. У Windows це не працює, тож переносний код мусить пережити відмову.

:::quiz
Під час ущільнення світло зникло після кроку 2, але до кроку 3. Що побачить програма, запустившись знову?
- [ ] Порожнє сховище
- [ ] Новий файл, бо він уже цілий і лежить на диску
- [ ] Суміш старих і нових записів
- [x] Старий файл з усіма даними і зайвий тимчасовий поруч
! Доки не відбулося перейменування, старий файл ніхто не чіпав. Новий цілий, але лежить під тимчасовим іменем, і про нього ніхто не питає. Його просто видаляють під час наступного ущільнення. У цьому й сенс: у кожну мить під справжнім іменем лежить щось повне.
:::

## Крок 5. Багато потоків

Читання не заважають одне одному: `FileChannel.read(buffer, position)` читає з указаного місця, не рухаючи спільного курсора. А запис має бути один: він змінює кінець файла та індекс. Це підручниковий випадок для `ReadWriteLock`: `get` бере замок читання, `put`, `delete` і `compact` — замок запису.

Під час ущільнення навіть читачі мусять зачекати, адже файл під ними підміняють. Bitcask розв'язує це, ділячи журнал на багато файлів: старі ніхто не змінює, тож ущільнювати їх можна у фоні. Нашій мініатюрі вистачить і короткої паузи.

## Усе разом, і перевірка аварією

Лишилося питання: як перевірити, що сховище переживає обрив *у будь-якому місці*? Не гадати, а перебрати всі місця. Файл після кількох операцій займає менше сотні байтів. Обріжемо його на кожній можливій довжині, відкриємо й подивимося, чи стан той самий, що був після останньої операції, запис якої вцілів повністю. Для цього після кожної операції запам'ятаємо і стан, і довжину файла. Якщо хоч раз вийде щось інше, ми втратили цілість.

```java run jvm
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.locks.*;
import java.util.zip.CRC32;
import static java.nio.charset.StandardCharsets.UTF_8;
import static java.nio.file.StandardOpenOption.*;

public class Main {
    static class KvStore implements AutoCloseable {
        private record Slot(long position, int length) { }
        private static final int HEADER = 12;
        private static final int MAX = 1 << 20;     // 1 МБ на поле

        private final Path file;
        private final boolean sync;
        private final ReadWriteLock lock = new ReentrantReadWriteLock();
        private final Map<String, Slot> index = new HashMap<>();
        private FileChannel channel;
        private long end;

        KvStore(Path file, boolean sync) throws IOException {
            this.file = file;
            this.sync = sync;
            open();
        }

        private void open() throws IOException {
            channel = FileChannel.open(file, CREATE, READ, WRITE);
            index.clear();
            end = 0;
            while (recoverOne()) { }
            if (channel.size() > end) channel.truncate(end);
        }

        /** Читає запис на позиції end; false, якщо цілих більше нема. */
        private boolean recoverOne() throws IOException {
            ByteBuffer head = read(end, HEADER);
            if (head == null) return false;
            int crc = head.getInt();
            int k = head.getInt();
            int v = head.getInt();
            if (k < 0 || k > MAX || v < -1 || v > MAX) return false;
            int size = HEADER + k + Math.max(v, 0);
            ByteBuffer all = read(end, size);
            if (all == null || crc(all.array()) != crc) return false;

            String key = new String(all.array(), HEADER, k, UTF_8);
            if (v < 0) index.remove(key);
            else index.put(key, new Slot(end + HEADER + k, v));
            end += size;
            return true;
        }

        /** Рівно length байтів від position або null. */
        private ByteBuffer read(long position, int length)
                throws IOException {
            if (position + length > channel.size()) return null;
            ByteBuffer b = ByteBuffer.allocate(length);
            while (b.hasRemaining()) {
                int n = channel.read(b, position + b.position());
                if (n < 0) return null;
            }
            return b.flip();
        }

        private static int crc(byte[] record) {
            CRC32 crc = new CRC32();
            crc.update(record, 4, record.length - 4);
            return (int) crc.getValue();
        }

        private static byte[] check(String what, String text) {
            byte[] bytes = text.getBytes(UTF_8);
            if (bytes.length > MAX) {
                throw new IllegalArgumentException(what + " завеликий");
            }
            return bytes;
        }

        /** Дописує запис; value == null означає видалення. */
        private void append(String key, String value)
                throws IOException {
            byte[] k = check("ключ", key);
            byte[] v = value == null ? new byte[0]
                    : check("вміст", value);
            var b = ByteBuffer.allocate(HEADER + k.length + v.length);
            b.position(4);
            b.putInt(k.length).putInt(value == null ? -1 : v.length);
            b.put(k).put(v);
            b.putInt(0, crc(b.array()));
            b.flip();
            int size = b.remaining();
            while (b.hasRemaining()) {
                channel.write(b, end + b.position());
            }
            if (sync) channel.force(false);
            if (value == null) index.remove(key);
            else index.put(key, new Slot(end + HEADER + k.length,
                    v.length));
            end += size;                    // аж тепер запис чинний
        }

        void put(String key, String value) throws IOException {
            Objects.requireNonNull(value);
            lock.writeLock().lock();
            try {
                append(key, value);
            } finally {
                lock.writeLock().unlock();
            }
        }

        void delete(String key) throws IOException {
            lock.writeLock().lock();
            try {
                if (index.containsKey(key)) append(key, null);
            } finally {
                lock.writeLock().unlock();
            }
        }

        String get(String key) throws IOException {
            lock.readLock().lock();
            try {
                Slot slot = index.get(key);
                if (slot == null) return null;
                ByteBuffer b = read(slot.position(), slot.length());
                if (b == null) throw new EOFException(key);
                return new String(b.array(), UTF_8);
            } finally {
                lock.readLock().unlock();
            }
        }

        Map<String, String> all() throws IOException {
            lock.readLock().lock();
            try {
                Map<String, String> result = new TreeMap<>();
                for (String key : index.keySet()) {
                    result.put(key, get(key));
                }
                return result;
            } finally {
                lock.readLock().unlock();
            }
        }

        long size() {
            lock.readLock().lock();
            try {
                return end;
            } finally {
                lock.readLock().unlock();
            }
        }

        void compact() throws IOException {
            lock.writeLock().lock();
            try {
                Path temp = file.resolveSibling(
                        file.getFileName() + ".compact");
                Files.deleteIfExists(temp);
                try (var fresh = new KvStore(temp, false)) {
                    for (String key : index.keySet()) {
                        fresh.put(key, get(key));
                    }
                    fresh.channel.force(true);      // спершу на диск
                }
                channel.close();
                try {
                    Files.move(temp, file,          // потім підміна
                            StandardCopyOption.ATOMIC_MOVE);
                } finally {
                    open();     // новий файл або, після збою, старий
                }
            } finally {
                lock.writeLock().unlock();
            }
        }

        @Override
        public void close() throws IOException {
            lock.writeLock().lock();
            try {
                channel.close();
            } finally {
                lock.writeLock().unlock();
            }
        }
    }

    // ---------- перевірки ----------
    public static void main(String[] args) throws Exception {
        Path dir = Files.createTempDirectory("kv");
        try {
            basics(dir.resolve("a.log"));
            crashAnywhere(dir.resolve("b.log"));
            manyThreads(dir.resolve("c.log"));
        } finally {
            try (var files = Files.list(dir)) {
                for (Path p : files.toList()) Files.delete(p);
            }
            Files.delete(dir);
        }
    }

    static void basics(Path file) throws IOException {
        try (var store = new KvStore(file, true)) {
            store.put("кава", "45");
            store.put("чай", "30");
            store.put("кава", "50");
            store.delete("чай");
            System.out.println(store.all() + ", байтів "
                    + store.size());
        }
        try (var store = new KvStore(file, false)) {
            System.out.println("після відкриття: " + store.all());
            store.compact();
            System.out.println("ущільнено: " + store.all()
                    + ", байтів " + store.size());
            store.put("сік", "60");
        }
        try (var store = new KvStore(file, false)) {
            System.out.println("ще раз: " + store.all());
        }
    }

    static void crashAnywhere(Path file) throws IOException {
        // стани після 0, 1, 2… операцій
        List<Map<String, String>> states = new ArrayList<>();
        List<Long> ends = new ArrayList<>();
        try (var store = new KvStore(file, false)) {
            states.add(store.all());
            String[][] script = { {"a", "1"}, {"b", "два"},
                    {"a", "3"}, {"b", null}, {"c", ""} };
            for (String[] step : script) {
                if (step[1] == null) store.delete(step[0]);
                else store.put(step[0], step[1]);
                states.add(store.all());
                ends.add(store.size());
            }
        }
        byte[] full = Files.readAllBytes(file);
        int good = 0;
        for (int cut = 0; cut <= full.length; cut++) {
            Files.write(file, Arrays.copyOf(full, cut));
            int whole = 0;      // скільки записів уціліло
            while (whole < ends.size() && ends.get(whole) <= cut) {
                whole++;
            }
            try (var store = new KvStore(file, false)) {
                boolean same = states.get(whole).equals(store.all());
                store.put("після", "аварії");
                if (same && "аварії".equals(store.get("після"))) {
                    good++;
                }
            }
        }
        System.out.println("обривів: " + (full.length + 1)
                + ", пережито: " + good);
    }

    static void manyThreads(Path file) throws Exception {
        try (var store = new KvStore(file, false)) {
            var pool = Executors.newFixedThreadPool(5);
            List<Future<?>> jobs = new ArrayList<>();
            for (int t = 0; t < 4; t++) {
                String key = "лічильник" + t;
                jobs.add(pool.submit(() -> {
                    for (int i = 1; i <= 500; i++) {
                        store.put(key, "" + i);
                        if (!("" + i).equals(store.get(key))) {
                            throw new IllegalStateException(key);
                        }
                    }
                    return null;
                }));
            }
            jobs.add(pool.submit(() -> {
                for (int i = 0; i < 3; i++) {
                    store.compact();
                    Thread.sleep(5);
                }
                return null;
            }));
            for (Future<?> job : jobs) job.get();
            pool.shutdown();
            System.out.println(store.all());
        }
    }
}
```
```output
{кава=50}, байтів 82
після відкриття: {кава=50}
ущільнено: {кава=50}, байтів 22
ще раз: {кава=50, сік=60}
обривів: 74, пережито: 74
{лічильник0=500, лічильник1=500, лічильник2=500, лічильник3=500}
```

Прочитаймо звіт. Файл мав 73 байти, отже місць для обриву 74, разом із порожнім і цілим файлом. Після кожного обриву вціліли рівно ті операції, чиї записи лягли у файл повністю: ніколи не було «півзначення» чи ключа, якого ніхто не клав. І щоразу після відновлення можна було писати далі. Останній рядок показує, що чотири потоки писали, а п'ятий тричі підміняв під ними файл, і ніхто цього не відчув.

Тепер декілька місць, на які варто глянути вдруге.

**`end += size` стоїть останнім.** Якщо `write` або `force` кине виняток посеред роботи, індекс і кінець лишаться старими, а наступний запис ляже поверх недописаного. Той самий принцип, що в банку: спершу все, що може впасти, а зміна стану насамкінець.

**`write` у циклі.** Канал має право записати менше, ніж просили. На звичайних файлах цього майже не буває, доки не скінчиться місце на диску.

**`all` викликає `get`, уже тримаючи замок читання.** Замок реентерабельний, тож другий захват проходить. А от `compact` тримає замок запису і теж кличе `get`: брати читання під записом дозволено, а навпаки було б вічне чекання.

**Перевірка `k > MAX` до виділення буфера.** Якщо на місці довжини лежить сміття, без неї ми спробували б виділити два гігабайти. Знайоме правило з мережі: чужому числу не вір, навіть коли «чужий» — це твій власний диск.

> [!WARNING]
> `FileChannel` закривається, якщо потік, який з ним працює, перервати через `interrupt()`: читання чи запис кидає `ClosedByInterruptException`, і канал стає непридатним для *всіх* потоків. Тому `shutdownNow()` на пулі, що ходить у сховище, «зламає» його до наступного відкриття. Дані при цьому не постраждають. Якщо переривання у вашій програмі звичні, відкривайте канал знову або читайте через `RandomAccessFile`, який на них не зважає.

:::quiz
Сховище працює без `sync`. Програма поклала 100 записів і впала з `OutOfMemoryError`. Телефон не вимикався. Скільки записів знайде наступний запуск?
- [ ] Жодного, бо `close()` не викликали
- [x] Усі 100
- [ ] Невідомо, залежить від того, що система встигла записати
- [ ] Лише ті, що ввійшли до останнього `compact`
! `write` передав дані операційній системі, а вона пережила смерть процесу: кеш належить їй. `force` захищає від зникнення живлення або падіння самої системи, а тут цього не було. Метод `close` теж нічого не «зберігає», він лише звільняє файл. Інша річ, якби записи накопичувалися у власному буфері програми, вони зникли б разом із купою.
:::

## Куди рости

- **Індекс завжди в пам'яті**, отже ключів може бути лише стільки, скільки в неї вміститься. LSM-дерева (LevelDB, RocksDB, Cassandra) зберігають на диску *відсортовані* файли, тож досить тримати розріджений індекс, а заразом з'являється пошук за діапазоном.
- **Старт довгий**, бо читає весь журнал. Bitcask під час ущільнення пише поруч файл-підказку з готовим індексом.
- **Одна операція — один ключ.** Щоб змінити два ключі неподільно, потрібні позначки початку й кінця транзакції. Спробуйте їх у вправі.

:::exercise Усе або нічого
Додамо до журналу транзакції. Він складається з рядків:

- `begin` — почалася група змін;
- `set ключ значення` і `del ключ` — зміни;
- `commit` — групу завершено.

Напишіть `replay(List<String> log)`, що повертає стан після відновлення як `TreeMap`. Зміни групи набувають чинності лише тоді, коли дійшли до її `commit`. Якщо журнал обірвався без `commit` або трапився новий `begin`, недописану групу відкидають. Змін поза групами в журналі не буває.

@hint Тримайте дві речі: чинний стан і список рядків поточної групи.
@hint `begin` очищує список, `set` і `del` додають у нього, `commit` застосовує все до стану.
@hint `line.split(" ", 3)` дасть команду, ключ і значення, у якому можуть бути пробіли.

```java starter
import java.util.*;

public class Main {
    static Map<String, String> replay(List<String> log) {
        Map<String, String> state = new TreeMap<>();
        // TODO
        return state;
    }

    public static void main(String[] args) {
        List<String> log = List.of(
                "begin", "set оля 100", "set іван 50", "commit",
                "begin", "set оля 70", "set іван 80", "commit",
                "begin", "set оля 0",               // обрив
                "begin", "del іван", "set марія пів сотні", "commit",
                "begin", "set оля 1000000");        // обрив
        System.out.println(replay(log.subList(0, 4)));
        System.out.println(replay(log.subList(0, 7)));
        System.out.println(replay(log.subList(0, 8)));
        System.out.println(replay(log));
    }
}
```
```java solution
import java.util.*;

public class Main {
    static Map<String, String> replay(List<String> log) {
        Map<String, String> state = new TreeMap<>();
        List<String[]> group = new ArrayList<>();
        for (String line : log) {
            String[] p = line.split(" ", 3);
            switch (p[0]) {
                case "begin" -> group.clear();
                case "commit" -> {
                    for (String[] change : group) {
                        if (change[0].equals("del")) {
                            state.remove(change[1]);
                        } else {
                            state.put(change[1], change[2]);
                        }
                    }
                    group.clear();
                }
                default -> group.add(p);
            }
        }
        return state;
    }

    public static void main(String[] args) {
        List<String> log = List.of(
                "begin", "set оля 100", "set іван 50", "commit",
                "begin", "set оля 70", "set іван 80", "commit",
                "begin", "set оля 0",               // обрив
                "begin", "del іван", "set марія пів сотні", "commit",
                "begin", "set оля 1000000");        // обрив
        System.out.println(replay(log.subList(0, 4)));
        System.out.println(replay(log.subList(0, 7)));
        System.out.println(replay(log.subList(0, 8)));
        System.out.println(replay(log));
    }
}
```
```output
{оля=100, іван=50}
{оля=100, іван=50}
{оля=70, іван=80}
{марія=пів сотні, оля=70}
```
:::

## Підсумок

- Дописувати безпечніше, ніж правити: обрив може зіпсувати тільки останній запис, а старі дані недоторканні.
- CRC32 відрізняє цілий запис від пошкодженого. Після аварії читають до першого зіпсованого й відрізають хвіст.
- `write` передає дані системі, а на диск їх гарантовано кладе `force`. Його ціна і є ціною надійності.
- Підміняйте файл так: новий поруч, `force`, атомарне перейменування.
- Аварії можна тестувати повним перебором, і саме такий тест дає спокій.

Три проєкти позаду, і в них зустрілося майже все, що було в курсі. Залишився іспит. Він довгий, але чесний, і питає про розуміння, а не про пам'ять.
