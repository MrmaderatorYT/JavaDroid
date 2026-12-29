# LongAdder, VarHandle і режими пам'яті

Проведімо дослід. Чотири потоки разом збільшують лічильник, загалом на кілька мільйонів. Спершу `AtomicLong` з минулого уроку, потім незнайомий поки що `LongAdder`.

```java run jvm
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.LongAdder;

public class Main {
    static long measure(Runnable increment) throws InterruptedException {
        Thread[] threads = new Thread[4];
        long start = System.nanoTime();
        for (int t = 0; t < threads.length; t++) {
            threads[t] = new Thread(() -> {
                for (int i = 0; i < 1_000_000; i++) increment.run();
            });
            threads[t].start();
        }
        for (Thread thread : threads) thread.join();
        return (System.nanoTime() - start) / 1_000_000;
    }

    public static void main(String[] args) throws InterruptedException {
        AtomicLong atomic = new AtomicLong();
        LongAdder adder = new LongAdder();
        System.out.println("AtomicLong: "
                + measure(() -> atomic.incrementAndGet()) + " мс");
        System.out.println("LongAdder:  "
                + measure(() -> adder.increment()) + " мс");
        System.out.println(atomic.get() + " " + adder.sum());
    }
}
```
```output any
AtomicLong: 71 мс
LongAdder:  14 мс
4000000 4000000
```

Відповідь однакова, а час різний, і що більше ядер, то більша різниця. Це не вимірювання, а лише ілюстрація: на вашому пристрої числа будуть свої. Але причина всюди одна, і вона не в Java, а в тому, як ядра ділять між собою пам'ять.

## Гаряча комірка

Процесор не працює з оперативною пам'яттю напряму. Кожне ядро має власний кеш і тримає там копії **рядків кешу** (cache lines), шматків зазвичай по 64 байти. На деяких процесорах ARM рядок удвічі довший. Щоб *змінити* рядок, ядро мусить стати його єдиним власником і скасувати копії в усіх інших.

Тепер уявіть чотири ядра, що виконують атомарне додавання над одним числом. Рядок із числом літає між ними, мов єдина ручка на чотирьох підписантів:

```text
ядро 1 ▓▓──────────▓▓──────────▓▓
ядро 2 ───▓▓──────────▓▓──────────
ядро 3 ──────▓▓──────────▓▓───────
ядро 4 ─────────▓▓──────────▓▓────
        ▓▓ володіє рядком    ── чекає на нього
```

Замка немає, а черга є, просто апаратна. Це називають **суперництвом** (contention). Хоч скільки ядер додай, лічильник не пришвидшиться: він однаково змінюється по одному разу.

## Розділити, щоб не сваритися

Що роблять у супермаркеті, коли до однієї каси вишикувалася черга? Відкривають ще одну. А ввечері складають виторг з усіх кас.

`LongAdder` робить саме це. Доки суперництва немає, він додає до одного поля `base`. Щойно CAS не вдався, він заводить масив **комірок** (cells), і кожен потік додає до «своєї». Метод `sum()` складає `base` і всі комірки.

```text
AtomicLong          LongAdder
┌───────┐           base    ┌────┐
│ 4000  │ ← усі             │ 12 │
└───────┘           cells   ├────┤
                    потік A │ 990│
                    потік B │1004│
                    потік C │ 996│
                    потік D │ 998│
                            └────┘   sum() = 4000
```

Масив росте в міру потреби, але не безмежно: коли його довжина сягнула кількості ядер, збільшувати її немає сенсу. Одночасно працювати однаково більше потоків не зможе.

За швидкість запису платимо читанням. `sum()` обходить усі комірки й **не є знімком**: якщо інші потоки саме додають, результат може не дорівнювати жодному миттєвому значенню лічильника. Для статистики це дрібниця. Для «продати, якщо лишилося місце» — катастрофа, та й методу `compareAndSet` тут немає.

| Потрібно | Клас |
|---|---|
| Рахувати події, зрідка читати суму | `LongAdder` |
| Знати точне нове значення (видавати номери) | `AtomicLong` |
| Перевірити умову й змінити | `AtomicLong` |

:::quiz
Сервіс видає кожному замовленню унікальний зростаючий номер. Чому `LongAdder` не підходить?
- [ ] Він повільніший за `AtomicLong` під навантаженням
- [ ] Він може загубити частину збільшень
- [x] `increment()` нічого не повертає, а окремий `sum()` двом потокам може дати одне й те саме
- [ ] Він не гарантує видимості між потоками
! Жодне збільшення не губиться, і швидкість чудова. Але «збільшити й дізнатися, що вийшло» має бути однією дією, а в `LongAdder` це дві. `AtomicLong.incrementAndGet()` робить її неподільно.
:::

### LongAccumulator: не лише додавання

`LongAdder` — окремий випадок ширшої ідеї. `LongAccumulator` приймає будь-яку операцію й нейтральний елемент:

```java run jvm
import java.util.concurrent.atomic.LongAccumulator;

public class Main {
    public static void main(String[] args) throws InterruptedException {
        LongAccumulator max = new LongAccumulator(Long::max, Long.MIN_VALUE);
        LongAccumulator min = new LongAccumulator(Long::min, Long.MAX_VALUE);

        Thread[] threads = new Thread[4];
        for (int t = 0; t < threads.length; t++) {
            int shift = t;
            threads[t] = new Thread(() -> {
                for (int i = 0; i < 1000; i++) {
                    long value = (i * 37L + shift * 1000) % 4000;
                    max.accumulate(value);
                    min.accumulate(value);
                }
            });
            threads[t].start();
        }
        for (Thread thread : threads) thread.join();
        System.out.println("найменше " + min.get() + ", найбільше " + max.get());
    }
}
```
```output
найменше 0, найбільше 3999
```

Операція має не залежати від порядку, бо хто в яку комірку потрапить, невідомо. Додавання, максимум, мінімум, побітове «або» підходять. Віднімання — ні.

## Сусіди, які заважають: false sharing

Рядок кешу має підступний наслідок. Два *різні* лічильники, які лежать поряд, потрапляють в один рядок. Потік A чіпає лише перший, потік B лише другий, логічно вони незалежні. А ядра однаково виривають рядок одне в одного, бо володіти можна лише цілим рядком. Це **хибне спільне використання** (false sharing).

```java run jvm
import java.util.concurrent.atomic.AtomicLongArray;

public class Main {
    static long race(int first, int second) throws InterruptedException {
        AtomicLongArray cells = new AtomicLongArray(64);
        Thread a = new Thread(() -> spin(cells, first));
        Thread b = new Thread(() -> spin(cells, second));
        long start = System.nanoTime();
        a.start();
        b.start();
        a.join();
        b.join();
        return (System.nanoTime() - start) / 1_000_000;
    }

    static void spin(AtomicLongArray cells, int index) {
        for (int i = 0; i < 3_000_000; i++) cells.incrementAndGet(index);
    }

    public static void main(String[] args) throws InterruptedException {
        race(16, 48);                        // прогрів
        System.out.println("поряд:   " + race(16, 17) + " мс");
        System.out.println("далеко:  " + race(16, 48) + " мс");
    }
}
```
```output any
поряд:   62 мс
далеко:  13 мс
```

Ті самі операції, той самий масив, інша лише відстань між комірками. Ліки — розсунути гарячі дані так, щоб кожне мало власний рядок. Саме тому комірки `LongAdder` усередині JDK позначено анотацією `@Contended`: JVM оточує їх порожнім місцем. У звичайному коді ця анотація недоступна, та й думати про false sharing варто, лише коли його показав профайлер.

## VarHandle: атомарність без зайвого об'єкта

`AtomicInteger` — це окремий об'єкт із заголовком та ще й посилання на нього. Якщо в програмі мільйон вузлів, і в кожному прапорець «зайнято», мільйон обгорток марнує помітно пам'яті. Чи можна робити CAS просто над власним полем?

Автори JDK роками користувалися для цього внутрішнім класом `sun.misc.Unsafe`. Назва не жартує: помилка в зсуві псувала пам'ять або валила JVM. Java 9 принесла безпечну заміну — `VarHandle`, «ручку» до змінної: поля, елемента масиву чи ділянки буфера. Методи `Unsafe` для доступу до пам'яті тепер застарілі й поступово прибираються.

```java run jvm
import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;

public class Main {
    static class Job {
        private static final VarHandle TAKEN;
        static {
            try {
                TAKEN = MethodHandles.lookup()
                        .findVarHandle(Job.class, "taken", boolean.class);
            } catch (ReflectiveOperationException e) {
                throw new ExceptionInInitializerError(e);
            }
        }

        private volatile boolean taken;

        boolean claim() {
            return TAKEN.compareAndSet(this, false, true);
        }
    }

    public static void main(String[] args) throws InterruptedException {
        Job job = new Job();
        int[] winners = new int[1];
        Thread[] threads = new Thread[8];
        for (int t = 0; t < threads.length; t++) {
            threads[t] = new Thread(() -> {
                if (job.claim()) winners[0]++;
            });
            threads[t].start();
        }
        for (Thread thread : threads) thread.join();
        System.out.println("переможців: " + winners[0]);
    }
}
```
```output
переможців: 1
```

Ручка одна на весь клас, тому вона `static final`: так JIT підставить замість виклику одну інструкцію процесора. Назву поля перевіряють один раз, під час створення, а права доступу бере на себе `lookup()`. Чужого `private`-поля звичайним `lookup()` не дістати.

> [!WARNING]
> Аргументи `VarHandle` компілятор не перевіряє. Методи оголошено як `Object...`, тож `TAKEN.compareAndSet(this, 0, 1)` скомпілюється, а впаде вже під час виконання з `WrongMethodTypeException`. Тому тримайте ручку приватною, а назовні показуйте звичайні типізовані методи, як `claim()`.

На Android клас `VarHandle` доступний із версії 13 (API 33), тож для старіших пристроїв беріть звичайні атомарні класи.

:::quiz
Чому змінювати `winners[0]++` у цьому прикладі безпечно, хоча масив не `volatile` і замка немає?
- [ ] Масиви в Java атомарні
- [x] Рядок виконає щонайбільше один потік, а `main` читає після `join()`
- [ ] `claim()` захоплює замок об'єкта `job`
- [ ] Операція `++` над елементом масиву неподільна
! CAS обирає єдиного переможця, тож одночасних записів у `winners[0]` не буває. А завершення потоку happens-before повернення з `join()`, тому `main` бачить його запис. Замка немає, і `++` залишається трьома окремими діями.
:::

## Сила гарантій: чотири режими

Поки що ми знали два види доступу: звичайний і `volatile`. Перший дешевий і нічого не обіцяє, другий обіцяє все. `VarHandle` відкриває шкалу між ними. Ту саму змінну можна прочитати чотирма способами:

| Режим | Методи | Що обіцяє |
|---|---|---|
| plain | `get`, `set` | нічого для інших потоків |
| opaque | `getOpaque`, `setOpaque` | запис колись побачать; порядок для *цієї* змінної |
| acquire / release | `getAcquire`, `setRelease` | усе, записане до release, видно після acquire |
| volatile | `getVolatile`, `setVolatile` | те саме + єдиний спільний порядок таких операцій |

Кожен рядок включає гарантії попереднього. Найуживаніша пара — **acquire/release**, «передати посилку». Автор складає дані, а тоді наклеює ярлик «готово» (release). Одержувач бачить ярлик (acquire) і може бути певен, що вміст уже на місці.

```java run jvm
import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;

public class Main {
    static int data;            // звичайне поле, без volatile
    static boolean ready;
    static final VarHandle READY;
    static {
        try {
            READY = MethodHandles.lookup()
                    .findStaticVarHandle(Main.class, "ready", boolean.class);
        } catch (ReflectiveOperationException e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    public static void main(String[] args) throws InterruptedException {
        Thread reader = new Thread(() -> {
            while (!(boolean) READY.getAcquire()) Thread.onSpinWait();
            System.out.println("отримано: " + data);
        });
        reader.start();

        data = 42;                  // 1. вміст
        READY.setRelease(true);     // 2. ярлик
        reader.join();
    }
}
```
```output
отримано: 42
```

`setRelease` забороняє попереднім записам «просочитися» нижче за нього. `getAcquire` забороняє наступним читанням піднятися вище. Цього досить, щоб `data` було видно.

```text
 письменник                    читач
 data = 42      ┐ не нижче     while (!getAcquire(ready))
 setRelease ────┘──────────→   ┌ не вище
                               └ print(data)
```

### Чого бракує acquire/release

Чим тоді `volatile` сильніший? Класичний приклад, у якому кожен потік спершу піднімає *свій* прапорець, а потім дивиться на *чужий*:

```text
        x = 0, y = 0
 потік 1            потік 2
 x = 1              y = 1
 r1 = y             r2 = x
```

Здоровий глузд каже: хтось же був другим, тож хоча б один потік побачить одиницю. Із `volatile` так і є. А з release/acquire дозволено обидва нулі: запис може якийсь час лежати в буфері ядра, доки воно вже читає іншу змінну. Release стримує лише те, що було *до* запису, а не читання після нього. Тому алгоритмам, які спираються на «я підняв прапорець і подивився на сусіда», потрібен саме `volatile`.

> [!DEEP]
> На x86 звичайні записи й читання й так упорядковані майже як release/acquire, тож виграш там дає хіба свобода компілятора. ARM упорядковує слабше, і різниця реальна: `setRelease` стає інструкцією `stlr`, `getAcquire` — `ldar` або `ldapr`, а plain-доступ — звичайними `str` і `ldr`. Помилка з режимами може роками не виявлятися на сервері з x86 і зринути на телефоні.

> [!TIP]
> У прикладному коді вам потрібні два крайні рядки таблиці: звичайний доступ і `volatile`. Середні режими зробили для авторів бібліотек, які виміряли, що саме бар'єр пам'яті гальмує. Знати про них корисно, щоб читати вихідний код JDK: там вони на кожному кроці.

:::exercise Статистика без замків
Зберіть статистику відповідей сервера з кількох потоків. Клас `Stats` має накопичувати кількість вимірів, суму, найменше й найбільше значення. Використайте два `LongAdder` і два `LongAccumulator`.

`toString()` має повертати рядок `n=…, сума=…, min=…, max=…` (дані підставте замість крапок).

@hint Нейтральний елемент для мінімуму — `Long.MAX_VALUE`, для максимуму — `Long.MIN_VALUE`.
@hint У `record` чотири короткі рядки: `count.increment()`, `sum.add(ms)` і два `accumulate(ms)`.

```java starter jvm
import java.util.concurrent.atomic.LongAccumulator;
import java.util.concurrent.atomic.LongAdder;

public class Main {
    static class Stats {
        private final LongAdder count = new LongAdder();
        // TODO: ще три поля

        void record(long ms) {
            count.increment();
            // TODO
        }

        @Override
        public String toString() {
            return "n=" + count.sum();   // TODO
        }
    }

    public static void main(String[] args) throws InterruptedException {
        Stats stats = new Stats();
        Thread[] threads = new Thread[4];
        for (int t = 0; t < threads.length; t++) {
            int id = t;
            threads[t] = new Thread(() -> {
                for (int i = 1; i <= 500; i++) stats.record(id * 500 + i);
            });
            threads[t].start();
        }
        for (Thread thread : threads) thread.join();
        System.out.println(stats);
    }
}
```
```java solution jvm
import java.util.concurrent.atomic.LongAccumulator;
import java.util.concurrent.atomic.LongAdder;

public class Main {
    static class Stats {
        private final LongAdder count = new LongAdder();
        private final LongAdder sum = new LongAdder();
        private final LongAccumulator min =
                new LongAccumulator(Long::min, Long.MAX_VALUE);
        private final LongAccumulator max =
                new LongAccumulator(Long::max, Long.MIN_VALUE);

        void record(long ms) {
            count.increment();
            sum.add(ms);
            min.accumulate(ms);
            max.accumulate(ms);
        }

        @Override
        public String toString() {
            return "n=" + count.sum() + ", сума=" + sum.sum()
                    + ", min=" + min.get() + ", max=" + max.get();
        }
    }

    public static void main(String[] args) throws InterruptedException {
        Stats stats = new Stats();
        Thread[] threads = new Thread[4];
        for (int t = 0; t < threads.length; t++) {
            int id = t;
            threads[t] = new Thread(() -> {
                for (int i = 1; i <= 500; i++) stats.record(id * 500 + i);
            });
            threads[t].start();
        }
        for (Thread thread : threads) thread.join();
        System.out.println(stats);
    }
}
```
```output
n=2000, сума=2001000, min=1, max=2000
```
:::

## Підсумок

- Одна атомарна комірка під навантаженням стає вузьким місцем: рядок кешу може змінювати лише одне ядро водночас.
- `LongAdder` розносить додавання по комірках. Запис швидкий, `sum()` приблизний, поки триває робота.
- Незалежні змінні в одному рядку кешу теж заважають одна одній: це false sharing.
- `VarHandle` дає CAS і точні режими доступу до звичайного поля, без об'єкта-обгортки й без `Unsafe`.
- Режими від слабкого до сильного: plain, opaque, acquire/release, volatile. Не певні — беріть `volatile`.

Досі потоки змагалися за дані. Далі навчимо їх домовлятися: збиратися гуртом, чекати одне на одного й пропускати не більше кількох одночасно.
