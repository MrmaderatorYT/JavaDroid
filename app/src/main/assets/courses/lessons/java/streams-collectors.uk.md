# Колектори та groupingBy

Маємо продажі книгарні: місто, жанр, сума. Керівниця питає: «Скільки ми заробили в кожному місті?» Циклом це десяток рядків: завести мапу, для кожного продажу перевірити, чи є вже таке місто, якщо немає — покласти нуль, дістати, додати, покласти назад. Помилитися є де.

Стрімом це один вираз:

```java run
import java.util.*;
import java.util.stream.*;

public class Main {
    record Sale(String city, String genre, int amount) { }

    static final List<Sale> SALES = List.of(
            new Sale("Київ", "роман", 300),
            new Sale("Львів", "поезія", 150),
            new Sale("Київ", "поезія", 200),
            new Sale("Одеса", "роман", 400),
            new Sale("Львів", "роман", 250));

    public static void main(String[] args) {
        Map<String, Integer> byCity = SALES.stream()
                .collect(Collectors.groupingBy(
                        Sale::city,
                        TreeMap::new,
                        Collectors.summingInt(Sale::amount)));
        System.out.println(byCity);
    }
}
```
```output
{Київ=500, Львів=400, Одеса=400}
```

«Згрупуй за містом, підсумуй суми». Операція `collect` бере один аргумент, **колектор** (collector), тобто рецепт накопичення. Готові рецепти лежать у класі `Collectors`, і цей урок саме про них. Книгарня буде з нами до кінця.

## Що таке колектор

В уроці про `reduce` ми бачили, що склеювати список чи рядок «незмінним» згортанням дорого. Колектор робить інакше. Він знає чотири речі:

1. як створити порожній контейнер (`supplier`);
2. як додати в нього один елемент (`accumulator`);
3. як поєднати два контейнери, якщо працювали кілька потоків (`combiner`);
4. як наприкінці перетворити контейнер на результат (`finisher`).

```text
             supplier        accumulator         finisher
joining():   StringBuilder ─► append, append… ─► toString()
toList():    ArrayList     ─► add, add, add…  ─► (він сам)
```

Самі ці функції доведеться писати нечасто. Але пам'ятаючи про них, легше зрозуміти, як колектори вкладаються один в одного.

Найпростіші ви вже зустрічали:

```java run
List<String> words = List.of("грім", "гай", "грім", "дощ");

String joined = words.stream()
        .collect(Collectors.joining(", ", "<", ">"));
TreeSet<String> unique = words.stream()
        .collect(Collectors.toCollection(TreeSet::new));
double average = words.stream()
        .collect(Collectors.averagingInt(String::length));

System.out.println(joined);
System.out.println(unique);
System.out.println(average);
```
```output
<грім, гай, грім, дощ>
[гай, грім, дощ]
3.5
```

`joining` може отримати роздільник, а також початок і кінець. Він сам не ставить зайвої коми наприкінці, про яку всі забувають у циклі. `toCollection` приймає постачальника й збирає в будь-яку колекцію, яку ви назвете. (Є й `toSet()`, але порядок у звичайній множині непередбачуваний, тому для показу ми беремо `TreeSet`.)

> [!TIP]
> Результат `collect` спершу кладіть у змінну, а вже потім друкуйте. Якщо запхати складний колектор прямо в `println(…)`, компілятор мусить водночас вгадати і тип результату, і котрий із десяти `println` ви мали на увазі. Часто він здається й видає сторінку тексту про `inference variable R has incompatible bounds`, хоча сам колектор правильний.

## toMap: ключ, значення і неминучий дублікат

`toMap` просить дві функції: що взяти ключем, а що значенням. І рано чи пізно ви побачите таке:

```java run jvm throws
import java.util.*;
import java.util.stream.*;

public class Main {
    record Sale(String city, int amount) { }

    public static void main(String[] args) {
        Map<String, Integer> map = Stream.of(
                        new Sale("Київ", 300),
                        new Sale("Львів", 150),
                        new Sale("Київ", 200))
                .collect(Collectors.toMap(Sale::city, Sale::amount));
        System.out.println(map);
    }
}
```
```output
Exception in thread "main" java.lang.IllegalStateException: Duplicate key Київ (attempted merging values 300 and 200)
	…
	at Main.main(Main.java:12)
```

Два продажі в Києві, а ключ у мапі один. Що робити: лишити перший, останній, додати? Бібліотека не вгадує, а зупиняється. Порівняйте з `map.put`, який мовчки затер би старе значення: виняток тут кращий, бо втрата даних без попередження гірша за падіння.

Якщо дублікати очікувані, скажіть, як їх поєднати. Це третій аргумент, **функція злиття** (merge function). А четвертим можна назвати мапу:

```java run
import java.util.*;
import java.util.stream.*;

public class Main {
    record Sale(String city, int amount) { }

    public static void main(String[] args) {
        List<Sale> sales = List.of(
                new Sale("Одеса", 400),
                new Sale("Київ", 300),
                new Sale("Київ", 200));

        Map<String, Integer> total = sales.stream()
                .collect(Collectors.toMap(Sale::city, Sale::amount,
                        Integer::sum, TreeMap::new));
        Map<String, Integer> latest = sales.stream()
                .collect(Collectors.toMap(Sale::city, Sale::amount,
                        (old, now) -> now, LinkedHashMap::new));
        System.out.println(total);
        System.out.println(latest);
    }
}
```
```output
{Київ=500, Одеса=400}
{Одеса=400, Київ=200}
```

`Integer::sum` додав, `(old, now) -> now` лишив останнє. `TreeMap` упорядкував ключі, `LinkedHashMap` зберіг порядок появи. Без четвертого аргументу буде `HashMap`, порядок якої, як ви знаєте з розділу про колекції, нічого не обіцяє.

> [!WARNING]
> `toMap` не терпить `null` серед *значень*: кине `NullPointerException`, хоча сама `HashMap` такі значення дозволяє. Причина всередині: колектор додає через методи, для яких `null` означає «нічого немає». Відфільтруйте порожні значення заздалегідь.

## groupingBy: розкласти по шухлядах

Коли з одним ключем пов'язано *багато* елементів, потрібен `groupingBy`. У найпростішій формі він бере лише **класифікатор**, функцію, що каже, у яку шухляду покласти елемент:

```java
Map<String, List<Sale>> byGenre =
        SALES.stream().collect(Collectors.groupingBy(Sale::genre));
```

```text
Sale(Київ, роман, 300)  ──┐      ┌─────────────────────────┐
Sale(Львів, поезія, 150)──┤      │ роман  ─► [Київ 300,    │
Sale(Київ, поезія, 200) ──┼─────►│            Одеса 400,   │
Sale(Одеса, роман, 400) ──┤      │            Львів 250]   │
Sale(Львів, роман, 250) ──┘      │ поезія ─► [Львів 150,   │
                                 │            Київ 200]    │
                                 └─────────────────────────┘
```

Але список елементів потрібен рідко. Частіше потрібно щось *про* групу: скільки їх, яка сума, які назви. Наївно хочеться потім пройти мапою і кожен список обробити. Не треба: `groupingBy` приймає другий колектор, який обробляє вміст кожної шухляди. Його називають **внутрішнім**, або downstream, буквально «нижче за течією»:

```java run
import java.util.*;
import java.util.stream.*;

public class Main {
    record Sale(String city, String genre, int amount) { }

    public static void main(String[] args) {
        List<Sale> sales = List.of(
                new Sale("Київ", "роман", 300),
                new Sale("Львів", "поезія", 150),
                new Sale("Київ", "поезія", 200),
                new Sale("Одеса", "роман", 400),
                new Sale("Львів", "роман", 250));

        Map<String, Long> count = sales.stream()
                .collect(Collectors.groupingBy(Sale::genre,
                        TreeMap::new, Collectors.counting()));

        Map<String, List<String>> cities = sales.stream()
                .collect(Collectors.groupingBy(Sale::genre,
                        TreeMap::new, Collectors.mapping(
                                Sale::city, Collectors.toList())));

        Map<String, Map<String, Integer>> nested = sales.stream()
                .collect(Collectors.groupingBy(Sale::city,
                        TreeMap::new, Collectors.groupingBy(Sale::genre,
                                TreeMap::new,
                                Collectors.summingInt(Sale::amount))));

        System.out.println(count);
        System.out.println(cities);
        System.out.println(nested);
    }
}
```
```output
{поезія=2, роман=3}
{поезія=[Львів, Київ], роман=[Київ, Одеса, Львів]}
{Київ={поезія=200, роман=300}, Львів={поезія=150, роман=250}, Одеса={роман=400}}
```

Ось де розкривається краса задуму: колектори **вкладаються**, як кубики. `counting()` рахує елементи групи. `mapping(f, c)` спершу перетворює кожен елемент, а тоді віддає внутрішньому колектору. А оскільки `groupingBy` сам є колектором, його можна вкласти в інший `groupingBy` і отримати зведену таблицю.

Читайте такий вираз зовні всередину: «згрупуй за містом; усередині групи згрупуй за жанром; усередині — підсумуй».

Найуживаніші внутрішні колектори:

| Колектор | Що робить з групою |
|---|---|
| `counting()` | рахує, результат `Long` |
| `summingInt(f)`, `averagingInt(f)` | сума, середнє |
| `mapping(f, c)` | перетворює елементи, потім `c` |
| `filtering(p, c)` | відбирає елементи, потім `c` (Java 9) |
| `flatMapping(f, c)` | розгортає елементи, потім `c` (Java 9) |
| `minBy(cmp)`, `maxBy(cmp)` | крайній, у вигляді `Optional` |
| `reducing(id, op)` | згортання всередині групи |

> [!NOTE]
> Навіщо `filtering`, якщо є `filter`? Через порожні групи. `filter` *перед* групуванням викине елементи, і місто без жодного великого продажу зникне з мапи зовсім. `filtering` усередині групи лишить місто з порожнім списком або нулем. Звіт «0 продажів» і відсутній рядок — різні речі.

:::quiz
Що поверне `Stream.of("а", "бб", "вв", "г").collect(groupingBy(String::length, counting()))`?
- [ ] `{а=1, бб=2, вв=2, г=1}`
- [x] `{1=2, 2=2}`
- [ ] `{1=[а, г], 2=[бб, вв]}`
- [ ] `4`
! Ключ — довжина, бо саме її дає класифікатор. Внутрішній колектор `counting` замінює список групи на кількість. Без нього вийшов би третій варіант.
:::

## partitioningBy: рівно дві купи

Якщо запитання має відповідь «так» або «ні», зручніший `partitioningBy`:

```java run
Map<Boolean, List<Integer>> parts = Stream.of(5, 12, 7, 20)
        .collect(Collectors.partitioningBy(n -> n >= 10));
System.out.println(parts);

Map<Boolean, Long> none = Stream.<Integer>empty()
        .collect(Collectors.partitioningBy(n -> n >= 10,
                Collectors.counting()));
System.out.println(none);
```
```output
{false=[5, 7], true=[12, 20]}
{false=0, true=0}
```

Чим він кращий за `groupingBy(n -> n >= 10)`? Обидва ключі є **завжди**, навіть якщо група порожня. `parts.get(true)` ніколи не поверне `null`.

## Доробити результат

Інколи до відповіді бракує останнього кроку. `maxBy` дає `Optional`, а ми точно знаємо, що порожніх груп не буває. `collectingAndThen(c, f)` збирає колектором `c`, а потім один раз застосовує функцію:

```java run jvm
import java.util.*;
import java.util.stream.*;

public class Main {
    record Sale(String city, int amount) { }

    public static void main(String[] args) {
        List<Sale> sales = List.of(
                new Sale("Київ", 300), new Sale("Київ", 200),
                new Sale("Львів", 150), new Sale("Львів", 250));

        Map<String, Integer> best = sales.stream()
                .collect(Collectors.groupingBy(Sale::city, TreeMap::new,
                        Collectors.collectingAndThen(
                                Collectors.maxBy(Comparator
                                        .comparingInt(Sale::amount)),
                                top -> top.orElseThrow().amount())));
        System.out.println(best);

        String summary = sales.stream().collect(Collectors.teeing(
                Collectors.counting(),
                Collectors.summingInt(Sale::amount),
                (n, sum) -> n + " продажі на " + sum + " грн"));
        System.out.println(summary);
    }
}
```
```output
{Київ=300, Львів=250}
4 продажі на 900 грн
```

Друга частина показує `teeing` (Java 12), названий на честь трійника для труб у формі літери T. Кожен елемент іде одразу **у два** колектори, а наприкінці їхні результати поєднує функція. Стрім одноразовий, пройти його двічі не можна, тож `teeing` рятує, коли за один прохід потрібні дві відповіді.

```text
                ┌─► counting()   ─► 4   ─┐
елементи ──► T ─┤                        ├─► (n, sum) -> …
                └─► summingInt() ─► 900 ─┘
```

## Власний колектор

Готових вистачає майже завжди. Але написати свій раз корисно, щоб магія зникла. `Collector.of` приймає ті самі чотири функції, з яких ми почали. Зробимо колектор, який знаходить найдовшу серію однакових елементів поспіль:

```java run
import java.util.stream.*;

public class Main {
    static class Series {
        Object last;
        int current;
        int best;

        void add(Object item) {
            current = item.equals(last) ? current + 1 : 1;
            last = item;
            best = Math.max(best, current);
        }
    }

    static <T> Collector<T, ?, Integer> longestRun() {
        return Collector.of(
                Series::new,
                Series::add,
                (a, b) -> {
                    throw new UnsupportedOperationException(
                            "лише послідовно");
                },
                series -> series.best);
    }

    public static void main(String[] args) {
        System.out.println(Stream.of("о", "р", "р", "о", "о", "о", "р")
                .collect(longestRun()));
        System.out.println(Stream.empty().collect(longestRun()));
    }
}
```
```output
3
0
```

`Series` — змінний контейнер. Для кожного нового `collect` створюється свій, тож стану між запусками не лишається. Третю функцію, об'єднувач, ми чесно залишили «не вмію»: серія може перетнути межу між частинами, і правильно склеїти їх складніше. Для послідовного стріма вона не потрібна, а в паралельному виняток краще за хибну відповідь.

> [!DEEP]
> Знак питання в типі `Collector<T, ?, Integer>` — це тип контейнера. Він є внутрішньою справою колектора, тож назовні його ховають маскою. Саме тому в повідомленнях компілятора про невдалий `collect` трапляються страшні `CAP#1`: це ім'я, яке він дав невідомому типові.

:::quiz
Потрібна мапа «ім'я автора → *кількість* книжок», і автори без жодної книжки після 2000 року мають лишитися в ній із нулем. Що вибрати?
- [ ] `filter(після 2000)`, потім `groupingBy(author, counting())`
- [ ] `partitioningBy(після 2000, counting())`
- [x] `groupingBy(author, filtering(після 2000, counting()))`
- [ ] `toMap(author, b -> 1)`
! `filter` до групування викинув би всі книжки такого автора, і ключ не з'явився б. `partitioningBy` дає тільки два ключі, `true` і `false`. `toMap` без функції злиття впаде на другій книжці того самого автора.
:::

## Коли зупинитися

Вкладати колектори можна безмежно, і це спокуса. Вираз із трьома рівнями `groupingBy` ще зрозумілий, коли його щойно написали, і вже незрозумілий за тиждень. Допомагають два прийоми: винести внутрішній колектор у змінну з іменем або розбити конвеєр на два — спершу згрупувати, потім окремим стрімом обробити `entrySet()`. Другий прохід маленькою мапою не коштує нічого.

:::exercise Частота слів
Напишіть програму, яка аналізує текст і друкує три рядки.

1. Мапу «слово → скільки разів трапилось», відсортовану за словом (`TreeMap`). Слова розділені одним пробілом, регістр зведіть до нижнього (`Locale.ROOT`).
2. Мапу «довжина → слова цієї довжини». Ключі за зростанням, слова в групі без повторів і впорядковані (`TreeSet`).
3. Найчастіше слово у форматі `слово xN`. Якщо таких кілька, візьміть те, що стоїть у `TreeMap` раніше.

Упорядкування тут скрізь звичайне, `String.compareTo`, тобто за кодами символів. З українськими літерами воно інколи дивує: `долю` стоїть перед `долі`, бо код літери «і» більший за код «ю».

@hint Перша мапа: `groupingBy(w -> w, TreeMap::new, counting())`. Замість `w -> w` пишуть `Function.identity()`.
@hint Друга: `groupingBy(String::length, TreeMap::new, toCollection(TreeSet::new))`.
@hint Третій рядок: стрім із `counts.entrySet()`, порівняння `Map.Entry.comparingByValue()`. Який із кількох однаково найбільших поверне `max`, документація не уточнює, тож надійніше відсортувати за спаданням і взяти `findFirst()`: сортування стабільне, а `TreeMap` уже впорядкована за словом.

```java starter
import java.util.*;
import java.util.stream.*;

public class Main {
    public static void main(String[] args) {
        String text = "Тече вода в синє море та не витікає "
                + "шука козак свою долю а долі немає в море";
        List<String> words = Stream.of(text.split(" "))
                .map(w -> w.toLowerCase(Locale.ROOT))
                .toList();

        Map<String, Long> counts = new TreeMap<>();              // TODO
        System.out.println(counts);

        Map<Integer, TreeSet<String>> byLength = new TreeMap<>(); // TODO
        System.out.println(byLength);

        System.out.println("? x?");                              // TODO
    }
}
```
```java solution
import java.util.*;
import java.util.stream.*;

public class Main {
    public static void main(String[] args) {
        String text = "Тече вода в синє море та не витікає "
                + "шука козак свою долю а долі немає в море";
        List<String> words = Stream.of(text.split(" "))
                .map(w -> w.toLowerCase(Locale.ROOT))
                .toList();

        Map<String, Long> counts = words.stream()
                .collect(Collectors.groupingBy(w -> w,
                        TreeMap::new, Collectors.counting()));
        System.out.println(counts);

        Map<Integer, TreeSet<String>> byLength = words.stream()
                .collect(Collectors.groupingBy(String::length,
                        TreeMap::new,
                        Collectors.toCollection(TreeSet::new)));
        System.out.println(byLength);

        Comparator<Map.Entry<String, Long>> byCount =
                Map.Entry.comparingByValue();
        System.out.println(counts.entrySet().stream()
                .sorted(byCount.reversed())
                .findFirst()
                .map(e -> e.getKey() + " x" + e.getValue())
                .orElse("слів немає"));
    }
}
```
```output
{а=1, в=2, витікає=1, вода=1, долю=1, долі=1, козак=1, море=2, не=1, немає=1, свою=1, синє=1, та=1, тече=1, шука=1}
{1=[а, в], 2=[не, та], 4=[вода, долю, долі, море, свою, синє, тече, шука], 5=[козак, немає], 7=[витікає]}
в x2
```
:::

## Підсумок

- Колектор — це рецепт: створити контейнер, додати елемент, поєднати контейнери, завершити. `collect` виконує рецепт.
- `toMap` падає на дублікатах ключа, доки ви не дасте функцію злиття.
- `groupingBy` розкладає елементи за ключем, а внутрішній колектор вирішує, що зробити з кожною групою. Колектори вкладаються один в один.
- `partitioningBy` завжди має обидва ключі, `teeing` дає дві відповіді за один прохід, `collectingAndThen` дороблює результат.
- Назвіть мапу явно (`TreeMap::new`, `LinkedHashMap::new`), якщо порядок має значення.

У цьому уроці ви бачили `summingInt` та `averagingInt` з незмінним `Int` у назві. Настав час розібратися, чому стріми примітивів — окрема історія і скільки насправді коштує звичайний `Integer`.
