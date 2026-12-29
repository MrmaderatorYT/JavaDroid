# Узагальнені методи та обмеження

Потрібен метод, який повертає останній елемент масиву. Для рядків він пишеться за хвилину: `static String last(String[] items)`. Наступного дня потрібен такий самий для `Integer[]`, потім для `LocalDate[]`. Тіло щоразу однакове, `items[items.length - 1]`, а заголовки різні.

З попереднього уроку ви знаєте, що робити з невідомим типом: оголосити параметр. Та чи варто заводити узагальнений *клас* заради одного методу? Об'єкта з власним станом тут немає, зберігати нічого. Невідоме живе рівно стільки, скільки триває один виклик. Отже, і параметр має належати методу.

## Параметр типу в методі

```java run
public class Main {
    static <T> T last(T[] items) {
        return items[items.length - 1];
    }

    static <T> void swap(T[] items, int i, int j) {
        T saved = items[i];
        items[i] = items[j];
        items[j] = saved;
    }

    public static void main(String[] args) {
        String[] days = {"пн", "вт", "ср"};
        Integer[] primes = {2, 3, 5, 7};

        String day = last(days);
        int prime = last(primes);
        System.out.println(day + " " + prime);

        swap(days, 0, 2);
        System.out.println(String.join(",", days));
    }
}
```
```output
ср 7
ср,вт,пн
```

`<T>` стоїть **перед типом результату**. У записі `static <T> T last(T[] items)` перше `<T>` — це оголошення («у цього методу є невідомий тип, назвемо його T»), а далі `T` просто вживають. Якщо оголошення пропустити, компілятор шукатиме клас на ім'я `T` і скаже `cannot find symbol`. Це найчастіша помилка в перших узагальнених методах.

Узагальнений метод може жити у звичайному класі, як тут. А може й в узагальненому, і тоді параметрів буде два види: класові та власні. Так був влаштований `withSecond` у нашому `Pair`: `A` і `B` прийшли від об'єкта, а `C` з'являвся з кожним викликом.

## Хто обирає T

Ми ніде не написали, чим є `T`. Компілятор здогадався сам, і цей механізм називають **виведенням типів** (type inference). Він дивиться на аргументи: `days` має тип `String[]`, параметр — `T[]`, отже `T` — це `String`. Якщо аргументів замало, у справу йде місце, куди записують результат:

```java run
import java.util.*;

public class Main {
    static <T> List<T> listOf(T a, T b) {
        List<T> result = new ArrayList<>();
        result.add(a);
        result.add(b);
        return result;
    }

    public static void main(String[] args) {
        List<String> words = listOf("так", "ні");         // з аргументів
        List<String> nothing = Collections.emptyList();   // з лівої частини
        List<Number> numbers = listOf(1, 2.5);            // з обох
        System.out.println(words + " " + nothing + " " + numbers);

        // явна вказівка, зветься "type witness"
        System.out.println(Main.<Object>listOf("рік", 2004).size());
    }
}
```
```output
[так, ні] [] [1, 2.5]
2
```

Третій рядок цікавий. Аргументи — `Integer` і `Double`, але `T` стало `Number`, бо це єдиний варіант, який влаштовує всіх: обидва аргументи є числами, а результат має бути `List<Number>`. Компілятор збирає **обмеження** з усіх боків і шукає тип, що задовольняє їх разом.

Останній рядок показує, як назвати тип власноруч. Аргумент пишуть перед іменем методу, і тоді обов'язково з крапкою: `Main.<Object>listOf(…)`, `this.<String>parse(…)`. На практиці це потрібно рідко, коли компілятору бракує інформації або він вивів щось не те.

А якщо спільного типу немає? Візьмемо `pick`, що повертає один із двох аргументів:

```java compile-fail
class Demo {
    static <T> T pick(T a, T b, boolean first) {
        return first ? a : b;
    }

    static void test() {
        Object any = pick("так", 1, true);   // гаразд
        String s = pick("так", 1, true);     // помилка
    }
}
```

Перший виклик компілюється. `T` не «зламалося» від різних аргументів, компілятор просто піднявся до спільного предка. Другий ні: щоб результат був рядком, `T` мало б бути `String`, а одиниця рядком не є. Повідомлення про помилку тут довжелезне, з «inferred type does not conform to upper bound(s)» і якимись `INT#1`. Не лякайтеся: це компілятор описує той самий спільний предок — «щось, що є водночас `Serializable`, `Comparable` і ще дечим». Зміст завжди один: вимоги до `T` суперечать одна одній.

> [!NOTE]
> З цього випливає корисний висновок: сигнатура `<T> void check(T a, T b)` **не змушує** аргументи мати однаковий тип. `T` завжди може стати `Object`. Обмеження відчутне лише тоді, коли `T` пов'язане з чимось іще: типом результату, елементом масиву чи списку.

:::quiz
Навіщо в `static <T> T last(T[] items)` літера `T` стоїть двічі поспіль?
- [ ] Перша описує масив, друга — його елемент
- [ ] Це застаріла форма запису, досить і однієї
- [x] `<T>` оголошує параметр, а наступне `T` — це тип результату
- [ ] Так позначають, що метод статичний
! Оголошення й використання — різні речі, як `int x` і `x`. Без `<T>` компілятор вважав би `T` іменем класу й не знайшов би його. До `static` це стосунку не має: нестатичні узагальнені методи пишуть так само.
:::

## Коли довільного типу забагато

Напишемо метод складніший: найбільший елемент масиву.

```java compile-fail
class Demo {
    static <T> T max(T[] items) {
        T best = items[0];
        for (T item : items) {
            if (item.compareTo(best) > 0) best = item;
        }
        return best;
    }
}
```

```text
error: cannot find symbol
            if (item.compareTo(best) > 0) best = item;
                    ^
  symbol:   method compareTo(T)
  location: variable item of type T
  where T is a type-variable:
    T extends Object declared in method <T>max(T[])
```

Прочитайте останній рядок повідомлення: `T extends Object`. Ось що компілятор знає про `T`: це якийсь об'єкт. Тож дозволено викликати тільки те, що є в кожного об'єкта: `toString`, `equals`, `hashCode`. І компілятор має рацію! Наш заголовок обіцяє працювати з *будь-яким* типом, зокрема з масивом котів, яких ніхто не вчив порівнюватися.

Отже, обіцянку треба звузити: «підійде будь-який тип, *який уміє порівнюватися*». Це і є **обмеження** (bound), і записують його словом `extends`:

```java run
public class Main {
    static <T extends Comparable<T>> T max(T[] items) {
        T best = items[0];
        for (T item : items) {
            if (item.compareTo(best) > 0) best = item;
        }
        return best;
    }

    static <T extends Number> double sum(T[] items) {
        double total = 0;
        for (T item : items) total += item.doubleValue();
        return total;
    }

    public static void main(String[] args) {
        System.out.println(max(new Integer[] {3, 41, 7}));
        System.out.println(max(new String[] {"дуб", "ясен", "клен"}));
        System.out.println(sum(new Integer[] {3, 41, 7}));
        System.out.println(sum(new Double[] {0.5, 0.25}));
    }
}
```
```output
41
ясен
51.0
0.75
```

Обмеження працює у два боки. Усередині методу воно **дає права**: якщо `T extends Number`, то `doubleValue()` точно є. А ззовні **накладає обов'язки**: `sum(new String[] {"a"})` не скомпілюється, бо рядок не є числом. Це той самий договір, що й типи звичайних параметрів, тільки рівнем вище. Щоправда, про вміст масиву межа не каже нічого: для порожнього `max` упаде на `items[0]`, і таку вимогу лишається описати в документації або перевірити самому.

Слово `extends` тут означає «є підтипом», тому пишуть його і для класів, і для інтерфейсів. `T implements Comparable` — синтаксична помилка.

### Навіщо Comparable<T>, а не просто Comparable

Обмеження `<T extends Comparable<T>>` з першого погляду схоже на змію, що кусає себе за хвіст: `T` визначено через `T`. Прочитаймо його вголос: «будь-який тип `T`, що вміє порівнюватися *з такими самими, як він*». `Integer` реалізує `Comparable<Integer>` — підходить. `String` реалізує `Comparable<String>` — підходить. А запис `Cat`, який нічого не реалізує, відкинуть іще до запуску, і в повідомленні ви побачите обидві половини суперечності:

```text
reason: inference variable T has incompatible bounds
    upper bounds: Comparable<T>
    lower bounds: Cat
```

Верхня межа — це вимога методу, нижня — те, що ви передали. Такі обмеження називають **рекурсивними**. Якби ми написали сирий `Comparable`, метод приймав би масив, де рядки перемішані з числами, і падав би під час порівняння. Рекурсивна межа саме це й забороняє.

> [!DEEP]
> Той самий прийом є в самому серці мови: кожен enum неявно успадковує клас `Enum<E extends Enum<E>>`. Завдяки цьому `compareTo` у `Day` приймає лише `Day`, і порівняти день тижня з кольором компілятор не дасть. Прийом має навіть власну назву — *F-обмежений поліморфізм*.

:::quiz
Чому `max` з обмеженням `<T extends Comparable<T>>` не можна викликати для `Object[]`?
- [x] `Object` не реалізує `Comparable<Object>`, тож не виконує умови
- [ ] Масиви типу `Object[]` не можна передавати в узагальнені методи
- [ ] Можна, але виклик `compareTo` кине виняток під час виконання
- [ ] `Object` не є `final`
! Межа — це вимога до аргументу типу, і перевіряє її компілятор. До виконання справа не дійде. Самі масиви `Object[]` узагальненим методам не заважають: `last(new Object[] {1, "a"})` працює, бо там обмежень немає.
:::

## Кілька меж

Іноді однієї вимоги мало. Скажімо, шукаємо найдовший текст, а серед однаково довгих — перший за алфавітом. Потрібні й довжина, і порівняння. Межі з'єднують знаком `&`:

```java run
public class Main {
    static <T extends CharSequence & Comparable<T>> T longest(T[] items) {
        T best = items[0];
        for (T item : items) {
            int byLength = Integer.compare(item.length(), best.length());
            if (byLength > 0
                    || byLength == 0 && item.compareTo(best) < 0) {
                best = item;
            }
        }
        return best;
    }

    public static void main(String[] args) {
        String[] rivers = {"Дніпро", "Тиса", "Десна", "Дністер", "Дунай"};
        System.out.println(longest(rivers));
        System.out.println(longest(new String[] {"явір", "липа", "граб"}));
    }
}
```
```output
Дністер
граб
```

`CharSequence` — інтерфейс усього, що є послідовністю символів; звідти прийшов `length()`. З `Comparable<T>` прийшов `compareTo`. Компілятор бачить `T` як тип, що має методи обох.

Правила прості: класів серед меж може бути щонайбільше один (Java не має множинного успадкування класів), і він мусить стояти **першим**. Інтерфейсів — скільки завгодно. Розділювач саме `&`, а не кома: кома відокремлює різні параметри, як у `<K, V>`.

## Обмеження для класу

Усе сказане діє і для параметрів класу. Діапазон має сенс лише для того, що порівнюється, і це знання місце саме в оголошенні:

```java run
public class Main {
    record Range<T extends Comparable<T>>(T from, T to) {
        Range {
            if (from.compareTo(to) > 0) {
                throw new IllegalArgumentException("початок після кінця");
            }
        }

        static <T extends Comparable<T>> Range<T> single(T point) {
            return new Range<>(point, point);
        }

        boolean contains(T value) {
            return value.compareTo(from) >= 0 && value.compareTo(to) <= 0;
        }
    }

    public static void main(String[] args) {
        Range<Integer> adult = new Range<>(18, 120);
        System.out.println(adult.contains(17) + " " + adult.contains(18));

        Range<String> shelf = new Range<>("А", "Ж");
        System.out.println(shelf.contains("Байрон"));
        System.out.println(Range.single(5).contains(5));
    }
}
```
```output
false true
true
true
```

Один раз описали правило — і маємо діапазон чисел, рядків, версій. (Для `LocalDate` ця межа виявиться трохи засуворою; чому так і як її послабити, покаже наступний урок.) Порівняйте це з `Object`, де кожен метод починався б із перевірки й приведення.

### Чому в single свій власний <T>

Подивіться на `static <T extends Comparable<T>> Range<T> single(T point)`. Навіщо оголошувати параметр удруге, якщо він уже є в записі? Спробуймо без цього:

```java compile-fail
class Box<T> {
    static T lastValue;

    static Box<T> empty() {
        return new Box<>();
    }
}
```

```text
error: non-static type variable T cannot be referenced from a static context
```

Класовий параметр `T` стає відомим, коли з'являється *об'єкт*: у `Box<String>` він один, у `Box<Integer>` інший. А статичні члени існують без об'єктів, по одному на клас. Чим було б `T` у спільному полі `lastValue`, якби одночасно існували коробки з рядком і з числом? Відповіді немає, тому компілятор і забороняє.

Статичному методу це не заважає мати *власний* параметр, який визначається з кожним викликом. Він може називатися теж `T`, але це інша змінна, просто тезка. Статичні фабрики так і пишуть, і ви бачите їх щодня: `List.of(…)` оголошено як `static <E> List<E> of(E e1, …)`.

> [!WARNING]
> У *нестатичному* методі випадковий `<T>` — підступна помилка. Якщо в класі `Box<T>` написати `<T> void put(T value)`, метод оголосить нове `T`, що затінить класове. Тоді рядок `this.value = value` не скомпілюється з дивовижним поясненням `T#1 cannot be converted to T#2`. Побачите таке — шукайте зайве оголошення.

:::quiz
Яке оголошення правильне, якщо `T` має бути підкласом класу `Shape` і водночас уміти порівнюватися?
- [ ] `<T extends Comparable<T> & Shape>`
- [ ] `<T extends Shape, Comparable<T>>`
- [ ] `<T extends Shape implements Comparable<T>>`
- [x] `<T extends Shape & Comparable<T>>`
! Межі з'єднує `&`, а клас серед них має йти першим. Кома почала б оголошення другого параметра, а слова `implements` у межах не існує.
:::

:::exercise Затиснути й перевірити
Напишіть два узагальнені методи для типів, які порівнюються з собі подібними:

- `clamp(value, low, high)` повертає `value`, якщо воно між `low` і `high`, а інакше — ближчу межу;
- `isSorted(items)` повертає `true`, якщо кожен елемент масиву не менший за попередній.

Обидва мають працювати і для чисел, і для рядків. Метод `main` готовий, міняти його не треба.

@hint Оголошення починається так: `static <T extends Comparable<T>> T clamp(T value, T low, T high)`.
@hint `a.compareTo(b) < 0` означає «a менше за b».
@hint В `isSorted` почніть цикл з індексу 1 і порівнюйте `items[i - 1]` з `items[i]`. Знайшли порушення — одразу `return false`.

```java starter
public class Main {
    // TODO: додайте обмеження і тіло
    static <T> T clamp(T value, T low, T high) {
        return value;
    }

    static <T> boolean isSorted(T[] items) {
        return true;
    }

    public static void main(String[] args) {
        System.out.println(clamp(150, 0, 100));
        System.out.println(clamp(-3, 0, 100));
        System.out.println(clamp("груша", "вишня", "слива"));
        System.out.println(isSorted(new Integer[] {1, 2, 2, 9}));
        System.out.println(isSorted(new String[] {"б", "а"}));
    }
}
```
```java solution
public class Main {
    static <T extends Comparable<T>> T clamp(T value, T low, T high) {
        if (value.compareTo(low) < 0) return low;
        if (value.compareTo(high) > 0) return high;
        return value;
    }

    static <T extends Comparable<T>> boolean isSorted(T[] items) {
        for (int i = 1; i < items.length; i++) {
            if (items[i - 1].compareTo(items[i]) > 0) return false;
        }
        return true;
    }

    public static void main(String[] args) {
        System.out.println(clamp(150, 0, 100));
        System.out.println(clamp(-3, 0, 100));
        System.out.println(clamp("груша", "вишня", "слива"));
        System.out.println(isSorted(new Integer[] {1, 2, 2, 9}));
        System.out.println(isSorted(new String[] {"б", "а"}));
    }
}
```
```output
100
0
груша
true
false
```
:::

## Підсумок

- Параметр методу оголошують перед типом результату: `static <T> T last(T[] items)`. Він живе один виклик.
- Аргумент типу компілятор виводить з аргументів і з місця, куди йде результат. Якщо треба, його вказують явно: `Main.<Object>listOf(…)`.
- `T` без межі знає лише методи `Object`. Обмеження `T extends …` дає методу нові можливості, а користувача змушує дотримати умови.
- `<T extends Comparable<T>>` читається «порівнюється з такими самими, як він».
- Меж може бути кілька, через `&`, клас перший. Статичним членам класовий параметр недоступний, їм потрібен власний.

А тепер спробуйте передати `List<Integer>` туди, де чекають `List<Number>`. Не вийде, і в наступному уроці ми з'ясуємо, чому це правильно і що з цим робити.
