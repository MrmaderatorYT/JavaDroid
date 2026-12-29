# Життєвий цикл потоку

Застосунок завис. Процесор вільний, акумулятор холодний, помилок немає, а на екрані вічне «Завантаження…». Де шукати? Для послідовної програми відповідь очевидна: дивимося, на якому рядку вона стоїть. Але тепер у нас сорок потоків, і кожен «стоїть» по-своєму. Один спить за власним бажанням, другий чекає на товариша, третій б'ється в зачинені двері.

Java вміє чесно сказати, чим зайнятий кожен потік. Для цього є шість станів у переліку `Thread.State`. Навчившись їх читати, ви розв'язуватимете такі загадки за хвилину, а не за вечір.

## Карта станів

```text
            ┌───────┐
            │  NEW  │   об'єкт є, потоку ще немає
            └───┬───┘
                │ start()
                ▼
          ┌──────────┐       кінець run()   ┌────────────┐
          │ RUNNABLE │─────────────────────▶│ TERMINATED │
          └──────────┘                      └────────────┘
           ▲ │  ▲ │  ▲ │
           │ │  │ │  │ └─ sleep(ms), join(ms), wait(ms)
           │ │  │ │  └──────────────────▶ TIMED_WAITING
           │ │  │ └─ join(), wait(), park()
           │ │  └─────────────────────▶ WAITING
           │ └─ зайнятий замок synchronized
           └────────────────────────▶ BLOCKED
```

| Стан | Що відбувається |
|---|---|
| `NEW` | `start()` ще не викликали |
| `RUNNABLE` | працює або готовий працювати, щойно дадуть ядро |
| `BLOCKED` | стоїть перед блоком `synchronized`, який зайняв інший |
| `WAITING` | чекає на дію іншого потоку без обмеження часу |
| `TIMED_WAITING` | те саме, але з будильником |
| `TERMINATED` | `run()` завершився, нормально чи винятком |

Назад дороги з `TERMINATED` немає, як немає її й до `NEW`. А от між `RUNNABLE` і трьома станами очікування потік може ходити мільйони разів.

Крайні стани побачити легко:

```java run jvm
Thread thread = new Thread(() -> {
    Thread self = Thread.currentThread();
    System.out.println("усередині run: " + self.getState());
});
System.out.println("до start:      " + thread.getState());
thread.start();
thread.join();
System.out.println("після join:    " + thread.getState());
System.out.println("живий? " + thread.isAlive());
```
```output
до start:      NEW
усередині run: RUNNABLE
після join:    TERMINATED
живий? false
```

Коли потік питає про власний стан, відповідь завжди `RUNNABLE`. Хто спить, той запитань не ставить. Метод `isAlive()` повертає `true` у всіх станах, крім `NEW` і `TERMINATED`.

## Три способи не працювати

Щоб побачити стани очікування, потрібен сторонній спостерігач. Зробимо помічника `await`, який раз на мілісекунду дивиться на потік, доки той не дійде до потрібного стану. Тоді результат не залежатиме від швидкості телефона.

```java run jvm
public class Main {
    static final Object door = new Object();

    static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    static void await(Thread thread, Thread.State state) {
        while (thread.getState() != state) sleep(1);
        System.out.println(thread.getName() + ": " + thread.getState());
    }

    public static void main(String[] args) throws InterruptedException {
        Thread sleeper = new Thread(() -> sleep(60_000), "сплюх");

        Thread waiter = new Thread(() -> {
            try {
                sleeper.join();              // чекає без обмеження часу
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }, "товариш");

        Thread visitor = new Thread(() -> {
            synchronized (door) { }          // хоче зайти в кімнату
        }, "гість");

        sleeper.setDaemon(true);             // ці двоє не втримають
        waiter.setDaemon(true);              // програму від завершення
        synchronized (door) {                // main зачинився зсередини
            sleeper.start();
            waiter.start();
            visitor.start();
            await(sleeper, Thread.State.TIMED_WAITING);
            await(waiter, Thread.State.WAITING);
            await(visitor, Thread.State.BLOCKED);
        }                                    // main вийшов, двері вільні
        visitor.join();
        System.out.println("гість зайшов і вийшов");
    }
}
```
```output
сплюх: TIMED_WAITING
товариш: WAITING
гість: BLOCKED
гість зайшов і вийшов
```

Блок `synchronized (door)` ми докладно розглянемо в наступному розділі. Поки уявіть кімнату з одним ключем: доки `main` усередині, гість стоїть за дверима. А сплюх і товариш — потоки-демони (daemon), яких JVM не чекає: програма закінчиться, хоч сплюх міг би спати ще хвилину. Про демонів буде окремий урок.

Чому станів очікування аж три, адже потік однаково нічого не робить? Бо різниться *причина*, а отже, і діагноз:

- `TIMED_WAITING` прокинеться сам, турбуватися рано;
- `WAITING` прокинеться, лише коли інший потік щось зробить. Якщо не зробить ніколи, це зависання;
- `BLOCKED` означає конкуренцію за замок. Один такий потік — дрібниця, двадцять — вузьке місце програми.

> [!NOTE]
> `BLOCKED` стосується лише замків `synchronized`. Потік, що чекає на `ReentrantLock` або інший інструмент із `java.util.concurrent`, буде у `WAITING` чи `TIMED_WAITING`, бо ці інструменти всередині користуються методом `LockSupport.park()`. Тож шукати боротьбу за замки лише за словом `BLOCKED` недостатньо.

:::quiz
Потік виконує `Thread.sleep(5000)`, перебуваючи всередині `synchronized (door)`. Інший потік намагається увійти в `synchronized (door)`. У яких вони станах?
- [ ] Обидва `TIMED_WAITING`
- [ ] Перший `TIMED_WAITING`, другий `RUNNABLE`: сон відпускає замок
- [x] Перший `TIMED_WAITING`, другий `BLOCKED`
- [ ] Перший `BLOCKED`, другий `WAITING`
! `sleep` не відпускає замків: потік засинає з ключем у кишені. Другий п'ять секунд стоятиме перед дверима у стані `BLOCKED`. Саме тому спати всередині `synchronized` — погана ідея.
:::

## RUNNABLE каже не всю правду

Назва `RUNNABLE` не означає «зараз на ядрі». JVM не розрізняє «працює» і «стоїть у черзі до ядра», бо це знає лише планувальник операційної системи. Ба більше, `RUNNABLE` має й потік, який застряг у системному виклику. Ось сервер, до якого ніхто ніколи не підключиться:

```java run jvm
public class Main {
    public static void main(String[] args) throws Exception {
        var loopback = java.net.InetAddress.getLoopbackAddress();
        try (var server = new java.net.ServerSocket(0, 1, loopback)) {
            Thread acceptor = new Thread(() -> {
                try {
                    server.accept();             // чекає на клієнта
                } catch (java.io.IOException e) {
                    System.out.println("сокет закрито");
                }
            });
            acceptor.start();
            Thread.sleep(200);
            System.out.println("чекає на клієнта: " + acceptor.getState());
            server.close();
            acceptor.join();
        }
    }
}
```
```output
чекає на клієнта: RUNNABLE
сокет закрито
```

Потік не робить нічого, процесорного часу не витрачає, а Java каже «готовий працювати». Для JVM він пішов у нативний код, і що там коїться, їй невідомо. Запам'ятайте це на майбутнє: у дампі потоків `RUNNABLE` із `accept` або `read` у верхньому рядку означає очікування мережі, а не напружену працю.

## sleep, yield, join: хто чого чекає

**`Thread.sleep(ms)`** приспає *поточний* потік. Метод статичний, і це джерело кумедної помилки: виклик `worker.sleep(1000)` компілюється, але спить не `worker`, а той, хто написав цей рядок. Час вказує нижню межу: потік прокинеться *не раніше*, а наскільки пізніше, залежить від таймера системи та вільного ядра.

```java run jvm
for (int millis : new int[]{1, 10, 50}) {
    long start = System.nanoTime();
    Thread.sleep(millis);
    double real = (System.nanoTime() - start) / 1e6;
    System.out.printf(Locale.ROOT, "просили %d, спали %.2f мс%n",
            millis, real);
}
```
```output any
просили 1, спали 1.27 мс
просили 10, спали 11.41 мс
просили 50, спали 51.06 мс
```

**`Thread.yield()`** — ввічливий натяк планувальникові: «я не проти поступитися ядром». Планувальник має право його проігнорувати, тож покладатися на `yield` у логіці програми не можна. У прикладному коді він майже не трапляється.

**`t.join(ms)`** чекає завершення, але не довше за вказаний час. Тут теж є пастка: метод нічого не повертає. Він закінчився, бо потік завершився чи бо вийшов час? Доведеться спитати окремо, через `isAlive()`. У Java 19 з'явився зручніший варіант: `join(Duration)` повертає `boolean`.

```java run jvm
Thread slow = new Thread(() -> {
    try {
        Thread.sleep(60_000);
    } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
    }
});
slow.setDaemon(true);
slow.start();

slow.join(20);                       // дочекалися чи ні? невідомо
System.out.println("ще живий: " + slow.isAlive());

boolean finished = slow.join(Duration.ofMillis(20));
System.out.println("повільний завершився: " + finished);

Thread quick = new Thread(() -> { });
quick.start();
finished = quick.join(Duration.ofSeconds(5));
System.out.println("швидкий завершився: " + finished);
```
```output
ще живий: true
повільний завершився: false
швидкий завершився: true
```

> [!WARNING]
> `join(0)` означає не «не чекати», а «чекати вічно». Якщо ви рахуєте залишок часу відніманням і він випадково став нулем, програма може зависнути. Перевіряйте, що залишок більший за нуль. Варіант із `Duration` цієї пастки не має: за нульової тривалості він повертається одразу.

:::quiz
`main` викликає `worker.sleep(1000)`, де `worker` — запущений потік, що саме рахує. Що станеться?
- [ ] `worker` призупиниться на секунду
- [x] На секунду засне `main`
- [ ] Буде `IllegalThreadStateException`, бо чужий потік приспати не можна
- [ ] Не скомпілюється, бо метод статичний
! Статичний метод можна викликати через змінну (компілятор хіба що попередить), але об'єкт при цьому ігнорується. `sleep` завжди діє на поточний потік. Приспати чужий потік у Java справді не можна, для цього немає методу.
:::

## Дамп потоків: рентген завислої програми

Тепер повернімося до застосунку, що завис. **Дамп потоків** (thread dump) — це знімок: усі потоки JVM, їхні стани та стеки викликів у цю мить. На комп'ютері його знімають інструментами з JDK, знаючи номер процесу:

```text
jps                       список процесів Java
jstack 12345              дамп потоків процесу 12345
jcmd 12345 Thread.print   те саме, сучасніший спосіб
```

У терміналі Linux і macOS спрацює ще й `Ctrl+\`, а у Windows `Ctrl+Break`: JVM надрукує дамп і продовжить працювати. Один запис у ньому виглядає приблизно так:

```text
"гість" #24 prio=5 os_prio=31 tid=0x... nid=0x...
        waiting for monitor entry
   java.lang.Thread.State: BLOCKED (on object monitor)
    at Main.lambda$main$2(Main.java:29)
    - waiting to lock <0x70fe1a2b8> (a java.lang.Object)
    at java.lang.Thread.run(Thread.java:1583)
```

Читають його знизу вгору, як будь-яке трасування. Потік `гість` дійшов до 29-го рядка й чекає замок за адресою `0x...a2b8`. Далі шукаємо в дампі рядок `- locked <0x...a2b8>`: чий він, той і тримає ключ. Тут виразно видно, навіщо ми давали потокам імена.

Програма може зняти дамп і сама себе. Саме так працюють вбудовані сторожі, що помічають зависання й записують стеки в журнал:

```java run jvm
public class Main {
    public static void main(String[] args) throws InterruptedException {
        Thread stuck = new Thread(() -> {
            try {
                Thread.sleep(60_000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }, "підозрілий");
        stuck.setDaemon(true);
        stuck.start();
        while (stuck.getState() != Thread.State.TIMED_WAITING) {
            Thread.sleep(1);
        }

        Thread.getAllStackTraces().forEach((thread, frames) -> {
            System.out.println(thread.getName() + " " + thread.getState());
            for (int i = 0; i < Math.min(2, frames.length); i++) {
                System.out.println("    " + frames[i]);
            }
        });
    }
}
```
```output any
Signal Dispatcher RUNNABLE
Reference Handler RUNNABLE
    java.base@21.0.1/java.lang.ref.Reference.waitForReferencePendingList(Native Method)
    java.base@21.0.1/java.lang.ref.Reference.processPendingReferences(Reference.java:246)
підозрілий TIMED_WAITING
    java.base@21.0.1/java.lang.Thread.sleep0(Native Method)
    java.base@21.0.1/java.lang.Thread.sleep(Thread.java:509)
Finalizer WAITING
    java.base@21.0.1/java.lang.Object.wait0(Native Method)
    java.base@21.0.1/java.lang.Object.wait(Object.java:366)
main RUNNABLE
    java.base@21.0.1/java.lang.Thread.dumpThreads(Native Method)
    java.base@21.0.1/java.lang.Thread.getAllStackTraces(Thread.java:2521)
```

Ми створили один потік, а їх у списку помітно більше. Решту запустила сама JVM для власних потреб, і в уроці про види потоків ми з ними познайомимося.

> [!TIP]
> Один дамп — це фотографія, а зависання — це фільм. Зніміть два-три дампи з проміжком у кілька секунд. Якщо потік щоразу на тому самому рядку, він застряг. Якщо стеки різні, програма жива, тільки повільна.

> [!DEEP]
> Стан, який повертає `getState()`, застаріває в ту саму мить, коли ви його отримали: потік міг уже прокинутися. Тому Javadoc прямо каже, що метод призначено для спостереження за системою, а не для узгодження потоків. Код на зразок «якщо стан `WAITING`, то розбудити» майже напевно містить помилку. У нашому прикладі `await` безпечний лише тому, що потрібний стан тримається довго: сплюх спить цілу хвилину, товариш чекає на нього, а гостя не пускає сам `main`.

:::exercise Спільний ліміт часу
Є масив потоків, і на них *усіх разом* відведено `limit` мілісекунд. Допишіть метод `joinAll`: він чекає потоки по черзі, але сумарно не довше за ліміт, і повертає кількість тих, що завершилися.

Наївне рішення `for (Thread t : threads) t.join(limit)` погане: якщо завислих потоків три, воно чекатиме потрійний ліміт. Потрібно завести спільний *кінцевий момент* і щоразу чекати лише залишок. `main` перевірить і кількість, і загальний час, його змінювати не треба.

@hint Кінцевий момент: `long deadline = System.nanoTime() + limit * 1_000_000;`
@hint Залишок у мілісекундах: `(deadline - System.nanoTime()) / 1_000_000`. Викликайте `join(left)` лише за `left > 0`, адже `join(0)` чекає вічно.
@hint Чи потік завершився, покаже `!thread.isAlive()`.

```java starter jvm
public class Main {
    static int joinAll(Thread[] threads, long limit)
            throws InterruptedException {
        return 0;   // TODO
    }

    static Thread sleeper(long millis) {
        Thread thread = new Thread(() -> {
            try {
                Thread.sleep(millis);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        thread.setDaemon(true);      // не втримає програму від завершення
        thread.start();
        return thread;
    }

    public static void main(String[] args) throws InterruptedException {
        Thread[] threads = {sleeper(9000), sleeper(20), sleeper(9000),
                sleeper(40), sleeper(9000)};
        long start = System.nanoTime();
        int finished = joinAll(threads, 400);
        long spent = (System.nanoTime() - start) / 1_000_000;

        System.out.println("завершилися: " + finished);
        System.out.println("чекали: " + (spent >= 390));
        System.out.println("у межах ліміту: " + (spent < 1100));
    }
}
```
```java solution jvm
public class Main {
    static int joinAll(Thread[] threads, long limit)
            throws InterruptedException {
        long deadline = System.nanoTime() + limit * 1_000_000;
        int finished = 0;
        for (Thread thread : threads) {
            long left = (deadline - System.nanoTime()) / 1_000_000;
            if (left > 0) thread.join(left);
            if (!thread.isAlive()) finished++;
        }
        return finished;
    }

    static Thread sleeper(long millis) {
        Thread thread = new Thread(() -> {
            try {
                Thread.sleep(millis);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        thread.setDaemon(true);      // не втримає програму від завершення
        thread.start();
        return thread;
    }

    public static void main(String[] args) throws InterruptedException {
        Thread[] threads = {sleeper(9000), sleeper(20), sleeper(9000),
                sleeper(40), sleeper(9000)};
        long start = System.nanoTime();
        int finished = joinAll(threads, 400);
        long spent = (System.nanoTime() - start) / 1_000_000;

        System.out.println("завершилися: " + finished);
        System.out.println("чекали: " + (spent >= 390));
        System.out.println("у межах ліміту: " + (spent < 1100));
    }
}
```
```output
завершилися: 2
чекали: true
у межах ліміту: true
```
:::

## Підсумок

- Потік проходить шлях `NEW` → `RUNNABLE` → `TERMINATED`, а дорогою може заходити в `BLOCKED`, `WAITING` і `TIMED_WAITING`.
- `BLOCKED` — черга до замка `synchronized`, `WAITING` — чекання на іншого, `TIMED_WAITING` — чекання з будильником.
- `RUNNABLE` означає «готовий» і охоплює навіть блокувальне читання з мережі.
- `sleep` приспає лише поточний потік, гарантує тільки нижню межу часу й не відпускає замків.
- `join(ms)` не каже, чи дочекався: перевіряйте `isAlive()` або беріть `join(Duration)`.
- Дамп потоків показує, хто де стоїть і на що чекає.

У нашій карті бракує одного переходу. Що робити, коли потік спить, а його робота вже нікому не потрібна? Штовхнути його можна, але ввічливо, і про це наступний урок.
