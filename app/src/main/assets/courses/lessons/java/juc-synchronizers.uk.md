# Semaphore, CountDownLatch, CyclicBarrier, Phaser

Замок відповідає на запитання «хто зараз усередині?». Але потокам часто треба домовитися про інше. Не більше трьох завантажень водночас. Почати, коли готові всі. Далі не йти, доки не дійде останній. Усе це можна зібрати з `wait` і `notifyAll`, як ми збирали буфер, і щоразу ризикувати загубленим сигналом. А можна взяти готове: у пакеті є п'ять невеликих класів, які називають **синхронізаторами**. Кожен моделює одну життєву ситуацію, і найважче тут — упізнати свою.

## Semaphore: стоянка на N місць

Семафор тримає лічильник **дозволів** (permits). `acquire()` забирає один, а якщо їх немає, чекає. `release()` повертає. Точнісінько як табло перед підземною стоянкою.

Перевірмо, що обмеження справді діє. Десять потоків хочуть «завантажувати», дозволів три. Кожен відмічається на вході й на виході, а ми запам'ятаємо найбільшу кількість одночасних:

```java run jvm
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicInteger;

public class Main {
    static final Semaphore slots = new Semaphore(3);
    static final AtomicInteger inside = new AtomicInteger();
    static final AtomicInteger peak = new AtomicInteger();
    static final AtomicInteger done = new AtomicInteger();

    static void download() throws InterruptedException {
        slots.acquire();
        try {
            int now = inside.incrementAndGet();
            peak.accumulateAndGet(now, Math::max);
            Thread.sleep(20);               // вдаємо роботу
            inside.decrementAndGet();
            done.incrementAndGet();
        } finally {
            slots.release();
        }
    }

    public static void main(String[] args) throws InterruptedException {
        Thread[] threads = new Thread[10];
        for (int t = 0; t < threads.length; t++) {
            threads[t] = new Thread(() -> {
                try {
                    download();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            });
            threads[t].start();
        }
        for (Thread thread : threads) thread.join();
        System.out.println("завантажено: " + done);
        System.out.println("не більше трьох водночас: " + (peak.get() <= 3));
        System.out.println("вільних дозволів: " + slots.availablePermits());
    }
}
```
```output
завантажено: 10
не більше трьох водночас: true
вільних дозволів: 3
```

Як і замок, семафор вимагає `finally`. Дозвіл, який не повернули, — це місце, зайняте привидом: після трьох таких винятків стоянка закриється назавжди.

Методи очікування знайомі: `tryAcquire()` не чекає, `tryAcquire(час, одиниця)` чекає обмежено, `acquire(5)` бере одразу п'ять, другий аргумент конструктора вмикає чесність.

> [!WARNING]
> Семафор не пам'ятає, хто взяв дозвіл. Повернути його може інший потік, а зайвий `release()` просто *збільшить* загальну кількість: стоянка на три місця стане стоянкою на чотири, і ніхто не поскаржиться. З тієї ж причини `new Semaphore(1)` схожий на замок, але не реентерабельний: другий `acquire()` того самого потоку зависне.

Де це потрібно насправді? Усюди, де ресурс поза програмою обмежений: з'єднання з базою, одночасні запити до чужого сервера, важкі операції з диском. Особливо семафор знадобиться з віртуальними потоками, яких можна наплодити тисячі, а база однаково витримає двадцять.

## CountDownLatch: зворотний відлік

Засувка (latch) створюється з числом. `countDown()` зменшує його, `await()` чекає, доки стане нуль. Після нуля двері відчинено назавжди.

Класичне застосування — дві засувки разом, як на перегонах. Стартовий пістолет затримує всіх, доки не готовий останній, а фінішна засувка дає судді дочекатися всіх:

```java run jvm
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;

public class Main {
    public static void main(String[] args) throws InterruptedException {
        int runners = 5;
        CountDownLatch ready = new CountDownLatch(runners);
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch finish = new CountDownLatch(runners);
        AtomicInteger falseStarts = new AtomicInteger();
        boolean[] fired = new boolean[1];

        for (int i = 0; i < runners; i++) {
            new Thread(() -> {
                try {
                    ready.countDown();          // я на лінії
                    start.await();              // чекаю пострілу
                    if (!fired[0]) falseStarts.incrementAndGet();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } finally {
                    finish.countDown();
                }
            }).start();
        }

        ready.await();
        System.out.println("усі на лінії");
        fired[0] = true;
        start.countDown();
        finish.await();
        System.out.println("усі фінішували, фальстартів: " + falseStarts);
    }
}
```
```output
усі на лінії
усі фінішували, фальстартів: 0
```

Навіщо стартова засувка, якщо можна просто викликати `start()` у циклі? Бо потік створюється помітний час, і перший встиг би закінчити раніше, ніж народиться п'ятий. Із засувкою всі п'ять потоків уже створені й чекають, тож зриваються майже водночас. Саме так пишуть тести на гонитву.

Зауважте: `fired` — звичайний масив, а бігуни надійно бачать `true`. Дії перед `countDown()` happens-before повернення з `await()` в іншому потоці. Усі синхронізатори дають таку гарантію, вони не лише «чекають», а й передають видимість.

> [!TIP]
> `countDown()` ставте у `finally`. Якщо потік загине від винятку, не зменшивши лічильника, той, хто чекає, не дочекається. І майже завжди краще `await(5, TimeUnit.SECONDS)`: метод поверне `false`, якщо час вийшов.

Засувка одноразова. Повернути лічильник не можна. Для повторів є бар'єр.

## CyclicBarrier: зустріч біля намету

Група туристів іде з табору до табору. Хто прийшов раніше, чекає решту, далі рушають разом. І так щодня. **Бар'єр** рахує тих, хто прийшов: коли набралося потрібне число, він відпускає всіх і *заводиться заново*, звідси слово «циклічний».

Другий аргумент конструктора — дія, яку виконає останній, хто прийшов, *поки решта ще стоїть*. Це ідеальне місце, щоб звести докупи частини роботи:

```java run jvm
import java.util.concurrent.BrokenBarrierException;
import java.util.concurrent.CyclicBarrier;

public class Main {
    public static void main(String[] args) throws InterruptedException {
        int workers = 3;
        int[] partial = new int[workers];
        int[] day = {1};

        CyclicBarrier camp = new CyclicBarrier(workers, () -> {
            int total = 0;
            for (int km : partial) total += km;
            System.out.println("день " + day[0]++ + ": разом " + total + " км");
        });

        Thread[] threads = new Thread[workers];
        for (int t = 0; t < workers; t++) {
            int id = t;
            threads[t] = new Thread(() -> {
                try {
                    for (int d = 1; d <= 3; d++) {
                        partial[id] = (id + 1) * d;     // своя частина
                        camp.await();                   // чекаємо решту
                    }
                } catch (InterruptedException | BrokenBarrierException e) {
                    System.out.println("похід зірвано: " + e);
                }
            });
            threads[t].start();
        }
        for (Thread thread : threads) thread.join();
    }
}
```
```output
день 1: разом 6 км
день 2: разом 12 км
день 3: разом 18 км
```

Три потоки працювали паралельно, а вивід усе одно строго впорядкований: між днями стоїть бар'єр. Так влаштовано багато обчислень «крок за кроком»: симуляція фізики, обробка зображення кількома проходами, гра «Життя».

```text
потік 1 ██░░░│██████│███░░│
потік 2 █████│██░░░░│█████│     ██ робота
потік 3 ███░░│████░░│██░░░│     ░░ очікування
             ↑      ↑     ↑      бар'єри
```

### Коли хтось не прийшов

Що робити решті, якщо один турист зламав ногу? Чекати безкінечно не можна. Бар'єр діє за правилом «усі або ніхто»: щойно одного з учасників перервали, минув його таймаут або спільна дія кинула виняток, бар'єр **ламається**, і кожен, хто чекав, отримує `BrokenBarrierException`.

```java run jvm
import java.util.concurrent.BrokenBarrierException;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

public class Main {
    public static void main(String[] args) throws InterruptedException {
        CyclicBarrier barrier = new CyclicBarrier(3);   // третій не прийде
        String[] fate = new String[1];

        Thread patient = new Thread(() -> {
            try {
                barrier.await();
                fate[0] = "дочекався";
            } catch (BrokenBarrierException e) {
                fate[0] = "бар'єр зламано";
            } catch (InterruptedException e) {
                fate[0] = "перервали";
            }
        });
        patient.start();
        while (barrier.getNumberWaiting() == 0) Thread.sleep(5);

        try {
            barrier.await(50, TimeUnit.MILLISECONDS);
        } catch (TimeoutException | BrokenBarrierException e) {
            System.out.println("main:      " + e.getClass().getSimpleName());
        }
        patient.join();
        System.out.println("терплячий: " + fate[0]);
        System.out.println("зламано:   " + barrier.isBroken());
        barrier.reset();
        System.out.println("після reset: " + barrier.isBroken());
    }
}
```
```output
main:      TimeoutException
терплячий: бар'єр зламано
зламано:   true
після reset: false
```

Терплячий потік ні в чому не завинив і таймауту не ставив, але й він довідався про збій одразу. Так і задумано: робота по кроках без одного учасника не має сенсу.

:::quiz
Чим `CyclicBarrier` принципово відрізняється від `CountDownLatch`?
- [ ] Бар'єр швидший, бо не використовує черги
- [ ] Засувка підтримує таймаут, а бар'єр ні
- [x] Біля бар'єра чекають одне на одного самі учасники, а засувку можуть зменшувати одні потоки, а чекати на неї інші
- [ ] Бар'єр працює лише з парною кількістю потоків
! `await()` бар'єра робить дві речі: повідомляє «я тут» і чекає решту. У засувки це розділено на `countDown()` і `await()`, тому вона годиться для «головний чекає на працівників». До того ж бар'єр багаторазовий. Таймаути мають обидва.
:::

## Phaser: учасники приходять і йдуть

У бар'єра кількість учасників задано раз і назавжди. А якщо один із туристів іде лише на два дні? `Phaser` («фазер», від слова «фаза») дозволяє реєструватися й виходити на ходу:

- `register()` — я теж у поході;
- `arriveAndAwaitAdvance()` — дійшов, чекаю решту;
- `arriveAndDeregister()` — дійшов і далі не йду.

Перевизначивши `onAdvance`, можна діяти на межі фаз. Якщо метод повернув `true`, фазер завершено.

```java run jvm
import java.util.concurrent.Phaser;

public class Main {
    public static void main(String[] args) throws InterruptedException {
        Phaser trip = new Phaser(3) {
            @Override
            protected boolean onAdvance(int phase, int stillHere) {
                System.out.println("день " + (phase + 1)
                        + " позаду, далі йдуть " + stillHere);
                return stillHere == 0;
            }
        };

        int[] days = {1, 2, 4};             // хто на скільки днів
        Thread[] threads = new Thread[days.length];
        for (int t = 0; t < days.length; t++) {
            int mine = days[t];
            threads[t] = new Thread(() -> {
                for (int d = 1; d < mine; d++) trip.arriveAndAwaitAdvance();
                trip.arriveAndDeregister();
            });
            threads[t].start();
        }
        for (Thread thread : threads) thread.join();
        System.out.println("похід завершено: " + trip.isTerminated());
    }
}
```
```output
день 1 позаду, далі йдуть 2
день 2 позаду, далі йдуть 1
день 3 позаду, далі йдуть 1
день 4 позаду, далі йдуть 0
похід завершено: true
```

`Phaser` уміє все, що вміють засувка й бар'єр, і ще трохи, але читається важче. Беріть його, коли кількість учасників справді змінна.

> [!NOTE]
> `arriveAndAwaitAdvance()` не кидає `InterruptedException`: на переривання він не зважає. Якщо очікування має бути перериваним, є `awaitAdvanceInterruptibly(phase)`, зокрема й з таймаутом.

## Exchanger: обмін на мосту

Найменш відомий із п'ятірки, але дотепний. Двоє сходяться в точці обміну, кожен віддає своє й отримує чуже. Хто прийшов першим, чекає на пару.

```java run jvm
import java.util.concurrent.Exchanger;

public class Main {
    public static void main(String[] args) throws InterruptedException {
        Exchanger<String> bridge = new Exchanger<>();
        String[] got = new String[1];

        Thread baker = new Thread(() -> {
            try {
                got[0] = bridge.exchange("хліб");
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        baker.start();
        String mine = bridge.exchange("сир");
        baker.join();
        System.out.println("пекар отримав " + got[0]);
        System.out.println("сировар отримав " + mine);
    }
}
```
```output
пекар отримав сир
сировар отримав хліб
```

Практичний випадок — два буфери. Один потік заповнює свій, другий спорожняє свій, а коли обидва готові, вони міняються. Жодного копіювання й жодного створення нових масивів.

## Як обрати

| Ситуація | Інструмент |
|---|---|
| Не більше ніж N водночас | `Semaphore` |
| Один чекає, доки N справ завершаться | `CountDownLatch` |
| N потоків чекають спільного старту | `CountDownLatch(1)` |
| Рівні учасники, кроки повторюються | `CyclicBarrier` |
| Те саме, але склад змінюється | `Phaser` |
| Двоє міняються даними | `Exchanger` |
| Передавати завдання, а не сигнали | черга, про неї скоро |

Щоб запам'ятати різницю, спитайте, *хто* чекає і *скільки разів*. Чекає один або сторонні й один раз — засувка. Чекають усі на всіх і щоразу — бар'єр.

:::quiz
Застосунок при старті паралельно завантажує налаштування, шрифти й базу, а головний потік показує екран, коли готово все. Що підходить найкраще?
- [ ] `Semaphore(3)`, бо справ три
- [x] `CountDownLatch(3)`
- [ ] `CyclicBarrier(3)` для трьох завантажувачів
- [ ] `Exchanger`
! Головний потік чекає на завершення трьох разових справ: це і є засувка. Семафор обмежив би кількість одночасних завантажень, але нічого не сказав би про завершення. Бар'єр на трьох затримав би самих завантажувачів одне біля одного, а головний потік про це й не дізнався б.
:::

:::exercise Клітинковий автомат на бар'єрі
Ряд із 15 клітинок живе за правилом: нова клітинка жива, якщо жива **рівно одна** з двох сусідніх (за краєм усі мертві). Три потоки обчислюють по 5 клітинок кожен. Щокроку вони заповнюють `next`, а дія бар'єра копіює `next` у `now` і друкує ряд: `#` для живої клітинки, `.` для мертвої.

Початковий ряд і дія бар'єра вже є. Допишіть цикл потоку: 6 поколінь, у кожному порахувати свої клітинки через метод `rule(i)` і дочекатися решти біля бар'єра.

@hint Потік `id` відповідає за клітинки від `id * 5` до `id * 5 + 4` включно.
@hint Після обчислення своєї частини — `barrier.await()`, усередині циклу за поколіннями.

```java starter jvm
import java.util.concurrent.BrokenBarrierException;
import java.util.concurrent.CyclicBarrier;

public class Main {
    static final int SIZE = 15;
    static final boolean[] now = new boolean[SIZE];
    static final boolean[] next = new boolean[SIZE];
    static final CyclicBarrier barrier = new CyclicBarrier(3, () -> step());

    static void step() {
        System.arraycopy(next, 0, now, 0, SIZE);
        show();
    }

    static void show() {
        StringBuilder row = new StringBuilder();
        for (boolean alive : now) row.append(alive ? '#' : '.');
        System.out.println(row);
    }

    static boolean rule(int i) {
        boolean left = i > 0 && now[i - 1];
        boolean right = i < SIZE - 1 && now[i + 1];
        return left ^ right;
    }

    static void live(int id) throws InterruptedException, BrokenBarrierException {
        // TODO: 6 поколінь: порахувати свої 5 клітинок і чекати на бар'єрі
    }

    public static void main(String[] args) throws InterruptedException {
        now[7] = true;
        show();
        Thread[] threads = new Thread[3];
        for (int t = 0; t < 3; t++) {
            int id = t;
            threads[t] = new Thread(() -> {
                try {
                    live(id);
                } catch (InterruptedException | BrokenBarrierException e) {
                    System.out.println("зірвалося: " + e);
                }
            });
            threads[t].start();
        }
        for (Thread thread : threads) thread.join();
    }
}
```
```java solution jvm
import java.util.concurrent.BrokenBarrierException;
import java.util.concurrent.CyclicBarrier;

public class Main {
    static final int SIZE = 15;
    static final boolean[] now = new boolean[SIZE];
    static final boolean[] next = new boolean[SIZE];
    static final CyclicBarrier barrier = new CyclicBarrier(3, () -> step());

    static void step() {
        System.arraycopy(next, 0, now, 0, SIZE);
        show();
    }

    static void show() {
        StringBuilder row = new StringBuilder();
        for (boolean alive : now) row.append(alive ? '#' : '.');
        System.out.println(row);
    }

    static boolean rule(int i) {
        boolean left = i > 0 && now[i - 1];
        boolean right = i < SIZE - 1 && now[i + 1];
        return left ^ right;
    }

    static void live(int id) throws InterruptedException, BrokenBarrierException {
        for (int generation = 0; generation < 6; generation++) {
            for (int i = id * 5; i < id * 5 + 5; i++) next[i] = rule(i);
            barrier.await();
        }
    }

    public static void main(String[] args) throws InterruptedException {
        now[7] = true;
        show();
        Thread[] threads = new Thread[3];
        for (int t = 0; t < 3; t++) {
            int id = t;
            threads[t] = new Thread(() -> {
                try {
                    live(id);
                } catch (InterruptedException | BrokenBarrierException e) {
                    System.out.println("зірвалося: " + e);
                }
            });
            threads[t].start();
        }
        for (Thread thread : threads) thread.join();
    }
}
```
```output
.......#.......
......#.#......
.....#...#.....
....#.#.#.#....
...#.......#...
..#.#.....#.#..
.#...#...#...#.
```
:::

## Підсумок

- `Semaphore` роздає обмежену кількість дозволів. Він не знає власників, тож зайвий `release()` — тиха помилка.
- `CountDownLatch` одноразова: N подій, після яких двері відчинено назавжди.
- `CyclicBarrier` збирає рівних учасників крок за кроком і має спільну дію між кроками. Збій одного ламає бар'єр усім.
- `Phaser` — бар'єр зі змінним складом, `Exchanger` — обмін удвох.
- Усі вони не тільки затримують потоки, а й дають happens-before між тими, хто сигналив, і тими, хто чекав.

Сигнали ми опанували. Час подивитися на колекції, з якими кілька потоків можуть працювати водночас без жодного зовнішнього замка.
