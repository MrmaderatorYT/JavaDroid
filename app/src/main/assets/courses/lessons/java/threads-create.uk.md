# Thread, Runnable і start()

Ось програма, яку хоча б раз пише кожен, хто знайомиться з потоками. Автор хотів, щоб кухар варив каву у своєму потоці, поки `main` займається іншим:

```java run jvm
public class Main {
    static void brew() {
        System.out.println("каву варить " + Thread.currentThread().getName());
    }

    public static void main(String[] args) {
        Thread cook = new Thread(Main::brew, "кухар");
        cook.run();
        System.out.println("далі працює " + Thread.currentThread().getName());
    }
}
```
```output
каву варить main
далі працює main
```

Програма компілюється, нічого не падає, результат правильний. Тільки потоку «кухар» ніколи не існувало: усе зробив `main`. Один неправильний виклик, `run()` замість `start()`, і паралельна програма тихо стала послідовною. Щоб не потрапляти в цю пастку, треба розуміти, чим *об'єкт* `Thread` відрізняється від *потоку*.

## Об'єкт Thread — це ще не потік

Потік виконання створює операційна система: виділяє стек, заводить запис у планувальнику. `Thread` — це звичайний Java-об'єкт у купі, пульт від майбутнього потоку. Рядок `new Thread(...)` робить лише пульт. Натискає кнопку метод `start()`:

1. він просить систему створити справжній потік;
2. новий потік отримує власний порожній стек;
3. унизу цього стеку викликається `run()` нашого об'єкта;
4. а сам `start()` повертається до того, хто викликав, не чекаючи, поки `run()` закінчить чи бодай почне роботу.

Метод `run()` — це звичайний метод з інструкцією «що робити». Викликати його напряму можна, і він слухняно виконається, як будь-який інший метод: на стеку того, хто викликав.

```text
cook.run()                    cook.start()

стек main                     стек main      стек «кухар»
┌──────────┐                  ┌──────────┐   ┌──────────┐
│ brew     │                  │ main     │   │ brew     │
│ run      │                  │ (працює  │   │ run      │
│ main     │                  │  далі)   │   │          │
└──────────┘                  └──────────┘   └──────────┘
```

Виправимо програму й переконаємося:

```java run jvm
public class Main {
    static void brew() {
        System.out.println("каву варить " + Thread.currentThread().getName());
    }

    public static void main(String[] args) throws InterruptedException {
        Thread cook = new Thread(Main::brew, "кухар");
        cook.start();
        cook.join();                      // чекаємо, поки кухар закінчить
        System.out.println("далі працює " + Thread.currentThread().getName());
    }
}
```
```output
каву варить кухар
далі працює main
```

Метод `Thread.currentThread()` повертає об'єкт потоку, який *зараз виконує цей рядок*. Він найкращий друг у розслідуваннях: не вгадуйте, хто викликав метод, а спитайте.

:::quiz
Що зробить цей код?
`Thread t = new Thread(() -> System.out.print("A")); t.run(); System.out.print("B");`
- [ ] Може надрукувати і `AB`, і `BA`
- [x] Завжди надрукує `AB`
- [ ] Надрукує лише `B`, бо потік не запущено
- [ ] Кине виняток, бо `run()` не можна викликати вручну
! `run()` тут звичайний виклик методу. Він виконає лямбду в поточному потоці й повернеться, а вже тоді буде надруковано `B`. Недетермінований порядок з'явився б зі `start()`.
:::

## Три способи описати роботу

Завдання для потоку можна передати кількома шляхами. Перший, найстаріший: успадкувати `Thread` і перевизначити `run()`. Другий: реалізувати інтерфейс `Runnable` з єдиним методом `void run()` і віддати об'єкт конструктору. Третій: те саме, але лямбдою, адже `Runnable` — функціональний інтерфейс.

```java run jvm
public class Main {
    static class Greeter extends Thread {
        @Override public void run() {
            System.out.println("1: успадкування");
        }
    }

    static class Task implements Runnable {
        @Override public void run() {
            System.out.println("2: окремий клас Runnable");
        }
    }

    public static void main(String[] args) throws InterruptedException {
        Thread first = new Greeter();
        Thread second = new Thread(new Task());
        Thread third = new Thread(() -> System.out.println("3: лямбда"));

        for (Thread thread : new Thread[]{first, second, third}) {
            thread.start();
            thread.join();
        }
    }
}
```
```output
1: успадкування
2: окремий клас Runnable
3: лямбда
```

Усі три працюють, але перший спосіб майже завжди гірший. Пригадайте розмову про композицію й успадкування. `Greeter extends Thread` стверджує «вітальник *є* потоком», хоча насправді вітальник — це *завдання*, яке хтось виконає. Наслідки цілком практичні:

- клас більше не може успадкувати нічого іншого;
- завдання навіки прив'язане до окремого потоку, і віддати його до пулу потоків чи виконати на місці незручно;
- разом із `run()` ви успадковуєте кілька десятків чужих методів.

`Runnable` розділяє дві турботи: **що** робити й **хто** це робить. Одне й те саме завдання можна запустити в новому потоці, у пулі (про нього в розділі про асинхронність) або просто викликати `run()` у тесті. Тож звичка така: описуємо роботу як `Runnable`, а `Thread` не успадковуємо.

## Порядок не гарантовано

Запустімо двох лічильників і цього разу не чекатимемо між запусками:

```java run jvm
public class Main {
    static void count(String name) {
        for (int i = 1; i <= 3; i++) {
            System.out.println(name + " " + i);
        }
    }

    public static void main(String[] args) {
        new Thread(() -> count("Ліва")).start();
        new Thread(() -> count("   Права")).start();
        System.out.println("main закінчив");
    }
}
```
```output any
main закінчив
   Права 1
Ліва 1
   Права 2
Ліва 2
Ліва 3
   Права 3
```

Натисніть «Запустити» кілька разів. Швидше за все, ви побачите різні варіанти. Може статися й так, що всі десять запусків дадуть однаковий порядок, і це найпідступніше: здається, ніби він закономірний. Гарантовано лише одне: у *межах одного потоку* рядки йдуть послідовно, 1, 2, 3. Між потоками порядок вирішує планувальник, і він нікому нічого не винен.

Зверніть увагу й на `main закінчив`. Метод `main` завершився, а програма жива. JVM працює, доки є хоча б один звичайний потік (винятком є daemon-потоки, до них дійдемо за кілька уроків).

> [!WARNING]
> Не виправляйте порядок за допомогою `Thread.sleep`. «Почекаю 100 мс, він точно встигне» — це не синхронізація, а надія. На завантаженому телефоні не встигне. Чекати треба на *подію*, а не на час, і найпростіший інструмент для цього — `join`.

## join: дочекатися результату

Виклик `t.join()` зупиняє поточний потік, доки `t` не завершиться. Класична схема роботи з потоками називається «розділи та збери» (fork-join): запустити всіх, потім дочекатися всіх, потім скласти результати.

Метод `run` нічого не повертає, тому результат треба десь залишити. Дамо кожному потокові власну комірку масиву, щоб ніхто нікому не заважав:

```java run jvm
public class Main {
    public static void main(String[] args) throws InterruptedException {
        int parts = 4;
        int limit = 1_000_000;
        long[] sums = new long[parts];
        Thread[] workers = new Thread[parts];

        for (int i = 0; i < parts; i++) {
            int part = i;                         // копія для лямбди
            workers[i] = new Thread(() -> {
                int from = limit / parts * part + 1;
                int to = limit / parts * (part + 1);
                long sum = 0;
                for (int n = from; n <= to; n++) sum += n;
                sums[part] = sum;
            });
            workers[i].start();
        }
        for (Thread worker : workers) worker.join();

        long total = 0;
        for (long sum : sums) total += sum;
        System.out.println(total);
    }
}
```
```output
500000500000
```

Результат точний за будь-якого порядку виконання, бо потоки не діляться нічим змінним: кожен рахує в локальній змінній і один раз пише у свою комірку. А ще `join` дає важливу обіцянку: усе, що потік записав, після `join` *гарантовано видно* тому, хто чекав. Чому це взагалі потребує гарантії, з'ясуємо в уроці про модель пам'яті.

Є дві типові помилки. Перша ховається в циклі. Якщо написати `start(); join();` поруч, кожен наступний потік чекатиме попереднього, і паралельність зникне. Саме так ми зробили в прикладі з трьома способами, але там це було навмисно, заради порядку рядків. Друга помилка — взяти в лямбду змінну циклу напряму:

```java compile-fail
public class Main {
    public static void main(String[] args) {
        for (int i = 0; i < 3; i++) {
            new Thread(() -> System.out.println(i)).start();
        }
    }
}
```

Компілятор відмовить: `local variables referenced from a lambda expression must be final or effectively final`. Тепер причину цього правила видно наочно. Змінна `i` живе на стеку `main`, а лямбда виконається на *іншому* стеку, можливо, тоді, коли `main` уже збільшить `i` або взагалі завершиться. Тому лямбда бере копію, а копіювати дозволено лише те, що не зміниться. Рядок `int part = i;` саме й створює на кожному кроці нову незмінну змінну.

:::quiz
Програма створює чотири потоки, кожен працює одну секунду, ядер досить. У циклі записано `threads[i].start(); threads[i].join();`. Скільки триватиме цикл?
- [ ] Близько секунди, бо потоки паралельні
- [ ] Майже нуль, бо `start()` повертається одразу
- [x] Близько чотирьох секунд
- [ ] Передбачити не можна
! `start()` справді повертається одразу, але `join()` тут же спиняє `main`, доки цей потік не закінчить. Другий потік запуститься лише після першого. Щоб отримати одну секунду, спершу запускайте всіх, а `join` викликайте в окремому циклі.
:::

## Потік одноразовий

Кухар зварив каву. Хочемо ще одну, тож натискаємо кнопку вдруге:

```java run jvm throws
public class Main {
    public static void main(String[] args) throws InterruptedException {
        Thread cook = new Thread(() -> System.out.println("кава готова"));
        cook.start();
        cook.join();
        cook.start();
    }
}
```
```output
кава готова
Exception in thread "main" java.lang.IllegalThreadStateException
	at java.base/java.lang.Thread.start(Thread.java:1525)
	at Main.main(Main.java:6)
```

Потік, що завершився, перезапустити не можна: його стек уже звільнено, повертатися нікуди. `start()` дозволено викликати рівно один раз за життя об'єкта, незалежно від того, чи потік ще працює. А ось `Runnable` ніхто не обмежує, його можна передати ще одному `new Thread(task)`. Знову бачимо користь від поділу на «що» і «хто».

## Імена: подбайте про себе завтрашнього

Потік без імені отримує щось на кшталт `Thread-0`, `Thread-1`. Поки їх двоє, це терпимо. Коли у звіті про помилку написано, що впав `Thread-47`, ви пошкодуєте. Ім'я задають у конструкторі, методом `setName` або сучасним способом: будівельником, який з'явився в Java 21.

```java run jvm
public class Main {
    public static void main(String[] args) throws InterruptedException {
        Runnable hello = () -> System.out.println(
                "працює " + Thread.currentThread().getName());

        Thread plain = new Thread(hello);
        System.out.println("типове ім'я: " + plain.getName());

        Thread.Builder builder = Thread.ofPlatform().name("loader-", 1);
        for (int i = 0; i < 3; i++) {
            Thread loader = builder.start(hello);
            loader.join();
        }

        Thread later = Thread.ofPlatform().name("звіт").unstarted(hello);
        later.start();
        later.join();
    }
}
```
```output
типове ім'я: Thread-0
працює loader-1
працює loader-2
працює loader-3
працює звіт
```

`name("loader-", 1)` нумерує потоки сам. Метод `start(task)` створює й одразу запускає, а `unstarted(task)` лише створює. Слово `ofPlatform` натякає, що буває й інший різновид. Так, існують ще віртуальні потоки, їм присвячено окремий урок цього розділу.

## Коли потрібен результат: Callable

Масив комірок працює, але незручний. До того ж `Runnable.run()` не може кинути перевірюваний виняток, бо в його сигнатурі немає `throws`. Для завдань із відповіддю є інтерфейс `Callable<V>` із методом `V call() throws Exception`. Конструктор `Thread` його не приймає, зате є перехідник `FutureTask`: він водночас і `Runnable`, і конверт для майбутнього результату.

```java run jvm
public class Main {
    public static void main(String[] args) throws Exception {
        java.util.concurrent.Callable<Integer> question = () -> {
            Thread.sleep(50);                     // довго думаємо
            return 6 * 7;
        };
        var task = new java.util.concurrent.FutureTask<>(question);
        new Thread(task, "мислитель").start();

        System.out.println("питання поставлено");
        System.out.println("відповідь: " + task.get());   // тут чекаємо
    }
}
```
```output
питання поставлено
відповідь: 42
```

`get()` чекає завершення й повертає значення, а якщо `call()` кинув виняток, перекине його загорнутим в `ExecutionException`. На цій ідеї тримаються `ExecutorService` і `CompletableFuture`, до яких ми ще дійдемо. На практиці створювати потоки руками доведеться нечасто, зате тепер ви знатимете, що в тих механізмів під капотом.

> [!DEEP]
> Чому виняток із `run()` не можна спіймати в `main`, обгорнувши `start()` у `try`? Бо виняток розкручує *стек свого потоку*, а `main` на тому стеку немає. Коли він дійде до дна, спрацює обробник непійманих винятків, знайомий вам із розділу про винятки, і завершиться лише цей один потік. Решта працюватиме далі, ніби нічого й не сталося.

:::exercise Найхолодніший день частинами
Масив містить температури за 12 днів. Поділіть його між трьома потоками: перший шукає мінімум у днях 0–3, другий у 4–7, третій у 8–11. Коли всі закінчать, `main` друкує мінімум кожної частини у форматі `частина 0: -3` (по одному рядку, від 0 до 2), а потім рядок `загалом: ` і найменше з трьох значень.

Запустіть усі потоки до першого `join`, щоб вони справді працювали водночас. Друкує лише `main`.

@hint Заведіть масив `int[] mins = new int[3]` і дайте кожному потокові його комірку.
@hint Лямбда не візьме змінну циклу `i`. Скопіюйте її: `int part = i;`.
@hint Потрібні два окремі цикли: один зі `start()`, другий з `join()` і друком.

```java starter jvm
public class Main {
    public static void main(String[] args) throws InterruptedException {
        int[] days = {4, 1, -3, 2, 0, -7, 5, 3, 6, -1, -2, 8};
        int[] mins = new int[3];
        Thread[] threads = new Thread[3];

        // TODO: створіть і запустіть три потоки

        // TODO: дочекайтеся всіх і надрукуйте результати
    }
}
```
```java solution jvm
public class Main {
    public static void main(String[] args) throws InterruptedException {
        int[] days = {4, 1, -3, 2, 0, -7, 5, 3, 6, -1, -2, 8};
        int[] mins = new int[3];
        Thread[] threads = new Thread[3];

        for (int i = 0; i < 3; i++) {
            int part = i;
            threads[i] = new Thread(() -> {
                int min = days[part * 4];
                for (int d = part * 4; d < part * 4 + 4; d++) {
                    min = Math.min(min, days[d]);
                }
                mins[part] = min;
            });
            threads[i].start();
        }

        int total = Integer.MAX_VALUE;
        for (int i = 0; i < 3; i++) {
            threads[i].join();
            System.out.println("частина " + i + ": " + mins[i]);
            total = Math.min(total, mins[i]);
        }
        System.out.println("загалом: " + total);
    }
}
```
```output
частина 0: -3
частина 1: -7
частина 2: -2
загалом: -7
```
:::

## Підсумок

- `new Thread(...)` створює лише об'єкт-пульт. Справжній потік із власним стеком з'являється у `start()`.
- Прямий виклик `run()` виконує роботу в поточному потоці, без жодної паралельності.
- Роботу описуйте як `Runnable` (або `Callable`, якщо потрібна відповідь), а не успадковуйте `Thread`.
- Порядок між потоками не гарантовано. Чекайте завершення через `join`, а не через `sleep`.
- Об'єкт `Thread` одноразовий: другий `start()` кидає `IllegalThreadStateException`.
- Давайте потокам імена.

Ми вже бачили потік «до старту», «за роботою» і «після смерті». У наступному уроці простежимо весь його шлях, зокрема три різні способи нічого не робити.
