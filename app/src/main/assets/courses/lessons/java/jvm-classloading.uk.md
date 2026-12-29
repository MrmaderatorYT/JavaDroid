# Завантаження класів

Рано чи пізно в журналі якогось сервера вам трапиться повідомлення, від якого хочеться протерти очі:

```text
java.lang.ClassCastException: class shop.Order cannot be cast
to class shop.Order (shop.Order is in unnamed module of loader
'plugin-7' @5e2de80c; shop.Order is in unnamed module of
loader 'app')
```

Замовлення не можна привести до замовлення. Те саме ім'я, той самий файл, навіть ті самі байти, а JVM наполягає, що це два різні класи. І має рацію. До кінця уроку ви навчитеся викликати цю помилку навмисно, а головне, зрозумієте, чому без неї не існувало б ні плагінів, ні серверів застосунків, ні безпечної стандартної бібліотеки.

Для початку відкиньмо звичну думку, що програма спершу «завантажується», а потім «виконується». Файли `.class` лежать на диску, доки не знадобляться. JVM читає їх по одному, у ту мить, коли код уперше до них звернувся. Навіть найкоротша програма тягне за собою сотні класів бібліотеки:

```java run jvm
import java.lang.management.ManagementFactory;

public class Main {
    static class Rare {
        static String word() { return "ось і я"; }
    }

    public static void main(String[] args) {
        var classes = ManagementFactory.getClassLoadingMXBean();
        System.out.println("на старті: "
                + classes.getLoadedClassCount());

        long before = classes.getTotalLoadedClassCount();
        System.out.println(Rare.word());
        long after = classes.getTotalLoadedClassCount();
        System.out.println("додалося: " + (after - before));
    }
}
```
```output any
на старті: 768
ось і я
додалося: 2
```

Клас `Rare` з'явився в пам'яті не раніше, ніж ми попросили в нього слово. Приріст може бути й більшим за одиницю: дорогою JVM довантажує власні допоміжні класи.

## Три кроки від файла до життя

Шлях класу складається з трьох етапів, і специфікація JVM чітко їх розділяє:

```text
 завантаження      зв'язування            ініціалізація
┌────────────┐   ┌─────────────────┐    ┌───────────────┐
│ знайти     │   │ перевірка       │    │ значення      │
│ байти,     │──▶│ підготовка      │───▶│ статичних     │
│ зробити з  │   │ розв'язання     │    │ полів і блоки │
│ них Class  │   │ посилань        │    │ static { }    │
└────────────┘   └─────────────────┘    └───────────────┘
```

**Завантаження** (loading) знаходить байти класу й робить із них об'єкт типу `Class`. Звідки байти взялися, JVM байдуже: з диска, з архіву JAR, з мережі, зі звичайного масиву.

**Зв'язування** (linking) має три частини:

- *перевірка* (verification): верифікатор доводить, що байткод не зламає JVM. Його ми вже зустрічали на початку курсу;
- *підготовка* (preparation): під статичні поля виділяють місце й заповнюють його нулями, `false` і `null`;
- *розв'язання* (resolution): символьні посилання на кшталт «метод `word` класу `Rare`» замінюють на прямі. HotSpot робить це ліниво, коли інструкція виконується вперше.

**Ініціалізація** (initialization) виконує те, що ви самі написали: присвоєння статичних полів і блоки `static`, згори вниз.

Різницю між підготовкою та ініціалізацією можна побачити неозброєним оком. Ось клас із прихованою пасткою:

```java run
public class Main {
    static class Settings {
        static final Settings INSTANCE = new Settings();
        static int limit = 100;

        final int copy;
        Settings() { copy = limit; }
    }

    public static void main(String[] args) {
        System.out.println("limit = " + Settings.limit);
        System.out.println("copy  = " + Settings.INSTANCE.copy);
    }
}
```
```output
limit = 100
copy  = 0
```

Коли конструктор читав `limit`, підготовка вже відбулася, а черга до рядка `limit = 100` ще не дійшла. Тому він застав там нуль. Поміняйте два рядки місцями, і обидва числа стануть сотнею.

Етапи можна й розділити вручну. Метод `Class.forName` із трьома аргументами дозволяє завантажити клас, *не* ініціалізуючи його:

```java run
public class Main {
    public static void main(String[] args) throws Exception {
        ClassLoader loader = Main.class.getClassLoader();

        Class<?> type = Class.forName("Heavy", false, loader);
        System.out.println("завантажено: " + type.getName());

        Class.forName("Heavy", true, loader);
        System.out.println("тепер ще й ініціалізовано");
    }
}

class Heavy {
    static { System.out.println("  працює static-блок"); }
}
```
```output
завантажено: Heavy
  працює static-блок
тепер ще й ініціалізовано
```

Ініціалізація відбувається рівно один раз, і JVM бере на неї внутрішній замок. Якщо два потоки одночасно вперше звернуться до класу, один виконає `static`-блок, а другий зачекає. Саме на цьому тримається лінивий одинак із розділу про багатопотоковість.

:::quiz
Клас містить `static int retries = 5;`. Чому дорівнює `retries` після підготовки, але до ініціалізації?
- [ ] 5, бо значення записано у файлі класу
- [x] 0
- [ ] Поля ще не існує, тож читання дало б помилку
- [ ] Випадкове число, яке лежало в пам'яті
! Підготовка виділяє місце й заповнює його нулями, а п'ятірку запише вже ініціалізація. Інакше виглядають лише константи `static final` з відомим компілятору значенням: `javac` підставляє саме число всюди, де їх читають. Випадкового сміття в Java-полях не буває ніколи.
:::

## Хто приносить байти

Завантаженням займаються особливі об'єкти, **завантажувачі класів** (class loaders). У звичайній JVM їх щонайменше три, і вони складають ланцюжок:

```java run jvm
import java.sql.Driver;

public class Main {
    public static void main(String[] args) {
        System.out.println("String:  "
                + String.class.getClassLoader());
        System.out.println("Driver:  "
                + Driver.class.getClassLoader().getName());

        ClassLoader loader = Main.class.getClassLoader();
        while (loader != null) {
            System.out.println("  " + loader.getClass().getSimpleName());
            loader = loader.getParent();
        }
        System.out.println("  null");
    }
}
```
```output any
String:  null
Driver:  platform
  URLClassLoader
  AppClassLoader
  PlatformClassLoader
  null
```

- **Bootstrap** приносить серцевину бібліотеки: модуль `java.base` з `Object`, `String` і колекціями, а ще кілька модулів JDK, як-от `java.logging` і `java.desktop`. Він написаний не на Java, а всередині самої JVM, тож замість об'єкта ви отримуєте `null`.
- **Platform** відповідає за багато інших модулів JDK, наприклад `java.sql` і `java.net.http`.
- **Application** читає ваш classpath (і кілька модулів з інструментами JDK).

На комп'ютері ланцюжок почався б з `AppClassLoader`. А тут попереду стоїть ще один: JavaDroid компілює приклад на льоту й завантажує його через окремий `URLClassLoader`. Тобто ви вже давно користуєтеся додатковим завантажувачем і досі цього не помічали.

### Спершу запитай батька

Коли завантажувача просять про клас, він не кидається шукати файл. Правило інше: спершу запитай *батька*, і тільки якщо той не знайшов, шукай сам. Це **делегування**. Ось що робить `ClassLoader.loadClass`, якщо прибрати дрібниці:

```java
protected Class<?> loadClass(String name) throws ClassNotFoundException {
    Class<?> found = findLoadedClass(name);   // уже завантажував?
    if (found == null) {
        try {
            found = parent.loadClass(name);   // запитати батька
        } catch (ClassNotFoundException e) {
            found = findClass(name);          // шукати самому
        }
    }
    return found;
}
```

Простежмо, як завантажувач застосунку шукає `java.lang.String`:

```text
 Application    «є String?»  ──▶  запитаю батька
 Platform       «є String?»  ──▶  запитаю батька
 Bootstrap      «є String!»  ──▶  Class<String>
                                       │
 Application  ◀────────────────────────┘
```

Навіщо така церемонія? По-перше, заради **безпеки**. Припустімо, хтось поклав у ваш classpath власний `java.lang.String`, який надсилає паролі господареві. Нічого не вийде: питання завжди доходить до Bootstrap, а той має справжній. По-друге, заради **єдності**. Усі частини програми, хоч би які завантажувачі їх принесли, отримують той самий `String` і можуть обмінюватися рядками.

А якщо не питати батька й визначити клас власноруч? JVM передбачила й це:

```java run jvm
public class Main {
    static class Burglar extends ClassLoader {
        void breakIn() {
            byte[] anything = new byte[10];
            defineClass("java.lang.Evil", anything, 0, 10);
        }
    }

    public static void main(String[] args) {
        try {
            new Burglar().breakIn();
        } catch (SecurityException e) {
            System.out.println(e.getMessage());
        }
    }
}
```
```output
Prohibited package name: java.lang
```

До байтів справа навіть не дійшла: самого імені, що починається з `java.`, вистачило для відмови.

:::quiz
У ваш classpath потрапив JAR, у якому лежить підроблений файл `java/util/ArrayList.class`. Який `ArrayList` отримає програма, запущена звичайним способом?
- [ ] Підроблений, бо classpath перевіряється першим
- [ ] Обидва, залежно від того, хто імпортує
- [x] Стандартний, бо запит спершу доходить до Bootstrap
- [ ] Жодного: JVM відмовиться стартувати
! Завантажувач застосунку питає батька, той свого, і Bootstrap віддає справжній клас. До підробки черга просто не доходить. JVM при цьому не лається, бо зайвого файла вона навіть не бачила.
:::

> [!NOTE]
> З появою модулів у Java 9 вбудовані завантажувачі трохи хитріші. Кожен пакет JDK закріплено за певним модулем, а модуль — за завантажувачем, тож запит на `java.sql.Driver` іде просто до потрібного. Мета та сама: системний клас завжди приходить з одного місця. Базовий `ClassLoader`, від якого ви успадковуєтеся, працює саме за схемою вище.

## Пишемо власний завантажувач

Щоб зробити свій завантажувач, успадкуйте `ClassLoader` і перевизначте `findClass`: дістаньте звідкись байти й передайте їх у `defineClass`. Делегування ви отримаєте у спадок.

Нам потрібен виняток із правил. Ми хочемо, щоб один конкретний клас завантажувався *заново*, хоча батько його вже має. Тому перевизначимо `loadClass`: для обраного імені працюємо самі, для решти питаємо батька. Байти візьмемо з власного `.class`-файла програми, адже він такий самий ресурс, як картинка.

```java run jvm
import java.io.IOException;
import java.io.InputStream;

public class Main {
    public interface Greeter { String greet(); }

    public static class Polite implements Greeter {
        static int calls;
        public String greet() { return "вітання №" + ++calls; }
    }

    static class Fresh extends ClassLoader {
        private final String own;

        Fresh(String own) {
            super(Main.class.getClassLoader());
            this.own = own;
        }

        @Override
        protected Class<?> loadClass(String name, boolean resolve)
                throws ClassNotFoundException {
            if (!name.equals(own)) return super.loadClass(name, resolve);
            Class<?> ready = findLoadedClass(name);
            if (ready != null) return ready;
            byte[] code = bytesOf(name);
            return defineClass(name, code, 0, code.length);
        }
    }

    static byte[] bytesOf(String name) {
        try (InputStream in = Main.class.getResourceAsStream(
                "/" + name + ".class")) {
            return in.readAllBytes();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    public static void main(String[] args) throws Exception {
        String name = Polite.class.getName();
        Class<?> a = new Fresh(name).loadClass(name);
        Class<?> b = new Fresh(name).loadClass(name);

        System.out.println(a.getName() + " і " + b.getName());
        System.out.println("той самий клас? " + (a == b));

        Greeter first = (Greeter) a.getConstructor().newInstance();
        Greeter second = (Greeter) b.getConstructor().newInstance();
        System.out.println(first.greet() + ", " + first.greet());
        System.out.println(second.greet());

        System.out.println("це Polite? " + (first instanceof Polite));
    }
}
```
```output
Main$Polite і Main$Polite
той самий клас? false
вітання №1, вітання №2
вітання №1
це Polite? false
```

Справжній `loadClass` ще й бере замок `getClassLoadingLock(name)`, щоб два потоки не визначали той самий клас одночасно. У нас потік один, тож ми його пропустили.

А тепер до результату. Тут сталося кілька важливих речей. Розгляньмо їх по черзі.

**Класів тепер три.** Один `Polite` завантажено звичайним шляхом, ще два зробили наші завантажувачі. Байти однакові, імена однакові, а об'єкти `Class` різні. Для JVM тотожність класу — це *пара* «ім'я + завантажувач, який його визначив».

**Статичні поля в кожного свої.** Лічильник `calls` другого класу не знає про перші два виклики. «Одне на всю програму» насправді означає «одне на кожен клас», а класів із цим іменем уже кілька.

**`instanceof` каже `false`.** У тексті програми `Polite` — це той клас, який бачить завантажувач `Main`. Об'єкт же належить іншому. Саме звідси виросло повідомлення про замовлення, яке не можна привести до замовлення.

**А інтерфейс `Greeter` спільний.** Його завантажувач `Fresh` сам не чіпав, а попросив у батька. Тому приведення до `Greeter` працює. Запам'ятайте цю схему, бо на ній стоять усі системи плагінів:

```text
          батько: спільний інтерфейс Greeter
             ▲                      ▲
             │                      │
      завантажувач 1         завантажувач 2
      Polite (своя           Polite (своя
      копія, свої static)    копія, свої static)
```

Контракт лежить угорі, у спільного батька. Реалізації — внизу, ізольовані одна від одної. Один плагін може мати бібліотеку версії 1.0, другий — версії 3.0, і вони не посваряться.

> [!WARNING]
> Якщо реалізацію плагіна *ще й* покласти в classpath основної програми, делегування знайде її в батька, і вся ізоляція зникне непомітно. А якщо плагін принесе власну копію інтерфейсу `Greeter`, приведення впаде з тією самою дивною помилкою. Спільне має бути рівно в одному місці.

:::quiz
Об'єкт `o` створено з класу `shop.Order`, який завантажив завантажувач плагіна. Основна програма має власний `shop.Order` і виконує `(Order) o`. Коли це спрацює?
- [ ] Завжди, бо повні імена класів однакові
- [ ] Коли байти обох файлів збігаються до останнього
- [ ] Коли в класу є `serialVersionUID`
- [x] Коли завантажувач плагіна не визначав клас сам, а взяв його в спільного батька
! JVM порівнює не імена й не байти, а самі об'єкти `Class`. Однаковий він буде лише тоді, коли клас визначив той самий завантажувач. `serialVersionUID` стосується серіалізації, а не приведення типів.
:::

## Гаряча заміна

Клас, який JVM уже визначила, не можна «перечитати» з диска: завантажувач віддаватиме ту саму копію, хоч би що ви зробили з файлом. Але ніхто не забороняє взяти *новий* завантажувач. Старий разом зі старими класами лишиться сам по собі, і щойно на нього зникнуть посилання, його прибере збирач сміття. Так працює перезавантаження застосунку на сервері без зупинки процесу.

Нову версію класу зазвичай компілюють. Щоб не тягнути в урок компілятор, зробимо підступніше: підправимо байти. Рядок `"v1"` лежить у файлі класу відкритим текстом, тож замінимо його на `"v2"` тієї самої довжини.

```java run jvm
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.function.Supplier;

public class Main {
    public static class Plugin implements Supplier<String> {
        public String get() { return "працює plugin-v1"; }
    }

    static class PluginLoader extends ClassLoader {
        private final byte[] code;

        PluginLoader(byte[] code) {
            super(ClassLoader.getPlatformClassLoader());
            this.code = code;
        }

        @Override
        protected Class<?> findClass(String name) {
            return defineClass(name, code, 0, code.length);
        }
    }

    @SuppressWarnings("unchecked")
    static Supplier<String> start(byte[] code) throws Exception {
        Class<?> type = new PluginLoader(code).loadClass("Main$Plugin");
        return (Supplier<String>) type.getConstructor().newInstance();
    }

    public static void main(String[] args) throws Exception {
        byte[] v1;
        try (InputStream in =
                Main.class.getResourceAsStream("/Main$Plugin.class")) {
            v1 = in.readAllBytes();
        }
        var latin = StandardCharsets.ISO_8859_1;
        byte[] v2 = new String(v1, latin)
                .replace("plugin-v1", "plugin-v2").getBytes(latin);

        Supplier<String> plugin = start(v1);
        System.out.println(plugin.get());

        Supplier<String> old = plugin;
        plugin = start(v2);              // «оновили» на ходу
        System.out.println(plugin.get());
        System.out.println("старий ще живий: " + old.get());
    }
}
```
```output
працює plugin-v1
працює plugin-v2
старий ще живий: працює plugin-v1
```

Цього разу ми перевизначили лише `findClass`, а батьком призначили платформовий завантажувач. Він про `Main$Plugin` нічого не знає, тож делегування чесно не знаходить клас і повертається до нас. Спільним контрактом тут слугує стандартний `Supplier`.

Останній рядок показує й темний бік. Поки десь лишилося посилання на *один* об'єкт старої версії, живе його клас, а з ним завантажувач, а з ним **усі** класи, які той колись визначив:

```text
 old ─▶ об'єкт ─▶ Class ─▶ завантажувач ─▶ усі його класи
```

Забутий потік чи слухач тримає в пам'яті цілий застосунок. Після десятка перезавантажень Metaspace закінчується. Тепер ви знаєте, звідки брався `OutOfMemoryError: Metaspace` у розділі про помилки.

> [!DEEP]
> Чи не можна обійтися без зайвих завантажувачів? Налагоджувач уміє замінювати *тіла методів* у вже завантаженому класі, але додати поле чи метод не дозволяє. А для класів, які бібліотеки генерують сотнями, є ще легший шлях: приховані класи (`Lookup.defineHiddenClass`, Java 15). Їх не знайти за іменем, і вони можуть зникнути раніше за свій завантажувач. Приховані, до речі, і класи ваших лямбд.

## Коли класу немає

Дві помилки, які плутають найчастіше, тепер легко розрізнити за етапом:

- `ClassNotFoundException`: хтось *попросив клас за іменем*, наприклад через `Class.forName` чи `loadClass`, і весь ланцюжок відповів «не знаю». Це перевірюваний виняток: ім'я прийшло ззовні, тож помилка очікувана.
- `NoClassDefFoundError`: клас *був* під час компіляції, код на нього посилається, а під час розв'язання посилання його не виявилося. Або він є, але його ініціалізація колись уже впала.

Якщо у складній системі клас «точно є, а JVM не бачить», поставте запитання: *який завантажувач його шукає?* Батько не бачить класів дитини, і в цьому найчастіше й причина. Коли бібліотека з верхнього завантажувача мусить дістатися до ваших класів, вона користується **контекстним завантажувачем** потоку, `Thread.currentThread().getContextClassLoader()`. Його туди кладе той, хто запустив застосунок.

## А на Android

ART працює з DEX, тому `defineClass` із байтами `.class` там не діє і кидає `UnsupportedOperationException`. Самі ж завантажувачі є, і принцип делегування той самий:

- `BootClassLoader` приносить класи системи;
- `PathClassLoader` читає APK вашого застосунку;
- `DexClassLoader` завантажує код із довільного файла, а `InMemoryDexClassLoader` (Android 8) — просто з пам'яті.

Приклади без позначки JVM у цьому курсі JavaDroid виконує саме так: ECJ робить `.class`, D8 перетворює їх на DEX, а `DexClassLoader` приносить результат у живий процес застосунку.

> [!WARNING]
> Код, завантажений на ходу, виконується з усіма правами вашого застосунку. Тому Android 14 вимагає, щоб такий DEX-файл був доступний лише для читання, а правила Google Play забороняють довантажувати виконуваний код повз магазин.

:::exercise Зашифрований клас
Масив `vault` містить байти класу `Main$Secret`, але кожен байт змінено операцією `^ KEY`. Допишіть метод `findClass` у `VaultLoader`:

- якщо ім'я не `Main$Secret`, киньте `ClassNotFoundException` з цим іменем;
- інакше розшифруйте байти в *новий* масив (ще раз `^ KEY`) і визначте клас.

Решта програми готова. Правильний розв'язок надрукує таємницю та повідомлення про невідомий клас.

@hint `^` двічі з тим самим ключем повертає початкове значення: `(byte) (b ^ KEY)`.
@hint Результат `findClass` — це те, що повернув `defineClass(name, plain, 0, plain.length)`.

```java starter jvm
import java.io.InputStream;
import java.util.concurrent.Callable;

public class Main {
    static final int KEY = 0x5A;

    public static class Secret implements Callable<String> {
        public String call() { return "скарб під старою липою"; }
    }

    static class VaultLoader extends ClassLoader {
        private final byte[] vault;

        VaultLoader(byte[] vault) {
            super(ClassLoader.getPlatformClassLoader());
            this.vault = vault;
        }

        @Override
        protected Class<?> findClass(String name)
                throws ClassNotFoundException {
            throw new ClassNotFoundException("TODO");
        }
    }

    static byte[] lock() throws Exception {
        try (InputStream in =
                Main.class.getResourceAsStream("/Main$Secret.class")) {
            byte[] code = in.readAllBytes();
            for (int i = 0; i < code.length; i++) code[i] ^= KEY;
            return code;
        }
    }

    public static void main(String[] args) throws Exception {
        VaultLoader loader = new VaultLoader(lock());
        for (String name : new String[]{"Main$Secret", "Main$Gold"}) {
            try {
                Class<?> type = loader.loadClass(name);
                Object secret = type.getConstructor().newInstance();
                System.out.println(((Callable<?>) secret).call());
            } catch (ClassNotFoundException e) {
                System.out.println("немає: " + e.getMessage());
            }
        }
    }
}
```
```java solution jvm
import java.io.InputStream;
import java.util.concurrent.Callable;

public class Main {
    static final int KEY = 0x5A;

    public static class Secret implements Callable<String> {
        public String call() { return "скарб під старою липою"; }
    }

    static class VaultLoader extends ClassLoader {
        private final byte[] vault;

        VaultLoader(byte[] vault) {
            super(ClassLoader.getPlatformClassLoader());
            this.vault = vault;
        }

        @Override
        protected Class<?> findClass(String name)
                throws ClassNotFoundException {
            if (!name.equals("Main$Secret")) {
                throw new ClassNotFoundException(name);
            }
            byte[] plain = new byte[vault.length];
            for (int i = 0; i < plain.length; i++) {
                plain[i] = (byte) (vault[i] ^ KEY);
            }
            return defineClass(name, plain, 0, plain.length);
        }
    }

    static byte[] lock() throws Exception {
        try (InputStream in =
                Main.class.getResourceAsStream("/Main$Secret.class")) {
            byte[] code = in.readAllBytes();
            for (int i = 0; i < code.length; i++) code[i] ^= KEY;
            return code;
        }
    }

    public static void main(String[] args) throws Exception {
        VaultLoader loader = new VaultLoader(lock());
        for (String name : new String[]{"Main$Secret", "Main$Gold"}) {
            try {
                Class<?> type = loader.loadClass(name);
                Object secret = type.getConstructor().newInstance();
                System.out.println(((Callable<?>) secret).call());
            } catch (ClassNotFoundException e) {
                System.out.println("немає: " + e.getMessage());
            }
        }
    }
}
```
```output
скарб під старою липою
немає: Main$Gold
```
:::

До речі, захист із цієї вправи існує хіба що для краси. Ключ лежить поруч із замком, а розшифрований клас можна вийняти з пам'яті звичайним налагоджувачем.

## Підсумок

- Клас проходить завантаження, зв'язування та ініціалізацію, і все це відбувається ліниво, при першій потребі.
- Підготовка заповнює статичні поля нулями, а ваші значення записує ініціалізація. Вона виконується один раз під замком.
- Завантажувачі складають ланцюжок і спершу питають батька. Тому `java.lang.String` неможливо підмінити.
- Тотожність класу — це ім'я разом із завантажувачем. Однакові байти від двох завантажувачів дають два різні класи з окремими статичними полями.
- Гаряча заміна — це новий завантажувач, а не перечитаний клас. Стара версія живе, доки на неї хтось посилається.

Клас завантажено, час створювати об'єкти. Наступний урок покаже, скільки байтів вони насправді займають і де саме в пам'яті JVM лежать.
