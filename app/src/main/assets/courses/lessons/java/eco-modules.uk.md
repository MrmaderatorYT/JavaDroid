# Модулі (JPMS) та ServiceLoader

Слово `public` каже занадто багато. Припустімо, ви пишете бібліотеку з двома пакетами: `ua.clinic.text` для людей і `ua.clinic.text.internal` для власних потреб. Щоб перший міг користуватися другим, класи в `internal` мусять бути `public`. Але тоді ними може користуватися й увесь світ. І буде: хтось неодмінно знайде зручний метод у вашій кухні, збудує на ньому свою програму, а коли ви приберете цей метод, розлютиться.

Саме така пригода роками тривала з самим JDK. Пакети `sun.*` були службовими, у документації стояло «не чіпати», і чіпали їх усі. Кожна зміна всередині JDK ламала чиїсь програми. Тож у Java 9 платформу розділили на **модулі** й дали їм те, чого бракувало `public`: змогу сказати «видно всім *своїм*, а чужим — ні». Система зветься JPMS, *Java Platform Module System*.

Спробуймо зайти на кухню класу `String`:

```java run jvm
import java.lang.reflect.*;

public class Main {
    public static void main(String[] args) throws Exception {
        Field value = String.class.getDeclaredField("value");
        System.out.println(value.getType().getSimpleName());
        try {
            value.setAccessible(true);
            System.out.println("відчинено");
        } catch (InaccessibleObjectException e) {
            System.out.println(e.getMessage().split(" @")[0]);
        }
    }
}
```
```output
byte[]
Unable to make field private final byte[] java.lang.String.value accessible: module java.base does not "opens java.lang" to unnamed module
```

До Java 9 рефлексія пройшла б: `setAccessible(true)` долало будь-який `private`. Кілька випусків поспіль JVM лише попереджала про такі вторгнення, а з Java 17 двері замкнені остаточно. Поле видно, але відчинити його не можна, і повідомлення прямо називає, якого дозволу бракує. Прочитайте кінець цього рядка ще раз: «модуль `java.base` не відкриває `java.lang` для *безіменного модуля*». Безіменний модуль — це ми з вами. До нього дійдемо.

## Що таке модуль

Модуль — це набір пакетів, який має ім'я й описує сам себе. Опис лежить у файлі `module-info.java` в корені вихідних текстів:

```java
// src/ua.clinic.text/module-info.java
module ua.clinic.text {
    exports ua.clinic.text;       // це для всіх
}                                 // про internal ні слова

// src/ua.clinic.app/module-info.java
module ua.clinic.app {
    requires ua.clinic.text;      // без цього не працюю
}
```

Два головні слова:

- `requires` каже, який модуль потрібен цьому;
- `exports` каже, який *пакет* доступний назовні. Не названий пакет лишається внутрішнім, хоч би скільки `public` було в його класах.

Тепер клас доступний чужому коду, лише якщо збіглися три умови: модуль читача вимагає модуль власника, пакет експортовано, а сам клас `public`.

```text
   ua.clinic.app                    ua.clinic.text
┌──────────────────┐  requires  ┌──────────────────────────┐
│ ua.clinic.app    │──────────▶ │ ua.clinic.text  (exports)│
│   Main           │            │   Text                   │
│                  │     ✗      │ ua.clinic.text.internal  │
│                  │─ ─ ─ ─ ─ ─ │   Pad                    │
└──────────────────┘            └──────────────────────────┘
          │     requires java.base (неявно)     │
          └───────────────┬─────────────────────┘
                          ▼
                      java.base
```

`java.base` містить `java.lang`, `java.util`, `java.io` та решту фундаменту. Його вимагає кожен модуль, і писати цього не треба.

Збираємо й запускаємо. Замість classpath тут **module path**, параметр `-p`, а в `-m` через риску пишуть модуль і головний клас:

```text
$ javac -d mods --module-source-path src \
        --module ua.clinic.app
$ java -p mods -m ua.clinic.app/ua.clinic.app.Main
Вітаємо, Оксана
```

Якщо `Main` спробує імпортувати `Pad`, компілятор не дасть:

```text
error: package ua.clinic.text.internal is not visible
  (package ua.clinic.text.internal is declared in module
   ua.clinic.text, which does not export it)
```

А тепер згадайте головну біду classpath: про відсутню бібліотеку дізнаєшся тоді, коли виконання дійде до потрібного рядка, можливо, через тиждень. Приберімо модуль `ua.clinic.text` з теки `mods`:

```text
$ java -p mods -m ua.clinic.app/ua.clinic.app.Main
Error occurred during initialization of boot layer
java.lang.module.FindException: Module ua.clinic.text
        not found, required by ua.clinic.app
```

До `main` справа навіть не дійшла. JVM спершу будує весь граф модулів, перевіряє, що нічого не бракує, немає циклічних залежностей, а кожен пакет належить рівно одному з модулів, і тільки тоді стартує. Це називають **надійною конфігурацією** (reliable configuration). Два архіви з тим самим пакетом більше не можуть тихо жити поруч: сварка почнеться на старті.

:::quiz
Модуль `ua.shop` має `requires ua.pay;`. У модулі `ua.pay` є `public class Card` у пакеті `ua.pay.core`, а в описі стоїть лише `exports ua.pay.api;`. Що буде, якщо `ua.shop` згадає `Card`?
- [ ] Усе працюватиме: клас `public`, модуль підключено
- [x] Помилка компіляції: пакет `ua.pay.core` не експортовано
- [ ] Працюватиме, але тільки через повне ім'я без `import`
- [ ] Компіляція пройде, а впаде `ClassNotFoundException` під час запуску
! `requires` дає право читати модуль, але видно в ньому лише експортовані пакети. Повне ім'я нічого не змінює, адже `import` і є просто скороченням. Помилку покаже вже компілятор, і це головна користь: внутрішнє справді стає внутрішнім.
:::

### Решта словника

| Запис | Що означає |
|---|---|
| `requires transitive m` | хто вимагає мене, той читає і `m` |
| `requires static m` | потрібен для компіляції, під час роботи може бути відсутній |
| `exports p to m1, m2` | пакет видно лише названим модулям |
| `opens p` | дозволити глибоку рефлексію, але лише під час виконання |
| `uses S` | шукаю реалізації інтерфейсу `S` |
| `provides S with C` | маю реалізацію `S`, клас `C` |

`transitive` потрібен тоді, коли чужий тип проступає у вашому API. Метод модуля `java.sql` повертає `java.util.logging.Logger`, отже його користувачеві знадобиться ще й `java.logging`. Щоб кожен не дописував цього сам, у `java.sql` стоїть `requires transitive java.logging`.

`opens` — для бібліотек, які заповнюють приватні поля рефлексією: перетворювачів JSON, контейнерів залежностей. `exports` їм не допоможе, він відкриває лише публічне.

## JDK зсередини

Найбільший модульний застосунок ви вже маєте. JDK сам складений із модулів, і граф, з яким запустилася ваша програма, можна обійти просто з коду. Його тримає об'єкт `ModuleLayer.boot()`:

```java run jvm
import java.lang.module.ModuleDescriptor;
import java.util.TreeSet;

public class Main {
    public static void main(String[] args) {
        System.out.println("String: " + String.class.getModule());
        System.out.println("Main:   " + (Main.class.getModule()
                .isNamed() ? "іменований" : "безіменний"));

        ModuleDescriptor sql = ModuleLayer.boot()
                .findModule("java.sql").orElseThrow()
                .getDescriptor();
        for (var r : new TreeSet<>(sql.requires())) {
            System.out.println("requires " + r.name() + " "
                    + (r.modifiers().contains(ModuleDescriptor
                    .Requires.Modifier.TRANSITIVE) ? "(далі)" : ""));
        }
        for (var e : new TreeSet<>(sql.exports())) {
            System.out.println("exports  " + e.source());
        }

        Module base = Object.class.getModule();
        System.out.println(base.isExported("java.util"));
        System.out.println(base.isExported("sun.util.calendar"));
    }
}
```
```output
String: module java.base
Main:   безіменний
requires java.base 
requires java.logging (далі)
requires java.transaction.xa (далі)
requires java.xml (далі)
exports  java.sql
exports  javax.sql
true
false
```

А скільки їх загалом у вбудованій машині, на якій працює цей приклад?

```java run jvm
var names = ModuleLayer.boot().modules().stream()
        .map(Module::getName).sorted().toList();
System.out.println("усього " + names.size());
names.stream().limit(6).forEach(System.out::println);
```
```output any
усього 45
java.base
java.compiler
java.datatransfer
java.desktop
java.instrument
java.logging
```

## Безіменний модуль: міст зі старим світом

Мільйони бібліотек написано до Java 9, і жодна не мала `module-info`. Якби JVM вимагала його від усіх, модулями не скористався б ніхто. Тому старий спосіб живе й далі, лише дістав нову назву. Усе, що лежить на classpath, потрапляє в один **безіменний модуль** (unnamed module). Він читає всі інші модулі й експортує все своє, тож усередині нього діють звичні правила, разом із JAR hell.

А назад дороги немає: іменований модуль не може написати `requires` для того, що не має імені. Для переходу придумали проміжну сходинку. Якщо звичайний JAR покласти не на classpath, а на module path, він стане **автоматичним модулем**: ім'я візьме з маніфесту (`Automatic-Module-Name`) або виведе з назви файла, а експортує все.

Межі навколо JDK при цьому діють для всіх, і для безіменного модуля теж. Стара бібліотека, що лазить у нутрощі, падає з тим самим `InaccessibleObjectException`. Правильні ліки — оновити її. Тимчасові — відчинити двері з командного рядка:

```text
java --add-opens java.base/java.lang=ALL-UNNAMED -jar app.jar
```

> [!WARNING]
> `--add-opens` і `--add-exports` обходять захист, і кожен такий параметр означає «ця програма залежить від того, чого їй не обіцяли». На наступній версії JDK потрібного поля може просто не бути. Записуйте поруч, яка бібліотека цього вимагає, і прибирайте після її оновлення.

> [!DEEP]
> Чому перевірку не можна обдурити власним завантажувачем? Модуль записано не в імені класу, а в самій JVM: під час зв'язування, коли розв'язується посилання на чужий клас, вона звіряє, чи читає модуль першого класу модуль другого й чи експортовано пакет. Тобто навіть якби компілятор пропустив заборонене звернення, на запуску ви дістали б `IllegalAccessError`. Доступ до модулів — це правило мови і правило машини водночас.

:::quiz
Програма лежить на classpath, без жодного `module-info`. Що для неї змінила поява модулів?
- [ ] Нічого: без `module-info` модульна система вимкнена
- [ ] Вона не може користуватися `java.sql`, доки не напише `requires`
- [ ] Її пакети стали невидимими один для одного
- [x] Вона читає всі модулі, але до неекспортованих пакетів JDK доступу не має
! Код із classpath живе в безіменному модулі, який читає все, тож `requires` йому не потрібен. Проте експорт вирішує власник пакета, і `java.base` нікому не віддає `sun.util.calendar`. Саме тому приклад зі `String.value` упав, хоча жодного модуля ми не писали.
:::

## ServiceLoader: залежність навпаки

`requires` створює жорсткий зв'язок: застосунок знає ім'я бібліотеки. А якщо ми хочемо, щоб він приймав те, про що нічого не знає? Наприклад, програма друкує чеки, а формати чеків постачають різні люди, кожен своїм JAR.

Наївно це робиться переліком: `new TextReceipt()`, `new HtmlReceipt()`. Щоразу, як з'являється новий формат, треба правити й перезбирати програму. Хочеться інакше: поклав архів поруч — і формат знайшовся сам.

Таке вміє `ServiceLoader`, і він старший за модулі, з Java 6. Домовленість така. Є **служба** (service), звичайний інтерфейс. Є **постачальники** (providers), класи, що його реалізують. Постачальник кладе у свій JAR текстовий файл `META-INF/services/повне.ім'я.інтерфейсу`, а в ньому по рядку на кожну реалізацію. `ServiceLoader` збирає такі файли з усього classpath і створює об'єкти.

Зіграємо обидві ролі. Теку з «архівом плагіна» програма створить на льоту:

```java run jvm
import java.net.*;
import java.nio.file.*;
import java.util.ServiceLoader;

public class Main {
    public interface Receipt { String print(int kopecks); }

    public static class Plain implements Receipt {
        public String print(int k) {
            return "%d.%02d грн".formatted(k / 100, k % 100);
        }
    }
    public static class Html implements Receipt {
        public String print(int k) {
            return "<b>" + new Plain().print(k) + "</b>";
        }
    }

    public static void main(String[] args) throws Exception {
        Path plugin = Files.createTempDirectory("plugin");
        Path services = Files.createDirectories(
                plugin.resolve("META-INF/services"));
        Path list = services.resolve(Receipt.class.getName());
        Files.writeString(list, """
                # формати чеків
                Main$Plain
                Main$Html
                """);

        URL[] urls = { plugin.toUri().toURL() };
        try (var loader = new URLClassLoader(urls,
                Main.class.getClassLoader())) {
            var found = ServiceLoader.load(Receipt.class, loader);
            for (Receipt receipt : found) {
                System.out.println(receipt.getClass().getSimpleName()
                        + ": " + receipt.print(12_350));
            }
        }
        Files.delete(list);
        Files.delete(services);
        Files.delete(plugin.resolve("META-INF"));
        Files.delete(plugin);
    }
}
```
```output
Plain: 123.50 грн
Html: <b>123.50 грн</b>
```

Циклові, який друкує чеки, невідоме жодне з імен `Plain` і `Html`, він працює лише з інтерфейсом. Стандартна бібліотека живе так само: так вона знаходить драйвери баз даних, файлові системи, набори символів.

У модульному світі текстовий файл замінюють рядки в описі, і їх перевіряє компілятор:

```java
module ua.clinic.receipts.html {
    requires ua.clinic.receipts;
    provides ua.clinic.receipts.Receipt
            with ua.clinic.html.Html;
}
module ua.clinic.app {
    requires ua.clinic.receipts;
    uses ua.clinic.receipts.Receipt;
}
```

Пакет `ua.clinic.html` навіть не експортовано. Ніхто не може написати `new Html()`, проте через службу об'єкт отримати можна. Інкапсуляція повна.

Дві деталі, які рятують від сюрпризів. `ServiceLoader` *лінивий*: об'єкти створюються під час обходу, тож помилка в чужому плагіні (`ServiceConfigurationError`) вилетить посеред вашого циклу. І він запам'ятовує створене: другий обхід того самого об'єкта `ServiceLoader` поверне ті самі об'єкти.

## jlink: власна JVM

Навіщо ще ділити JDK на частини? Щоб не возити зайвого. Програмі, яка читає файли й рахує, не потрібні ні Swing, ні XML. Інструмент `jlink` збирає обрізану JVM лише з названих модулів та їхніх залежностей:

```text
$ jdeps --print-module-deps clinic.jar
java.base
$ jlink --add-modules java.base --strip-debug \
        --no-man-pages --no-header-files --output mini
$ mini/bin/java --list-modules
java.base@25.0.4.1
```

`jdeps` підказав, що нашій програмі з попереднього уроку досить одного модуля. На комп'ютері, де писався цей урок, уся JDK 25 займає 371 МБ, а тека `mini` — 42 МБ. З нею програма запускається там, де Java ніколи не встановлювали, аби лише збігалися операційна система й архітектура процесора: у теці лежить машинний код саме для них. Саме так поширюють настільні програми та роблять маленькі образи для серверів.

> [!NOTE]
> На Android нічого з цього немає: в API платформи відсутній клас `java.lang.Module`, а `module-info` і `jlink` там ні до чого. Роль меж там грають модулі *Gradle* (це просто окремі проєкти в одній збірці), а роль `jlink` — обрізання невикористаних класів під час збирання. `ServiceLoader` із файлами в `META-INF/services` на Android є і працює. Тож модульні приклади тут виконує вбудована HotSpot.

## Чи потрібні модулі вам

Чесна відповідь: у більшості програм `module-info` так і не з'явився. Застосунок, який збирає одна команда й запускає один сервер, від нього виграє мало, а клопоту з бібліотеками на рефлексії додасть. Інша річ — автор бібліотеки: для нього `exports` це змога колись змінити нутрощі. І, безумовно, виграє JDK.

Проте розуміти модулі варто всім. Ви натрапите на `InaccessibleObjectException` після оновлення Java, на `--add-opens` у чужому сценарії, на `jlink` в образі сервера. І тепер знатимете, що там відбувається.

:::quiz
Застосунок обходить `ServiceLoader.load(Receipt.class)` і не знаходить жодної реалізації, хоча JAR із класом `Html implements Receipt` є на classpath. Яка причина найімовірніша?
- [ ] `ServiceLoader` працює лише з іменованими модулями
- [ ] Треба було спершу викликати `new Html()`, щоб клас завантажився
- [x] В архіві немає файла `META-INF/services` з іменем інтерфейсу
- [ ] Клас `Html` не є `final`
! `ServiceLoader` не переглядає всі класи в пошуках реалізацій, це було б надто довго. Він читає лише перелік у домовленому місці. Немає файла — немає й постачальника, і жодної помилки про це не буде. Часта причина зникнення такого файла вам уже відома: невдале склеювання fat jar.
:::

:::exercise Хто кого тягне
Напишіть метод `closure(String root)`, який повертає всі модулі, що потрібні модулю `root` прямо чи через інші модулі. Сам `root` до множини не входить. Програма друкує по рядку на модуль за абеткою.

Перевіряємо на `java.sql` і `java.desktop`.

@hint `ModuleLayer.boot().findModule(name).orElseThrow().getDescriptor().requires()` дає прямі залежності, у кожної є `name()`.
@hint Це обхід графа: черга ще не оглянутих і множина вже знайдених.
@hint `Set.add` повертає `false`, якщо елемент уже був. У чергу додавайте лише нові.

```java starter jvm
import java.util.*;

public class Main {
    static Set<String> closure(String root) {
        Set<String> found = new TreeSet<>();
        // TODO
        return found;
    }

    public static void main(String[] args) {
        for (String root : List.of("java.sql", "java.desktop")) {
            System.out.println(root);
            for (String name : closure(root)) {
                System.out.println("  " + name);
            }
        }
    }
}
```
```java solution jvm
import java.util.*;

public class Main {
    static Set<String> closure(String root) {
        Set<String> found = new TreeSet<>();
        Deque<String> queue = new ArrayDeque<>(List.of(root));
        while (!queue.isEmpty()) {
            var descriptor = ModuleLayer.boot()
                    .findModule(queue.remove()).orElseThrow()
                    .getDescriptor();
            for (var r : descriptor.requires()) {
                if (found.add(r.name())) queue.add(r.name());
            }
        }
        return found;
    }

    public static void main(String[] args) {
        for (String root : List.of("java.sql", "java.desktop")) {
            System.out.println(root);
            for (String name : closure(root)) {
                System.out.println("  " + name);
            }
        }
    }
}
```
```output
java.sql
  java.base
  java.logging
  java.transaction.xa
  java.xml
java.desktop
  java.base
  java.datatransfer
  java.prefs
  java.xml
```
:::

## Підсумок

- Модуль — це іменований набір пакетів з описом `module-info.java`: чого він вимагає і що віддає.
- Клас доступний чужому модулю, лише якщо його модуль прочитано, пакет експортовано, а сам він `public`. Для глибокої рефлексії потрібен ще `opens`.
- Граф перевіряють на старті, тож про відсутній модуль дізнаєшся одразу, а не за тиждень.
- Код із classpath живе в безіменному модулі й читає все, але межі навколо JDK діють і для нього.
- `ServiceLoader` знаходить реалізації інтерфейсу за переліком у `META-INF/services` або за рядком `provides`, і застосунок не знає їхніх імен.

Модулі кажуть, *що* потрібно, але не кажуть, де це взяти і якої версії. Цим займаються інструменти збирання, і без них сьогодні не обходиться жоден серйозний проєкт.
