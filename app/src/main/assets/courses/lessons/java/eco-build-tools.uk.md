# Maven і Gradle

Порахуймо, скільки ручної роботи ми вже назбирали. Знайти в інтернеті потрібну бібліотеку. Завантажити її JAR. З'ясувати, що їй самій потрібні ще три. Завантажити й ті. Скомпілювати свої класи з правильним classpath. Скопіювати ресурси. Скомпілювати й запустити тести, але вже з іншим classpath. Скласти JAR із маніфестом. А тоді пояснити все це новому колезі, і бажано, щоб у нього вийшов *той самий* файл.

Можна написати сценарій оболонки, і колись так і робили. Кожен проєкт мав власний, і кожен ламався по-своєму. **Система збирання** (build tool) замінює їх двома домовленостями: проєкт описують у файлі, а зібрати його може будь-хто однією командою. У світі Java найпоширеніші дві такі системи, Maven і Gradle. Мови в них різні, а ідеї спільні, тож почнемо з ідей.

## Адреса бібліотеки

Щоб попросити бібліотеку, її треба точно назвати. Назва складається з трьох частин, і їх звуть **координатами**:

```text
com.google.code.gson : gson : 2.11.0
      група          артефакт  версія
   (хто випустив)     (що)     (яка саме)
```

Координати — це знову адреса, як ім'я класу в попередніх уроках. Сховище (**репозиторій**) влаштоване як дерево тек, і шлях у ньому складається механічно:

```java run
import java.util.*;

public class Main {
    record Coordinates(String group, String artifact, String version) {
        static Coordinates parse(String text) {
            String[] p = text.split(":");
            if (p.length != 3) {
                throw new IllegalArgumentException(text);
            }
            return new Coordinates(p[0], p[1], p[2]);
        }

        String path() {
            return group.replace('.', '/') + "/" + artifact + "/"
                    + version + "/" + artifact + "-" + version + ".jar";
        }
    }

    public static void main(String[] args) {
        var gson = Coordinates.parse(
                "com.google.code.gson:gson:2.11.0");
        System.out.println(gson.path());
    }
}
```
```output
com/google/code/gson/gson/2.11.0/gson-2.11.0.jar
```

Допишіть попереду `https://repo1.maven.org/maven2/`, і браузер завантажить саме цей файл. Це адреса **Maven Central**, головного публічного сховища, яким користуються і Maven, і Gradle. Завантажене осідає в локальному кеші (у Maven це `~/.m2/repository`), тож удруге мережа не потрібна.

Опублікована версія незмінна: `gson-2.11.0.jar` завтра буде тим самим, що сьогодні. Виняток — версії з хвостом `-SNAPSHOT`, які позначають «ще в роботі» і можуть змінюватися щодня. У готовому продукті їм не місце.

## Один проєкт, два описи

Ось той самий проєкт очима Maven, файл `pom.xml`:

```text
<project xmlns="http://maven.apache.org/POM/4.0.0">
  <modelVersion>4.0.0</modelVersion>

  <!-- хто ми: теж координати -->
  <groupId>ua.clinic</groupId>
  <artifactId>registry</artifactId>
  <version>1.0.0</version>

  <properties>
    <maven.compiler.release>21</maven.compiler.release>
    <project.build.sourceEncoding>UTF-8</project.build.sourceEncoding>
  </properties>

  <dependencies>
    <dependency>
      <groupId>com.google.code.gson</groupId>
      <artifactId>gson</artifactId>
      <version>2.11.0</version>
    </dependency>
    <dependency>
      <groupId>org.junit.jupiter</groupId>
      <artifactId>junit-jupiter</artifactId>
      <version>5.11.4</version>
      <scope>test</scope>
    </dependency>
  </dependencies>
</project>
```

А ось очима Gradle, файл `build.gradle`:

```text
plugins {
    id 'java'                // навчає збирати Java-проєкт
    id 'application'         // і запускати його
}

group = 'ua.clinic'
version = '1.0.0'

repositories {
    mavenCentral()           // де шукати бібліотеки
}

dependencies {
    implementation 'com.google.code.gson:gson:2.11.0'
    testImplementation 'org.junit.jupiter:junit-jupiter:5.11.4'
    testRuntimeOnly 'org.junit.platform:junit-platform-launcher'
}

java {
    toolchain { languageVersion = JavaLanguageVersion.of(21) }
}

application { mainClass = 'ua.clinic.Main' }

test { useJUnitPlatform() }
```

Різницю видно з першого погляду. `pom.xml` — це *дані*: він описує, що таке проєкт, а як його збирати, Maven знає сам. `build.gradle` — це *програма* мовою Groovy (або Kotlin, тоді файл зветься `build.gradle.kts`): вона виконується, і в ній можна писати умови й цикли. Перше важче зламати, друге легше пристосувати до незвичних потреб. Збірка Android-застосунків побудована саме на Gradle, бо потребує цієї гнучкості.

Чому обидва описи такі короткі й ніде не сказано, де лежать вихідні тексти? Бо діє домовленість, яку Maven запровадив, а Gradle перейняв:

```text
src/main/java        ваш код
src/main/resources   файли, що поїдуть у JAR
src/test/java        тести
src/test/resources   файли для тестів
target/  або build/  усе згенероване; можна сміливо видаляти
```

Покладіть файли туди, куди всі, і нічого налаштовувати не доведеться. Принцип так і зветься: *convention over configuration*.

## Від тексту до архіву

Maven веде проєкт через фіксований ланцюжок **фаз**. Попросивши одну, ви отримуєте всі попередні. Ось головні з них:

| Фаза | Що відбувається |
|---|---|
| `validate` | чи правильний сам опис |
| `compile` | компіляція `src/main/java` |
| `test` | компіляція та запуск тестів |
| `package` | складання JAR у `target/` |
| `verify` | додаткові перевірки, як-от інтеграційні тести |
| `install` | копія в локальне сховище, щоб бачили інші ваші проєкти |
| `deploy` | публікація у спільному сховищі |

Тому `mvn package` не складе архів, якщо тести червоні: вони стоять раніше в ланцюжку. (Обійти їх можна тільки навмисно, прапорцем `-DskipTests`.) А `mvn clean` належить до окремого життєвого циклу й просто видаляє `target/`.

У Gradle замість ланцюжка **граф задач**. `gradle build` залежить від `test` і `jar`, `test` — від `compileTestJava`, і так далі. Перш ніж виконати задачу, Gradle порівнює її входи й виходи з минулим разом, і якщо нічого не змінилося, пропускає з позначкою `UP-TO-DATE`. Ця ідея вміщується в півсторінки коду:

```java run
import java.util.*;
import java.util.function.*;

public class Main {
    static final Map<String, Integer> lastInput = new HashMap<>();
    static final Map<String, String> files = new HashMap<>();

    static void task(String name, List<String> inputs,
                     String output, UnaryOperator<String> work) {
        StringBuilder in = new StringBuilder();
        for (String file : inputs) in.append(files.get(file));
        int hash = in.toString().hashCode();
        if (Objects.equals(lastInput.put(name, hash), hash)) {
            System.out.println("  " + name + " UP-TO-DATE");
            return;
        }
        files.put(output, work.apply(in.toString()));
        System.out.println("  " + name);
    }

    static void build(String why) {
        System.out.println(why);
        task("compile", List.of("Main.java"), "Main.class",
                s -> "байткод(" + s.strip() + ")");
        task("jar", List.of("Main.class", "logo.png"), "app.jar",
                s -> "архів(" + s + ")");
    }

    public static void main(String[] args) {
        files.put("Main.java", "код");
        files.put("logo.png", "картинка");
        build("перша збірка");
        build("нічого не змінили");
        files.put("logo.png", "нова картинка");
        build("нова картинка");
        files.put("Main.java", "код   ");
        build("зайві пробіли в коді");
    }
}
```
```output
перша збірка
  compile
  jar
нічого не змінили
  compile UP-TO-DATE
  jar UP-TO-DATE
нова картинка
  compile UP-TO-DATE
  jar
зайві пробіли в коді
  compile
  jar UP-TO-DATE
```

Останній випадок найцікавіший. Компіляцію довелося повторити, але її *результат* не змінився, отже для `jar` нічого нового не сталося. Справжній Gradle бере, звісно, не 32-бітний `hashCode`, а значно довший хеш умісту файлів, проте думає так само.

## Залежності залежностей

Ви просите одну бібліотеку, а вона потребує ще трьох. Разом із JAR у сховищі лежить і його POM, де перелічено *її* залежності. Інструмент читає його, йде далі, і так до кінця. Такі залежності називають **транзитивними**. Дерево на п'ять записів у вашому файлі легко розростається до сотні архівів.

І тут повертається JAR hell. У дереві та сама бібліотека трапляється двічі, з різними версіями, а на classpath має потрапити одна:

```text
registry
├── reports 1.0
│   └── text-utils 1.4
├── mail 3.2
│   └── smtp 2.0
│       └── text-utils 2.1
└── gson 2.11.0
```

Maven і Gradle розв'язують це *по-різному*. Maven бере версію, **ближчу до кореня** дерева, а на однаковій глибині першу за порядком. Gradle бере **найновішу**. Напишімо обох:

```java run
import java.util.*;

public class Main {
    record Dep(String name, String version) { }

    static final Map<String, List<Dep>> REPO = Map.of(
        "registry:1.0", List.of(new Dep("reports", "1.0"),
                                new Dep("mail", "3.2")),
        "reports:1.0", List.of(new Dep("text", "1.4")),
        "mail:3.2", List.of(new Dep("smtp", "2.0")),
        "smtp:2.0", List.of(new Dep("text", "2.1")));

    static List<Dep> needs(Dep d) {
        return REPO.getOrDefault(d.name() + ":" + d.version(),
                List.of());
    }

    /** Обхід у ширину: хто трапився раніше, той і ближчий. */
    static Map<String, String> maven(Dep root) {
        Map<String, String> chosen = new TreeMap<>();
        Queue<Dep> queue = new ArrayDeque<>(needs(root));
        while (!queue.isEmpty()) {
            Dep d = queue.remove();
            if (chosen.putIfAbsent(d.name(), d.version()) == null) {
                queue.addAll(needs(d));
            }
        }
        return chosen;
    }

    /** Новіша версія витісняє старішу. */
    static Map<String, String> gradle(Dep root) {
        Map<String, String> chosen = new TreeMap<>();
        Queue<Dep> queue = new ArrayDeque<>(needs(root));
        while (!queue.isEmpty()) {
            Dep d = queue.remove();
            String old = chosen.get(d.name());
            if (old == null || d.version().compareTo(old) > 0) {
                chosen.put(d.name(), d.version());
                queue.addAll(needs(d));
            }
        }
        return chosen;
    }

    public static void main(String[] args) {
        Dep root = new Dep("registry", "1.0");
        System.out.println("Maven:  " + maven(root));
        System.out.println("Gradle: " + gradle(root));
    }
}
```
```output
Maven:  {mail=3.2, reports=1.0, smtp=2.0, text=1.4}
Gradle: {mail=3.2, reports=1.0, smtp=2.0, text=2.1}
```

Це спрощені моделі. Справжній Gradle, скажімо, прибере ще й ті залежності, які притягла відкинута версія. Але вибір версії вони показують правильно.

Обидва правила інколи помиляються. Maven дав `text` 1.4, хоча `smtp` розрахований на 2.1 і може впасти з `NoSuchMethodError`. Gradle дав 2.1, а `reports` міг користуватися тим, що у другій версії прибрали. Жоден алгоритм не знає, чи сумісні версії насправді, це можуть сказати тільки люди й тести.

Дізнатися, хто що притягнув, допоможуть `mvn dependency:tree` та `gradle dependencies`. Коли вирішили, яка версія правильна, скажіть це прямо:

- напишіть бібліотеку у своїх залежностях: власний опис найближчий до кореня, і Maven його послухає;
- вилучіть зайве з чужого дерева: `<exclusion>` у Maven, `exclude` у Gradle;
- закріпіть версії в одному місці: `<dependencyManagement>` або `constraints`.

### BOM: набір, що пасує один до одного

Великі бібліотеки складаються з десятка архівів, які мають бути однієї версії. Щоб не стежити за десятьма числами, їхні автори публікують **BOM** (*bill of materials*), файл із самими лише версіями. Підключаєте його раз, а далі пишете залежності без версій:

```text
dependencies {
    testImplementation platform('org.junit:junit-bom:5.11.4')
    testImplementation 'org.junit.jupiter:junit-jupiter'
    testImplementation 'org.junit.jupiter:junit-jupiter-params'
}
```

:::quiz
У `pom.xml` прямо записано `text-utils:1.4`. Бібліотека `mail` тягне за собою `text-utils:2.1`. Що потрапить на classpath?
- [ ] Обидві версії, кожна для свого споживача
- [ ] 2.1, бо вона новіша
- [x] 1.4
- [ ] Збірка впаде через конфлікт версій
! Maven дивиться на відстань від кореня, а ближчого за сам проєкт немає нічого. Дві версії одного класу на classpath співіснувати не можуть, а падати через конфлікт Maven сам не стане. До речі, ось як можна випадково *знизити* версію, яка потрібна бібліотеці, і дістати помилку під час роботи.
:::

## Кому потрібна ця залежність

JUnit потрібен тестам і зовсім не потрібен готовій програмі. Драйвер бази даних потрібен під час роботи, а в коді ви його класів не згадуєте. Щоб це розрізняти, кожній залежності дають **область** (scope), у Gradle — конфігурацію:

| Коли потрібна | Maven | Gradle |
|---|---|---|
| завжди | `compile` | `implementation` або `api` |
| лише для компіляції | `provided` | `compileOnly` |
| лише під час роботи | `runtime` | `runtimeOnly` |
| лише в тестах | `test` | `testImplementation` |

`provided` означає «середовище надасть саме»: так підключають API сервера, усередині якого житиме програма.

У Gradle `implementation` і `api` різняться тим, чи бачать бібліотеку *ваші* користувачі. `implementation` ховає її: якщо Gson — внутрішня справа вашого модуля, той, хто від вас залежить, не зможе випадково на нього спертися. `api` віддає далі. Знайома думка: це `requires` і `requires transitive` з уроку про модулі.

## Номери, які щось обіцяють

Більшість бібліотек дотримується **семантичного версіонування** (SemVer): `ОСНОВНА.ДРУГОРЯДНА.ВИПРАВЛЕННЯ`. Останнє число росте, коли виправили помилку, середнє — коли щось додали, не зламавши старого, перше — коли сумісність порушено. Тобто перехід з 2.3.1 на 2.4.0 має бути спокійним, а з 2.x на 3.0 вимагає читати примітки до випуску. Це обіцянка людини, а не гарантія, проте корисна.

І ще версії не є ні рядками, ні дробами. У прикладі з Gradle вище я схитрував і порівняв їх як рядки. Ось чим це закінчується:

```java run
System.out.println("2.10.0".compareTo("2.9.0") > 0);

List<String> versions = new ArrayList<>(
        List.of("2.9.0", "2.10.0", "2.1.0"));
Collections.sort(versions);
System.out.println(versions);
```
```output
false
[2.1.0, 2.10.0, 2.9.0]
```

Рядки порівнюють символ за символом, а `'1'` менше за `'9'`. Насправді ж 2.10 вийшла після 2.9. Полагодити це ви зможете самі у вправі.

## Однаково для всіх

«На моєму комп'ютері збирається» — діагноз, а не аргумент. Щоб із тих самих текстів у всіх виходило те саме, зафіксуйте все, що може різнитися.

**Сам інструмент.** Gradle 7 і Gradle 9 розуміють не однакові сценарії. Тому в проєкт кладуть **wrapper**: маленький сценарій `gradlew` (у Maven — `mvnw`), крихітний JAR-завантажувач і файл, де записано версію:

```text
# gradle/wrapper/gradle-wrapper.properties
distributionUrl=https\://services.gradle.org/\
                distributions/gradle-8.14-bin.zip
```

Людина запускає `./gradlew build`, маючи лише Java, без жодного Gradle, і сценарій сам завантажить потрібний. Wrapper обов'язково зберігають у Git разом із кодом. А от `target/`, `build/` і `.gradle/` — ні.

**Версії бібліотек.** Записи на зразок `2.+` чи `latest.release` означають «що трапиться сьогодні», а збірка минулого тижня вже не повториться. Пишіть точні числа.

**Час і порядок.** Навіть за однакових класів два архіви можуть відрізнятися. Доведімо це:

```java run
import java.io.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.jar.*;

public class Main {
    static byte[] pack(long time, String... names) throws IOException {
        var bytes = new ByteArrayOutputStream();
        try (var jar = new JarOutputStream(bytes)) {
            for (String name : names) {
                JarEntry entry = new JarEntry(name);
                entry.setTime(time);
                jar.putNextEntry(entry);
                jar.write(("вміст " + name).getBytes("UTF-8"));
                jar.closeEntry();
            }
        }
        return bytes.toByteArray();
    }

    static boolean same(byte[] a, byte[] b) throws Exception {
        var sha = MessageDigest.getInstance("SHA-256");
        return Arrays.equals(sha.digest(a), sha.digest(b));
    }

    public static void main(String[] args) throws Exception {
        long monday = 1_699_900_000_000L;
        long tuesday = monday + 86_400_000;
        byte[] first = pack(monday, "A.class", "B.class");

        System.out.println("інший день:    "
                + same(first, pack(tuesday, "A.class", "B.class")));
        System.out.println("інший порядок: "
                + same(first, pack(monday, "B.class", "A.class")));
        System.out.println("усе те саме:   "
                + same(first, pack(monday, "A.class", "B.class")));
    }
}
```
```output
інший день:    false
інший порядок: false
усе те саме:   true
```

Кожен запис в архіві має час зміни, і його достатньо, щоб хеш став іншим. Збірку, яка дає той самий файл до останнього біта, називають **відтворюваною** (reproducible build). Для цього час записів фіксують (у Maven є властивість `project.build.outputTimestamp`), а файли сортують. Навіщо така прискіпливість? Лише тоді стороння людина може зібрати вашу програму сама, порівняти хеш і переконатися, що до оприлюдненого архіву нічого не підмішали.

> [!WARNING]
> Кожна залежність — це чужий код, який виконується з правами вашої програми, а чужий плагін виконується ще й під час збирання. Перевіряйте назву літера за літерою: зловмисники публікують схожі імена в надії на описку. Оновлюйте вчасно: переліки відомих вразливостей публічні, і читають їх не тільки захисники. І питайте себе, чи варта заради одного методу на п'ять рядків ціла бібліотека.

## А в JavaDroid

На телефоні ні Maven, ні Gradle цілком не запускаються, тож JavaDroid читає їхні описи сам. Під час створення Java-проєкту ви обираєте один із двох форматів. Далі програма розбирає `pom.xml` або `build.gradle`, будує дерево залежностей за правилом Maven («ближчий перемагає»), завантажує архіви з Maven Central, звіряє їхні хеші SHA-1 і передає все компіляторові. Фази `compile`, `test`, `package`, `install`, `clean` працюють.

Межа проходить там, де сценарій Gradle стає справжньою програмою. JavaDroid розуміє залежності, змінні, каталог версій `libs.versions.toml`, але довільних плагінів і власних задач не виконує, а wrapper йому ні до чого. Проєкт зі звичайним описом можна почати на телефоні, а продовжити на комп'ютері, і жодного файла змінювати не доведеться.

:::quiz
Команда оголосила залежність як `ua.lib:charts:1.+`. У понеділок збірка працювала, у середу впала, хоча в Git нічого не змінилося. Що сталося?
- [ ] Зіпсувався локальний кеш, треба видалити `~/.gradle`
- [x] Вийшла нова версія 1.x, і збірка взяла її
- [ ] Gradle порівняв версії як рядки й узяв старішу
- [ ] Транзитивна залежність виявилася ближчою до кореня
! `1.+` означає «найновіша з першої лінійки», і відповідь на це питання залежить від дня. Обіцянка SemVer про сумісність дається людьми, і вони помиляються. Точна версія `1.4.2` зробила б оновлення свідомою зміною, яку видно в історії Git.
:::

:::exercise Версії по-дорослому
Напишіть метод `compare(String a, String b)`, який порівнює версії й повертає від'ємне число, нуль або додатне.

Правила: версія — це числа через крапку, після яких може стояти хвіст через дефіс, наприклад `2.1.0-rc1`. Числа порівнюються *як числа* зліва направо, відсутнє число вважається нулем (`1.2` дорівнює `1.2.0`). Якщо всі числа рівні, то версія з хвостом менша за версію без хвоста, а два хвости порівнюються як рядки.

Програма відсортує список і надрукує його, а тоді надрукує результат порівняння `1.2` і `1.2.0`.

@hint `a.split("-", 2)` відділить числа від хвоста. Довжина масиву скаже, чи є хвіст.
@hint Крапка в регулярному виразі означає «будь-який символ», тож ділити треба за `"\\."`.
@hint Ідіть до більшої з двох довжин: `int x = i < p.length ? Integer.parseInt(p[i]) : 0;`

```java starter
import java.util.*;

public class Main {
    static int compare(String a, String b) {
        return a.compareTo(b);   // TODO
    }

    public static void main(String[] args) {
        List<String> versions = new ArrayList<>(List.of(
                "2.10.0", "2.9.0", "3.0.0", "2.9",
                "3.0.0-rc2", "3.0.0-beta", "2.9.1", "10.0"));
        versions.sort(Main::compare);
        versions.forEach(System.out::println);
        System.out.println(compare("1.2", "1.2.0"));
    }
}
```
```java solution
import java.util.*;

public class Main {
    static int compare(String a, String b) {
        String[] left = a.split("-", 2);
        String[] right = b.split("-", 2);
        String[] p = left[0].split("\\.");
        String[] q = right[0].split("\\.");
        for (int i = 0; i < Math.max(p.length, q.length); i++) {
            int x = i < p.length ? Integer.parseInt(p[i]) : 0;
            int y = i < q.length ? Integer.parseInt(q[i]) : 0;
            if (x != y) return Integer.compare(x, y);
        }
        if (left.length == 1 || right.length == 1) {
            return Integer.compare(right.length, left.length);
        }
        return left[1].compareTo(right[1]);
    }

    public static void main(String[] args) {
        List<String> versions = new ArrayList<>(List.of(
                "2.10.0", "2.9.0", "3.0.0", "2.9",
                "3.0.0-rc2", "3.0.0-beta", "2.9.1", "10.0"));
        versions.sort(Main::compare);
        versions.forEach(System.out::println);
        System.out.println(compare("1.2", "1.2.0"));
    }
}
```
```output
2.9.0
2.9
2.9.1
2.10.0
3.0.0-beta
3.0.0-rc2
3.0.0
10.0
0
```
:::

## Підсумок

- Бібліотеку визначають координати `група:артефакт:версія`, і з них складається шлях у сховищі.
- Maven описує проєкт даними й веде його фіксованими фазами. Gradle описує програмою й виконує граф задач, пропускаючи те, що не змінилося.
- Транзитивні залежності приходять самі. З двох версій Maven бере ближчу до кореня, Gradle — новішу, і жоден не гарантує сумісності.
- Область (`test`, `runtime`, `provided`) каже, на який classpath потрапить залежність.
- Точні версії, wrapper і фіксований час записів роблять збірку відтворюваною.

У ланцюжку фаз між `compile` і `package` стоїть `test`, і ми досі не питали, звідки ті тести беруться. Саме час навчитися їх писати.
