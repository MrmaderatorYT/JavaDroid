# BlockingQueue і виробник-споживач

Кухня ресторану й зал працюють із різною швидкістю. Якби кухар ніс кожну страву сам і чекав, доки гість доїсть, ресторан збанкрутував би за тиждень. Тому між ними стоїть стійка видачі. Кухар ставить, офіціант забирає, і ніхто нікого не знає в обличчя. Стійка порожня — чекає офіціант. Стійка повна — чекає кухар.

Цей взірець зветься **виробник-споживач** (producer-consumer), а стійку в Java грає `BlockingQueue`. Ми вже двічі писали її власноруч: на `wait`/`notifyAll` і на двох `Condition`. Настав час узяти готову й навчитися будувати з неї програми.

## Стійка в кілька рядків

```java run jvm
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;

public class Main {
    public static void main(String[] args) throws InterruptedException {
        BlockingQueue<String> counter = new ArrayBlockingQueue<>(2);

        Thread cook = new Thread(() -> {
            try {
                for (String dish : new String[] {"борщ", "деруни", "узвар"}) {
                    counter.put(dish);          // повно — зачекаємо
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        cook.start();

        for (int i = 0; i < 3; i++) {
            System.out.println("подано: " + counter.take());
        }
        cook.join();
    }
}
```
```output
подано: борщ
подано: деруни
подано: узвар
```

Жодного замка, жодного `while` навколо `await`, жодного `finally`. Уся синхронізація всередині черги. Передача через чергу дає ще й happens-before: усе, що кухар зробив зі стравою до `put`, офіціант побачить після `take`. Тому об'єкт, який передали й більше не чіпають, узагалі не потребує власного захисту.

## Чотири способи почути «ні»

Що має зробити черга, коли місця немає? Розумних відповідей чотири, і для кожної є своя назва методу:

| Дія | Виняток | Значення | Чекати | Чекати обмежено |
|---|---|---|---|---|
| Покласти | `add(e)` | `offer(e)` → `false` | `put(e)` | `offer(e, час, од.)` |
| Забрати | `remove()` | `poll()` → `null` | `take()` | `poll(час, од.)` |
| Глянути | `element()` | `peek()` → `null` | — | — |

```java run
BlockingQueue<Integer> queue = new ArrayBlockingQueue<>(1);

System.out.println("offer: " + queue.offer(1));
System.out.println("offer: " + queue.offer(2));
try {
    queue.add(2);
} catch (IllegalStateException e) {
    System.out.println("add:   " + e.getMessage());
}
System.out.println("чекаю: " + queue.offer(2, 30, TimeUnit.MILLISECONDS));
System.out.println("poll:  " + queue.poll());
System.out.println("poll:  " + queue.poll());
System.out.println("чекаю: " + queue.poll(30, TimeUnit.MILLISECONDS));
```
```output
offer: true
offer: false
add:   Queue full
чекаю: false
poll:  1
poll:  null
чекаю: null
```

Звідси зрозуміло, чому `null` у таку чергу покласти не можна: `poll()` повертає його як знак «порожньо».

Методи з таймаутом недооцінені. Споживач, який чекає `poll(1, SECONDS)` замість `take()`, раз на секунду прокидається й може перевірити, чи не час закінчувати, або повідомити в журнал, що давно немає роботи.

## Черга має бути обмеженою

Уявіть, що стійка нескінченна, а кухар удвічі швидший за офіціанта. Першу годину все чудово. Потім на стійці сотня страв, тоді тисяча, страви холонуть, а стійка займає весь зал. У програмі це закінчується `OutOfMemoryError`, причому впаде зовсім не той рядок, який винен.

Обмежена черга передає повільність *назад*: стійка повна, кухар чекає, отже, не бере нових замовлень. Це називають **зворотним тиском** (backpressure). Система сама сповільнюється до швидкості найповільнішої ланки, а пам'ять лишається під контролем.

```java run jvm
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;

public class Main {
    public static void main(String[] args) throws InterruptedException {
        BlockingQueue<Integer> queue = new ArrayBlockingQueue<>(3);
        Thread fast = new Thread(() -> {
            try {
                for (int i = 1; i <= 12; i++) queue.put(i);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        fast.start();

        int peak = 0;
        int sum = 0;
        for (int i = 0; i < 12; i++) {
            Thread.sleep(10);                   // повільний споживач
            peak = Math.max(peak, queue.size());
            sum += queue.take();
        }
        fast.join();
        System.out.println("сума " + sum);
        System.out.println("черга не переросла 3: " + (peak <= 3));
    }
}
```
```output
сума 78
черга не переросла 3: true
```

> [!WARNING]
> `new LinkedBlockingQueue<>()` без аргументу створює чергу на 2 147 483 647 елементів, тобто фактично безмежну. `put` у ній ніколи не чекає, і ніякого зворотного тиску немає. Завжди вказуйте місткість, а яку саме, вирішуйте свідомо: скільки роботи ви готові тримати в пам'яті.

:::quiz
Сервіс приймає завдання швидше, ніж обробляє, *постійно*. Чергу збільшили зі 100 до 100 000 елементів. Чим це допоможе?
- [ ] Обробка прискориться, бо споживач не простоює
- [x] Нічим: черга однаково заповниться, лише пізніше, а кожне завдання чекатиме довше
- [ ] Зникне потреба у зворотному тиску
- [ ] Завдання перестануть губитися назавжди
! Буфер згладжує *тимчасові* сплески. Якщо в середньому надходить більше, ніж виходить, будь-яка скінченна черга заповниться. Треба прискорювати обробку, додавати споживачів або відмовляти частині клієнтів.
:::

## Як закінчити: отруйна пігулка

Споживач крутиться в циклі `take()`. Виробник закінчив. Як споживач про це дізнається? Прапорець не допоможе: потік спить у `take()` і на прапорець не дивиться. `isEmpty()` теж: порожньо зараз — не означає порожньо назавжди.

Найпростіше рішення — покласти в ту саму чергу домовлений об'єкт, що означає «кінець». Його звуть **отруйною пігулкою** (poison pill): хто проковтнув, той завершується. Черга впорядкована, тому пігулка дійде після всієї корисної роботи.

```java run jvm
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.atomic.AtomicInteger;

public class Main {
    static final Integer PILL = Integer.MIN_VALUE;

    public static void main(String[] args) throws InterruptedException {
        BlockingQueue<Integer> queue = new ArrayBlockingQueue<>(5);
        AtomicInteger sum = new AtomicInteger();
        int consumers = 3;

        Thread[] threads = new Thread[consumers];
        for (int t = 0; t < consumers; t++) {
            threads[t] = new Thread(() -> {
                try {
                    while (true) {
                        Integer item = queue.take();
                        if (item.equals(PILL)) break;
                        sum.addAndGet(item);
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            });
            threads[t].start();
        }

        for (int i = 1; i <= 100; i++) queue.put(i);
        for (int t = 0; t < consumers; t++) queue.put(PILL);  // кожному
        for (Thread thread : threads) thread.join();
        System.out.println("сума " + sum + ", у черзі " + queue.size());
    }
}
```
```output
сума 5050, у черзі 0
```

Пігулок потрібно рівно стільки, скільки споживачів. Одну проковтне хтось один, а решта чекатиме вічно. Якщо кількість споживачів невідома, споживач перед виходом кладе пігулку назад, для наступного. Коли ж виробників кілька, пігулки має покласти той, хто дочекався завершення *всіх* виробників, а не перший, хто закінчив.

:::quiz
Два виробники, один споживач. Кожен виробник наприкінці кладе по пігулці, споживач виходить на першій. Що станеться?
- [ ] Усе гаразд, зайва пігулка просто лишиться в черзі
- [x] Споживач може вийти, не обробивши решту роботи другого виробника, а той зависне на `put`, коли черга заповниться
- [ ] `take()` кине `NoSuchElementException`
- [ ] Другий виробник отримає `InterruptedException`
! Перша пігулка означає лише «один із виробників закінчив». Споживач має рахувати їх і вийти на другій. Винятків тут не буде, програма зависне або мовчки загубить дані, що гірше.
:::

## Родина черг

Інтерфейс один, а характери різні.

- **`ArrayBlockingQueue`** — масив фіксованого розміру по колу, один замок. Передбачувана, без зайвого сміття. Хороший вибір за умовчанням.
- **`LinkedBlockingQueue`** — зв'язаний список із *двома* замками, окремо для голови й хвоста. Виробники й споживачі менше заважають одне одному. Місткість вказуйте самі.
- **`PriorityBlockingQueue`** — видає не найстаріший елемент, а найменший за порівнянням. Безмежна.
- **`DelayQueue`** — віддає елемент лише тоді, коли минула його затримка. Безмежна.
- **`SynchronousQueue`** — черга місткістю нуль. `put` чекає, доки хтось не прийде з `take`. Це передача з рук у руки.

Подивімося на три останні в дії:

```java run jvm
import java.util.concurrent.DelayQueue;
import java.util.concurrent.Delayed;
import java.util.concurrent.PriorityBlockingQueue;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.TimeUnit;

public class Main {
    record Patient(String name, int urgency) implements Comparable<Patient> {
        public int compareTo(Patient other) {
            return Integer.compare(other.urgency, urgency);  // більша — перша
        }
    }

    record Reminder(String text, long readyAt) implements Delayed {
        static Reminder in(int millis, String text) {
            return new Reminder(text, System.nanoTime() + millis * 1_000_000L);
        }

        public long getDelay(TimeUnit unit) {
            return unit.convert(readyAt - System.nanoTime(), TimeUnit.NANOSECONDS);
        }

        public int compareTo(Delayed other) {
            // віднімаємо: значення nanoTime() прямо не порівнюють
            return Long.signum(readyAt - ((Reminder) other).readyAt);
        }
    }

    public static void main(String[] args) throws InterruptedException {
        var hospital = new PriorityBlockingQueue<Patient>();
        hospital.put(new Patient("нежить", 1));
        hospital.put(new Patient("серце", 9));
        hospital.put(new Patient("перелом", 5));
        for (int i = 0; i < 3; i++) System.out.print(hospital.take().name() + " ");
        System.out.println();

        var reminders = new DelayQueue<Reminder>();
        reminders.put(Reminder.in(300, "вимкнути духовку"));
        reminders.put(Reminder.in(150, "помішати"));
        System.out.println("одразу: " + reminders.poll());
        System.out.println("1: " + reminders.take().text());
        System.out.println("2: " + reminders.take().text());

        var hand = new SynchronousQueue<String>();
        System.out.println("без пари: " + hand.offer("естафета"));
    }
}
```
```output
серце перелом нежить 
одразу: null
1: помішати
2: вимкнути духовку
без пари: false
```

`DelayQueue` — готове серце для повторів «спробувати ще раз за 5 секунд», кешу з терміном придатності, нагадувань. А `SynchronousQueue` здається дивною, доки не дізнаєшся, що саме на ній тримається один із найпопулярніших пулів потоків. Про нього — за два уроки.

> [!DEEP]
> У `PriorityBlockingQueue` елементи з *однаковим* пріоритетом виходять у довільному порядку, бо купа не стабільна. Якщо важлива черговість серед рівних, додайте до елемента порядковий номер (його чудово видає `AtomicLong`) і порівнюйте спершу за пріоритетом, а потім за номером.

## Конвеєр журналів

Зберемо все докупи. Є журнал сервера. Треба прочитати рядки, розібрати їх і порахувати помилки за модулями. Кожен етап — окремий потік, між ними обмежені черги:

```text
 читач ─→ [рядки: 4] ─→ розбирач ─→ [записи: 4] ─→ лічильник
 диск                   процесор                   підсумок
```

```java run jvm
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;

public class Main {
    record Entry(String level, String module) {}

    static final String END_LINE = new String("кінець");
    static final Entry END_ENTRY = new Entry("", "");

    interface Step {
        void run() throws InterruptedException;
    }

    static Thread stage(String name, Step step) {
        Thread thread = new Thread(() -> {
            try {
                step.run();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }, name);
        thread.start();
        return thread;
    }

    static Entry parse(String line) {
        String[] parts = line.split(" ");
        return new Entry(parts[0], parts[1]);
    }

    public static void main(String[] args) throws InterruptedException {
        List<String> file = List.of(
                "INFO мережа підключено", "ERROR база таймаут",
                "ERROR мережа розрив", "INFO база готово",
                "ERROR база дублікат", "зіпсований_рядок",
                "ERROR диск немає місця");
        BlockingQueue<String> lines = new ArrayBlockingQueue<>(4);
        BlockingQueue<Entry> entries = new ArrayBlockingQueue<>(4);
        Map<String, Integer> errors = new TreeMap<>();
        int[] broken = new int[1];

        Thread reader = stage("читач", () -> {
            for (String line : file) lines.put(line);
            lines.put(END_LINE);
        });
        Thread parser = stage("розбирач", () -> {
            for (String line = lines.take(); line != END_LINE; line = lines.take()) {
                try {
                    entries.put(parse(line));
                } catch (ArrayIndexOutOfBoundsException e) {
                    broken[0]++;                // один рядок — не привід гинути
                }
            }
            entries.put(END_ENTRY);
        });
        Thread counter = stage("лічильник", () -> {
            for (Entry e = entries.take(); e != END_ENTRY; e = entries.take()) {
                if (e.level().equals("ERROR")) {
                    errors.merge(e.module(), 1, Integer::sum);
                }
            }
        });

        reader.join();
        parser.join();
        counter.join();
        System.out.println("помилки: " + errors);
        System.out.println("не розібрано рядків: " + broken[0]);
    }
}
```
```output
помилки: {база=2, диск=1, мережа=1}
не розібрано рядків: 1
```

Придивімося до трьох рішень.

**`errors` — звичайний `TreeMap`.** Його змінює лише потік-лічильник, а `main` читає після `join()`. Спільних змін немає, отже, й захищати нічого. Черги дозволяють *ізолювати* стан замість того, щоб синхронізувати його.

**Пігулка порівнюється через `==`.** `new String("кінець")` гарантує окремий об'єкт: якщо в журналі трапиться таке саме слово, воно пігулкою не стане.

**Виняток ловлять усередині циклу.** Якби розбирач загинув на зіпсованому рядку, пігулка до лічильника не дійшла б, `main` навічно завис би в `counter.join()`, а на довшому журналі ще й читач застряг би перед повною чергою. У конвеєрі смерть одного етапу зупиняє всіх, тому кожен етап мусить або пережити погані дані, або однаково відправити пігулку далі.

> [!TIP]
> Якщо етап працює повільно, запустіть кілька його примірників на тих самих чергах: споживачі самі поділять роботу. Порядок записів при цьому зіб'ється, і пігулок знадобиться більше.

:::exercise Універсальний етап
Напишіть метод `stage`, який у циклі бере рядок із `in`, перетворює функцією `work` і кладе результат в `out`. Отримавши `PILL` (порівняння через `==`), він передає пігулку в `out` і завершується.

Програма з'єднує три такі етапи й друкує все, що вийшло з останньої черги. Рядки мають вийти в початковому порядку.

@hint Нескінченний цикл: `take()`, перевірка на пігулку, `put(work.apply(...))`.
@hint Пігулку треба саме *передати далі*, інакше наступний етап ніколи не закінчить.

```java starter jvm
import java.util.Locale;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.function.UnaryOperator;

public class Main {
    static final String PILL = new String("кінець");

    static void stage(BlockingQueue<String> in, BlockingQueue<String> out,
                      UnaryOperator<String> work) throws InterruptedException {
        // TODO: зараз етап нічого не обробляє
        out.put(PILL);
    }

    static BlockingQueue<String> launch(BlockingQueue<String> in,
                                        UnaryOperator<String> work) {
        BlockingQueue<String> out = new ArrayBlockingQueue<>(2);
        Thread thread = new Thread(() -> {
            try {
                stage(in, out, work);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        thread.setDaemon(true);
        thread.start();
        return out;
    }

    public static void main(String[] args) throws InterruptedException {
        BlockingQueue<String> source = new ArrayBlockingQueue<>(10);
        for (String s : new String[] {"  кава ", " чай", "какао  "}) source.put(s);
        source.put(PILL);

        BlockingQueue<String> trimmed = launch(source, s -> s.trim());
        BlockingQueue<String> upper =
                launch(trimmed, s -> s.toUpperCase(Locale.ROOT));
        BlockingQueue<String> ready = launch(upper, s -> s + "!");

        for (String s = ready.take(); s != PILL; s = ready.take()) {
            System.out.println(s);
        }
        System.out.println("готово");
    }
}
```
```java solution jvm
import java.util.Locale;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.function.UnaryOperator;

public class Main {
    static final String PILL = new String("кінець");

    static void stage(BlockingQueue<String> in, BlockingQueue<String> out,
                      UnaryOperator<String> work) throws InterruptedException {
        while (true) {
            String item = in.take();
            if (item == PILL) {
                out.put(PILL);
                return;
            }
            out.put(work.apply(item));
        }
    }

    static BlockingQueue<String> launch(BlockingQueue<String> in,
                                        UnaryOperator<String> work) {
        BlockingQueue<String> out = new ArrayBlockingQueue<>(2);
        Thread thread = new Thread(() -> {
            try {
                stage(in, out, work);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        thread.setDaemon(true);
        thread.start();
        return out;
    }

    public static void main(String[] args) throws InterruptedException {
        BlockingQueue<String> source = new ArrayBlockingQueue<>(10);
        for (String s : new String[] {"  кава ", " чай", "какао  "}) source.put(s);
        source.put(PILL);

        BlockingQueue<String> trimmed = launch(source, s -> s.trim());
        BlockingQueue<String> upper =
                launch(trimmed, s -> s.toUpperCase(Locale.ROOT));
        BlockingQueue<String> ready = launch(upper, s -> s + "!");

        for (String s = ready.take(); s != PILL; s = ready.take()) {
            System.out.println(s);
        }
        System.out.println("готово");
    }
}
```
```output
КАВА!
ЧАЙ!
КАКАО!
готово
```
:::

## Підсумок

- `BlockingQueue` сама змушує чекати, сама будить і сама передає видимість. Після неї писати `wait` і `notify` майже ніколи не треба.
- Є чотири реакції на «не можна»: виняток, `false`/`null`, чекати, чекати обмежено.
- Обмежена черга дає зворотний тиск. Безмежна лише відкладає катастрофу.
- Пігулок стільки, скільки споживачів, і кладе їх той, хто знає, що закінчили всі.
- Конвеєр ізолює стан: кожен етап володіє своїми даними, спільні лише черги.

Кухарі, офіціанти й черга замовлень між ними — це вже майже готовий пул потоків. У наступному розділі візьмемо його зі стандартної бібліотеки й перестанемо створювати потоки вручну.
