# Переривання: як ввічливо зупинити потік

Користувач запустив пошук по всіх файлах, глянув на результати й натиснув «Скасувати». Пошук іде в окремому потоці. Запустити його ми вміємо, дочекатися теж. А як зупинити?

Хочеться знайти в `Thread` метод `stop()`, і він там справді є ще з першої версії Java. Ось що він робить сьогодні:

```java run jvm throws
public class Main {
    @SuppressWarnings("removal")
    public static void main(String[] args) {
        Thread search = new Thread(() -> {
            while (true) Thread.onSpinWait();
        });
        search.setDaemon(true);
        search.start();
        search.stop();
    }
}
```
```output
Exception in thread "main" java.lang.UnsupportedOperationException
	at java.base/java.lang.Thread.stop(Thread.java:1667)
	at Main.main(Main.java:9)
```

Починаючи з Java 20 метод лише кидає виняток, а в найновіших версіях (з 26-ї) його прибрали зовсім. Мова, яка роками тримається за сумісність, свідомо зламала власний метод. Отже, причина має бути вагомою.

## Чому потік не можна вбити

Уявіть, що потік переказує гроші: зняв сотню з одного рахунку й саме збирається додати її на інший. У цю мить хтось викликає `stop()`. Раніше він кидав у потік помилку `ThreadDeath` на *будь-якій* інструкції. Стек розкручувався, замки `synchronized` відпускалися, і решта програми спокійно заходила до «кімнати», де сотня вже зникла, але ще не з'явилася.

Замки існують саме для того, щоб ніхто не бачив даних напівдорозі. `stop()` розчиняв двері посеред операції. Перехопити це як слід було неможливо, бо виняток міг прилетіти навіть усередині `finally`. З тих самих причин знешкоджено `suspend()` і `resume()`: призупинений потік засинав разом зі своїми замками, і всі довкола зависали.

Висновок: **зупинити потік безпечно може лише він сам**, бо тільки він знає, коли його дані в порядку. Ззовні можна хіба що *попросити*. Потрібні домовленість про сигнал і код, який цей сигнал поважає.

## Наївна спроба: власний прапорець

Найпростіший варіант: змінна `running`, яку перевіряють на кожному кроці.

```java run jvm
public class Main {
    static volatile boolean running = true;

    public static void main(String[] args) throws InterruptedException {
        Thread search = new Thread(() -> {
            long checked = 0;
            while (running) checked++;    // перевіряємо файл за файлом
            System.out.println("помітив прапорець, закінчую");
        });
        search.start();
        Thread.sleep(50);
        running = false;
        search.join();
        System.out.println("main дочекався");
    }
}
```
```output
помітив прапорець, закінчую
main дочекався
```

Слово `volatile` тут обов'язкове: без нього потік має право ніколи не помітити зміни. Чому так, з'ясуємо в уроці про `volatile`, а поки прийміть на віру.

Спосіб робочий, але з дірою. Нехай між перевірками потік спить:

```java
while (running) {
    checkMail();
    Thread.sleep(600_000);    // десять хвилин
}
```

Ви ставите `running = false`, а потік дізнається про це через десять хвилин. Сплячий прапорців не читає. Потрібен сигнал, який ще й *будить*. Саме такий у кожен потік вбудовано від народження.

## interrupt(): прапорець, що вміє будити

Кожен потік має **прапорець переривання** (interrupt status), логічне значення, спершу `false`. Навколо нього побудовано три методи з прикро схожими назвами:

| Метод | Що робить |
|---|---|
| `t.interrupt()` | піднімає прапорець потоку `t` і будить його, якщо він спить чи чекає |
| `t.isInterrupted()` | читає прапорець, нічого не змінює |
| `Thread.interrupted()` | читає прапорець *поточного* потоку й одразу **скидає** |

Якщо потік рахує, `interrupt()` не заважає йому зовсім, лише піднімає прапорець. Потік сам має поглядати на нього в зручних місцях:

```java run jvm
Thread counter = new Thread(() -> {
    long steps = 0;
    while (!Thread.currentThread().isInterrupted()) {
        steps++;                       // шматочок корисної роботи
    }
    System.out.println("попросили зупинитися, прибираю за собою");
});
counter.start();
Thread.sleep(50);
counter.interrupt();
counter.join();
System.out.println("готово");
```
```output
попросили зупинитися, прибираю за собою
готово
```

Якщо ж забрати перевірку з умови циклу, `interrupt()` не дасть нічого, і потік працюватиме вічно. Переривання — це прохання, а не наказ.

Коли ж потік спить, він сам прапорця не прочитає. Тому `sleep`, `join`, `wait`, а також більшість методів `java.util.concurrent`, які чекають, реагують інакше. Вони негайно прокидаються й кидають перевірюваний **`InterruptedException`**. Тепер зрозуміло, навіщо компілятор весь цей час змушував нас писати `throws InterruptedException`: кожен такий метод попереджає, що його чекання можуть обірвати.

```java run jvm
Thread sleeper = new Thread(() -> {
    try {
        Thread.sleep(60_000);
        System.out.println("виспався");
    } catch (InterruptedException e) {
        System.out.println("розбудили: " + e.getMessage());
        System.out.println("прапорець: "
                + Thread.currentThread().isInterrupted());
    }
});
sleeper.start();
Thread.sleep(50);
sleeper.interrupt();
sleeper.join();
```
```output
розбудили: sleep interrupted
прапорець: false
```

Хвилина сну закінчилася за 50 мс. Але погляньте на другий рядок: прапорець **уже скинуто**. Метод, який кидає `InterruptedException`, спершу опускає прапорець. Логіка така: сигнал тепер подорожує винятком, і зберігати його у двох місцях не треба. З цієї дрібниці виростає найпоширеніша помилка на всю тему.

:::quiz
Потік заснув у `sleep`, його перервали, він увійшов у `catch (InterruptedException e)`. Що там поверне `Thread.currentThread().isInterrupted()`?
- [ ] `true`, адже потік щойно перервали
- [ ] Залежить від того, чи встиг потік заснути
- [x] `false`, бо прапорець скинуто перед киданням винятку
- [ ] `true`, але лише за першого виклику
! Усі стандартні методи, що кидають `InterruptedException`, спершу скидають прапорець. «Лише за першого виклику» нагадує статичний `Thread.interrupted()`, який справді скидає прапорець під час читання.
:::

## Проковтнуте прохання

Скільки разів ви бачили таке? Компілятор вимагає обробити виняток, програміст хоче, щоб той відчепився:

```java run jvm
Thread worker = new Thread(() -> {
    int round = 0;
    while (!Thread.currentThread().isInterrupted() && round < 3) {
        round++;
        try {
            Thread.sleep(200);
        } catch (InterruptedException e) {
            // нічого не робимо (тут і ховається помилка)
        }
    }
    System.out.println("кіл зроблено: " + round);
});
worker.start();
while (worker.getState() != Thread.State.TIMED_WAITING) {
    Thread.sleep(1);                 // чекаємо, доки засне
}
worker.interrupt();
worker.join();
```
```output
кіл зроблено: 3
```

Ми перервали потік на першому ж колі, умова циклу чесно перевіряє прапорець, а потік однаково відпрацював усі три кола (без обмеження `round < 3` не спинився б узагалі). Сигнал прийшов під час сну, `sleep` скинув прапорець і кинув виняток, порожній `catch` його проковтнув. Прохання зникло без сліду.

Правильних реакцій дві, і вибір між ними простий.

**1. Прокинути далі.** Якщо ваш метод сам робить щось тривале, хай так і скаже в сигнатурі. Це найкращий варіант, бо рішення ухвалить той, хто знає більше:

```java
void waitForMail() throws InterruptedException {
    while (mailbox.isEmpty()) Thread.sleep(100);
}
```

**2. Відновити прапорець.** Усередині `Runnable.run()` прокинути перевірюваний виняток не можна. Тоді піднімаємо прапорець назад, щоб код вище теж дізнався:

```java
try {
    Thread.sleep(40);
} catch (InterruptedException e) {
    Thread.currentThread().interrupt();   // відновили сигнал
    return;                               // і закінчуємо роботу
}
```

Навіщо відновлювати, якщо далі `return`? Бо ваш `run()` могли викликати з чужого циклу, наприклад із пулу потоків, і той цикл теж хоче знати, що просили зупинитися. Проковтнути виняток мовчки можна лише в одному випадку: коли ви самі власник потоку й точно знаєте, що після цього `catch` потік завершиться.

> [!WARNING]
> Відновлений прапорець діє одразу. Якщо після `Thread.currentThread().interrupt()` *не вийти* з циклу, наступний `sleep` побачить піднятий прапорець, миттєво кине виняток, не поспавши ані мілісекунди, і цикл закрутиться на повну потужність процесора. Тому відновлення й вихід ідуть у парі.

## Зразковий робочий потік

Зберімо все докупи. Потік обробляє завдання з паузами, реагує на переривання і в роботі, і вві сні, та завжди прибирає за собою:

```java run jvm
public class Main {
    static class Backup implements Runnable {
        @Override public void run() {
            System.out.println("відкрив архів");
            int saved = 0;
            try {
                while (!Thread.currentThread().isInterrupted()) {
                    saved++;                  // зберегли ще один файл
                    Thread.sleep(20);         // перепочинок для диска
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                System.out.println("збережено хоч один: " + (saved > 0));
                System.out.println("закрив архів");
            }
        }
    }

    public static void main(String[] args) throws InterruptedException {
        Thread backup = new Thread(new Backup(), "backup");
        backup.start();
        while (backup.getState() != Thread.State.TIMED_WAITING) {
            Thread.sleep(1);                  // хай збереже бодай один
        }
        backup.interrupt();
        backup.join(2000);
        System.out.println("живий: " + backup.isAlive());
    }
}
```
```output
відкрив архів
збережено хоч один: true
закрив архів
живий: false
```

Блок `try` охоплює *весь* цикл, а не лише `sleep`, тому виняток сам виводить нас назовні. Прибирання лежить у `finally` і виконається за будь-якого сценарію. А `main` після `interrupt()` робить `join` із лімітом: попросити зупинитися й дочекатися зупинки — це дві різні дії.

Як часто перевіряти прапорець у довгих обчисленнях? Сама перевірка дешева, але в найгарячішому циклі її можна робити раз на кілька тисяч кроків. Орієнтуйтеся на людину: реакція в межах десятої частки секунди здається миттєвою.

:::quiz
Метод бібліотеки ловить `InterruptedException` і не може додати його до `throws`. Що йому зробити, щоб не нашкодити?
- [x] Викликати `Thread.currentThread().interrupt()` і якнайшвидше закінчити роботу
- [ ] Викликати `Thread.interrupted()`, щоб прапорець став коректним
- [ ] Повторити `sleep`, щоб дочекатися запланованого часу
- [ ] Записати виняток у журнал: цього досить, адже подію збережено
! Прапорець уже скинуто, тож треба його підняти, і тоді код вище побачить прохання. `Thread.interrupted()` робить протилежне, скидає. Журнал корисний людині, але програма вище однаково нічого не дізнається й не зупиниться.
:::

## Коли переривання не чути

Не всі чекання реагують на `interrupt()`. Є три важливі винятки.

**Черга до `synchronized`.** Потік у стані `BLOCKED` підніме прапорець, але стояти не перестане. Якщо потрібне чекання замка з можливістю скасування, беріть `ReentrantLock` і його `lockInterruptibly()`, до нього дійдемо в розділі про `java.util.concurrent`.

**Класичне введення-виведення.** Платформний потік, який застряг у `InputStream.read()` на сокеті або в `ServerSocket.accept()`, теж не прокинеться. Він пішов у нативний код (пам'ятаєте загадковий `RUNNABLE`?), і прапорець там ніхто не читає. Випробуваний прийом: *закрити сам сокет* з іншого потоку. Тоді завислий виклик упаде із `SocketException`.

```java run jvm
public class Main {
    public static void main(String[] args) throws Exception {
        var loopback = java.net.InetAddress.getLoopbackAddress();
        var server = new java.net.ServerSocket(0, 1, loopback);

        Thread acceptor = new Thread(() -> {
            try {
                server.accept();
            } catch (java.net.SocketException e) {
                System.out.println("прокинувся: сокет закрито");
            } catch (java.io.IOException e) {
                System.out.println("інша біда: " + e);
            }
        });
        acceptor.start();
        Thread.sleep(50);

        acceptor.interrupt();
        acceptor.join(150);
        System.out.println("interrupt допоміг: " + !acceptor.isAlive());

        server.close();
        acceptor.join();
        System.out.println("close допоміг: " + !acceptor.isAlive());
    }
}
```
```output
interrupt допоміг: false
прокинувся: сокет закрито
close допоміг: true
```

**Канали NIO.** Тут навпаки, реакція різкіша, ніж хочеться. Канали, що реалізують `InterruptibleChannel` (`SocketChannel`, `FileChannel`), під час переривання не лише прокидаються, а й *закриваються* з `ClosedByInterruptException`. Якщо файл спільний для кількох потоків, перерваний зачинить його всім.

> [!DEEP]
> Чому б просто не лишити `volatile`-прапорець і не забути про `interrupt`? Прапорець добрий, коли потік ніколи не засинає або коли зупиняти треба об'єкт, а не потік. Проте стандартні класи нічого про ваш `running` не знають, а мову переривань розуміють усі: `BlockingQueue.take()`, `Future.get()`, `CountDownLatch.await()`. Скажімо, `ExecutorService.shutdownNow()` зупиняє завдання саме через `interrupt()`. Завдання, яке ігнорує переривання, він зупинити не зможе. Нерідко обидва способи поєднують: виставляють `running = false`, щоб позначити намір, і викликають `interrupt()`, щоб розбудити.

:::exercise Скасований пошук
Потік шукає число в «повільному» сховищі: перевірка одного елемента займає 20 мс. Допишіть `run()` класу `Search`:

- перебирайте `index` від 0, доки не перервуть, і на кожному кроці робіть `Thread.sleep(20)`;
- коли потік перервали, надрукуйте `скасовано`, відновіть прапорець і закінчіть роботу;
- за будь-якого завершення останнім надрукуйте `сховище закрито`.

`main` перериває пошук, чекає його й друкує, чи лишився прапорець піднятим на момент виходу (його записує обгортка навколо вашого `run`).

@hint `try` має охопити весь цикл: `try { for (...) Thread.sleep(20); } catch (...) { } finally { }`.
@hint Відновлення: `Thread.currentThread().interrupt();` у блоці `catch`.

```java starter jvm
public class Main {
    static class Search implements Runnable {
        @Override public void run() {
            // TODO: нескінченний пошук, що чемно реагує на переривання
        }
    }

    public static void main(String[] args) throws InterruptedException {
        boolean[] flag = new boolean[1];
        Thread thread = new Thread(() -> {
            new Search().run();
            flag[0] = Thread.currentThread().isInterrupted();
        });
        thread.setDaemon(true);
        thread.start();
        Thread.sleep(100);
        thread.interrupt();
        thread.join(1000);
        System.out.println("завершився: " + !thread.isAlive());
        System.out.println("прапорець зберігся: " + flag[0]);
    }
}
```
```java solution jvm
public class Main {
    static class Search implements Runnable {
        @Override public void run() {
            try {
                for (int index = 0; ; index++) {
                    Thread.sleep(20);       // перевіряємо елемент index
                }
            } catch (InterruptedException e) {
                System.out.println("скасовано");
                Thread.currentThread().interrupt();
            } finally {
                System.out.println("сховище закрито");
            }
        }
    }

    public static void main(String[] args) throws InterruptedException {
        boolean[] flag = new boolean[1];
        Thread thread = new Thread(() -> {
            new Search().run();
            flag[0] = Thread.currentThread().isInterrupted();
        });
        thread.setDaemon(true);
        thread.start();
        Thread.sleep(100);
        thread.interrupt();
        thread.join(1000);
        System.out.println("завершився: " + !thread.isAlive());
        System.out.println("прапорець зберігся: " + flag[0]);
    }
}
```
```output
скасовано
сховище закрито
завершився: true
прапорець зберігся: true
```
:::

## Підсумок

- Силоміць зупинити потік безпечно не можна: `stop()` лишав дані напівзробленими, тому його знешкоджено.
- `interrupt()` піднімає прапорець і будить потік, якщо той спить або чекає. Решта — справа самого потоку.
- `InterruptedException` прилітає вже зі скинутим прапорцем. Прокиньте виняток далі або відновіть прапорець і вийдіть.
- Порожній `catch (InterruptedException e)` робить потік незупинним.
- Замки `synchronized` і класичні сокети на переривання не реагують. Сокет рятує закриття.

Зупиняти вміємо. А чи завжди треба? Деякі потоки мають право просто зникнути разом із програмою, інші зберігають власні «кишені» з даними. Про різновиди потоків наступний урок.
