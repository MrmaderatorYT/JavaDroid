# Function, Predicate, Supplier, Consumer

У попередньому уроці ми написали два власні інтерфейси, `Rule` та `Edit`. Уявіть, що так робить кожен автор кожної бібліотеки. В одного перевірка рядка зветься `Rule` з методом `check`, у другого `Filter` з методом `accept`, у третього `Condition` з методом `isTrue`. За змістом це одне й те саме: бере рядок, повертає `boolean`. А для компілятора це три несумісні типи, і правило з першої бібліотеки не передаси в другу.

Тому разом із лямбдами в Java 8 з'явився пакет `java.util.function`: спільний словник для «шматків поведінки». У ньому 43 інтерфейси. Звучить лячно, але справжніх ідей там чотири, решта — їхні варіації.

## Чотири запитання

Будь-яку функцію можна описати двома запитаннями: чи вона щось **бере** і чи вона щось **повертає**. Звідси й уся класифікація:

| Інтерфейс | Метод | Бере | Повертає | Роль |
|---|---|---|---|---|
| `Supplier<T>` | `get()` | нічого | `T` | постачальник |
| `Consumer<T>` | `accept(t)` | `T` | нічого | споживач |
| `Function<T, R>` | `apply(t)` | `T` | `R` | перетворювач |
| `Predicate<T>` | `test(t)` | `T` | `boolean` | перевірка |

Предикат, строго кажучи, — це окремий випадок функції. Але перевірки трапляються так часто, що заслужили на власне ім'я і, головне, на примітивний `boolean` замість запакованого `Boolean`.

Подивімося на всю четвірку в роботі. Ось маленький метод, який обробляє замовлення, нічого не знаючи ні про замовлення, ні про обробку:

```java run
import java.util.function.*;

public class Main {
    static <T, R> void process(Supplier<T> source,
                               Predicate<T> accepted,
                               Function<T, R> convert,
                               Consumer<R> target) {
        T item = source.get();
        if (accepted.test(item)) {
            target.accept(convert.apply(item));
        } else {
            System.out.println("пропущено: " + item);
        }
    }

    public static void main(String[] args) {
        process(() -> "  кава  ",
                s -> !s.isBlank(),
                s -> s.strip().length(),
                n -> System.out.println("літер: " + n));

        process(() -> -15,
                n -> n >= 0,
                n -> Math.sqrt(n),
                r -> System.out.println("корінь: " + r));
    }
}
```
```output
літер: 4
пропущено: -15
```

Метод `process` — це каркас: у якому порядку що робити. Наповнення приходить іззовні. Методи, які приймають або повертають функції, називають **функціями вищого порядку**, і на них стоїть увесь Stream API, до якого ми дійдемо в наступному розділі.

## Родина розростається

Майже всі інші з 43 інтерфейсів отримано з цих чотирьох за трьома правилами. Зрозумівши правила, імена можна не вчити, а вгадувати.

**Правило перше: два аргументи — префікс `Bi`.** `BiFunction<T, U, R>` бере два значення й повертає третє, `BiPredicate<T, U>` перевіряє пару, `BiConsumer<T, U>` споживає пару. Саме `BiConsumer` приймає метод `forEach` у `Map`: ключ і значення. А от `TriFunction` немає: для трьох аргументів інтерфейс пишуть самі.

**Правило друге: типи збіглися — `Operator`.** Якщо функція бере й повертає той самий тип, `Function<String, String>` скорочують до `UnaryOperator<String>`, а `BiFunction<T, T, T>` — до `BinaryOperator<T>`. Це справжнє успадкування: `UnaryOperator<T>` розширює `Function<T, T>`, тож його можна передати всюди, де чекають на функцію.

**Правило третє: примітиви — у назві.** Префікс `Int`, `Long`, `Double` каже, що функція *бере* примітив: `IntPredicate`, `DoubleConsumer`, `IntFunction<R>`. Слово `ToInt`, `ToLong`, `ToDouble` каже, що вона його *повертає*: `ToIntFunction<T>`. Буває й обидва разом: `IntToDoubleFunction`. Постачальник нічого не бере, тож у нього префікс може означати лише результат: `IntSupplier` повертає `int`, а `BooleanSupplier` — `boolean`. І ще один гібрид: `ObjIntConsumer<T>` споживає об'єкт разом із `int`.

```java run
BiFunction<Integer, Integer, String> range = (a, b) -> a + "…" + b;
UnaryOperator<String> twice = s -> s + s;
BinaryOperator<Integer> larger = (a, b) -> a > b ? a : b;
ToIntFunction<String> length = s -> s.length();
IntPredicate even = n -> n % 2 == 0;
IntToDoubleFunction half = n -> n / 2.0;

System.out.println(range.apply(1, 10));
System.out.println(twice.apply("тік"));
System.out.println(larger.apply(7, 3));
System.out.println(length.applyAsInt("слово"));
System.out.println(even.test(5));
System.out.println(half.applyAsDouble(5));
```
```output
1…10
тіктік
7
5
false
2.5
```

Зверніть увагу на назви методів: якщо результат примітивний, метод зветься `applyAsInt` або `applyAsDouble`, а не просто `apply`. Це дратує, доки не звикнете, зате з виклику видно, що пакування не буде.

### Навіщо окремі примітивні версії

З розділу про generics ви знаєте, що `Function<int, int>` неможлива: параметром типу може бути лише посилальний тип. Довелося б писати `Function<Integer, Integer>`, а це означає розпакувати аргумент, обчислити й запакувати результат у новий об'єкт. Один раз — дрібниця. Мільйон разів у циклі — мільйон зайвих об'єктів і робота збирачеві сміття. `IntUnaryOperator` працює з голим `int` від початку до кінця.

> [!TIP]
> IDE й самі підкажуть, але правило просте: якщо в параметрах типу стоїть `Integer`, `Long` або `Double`, пошукайте примітивного родича. `Function<T, Boolean>` майже завжди має бути `Predicate<T>`.

:::quiz
Потрібна функція, яка бере `String` і повертає `double` (наприклад, ціну з тексту). Який інтерфейс підійде найкраще?
- [ ] `DoubleFunction<String>`
- [x] `ToDoubleFunction<String>`
- [ ] `DoubleSupplier`
- [ ] `Function<String, Double>`
! `ToDouble…` означає «повертає double». `DoubleFunction<String>` робить протилежне: бере `double`, повертає `String`. `DoubleSupplier` нічого не бере. `Function<String, Double>` теж спрацює, але кожен результат пакуватиме в об'єкт.
:::

## Функції можна складати

Ось де починається найцікавіше. Функція тепер — об'єкт, а в об'єкта можуть бути методи. І ці методи вміють з'єднувати маленькі функції у більші.

### andThen і compose

```java run
Function<Integer, Integer> addOne = x -> x + 1;
Function<Integer, Integer> triple = x -> x * 3;

System.out.println(addOne.andThen(triple).apply(5));
System.out.println(addOne.compose(triple).apply(5));
```
```output
18
16
```

`f.andThen(g)` читається зліва направо: спершу `f`, *потім* `g`. Тобто (5 + 1) · 3 = 18. `f.compose(g)` — навпаки, як у математиці, де f(g(x)): спершу `g`, потім `f`, 5 · 3 + 1 = 16.

```text
andThen:   5 ──► [addOne] ──► 6 ──► [triple] ──► 18
compose:   5 ──► [triple] ──► 15 ─► [addOne] ──► 16
```

У коді частіше вживають `andThen`, бо порядок читання збігається з порядком виконання. Важливо розуміти, що самі виклики `andThen` і `compose` **нічого не обчислюють**. Вони повертають нову функцію, а робота починається з `apply`. Уся реалізація в бібліотеці — один рядок: `return (T t) -> after.apply(apply(t));`.

`andThen` є також у `Consumer` та `BiConsumer` (виконати дві дії з тими самими значеннями) і в `BiFunction` (обробити результат). У `Supplier` його немає.

### and, or, negate

Предикати складаються логічними операціями. Нехай треба вибрати слова для кросворда:

```java run
Predicate<String> longEnough = s -> s.length() >= 4;
Predicate<String> hasSpace = s -> s.contains(" ");
Predicate<String> fits = longEnough.and(hasSpace.negate());

for (String s : List.of("кіт", "жирафа", "сніжний барс")) {
    System.out.println(s + ": " + fits.test(s));
}

List<String> words = new ArrayList<>(List.of("а", "", "бе", " "));
Predicate<String> filled = s -> !s.isBlank();
words.removeIf(filled.negate());
System.out.println(words);
```
```output
кіт: false
жирафа: true
сніжний барс: false
[а, бе]
```

`and` та `or` працюють так само ощадливо, як `&&` і `||`: якщо відповідь відома з першої частини, другу не викликають. Отже, `notNull.and(notEmpty)` безпечний: на `null` до другої перевірки не дійде.

> [!WARNING]
> Ланцюжок читається строго зліва направо, без пріоритетів. `a.or(b).and(c)` означає `(a || b) && c`, тоді як у звичайному виразі `a || b && c` першим спрацював би `&&`. Методи про пріоритет операторів нічого не знають.

Останні рядки прикладу показують і темний бік. `filled` уже містить заперечення, а ми заперечуємо його ще раз, щоб видалити порожні слова. Два заперечення взаємно знищуються, і досить було `words.removeIf(s -> s.isBlank())`. Складання функцій легко перетворити на головоломку. Якщо довелося читати двічі, назвіть частини або напишіть одну зрозумілу лямбду.

## Каррінг: функція, що повертає функцію

`Function` бере один аргумент. А що, як другий тип результату — теж функція?

```java run
Function<Integer, Function<Integer, Integer>> discount =
        percent -> price -> price - price * percent / 100;

Function<Integer, Integer> student = discount.apply(20);
Function<Integer, Integer> blackFriday = discount.apply(50);

System.out.println(student.apply(300));
System.out.println(blackFriday.apply(300));
System.out.println(discount.apply(10).apply(1000));
```
```output
240
150
900
```

Запис `percent -> price -> …` читайте справа: «візьми `percent` і поверни функцію, яка бере `price`…». Замість однієї функції від двох аргументів маємо дві функції від одного. Такий прийом називають **каррінгом** (currying), на честь логіка Гаскелла Каррі.

Практична користь у *частковому застосуванні*: ми одного разу задали відсоток і отримали готову «студентську знижку», яку можна передати туди, де чекають просту `Function<Integer, Integer>`. Функція `student` при цьому пам'ятає своє 20, хоча метод `apply`, який його отримав, давно завершився. Як їй це вдається, з'ясуємо в уроці про замикання.

Двох рівнів для Java цілком досить. На третьому тип змінної стає довшим за сам код.

## Supplier: обчисли, коли попросять

`Supplier` здається найнуднішим з четвірки: нічого не бере, щось повертає. Навіщо передавати функцію, якщо можна передати саме значення? Бо значення обчислюється **одразу**, а функція — **коли її викличуть**. І якщо не викличуть, то ніколи.

```java run
public class Main {
    static String expensiveReport() {
        System.out.println("  …рахую звіт");
        return "звіт на 300 сторінок";
    }

    static void logEager(boolean enabled, String message) {
        if (enabled) System.out.println(message);
    }

    static void logLazy(boolean enabled,
            java.util.function.Supplier<String> message) {
        if (enabled) System.out.println(message.get());
    }

    public static void main(String[] args) {
        System.out.println("значення:");
        logEager(false, expensiveReport());
        System.out.println("постачальник:");
        logLazy(false, () -> expensiveReport());
        System.out.println("увімкнено:");
        logLazy(true, () -> expensiveReport());
    }
}
```
```output
значення:
  …рахую звіт
постачальник:
увімкнено:
  …рахую звіт
звіт на 300 сторінок
```

У першому випадку журнал вимкнено, а звіт усе одно порахували: Java обчислює аргументи до виклику методу. У другому передали лише *обіцянку* порахувати, і вона не знадобилася. Це називають **лінивим обчисленням** (lazy evaluation). Так влаштовані методи журналювання в `java.util.logging`, `Optional.orElseGet` і `Objects.requireNonNull(x, supplier)`.

:::quiz
Скільки разів виконається `load()` у рядку `Supplier<Config> s = () -> load();`, якщо далі програма двічі викликає `s.get()`?
- [ ] Один раз, під час присвоєння
- [ ] Один раз, під час першого `get()`, далі результат береться з пам'яті
- [x] Двічі, по разу на кожен `get()`
- [ ] Тричі: під час присвоєння і на кожен `get()`
! Лямбда — це код, а не результат. Кожен `get()` запускає її тіло заново. Сам `Supplier` нічого не запам'ятовує; якщо потрібно запам'ятати, це пишуть окремо, і ми зробимо це в уроці про замикання.
:::

## Перевірювані винятки не пролазять

Рано чи пізно ви спробуєте написати щось таке:

```java compile-fail
Function<Path, String> read = path -> Files.readString(path);
```

`javac` відмовить: `unreported exception IOException; must be caught or declared to be thrown`. І `throws` до лямбди не допишеш. Причина в тому, що лямбда реалізує `Function.apply`, а той у своїй сигнатурі жодних перевірюваних винятків не обіцяв. З розділу про винятки ви пам'ятаєте: реалізація не має права кинути більше, ніж дозволяє інтерфейс. Код, який викликає `apply`, просто не готовий до `IOException`.

Є три чесні виходи. Перший — спіймати виняток у самій лямбді й обгорнути в неперевірюваний. Для вводу-виводу в бібліотеці навіть є готова обгортка, `UncheckedIOException`:

```java
Function<Path, String> read = path -> {
    try {
        return Files.readString(path);
    } catch (IOException e) {
        throw new UncheckedIOException(e);
    }
};
```

Другий — оголосити власний функціональний інтерфейс, у якого метод має `throws`. Ніхто не змушує користуватися лише стандартними. Третій поєднує перші два: свій інтерфейс і один метод-перекладач, який обгортає виняток за вас. Обгортка пишеться раз, а лямбди лишаються короткими:

```java run
import java.util.function.Function;

public class Main {
    @FunctionalInterface
    interface Risky<T, R> {
        R apply(T value) throws Exception;
    }

    static <T, R> Function<T, R> unchecked(Risky<T, R> risky) {
        return value -> {
            try {
                return risky.apply(value);
            } catch (RuntimeException e) {
                throw e;
            } catch (Exception e) {
                throw new IllegalStateException(e.getMessage(), e);
            }
        };
    }

    static String fetch(String name) throws Exception {
        if (name.isEmpty()) throw new Exception("порожнє ім'я");
        return "профіль " + name;
    }

    public static void main(String[] args) {
        Function<String, String> load = unchecked(n -> fetch(n));
        System.out.println(load.apply("olena"));
        try {
            load.apply("");
        } catch (IllegalStateException e) {
            System.out.println("помилка: " + e.getMessage());
            System.out.println("причина: "
                    + e.getCause().getClass().getSimpleName());
        }
    }
}
```
```output
профіль olena
помилка: порожнє ім'я
причина: Exception
```

Неперевірювані винятки пропускаємо без змін, а перевірювані загортаємо, зберігши причину. Ковтати виняток порожнім `catch`, аби лямбда скомпілювалася, — найгірше з рішень: помилка зникне, а разом з нею й шанс її знайти.

> [!NOTE]
> Серед стандартних інтерфейсів є один із дозволом на будь-який виняток: `Callable<V>` з пакета `java.util.concurrent`. Його метод `V call() throws Exception` схожий на `Supplier`, але може провалитися. Ним користуються, коли завдання віддають іншому потокові, і ми ще зустрінемося з ним у розділі про executors.

## Стандартний чи власний

Готовий інтерфейс кращий, коли функція загальна: перетворити, відібрати, створити. Його всі знають, він уміє складатися, його приймають бібліотеки.

Власний виправданий, коли:

- назва несе зміст: `PricingRule` у сигнатурі каже більше, ніж `BiFunction<Order, Customer, Double>`;
- потрібні перевірювані винятки, три аргументи або власні `default`-методи;
- інтерфейс має правила, які варто описати в документації. Саме тому `Comparator` — не просто `ToIntBiFunction`: у нього є контракт.

:::exercise Валідатор із деталей
Реєстраційна форма перевіряє ім'я користувача. Замість одного великого `if` зберіть перевірку з маленьких предикатів.

Допишіть три предикати: `longEnough` (не менше 3 символів), `noSpaces` (не містить пробілу), `reserved` (дорівнює `admin` або `root`). Потім зберіть з них `valid`: ім'я досить довге, без пробілів і **не** зарезервоване. Користуйтеся `and` та `negate`, а не `&&`.

Ще напишіть функцію `normalize`, яка прибирає пробіли з країв і *потім* переводить у нижній регістр; складіть її з двох функцій через `andThen`. Регістр міняйте викликом `toLowerCase(Locale.ROOT)`.

Цикл у `main` уже готовий: він нормалізує ім'я, перевіряє й друкує.

@hint `reserved` зручно записати через множину: `s -> Set.of("admin", "root").contains(s)`.
@hint `valid` — це `longEnough.and(noSpaces).and(reserved.negate())`.
@hint `UnaryOperator<String> strip = s -> s.strip();`, далі `strip.andThen(…)` дає `Function<String, String>`.

```java starter
import java.util.*;
import java.util.function.*;

public class Main {
    public static void main(String[] args) {
        Predicate<String> longEnough = s -> true;   // TODO
        Predicate<String> noSpaces = s -> true;     // TODO
        Predicate<String> reserved = s -> false;    // TODO
        Predicate<String> valid = longEnough;       // TODO

        Function<String, String> normalize = s -> s; // TODO

        for (String raw : List.of(" Olena ", "Admin", "ab", "big cat")) {
            String name = normalize.apply(raw);
            System.out.println(name + " -> " + valid.test(name));
        }
    }
}
```
```java solution
import java.util.*;
import java.util.function.*;

public class Main {
    public static void main(String[] args) {
        Predicate<String> longEnough = s -> s.length() >= 3;
        Predicate<String> noSpaces = s -> !s.contains(" ");
        Predicate<String> reserved =
                s -> Set.of("admin", "root").contains(s);
        Predicate<String> valid = longEnough
                .and(noSpaces)
                .and(reserved.negate());

        UnaryOperator<String> strip = s -> s.strip();
        Function<String, String> normalize =
                strip.andThen(s -> s.toLowerCase(Locale.ROOT));

        for (String raw : List.of(" Olena ", "Admin", "ab", "big cat")) {
            String name = normalize.apply(raw);
            System.out.println(name + " -> " + valid.test(name));
        }
    }
}
```
```output
olena -> true
admin -> false
ab -> false
big cat -> false
```
:::

## Підсумок

- Чотири базові ролі: `Supplier` постачає, `Consumer` споживає, `Function` перетворює, `Predicate` перевіряє. Решта — варіації з `Bi`, `Operator` і примітивами в назві.
- Примітивні версії рятують від пакування: `IntFunction` бере `int`, `ToIntFunction` повертає `int`, а `IntSupplier` може тільки повертати.
- Функції складаються: `andThen`, `compose`, `and`, `or`, `negate` повертають нову функцію й нічого не обчислюють.
- `Supplier` відкладає обчислення до моменту, коли результат справді потрібен, і повторює його на кожен `get()`.
- Перевірюваний виняток крізь стандартний інтерфейс не пройде: обгорніть його, зберігши причину, або оголосіть власний інтерфейс.

Якщо придивитися, багато наших лямбд лише передають аргумент далі: `s -> s.strip()`, `n -> fetch(n)`. Для них є ще коротший запис, і йому присвячено наступний урок.
