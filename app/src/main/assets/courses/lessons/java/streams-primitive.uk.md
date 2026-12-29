# Примітивні потоки та статистика

Порахуймо, скільки всього літер у списку слів. Перша спроба природна:

```java compile-fail
List<String> words = List.of("ліс", "річка", "гора");
int total = words.stream().map(String::length).sum();
System.out.println(total);
```

`javac`: `cannot find symbol: method sum()`, шукали в `Stream<Integer>`. Як це, у стріма чисел немає суми? А звідки йому знати, що він стрім *чисел*? `Stream<T>` один на всі типи: він мусить однаково працювати зі словами, датами й котами. Що таке сума котів, не скаже ніхто, тож загальний `Stream` такого методу й не має.

Тому поруч зі `Stream<T>` живуть троє спеціалізованих родичів: `IntStream`, `LongStream` і `DoubleStream`. Вони знають, що всередині числа, і вміють те, що мають уміти числа:

```java run
List<String> words = List.of("ліс", "річка", "гора");

System.out.println(words.stream().mapToInt(String::length).sum());
System.out.println(words.stream().mapToInt(String::length).max());
System.out.println(words.stream().mapToInt(String::length).average());
```
```output
12
OptionalInt[5]
OptionalDouble[4.0]
```

Перехід робить `mapToInt`: той самий `map`, але його функція повертає `int`, а результатом є `IntStream`. Сума порожнього потоку — нуль, а для максимуму й середнього порожнеча відповіді не має, звідси `OptionalInt` та `OptionalDouble`.

## Не лише зручність: ціна пакування

Методи `sum` і `average` можна було б якось приліпити й до загального стріма. Головна причина окремих класів інша. Пригадайте: параметр типу може бути лише посилальним, тож у `Stream<Integer>` кожне число загорнуто в об'єкт.

```text
int[] {1, 2, 3}          Integer[] {1, 2, 3}

┌───┬───┬───┐            ┌───┬───┬───┐
│ 1 │ 2 │ 3 │            │ ● │ ● │ ● │
└───┴───┴───┘            └─┼─┴─┼─┴─┼─┘
 по 4 байти                ▼   ▼   ▼
                         ┌───┐┌───┐┌───┐
                         │ 1 ││ 2 ││ 3 │  об'єкти
                         └───┘└───┘└───┘  по 16 байтів
```

На 64-бітному HotSpot об'єкт `Integer` займає 16 байтів і ще 4 — посилання на нього. Уп'ятеро більше за голий `int`. Ще дорожчою буває дорога до числа: процесор любить дані, що лежать поруч, а за об'єктами доводиться стрибати пам'яттю.

Порівняймо на ділі. Обидва конвеєри складають ті самі числа з того самого джерела, але перший дорогою пакує кожне в `Long`, це робить метод `boxed()`:

```java run
import java.util.stream.*;

public class Main {
    static final int N = 1_000_000;

    static long boxed() {
        return LongStream.rangeClosed(1, N)
                .boxed()
                .reduce(0L, Long::sum);
    }

    static long primitive() {
        return LongStream.rangeClosed(1, N).sum();
    }

    public static void main(String[] args) {
        for (int round = 1; round <= 3; round++) {
            long t0 = System.nanoTime();
            long a = boxed();
            long t1 = System.nanoTime();
            long b = primitive();
            long t2 = System.nanoTime();
            System.out.println("коло " + round
                    + ": об'єкти " + (t1 - t0) / 1_000 + " мкс"
                    + ", примітиви " + (t2 - t1) / 1_000 + " мкс"
                    + ", рівні: " + (a == b));
        }
    }
}
```
```output any
коло 1: об'єкти 14093 мкс, примітиви 5412 мкс, рівні: true
коло 2: об'єкти 20299 мкс, примітиви 381 мкс, рівні: true
коло 3: об'єкти 7099 мкс, примітиви 406 мкс, рівні: true
```

Ваші цифри будуть інші, і довіряти їм надто не варто: чесний вимір потребує окремого інструмента, про який поговоримо в розділі про JIT. Але порядок величин показовий. Для списку з двадцяти елементів цього ніхто не помітить, а для пікселів фотографії чи відліків звуку різниця вирішує все.

## Діапазони замість лічильника

`IntStream.range(a, b)` дає числа від `a` до `b - 1`, а `rangeClosed(a, b)` — разом із `b`. Це той самий `for`, тільки як джерело конвеєра:

```java run
System.out.println(IntStream.range(0, 5).sum());
System.out.println(IntStream.rangeClosed(1, 5)
        .map(n -> n * n)
        .filter(n -> n % 2 == 1)
        .sum());

List<String> names = List.of("Аня", "Богдан", "Віра");
IntStream.range(0, names.size())
        .mapToObj(i -> (i + 1) + ". " + names.get(i))
        .forEach(System.out::println);
```
```output
10
35
1. Аня
2. Богдан
3. Віра
```

Останній приклад — відповідь на часте запитання «як дістати індекс у стрімі?». Ніяк: елемент не знає свого номера. Зате можна зробити стрім *номерів* і за номером брати елемент. Для `ArrayList` і масивів це дешево. Для `LinkedList` кожен `get(i)` іде від краю, і виходить квадратична робота.

## Мости між світами

З назв зрозуміло, куди веде кожен міст:

| Звідки | Метод | Куди |
|---|---|---|
| `Stream<T>` | `mapToInt`, `mapToLong`, `mapToDouble` | примітивний |
| `IntStream` | `mapToObj(f)` | `Stream<U>` |
| `IntStream` | `boxed()` | `Stream<Integer>` |
| `IntStream` | `asLongStream()`, `asDoubleStream()` | ширший тип |
| `IntStream` | `toArray()` | `int[]` |

Навіщо повертатися в запакований світ? Бо примітивні стріми бідніші. У них немає `collect` з колектором, а `sorted()` не приймає компаратора. Спробуйте:

```java compile-fail
List<Integer> list = IntStream.range(0, 3).collect(Collectors.toList());
```

`javac` скаржиться, що метод `collect` у `IntStream` чекає три аргументи: `Collectors` розраховані на об'єкти. Правильно `IntStream.range(0, 3).boxed().toList()`.

Так само й сортування за спаданням: `boxed().sorted(Comparator.reverseOrder())`. Компаратор порівнює об'єкти, і для голих `int` його просто не існує.

> [!WARNING]
> У `IntStream` метод `map` повертає `int`, і лише `int`. Рядок `IntStream.range(1, 4).map(n -> "№" + n)` не скомпілюється, а виправлення, `mapToObj`, легко забути. Якщо компілятор каже `bad return type in lambda expression` на цілком розумній лямбді, шукайте причину тут.

:::quiz
Є `int[] scores`. Як отримати `List<Integer>` з оцінками, відсортованими за спаданням?
- [ ] `Arrays.stream(scores).sorted(Comparator.reverseOrder()).toList()`
- [x] `Arrays.stream(scores).boxed().sorted(Comparator.reverseOrder()).toList()`
- [ ] `Arrays.stream(scores).sorted().boxed().toList()`
- [ ] `List.of(scores).stream().sorted(Comparator.reverseOrder()).toList()`
! `Arrays.stream(int[])` дає `IntStream`, чий `sorted` компаратора не приймає, тож спершу `boxed()`. Третій варіант скомпілюється, але порядок буде за зростанням. А `List.of(scores)` — це список з одного елемента, самого масиву.
:::

## Уся статистика за один прохід

Кількість, сума, мінімум, максимум і середнє — п'ять запитань, а стрім одноразовий. Замість п'яти проходів є `summaryStatistics`:

```java run
int[] steps = {8200, 4100, 12050, 9700, 6300};
IntSummaryStatistics stats = Arrays.stream(steps).summaryStatistics();

System.out.println("днів:     " + stats.getCount());
System.out.println("усього:   " + stats.getSum());
System.out.println("мінімум:  " + stats.getMin());
System.out.println("максимум: " + stats.getMax());
System.out.println("середнє:  " + stats.getAverage());

IntSummaryStatistics empty = IntStream.empty().summaryStatistics();
System.out.println(empty.getMin() == Integer.MAX_VALUE);
System.out.println(empty.getAverage());
```
```output
днів:     5
усього:   40350
мінімум:  4100
максимум: 12050
середнє:  8070.0
true
0.0
```

Зверніть увагу на останні рядки. Тут *не* `Optional`: мінімум порожнього набору — це `Integer.MAX_VALUE`, початкове значення, з яким нічого не порівняли. Перш ніж показувати таку статистику людині, перевірте `getCount() > 0`. Інакше користувач без жодної прогулянки побачить рекордний мінімум 2 147 483 647 кроків.

Для списків об'єктів є відповідні колектори: `Collectors.summarizingInt(Sale::amount)`. Їх можна вкласти в `groupingBy` й отримати повну статистику по кожній групі.

## Де сума бреше

### Цілі: тихе переповнення

`IntStream.sum()` повертає `int`. Ви вже знаєте, чим це може скінчитися:

```java run
System.out.println(IntStream.of(2_000_000_000, 2_000_000_000).sum());
System.out.println(IntStream.of(2_000_000_000, 2_000_000_000)
        .asLongStream().sum());
System.out.println(IntStream.of(2_000_000_000, 2_000_000_000)
        .average().getAsDouble());
```
```output
-294967296
4000000000
2.0E9
```

Переповнення мовчазне, як і в звичайного `+`. Переходьте до `long` **до** додавання: `asLongStream()` або `mapToLong`. Цікаво, що `average()` і `summaryStatistics()` не помиляються, бо накопичують суму в `long`.

### Дроби: краще, ніж цикл

А от із `double` усе навпаки. Згадайте урок про IEEE 754: десять разів по 0.1 дають не зовсім одиницю.

```java run
double[] tenths = new double[10];
Arrays.fill(tenths, 0.1);

double loop = 0;
for (double d : tenths) loop += d;

System.out.println(loop);
System.out.println(Arrays.stream(tenths).sum());
System.out.println(Arrays.stream(tenths).reduce(0, Double::sum));
```
```output
0.9999999999999999
1.0
0.9999999999999999
```

Цикл і `reduce` накопичили похибку, а `sum()` — ні! Він не додає в лоб. Усередині **компенсоване додавання**: поруч із сумою ведеться друга змінна, яка пам'ятає, скільки загубило або приписало останнє заокруглення, і наступний доданок одразу виправляють на цю величину. Схожий алгоритм у 1965 році описав Вільям Кехен, той самий, що стоїть за IEEE 754.

```text
звичайна сума:  s = s + x          хвостик втрачено

компенсована:   y = x - c          виправляємо доданок
(спершу c = 0)  t = s + y          тут знову заокруглення
                c = (t - s) - y    ось він, новий хвостик
                s = t
```

У рядку для `c` алгебра сказала б, що `(t - s) - y` дорівнює нулю. Для `double` це не так, і саме ця різниця є похибкою додавання.

Точності це додає багато, але дива не робить: кожне окреме 0.1 однаково неточне. Для грошей далі потрібен `BigDecimal` або цілі копійки.

> [!DEEP]
> Документація `DoubleStream.sum()` чесно попереджає: точний алгоритм не зафіксовано, а результат може залежати від порядку доданків, бо додавання `double` не асоціативне. На практиці це означає, що послідовний і паралельний стрім мають право відрізнятися в останніх цифрах. Якщо вам потрібна побітова відтворюваність, рахуйте в циклі або в `BigDecimal`.

:::quiz
Чому `mapToInt(Order::cents).sum()` небезпечний для звіту за рік великого магазину?
- [ ] `sum` поверне `OptionalInt`, і порожній рік зламає програму
- [ ] Через пакування кожного числа забракне пам'яті
- [x] Сума копійок може перевищити 2 147 483 647 і мовчки стати від'ємною
- [ ] Результат буде неточний, бо всередині рахують у `double`
! 2 147 483 647 копійок — це лише 21,5 мільйона гривень. Допоможе `mapToLong`. `sum` повертає звичайний `int`, пакування в `IntStream` немає, а цілі додають як цілі.
:::

## Символи рядка

У рядка є метод `chars()`, і повертає він… `IntStream`. Окремого стріма для `char` у бібліотеці немає: вирішили, що трьох примітивних досить. Звідси класичний подив:

```java run
"Йой".chars().forEach(System.out::println);

System.out.println("Йой".chars()
        .mapToObj(c -> (char) c)
        .toList());

System.out.println("банан".chars().filter(c -> c == 'н').count());
System.out.println("7 пар по 2".chars()
        .filter(Character::isDigit)
        .map(c -> c - '0')
        .sum());
```
```output
1049
1086
1081
[Й, о, й]
2
9
```

Друкуються коди, бо `println(int)` не здогадується, що це літера. Щоб отримати символи, перетворіть їх явно: `mapToObj(c -> (char) c)`. А для підрахунків коди навіть зручні, і порівнювати їх із `'н'` можна напряму.

> [!NOTE]
> `chars()` дає кодові одиниці UTF-16, тож смайлик, який займає дві, розпадеться на половинки. Якщо в тексті можливі такі символи, беріть `codePoints()` і збирайте рядок назад через `Character.toString(codePoint)`.

:::exercise Серцевий ритм
Фітнес-браслет надіслав виміри пульсу. Нуль означає, що датчик не спрацював, такі виміри треба відкинути. Напишіть метод `report(int[] pulse)`, який друкує:

1. `вимірів: N`, скільки справних;
2. `від A до B`, найменший і найбільший;
3. `середнє: X`, середнє, *відкинувши дробову частину*;
4. `піки: [...]`, список номерів (індексів у початковому масиві), де пульс більший за 100.

Якщо справних вимірів немає, друкується лише `даних немає`.

@hint `Arrays.stream(pulse).filter(p -> p > 0).summaryStatistics()` дає перші три відповіді.
@hint `(int) stats.getAverage()` відкидає дробову частину.
@hint Індекси: `IntStream.range(0, pulse.length).filter(i -> pulse[i] > 100).boxed().toList()`.

```java starter
import java.util.*;
import java.util.stream.*;

public class Main {
    static void report(int[] pulse) {
        System.out.println("даних немає");   // TODO
    }

    public static void main(String[] args) {
        report(new int[] {72, 0, 110, 97, 0, 131});
        report(new int[] {0, 0});
    }
}
```
```java solution
import java.util.*;
import java.util.stream.*;

public class Main {
    static void report(int[] pulse) {
        IntSummaryStatistics stats = Arrays.stream(pulse)
                .filter(p -> p > 0)
                .summaryStatistics();
        if (stats.getCount() == 0) {
            System.out.println("даних немає");
            return;
        }
        System.out.println("вимірів: " + stats.getCount());
        System.out.println("від " + stats.getMin()
                + " до " + stats.getMax());
        System.out.println("середнє: " + (int) stats.getAverage());
        System.out.println("піки: " + IntStream.range(0, pulse.length)
                .filter(i -> pulse[i] > 100)
                .boxed()
                .toList());
    }

    public static void main(String[] args) {
        report(new int[] {72, 0, 110, 97, 0, 131});
        report(new int[] {0, 0});
    }
}
```
```output
вимірів: 4
від 72 до 131
середнє: 102
піки: [2, 5]
даних немає
```
:::

## Підсумок

- `IntStream`, `LongStream` і `DoubleStream` тримають голі числа без пакування й мають `sum`, `average`, `summaryStatistics`.
- `mapToInt` веде до примітивів, `boxed` і `mapToObj` — назад до об'єктів.
- `range` замінює лічильник циклу й дає змогу працювати з індексами.
- `IntStream.sum()` переповнюється мовчки: для великих сум переходьте до `long` заздалегідь.
- `DoubleStream.sum()` компенсує похибки заокруглення, тому буває точнішим за цикл.
- `chars()` повертає коди, а не літери.

Ми вже кілька разів казали «а в паралельному стрімі…». Час виконати обіцянку: додати одне слово, задіяти всі ядра процесора й дізнатися, чому від цього часто стає тільки гірше.
