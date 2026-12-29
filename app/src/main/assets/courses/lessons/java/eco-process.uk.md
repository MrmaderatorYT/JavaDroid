# Процеси, середовище та системні властивості

Досі ми писали програми так, ніби вони існують самі по собі. Насправді хтось їх запустив, хтось чекає, чим вони скінчать, і весь цей час вони сидять усередині операційної системи поруч із сотнями інших. Запитаймо в програми, що вона знає про себе:

```java run jvm
public class Main {
    public static void main(String[] args) {
        ProcessHandle me = ProcessHandle.current();
        System.out.println("мій номер:   " + me.pid());
        System.out.println("мій батько:  " + me.parent()
                .map(p -> "" + p.pid()).orElse("невідомий"));
        System.out.println("усіх видно:  "
                + ProcessHandle.allProcesses().count());
        Runtime rt = Runtime.getRuntime();
        System.out.println("процесорів:  " + rt.availableProcessors());
        System.out.println("купа, межа:  "
                + rt.maxMemory() / (1 << 20) + " МБ");
    }
}
```
```output any
мій номер:   18342
мій батько:  877
усіх видно:  3
процесорів:  8
купа, межа:  247 МБ
```

Кожен **процес** має номер (PID), батька, який його створив, і власну пам'ять, куди інші не зазирнуть. З розділу про потоки ви пам'ятаєте: потоки ділять одну пам'ять, а процеси — ні. Тому розмовляють вони іншими засобами: через параметри запуску, змінні середовища, потоки вводу-виводу й код завершення. Пройдімо ними по черзі, від народження процесу до смерті.

## Що передали при народженні

Той самий сервер у вас на столі слухає порт 8080, а на справжній машині 80, і база там інша. Перезбирати програму заради цього безглуздо, тож налаштування приходять ззовні. Є три дороги.

**Аргументи** — той самий `String[] args`. Годяться для того, що людина вводить щоразу: імена файлів, режим роботи.

**Змінні середовища** (environment variables) — таблиця рядків, яку кожен процес успадковує від батька. Читає їх `System.getenv("PATH")`, і якщо змінної немає, повертає `null`. Змінити їх для себе не можна, лише для дітей.

**Системні властивості** (system properties) — така сама таблиця, але всередині JVM. Частину заповнює сама машина, а свої додають прапорцем `-D`: `java -Dserver.port=9000 -jar app.jar`. Прапорець має стояти *перед* `-jar`, інакше він стане звичайним аргументом програми.

```java run jvm
for (String name : List.of("java.version", "java.vm.name",
        "os.name", "os.arch", "user.dir", "file.separator")) {
    System.out.println(name + " = " + System.getProperty(name));
}
System.out.println("PATH є: " + (System.getenv("PATH") != null));
```
```output any
java.version = 21.0.1
java.vm.name = OpenJDK 64-Bit Server VM
os.name = Linux
os.arch = aarch64
user.dir = /data/user/0/com.ccs.javadroid/files/javase
file.separator = /
PATH є: true
```

`user.dir` — це **робоча тека**. Від неї відлічують усі відносні шляхи, і залежить вона від того, *звідки* запустили програму, а не де лежить JAR. Ось чому `new File("config.txt")` знаходить файл у вас і не знаходить у колеги.

### Хто головніший

Зазвичай домовляються так: властивість із командного рядка сильніша за змінну середовища, а та сильніша за значення в коді. Напишемо це раз і будемо користуватися:

```java run jvm
public class Main {
    static String setting(String name, String fallback) {
        String fromProperty = System.getProperty(name);
        if (fromProperty != null) return fromProperty;
        // clinic.db.url -> CLINIC_DB_URL
        String env = System.getenv(name.replace('.', '_')
                .toUpperCase(java.util.Locale.ROOT));
        return env != null ? env : fallback;
    }

    static int port() {
        String text = setting("clinic.port", "8080");
        try {
            int port = Integer.parseInt(text);
            if (port >= 0 && port <= 65_535) return port;
        } catch (NumberFormatException e) {
            // повідомимо нижче, разом з іншими поганими значеннями
        }
        throw new IllegalStateException("clinic.port має бути"
                + " числом 0..65535, а не '" + text + "'");
    }

    public static void main(String[] args) {
        System.out.println(port());
        System.setProperty("clinic.port", "9000");  // ніби -D
        System.out.println(port());
        System.setProperty("clinic.port", "дев'ять");
        try {
            port();
        } catch (IllegalStateException e) {
            System.out.println(e.getMessage());
        }
    }
}
```
```output
8080
9000
clinic.port має бути числом 0..65535, а не 'дев'ять'
```

Повідомлення називає параметр, дозволені значення й те, що прийшло. Перевіряйте всі налаштування *на старті*. Програма, яка чемно відмовилася запускатися, краща за ту, що впаде вночі, вперше звернувшись до бази.

> [!WARNING]
> У JDK є три методи з оманливими назвами. `Integer.getInteger("8080")` не перетворює рядок на число, а шукає системну *властивість* з іменем `8080` і повертає `null`. Так само поводяться `Long.getLong` і `Boolean.getBoolean("true")`: останній майже завжди скаже `false`. Для перетворення є `parseInt`, `parseLong` і `parseBoolean`.

Де ж тримати паролі? Не в аргументах: у більшості систем рядок запуску будь-якого процесу бачить кожен користувач командою `ps`. Змінні середовища захищені краще, їх прочитає лише той самий користувач. Проте вони передаються всім дітям і легко опиняються в журналі, якщо хтось надрукує `System.getenv()` цілком. Найнадійніше — окреме сховище секретів або файл, доступний тільки вашій програмі.

:::quiz
Програму запустили як `java -jar app.jar -Dclinic.port=9000`. Що поверне `System.getProperty("clinic.port")`?
- [ ] `"9000"`
- [x] `null`, а в `args[0]` лежить `-Dclinic.port=9000`
- [ ] Число 9000
- [ ] JVM не запуститься через невідомий параметр
! Усе, що після `-jar app.jar`, належить уже програмі, а не машині. Для JVM прапорець мав стояти раніше: `java -Dclinic.port=9000 -jar app.jar`. Помилка тиха: сервер просто відкриє типовий порт. А властивості завжди рядки, числом вони не бувають.
:::

## Запустити іншу програму

Іноді потрібну роботу вже вміє хтось інший: `git`, `ffmpeg`, `tar`. Щоб запустити чужу програму, є `ProcessBuilder`. У ньому задають команду, теку, середовище й куди спрямувати вивід:

```java run jvm
import java.io.*;
import java.nio.file.*;
import java.util.concurrent.TimeUnit;

public class Main {
    static String run(String... command)
            throws IOException, InterruptedException {
        Path out = Files.createTempFile("out", ".txt");
        try {
            var builder = new ProcessBuilder(command);
            builder.redirectErrorStream(true);      // помилки туди ж
            builder.redirectOutput(out.toFile());
            builder.environment().put("CLINIC", "Подільська");

            Process process = builder.start();
            process.getOutputStream().close();      // вводу не буде
            if (!process.waitFor(5, TimeUnit.SECONDS)) {
                process.destroyForcibly().waitFor();
                return "не дочекалися";
            }
            return "код " + process.exitValue() + ": "
                    + Files.readString(out).strip();
        } finally {
            Files.delete(out);
        }
    }

    public static void main(String[] args) throws Exception {
        try {
            System.out.println(run("echo", "привіт", "* і $CLINIC"));
            System.out.println(run("sh", "-c", "echo $CLINIC; exit 3"));
            System.out.println(run("sh", "-c", "exit 300"));
            System.out.println(run("немає-такої-програми"));
        } catch (IOException e) {
            System.out.println("не запустилося");
        }
    }
}
```
```output any
код 0: привіт * і $CLINIC
код 3: Подільська
код 44: 
не запустилося
```

Вивід позначено як приблизний, бо в іншій системі команд може не бути, у Windows, скажімо, немає `sh`. Розберімо побачене.

У першому рядку зірочка й `$CLINIC` лишилися буквальними. `ProcessBuilder` передає слова програмі *як є*. Підставляти змінні, розгортати `*`, розуміти `|` і `>` вміє не операційна система, а **оболонка** (shell), і в другому рядку ми покликали саме її.

### Пастка: труба, яку ніхто не читає

Чому вивід пішов у файл, а не прочитаний просто з `process.getInputStream()`? Між процесами лежить канал (pipe) з невеликим буфером, у Linux зазвичай 64 КБ. Ось код, який чудово працює на малих виводах:

```java
Process process = builder.start();
process.waitFor();                       // спершу дочекаюсь
byte[] all = process.getInputStream()    // а потім прочитаю
        .readAllBytes();
```

Щойно дитина напише більше, ніж уміщує буфер, вона зупиниться й чекатиме, поки хтось звільнить місце. А батько чекає, доки дитина скінчить. Справжній дедлок, тільки між процесами:

```text
 батько:  waitFor() ───── чекає, поки дитина завершиться ──▶ …
                                ▲
 дитина:  write() ─[ буфер повний ]─ чекає, поки прочитають ─▶ …
```

Те саме станеться, якщо читати лише звичайний вивід, а помилок накопичиться повен буфер. Ліків три: спрямувати вивід у файл, як ми; злити обидва потоки через `redirectErrorStream(true)` і читати *до* `waitFor`; або сказати `builder.inheritIO()`, і дитина писатиме прямо туди, куди пишете ви.

І завжди ставте межу часу. Чужа програма може чекати на відповідь від користувача, якого немає.

## Останнє слово: код завершення

Процес, помираючи, лишає одне число. **Нуль** означає успіх, будь-що інше — невдачу, а яку саме, вирішує автор. На це число спираються всі сценарії та системи збирання: `gradle test && ./deploy.sh` не викотить нічого, якщо тести повернули не нуль.

У Unix-системах від коду лишається тільки молодший байт, тому `exit 300` перетворився на 300 − 256 = 44. Тримайтеся чисел від 0 до 125. Більші мають звичний сенс: 137 = 128 + 9 означає, що процес убито сигналом 9 (на сервері часто через брак пам'яті), 143 = 128 + 15 — що його ввічливо попросили завершитися.

JVM повертає 0, коли `main` скінчився нормально, і 1, коли з нього вилетів виняток. Інше число задає `System.exit(code)`. Він *не повертається*, і тому поводиться не так, як звикли:

```java run jvm
public class Main {
    public static void main(String[] args) {
        Runtime.getRuntime().addShutdownHook(new Thread(() ->
                System.out.println("гачок: зберігаю чернетку")));
        try {
            System.out.println("працюю");
            System.exit(0);
        } finally {
            System.out.println("finally");
        }
    }
}
```
```output
працюю
гачок: зберігаю чернетку
```

Блок `finally` не виконався! Стек не розкручувався, машина просто зупинилася. Натомість спрацював **гачок завершення** (shutdown hook) — потік, який ви лишили JVM «на чорний день». Вона запускає всі гачки, коли скінчився останній не-daemon потік, коли викликали `System.exit` або коли надійшов ввічливий сигнал (Ctrl+C чи `kill`).

У гачку зберігають дрібниці й закривають з'єднання, але є три правила:

- **швидко**: система почекає кілька секунд і вб'є процес без розмов;
- **обережно**: решта потоків ще працює, гачки йдуть паралельно й у довільному порядку;
- **без `System.exit` усередині**: він чекатиме на завершення гачків, тобто на самого себе.

І головне, на гачок не можна *покладатися*. Сигнал 9, `Runtime.halt`, вимкнене світло не залишають жодного шансу. Програма має пережити зникнення в будь-яку мить, а гачок лише робить звичайний кінець охайнішим. Як цього досягти, побачимо в проєкті зі сховищем.

> [!NOTE]
> Викликати `System.exit` із глибин бібліотеки — нечемно: ви вбиваєте не лише себе, а й усіх сусідів по JVM. Киньте виняток, а вирішує хай `main`.

:::quiz
Сервер має гачок, який дописує у файл кількість обслужених клієнтів. У якому випадку число пропаде?
- [ ] Адміністратор натиснув Ctrl+C
- [ ] `main` завершився, і фонових потоків не лишилося
- [x] Системі забракло пам'яті, і вона вбила процес сигналом 9
- [ ] Хтось викликав `System.exit(1)`
! Сигнал 9 обробляє саме ядро, процес про нього навіть не дізнається, тож і гачкам виконатися нема кому. Ctrl+C надсилає ввічливий сигнал, який JVM перехоплює. Ненульовий код у `System.exit` гачкам не заважає.
:::

## Ін'єкція команд

Застосунок має перевіряти, чи доступна адреса, яку ввів користувач. Найкоротший шлях очевидний і жахливий:

```java
String host = request.parameter("host");
new ProcessBuilder("sh", "-c", "ping -c 1 " + host).start();
```

Подивимося на безпечній команді, що буде, коли замість адреси введуть дещо інше:

```java run jvm
import java.io.*;
import java.util.List;

public class Main {
    static void run(String title, List<String> command) {
        System.out.println(title);
        try {
            Process process = new ProcessBuilder(command)
                    .redirectErrorStream(true).start();
            try (var in = process.inputReader()) {
                in.lines().forEach(l -> System.out.println("  " + l));
            }
            process.waitFor();
        } catch (IOException | InterruptedException e) {
            System.out.println("  не запустилося");
        }
    }

    public static void main(String[] args) {
        String host = "example.com; echo ТУТ МОГЛО БУТИ rm -rf";
        run("через оболонку", List.of("sh", "-c", "echo ping " + host));
        run("окремим словом", List.of("echo", "ping", host));
    }
}
```
```output any
через оболонку
  ping example.com
  ТУТ МОГЛО БУТИ rm -rf
окремим словом
  ping example.com; echo ТУТ МОГЛО БУТИ rm -rf
```

Для оболонки крапка з комою закінчує команду, і далі починається *нова*, чужа. Це **ін'єкція команд** (command injection), рідна сестра підробки журналу з уроку про журналювання. Та сама біда з запитами до бази даних зветься SQL-ін'єкцією. Причина всюди одна: дані склеїли з кодом, а читач на тому боці не бачить шва.

Ліки теж ті самі: не склеювати. Передавайте кожен аргумент окремим елементом списку, і без оболонки він так і лишиться одним словом. Екранувати спецсимволи власноруч не беріться, їх більше, ніж здається.

Одна щілина залишається й тут. Якщо `host` дорівнює `-f`, `ping` сприйме його за параметр. Тому чужі дані спершу перевіряють за правилом «дозволено лише це»: для адреси вистачить літер, цифр, крапки й дефіса, але не на першому місці.

> [!DEEP]
> Найкраща команда — та, якої не запускали. Кожен зовнішній процес — це копія оточення, десятки мілісекунд, залежність від того, що встановлено на машині, і розбір тексту, формат якого ніхто не обіцяв. Скопіювати файл, розпакувати ZIP, спитати про адресу Java вміє сама. До речі, старий `Runtime.exec("git log")` з одним рядком теж не викликає оболонку: він просто ріже рядок за пробілами, не зважаючи на лапки. Шлях із пробілом розпадеться навпіл, і саме тому такий варіант із Java 18 визнано застарілим.

## А на Android

Тут діють інші правила, і про них треба знати, перш ніж переносити серверні звички.

- Кожен застосунок живе у власному процесі під власним користувачем. Чужих процесів він не бачить, а класу `ProcessHandle` в ART немає.
- Запускати програми формально можна, `ProcessBuilder` існує. Але під рукою лише кілька системних утиліт, а виконати файл, завантажений у власну теку, застосункам, зібраним для Android 10 і новіших, система забороняє.
- Систему не цікавить ваш `System.exit`. Вона вбиває процес, коли потрібна пам'ять, і робить це без попередження й без гачків. Тому важливе зберігають у `onPause` і `onStop`, а не «перед виходом».
- Змінних середовища для налаштувань не використовують: для них є ресурси, `SharedPreferences` і параметри збірки.

Приклади з `run jvm` у цьому курсі якраз і працюють окремим процесом із вбудованою HotSpot. Саме тому вони можуть вичерпати пам'ять чи викликати `System.exit`, а JavaDroid живе собі далі. Ізоляція — найкраще, що є в процесах.

:::quiz
Як правильно передати програмі `convert` ім'я файла, яке ввів користувач?
- [ ] `Runtime.getRuntime().exec("convert " + name + " out.png")`
- [ ] `new ProcessBuilder("sh", "-c", "convert '" + name + "' out.png")`
- [ ] `new ProcessBuilder("convert " + name + " out.png")`
- [x] `new ProcessBuilder("convert", "./" + name, "out.png")`
! Окремий елемент списку доїде цілим, хоч би що в ньому було, а `./` не дасть імені на кшталт `-help` прикинутися параметром. Перший варіант розріже ім'я на пробілах. Лапки в другому закриє перша ж лапка в самому імені. Третій шукатиме програму, назва якої збігається з цілим рядком, і не знайде.
:::

:::exercise Як оболонка ділить рядок
Оболонка перетворює рядок на список слів, перш ніж щось запустити. Напишіть цю частину: метод `split(String line)` повертає список аргументів.

Правила: слова розділені одним або кількома пробілами. Усередині подвійних лапок пробіли звичайні, а самі лапки зникають. Лапки можуть стояти й посеред слова: `a"b c"d` дає одне слово `ab cd`. Порожні лапки `""` дають порожнє слово. Незакрита лапка — `IllegalArgumentException` з повідомленням `незакрита лапка`.

Програма друкує кількість слів, а далі кожне у квадратних дужках.

@hint Ідіть символ за символом і пам'ятайте дві речі: чи ви в лапках і чи почалося слово.
@hint Прапорець «слово почалося» потрібен саме для `""`: букв немає, а слово є.
@hint Після циклу перевірте лапку й не забудьте останнє слово.

```java starter
import java.util.*;

public class Main {
    static List<String> split(String line) {
        return List.of(line.split(" "));    // TODO
    }

    static void show(String line) {
        try {
            List<String> words = split(line);
            StringBuilder out = new StringBuilder();
            out.append(words.size());
            for (String word : words) {
                out.append(" [").append(word).append("]");
            }
            System.out.println(out);
        } catch (IllegalArgumentException e) {
            System.out.println(e.getMessage());
        }
    }

    public static void main(String[] args) {
        show("git commit -m \"перша версія\"");
        show("  cp   a.txt  b.txt ");
        show("echo a\"b c\"d");
        show("grep \"\" log.txt");
        show("");
        show("echo \"ой");
    }
}
```
```java solution
import java.util.*;

public class Main {
    static List<String> split(String line) {
        List<String> words = new ArrayList<>();
        StringBuilder word = new StringBuilder();
        boolean quoted = false;
        boolean started = false;
        for (char c : line.toCharArray()) {
            if (c == '"') {
                quoted = !quoted;
                started = true;
            } else if (c == ' ' && !quoted) {
                if (started) words.add(word.toString());
                word.setLength(0);
                started = false;
            } else {
                word.append(c);
                started = true;
            }
        }
        if (quoted) {
            throw new IllegalArgumentException("незакрита лапка");
        }
        if (started) words.add(word.toString());
        return words;
    }

    static void show(String line) {
        try {
            List<String> words = split(line);
            StringBuilder out = new StringBuilder();
            out.append(words.size());
            for (String word : words) {
                out.append(" [").append(word).append("]");
            }
            System.out.println(out);
        } catch (IllegalArgumentException e) {
            System.out.println(e.getMessage());
        }
    }

    public static void main(String[] args) {
        show("git commit -m \"перша версія\"");
        show("  cp   a.txt  b.txt ");
        show("echo a\"b c\"d");
        show("grep \"\" log.txt");
        show("");
        show("echo \"ой");
    }
}
```
```output
4 [git] [commit] [-m] [перша версія]
3 [cp] [a.txt] [b.txt]
2 [echo] [ab cd]
3 [grep] [] [log.txt]
0
незакрита лапка
```
:::

## Підсумок

- Налаштування приходять через аргументи, змінні середовища та властивості `-D`. Перевіряйте їх на старті й кажіть, що саме не так.
- `ProcessBuilder` запускає інші програми. Вивід треба читати до `waitFor` або спрямувати у файл, інакше можливий дедлок.
- Код 0 — успіх. `System.exit` не виконує `finally`, але виконує гачки завершення.
- Гачки не спрацюють від сигналу 9 чи зникнення живлення, тож дані мають бути в безпеці завжди.
- Аргументи передають списком, без оболонки: чужий текст ніколи не повинен стати командою.

Інструменти зібрано. Залишилося найприємніше: скласти з усього вивченого справжні програми. Почнемо з банку, де гроші ходять у багато потоків і жодна копійка не має права загубитися.
