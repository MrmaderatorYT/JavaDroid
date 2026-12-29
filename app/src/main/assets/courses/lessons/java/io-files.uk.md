# Path і Files

Старий клас `java.io.File` має метод `delete()`, який повертає `boolean`. Програма отримала `false`. Чому? Файлу немає? Немає прав? Це тека, і вона не порожня? Його тримає інша програма? Невідомо, і дізнатися ніяк. Приблизно так виглядала робота з файлами до Java 7, коли з'явився пакет `java.nio.file` із двома головними дійовими особами:

- `Path` — *адреса* у файловій системі, просто значення;
- `Files` — клас зі статичними методами, які щось із цією адресою *роблять* і чесно кидають винятки з причиною.

Старий `File` ще трапиться вам у чужому коді та в Android API, тож запам'ятайте місток: `file.toPath()` і `path.toFile()`. Новий код пишіть на `Path`.

## Path: адреса, а не файл

Об'єкт `Path` можна створити для файлу, якого немає й ніколи не буде. Це незмінний об'єкт, схожий на рядок, але з розумінням структури: він знає, де тека, а де ім'я.

```java run
Path p = Path.of("/home/olena/photos/lviv.jpg");
System.out.println(p.getFileName());
System.out.println(p.getParent());
System.out.println(p.getNameCount() + " " + p.getName(1));
System.out.println(p.startsWith("/home/ol") + " "
        + p.startsWith("/home/olena"));
```
```output
lviv.jpg
/home/olena/photos
4 olena
false true
```

Останній рядок показує, чому шлях не варто тримати в `String`. Рядок `/home/olena` починається з `/home/ol`, а шлях ні, бо `Path` порівнює імена цілком.

Шляхи склеюють методом `resolve`, а не знаком `+`. Він сам поставить розділювач, і саме той, який прийнято в системі (`/` чи `\`):

```java run
Path base = Path.of("/srv/data");
System.out.println(base.resolve("users/7.txt"));
System.out.println(base.resolve("/etc/passwd"));
System.out.println(base.resolveSibling("backup"));

Path messy = Path.of("/srv/data/../logs/./today.txt");
System.out.println(messy.normalize());

Path from = Path.of("/srv/data");
System.out.println(from.relativize(Path.of("/srv/logs/a.txt")));
```
```output
/srv/data/users/7.txt
/etc/passwd
/srv/backup
/srv/logs/today.txt
../logs/a.txt
```

- `resolve` доєднує шлях. Другий рядок виводу несподіваний, але логічний: якщо доєднати *абсолютний* шлях, він перемагає повністю. Запам'ятайте це, незабаром знадобиться.
- `normalize` прибирає `.` та `..`. Робить це суто на папері, не заглядаючи на диск.
- `relativize` відповідає на запитання «як дістатися звідси туди».

Відносний шлях, як-от `Path.of("notes.txt")`, відраховується від робочої теки процесу. На телефоні ця тека зазвичай недоступна для запису, тож застосунки Android отримують базову теку від системи (`context.getFilesDir()`), а приклади цього уроку працюють у тимчасовій.

## Читаємо й пишемо

Для невеликих файлів усе вміщується в один виклик:

```java run jvm
Path dir = Files.createTempDirectory("lesson");
Path file = dir.resolve("shopping.txt");

Files.writeString(file, "хліб\nсир\n");
Files.writeString(file, "мед\n", StandardOpenOption.APPEND);

System.out.print(Files.readString(file));
System.out.println(Files.readAllLines(file).size() + " рядки");
System.out.println("у байтах: " + Files.size(file));

Files.delete(file);
Files.delete(dir);
System.out.println("тека є: " + Files.exists(dir));
```
```output
хліб
сир
мед
3 рядки
у байтах: 23
тека є: false
```

Кодування скрізь UTF-8, якщо не вказати інше; для текстів методи `Files` робили так від початку, ще до Java 18.

Без `APPEND` файл створюється або **обнуляється**, якщо вже є. Поведінку задають константи `StandardOpenOption`. Найкорисніша з менш відомих — `CREATE_NEW`: створити файл і впасти з `FileAlreadyExistsException`, якщо він існує. Перевірка й створення відбуваються як одна неподільна дія, тож дві програми не зможуть обидві вирішити, що створили файл першими. Пара `if (!Files.exists(f)) Files.write(f, …)` такої гарантії не дає: між двома кроками хтось устигне вклинитися.

Великі файли в пам'ять не тягнуть. Для них є потоки (`Files.newInputStream`, `Files.newBufferedReader`) і стрім рядків `Files.lines`:

```java run jvm
Path log = Files.createTempFile("server", ".log");
try {
    Files.write(log, List.of("INFO старт", "ERROR диск повний",
            "INFO запит", "ERROR немає мережі"));
    try (Stream<String> lines = Files.lines(log)) {
        lines.filter(l -> l.startsWith("ERROR"))
             .map(l -> l.substring(6))
             .forEach(System.out::println);
    }
} finally {
    Files.delete(log);
}
```
```output
диск повний
немає мережі
```

> [!WARNING]
> Стріми з `Files.lines`, `Files.list` і `Files.walk` тримають відкритий файл або теку. Це рідкісний випадок, коли стрім **треба закривати**, тому вони живуть у `try (...)`. Забудете, і програма повільно вичерпає ліміт відкритих файлів.

:::quiz
Що дасть `Path.of("/app/files").resolve("/etc/hosts")`?
- [ ] `/app/files/etc/hosts`
- [ ] `/app/files//etc/hosts`
- [x] `/etc/hosts`
- [ ] `InvalidPathException`
! Абсолютний аргумент повністю витісняє базу. Це зручно, коли користувач може вказати власний повний шлях, і небезпечно, коли ви вважали, що результат завжди лишиться в базовій теці.
:::

## Теки та обхід дерева

`Files.list` показує вміст однієї теки, `Files.walk` спускається в усі вкладені. Порядок, у якому файлова система віддає записи, не визначений, тож для сталого виводу сортуйте:

```java run jvm
Path root = Files.createTempDirectory("tree");
Files.createDirectories(root.resolve("src/util"));
Files.writeString(root.resolve("src/Main.java"), "class Main {}");
Files.writeString(root.resolve("src/util/Text.java"), "class Text {}");
Files.writeString(root.resolve("README"), "привіт");

try (Stream<Path> all = Files.walk(root)) {
    all.filter(Files::isRegularFile)
       .map(p -> root.relativize(p).toString())
       .sorted()
       .forEach(System.out::println);
}

try (Stream<Path> all = Files.walk(root)) {
    for (Path p : all.sorted(Comparator.reverseOrder()).toList())
        Files.delete(p);
}
System.out.println("лишилося: " + Files.exists(root));
```
```output
README
src/Main.java
src/util/Text.java
лишилося: false
```

Друга половина прикладу корисна сама собою. `Files.delete` видаляє лише *порожню* теку, інакше кидає `DirectoryNotEmptyException`. Зворотне сортування ставить довші шляхи перед коротшими з тим самим початком, отже, вміст теки завжди видалиться раніше за неї.

### Копіювання та переміщення

`Files.copy(from, to)` і `Files.move(from, to)` за замовчуванням відмовляються затирати наявний файл. Хочете затерти, скажіть це: `StandardCopyOption.REPLACE_EXISTING`. А ще є опція `ATOMIC_MOVE`, і на ній тримається один із найважливіших прийомів у роботі з файлами.

Уявіть, що програма зберігає налаштування: відкрила файл (він обнулився), записала половину, і тут сів акумулятор. Старих налаштувань уже немає, нових ще немає. Рятує такий порядок дій: пишемо в *сусідній тимчасовий* файл, а тоді перейменовуємо його поверх старого. Перейменування в межах однієї файлової системи неподільне: інший читач побачить або весь старий вміст, або весь новий, і ніколи суміш.

```java run jvm
import java.io.*;
import java.nio.file.*;

public class Main {
    static void saveSafely(Path target, String text) throws IOException {
        Path temp = Files.createTempFile(target.getParent(), "save", ".tmp");
        try {
            Files.writeString(temp, text);
            Files.move(temp, target,
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    public static void main(String[] args) throws IOException {
        Path dir = Files.createTempDirectory("settings");
        Path file = dir.resolve("app.conf");
        saveSafely(file, "theme=light");
        saveSafely(file, "theme=dark");
        System.out.println(Files.readString(file));
        try (var list = Files.list(dir)) {
            System.out.println("файлів у теці: " + list.count());
        }
        Files.delete(file);
        Files.delete(dir);
    }
}
```
```output
theme=dark
файлів у теці: 1
```

Тимчасовий файл створено в тій самій теці навмисно. Перейменувати файл «через кордон», з однієї файлової системи в іншу, неподільно не можна, і `ATOMIC_MOVE` у такому разі кине `AtomicMoveNotSupportedException`. А щоб пережити й зникнення живлення, перед перейменуванням дані треба ще й виштовхати на пристрій через `force`, про який ішлося в попередньому уроці.

> [!DEEP]
> Прапорці `ATOMIC_MOVE` і `REPLACE_EXISTING` разом виглядають зайвими: за документацією, при `ATOMIC_MOVE` решту опцій не враховують, а чи заміниться наявний файл, залежить від системи. На Linux, Android і macOS це системний виклик `rename`, і він замінює. Другий прапорець тут радше повідомляє намір читачеві коду. Ще одна дрібниця: на Unix-системах `createTempFile` дає доступ до файлу лише власникові, і після перейменування ці права успадкує `target`. Якщо файл мають читати й інші, права доведеться поставити окремо.

## Винятки, які щось пояснюють

Порівняймо два світи на прикладі видалення неіснуючого файлу:

```java run
File old = new File("/немає/такого.txt");
System.out.println("File:  " + old.delete());
try {
    Files.delete(Path.of("/немає/такого.txt"));
} catch (NoSuchFileException e) {
    System.out.println("Files: немає файлу " + e.getFile());
} catch (AccessDeniedException e) {
    System.out.println("Files: немає прав");
}
```
```output
File:  false
Files: немає файлу /немає/такого.txt
```

`NoSuchFileException`, `AccessDeniedException`, `FileAlreadyExistsException`, `DirectoryNotEmptyException` успадковують `FileSystemException`, а той `IOException`. Можна ловити точно, а можна загалом.

## Атрибути: що відомо про файл

Окрім вмісту, файлова система зберігає про файл **атрибути**: розмір, вид (файл, тека, посилання), час останньої зміни. По одному їх віддають методи `Files.size`, `isDirectory`, `getLastModifiedTime`. Якщо треба кілька одразу, `Files.readAttributes` прочитає все за одне звернення, і всі відповіді стосуватимуться однієї миті:

```java run jvm
import java.nio.file.*;
import java.nio.file.attribute.*;
import java.time.Instant;

public class Main {
    public static void main(String[] args) throws Exception {
        Path file = Files.createTempFile("report", ".txt");
        try {
            Files.writeString(file, "звіт");
            Files.setLastModifiedTime(file, FileTime.from(
                    Instant.parse("2026-03-01T10:00:00Z")));

            BasicFileAttributes a = Files.readAttributes(
                    file, BasicFileAttributes.class);
            System.out.println("розмір:  " + a.size());
            System.out.println("тека:    " + a.isDirectory());
            System.out.println("змінено: " + a.lastModifiedTime());
        } finally {
            Files.delete(file);
        }
    }
}
```
```output
розмір:  8
тека:    false
змінено: 2026-03-01T10:00:00Z
```

За часом зміни програми вирішують, чи треба перечитати налаштування або перезібрати проєкт. Але довіряти йому сліпо не варто: як бачите, поставити можна будь-який.

І пам'ятайте, що будь-яка відповідь файлової системи застаріває тієї миті, коли ви її отримали. `Files.exists` повернув `true`, а наступним рядком файлу вже може не бути. Тому не питайте дозволу, а робіть і обробляйте виняток.

## Обхід шляху: коли адресу дає чужа людина

Сервер віддає файли з теки `/srv/data`, а ім'я бере із запиту. Код на один рядок, `base.resolve(name)`, і діра в безпеці на весь диск:

```java run
import java.nio.file.Path;

public class Main {
    static final Path BASE = Path.of("/srv/data");

    static Path naive(String name) {
        return BASE.resolve(name).normalize();
    }

    static Path safe(String name) {
        Path result = BASE.resolve(name).normalize();
        if (!result.startsWith(BASE)) {
            throw new SecurityException("за межами теки: " + name);
        }
        return result;
    }

    public static void main(String[] args) {
        System.out.println(naive("../../etc/passwd"));
        System.out.println(safe("reports/2026.txt"));
        for (String evil : new String[] {
                "../../etc/passwd", "/etc/passwd", "../data-secret/x"}) {
            try {
                System.out.println(safe(evil));
            } catch (SecurityException e) {
                System.out.println(e.getMessage());
            }
        }
    }
}
```
```output
/etc/passwd
/srv/data/reports/2026.txt
за межами теки: ../../etc/passwd
за межами теки: /etc/passwd
за межами теки: ../data-secret/x
```

Атака зветься **обходом шляху** (path traversal). Захист складається з трьох кроків, і порядок важливий: доєднати, *нормалізувати*, і аж тоді перевірити, що результат усе ще всередині бази. Перевіряти ім'я на наявність `..` недостатньо, бо абсолютний шлях пройде й без крапок. Третій випадок показує, чому перевірка саме на `Path`: як рядок, `/srv/data-secret/x` починається з `/srv/data`.

Та сама помилка трапляється при розпакуванні архівів: імена файлів усередині ZIP теж пише чужа людина, і запис `../../.bashrc` там цілком можливий. Для неї навіть є окрема назва, Zip Slip.

> [!NOTE]
> `normalize` працює на папері й нічого не знає про символьні посилання. Якщо зловмисник може створювати файли в самій теці, він покладе туди посилання назовні. Тоді потрібен `toRealPath()`, який іде на диск і розгортає посилання, але вимагає, щоб файл існував.

:::quiz
Розробник захистився так: `if (name.contains("..")) reject();`, а далі `base.resolve(name)`. Чи достатньо цього?
- [ ] Так, без `..` вийти з теки неможливо
- [x] Ні, абсолютний шлях на зразок `/etc/passwd` пройде перевірку й замінить базу
- [ ] Ні, бо `resolve` не вміє працювати з рядками користувача
- [ ] Так, але тільки якщо `base` абсолютний
! `resolve` з абсолютним аргументом повертає сам аргумент. До того ж така перевірка відкине невинне ім'я `звіт..txt`. Надійніше перевіряти *результат*: нормалізувати й спитати `startsWith(base)`.
:::

:::exercise Прибирання за розширенням
Допишіть метод `sizeByExtension(Path root)`. Він обходить теку разом із вкладеними й повертає `Map`, де ключ це розширення файлу (частина імені після останньої крапки), а значення це сумарний розмір таких файлів у байтах. Файли без крапки в імені рахуйте під ключем `-`. Ключі мають іти за абеткою.

@hint Стрім із `Files.walk` треба закрити через `try (...)`.
@hint `TreeMap` тримає ключі впорядкованими, а `map.merge(key, size, Long::sum)` додає.
@hint Якщо обходити циклом `for (Path p : (Iterable<Path>) stream::iterator)`, `Files.size` не вимагатиме `try` усередині лямбди.

```java starter jvm
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.stream.*;

public class Main {
    static Map<String, Long> sizeByExtension(Path root)
            throws IOException {
        Map<String, Long> result = new TreeMap<>();
        // TODO
        return result;
    }

    public static void main(String[] args) throws IOException {
        Path root = Files.createTempDirectory("sizes");
        Files.createDirectories(root.resolve("a/b.d"));
        Files.write(root.resolve("one.txt"), new byte[10]);
        Files.write(root.resolve("a/two.txt"), new byte[5]);
        Files.write(root.resolve("a/b.d/pic.old.png"), new byte[300]);
        Files.write(root.resolve("a/Makefile"), new byte[7]);
        sizeByExtension(root).forEach((ext, size) ->
                System.out.println(ext + " " + size));
        try (Stream<Path> all = Files.walk(root)) {
            for (Path p : all.sorted(Comparator.reverseOrder()).toList())
                Files.delete(p);
        }
    }
}
```
```java solution jvm
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.stream.*;

public class Main {
    static Map<String, Long> sizeByExtension(Path root)
            throws IOException {
        Map<String, Long> result = new TreeMap<>();
        try (Stream<Path> all = Files.walk(root)) {
            for (Path p : (Iterable<Path>) all::iterator) {
                if (!Files.isRegularFile(p)) continue;
                String name = p.getFileName().toString();
                int dot = name.lastIndexOf('.');
                String ext = dot < 0 ? "-" : name.substring(dot + 1);
                result.merge(ext, Files.size(p), Long::sum);
            }
        }
        return result;
    }

    public static void main(String[] args) throws IOException {
        Path root = Files.createTempDirectory("sizes");
        Files.createDirectories(root.resolve("a/b.d"));
        Files.write(root.resolve("one.txt"), new byte[10]);
        Files.write(root.resolve("a/two.txt"), new byte[5]);
        Files.write(root.resolve("a/b.d/pic.old.png"), new byte[300]);
        Files.write(root.resolve("a/Makefile"), new byte[7]);
        sizeByExtension(root).forEach((ext, size) ->
                System.out.println(ext + " " + size));
        try (Stream<Path> all = Files.walk(root)) {
            for (Path p : all.sorted(Comparator.reverseOrder()).toList())
                Files.delete(p);
        }
    }
}
```
```output
- 7
png 300
txt 15
```
:::

## Підсумок

- `Path` описує адресу й не торкається диска, `Files` виконує дії та пояснює невдачі винятками.
- Шляхи складають через `resolve`; абсолютний аргумент замінює базу цілком.
- Стріми `lines`, `list` і `walk` тримають ресурс, тому їх закривають.
- Надійне збереження: тимчасовий файл поряд, потім `move` з `ATOMIC_MOVE`.
- Шлях від чужої людини доєднуйте, нормалізуйте й перевіряйте через `startsWith` саме на `Path`.

Потоки читають файл від початку до кінця, а базі даних треба стрибнути одразу в середину й змінити чотири байти. Для цього існують канали та буфери.
