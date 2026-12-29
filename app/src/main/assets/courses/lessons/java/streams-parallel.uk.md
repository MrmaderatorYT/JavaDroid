# Паралельні потоки

У вашому телефоні, найімовірніше, вісім ядер. Звичайний стрім завантажує одне, решта сім тим часом відпочивають. А Stream API обіцяє спокусливе: допишіть одне слово, і працюватимуть усі.

```java run jvm
import java.util.stream.LongStream;

public class Main {
    static boolean isPrime(long n) {
        if (n < 2) return false;
        for (long d = 2; d * d <= n; d++) {
            if (n % d == 0) return false;
        }
        return true;
    }

    public static void main(String[] args) {
        long one = LongStream.rangeClosed(1, 50_000)
                .filter(Main::isPrime).count();
        long many = LongStream.rangeClosed(1, 50_000)
                .parallel()
                .filter(Main::isPrime).count();
        System.out.println(one + " " + many);
    }
}
```
```output
5133 5133
```

Той самий результат, а роботу розділено між ядрами. Жодного створеного потоку, жодного замка. (Для колекції замість `stream().parallel()` можна написати просто `parallelStream()`.)

Чому ж тоді це слово не дописують до кожного стріма? Бо воно часто нічого не дає, нерідко сповільнює, а інколи тихо псує результат. У цьому уроці ми розберемося, як воно працює, і тоді стане зрозуміло, коли його вживати.

Нам знадобиться слово «потік» у другому його значенні. **Потік виконання** (thread) — це окремий виконавець, що йде кодом незалежно від інших. Їм присвячено кілька наступних розділів, а поки уявляйте працівників в одній кімнаті: разом вони встигають більше, але заважають одне одному, якщо пишуть на тому самому аркуші.

## Розрізати, порахувати, поєднати

Паралельний стрім працює за давнім рецептом «розділяй і володарюй». Дані ріжуть навпіл, половини знову навпіл, доки шматки не стануть досить малими. Шматки обробляють різні потоки, а результати поєднують попарно:

```text
                [1 … 8]                   розрізати
              ╱         ╲
         [1 … 4]       [5 … 8]
         ╱    ╲        ╱    ╲
      [1 2]  [3 4]  [5 6]  [7 8]          порахувати
         3      7     11     15           (різні ядра)
         ╲    ╱        ╲    ╱
           10            26               поєднати
              ╲         ╱
                  36
```

Різати вміє спеціальний об'єкт, **`Spliterator`** (від *split* та *iterator*). Він є в кожного джерела й має метод `trySplit`: «віддай половину своїх елементів комусь іншому». Подивімося на нього без жодної паралельності:

```java run
import java.util.*;

public class Main {
    static void split(String name, Collection<Integer> data) {
        Spliterator<Integer> right = data.spliterator();
        Spliterator<Integer> left = right.trySplit();
        System.out.println(name + ": " + left.estimateSize()
                + " + " + right.estimateSize());
    }

    public static void main(String[] args) {
        List<Integer> numbers = new ArrayList<>();
        for (int i = 0; i < 1000; i++) numbers.add(i);

        split("ArrayList ", numbers);
        split("LinkedList", new LinkedList<>(numbers));
    }
}
```
```output
ArrayList : 500 + 500
LinkedList: 1000 + 0
```

Ось де ховається половина відповіді на запитання «чи буде швидше». `ArrayList` ділиться ідеально й миттєво: досить порахувати середній індекс. `LinkedList` середини не знає, до неї треба дійти вузол за вузлом. Тому він відрізає шматки по 1024 елементи й копіює їх у масив, а тут усі елементи вмістилися в перший же шматок. Паралелити нема чого.

За якістю поділу джерела можна розставити так:

| Джерело | Поділ |
|---|---|
| `ArrayList`, масиви, `IntStream.range` | чудовий |
| `HashSet`, `HashMap`, `TreeMap` | прийнятний |
| `LinkedList`, `Stream.iterate`, `BufferedReader.lines()` | поганий |

## Хто виконує роботу

Нових потоків стрім не створює. Є спільний на всю програму пул, `ForkJoinPool.commonPool()`, у якому працівників зазвичай на одного менше, ніж ядер. Останнім працівником стає той потік, що викликав термінальну операцію: він не чекає склавши руки, а бере шматки нарівні з іншими.

```java run jvm
import java.util.Set;
import java.util.concurrent.*;
import java.util.stream.IntStream;

public class Main {
    public static void main(String[] args) {
        System.out.println("ядер: "
                + Runtime.getRuntime().availableProcessors());
        System.out.println("у пулі: "
                + ForkJoinPool.commonPool().getParallelism());

        Set<String> workers = ConcurrentHashMap.newKeySet();
        IntStream.range(0, 10_000).parallel()
                .forEach(i -> workers.add(
                        Thread.currentThread().getName()));
        workers.forEach(System.out::println);
    }
}
```
```output any
ядер: 8
у пулі: 7
main
ForkJoinPool.commonPool-worker-1
ForkJoinPool.commonPool-worker-2
ForkJoinPool.commonPool-worker-3
```

Слово *спільний* тут ключове. Якщо один стрім займе всіх працівників чимось довгим, наприклад чеканням відповіді з мережі, решта паралельних стрімів програми стоятимуть у черзі, хоч процесор і вільний. Звідси тверде правило: у паралельних стрімах **рахують, а не чекають**. Для мережі й файлів є інші інструменти, до яких ми дійдемо в розділі про асинхронність. А як влаштовано сам пул, розберемо в уроці про fork/join.

## Коли це прискорює

Поділ, передача шматків, поєднання — усе це коштує часу. Паралельність окупається, лише якщо самої роботи значно більше. Є зручна прикидка: перемножте **N**, кількість елементів, на **Q**, вартість обробки одного. Архітектори бібліотеки називали орієнтиром добуток порядку десяти тисяч простих операцій; за меншого й братися не варто.

- Q мале (додати число): потрібні щонайменше десятки тисяч елементів, а краще сотні.
- Q велике (розпакувати картинку): досить і десятка.

Подивімося на обидва випадки:

```java run jvm
import java.util.function.LongSupplier;
import java.util.stream.LongStream;

public class Main {
    static long heavy(long n) {
        long x = n;
        for (int i = 0; i < 2_000; i++) x = x * 31 + i;
        return x;
    }

    static void time(String name, LongSupplier work) {
        for (int i = 0; i < 5; i++) work.getAsLong();   // розігрів
        long start = System.nanoTime();
        long result = work.getAsLong();
        long micros = (System.nanoTime() - start) / 1_000;
        System.out.println(name + micros + " мкс (" + result + ")");
    }

    public static void main(String[] args) {
        time("100 додавань, послідовно: ",
                () -> LongStream.range(0, 100).sum());
        time("100 додавань, паралельно: ",
                () -> LongStream.range(0, 100).parallel().sum());
        time("важкі 20000, послідовно:  ",
                () -> LongStream.range(0, 20_000)
                        .map(Main::heavy).sum());
        time("важкі 20000, паралельно:  ",
                () -> LongStream.range(0, 20_000).parallel()
                        .map(Main::heavy).sum());
    }
}
```
```output any
100 додавань, послідовно: 5 мкс (4950)
100 додавань, паралельно: 62 мкс (4950)
важкі 20000, послідовно:  27120 мкс (3058955542283053040)
важкі 20000, паралельно:  4480 мкс (3058955542283053040)
```

На ста додаваннях паралельність програла в багато разів: організація роботи коштувала більше за саму роботу. На важких обчисленнях виграла в кілька разів. Причому не у вісім: частина часу пішла на поділ і поєднання, та й ядра в телефоні неоднакові, частина з них зазвичай повільніша й ощадливіша.

> [!NOTE]
> Навіть ідеально написана програма має частину, яку не розділиш: прочитати дані, скласти відповідь. Якщо вона займає десяту частину часу, то хоч на тисячі ядер програма прискориться щонайбільше вдесятеро. Це *закон Амдала*, і він ще не раз зіпсує нам настрій.

:::quiz
Де `.parallel()` має найбільші шанси допомогти?
- [ ] Список зі 100 000 адрес, для кожної завантажуємо сторінку з мережі
- [ ] `LinkedList` з 5000 чисел, шукаємо максимум
- [ ] Масив із 200 чисел, рахуємо суму квадратів
- [x] Масив зі 100 000 чисел, для кожного перебором перевіряємо, чи воно просте
! Джерело ділиться ідеально, роботи багато, і вся вона обчислювальна. Мережеві запити чекатимуть і заблокують спільний пул. `LinkedList` погано ділиться, а максимум — дрібна робота. Двісті чисел — це замало для чого завгодно.
:::

## Порядок

Що станеться з порядком елементів? Залежить від того, що ви просите:

```java run jvm
import java.util.*;

public class Main {
    public static void main(String[] args) {
        List<Integer> data = List.of(1, 2, 3, 4, 5, 6, 7, 8);

        data.parallelStream().forEach(n -> System.out.print(n + " "));
        System.out.println(" <- forEach");

        data.parallelStream()
                .forEachOrdered(n -> System.out.print(n + " "));
        System.out.println(" <- forEachOrdered");

        System.out.println(data.parallelStream()
                .map(n -> n * 10).toList() + " <- toList");
    }
}
```
```output any
6 5 8 7 3 2 1 4  <- forEach
1 2 3 4 5 6 7 8  <- forEachOrdered
[10, 20, 30, 40, 50, 60, 70, 80] <- toList
```

`forEach` друкує, як вийде, і щоразу інакше. А `toList` порядок джерела **зберігає** завжди: працівники рахують шматки в довільний час, але поєднують їх за місцем. Так само поводяться `joining`, `Collectors.toList` і списки всередині `groupingBy`. Проміжні `map` і `filter` порядку теж не порушують, а `findFirst` знайде саме перший. (Звісно, порядок має бути в самого джерела: у `HashSet` зберігати нема чого.)

Збереження порядку не безплатне. `limit(1000)` у паралельному стрімі мусить з'ясувати, які саме елементи складають першу тисячу, і потоки чекають один на одного. Якщо порядок не важливий, скажіть про це: `unordered()` перед `limit` або `findAny` замість `findFirst`.

## Де ламається

В уроці про конвеєр ми просили не змінювати зовнішніх змінних з лямбди. Тепер побачимо ціну. Рахуємо парні числа «по-старому», через масив з одного елемента:

```java run jvm
import java.util.stream.IntStream;

public class Main {
    public static void main(String[] args) {
        for (int attempt = 1; attempt <= 3; attempt++) {
            int[] count = {0};
            IntStream.range(0, 200_000).parallel()
                    .filter(n -> n % 2 == 0)
                    .forEach(n -> count[0]++);
            System.out.println("спроба " + attempt + ": " + count[0]);
        }
        System.out.println("правильно: " + IntStream.range(0, 200_000)
                .parallel().filter(n -> n % 2 == 0).count());
    }
}
```
```output any
спроба 1: 37514
спроба 2: 41870
спроба 3: 29903
правильно: 100000
```

Де поділася більша частина? Оператор `count[0]++` насправді складається з трьох кроків: прочитати, додати один, записати. Якщо два потоки прочитали те саме 500, обидва запишуть 501, і одне збільшення зникне. Це **стан гонитви** (race condition), якому далі присвячено цілий розділ. Зауважте, що програма не впала. Вона просто бреше, і щоразу по-іншому.

З `ArrayList::add` буває ще веселіше: загублені елементи, `null` посеред списку або `ArrayIndexOutOfBoundsException` з надр бібліотеки.

Ліки ті самі, що й раніше: не міняйте нічого зовні, просіть результат у термінальної операції. `count()`, `toList()`, `collect(groupingBy(…))` дають кожному потокові власний контейнер, а потім чесно поєднують. Саме для цього в колектора є третя функція, `combiner`.

Друга пастка вам теж знайома: `reduce` з неасоціативною операцією або з ненейтральним початком. Згадайте, як «сума з 10» дала зайві десятки. У паралельному стрімі ці правила перестають бути теорією.

:::quiz
Який із паралельних конвеєрів дає правильний результат завжди?
- [ ] `words.parallelStream().forEach(w -> list.add(w))`, де `list` — `ArrayList`
- [x] `words.parallelStream().map(String::length).reduce(0, Integer::sum)`
- [ ] `nums.parallelStream().reduce(0, (a, b) -> a - b)`
- [ ] `nums.parallelStream().reduce(100, Integer::sum)`
! Додавання асоціативне, а нуль нейтральний, тож будь-який поділ дасть те саме. Перший псує спільний список, у третьому результат залежить від дужок, а в четвертому сотня додасться стільки разів, скільки буде шматків.
:::

## Чекліст перед тим, як дописати parallel

1. Чи справді це вузьке місце? Виміряйте, а не здогадуйтеся.
2. Чи добре ділиться джерело: масив, `ArrayList`, діапазон?
3. Чи великий добуток N × Q? Чи це обчислення, а не чекання?
4. Чи немає побічних ефектів, чи асоціативна операція?
5. Чи стало швидше **після** зміни? Виміряйте ще раз, на справжньому пристрої.

Якщо хоч на одному пункті ви завагалися, лишайте послідовний. На Android до цього списку додається батарея: вісім ядер на повну потужність гріють телефон, а на сервері, де одночасно обробляють сотні запитів, вільних ядер і так немає.

> [!DEEP]
> `parallel()` і `sequential()` не є кроками конвеєра. Вони ставлять прапорець на *весь* стрім, і діє останній із них. Ланцюжок `s.parallel().map(f).sequential().filter(g)` виконається цілком послідовно, зокрема й `map`. Зробити паралельною лише середину не вийде.

:::exercise Найдовший ланцюжок Коллатца
Гіпотеза Коллатца: парне число ділимо навпіл, непарне множимо на 3 й додаємо 1, доки не дійдемо до 1. Для якого числа від 1 до `limit` ланцюжок найдовший?

Метод `steps` уже написано. Допишіть `best(int limit)`: він має паралельно обчислити кроки для кожного числа й повернути рядок `число (кроків: N)`. Якщо найдовших кілька, візьміть **найменше** число. Результат має бути однаковий за будь-якого поділу даних, тож жодних зовнішніх змінних.

@hint Зробіть зі стріма чисел стрім записів: `mapToObj(n -> new Result(n, steps(n)))`.
@hint Максимум за кроками, а за рівності — менше число: `Comparator.comparingInt(Result::steps).thenComparing(Result::number, Comparator.reverseOrder())`.
@hint `IntStream.rangeClosed(1, limit).parallel().mapToObj(…).max(…).orElseThrow()`

```java starter jvm
import java.util.*;
import java.util.stream.*;

public class Main {
    record Result(int number, int steps) { }

    static int steps(long n) {
        int count = 0;
        while (n != 1) {
            n = n % 2 == 0 ? n / 2 : 3 * n + 1;
            count++;
        }
        return count;
    }

    static String best(int limit) {
        return "1 (кроків: 0)";   // TODO
    }

    public static void main(String[] args) {
        System.out.println(best(13));
        System.out.println(best(1_000));
        System.out.println(best(100_000));
    }
}
```
```java solution jvm
import java.util.*;
import java.util.stream.*;

public class Main {
    record Result(int number, int steps) { }

    static int steps(long n) {
        int count = 0;
        while (n != 1) {
            n = n % 2 == 0 ? n / 2 : 3 * n + 1;
            count++;
        }
        return count;
    }

    static String best(int limit) {
        Comparator<Result> order = Comparator
                .comparingInt(Result::steps)
                .thenComparing(Result::number,
                        Comparator.reverseOrder());
        Result top = IntStream.rangeClosed(1, limit)
                .parallel()
                .mapToObj(n -> new Result(n, steps(n)))
                .max(order)
                .orElseThrow();
        return top.number() + " (кроків: " + top.steps() + ")";
    }

    public static void main(String[] args) {
        System.out.println(best(13));
        System.out.println(best(1_000));
        System.out.println(best(100_000));
    }
}
```
```output
9 (кроків: 19)
871 (кроків: 178)
77031 (кроків: 350)
```
:::

## Підсумок

- Паралельний стрім ріже дані через `Spliterator`, обробляє шматки у спільному пулі `commonPool` і поєднує результати.
- Виграш є, коли джерело добре ділиться, роботи багато (N × Q) і вона обчислювальна. Інакше буде повільніше.
- `forEach` порядку не зберігає, а `toList` і `joining` зберігають.
- Побічні ефекти в лямбдах перетворюються на гонитву, а неасоціативний `reduce` — на випадкове число. Помилки при цьому не буде.
- Не блокуйте спільний пул очікуванням і завжди вимірюйте.

На цьому розділ про стріми закінчено, і ви можете обробити майже будь-які дані в пам'яті. Далі візьмемося за дані, у яких навіть простий плюс один ховає підступ: за дати й час.
