# Маски ? extends і ? super (PECS)

`Integer` успадковує `Number`, отже будь-де, де чекають `Number`, можна передати `Integer`. Це ми вже знаємо напевно. Тому наступний код виглядає бездоганним, але компілятор його відкидає:

```java compile-fail
import java.util.*;

class Demo {
    static double sum(List<Number> numbers) {
        double total = 0;
        for (Number n : numbers) total += n.doubleValue();
        return total;
    }

    static void test() {
        List<Integer> marks = new ArrayList<>();
        marks.add(12);
        sum(marks);
    }
}
```

```text
error: incompatible types:
    List<Integer> cannot be converted to List<Number>
        sum(marks);
            ^
```

Список цілих чисел — це ж список чисел? У житті так. У Java ні, і зараз ми переконаємося, що вона має рацію.

## Чому List<Integer> не є List<Number>

Припустімо на хвилину, що компілятор погодився. Тоді можна було б написати таке:

```java
List<Integer> marks = new ArrayList<>();
List<Number> numbers = marks;    // уявімо, що це дозволено
numbers.add(3.14);               // Double — теж Number, усе чесно
int first = marks.get(0);        // а тут лежить Double!
```

Кожен рядок окремо логічний. `numbers` — список чисел, і додати до нього 3.14 цілком законно. Але `numbers` і `marks` — це *той самий* об'єкт, дві стрілки на один список. Через одну з них ми поклали `Double`, а через іншу дістаємо `Integer`. Програма, у якій немає жодного приведення, впала б із `ClassCastException`, і вся користь від generics зникла б.

Отже, проблема не в читанні, а в **записі**. Список цілих справді можна *читати* як список чисел. *Класти* в нього довільне число не можна.

Тому Java обрала сувору поведінку: `List<Integer>` і `List<Number>` — непов'язані типи, хоч би як були пов'язані `Integer` і `Number`. Це називають **інваріантністю** (invariance).

```text
   Number                     Object
     ▲                          ▲
     │                          │
  Integer            List<Number>   List<Integer>
                        між ними зв'язку немає
```

### А масиви дозволяють

Масиви старші за generics, і з ними вчинили інакше. `Integer[]` є підтипом `Number[]`, тож компілятор пропускає ту саму історію:

```java run jvm throws
Integer[] marks = {12, 10};
Number[] numbers = marks;     // масивам можна
System.out.println("поки все гаразд");
numbers[0] = 3.14;
```
```output
поки все гаразд
Exception in thread "main" java.lang.ArrayStoreException: java.lang.Double
	at SnippetRunner.main(SnippetRunner.java:20)
```

Масив пам'ятає, якого він типу, і перевіряє кожен запис під час виконання. Помилку спіймано, але пізно, і до того ж за перевірку ви платите навіть тоді, коли помилок немає. Навіщо так зробили? У Java 1.0 generics не було, а метод на кшталт «відсортувати будь-який масив об'єктів» був потрібен. Без цієї поступки його довелося б писати для кожного типу окремо. Тепер такої потреби немає, а масиви змінювати пізно.

## Маска extends: тільки читаємо

Повернімося до `sum`. Йому ж не потрібно нічого *додавати* до списку, лише читати! Треба сказати це компілятору: «дай список чисел *якогось* виду, а я обіцяю нічого туди не класти». Для цього існує **маска** (wildcard) — знак питання:

```java run
import java.util.*;

public class Main {
    static double sum(List<? extends Number> numbers) {
        double total = 0;
        for (Number n : numbers) total += n.doubleValue();
        return total;
    }

    public static void main(String[] args) {
        List<Integer> marks = new ArrayList<>(List.of(12, 10, 11));
        List<Double> prices = new ArrayList<>(List.of(0.5, 2.25));
        System.out.println(sum(marks));
        System.out.println(sum(prices));
        System.out.println(sum(new ArrayList<Number>()));
    }
}
```
```output
33.0
2.75
0.0
```

`List<? extends Number>` читається так: «список елементів *якогось невідомого типу*, про який я знаю тільки, що це підтип `Number`». Це може бути `List<Integer>`, `List<Double>`, `List<BigDecimal>` або сам `List<Number>`. Діставати з нього безпечно, бо хоч би що там лежало, воно є числом. А тепер спробуймо покласти:

```java compile-fail
import java.util.*;

class Demo {
    static void addOne(List<? extends Number> numbers) {
        Number first = numbers.get(0);   // можна
        numbers.add(1);                  // не можна
    }
}
```

```text
error: incompatible types: int cannot be converted to CAP#1
        numbers.add(1);
                    ^
  where CAP#1 is a fresh type-variable:
    CAP#1 extends Number from capture of ? extends Number
```

`CAP#1` — це ім'я, яке компілятор дав тому невідомому типу. Він міркує так: «справжній тип елементів мені невідомий. Раптом це `List<Double>`? Тоді `1` туди не можна. Гарантувати не можу — не пропускаю». Обіцянку «нічого не класти» він узяв із нас самих, тепер стежить, щоб ми її дотримали.

Єдине, що дозволено покласти, це `null`, бо він підходить до кожного посилального типу. Користі з цього небагато.

> [!WARNING]
> `List<? extends Number>` часто описують як «список, куди можна класти будь-які числа». Усе навпаки! Для цього підходить саме `List<Number>`. Маска означає «*один* конкретний тип, але я не знаю який».

:::quiz
Який виклик скомпілюється для параметра `List<? extends Number> list`?
- [ ] `list.add(Integer.valueOf(5))`
- [ ] `list.add(list.get(0))`
- [x] `Number n = list.get(0)`
- [ ] `Integer i = list.get(0)`
! Прочитати елемент як `Number` безпечно завжди. Як `Integer` — ні, бо це може бути список `Double`. Додати не можна нічого, навіть елемент із того самого списку: `get` повертає його вже як «якесь число», і зв'язок із невідомим типом утрачено.
:::

## Маска super: тільки пишемо

Тепер дзеркальна задача. Метод наповнює список цілими числами:

```java
static void fill(List<Integer> target, int count) {
    for (int i = 1; i <= count; i++) target.add(i);
}
```

Чи можна цілі числа складати в `List<Number>`? Цілком: кожен `Integer` є числом. А в `List<Object>`? Теж. Проте інваріантність знову не пустить: чекають рівно `List<Integer>`. Маска `? extends` тут не допоможе, вона забороняє запис. Потрібне обмеження з іншого боку: «якийсь тип, що є *предком* `Integer` або ним самим».

```java run
import java.util.*;

public class Main {
    static void fill(List<? super Integer> target, int count) {
        for (int i = 1; i <= count; i++) target.add(i);
    }

    public static void main(String[] args) {
        List<Number> numbers = new ArrayList<>();
        numbers.add(0.5);
        fill(numbers, 3);
        System.out.println(numbers);

        List<Object> anything = new ArrayList<>();
        anything.add("старт");
        fill(anything, 2);
        System.out.println(anything);
    }
}
```
```output
[0.5, 1, 2, 3]
[старт, 1, 2]
```

Тепер запис безпечний: хоч би яким був справжній тип елементів, `Integer` до нього підходить. А от із читанням гірше. Що може лежати в `List<? super Integer>`? Може, числа, а може, і рядки, як у другому випадку. Єдиний тип, який точно підійде всьому, — `Object`. Тому `Object o = target.get(0)` скомпілюється, а `Integer i = target.get(0)` ні.

## PECS

Складімо дві маски поруч:

| Тип параметра | Читати як | Класти |
|---|---|---|
| `List<Number>` | `Number` | будь-які числа |
| `List<? extends Number>` | `Number` | нічого (крім `null`) |
| `List<? super Integer>` | `Object` | `Integer` |
| `List<?>` | `Object` | нічого (крім `null`) |

Джошуа Блох у книжці Effective Java звів це до мнемоніки **PECS: producer — extends, consumer — super**. Дивіться на колекцію з погляду вашого методу. Якщо вона *виробляє* для вас елементи (ви з неї берете), це producer, пишіть `extends`. Якщо вона *споживає* ваші елементи (ви в неї кладете), це consumer, пишіть `super`. Якщо і те і те, маска не підходить, лишайте точний тип.

Найкраще PECS видно на методі копіювання, де є обидві ролі:

```java run
import java.util.*;

public class Main {
    static <T> void copy(List<? super T> to, List<? extends T> from) {
        for (T item : from) to.add(item);
    }

    public static void main(String[] args) {
        List<Integer> ints = List.of(1, 2);
        List<Double> doubles = List.of(3.5);
        List<Number> all = new ArrayList<>();
        copy(all, ints);
        copy(all, doubles);
        System.out.println(all);

        List<Object> log = new ArrayList<>(List.of("числа:"));
        copy(log, all);
        System.out.println(log);
    }
}
```
```output
[1, 2, 3.5]
[числа:, 1, 2, 3.5]
```

З `from` беремо, отже `extends`. У `to` кладемо, отже `super`. Параметр `T` між ними — місток, який гарантує: те, що вийшло з одного списку, підходить другому. Так само оголошено стандартний `Collections.copy`. (Поводиться він інакше: не додає, а *перезаписує* наявні елементи, тому приймач має бути не коротшим за джерело, а порожній дасть `IndexOutOfBoundsException`.) Якби обидва параметри були просто `List<T>`, жоден із трьох викликів вище не скомпілювався б, хоча всі вони безпечні.

### Порівняння — теж споживач

У минулому уроці ми писали `<T extends Comparable<T>>`. У стандартній бібліотеці ви побачите трохи довший варіант: `<T extends Comparable<? super T>>`. Звідки там `super`? `Comparable` *споживає* `T`: метод `compareTo` приймає елемент, а назад віддає лише число. За PECS йому личить `super`.

Різниця не академічна. Візьміть `LocalDate`: він реалізує `Comparable<ChronoLocalDate>`, тобто вміє порівнюватися зі *своїм предком*, загальною датою. Під вимогу «порівнюється саме з `LocalDate`» він формально не підходить:

```java run
import java.time.LocalDate;
import java.util.*;

public class Main {
    // з <T extends Comparable<T>> виклик із датами не скомпілюється
    static <T extends Comparable<? super T>> T max(List<? extends T> list) {
        T best = list.get(0);
        for (T item : list) {
            if (item.compareTo(best) > 0) best = item;
        }
        return best;
    }

    public static void main(String[] args) {
        List<LocalDate> releases = List.of(
                LocalDate.of(2023, 9, 19),
                LocalDate.of(2025, 9, 16),
                LocalDate.of(2021, 9, 14));
        LocalDate latest = max(releases);
        System.out.println(latest);
        System.out.println(max(List.of(4, 8, 6)));
    }
}
```
```output
2025-09-16
8
```

Те саме стосується `Comparator`: параметр оголошують як `Comparator<? super T>`. Якщо ви маєте компаратор, що впорядковує будь-які пристрої за ціною, ним можна сортувати й список телефонів. Було б дивно вимагати окремий.

:::quiz
Метод `void archive(List<Order> source, List<Order> target)` переносить замовлення з `source` у `target`. Як зробити сигнатуру найгнучкішою?
- [ ] `source: List<? super Order>`, `target: List<? extends Order>`
- [x] `source: List<? extends Order>`, `target: List<? super Order>`
- [ ] `source: List<?>`, `target: List<?>`
- [ ] `source: List<? extends Order>`, `target: List<? extends Order>`
! З `source` беруть, це producer, йому `extends`. У `target` кладуть, це consumer, йому `super`. Якщо поставити маски навпаки, не вдасться ні прочитати `Order`, ні записати його. А в список `List<?>` або `? extends` класти взагалі нічого не можна.
:::

## Просто знак питання

Маска без меж, `List<?>`, означає «список невідомо чого». Вона доречна, коли метод до елементів байдужий: йому досить розміру або `toString`. Наприклад, `static boolean isLong(List<?> list) { return list.size() > 100; }`.

Не плутайте три схожі записи:

- `List<Object>` — список, у який можна класти все. `List<String>` сюди передати не можна.
- `List` (сирий тип) — «вимкни перевірки». Передати можна все, і зіпсувати теж.
- `List<?>` — передати можна все, а зіпсувати не дадуть.

## Захоплення маски

Напишімо метод, що міняє місцями два елементи. До типу байдуже, отже `List<?>`:

```java compile-fail
import java.util.*;

class Demo {
    static void swap(List<?> list, int i, int j) {
        Object saved = list.get(i);
        list.set(i, list.get(j));
        list.set(j, saved);
    }
}
```

```text
error: incompatible types: Object cannot be converted to CAP#1
```

Прикро: ми знаємо, що елемент зі списку можна покласти назад у той самий список, а компілятор ні. Для нього кожен `?` — це невідоме без імені. Дістали елемент — і зв'язок із невідомим загубився, лишився `Object`. Порятунок у тому, щоб дати невідомому *ім'я*, тобто перетворити маску на параметр типу:

```java run
import java.util.*;

public class Main {
    static void swap(List<?> list, int i, int j) {
        swapNamed(list, i, j);
    }

    private static <T> void swapNamed(List<T> list, int i, int j) {
        T saved = list.get(i);
        list.set(i, list.get(j));
        list.set(j, saved);
    }

    public static void main(String[] args) {
        List<String> queue = new ArrayList<>(List.of("Оля", "Юрко", "Іра"));
        swap(queue, 0, 2);
        System.out.println(queue);
    }
}
```
```output
[Іра, Юрко, Оля]
```

У момент виклику `swapNamed` компілятор «захоплює» маску: каже собі «там якийсь один конкретний тип, назву його `T`». Це називають **захопленням** (wildcard capture), звідси й `CAP#1` у повідомленнях. Приватний метод, який існує лише заради цього, так і називають: помічник захоплення (capture helper). Назовні лишається проста сигнатура з `?`, а ім'я для невідомого типу — подробиця всередині класу.

## Маска чи параметр?

Метод `sum` можна записати двома способами: `sum(List<? extends Number> list)` і `<T extends Number> double sum(List<T> list)`. Обидва працюють. Як обирати?

- Тип згадується в сигнатурі **один раз** — беріть маску. Ім'я, яке ні з чим не пов'язане, лише захаращує заголовок.
- Тип треба **пов'язати** з чимось: з іншим параметром, з результатом, з локальною змінною — потрібен параметр `T`.
- У **типі результату** маска майже завжди помилка. Метод `List<? extends Number> load()` змушує кожного, хто його викликає, жити зі списком, у який нічого не покласти. Маски роблять гнучкими *входи*; виходи мають бути точними.

> [!TIP]
> Добра ознака вдалої сигнатури: користувач методу про маски навіть не здогадується. Він передає свої списки, і все просто працює.

:::exercise Склад пристроїв
Є клас `Device` та його нащадок `Phone`. Допишіть сигнатури двох методів так, щоб `main` скомпілювався, і реалізуйте їх:

- `cheapest(items, order)` повертає найменший елемент списку за компаратором; список може бути списком телефонів, а компаратор — для будь-яких пристроїв;
- `moveAll(from, to)` перекладає всі елементи з `from` у `to`, після чого `from` порожній.

У заготовці заважають точні типи `List<T>` і `Comparator<T>`, тому три виклики в `main` закоментовано. Розкоментуйте їх. Програма має надрукувати `Phone Nokia 900`, потім `0 2`.

@hint Список у `cheapest` постачає елементи, а компаратор їх споживає.
@hint `static <T> T cheapest(List<? extends T> items, Comparator<? super T> order)`.
@hint У `moveAll` достатньо `to.addAll(from)` і `from.clear()`: очищати список із маскою `extends` дозволено, бо це не додавання.

```java starter
import java.util.*;

public class Main {
    static class Device {
        final String name;
        final int price;
        Device(String name, int price) { this.name = name; this.price = price; }
        public String toString() {
            return getClass().getSimpleName() + " " + name + " " + price;
        }
    }

    static class Phone extends Device {
        Phone(String name, int price) { super(name, price); }
    }

    static class ByPrice implements Comparator<Device> {
        public int compare(Device a, Device b) {
            return Integer.compare(a.price, b.price);
        }
    }

    static <T> T cheapest(List<T> items, Comparator<T> order) {
        return items.get(0);   // TODO
    }

    static <T> void moveAll(List<T> from, List<T> to) {
        // TODO
    }

    public static void main(String[] args) {
        List<Phone> phones = new ArrayList<>();
        phones.add(new Phone("Pixel", 25000));
        phones.add(new Phone("Nokia", 900));
        List<Device> storage = new ArrayList<>();

        // Phone best = cheapest(phones, new ByPrice());
        // System.out.println(best);
        // moveAll(phones, storage);
        System.out.println(phones.size() + " " + storage.size());
    }
}
```
```java solution
import java.util.*;

public class Main {
    static class Device {
        final String name;
        final int price;
        Device(String name, int price) { this.name = name; this.price = price; }
        public String toString() {
            return getClass().getSimpleName() + " " + name + " " + price;
        }
    }

    static class Phone extends Device {
        Phone(String name, int price) { super(name, price); }
    }

    static class ByPrice implements Comparator<Device> {
        public int compare(Device a, Device b) {
            return Integer.compare(a.price, b.price);
        }
    }

    static <T> T cheapest(List<? extends T> items, Comparator<? super T> order) {
        T best = items.get(0);
        for (T item : items) {
            if (order.compare(item, best) < 0) best = item;
        }
        return best;
    }

    static <T> void moveAll(List<? extends T> from, List<? super T> to) {
        to.addAll(from);
        from.clear();
    }

    public static void main(String[] args) {
        List<Phone> phones = new ArrayList<>();
        phones.add(new Phone("Pixel", 25000));
        phones.add(new Phone("Nokia", 900));
        List<Device> storage = new ArrayList<>();

        Phone best = cheapest(phones, new ByPrice());
        System.out.println(best);
        moveAll(phones, storage);
        System.out.println(phones.size() + " " + storage.size());
    }
}
```
```output
Phone Nokia 900
0 2
```
:::

## Підсумок

- Узагальнені типи інваріантні: `List<Integer>` не є `List<Number>`, бо інакше через другий тип у список цілих поклали б дріб.
- Масиви таке дозволяють і розплачуються `ArrayStoreException` під час виконання.
- `? extends T` — джерело, з якого читають; `? super T` — приймач, у який пишуть. Коротко: PECS.
- `Comparable` і `Comparator` споживають елементи, тому в бібліотеці скрізь `? super T`.
- Маски — для параметрів методу. У типі результату вони лише заважають.

Ми вже кілька разів казали «сам список не знає, що в ньому рядки». Час розібратися, куди ж дівається `<String>` після компіляції.
