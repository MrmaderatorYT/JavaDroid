# Проєкт: мініатюрний контейнер залежностей і тестовий фреймворк

Відкрийте будь-який великий проєкт на Java, і ви побачите код, який ніхто не викликає. Клас `OrderService` має конструктор із трьома параметрами, а `new OrderService(…)` не написано ніде. Метод `addsTwoNumbers()` позначено `@Test`, а викликів його немає в усьому проєкті. І все працює.

Новачкам кажуть: «Це магія Spring» або «JUnit сам знайде». Нам магія не потрібна, бо всі її деталі ми вже маємо: класи як об'єкти, анотації, виклик через рефлексію. У цьому уроці зберемо обидва фреймворки в мініатюрі. Кожен крок буде робочою програмою, а наприкінці вони зустрінуться.

## Частина перша: контейнер залежностей

### Навіщо він узагалі

Ось магазин, складений руками:

```java
Clock clock = new Clock();
Storage storage = new Storage(clock);
Mailer mailer = new Mailer();
OrderService orders = new OrderService(storage, mailer, clock);
```

Кожен клас отримує те, що йому потрібно, через конструктор, а не створює сам. Це **впровадження залежностей** (dependency injection), і воно чудове: у тесті замість справжнього `Mailer` можна передати підробку. Нічого, крім звичайних конструкторів, для цього не треба.

Незручність з'являється пізніше. Коли класів двісті, код складання розростається на сотні рядків, і кожна зміна конструктора змушує його переписувати. Але придивіться: у цьому коді немає жодного *рішення*. Конструктор уже каже, що йому потрібно. Порядок створення випливає з параметрів. Таку роботу може зробити машина.

```text
OrderService ──▶ Storage ──▶ Clock
     │  │                      ▲
     │  └──────────────────────┘
     └─────────▶ Mailer
```

Це граф, і його треба обійти в глибину: щоб створити об'єкт, спершу створи все, що стоїть у нього в конструкторі.

### Крок 1: рекурсія, що складає об'єкти

```java run
import java.lang.reflect.Constructor;
import java.util.HashMap;
import java.util.Map;

public class Main {
    static class Container {
        private final Map<Class<?>, Object> ready = new HashMap<>();

        <T> T get(Class<T> type) throws ReflectiveOperationException {
            Object instance = ready.get(type);
            if (instance == null) {
                instance = create(type);
                ready.put(type, instance);
            }
            return type.cast(instance);
        }

        private Object create(Class<?> type)
                throws ReflectiveOperationException {
            Constructor<?> maker = type.getDeclaredConstructors()[0];
            Class<?>[] needs = maker.getParameterTypes();
            Object[] args = new Object[needs.length];
            for (int i = 0; i < needs.length; i++) {
                args[i] = get(needs[i]);         // рекурсія
            }
            System.out.println("створюю " + type.getSimpleName());
            maker.setAccessible(true);
            return maker.newInstance(args);
        }
    }

    static class Clock { }
    static class Mailer { }
    static class Storage {
        final Clock clock;
        Storage(Clock clock) { this.clock = clock; }
    }
    static class OrderService {
        final Storage storage;
        final Mailer mailer;
        final Clock clock;
        OrderService(Storage storage, Mailer mailer, Clock clock) {
            this.storage = storage;
            this.mailer = mailer;
            this.clock = clock;
        }
    }

    public static void main(String[] args) throws Exception {
        OrderService orders = new Container().get(OrderService.class);
        System.out.println("один годинник на всіх: "
                + (orders.clock == orders.storage.clock));
    }
}
```
```output
створюю Clock
створюю Storage
створюю Mailer
створюю OrderService
один годинник на всіх: true
```

Два десятки рядків, і порядок знайшовся сам: спершу `Clock`, бо його потребує `Storage`. Мапа `ready` стежить, щоб кожен клас мав один примірник на контейнер. У Spring це звуть singleton scope, і саме так поводяться його об'єкти за замовчуванням.

> [!WARNING]
> Руки тягнуться замінити п'ять рядків у `get` на один: `ready.computeIfAbsent(type, this::create)`. Не можна! `create` рекурсивно викликає `get`, а той змінює ту саму мапу посеред її власної операції. `HashMap` помітить це й кине `ConcurrentModificationException`.

:::quiz
Контейнер створює `OrderService(Storage, Mailer, Clock)`, а `Storage` теж потребує `Clock`. Чому `Clock` створено лише раз?
- [ ] Конструктор `Clock` дозволяє тільки один виклик
- [x] Коли до нього дійшла черга вдруге, `get` знайшов готовий об'єкт у мапі
- [ ] Рефлексія кешує результати `newInstance`
- [ ] Обхід графа ніколи не проходить через одну вершину двічі
! Обхід якраз приходить до `Clock` двічі: через `Storage` і напряму. Але другого разу рекурсія зупиняється на перевірці мапи. `newInstance` щоразу створив би новий об'єкт.
:::

### Крок 2: інтерфейси, вибір конструктора й цикли

Наш контейнер поки що наївний. Ось три речі, які його зламають:

1. **Інтерфейс.** Попросіть `Mailer`, якщо це інтерфейс, — конструкторів немає, отримаєте `ArrayIndexOutOfBoundsException`. Контейнерові треба сказати, яку реалізацію брати: `bind(Mailer.class, SmtpMailer.class)`.
2. **Кілька конструкторів.** Брати перший-ліпший не можна, бо порядок у рефлексії не гарантовано. Нехай автор класу позначить потрібний анотацією `@Inject`.
3. **Цикл.** `Chicken` потребує `Egg`, `Egg` потребує `Chicken`. Рекурсія піде по колу до `StackOverflowError`.

Останній випадок найцікавіший. Створити такі об'єкти через конструктори *неможливо в принципі*: кожному потрібен уже готовий інший. Тож завдання контейнера не розв'язати цикл, а зрозуміло про нього розповісти. Триматимемо список класів, які створюються просто зараз. Якщо натрапили на клас, що вже є у списку, коло замкнулося, і весь шлях у нас на руках:

```java run
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.reflect.Constructor;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class Main {
    @Retention(RetentionPolicy.RUNTIME)
    @interface Inject { }

    static class WiringException extends RuntimeException {
        WiringException(String message) { super(message); }
        WiringException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    static class Container {
        private final Map<Class<?>, Class<?>> bindings = new HashMap<>();
        private final Map<Class<?>, Object> ready = new HashMap<>();
        private final List<Class<?>> path = new ArrayList<>();

        <T> Container bind(Class<T> what, Class<? extends T> with) {
            bindings.put(what, with);
            return this;
        }

        <T> T get(Class<T> asked) {
            Class<?> type = bindings.getOrDefault(asked, asked);
            Object instance = ready.get(type);
            if (instance == null) {
                if (path.contains(type)) {
                    throw new WiringException("коло: " + route(type));
                }
                path.add(type);
                try {
                    instance = create(type);
                } finally {
                    path.remove(path.size() - 1);
                }
                ready.put(type, instance);
            }
            return asked.cast(instance);
        }

        private Object create(Class<?> type) {
            if (type.isInterface()) {
                throw new WiringException("немає реалізації: " + route(null));
            }
            Constructor<?> maker = choose(type);
            Class<?>[] needs = maker.getParameterTypes();
            Object[] args = new Object[needs.length];
            for (int i = 0; i < needs.length; i++) args[i] = get(needs[i]);
            try {
                maker.setAccessible(true);
                return maker.newInstance(args);
            } catch (ReflectiveOperationException e) {
                throw new WiringException("не створюється: "
                        + route(null), e);
            }
        }

        private Constructor<?> choose(Class<?> type) {
            Constructor<?>[] all = type.getDeclaredConstructors();
            if (all.length == 1) return all[0];
            for (Constructor<?> c : all) {
                if (c.isAnnotationPresent(Inject.class)) return c;
            }
            throw new WiringException("який конструктор? " + route(null));
        }

        private String route(Class<?> last) {
            var names = new ArrayList<String>();
            for (Class<?> type : path) names.add(type.getSimpleName());
            if (last != null) names.add(last.getSimpleName());
            return String.join(" -> ", names);
        }
    }

    interface Mailer { String send(String text); }
    static class SmtpMailer implements Mailer {
        public String send(String text) { return "SMTP: " + text; }
    }
    static class Shop {
        final Mailer mailer;
        final int limit;
        Shop(Mailer mailer, int limit) {
            this.mailer = mailer;
            this.limit = limit;
        }
        @Inject Shop(Mailer mailer) { this(mailer, 10); }
    }

    static class Chicken { Chicken(Egg egg) { } }
    static class Egg { Egg(Farm farm) { } }
    static class Farm { Farm(Chicken chicken) { } }

    static void attempt(Container container, Class<?> type) {
        try {
            container.get(type);
            System.out.println("готово: " + type.getSimpleName());
        } catch (WiringException e) {
            System.out.println(e.getMessage());
        }
    }

    public static void main(String[] args) {
        attempt(new Container(), Shop.class);
        attempt(new Container(), Farm.class);

        Container container = new Container()
                .bind(Mailer.class, SmtpMailer.class);
        attempt(container, Shop.class);
        System.out.println(container.get(Shop.class).mailer.send("чек"));
    }
}
```
```output
немає реалізації: Shop -> Mailer
коло: Farm -> Chicken -> Egg -> Farm
готово: Shop
SMTP: чек
```

Подивіться на перші два рядки. Різниця між добрим фреймворком і поганим часто саме в них. «`Shop -> Mailer`» каже не лише, *чого* бракує, а й *хто* просив. Шлях дістався нам майже задарма, адже він повторює стек рекурсії.

Якщо впаде сам конструктор, `newInstance` кине `InvocationTargetException`. Ми зберігаємо його як причину: без неї ніхто не дізнався б, що насправді зламалося.

Блок `finally` тут не прикраса. Якщо створення впаде на пів дорозі, список `path` треба повернути в попередній стан, інакше наступний запит отримає повідомлення про неіснуюче коло.

> [!DEEP]
> Spring здатен розірвати деякі цикли, якщо залежність передають не через конструктор, а записують у поле. Тоді можна створити обидва об'єкти порожніми, а потім з'єднати. Ціна — об'єкти, які певний час існують наполовину готовими. Починаючи зі Spring Boot 2.6, така поведінка типово вимкнена: цикл здебільшого означає, що в обох класах сховався третій, який треба виділити.

:::quiz
Чому контейнер виявляє цикл за списком `path`, а не перевіряє, чи клас уже траплявся під час обходу взагалі?
- [ ] Бо множина всіх пройдених класів зайняла б забагато пам'яті
- [ ] Бо мапа `ready` не зберігає інтерфейсів
- [ ] Різниці немає, список просто зручніше друкувати
- [x] Бо той самий клас можуть законно потребувати кілька інших, і це не цикл
! Годинник потрібен і сховищу, і сервісу замовлень, тож обхід приходить до нього двічі, і це нормально. Коло — це коли клас потрапляє сам до себе, тобто трапляється на *поточному* шляху від кореня.
:::

## Частина друга: тестовий фреймворк

### Крок 3: знайти й запустити

Тест — це метод, який або мовчки завершується, або кидає виняток. Решту робить фреймворк: знаходить методи з `@Test`, викликає кожен і підбиває підсумок. Є одна тонкість: **збій** і **поломка** — різні речі. Якщо перевірка не зійшлася, летить `AssertionError`, і винен код, який тестують. Якщо вилетіло щось інше, тест навіть не дійшов до перевірки.

```java run jvm
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

public class Main {
    @Retention(RetentionPolicy.RUNTIME)
    @Target(ElementType.METHOD)
    @interface Test { }

    static void assertEquals(Object expected, Object actual) {
        if (!Objects.equals(expected, actual)) {
            throw new AssertionError("чекали " + expected
                    + ", маємо " + actual);
        }
    }

    static List<Method> testsOf(Class<?> type) {
        return Arrays.stream(type.getDeclaredMethods())
                .filter(m -> m.isAnnotationPresent(Test.class))
                .sorted(Comparator.comparing(Method::getName))
                .toList();
    }

    static void run(Class<?> type) throws ReflectiveOperationException {
        int passed = 0, failed = 0, broken = 0;
        for (Method test : testsOf(type)) {
            var maker = type.getDeclaredConstructor();
            maker.setAccessible(true);
            test.setAccessible(true);
            Object suite = maker.newInstance();      // щоразу новий
            try {
                test.invoke(suite);
                passed++;
                System.out.println("[ок]     " + test.getName());
            } catch (InvocationTargetException e) {
                Throwable cause = e.getCause();
                boolean failure = cause instanceof AssertionError;
                if (failure) failed++; else broken++;
                System.out.println((failure ? "[збій]   " : "[аварія] ")
                        + test.getName() + ": " + cause.getMessage());
            }
        }
        System.out.println("пройшло " + passed + ", збоїв " + failed
                + ", аварій " + broken);
    }

    static class MathTest {
        private int counter;

        @Test void adds() { assertEquals(5, 2 + 3); }
        @Test void dividesRoundingUp() { assertEquals(4, 7 / 2); }
        @Test void survivesZero() { assertEquals(0, 1 / counter); }
        @Test void countsFromZero() { assertEquals(1, ++counter); }
        @Test void countsFromZeroAgain() { assertEquals(1, ++counter); }
        void helper() { throw new IllegalStateException("я не тест"); }
    }

    public static void main(String[] args) throws Exception {
        run(MathTest.class);
    }
}
```
```output
[ок]     adds
[ок]     countsFromZero
[ок]     countsFromZeroAgain
[збій]   dividesRoundingUp: чекали 4, маємо 3
[аварія] survivesZero: / by zero
пройшло 3, збоїв 1, аварій 1
```

Зверніть увагу на пару `countsFromZero`. Обидва тести збільшують поле `counter` й обидва бачать одиницю. Так виходить тому, що **на кожен тест створюється новий об'єкт**. Якби об'єкт був спільний, другий тест отримав би двійку, і результат залежав би від порядку. Тести, що впливають один на одного, — це окремий вид страждання: поодинці проходять, а разом падають. JUnit чинить так само, і тепер ви знаєте чому.

:::quiz
Чому виконавець тестів ловить `InvocationTargetException`, а не просто `AssertionError`?
- [ ] `AssertionError` неможливо зловити, бо це `Error`
- [x] Метод викликано через `invoke`, тож будь-який його виняток приходить загорнутим
- [ ] Щоб не зупиняти програму після першої аварії
- [ ] Так вимагає анотація `@Test`
! `Error` зловити можна, але до нас він у чистому вигляді не долітає: рефлексія загортає все, що вилетіло з викликаного методу. Блок `catch (AssertionError e)` просто ніколи б не спрацював, і перший же збій зупинив би весь прогін.
:::

### Крок 4: підготовка й зустріч двох фреймворків

Лишилося два бажання. По-перше, метод `@Before`, який виконується перед кожним тестом. По-друге, тест теж має залежності, і складати їх руками прикро, коли поруч лежить готовий контейнер. З'єднаймо їх: нехай *контейнер* створює тестовий клас. У тесті прив'яжемо підробну пошту, і `Shop` навіть не здогадається.

Контейнер візьмемо спрощений, без перевірок на цикли: ви вже бачили повний.

```java run
import java.lang.annotation.Annotation;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;

public class Main {
    // ── контейнер ──────────────────────────────────────────
    static class Container {
        private final Map<Class<?>, Class<?>> bindings = new HashMap<>();
        private final Map<Class<?>, Object> ready = new HashMap<>();

        <T> Container bind(Class<T> what, Class<? extends T> with) {
            bindings.put(what, with);
            return this;
        }

        <T> T get(Class<T> asked) throws ReflectiveOperationException {
            Class<?> type = bindings.getOrDefault(asked, asked);
            Object instance = ready.get(type);
            if (instance == null) {
                var maker = type.getDeclaredConstructors()[0];
                Class<?>[] needs = maker.getParameterTypes();
                Object[] args = new Object[needs.length];
                for (int i = 0; i < needs.length; i++) {
                    args[i] = get(needs[i]);
                }
                maker.setAccessible(true);
                instance = maker.newInstance(args);
                ready.put(type, instance);
            }
            return asked.cast(instance);
        }
    }

    // ── тести ──────────────────────────────────────────────
    @Retention(RetentionPolicy.RUNTIME) @interface Test { }
    @Retention(RetentionPolicy.RUNTIME) @interface Before { }

    static List<Method> marked(Class<?> type,
                               Class<? extends Annotation> mark) {
        List<Method> found = new ArrayList<>(Arrays.asList(
                type.getDeclaredMethods()));
        found.removeIf(m -> !m.isAnnotationPresent(mark));
        found.sort(Comparator.comparing(Method::getName));
        for (Method method : found) method.setAccessible(true);
        return found;
    }

    static boolean run(Class<?> type, Supplier<Container> setup)
            throws ReflectiveOperationException {
        int passed = 0;
        List<Method> tests = marked(type, Test.class);
        for (Method test : tests) {
            Object suite = setup.get().get(type);  // свіжий контейнер
            try {
                for (Method m : marked(type, Before.class)) m.invoke(suite);
                test.invoke(suite);
                passed++;
                System.out.println("[ок]   " + test.getName());
            } catch (InvocationTargetException e) {
                System.out.println("[збій] " + test.getName()
                        + ": " + e.getCause().getMessage());
            }
        }
        System.out.println(passed + " з " + tests.size());
        return passed == tests.size();
    }

    static void assertEquals(Object expected, Object actual) {
        if (!Objects.equals(expected, actual)) {
            throw new AssertionError("чекали " + expected
                    + ", маємо " + actual);
        }
    }

    // ── програма ───────────────────────────────────────────
    interface Mailer { void send(String text); }

    static class Shop {
        private final Mailer mailer;
        private final List<String> cart = new ArrayList<>();
        Shop(Mailer mailer) { this.mailer = mailer; }
        void add(String item) { cart.add(item); }
        void checkout() {
            if (cart.isEmpty()) return;
            mailer.send("замовлено: " + String.join(", ", cart));
            cart.clear();
        }
    }

    // ── тести програми ─────────────────────────────────────
    static class FakeMailer implements Mailer {
        final List<String> sent = new ArrayList<>();
        public void send(String text) { sent.add(text); }
    }

    static class ShopTest {
        private final Shop shop;
        private final FakeMailer mail;
        ShopTest(Shop shop, FakeMailer mail) {
            this.shop = shop;
            this.mail = mail;
        }

        @Before void fillCart() { shop.add("чай"); }

        @Test void sendsOneLetter() {
            shop.add("кава");
            shop.checkout();
            assertEquals(List.of("замовлено: чай, кава"), mail.sent);
        }
        @Test void secondCheckoutIsSilent() {
            shop.checkout();
            shop.checkout();
            assertEquals(1, mail.sent.size());
        }
        @Test void nothingBeforeCheckout() {
            assertEquals(List.of(), mail.sent);
        }
    }

    public static void main(String[] args) throws Exception {
        boolean green = run(ShopTest.class, () -> new Container()
                .bind(Mailer.class, FakeMailer.class));
        System.out.println(green ? "можна випускати" : "зачекаємо");
    }
}
```
```output
[ок]   nothingBeforeCheckout
[ок]   secondCheckoutIsSilent
[ок]   sendsOneLetter
3 з 3
можна випускати
```

Простежмо, що відбулося в одному рядку `setup.get().get(type)`. Контейнер глянув на конструктор `ShopTest`, побачив `Shop` і `FakeMailer`. Для `Shop` знадобився `Mailer`, а прив'язка вказала на `FakeMailer`. Коли черга дійшла до другого параметра, той самий об'єкт уже лежав у мапі. Тож магазин пише листи в той самий список, який потім читає тест. Жодного листа насправді не надіслано.

## Чого ми не зробили

Справжні фреймворки незрівнянно більші за наш. На що пішли їхні рядки?

- **Пошук класів.** Ми передавали `ShopTest.class` явно. Рефлексія *не вміє* відповісти на запитання «які класи є в цьому пакеті?», бо JVM дізнається про клас, лише коли завантажить його. Тому Spring і JUnit обходять теки та архіви classpath і читають файли `.class`.
- **Час життя.** Один об'єкт на програму, на запит, щоразу новий; закриття ресурсів у зворотному порядку.
- **Перехоплення.** Перш ніж віддати об'єкт, контейнер може загорнути його в проксі. Так і з'являється `@Transactional` із минулого уроку.
- **Паралельність.** Наш контейнер не потокобезпечний, бо обидві мапи звичайні.
- **Ранні помилки.** Наш контейнер знайде цикл лише під час запуску. Dagger робить ту саму роботу обробником анотацій і не дасть навіть скомпілювати програму, а заразом не потребує рефлексії. Тому на Android обирають здебільшого його.

> [!TIP]
> Впровадження залежностей і контейнер — різні речі. Перше корисне завжди: передавайте залежності в конструктор. Друге потрібне, коли складання руками справді стало тягарем. Для програми на двадцять класів два десятки рядків із `new` кращі за будь-який фреймворк.

:::quiz
Команда замінила рефлексійний контейнер на Dagger, який генерує код складання під час компіляції. Що від цього зміниться?
- [ ] Залежності більше не можна буде підмінити в тестах
- [ ] Цикли між класами стануть дозволеними
- [x] Помилки складання покаже компілятор, а програма стартуватиме швидше
- [ ] Класи більше не зможуть отримувати залежності через конструктор
! Графом і далі керують ті самі конструктори, але обходять його наперед. Тому відсутню реалізацію чи цикл видно ще до запуску, а в роботі виконується звичайний код із `new`. Цикли від цього можливими не стають, а підміна в тестах лишається.
:::

:::exercise Очікувана помилка
Перевіряти треба й те, що код *правильно падає*. Додайте анотації `@Test` елемент `expected`: клас винятку, якого тест чекає. Значення за замовчуванням `None.class` означає «винятку бути не повинно».

Правила для рядка результату:

- винятку немає й не чекали → `[ок] ім'я`;
- чекали, і вилетів виняток цього класу або його нащадка → `[ок] ім'я`;
- чекали, а його немає → `[збій] ім'я: не було` і просте ім'я очікуваного класу;
- вилетів інший виняток (або не чекали ніякого) → `[збій] ім'я: ` і просте ім'я класу, що вилетів.

Елемент `expected` і заготовку методу `verdict` вже додано. Він отримує очікуваний клас і те, що вилетіло (`null`, якщо нічого), а повертає `null` для успіху або текст після двокрапки.

@hint Чи є об'єкт примірником класу, відомого лише як `Class`, перевіряє `expected.isInstance(thrown)`.
@hint Почніть із випадку `thrown == null`: тут два варіанти залежно від того, чи дорівнює `expected` класові `None.class`.

```java starter
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.Comparator;

public class Main {
    static class None extends Throwable { }

    @Retention(RetentionPolicy.RUNTIME)
    @interface Test {
        Class<? extends Throwable> expected() default None.class;
    }

    static String verdict(Class<? extends Throwable> expected,
                          Throwable thrown) {
        return null;      // TODO
    }

    static class ParserTest {
        @Test void a_simple() { Integer.parseInt("42"); }
        @Test(expected = NumberFormatException.class)
        void b_letters() { Integer.parseInt("сорок"); }
        @Test(expected = IllegalArgumentException.class)
        void c_parentClass() { Integer.parseInt(""); }
        @Test(expected = NumberFormatException.class)
        void d_missing() { Integer.parseInt("7"); }
        @Test void e_surprise() { Object o = null; o.hashCode(); }
        @Test(expected = NullPointerException.class)
        void f_another() { Integer.parseInt("x"); }
    }

    public static void main(String[] args) throws Exception {
        Method[] methods = ParserTest.class.getDeclaredMethods();
        Arrays.sort(methods, Comparator.comparing(Method::getName));
        for (Method method : methods) {
            Test test = method.getAnnotation(Test.class);
            if (test == null) continue;
            method.setAccessible(true);
            Throwable thrown = null;
            try {
                method.invoke(new ParserTest());
            } catch (InvocationTargetException e) {
                thrown = e.getCause();
            }
            String problem = verdict(test.expected(), thrown);
            System.out.println(problem == null
                    ? "[ок] " + method.getName()
                    : "[збій] " + method.getName() + ": " + problem);
        }
    }
}
```
```java solution
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.Comparator;

public class Main {
    static class None extends Throwable { }

    @Retention(RetentionPolicy.RUNTIME)
    @interface Test {
        Class<? extends Throwable> expected() default None.class;
    }

    static String verdict(Class<? extends Throwable> expected,
                          Throwable thrown) {
        if (thrown == null) {
            return expected == None.class
                    ? null : "не було " + expected.getSimpleName();
        }
        if (expected.isInstance(thrown)) return null;
        return thrown.getClass().getSimpleName();
    }

    static class ParserTest {
        @Test void a_simple() { Integer.parseInt("42"); }
        @Test(expected = NumberFormatException.class)
        void b_letters() { Integer.parseInt("сорок"); }
        @Test(expected = IllegalArgumentException.class)
        void c_parentClass() { Integer.parseInt(""); }
        @Test(expected = NumberFormatException.class)
        void d_missing() { Integer.parseInt("7"); }
        @Test void e_surprise() { Object o = null; o.hashCode(); }
        @Test(expected = NullPointerException.class)
        void f_another() { Integer.parseInt("x"); }
    }

    public static void main(String[] args) throws Exception {
        Method[] methods = ParserTest.class.getDeclaredMethods();
        Arrays.sort(methods, Comparator.comparing(Method::getName));
        for (Method method : methods) {
            Test test = method.getAnnotation(Test.class);
            if (test == null) continue;
            method.setAccessible(true);
            Throwable thrown = null;
            try {
                method.invoke(new ParserTest());
            } catch (InvocationTargetException e) {
                thrown = e.getCause();
            }
            String problem = verdict(test.expected(), thrown);
            System.out.println(problem == null
                    ? "[ок] " + method.getName()
                    : "[збій] " + method.getName() + ": " + problem);
        }
    }
}
```
```output
[ок] a_simple
[ок] b_letters
[ок] c_parentClass
[збій] d_missing: не було NumberFormatException
[збій] e_surprise: NullPointerException
[збій] f_another: NumberFormatException
```
:::

:::exercise Новий щоразу
Не кожен об'єкт має бути один на програму. Додайте контейнерові підтримку анотації `@Fresh`: клас із нею створюється *заново* при кожному запиті й не потрапляє в мапу `ready`. Решта класів поводиться, як раніше.

Програма двічі бере кошик і двічі сховище та порівнює примірники. Клас `Cart` позначено `@Fresh`, `Storage` — ні. Правильний вивід: сховище спільне, кошики різні, а сховище всередині обох кошиків те саме.

@hint Перевірка: `type.isAnnotationPresent(Fresh.class)`.
@hint Достатньо не класти такий об'єкт у мапу. Пошук у ній тоді завжди дасть `null`, і об'єкт створиться знову.

```java starter
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.util.HashMap;
import java.util.Map;

public class Main {
    @Retention(RetentionPolicy.RUNTIME) @interface Fresh { }

    static class Container {
        private final Map<Class<?>, Object> ready = new HashMap<>();

        <T> T get(Class<T> type) throws ReflectiveOperationException {
            Object instance = ready.get(type);
            if (instance == null) {
                var maker = type.getDeclaredConstructors()[0];
                Class<?>[] needs = maker.getParameterTypes();
                Object[] args = new Object[needs.length];
                for (int i = 0; i < needs.length; i++) {
                    args[i] = get(needs[i]);
                }
                maker.setAccessible(true);
                instance = maker.newInstance(args);
                ready.put(type, instance);     // TODO: не завжди
            }
            return type.cast(instance);
        }
    }

    static class Storage { }

    @Fresh static class Cart {
        final Storage storage;
        Cart(Storage storage) { this.storage = storage; }
    }

    public static void main(String[] args) throws Exception {
        Container box = new Container();
        Cart a = box.get(Cart.class);
        Cart b = box.get(Cart.class);
        System.out.println("сховище спільне: "
                + (box.get(Storage.class) == box.get(Storage.class)));
        System.out.println("кошики різні: " + (a != b));
        System.out.println("сховище в кошиках те саме: "
                + (a.storage == b.storage));
    }
}
```
```java solution
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.util.HashMap;
import java.util.Map;

public class Main {
    @Retention(RetentionPolicy.RUNTIME) @interface Fresh { }

    static class Container {
        private final Map<Class<?>, Object> ready = new HashMap<>();

        <T> T get(Class<T> type) throws ReflectiveOperationException {
            Object instance = ready.get(type);
            if (instance == null) {
                var maker = type.getDeclaredConstructors()[0];
                Class<?>[] needs = maker.getParameterTypes();
                Object[] args = new Object[needs.length];
                for (int i = 0; i < needs.length; i++) {
                    args[i] = get(needs[i]);
                }
                maker.setAccessible(true);
                instance = maker.newInstance(args);
                if (!type.isAnnotationPresent(Fresh.class)) {
                    ready.put(type, instance);
                }
            }
            return type.cast(instance);
        }
    }

    static class Storage { }

    @Fresh static class Cart {
        final Storage storage;
        Cart(Storage storage) { this.storage = storage; }
    }

    public static void main(String[] args) throws Exception {
        Container box = new Container();
        Cart a = box.get(Cart.class);
        Cart b = box.get(Cart.class);
        System.out.println("сховище спільне: "
                + (box.get(Storage.class) == box.get(Storage.class)));
        System.out.println("кошики різні: " + (a != b));
        System.out.println("сховище в кошиках те саме: "
                + (a.storage == b.storage));
    }
}
```
```output
сховище спільне: true
кошики різні: true
сховище в кошиках те саме: true
```
:::

## Підсумок

- Контейнер залежностей — це обхід графа в глибину, де ребра задають параметри конструкторів, а мапа тримає готові об'єкти.
- Цикл видно за поточним шляхом обходу. Добре повідомлення про помилку показує весь шлях, а не лише останній клас.
- Тестовий фреймворк — це пошук методів за анотацією, новий об'єкт на кожен тест і розрізнення збоїв та аварій.
- Разом вони дають змогу підмінити сусідів класу й перевірити його самого. Уся «магія» вміщується у сотню рядків рефлексії.
- Впроваджувати залежності через конструктор варто завжди, а брати для цього фреймворк — лише коли складання стало тягарем.

Ви щойно зазирнули за лаштунки найпопулярніших фреймворків Java. У наступному розділі вийдемо в екосистему довкола мови: як код пакують, збирають, тестують і журналюють у справжніх проєктах.
