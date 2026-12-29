# ForkJoinPool і крадіжка роботи

Треба скласти мільйон чисел. Ділимо масив на чотири частини, здаємо пулу, чекаємо, складаємо. З рівними шматками й рівними ядрами все чудово. А тепер задача нерівна: порахувати розмір усіх файлів у теці. В одній підтеці три файли, в іншій мільйон. Поділити порівну заздалегідь не можна, бо розміри відкриваються лише дорогою.

Природне рішення рекурсивне: зустрів підтеку — віддай її окремим завданням. Але завдання мусить дочекатися підзавдань, а ми вже бачили, чим це закінчується у звичайному пулі. Усі потоки чекають на роботу, яку нікому робити: дедлок пулу.

`ForkJoinPool` створили саме для таких задач. Він розв'язує обидві біди двома ідеями: той, хто чекає, *працює*, а той, кому нічого робити, *краде*.

## Розділяй і володарюй

Схема завжди та сама. Задача мала — розв'яжи прямо. Велика — розділи навпіл, розв'яжи половини, склади відповідь.

```java run jvm
import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.RecursiveTask;

public class Main {
    static class Sum extends RecursiveTask<Long> {
        private static final int THRESHOLD = 10_000;
        private final int[] data;
        private final int from, to;

        Sum(int[] data, int from, int to) {
            this.data = data;
            this.from = from;
            this.to = to;
        }

        @Override
        protected Long compute() {
            if (to - from <= THRESHOLD) {           // мала: рахуємо
                long sum = 0;
                for (int i = from; i < to; i++) sum += data[i];
                return sum;
            }
            int middle = (from + to) >>> 1;
            Sum left = new Sum(data, from, middle);
            Sum right = new Sum(data, middle, to);
            left.fork();                            // ліву — в чергу
            long rightSum = right.compute();        // праву — самі
            return left.join() + rightSum;          // забираємо ліву
        }
    }

    public static void main(String[] args) {
        int[] data = new int[1_000_000];
        for (int i = 0; i < data.length; i++) data[i] = i % 100;
        try (ForkJoinPool pool = new ForkJoinPool(4)) {
            System.out.println(pool.invoke(new Sum(data, 0, data.length)));
        }
    }
}
```
```output
49500000
```

`RecursiveTask<V>` — завдання з результатом, `RecursiveAction` — без нього. Три методи варті уваги:

- `fork()` кладе завдання в чергу поточного потоку й одразу повертається;
- `compute()` — звичайний виклик, виконує тут і зараз;
- `join()` чекає на результат, але чекає *працюючи*.

## Чия черга, того й робота

У звичайному пулі черга одна, і всі потоки штовхаються біля неї. Тут у кожного потоку власна, двостороння: **дек** (deque). Свої завдання потік кладе й бере з *вершини*, як зі стеку. А коли в нього порожньо, він іде до сусіда й бере з *протилежного* кінця. Це і є **крадіжка роботи** (work stealing).

```text
     потік 1                  потік 2 (порожньо)
  вершина ┌──────────┐
  свої →  │ 1/16     │        «нічого робити…»
          │ 1/8      │              │
          │ 1/4      │              │
          │ 1/2      │ ←────────────┘ краде звідси:
  дно     └──────────┘                найстаріше, найбільше
```

Чому з різних кінців? Причин дві, і обидві гарні.

**Менше сутичок.** Власник працює зверху, злодій знизу. Зустрічаються вони лише тоді, коли в деку лишилося останнє завдання.

**Краде найбільше.** На дні лежить найстаріше завдання, а в рекурсії воно й найбільше: половина, тоді чверть, тоді осьма. Укравши половину, злодій надовго забезпечить себе роботою й розділить її вже у *власному* деку. Крадіжок потрібно небагато.

А власник, працюючи зверху, бере щойно відкладене, дані якого ще теплі в кеші. Тобто на одному ядрі все виглядає як звичайна рекурсія вглиб.

Звідси й фокус із `join()`. Потік, якому потрібен результат лівої половини, спершу дивиться, чи вона ще у його деку. Якщо так, бере й рахує сам. Якщо її вкрали, шукає іншу роботу, щоб допомогти. І лише коли геть нічого не лишилося, засинає. Тому рекурсивне очікування тут не призводить до дедлоку навіть з одним потоком:

```java run jvm
import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.RecursiveTask;

public class Main {
    static class Fib extends RecursiveTask<Integer> {
        private final int n;

        Fib(int n) {
            this.n = n;
        }

        @Override
        protected Integer compute() {
            if (n < 2) return n;
            Fib a = new Fib(n - 1);
            a.fork();
            return new Fib(n - 2).compute() + a.join();
        }
    }

    public static void main(String[] args) {
        try (ForkJoinPool lonely = new ForkJoinPool(1)) {
            System.out.println("один потік: " + lonely.invoke(new Fib(15)));
        }
    }
}
```
```output
один потік: 610
```

Порівняйте з уроком про `ThreadPoolExecutor`: там `newFixedThreadPool(1)` завис на першому ж вкладеному завданні.

:::quiz
Чому злодій забирає завдання з дна дека, а не з вершини?
- [ ] На дні лежать завдання, які виконуються найшвидше
- [x] Там найстаріші, отже, зазвичай найбільші шматки, і там він рідше стикається з власником
- [ ] Вершину захищено замком, який має лише власник
- [ ] Так забезпечується порядок виконання завдань
! Рекурсія спершу відкладає половину, потім чверть, потім осьму, тож унизу лежить найбільше. Одна крадіжка дає злодієві роботу надовго. Порядку пул не обіцяє взагалі, а малі швидкі завдання якраз лежать зверху.
:::

## Порядок рядків має значення

Подивіться ще раз на три рядки з `Sum`: `left.fork()`, `right.compute()`, `left.join()`. Переставте їх, і програма лишиться правильною, але паралельність зникне:

```java
// погано: нічого не паралельне
left.fork();
long a = left.join();        // відклали й одразу чекаємо
long b = right.compute();    // аж тепер друга половина
```

Це та сама помилка, що й `submit(…).get()` в одному рядку. Інший варіант, `left.fork(); right.fork(); left.join(); right.join();`, працює, але поточний потік лише роздає роботу, замість того щоб одразу взятися до половини самому. Та й забирати краще з кінця, спершу `right.join()`: на вершині дека лежить те, що відклали останнім. Щоб не помилитися, є готовий метод, який усе робить як слід:

```java run jvm
import java.util.Arrays;
import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.RecursiveAction;

public class Main {
    static class MergeSort extends RecursiveAction {
        private final int[] a;
        private final int from, to;

        MergeSort(int[] a, int from, int to) {
            this.a = a;
            this.from = from;
            this.to = to;
        }

        @Override
        protected void compute() {
            if (to - from <= 1_000) {
                Arrays.sort(a, from, to);
                return;
            }
            int middle = (from + to) >>> 1;
            invokeAll(new MergeSort(a, from, middle),   // fork + compute + join
                    new MergeSort(a, middle, to));
            merge(middle);
        }

        private void merge(int middle) {
            int[] left = Arrays.copyOfRange(a, from, middle);
            int i = 0, j = middle, k = from;
            while (i < left.length) {
                a[k++] = j < to && a[j] < left[i] ? a[j++] : left[i++];
            }
        }
    }

    public static void main(String[] args) {
        int[] data = new java.util.Random(7).ints(200_000).toArray();
        int[] expected = data.clone();
        Arrays.sort(expected);

        ForkJoinPool.commonPool().invoke(new MergeSort(data, 0, data.length));
        System.out.println("відсортовано: " + Arrays.equals(data, expected));
    }
}
```
```output
відсортовано: true
```

Дві половини сортуються паралельно без жодного замка, бо працюють із різними ділянками масиву. Зливання починається, коли `invokeAll` дочекався обох. Готовий метод `Arrays.parallelSort` збудований на тій самій думці.

## Поріг: коли досить ділити

Чому не ділити до одного елемента? Бо кожне завдання — це об'єкт, запис у дек, `join`. Додати два числа коштує наносекунду, а обслужити завдання — десятки. Порахуймо, скільки завдань створює кожен поріг для мільйона елементів:

```java run
import java.util.Locale;

public class Main {
    static int tasks(int size, int threshold) {
        if (size <= threshold) return 1;
        int half = size / 2;
        return 1 + tasks(half, threshold) + tasks(size - half, threshold);
    }

    public static void main(String[] args) {
        for (int threshold : new int[] {1, 100, 10_000, 1_000_000}) {
            System.out.println(String.format(Locale.ROOT,
                    "поріг %7d → завдань %7d",
                    threshold, tasks(1_000_000, threshold)));
        }
    }
}
```
```output
поріг       1 → завдань 1999999
поріг     100 → завдань   32767
поріг   10000 → завдань     255
поріг 1000000 → завдань       1
```

Перший рядок — це два мільйони об'єктів заради мільйона додавань. Останній — жодної паралельності. Істина посередині: шматків має бути в кілька разів більше, ніж ядер (щоб було що красти, коли хтось відстав), а кожен має тривати відчутно довше за накладні витрати. Документація `ForkJoinTask` радить орієнтир від 100 до 10 000 простих кроків на завдання. Далі вирішують вимірювання.

> [!TIP]
> Якщо послідовна версія працює частки мілісекунди, паралельна її не наздожене. Розпаралелювати варто те, що довге, незалежне й легко ділиться.

## Спільний пул на весь застосунок

`ForkJoinPool.commonPool()` — один пул на всю програму. Ним користуються паралельні стріми, `Arrays.parallelSort` і, як побачимо далі, `CompletableFuture`. Типово потоків у ньому на один менше, ніж ядер: останнім працівником стає той, хто викликав `invoke` і чекає на результат.

Спільний — отже, один на всіх, і поводитися в ньому треба чемно.

> [!WARNING]
> Не блокуйтеся у спільному пулі: ні мережею, ні `sleep`, ні довгим очікуванням замка. Крадіжка роботи виручає лише тоді, коли потік чекає через `join()`. Потік, що спить у читанні сокета, красти не може. Кілька таких завдань — і паралельні стріми в зовсім іншій частині програми стоять. Для блокувальної роботи заведіть окремий пул або віртуальні потоки.

Закрити спільний пул не можна: `shutdown()` і `close()` на ньому нічого не роблять. Його потоки — daemon, тому завершенню програми вони не заважають. А це означає, що й незакінчене завдання обірветься разом із `main`, якщо ніхто на нього не чекає.

Винятки тут простіші, ніж у звичайного `Future`: `join()` і `invoke()` кидають неперевірюваний виняток завдання *напряму*, без обгортки `ExecutionException`.

```java run jvm
import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.RecursiveTask;

public class Main {
    static class Risky extends RecursiveTask<Integer> {
        private final int depth;

        Risky(int depth) {
            this.depth = depth;
        }

        @Override
        protected Integer compute() {
            if (depth == 0) throw new IllegalStateException("дно");
            Risky deeper = new Risky(depth - 1);
            deeper.fork();
            return deeper.join() + 1;
        }
    }

    public static void main(String[] args) {
        try {
            ForkJoinPool.commonPool().invoke(new Risky(5));
        } catch (IllegalStateException e) {
            Throwable root = e;
            while (root.getCause() != null) root = root.getCause();
            System.out.println("спіймали " + e.getClass().getSimpleName());
            System.out.println("першопричина: " + root.getMessage());
        }
    }
}
```
```output
спіймали IllegalStateException
першопричина: дно
```

Навіщо цикл за `getCause()`? Якщо завдання впало в *іншому* потоці, пул пробує створити новий виняток того самого типу, а справжній кладе в нього як причину (якщо в класу немає придатного конструктора, прилетить сам оригінал). Так у трасуванні видно обидва боки: і де впало, і хто на це чекав. Скільки буде таких шарів, залежить від того, хто кого обікрав, тому шукайте першопричину в глибині, а не в першому повідомленні.

> [!DEEP]
> Той самий `ForkJoinPool` приховано під віртуальними потоками: їхній планувальник — окремий пул, що розкладає готові віртуальні потоки по носіях. Щоправда, там він працює в режимі черги (`asyncMode`): кожен потік бере зі свого дека найстаріше, а не найновіше. Для рекурсії вигідна глибина, а для потоку незалежних запитів — справедливість.

:::quiz
Паралельний стрім завантажує 50 сторінок із мережі. Що в цьому поганого?
- [ ] Стріми не вміють працювати з мережею
- [ ] Результати прийдуть у випадковому порядку навіть після `toList()`
- [x] Потоки спільного пулу заснуть у читанні, і паралельна робота в решті програми стане
- [ ] Нічого: пул сам створить додаткові потоки
! Спільний пул розрахований на обчислення й має потоків приблизно як ядер. Про ваше блокування він не знає й нових потоків на звичайному читанні не додає. Порядок `toList()` зберігає. Для мережі беріть віртуальні потоки або окремий пул.
:::

## Коли брати ForkJoinPool

Беріть, якщо задача обчислювальна, ділиться рекурсивно й шматки можуть бути нерівними: обхід дерев, сортування, обробка зображень, перебір варіантів. Для незалежних завдань, які просто надходять одне за одним, вистачить звичайного пулу. А для більшості обчислень над колекціями рекурсію писати не доведеться: `parallelStream()` робить те саме за вас.

:::exercise Вага теки
Є дерево тек: у кожної власний розмір файлів `own` і список підтек. Гілки дуже нерівні. Допишіть `compute()` завдання `Weigh`, яке повертає розмір теки разом з усіма вкладеними: для кожної підтеки створіть і запустіть окреме завдання через `fork()`, а потім складіть результати `join()`.

@hint Спершу один цикл `fork()` за всіма підтеками, завдання зберігаємо в список.
@hint Потім другий цикл із `join()`, краще з кінця списку. Якщо злити обидва цикли в один, паралельності не буде.

```java starter jvm
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.RecursiveTask;

public class Main {
    record Folder(String name, long own, List<Folder> children) {}

    static class Weigh extends RecursiveTask<Long> {
        private final Folder folder;

        Weigh(Folder folder) {
            this.folder = folder;
        }

        @Override
        protected Long compute() {
            return folder.own();    // TODO: додати всі підтеки
        }
    }

    static Folder chain(int depth) {        // довга вузька гілка
        return depth == 0 ? new Folder("лист", 1, List.of())
                : new Folder("рівень", 1, List.of(chain(depth - 1)));
    }

    public static void main(String[] args) {
        Folder photos = new Folder("фото", 500, List.of(chain(99)));
        Folder code = new Folder("код", 20, List.of(
                new Folder("src", 70, List.of()),
                new Folder("test", 10, List.of())));
        Folder root = new Folder("/", 5, List.of(photos, code));

        System.out.println("код:  " + ForkJoinPool.commonPool()
                .invoke(new Weigh(code)));
        System.out.println("усе:  " + ForkJoinPool.commonPool()
                .invoke(new Weigh(root)));
    }
}
```
```java solution jvm
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.RecursiveTask;

public class Main {
    record Folder(String name, long own, List<Folder> children) {}

    static class Weigh extends RecursiveTask<Long> {
        private final Folder folder;

        Weigh(Folder folder) {
            this.folder = folder;
        }

        @Override
        protected Long compute() {
            List<Weigh> tasks = new ArrayList<>();
            for (Folder child : folder.children()) {
                Weigh task = new Weigh(child);
                task.fork();
                tasks.add(task);
            }
            long total = folder.own();
            for (int i = tasks.size() - 1; i >= 0; i--) {
                total += tasks.get(i).join();   // останнє — на вершині
            }
            return total;
        }
    }

    static Folder chain(int depth) {        // довга вузька гілка
        return depth == 0 ? new Folder("лист", 1, List.of())
                : new Folder("рівень", 1, List.of(chain(depth - 1)));
    }

    public static void main(String[] args) {
        Folder photos = new Folder("фото", 500, List.of(chain(99)));
        Folder code = new Folder("код", 20, List.of(
                new Folder("src", 70, List.of()),
                new Folder("test", 10, List.of())));
        Folder root = new Folder("/", 5, List.of(photos, code));

        System.out.println("код:  " + ForkJoinPool.commonPool()
                .invoke(new Weigh(code)));
        System.out.println("усе:  " + ForkJoinPool.commonPool()
                .invoke(new Weigh(root)));
    }
}
```
```output
код:  100
усе:  705
```
:::

## Підсумок

- Рекурсивне завдання ділиться, доки не стане меншим за поріг, а потім збирає відповідь.
- Кожен потік має власний дек: своє бере з вершини, краде з чужого дна, де лежать найбільші шматки.
- `join()` допомагає, а не спить, тому завдання може чекати на підзавдання без дедлоку.
- Порядок: `fork` однієї половини, `compute` другої, `join` першої. Або просто `invokeAll`.
- Спільний пул — для обчислень. Блокувальній роботі там не місце.

`join()` усе ще *чекає*, хай і з користю. А чи можна взагалі не чекати, а сказати: «коли буде готово, зроби ось це»? Саме для цього є `CompletableFuture`.
