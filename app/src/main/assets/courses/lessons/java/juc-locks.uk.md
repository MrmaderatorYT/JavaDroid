# ReentrantLock і Condition

У минулому розділі ми збудували обмежений буфер на `synchronized`, `wait` і `notifyAll`. Він працює, але має три незручності, які годі виправити всередині самого `synchronized`.

- Потік, що став у чергу до монітора, стоїть там до кінця. Його не можна ні попросити «почекай пів секунди й кинь», ні перервати.
- Монітор захоплюють і звільняють у межах одного блоку або методу. Захопити в одному методі, а звільнити в іншому не вийде.
- У монітора одна кімната очікування. Виробники й споживачі сплять упереміш, тож `notifyAll` будить усіх, хоча йти далі може хтось один.

У Java 5 з'явився пакет `java.util.concurrent` (його часто скорочують до JUC), і в ньому є відповідь: замок як звичайний об'єкт із методами. Весь цей розділ — екскурсія пакетом, який спроєктував Даг Лі з колегами, і почнемо ми саме із замків.

## Замок, який тримають у руках

`ReentrantLock` робить те саме, що й `synchronized`: пускає всередину по одному потоку й гарантує, що наступний побачить усе, що написав попередній. Тільки замикати й відмикати доводиться самому.

```java run jvm
import java.util.concurrent.locks.ReentrantLock;

public class Main {
    static final ReentrantLock lock = new ReentrantLock();
    static int visits = 0;

    static void visit() {
        lock.lock();
        try {
            visits++;
        } finally {
            lock.unlock();
        }
    }

    public static void main(String[] args) throws InterruptedException {
        Runnable job = () -> {
            for (int i = 0; i < 10_000; i++) visit();
        };
        Thread a = new Thread(job);
        Thread b = new Thread(job);
        a.start();
        b.start();
        a.join();
        b.join();
        System.out.println("візитів: " + visits);
    }
}
```
```output
візитів: 20000
```

Форма `lock()`, а одразу за ним `try` … `finally { unlock(); }` — це не стильова примха. `synchronized` відпускає монітор сам, хоч би як ми вийшли з блоку: про це дбає компілятор, який додає `monitorexit` і на шлях винятку. Для `ReentrantLock` компілятор не зробить нічого, бо для нього це звичайний виклик методу. Подивімося, що буває, коли `finally` забули:

```java run jvm
import java.util.concurrent.locks.ReentrantLock;

public class Main {
    static final ReentrantLock lock = new ReentrantLock();

    static void parseAge(String text) {
        lock.lock();
        int age = Integer.parseInt(text);   // а якщо виняток?
        System.out.println("вік: " + age);
        lock.unlock();
    }

    public static void main(String[] args) throws InterruptedException {
        Thread worker = new Thread(() -> {
            try {
                parseAge("сорок");
            } catch (NumberFormatException e) {
                System.out.println("не число, йдемо далі");
            }
        });
        worker.start();
        worker.join();

        System.out.println("потік живий?  " + worker.isAlive());
        System.out.println("замок зайнятий? " + lock.isLocked());
        System.out.println("вдалося взяти? " + lock.tryLock());
    }
}
```
```output
не число, йдемо далі
потік живий?  false
замок зайнятий? true
вдалося взяти? false
```

Потік давно помер, а замок лишився за ним назавжди. Кожен, хто тепер викличе `lock()`, засне й не прокинеться. Виняток при цьому чемно перехоплено, у журналі нічого тривожного, а застосунок «просто завис».

> [!WARNING]
> `lock()` стоїть **перед** `try`, а не всередині. Якби захоплення не вдалося (скажімо, вас перервали в `lockInterruptibly()`), то `finally` спробував би відімкнути замок, який вам не належить, і кинув `IllegalMonitorStateException` поверх справжньої причини.

### Чому «реентерабельний»

Reentrant означає «той, у який можна ввійти повторно». Потік-власник може викликати `lock()` ще раз, і замок просто збільшить лічильник. Звільниться він, коли `unlock()` викличуть стільки ж разів.

```java run
var lock = new java.util.concurrent.locks.ReentrantLock();
lock.lock();
lock.lock();
System.out.println("тримаємо разів: " + lock.getHoldCount());
lock.unlock();
System.out.println("ще зайнятий: " + lock.isLocked());
lock.unlock();
System.out.println("ще зайнятий: " + lock.isLocked());
try {
    lock.unlock();
} catch (IllegalMonitorStateException e) {
    System.out.println("третій unlock зайвий");
}
```
```output
тримаємо разів: 2
ще зайнятий: true
ще зайнятий: false
третій unlock зайвий
```

Моніторам це теж притаманно, і з тієї самої причини: метод під замком часто викликає інший метод під тим самим замком. Без реентерабельності потік чекав би сам на себе.

## Уміння відступити

Тепер про те, заради чого варто писати зайвий `finally`. У `ReentrantLock` чотири способи захоплення:

| Метод | Якщо замок зайнятий |
|---|---|
| `lock()` | чекає скільки треба, на переривання не зважає |
| `lockInterruptibly()` | чекає, але `interrupt()` будить винятком |
| `tryLock()` | не чекає, одразу повертає `false` |
| `tryLock(час, одиниця)` | чекає не довше за вказаний час |

Подивімося на три останні. Головний потік тримає замок, а другий намагається його здобути:

```java run jvm
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;

public class Main {
    public static void main(String[] args) throws InterruptedException {
        ReentrantLock printer = new ReentrantLock();

        Thread guest = new Thread(() -> {
            System.out.println("одразу: " + printer.tryLock());
            try {
                System.out.println("за 50 мс: "
                        + printer.tryLock(50, TimeUnit.MILLISECONDS));
                System.out.println("чекаю, доки не покличуть");
                printer.lockInterruptibly();
                try {
                    System.out.println("сюди не дійдемо");
                } finally {
                    printer.unlock();
                }
            } catch (InterruptedException e) {
                System.out.println("перервали, іду друкувати в інше місце");
            }
        });

        printer.lock();
        try {
            guest.start();
            while (guest.getState() != Thread.State.WAITING) {
                Thread.sleep(10);       // доки гість не засне в черзі
            }
            guest.interrupt();
            guest.join();
        } finally {
            printer.unlock();
        }
    }
}
```
```output
одразу: false
за 50 мс: false
чекаю, доки не покличуть
перервали, іду друкувати в інше місце
```

Зверніть увагу: головний потік викликав `guest.join()`, *не відпускаючи* замка. Із `synchronized` це був би гарантований дедлок, адже гість чекав би на монітор вічно. Тут він почув переривання й пішов.

`tryLock()` змінює й саме мислення. «Зайнято» перетворюється з мовчазного сну на звичайну гілку програми: показати користувачеві «триває синхронізація», пропустити необов'язкове оновлення кешу, відпустити перший замок і спробувати пізніше. Саме на цьому стоять ліки від дедлоку, які ми бачили в уроці про взаємне блокування.

:::quiz
Кнопка «Оновити» запускає синхронізацію під замком. Якщо синхронізація вже триває, повторне натискання має просто нічого не робити. Який виклик підходить?
- [ ] `lock()`
- [ ] `lockInterruptibly()`
- [x] `tryLock()`
- [ ] `tryLock(1, TimeUnit.HOURS)`
! `tryLock()` миттєво відповідає, вільний замок чи ні, і зайве натискання завершується одразу. Решта варіантів поставлять потік у чергу, і після першої синхронізації відразу почнеться друга, вже нікому не потрібна.
:::

## Чесність і її ціна

Хто отримає замок, коли його звільнять? Здається, той, хто стоїть у черзі найдовше. Насправді ні: типовий `ReentrantLock` **нечесний**. Потік, який нагодився саме тієї миті, може вихопити замок повз усю чергу. Це називають *barging*, «пролізти без черги».

Навіщо таке терпіти? Бо розбудити сплячий потік довго: планувальник має помітити його, перемкнути контекст, прогріти кеш. На це йдуть мікросекунди, і весь цей час замок стояв би без діла. Натомість потік, який уже виконується на процесорі, встигне взяти замок, зробити свою коротку справу й віддати його ще до того, як перший у черзі протре очі.

```text
чесний:    A ██░░░░░B ██░░░░░C ██       ░ пробудження
нечесний:  A ██D██░B ██D██░C ██         ██ робота
```

Якщо ж порядок справді важливий, напишіть `new ReentrantLock(true)`. Чесний замок віддає перевагу тому, хто чекає найдовше, і голодування не буде. Пропускна здатність при цьому помітно падає, тому чесність вмикають, лише коли без неї погано.

> [!NOTE]
> Навіть чесний замок не робить чесним планувальник: операційна система однаково вирішує, кому дати процесор. А `tryLock()` без часу бере вільний замок одразу, хоч би хто стояв у черзі, навіть якщо замок чесний.

## Condition: окрема кімната для кожної причини

Повернімося до буфера. Виробник чекає, доки з'явиться місце, споживач — доки з'явиться товар. Це дві *різні* умови, а кімната очікування в монітора одна. Тому доводилося будити всіх, щоб напевно розбудити потрібного.

`Condition` — це кімната очікування, прив'язана до замка. І таких кімнат може бути кілька.

```java run jvm
import java.util.ArrayDeque;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;

public class Main {
    static class Buffer {
        private final ArrayDeque<Integer> items = new ArrayDeque<>();
        private final int capacity;
        private final ReentrantLock lock = new ReentrantLock();
        private final Condition notFull = lock.newCondition();
        private final Condition notEmpty = lock.newCondition();

        Buffer(int capacity) {
            this.capacity = capacity;
        }

        void put(int item) throws InterruptedException {
            lock.lock();
            try {
                while (items.size() == capacity) notFull.await();
                items.addLast(item);
                notEmpty.signal();      // будимо одного споживача
            } finally {
                lock.unlock();
            }
        }

        int take() throws InterruptedException {
            lock.lock();
            try {
                while (items.isEmpty()) notEmpty.await();
                int item = items.removeFirst();
                notFull.signal();       // будимо одного виробника
                return item;
            } finally {
                lock.unlock();
            }
        }
    }

    public static void main(String[] args) throws InterruptedException {
        Buffer buffer = new Buffer(3);
        Thread producer = new Thread(() -> {
            try {
                for (int i = 1; i <= 100; i++) buffer.put(i);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        producer.start();
        int sum = 0;
        for (int i = 0; i < 100; i++) sum += buffer.take();
        producer.join();
        System.out.println("сума: " + sum);
    }
}
```
```output
сума: 5050
```

Правила ті самі, що й для `wait`, лише назви інші: `await` замість `wait`, `signal` замість `notify`, `signalAll` замість `notifyAll`. Викликати їх можна, тільки тримаючи замок. `await` відпускає замок і засинає одним неподільним кроком, а перед поверненням бере його знову. І `while` навколо очікування обов'язковий: хибні пробудження нікуди не поділися, та й доки розбуджений потік діставався до замка, товар міг забрати хтось спритніший.

```text
             черга до замка
          ┌──────────────────┐
 lock() → │ P3 → C4          │ → [ замок: C1 ]
          └──────────────────┘       │
             ▲ signal переносить     │ await()
             │ сюди одного           ▼
      ┌──────┴───────┐      ┌────────────────┐
      │ notFull      │      │ notEmpty       │
      │ P1, P2       │      │ C2, C3         │
      └──────────────┘      └────────────────┘
```

На діаграмі видно важливу деталь. `signal` не дає розбудженому потокові замка. Він лише переводить його з кімнати очікування до загальної черги за замком. Поки той, хто сигналив, не викличе `unlock()`, розбуджений далі не піде.

> [!WARNING]
> У кожного об'єкта Java, зокрема й у `Condition`, є успадковані `wait()` і `notify()`. Викликати `notFull.wait()` замість `notFull.await()` дуже легко, і компілятор не заперечить. Під час виконання отримаєте `IllegalMonitorStateException`, бо монітора цього об'єкта ви не тримаєте.

:::quiz
Чому в буфері з двома умовами безпечно викликати `signal()`, а в буфері на `synchronized` доводилося викликати `notifyAll()`?
- [ ] `signal()` будить усі потоки, просто назва коротша
- [x] На кожній умові чекають лише потоки, яким підходить саме ця подія, тож розбудити «не того» неможливо
- [ ] `signal()` передає замок прямо розбудженому потокові
- [ ] `Condition` не має хибних пробуджень
! У спільній кімнаті `notify()` міг розбудити ще одного виробника замість споживача, і сигнал пропадав. Коли черги розділено, на `notEmpty` сплять лише споживачі, і будь-хто з них зможе забрати товар. Замок `signal()` не передає, а хибні пробудження можливі й тут, тому `while` лишається.
:::

## Що всередині: одне число і черга

`ReentrantLock` написано звичайною Java, без жодної магії в байткоді. Він спирається на клас `AbstractQueuedSynchronizer`, скорочено **AQS**. Ідея його така проста, що вміщується у дві речі:

- `state` — одне `int`-число. Для `ReentrantLock` це кількість захоплень: 0 — вільний, 2 — власник увійшов двічі.
- Черга потоків, що чекають, у вигляді двозв'язного списку.

Захопити замок — отже, неподільно змінити `state` з 0 на 1. Це робить одна спеціальна інструкція процесора, compare-and-set, якій присвячено окремий урок трохи далі. Вийшло — потік іде працювати, і операційна система навіть не дізналася про замок. Не вийшло — потік додає себе в чергу й засинає через `LockSupport.park()`. А `unlock()` повертає `state` до нуля й будить першого в черзі.

Щоб побачити, скільки роботи AQS бере на себе, напишімо власний замок. Нам лишається тільки сказати, що означає число:

```java run jvm
import java.util.concurrent.locks.AbstractQueuedSynchronizer;

public class Main {
    static class TinyLock extends AbstractQueuedSynchronizer {
        @Override
        protected boolean tryAcquire(int ignored) {
            return compareAndSetState(0, 1);   // 0 → 1, якщо ще 0
        }

        @Override
        protected boolean tryRelease(int ignored) {
            setState(0);
            return true;                       // можна будити наступного
        }
    }

    static int counter = 0;

    public static void main(String[] args) throws InterruptedException {
        TinyLock lock = new TinyLock();
        Thread[] threads = new Thread[4];
        for (int t = 0; t < threads.length; t++) {
            threads[t] = new Thread(() -> {
                for (int i = 0; i < 5_000; i++) {
                    lock.acquire(1);
                    try {
                        counter++;
                    } finally {
                        lock.release(1);
                    }
                }
            });
            threads[t].start();
        }
        for (Thread thread : threads) thread.join();
        System.out.println(counter);
    }
}
```
```output
20000
```

Дванадцять рядків класу, і маємо робочий замок із чергою, присиплянням і пробудженням. Він, щоправда, не реентерабельний і не перевіряє власника, тож у справжній код його не беріть. На тому самому AQS тримаються `Semaphore`, `CountDownLatch` і `ReentrantReadWriteLock`: в усіх одне число, тільки з різним змістом.

> [!DEEP]
> Чому `counter++` тут безпечний, якщо `counter` не `volatile`? Поле `state` усередині AQS оголошено `volatile`. Запис у `state` під час `release` happens-before читання того самого `state` під час наступного `acquire`. Усе, що потік зробив до звільнення замка, наступний власник побачить. Це рівно та сама гарантія, яку дає монітор, лише зібрана з видимих деталей.

## Що обрати

| | `synchronized` | `ReentrantLock` |
|---|---|---|
| Звільнення | автоматичне | вручну у `finally` |
| Відмовитися чекати | ні | `tryLock`, таймаут, переривання |
| Чесність | ні | за бажанням |
| Умов очікування | одна на об'єкт | скільки завгодно |
| Межі | один блок | будь-які, хоч різні методи |
| Стан | видно в дампі | `isLocked()`, `getQueueLength()` |
| Віртуальні потоки на Java 21 | приковує носія | не приковує |

Швидкість тут не аргумент: у сучасних JVM обидва варіанти близькі. Тому порада проста. Починайте із `synchronized`: його не можна забути відпустити. Переходьте на `ReentrantLock`, коли знадобилася хоч одна риса з правого стовпця. Останній рядок стосується довгого блокування під `synchronized` у віртуальних потоках. Починаючи з Java 24 це обмеження знято, а в 21 воно ще діє.

:::exercise Три потоки по колу
Три потоки друкують літери `A`, `B`, `C` строго по черзі, чотири кола. Кожна літера друкується через `System.out.print`, без пробілів. Після завершення всіх потоків `main` друкує перехід на новий рядок.

Заготовка має три умови, по одній на кожен потік, і змінну `turn` (0, 1 або 2), яка каже, чия черга. Допишіть метод `print`: потік `me` чекає на *своїй* умові, доки не настане його черга, друкує літеру, передає хід наступному й будить саме його. Замок не забудьте відпустити.

@hint Чекаємо в циклі: `while (turn != me) myTurn[me].await();`
@hint Наступний за номером `me` — це `(me + 1) % 3`.
@hint Уся робота — між `lock.lock()` і `finally { lock.unlock(); }`.

```java starter jvm
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;

public class Main {
    static final ReentrantLock lock = new ReentrantLock();
    static final Condition[] myTurn = {
        lock.newCondition(), lock.newCondition(), lock.newCondition()
    };
    static int turn = 0;

    static void print(int me, String letter) throws InterruptedException {
        // TODO: замок, очікування своєї черги, друк, передача ходу
        System.out.print(letter);
    }

    public static void main(String[] args) throws InterruptedException {
        String[] letters = {"A", "B", "C"};
        Thread[] threads = new Thread[3];
        for (int t = 0; t < 3; t++) {
            int me = t;
            threads[t] = new Thread(() -> {
                try {
                    for (int i = 0; i < 4; i++) print(me, letters[me]);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            });
        }
        for (int t = 2; t >= 0; t--) threads[t].start();
        for (Thread thread : threads) thread.join();
        System.out.println();
    }
}
```
```java solution jvm
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;

public class Main {
    static final ReentrantLock lock = new ReentrantLock();
    static final Condition[] myTurn = {
        lock.newCondition(), lock.newCondition(), lock.newCondition()
    };
    static int turn = 0;

    static void print(int me, String letter) throws InterruptedException {
        lock.lock();
        try {
            while (turn != me) myTurn[me].await();
            System.out.print(letter);
            turn = (me + 1) % 3;
            myTurn[turn].signal();
        } finally {
            lock.unlock();
        }
    }

    public static void main(String[] args) throws InterruptedException {
        String[] letters = {"A", "B", "C"};
        Thread[] threads = new Thread[3];
        for (int t = 0; t < 3; t++) {
            int me = t;
            threads[t] = new Thread(() -> {
                try {
                    for (int i = 0; i < 4; i++) print(me, letters[me]);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            });
        }
        for (int t = 2; t >= 0; t--) threads[t].start();
        for (Thread thread : threads) thread.join();
        System.out.println();
    }
}
```
```output
ABCABCABCABC
```
:::

## Підсумок

- `ReentrantLock` дає ті самі взаємне виключення й видимість, що й `synchronized`, але відмикати його треба самому, завжди у `finally`.
- `tryLock` і `lockInterruptibly` дозволяють відмовитися від очікування. Це головна причина взяти явний замок.
- Нечесний замок швидший, чесний захищає від голодування.
- `Condition` — окрема кімната очікування для кожної причини. `await` стоїть у `while`, а `signal` будить саме того, кого треба.
- Під капотом одне число `state`, черга й `park`: це AQS, фундамент половини пакета.

Обидва наші замки пускають усередину по одному, навіть якщо всі хочуть лише *прочитати*. У наступному уроці послабимо це правило.
