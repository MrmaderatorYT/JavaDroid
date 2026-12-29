# Пакети, classpath і JAR

Ви написали програму, вона працює, і приятель просить: «Скинь і мені». А що, власне, скидати? У теці проєкту лежить сорок файлів `.class`, розкладених по вкладених теках. Перейменуєте одну теку, і програма перестане запускатися, хоча жодного байта в класах ви не змінили.

Щоб відповісти, треба зрозуміти дві речі: за яким правилом JVM знаходить потрібний клас і як зібрати всю цю купу файлів в один. Перше називається *classpath*, друге — *JAR*. Кожна ідея окремо проста, але на їхньому стику живуть помилки, через які люди втрачають цілі дні. Їх ми теж розберемо.

## Ім'я класу — це адреса

З розділу про інкапсуляцію ви пам'ятаєте, що пакет дає класові прізвище: `ua.clinic.util.Text`. Для JVM це прізвище ще й маршрут. Завантажувач бере повне ім'я, замінює крапки на скісні риски, дописує `.class` і йде шукати такий файл:

```text
ua.clinic.util.Text
        │  крапки → риски, плюс .class
        ▼
ua/clinic/util/Text.class
```

Шукає він не по всьому диску, а в кількох місцях, які ви назвали заздалегідь. Перелік цих місць і є **classpath**. Кожен його елемент — це корінь, від якого відлічують маршрут: або тека, або архів JAR.

Перевіримо правило. Запитаймо в завантажувача файл за складеним уручну маршрутом і подивимося, що лежить на його початку:

```java run jvm
import java.io.*;

public class Main {
    static class Pharmacy { }

    static void find(String className) throws IOException {
        String path = className.replace('.', '/') + ".class";
        ClassLoader loader = Main.class.getClassLoader();
        try (InputStream in = loader.getResourceAsStream(path)) {
            if (in == null) {
                System.out.println(path + " -> немає");
                return;
            }
            int magic = new DataInputStream(in).readInt();
            System.out.println(path + " -> "
                    + Integer.toHexString(magic));
        }
    }

    public static void main(String[] args) throws IOException {
        find(Pharmacy.class.getName());
        find("java.util.ArrayList");
        find("ua.clinic.util.Text");
    }
}
```
```output
Main$Pharmacy.class -> cafebabe
java/util/ArrayList.class -> cafebabe
ua/clinic/util/Text.class -> немає
```

Знайомий підпис `cafebabe` стоїть на початку кожного файла класу. А третій рядок — це майбутній `ClassNotFoundException`: маршрут правильний, просто за жодним коренем такого файла немає.

## Проєкт із двох пакетів

Ось маленька програма, розкладена як годиться: окремо вихідні тексти, окремо результат компіляції.

```text
проєкт/
├── src/
│   ├── ua/clinic/Main.java
│   └── ua/clinic/util/Text.java
└── out/                          ← сюди пише javac
    ├── ua/clinic/Main.class
    └── ua/clinic/util/Text.class
```

Збираємо й запускаємо з теки `проєкт`:

```text
$ javac -d out src/ua/clinic/Main.java \
               src/ua/clinic/util/Text.java
$ java -cp out ua.clinic.Main
Вітаємо, Оксана
```

Параметр `-d` каже, від якого кореня розкласти класи по теках пакетів. Параметр `-cp` (він же `-classpath`) називає корінь для пошуку. Зверніть увагу на останнє слово: `ua.clinic.Main` — це *ім'я класу*, а не шлях до файла. Тому там крапки і немає `.class`.

Зайдімо тепер «ближче» до класу, просто в його теку, і спробуймо запустити звідти:

```text
$ cd out/ua/clinic
$ java Main
Error: Could not find or load main class Main
Caused by: java.lang.NoClassDefFoundError: Main
        (wrong name: ua/clinic/Main)
$ java Main.class
Error: Could not find or load main class Main.class
Caused by: java.lang.ClassNotFoundException: Main.class
```

Це дві найчастіші помилки новачка в терміналі, і тепер вони читаються легко. У першому випадку JVM знайшла файл `Main.class` від поточної теки, відкрила його, а всередині записано інше ім'я: `ua/clinic/Main`. Не той, кого кликали. У другому крапка в `Main.class` перетворилася на риску, і JVM шукала файл `Main/class.class`.

Якщо `-cp` не вказати, JVM візьме змінну середовища `CLASSPATH`, а коли й тієї немає, то поточну теку. Змінну краще не чіпати взагалі: вона діє на всі програми одразу, і одне забуте значення в ній ламає те, чого ви не торкалися.

:::quiz
Файл лежить у `/home/olia/app/out/ua/shop/Cart.class`, клас оголошено в пакеті `ua.shop`. Яка команда запустить його?
- [ ] `java -cp /home/olia/app/out/ua/shop Cart`
- [ ] `java /home/olia/app/out/ua/shop/Cart.class`
- [x] `java -cp /home/olia/app/out ua.shop.Cart`
- [ ] `java -cp /home/olia/app ua.shop.Cart`
! Корінь має бути рівно там, де починаються теки пакета, тобто `out`. У першому варіанті корінь заглибокий: файл знайдеться, але JVM побачить у ньому інше ім'я. В останньому замілкий: шукатимуть `app/ua/shop/Cart.class`, а такого файла немає.
:::

## Кілька коренів і право першого

Справжня програма рідко живе сама. Поруч лежать бібліотеки, і кожну треба дописати в classpath:

```text
java -cp out:lib/gson.jar:lib/slf4j.jar ua.clinic.Main
```

У Linux, macOS та Android корені розділяє двокрапка, у Windows — крапка з комою, бо двокрапка там зайнята назвою диска. Запис `lib/*` означає «всі JAR із теки `lib`», саме архіви й лише на одному рівні. У лапки його беруть, щоб зірочку не розгорнула сама оболонка.

Порядок має значення. Завантажувач перевіряє корені зліва направо й бере *перший* знайдений файл. Чи є ще такий самий далі, він не з'ясовує і нікому не розповідає. Влаштуймо це власноруч. Дві теки містять ресурс з однаковим шляхом, а `URLClassLoader` отримує їх як classpath:

```java run jvm
import java.net.*;
import java.nio.file.*;
import java.util.*;

public class Main {
    static Path root(String version) throws Exception {
        Path dir = Files.createTempDirectory("lib");
        Files.writeString(dir.resolve("version.txt"), version);
        return dir;
    }

    static void show(Path... roots) throws Exception {
        URL[] urls = new URL[roots.length];
        for (int i = 0; i < urls.length; i++) {
            urls[i] = roots[i].toUri().toURL();
        }
        try (var loader = new URLClassLoader(urls)) {
            URL found = loader.getResource("version.txt");
            int all = Collections.list(
                    loader.getResources("version.txt")).size();
            System.out.println("узято " + Files.readString(
                    Path.of(found.toURI())) + ", а всього їх " + all);
        }
    }

    public static void main(String[] args) throws Exception {
        Path old = root("1.2");
        Path fresh = root("2.0");
        show(old, fresh);
        show(fresh, old);
        for (Path dir : List.of(old, fresh)) {
            Files.delete(dir.resolve("version.txt"));
            Files.delete(dir);
        }
    }
}
```
```output
узято 1.2, а всього їх 2
узято 2.0, а всього їх 2
```

Той самий набір файлів, інший порядок, інша поведінка. Запам'ятайте цю картину, вона ще повернеться під страшнішою назвою.

## JAR: звичайний ZIP із запискою

Носити з собою дерево тек незручно, тож у Java 1.1 додали **JAR** (Java ARchive). Нового формату ніхто не вигадував, узяли ZIP. Усередині ті самі маршрути від кореня, а ще файл-записка `META-INF/MANIFEST.MF`, **маніфест**:

```text
$ jar --create --file clinic.jar \
      --main-class ua.clinic.Main -C out .
$ jar --list --file clinic.jar
META-INF/
META-INF/MANIFEST.MF
ua/
ua/clinic/
ua/clinic/Main.class
ua/clinic/util/
ua/clinic/util/Text.class
$ java -jar clinic.jar
Вітаємо, Оксана
```

Ось і відповідь приятелеві: скидаємо один файл `clinic.jar`. Імені головного класу він не вводить, бо воно записане в маніфесті, у рядку `Main-Class`. Якщо рядка немає, JVM скаже `no main manifest attribute, in clinic.jar`.

Щоб переконатися, що магії немає, складемо JAR самотужки, просто в пам'яті, а тоді прочитаємо назад:

```java run
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.jar.*;

public class Main {
    static byte[] build() throws IOException {
        Manifest manifest = new Manifest();
        Attributes main = manifest.getMainAttributes();
        main.put(Attributes.Name.MANIFEST_VERSION, "1.0");
        main.put(Attributes.Name.MAIN_CLASS, "ua.clinic.Main");

        var bytes = new ByteArrayOutputStream();
        try (var jar = new JarOutputStream(bytes, manifest)) {
            jar.putNextEntry(new JarEntry("ua/clinic/rooms.txt"));
            jar.write("12, 14, 15".getBytes(StandardCharsets.UTF_8));
            jar.closeEntry();
        }
        return bytes.toByteArray();
    }

    public static void main(String[] args) throws IOException {
        byte[] file = build();
        System.out.println("перші літери: "
                + (char) file[0] + (char) file[1]);

        try (var jar = new JarInputStream(
                new ByteArrayInputStream(file))) {
            System.out.println("Main-Class: " + jar.getManifest()
                    .getMainAttributes().getValue("Main-Class"));
            JarEntry entry;
            while ((entry = jar.getNextJarEntry()) != null) {
                String text = new String(jar.readAllBytes(),
                        StandardCharsets.UTF_8);
                System.out.println(entry.getName() + ": " + text);
            }
        }
    }
}
```
```output
перші літери: PK
Main-Class: ua.clinic.Main
ua/clinic/rooms.txt: 12, 14, 15
```

`PK` — ініціали Філа Каца, автора формату ZIP. З них починається кожен `.zip`, `.jar`, `.docx` і навіть `.apk` застосунку, у якому ви це читаєте.

Маніфест має власний примхливий характер. Перевірте, що станеться, якщо забути один рядок:

```java run
import java.io.*;
import java.util.jar.*;

public class Main {
    static void print(Manifest m) throws IOException {
        var out = new ByteArrayOutputStream();
        m.write(out);
        String text = out.toString("UTF-8").strip();
        System.out.println(text.isEmpty() ? "(порожньо)" : text);
        System.out.println("--");
    }

    public static void main(String[] args) throws IOException {
        Manifest m = new Manifest();
        m.getMainAttributes().put(Attributes.Name.MAIN_CLASS,
                "ua.clinic.Main");
        print(m);
        m.getMainAttributes().put(Attributes.Name.MANIFEST_VERSION,
                "1.0");
        print(m);
    }
}
```
```output
(порожньо)
--
Manifest-Version: 1.0
Main-Class: ua.clinic.Main
--
```

Без версії маніфест мовчки записує порожнечу. Є й інші дивацтва: рядок не може бути довшим за 72 байти, довший переносять на наступний, почавши його з пробілу, а останній рядок мусить закінчуватися переведенням, інакше його можуть проігнорувати. Тому маніфест не пишуть руками, а довіряють інструментові.

> [!WARNING]
> Запуск `java -jar app.jar` **ігнорує** `-cp` і змінну `CLASSPATH`. Увесь classpath складається з самого архіву та того, що названо в його маніфесті атрибутом `Class-Path`. Команда `java -cp lib.jar -jar app.jar` виглядає розумно, а впаде з `NoClassDefFoundError`.

> [!DEEP]
> Зміст архіву в ZIP лежить у *кінці* файла. Завдяки цьому завантажувач читає його раз, а тоді стрибає одразу до потрібного класу, не перебираючи решту. З цього ж випливає кумедний трюк: перед архівом можна дописати що завгодно, скажімо, сценарій оболонки, і файл лишиться і сценарієм, і справним JAR. А якщо маніфест містить `Multi-Release: true`, то класи з `META-INF/versions/17/` замінять звичайні на Java 17 і новіших, і одна бібліотека зможе використати свіжі можливості, не покинувши старих користувачів.

:::quiz
Ви перейменували `clinic.jar` на `clinic.zip` і запустили `java -cp clinic.zip ua.clinic.Main`. Що станеться?
- [ ] JVM відмовиться: розширення має бути `.jar`
- [ ] Програма запуститься, але без маніфесту
- [x] Програма запуститься як завжди
- [ ] `java` спершу розпакує архів у тимчасову теку
! JAR і є ZIP, а в classpath дозволено будь-який архів цього формату. Маніфест нікуди не подівся, просто головний клас ви цього разу назвали самі. Розпаковувати теж нічого: завантажувач читає класи прямо з архіву. А от маска `lib/*` звертає увагу саме на розширення `.jar`.
:::

## Fat jar: усе в одному

З бібліотеками історія повторюється: приятелеві знову треба кілька файлів і довгий рядок `-cp`. Покласти `gson.jar` *всередину* `clinic.jar` не допоможе, стандартний завантажувач не заглядає в архіви, вкладені в архіви.

Тому роблять **fat jar** (або uber jar): розпаковують усі бібліотеки й складають їхні класи разом зі своїми в один архів. У Maven цим займається плагін Shade, у Gradle — Shadow. Spring Boot пішов іншим шляхом: кладе архіви цілими й додає власний завантажувач, який уміє читати вкладене.

Склеювання має тонкі місця.

- **Однакові шляхи.** Дві бібліотеки мають файл `META-INF/services/…` з тим самим іменем, а в архіві місце одне. Переможе хтось один, і частина можливостей тихо зникне. Такі файли треба зливати, для цього в плагінах є окреме налаштування.
- **Підписи.** Якщо бібліотека була підписана, у fat jar потраплять файли `META-INF/*.SF`, але решта вмісту їм уже не відповідає. JVM відмовиться його завантажувати: `SecurityException: Invalid signature file digest for Manifest main attributes`. Підписи при склеюванні викидають.
- **Дві версії одного класу.** Про це далі.

## JAR hell

Уявіть: ваш проєкт бере бібліотеку для звітів і бібліотеку для пошти. Перша зібрана з `text-utils` версії 1, друга — з версії 2. На classpath опиняються обидві:

```text
classpath:  звіти.jar : text-1.jar : пошта.jar : text-2.jar
                          │                        │
              Text.class (є trim)      Text.class (є trim, wrap)
                          ▲                        ▲
                     беруть цей             цей не прочитає ніхто
```

Компілятор задоволений, програма стартує, звіти друкуються. А за тиждень хтось уперше надсилає листа, і бібліотека пошти кличе метод `wrap`, якого у версії 1 ще не було. `NoSuchMethodError`, про який ми говорили в розділі про помилки зв'язування. Поміняєте архіви місцями, і лист піде, зате може зламатися звіт. Це й називають **JAR hell**, і корінь лиха ви вже бачили у прикладі з `version.txt`: перший знайдений перемагає, а про другого ніхто не попередить.

Коли підозрюєте таке, не гадайте, а спитайте в самого класу, звідки він родом. Складемо справжній JAR з одним класом, завантажимо його звідти й запитаємо:

```java run jvm
import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.util.jar.*;

public class Main {
    public static class Text {
        public String toString() { return "я з архіву"; }
    }

    static String origin(Class<?> type) {
        var source = type.getProtectionDomain().getCodeSource();
        if (source == null) return "сама JVM";
        String path = source.getLocation().getPath();
        return path.endsWith(".jar") ? "архів JAR" : "тека або інше";
    }

    public static void main(String[] args) throws Exception {
        Path file = Files.createTempFile("text", ".jar");
        String entry = Text.class.getName() + ".class";
        try (var jar = new JarOutputStream(
                     Files.newOutputStream(file));
             InputStream in = Main.class.getClassLoader()
                     .getResourceAsStream(entry)) {
            jar.putNextEntry(new JarEntry(entry));
            in.transferTo(jar);
        }

        URL[] urls = { file.toUri().toURL() };
        ClassLoader jdkOnly = ClassLoader.getPlatformClassLoader();
        try (var loader = new URLClassLoader(urls, jdkOnly)) {
            Class<?> type = loader.loadClass("Main$Text");
            System.out.println(
                    type.getDeclaredConstructor().newInstance());
            System.out.println("Text:   " + origin(type));
            System.out.println("String: " + origin(String.class));
        }
        Files.delete(file);
    }
}
```
```output
я з архіву
Text:   архів JAR
String: сама JVM
```

Батьком нового завантажувача ми зробили платформний, який не знає наших класів. Інакше він за правилом делегування віддав би `Text` з теки, і до архіву справа не дійшла б.

У своїй програмі досить одного рядка: `System.out.println(Text.class.getProtectionDomain().getCodeSource().getLocation());`. Він надрукує точний шлях, і винуватця видно одразу. А параметр `-Xlog:class+load` змусить JVM розповісти про кожен завантажений клас і його джерело.

Лікують JAR hell здебільшого не руками. Систему збирання просять стежити, щоб кожна бібліотека була в одній версії, про це урок про Maven і Gradle. Останній засіб, коли версії справді несумісні, — *shading*: при складанні fat jar чужий пакет перейменовують, наприклад на `ua.clinic.shaded.text`, і копії більше не зустрічаються.

> [!NOTE]
> На Android файлів `.class` у готовому застосунку немає. Збірка бере всі класи та бібліотеки, D8 перетворює їх на `classes.dex`, а той разом із ресурсами їде в APK. Клас із таким самим іменем двічі туди не запишеш, тож JAR hell тут ловиться ще під час збирання, помилкою `Duplicate class`. Незручно, зате чесно. JavaDroid для звичайного запуску робить те саме, а в режимі Java SE передає HotSpot справжній classpath.

:::quiz
У classpath спершу стоїть `log-1.0.jar`, потім `log-2.0.jar`. Обидва містять клас `ua.log.Log`, а клас `ua.log.Json` є лише у версії 2.0. Програма використовує обидва. Що вона отримає?
- [ ] Обидва класи з 2.0, бо JVM обирає новішу версію
- [ ] Помилку на старті через дублікат `ua.log.Log`
- [x] `Log` з архіву 1.0, а `Json` з архіву 2.0
- [ ] Обидва класи з 1.0, а отже `NoClassDefFoundError` для `Json`
! Пошук іде окремо для кожного класу. `Log` знайшовся в першому архіві, `Json` там немає, тож береться з другого. Програма працює на суміші двох версій, якої ніхто ніколи не тестував. Номерів версій JVM не розуміє: для неї це просто частина назви файла.
:::

:::exercise Детектор пекла
Напишіть метод `duplicates`, який отримує впорядковану мапу «назва архіву → його вміст» і друкує класи, що трапляються більш ніж в одному архіві. Для кожного такого класу надрукуйте його повне ім'я з крапками, двокрапку з пробілом і назви архівів через ` > ` у порядку classpath. Класи впорядкуйте за абеткою. Записи, які не закінчуються на `.class`, пропускайте.

@hint Прочитати імена записів допоможе `JarInputStream` і `getNextJarEntry()`.
@hint Збирайте в `TreeMap<String, List<String>>`: ключ — клас, значення — архіви. `computeIfAbsent` створить список.
@hint Ім'я класу — це шлях без останніх шести символів, у якому `/` замінено на `.`.

```java starter
import java.io.*;
import java.util.*;
import java.util.jar.*;

public class Main {
    static void duplicates(Map<String, byte[]> classpath)
            throws IOException {
        // TODO
    }

    static byte[] jar(String... names) throws IOException {
        var bytes = new ByteArrayOutputStream();
        try (var jar = new JarOutputStream(bytes)) {
            for (String name : names) {
                jar.putNextEntry(new JarEntry(name));
                jar.closeEntry();
            }
        }
        return bytes.toByteArray();
    }

    public static void main(String[] args) throws IOException {
        Map<String, byte[]> classpath = new LinkedHashMap<>();
        classpath.put("text-1.jar", jar("ua/text/Text.class",
                "ua/text/Pad.class", "LICENSE"));
        classpath.put("mail.jar", jar("ua/mail/Mail.class",
                "LICENSE"));
        classpath.put("text-2.jar", jar("ua/text/Wrap.class",
                "ua/text/Text.class", "ua/text/Pad.class"));
        duplicates(classpath);
    }
}
```
```java solution
import java.io.*;
import java.util.*;
import java.util.jar.*;

public class Main {
    static void duplicates(Map<String, byte[]> classpath)
            throws IOException {
        Map<String, List<String>> owners = new TreeMap<>();
        for (var archive : classpath.entrySet()) {
            try (var in = new JarInputStream(
                    new ByteArrayInputStream(archive.getValue()))) {
                JarEntry entry;
                while ((entry = in.getNextJarEntry()) != null) {
                    String name = entry.getName();
                    if (!name.endsWith(".class")) continue;
                    String type = name.substring(0, name.length() - 6)
                            .replace('/', '.');
                    owners.computeIfAbsent(type, k -> new ArrayList<>())
                            .add(archive.getKey());
                }
            }
        }
        owners.forEach((type, jars) -> {
            if (jars.size() > 1) {
                System.out.println(type + ": "
                        + String.join(" > ", jars));
            }
        });
    }

    static byte[] jar(String... names) throws IOException {
        var bytes = new ByteArrayOutputStream();
        try (var jar = new JarOutputStream(bytes)) {
            for (String name : names) {
                jar.putNextEntry(new JarEntry(name));
                jar.closeEntry();
            }
        }
        return bytes.toByteArray();
    }

    public static void main(String[] args) throws IOException {
        Map<String, byte[]> classpath = new LinkedHashMap<>();
        classpath.put("text-1.jar", jar("ua/text/Text.class",
                "ua/text/Pad.class", "LICENSE"));
        classpath.put("mail.jar", jar("ua/mail/Mail.class",
                "LICENSE"));
        classpath.put("text-2.jar", jar("ua/text/Wrap.class",
                "ua/text/Text.class", "ua/text/Pad.class"));
        duplicates(classpath);
    }
}
```
```output
ua.text.Pad: text-1.jar > text-2.jar
ua.text.Text: text-1.jar > text-2.jar
```
:::

## Підсумок

- Повне ім'я класу перетворюється на шлях файла, а classpath — це перелік коренів, від яких цей шлях відлічують.
- Корені переглядають по черзі, і перемагає перший знайдений клас. Про решту JVM мовчить.
- JAR — це ZIP із класами й маніфестом. `Main-Class` дозволяє запускати його через `java -jar`, а `-cp` при цьому не діє.
- Fat jar зручний для доставки, але вимагає обережно зливати однакові файли й викидати підписи.
- JAR hell — це дві версії одного класу на classpath. `getCodeSource()` покаже, звідки взято ту, що працює.

Classpath нічого не знає про версії, межі та залежності, для нього все навколо — одна купа класів. У Java 9 з'явився механізм, який намагається навести тут лад, і саме до нього ми зараз перейдемо.
