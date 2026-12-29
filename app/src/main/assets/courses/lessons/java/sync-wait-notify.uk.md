# wait, notify та умовне очікування

Пекар випікає пиріжки, покупці їх забирають. Полиця одна й невелика: коли вона порожня, покупець чекає, коли повна — чекає пекар. Як покупцеві чекати?

Першу спробу ви вже бачили: дивитися на полицю в циклі, доки щось з'явиться. Це **активне очікування** (busy waiting), і воно спалює ядро й акумулятор лише на те, щоб тисячу разів за мілісекунду переконатися, що нічого не змінилося. Друга спроба: між поглядами спати. Тоді треба вгадати паузу. Коротка марнує процесор, довга затримує покупця.

Обидві спроби хибують на одне: покупець *питає*, хоча міг би попросити, щоб його *покликали*. Замок `synchronized` тут не допоможе. Він уміє чекати, доки звільниться кімната, але не вміє чекати, доки *в кімнаті щось зміниться*.

## Кімната очікування

У кожного монітора, крім ключа, є ще **множина очікування** (wait set): кімнатка, де потоки сплять, доки їх не покличуть. Керують нею три методи класу `Object`:

- `wait()` — віддати монітор, заснути в кімнатці, а після пробудження *знову взяти монітор* і повернутися;
- `notify()` — розбудити одного, кого саме, не визначено;
- `notifyAll()` — розбудити всіх.

```text
                      монітор об'єкта
 нові потоки     ┌───────────────────────┐
 ──────────────▶ │  у кімнаті один потік │
 черга (BLOCKED) └──────┬─────────▲──────┘
        ▲               │ wait()  │ узяв ключ знову
        │               ▼         │
        │        ┌────────────────┴──────┐
        │        │ множина очікування    │
        └────────│ (WAITING)             │
        notify() └───────────────────────┘
```

Найважливіше слово тут «віддати». `Thread.sleep` засинає з ключем у кишені, а `wait` ключ повертає. Якби він цього не робив, пекар ніколи не зміг би зайти й покласти пиріжок. Причому віддає він монітор і засинає *однією неподільною дією*, і зараз побачимо, чому це так важливо.

Викликати ці методи можна, лише тримаючи монітор того самого об'єкта. Інакше буде виняток:

```java run jvm throws
public class Main {
    public static void main(String[] args) {
        Object shelf = new Object();
        shelf.notify();
    }
}
```
```output
Exception in thread "main" java.lang.IllegalMonitorStateException: current thread is not owner
	at java.base/java.lang.Object.notify(Native Method)
	at Main.main(Main.java:4)
```

Чому така суворість? Уявіть, що `wait` можна викликати без замка. Покупець дивиться: полиця порожня. Він вирішує заснути, але *ще не заснув*. Саме тут пекар кладе пиріжок і кличе: «Готово!». Ніхто не спить, поклик пролетів повз. Покупець засинає, і вже назавжди. Це **втрачений сигнал** (lost wakeup). Замок закриває щілину: перевірка полиці та засинання стають однією секцією, і пекар не може вклинитися між ними.

## Сигнал не зберігається

Втратити сигнал можна й із замком, якщо неправильно мислити про `notify`. Він не лишає записки. Якщо в кімнатці порожньо, поклик зникає без сліду:

```java run jvm
public class Main {
    static final Object bell = new Object();
    static boolean ready = false;

    public static void main(String[] args) throws InterruptedException {
        synchronized (bell) {
            ready = true;
            bell.notifyAll();              // ще ніхто не чекає
        }

        long start = System.nanoTime();
        synchronized (bell) {
            bell.wait(150);                // чекаємо просто так
        }
        long waited = (System.nanoTime() - start) / 1_000_000;
        System.out.println("без умови: проспав увесь час: "
                + (waited >= 140));

        synchronized (bell) {
            while (!ready) bell.wait();    // чекаємо на УМОВУ
            System.out.println("з умовою: чекати не довелося");
        }
    }
}
```
```output
без умови: проспав увесь час: true
з умовою: чекати не довелося
```

Звідси головне правило уроку. **Чекають не на сигнал, а на умову.** Умова — це звичайні дані під замком: `ready`, розмір черги, кількість пиріжків. Дані нікуди не зникають, хоч скільки разів їх перевіряй. А `notify` лише каже: «щось змінилося, перевір ще раз».

## Чому while, а не if

Тож форма очікування завжди однакова:

```java
synchronized (lock) {
    while (!умова) {
        lock.wait();
    }
    // тут умова правдива і ми тримаємо замок
}
```

Початківці часто пишуть `if`: мовляв, розбудили, отже умова виконана. Перевіримо. На порожню полицю чекають двоє покупців, пекар приносить *один* пиріжок і кличе всіх:

```java run jvm
public class Main {
    static final Object shelf = new Object();
    static int pies = 0;

    static void buyWithIf(String who) {
        synchronized (shelf) {
            try {
                if (pies == 0) shelf.wait();        // помилка: if
                pies--;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    public static void main(String[] args) throws InterruptedException {
        Thread olya = new Thread(() -> buyWithIf("Оля"));
        Thread petro = new Thread(() -> buyWithIf("Петро"));
        olya.start();
        petro.start();
        while (olya.getState() != Thread.State.WAITING
                || petro.getState() != Thread.State.WAITING) {
            Thread.sleep(1);
        }
        synchronized (shelf) {
            pies = 1;
            shelf.notifyAll();
        }
        olya.join();
        petro.join();
        System.out.println("пиріжків на полиці: " + pies);
    }
}
```
```output
пиріжків на полиці: -1
```

Обидва прокинулися, але ключ один, тож заходять по черзі. Перший забрав пиріжок. Другий зайшов, упевнений, що його покликали не дарма, і взяв те, чого немає. Між покликом і поверненням із `wait` минає час, і світ устигає змінитися. Тому умову треба перевірити *знову*, вже з ключем у руці. Саме це робить `while`.

Причин користуватися циклом три:

1. між пробудженням і захопленням монітора умову міг зіпсувати інший потік, як тут;
2. розбудити могли через зовсім іншу подію на тому самому об'єкті;
3. специфікація дозволяє **хибні пробудження** (spurious wakeups), коли `wait` повертається взагалі без причини. Стається це рідко, але дозвіл є, і надійний код із ним рахується.

:::quiz
У якому стані перебуває потік відразу після того, як його розбудив `notify()`, доки той, хто кликав, ще не вийшов зі свого `synchronized`?
- [ ] `RUNNABLE`: він уже виконує рядок після `wait()`
- [ ] `WAITING`, доки не спливе квант часу
- [x] `BLOCKED`: він прокинувся, але мусить дочекатися монітора
- [ ] `TIMED_WAITING`, бо чекає обмежений час
! `notify` не передає ключа. Той, хто кликав, спокійно доробляє свою секцію. А розбуджений стає у звичайну чергу за монітором, тобто `BLOCKED`, нарівні з усіма іншими. Переваг перед новоприбулими він не має.
:::

## Полиця власноруч

Тепер зберімо повну річ, **обмежений буфер** (bounded buffer). Це класична схема «виробник — споживач» (producer–consumer):

```java run jvm
public class Main {
    static class Shelf {
        private final Object[] places = new Object[3];
        private int head, size;              // захищено this

        synchronized void put(Object pie) throws InterruptedException {
            while (size == places.length) wait();     // повна
            places[(head + size) % places.length] = pie;
            size++;
            notifyAll();                     // раптом хтось чекав їжу
        }

        synchronized Object take() throws InterruptedException {
            while (size == 0) wait();                 // порожня
            Object pie = places[head];
            places[head] = null;
            head = (head + 1) % places.length;
            size--;
            notifyAll();                     // раптом хтось чекав місце
            return pie;
        }
    }

    public static void main(String[] args) throws InterruptedException {
        Shelf shelf = new Shelf();
        int[] sums = new int[2];
        Thread[] buyers = new Thread[2];
        for (int b = 0; b < 2; b++) {
            int id = b;
            buyers[b] = new Thread(() -> {
                try {
                    for (int i = 0; i < 500; i++) {
                        sums[id] += (Integer) shelf.take();
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            });
            buyers[b].start();
        }
        for (int n = 1; n <= 1000; n++) shelf.put(n);     // пекар
        for (Thread buyer : buyers) buyer.join();
        System.out.println("сума номерів: " + (sums[0] + sums[1]));
    }
}
```
```output
сума номерів: 500500
```

Тисяча пиріжків пройшла через три місця, жоден не загубився й не подвоївся (1 + 2 + … + 1000 = 500500). Місце в масиві йде по колу, цей прийом ви бачили в `ArrayDeque`.

Зверніть увагу на побічну користь. Повна полиця *гальмує пекаря*. Якби місця було необмежено, швидкий виробник заповнив би всю пам'ять, поки повільні споживачі розгрібають. Це явище називають **зворотним тиском** (backpressure), і обмеженість буфера тут перевага, а не вада.

## notify чи notifyAll?

`notifyAll` будить усіх, хоча пиріжок один. Решта прокинеться, перевірить умову й засне знову. Чи не краще `notify`? Краще, поки все йде добре. А ось як він підводить у нашій полиці, де в одній кімнатці сплять і покупці, і пекарі:

```text
 полиця на 1 місце
 у кімнатці сплять: покупець П1, пекар К1

 1. покупець П2 забрав останній пиріжок, полиця порожня
 2. П2 кличе notify()  → система будить... П1
 3. П1 дивиться: порожньо. Засинає знову
 4. сигнал витрачено. К1, якого треба було будити, спить
 5. П1 чекає пекаря, пекар чекає сигналу. Кінець
```

Усі сплять, розбудити нікому. (Як покупець і пекар опинилися в кімнатці разом? П1 і П2 спали біля порожньої полиці. Інший пекар поклав пиріжок і розбудив лише П2. Поки той чекав на ключ, К1 побачив полицю повною й теж заснув.) `notify` безпечний, лише коли водночас виконано дві умови: усі, хто чекає, чекають *на те саме*, і одна зміна корисна *рівно одному*. В інших випадках беріть `notifyAll`. Зайві пробудження коштують мікросекунди, а втрачене — зависання. Точніший інструмент, окремі кімнатки для пекарів і покупців, з'явиться в наступному розділі під назвою `Condition`.

:::quiz
Навіщо `take()` у нашій полиці викликає `notifyAll()`, хоча нічого не додав?
- [ ] Щоб розбудити інших покупців: можливо, їм теж дістанеться
- [x] Звільнилося місце, і на нього міг чекати пекар
- [ ] Без цього виклику монітор не звільниться після виходу з методу
- [ ] Щоб захиститися від хибних пробуджень
! Правило просте: змінив дані, від яких залежить *чиясь* умова, — поклич. Розмір зменшився, отже умова «полиця повна» могла стати хибною. Монітор звільняється сам на виході з методу, а від хибних пробуджень захищає `while`.
:::

## Чекати, але не вічно

`wait(ms)` обмежує очікування. Проте, як і `join(ms)`, він не каже, чому повернувся: покликали, минув час чи хибне пробудження. Тож правильне очікування з лімітом рахує залишок часу до кінцевого моменту, точнісінько як `joinAll` із минулого розділу:

```java
synchronized boolean awaitReady(long millis)
        throws InterruptedException {
    long deadline = System.nanoTime() + millis * 1_000_000;
    while (!ready) {
        long left = (deadline - System.nanoTime()) / 1_000_000;
        if (left <= 0) return false;       // час вийшов
        wait(left);
    }
    return true;
}
```

Переривання теж працює: `interrupt()` будить потік у `wait`, той спершу *знову бере монітор*, а вже потім кидає `InterruptedException`. Тому навіть у блоці `catch` усередині `synchronized` дані лишаються під захистом.

> [!WARNING]
> `wait` віддає монітор лише того об'єкта, на якому його викликано. Якщо потік тримає ще один замок, той лишається зачиненим на весь час сну. Якщо, щоб покликати нас, хтось мусить пройти крізь другий замок, маємо зависання. Не викликайте `wait` із двома замками в руках.

## А тепер забудьте (майже)

Скільки пасток вийшло на два коротенькі методи: замок, цикл, порядок перевірки, `notify` проти `notifyAll`, залишок часу. Джошуа Блох ще 2008 року, у другому виданні *Effective Java*, радив у новому коді брати готові засоби вищого рівня. Наша полиця давно є в бібліотеці, називається `ArrayBlockingQueue`, і пекарі та покупці там чекають в окремих кімнатках:

```java run jvm
public class Main {
    public static void main(String[] args) throws InterruptedException {
        var shelf = new java.util.concurrent.ArrayBlockingQueue<Integer>(3);
        int stop = -1;                       // умовний знак «зачинено»

        Thread baker = new Thread(() -> {
            try {
                for (int n = 1; n <= 5; n++) shelf.put(n * 10);
                shelf.put(stop);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        baker.start();

        for (int pie = shelf.take(); pie != stop; pie = shelf.take()) {
            System.out.println("купили " + pie);
        }
        System.out.println("пекарню зачинено");
    }
}
```
```output
купили 10
купили 20
купили 30
купили 40
купили 50
пекарню зачинено
```

Чому ж ми витратили на `wait` цілий урок? По-перше, він трапляється в чинному коді, і його треба вміти читати й лагодити. По-друге, ідея «чекай на умову в циклі під замком» незмінна. Вона та сама в `Condition`, у POSIX, у Go та Rust. По-третє, коли у дампі потоків ви побачите `WAITING (on object monitor)`, то знатимете, що шукати: хто мав покликати й чому не покликав.

> [!DEEP]
> Чому `wait` і `notify` живуть у класі `Object`, а не в окремому класі-замку? Бо 1995 року монітор вирішили вбудувати в *кожен* об'єкт. Ідея походить з робіт Бринча Гансена й Тоні Гоара 1970-х років. Рішення просте, але марнотратне: переважна більшість об'єктів ніколи не стає замком, а методи `wait` і `notify` дістаються навіть рядкам. У пакеті `java.util.concurrent` замки вже зроблено окремими класами.

:::exercise Раз, два, три
Три потоки мають друкувати по черзі: перший `раз`, другий `два`, третій `три`, і так двічі. Порядок має бути точним, хоч би в якій черговості система їх запустила (`main` навмисно стартує їх навпаки).

Допишіть метод `play(int id, String word)` класу `Turns`. Поле `turn` каже, чия зараз черга (0, 1 або 2). Метод чекає своєї черги, друкує слово, передає чергу наступному й кличе інших.

@hint Чекайте на умову в циклі: `while (turn != id) wait();`
@hint Наступний за двійкою — нуль: `turn = (turn + 1) % 3;`
@hint Тут потрібен `notifyAll()`: сплять двоє, а `notify()` міг би розбудити не того.

```java starter jvm
public class Main {
    static class Turns {
        private int turn = 0;

        synchronized void play(int id, String word)
                throws InterruptedException {
            System.out.println(word);   // TODO: дочекатися черги
        }
    }

    public static void main(String[] args) throws InterruptedException {
        Turns turns = new Turns();
        String[] words = {"раз", "два", "три"};
        Thread[] threads = new Thread[3];
        for (int i = 2; i >= 0; i--) {
            int id = i;
            threads[i] = new Thread(() -> {
                try {
                    for (int k = 0; k < 2; k++) turns.play(id, words[id]);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            });
            threads[i].start();
            Thread.sleep(20);
        }
        for (Thread thread : threads) thread.join();
    }
}
```
```java solution jvm
public class Main {
    static class Turns {
        private int turn = 0;

        synchronized void play(int id, String word)
                throws InterruptedException {
            while (turn != id) wait();
            System.out.println(word);
            turn = (turn + 1) % 3;
            notifyAll();
        }
    }

    public static void main(String[] args) throws InterruptedException {
        Turns turns = new Turns();
        String[] words = {"раз", "два", "три"};
        Thread[] threads = new Thread[3];
        for (int i = 2; i >= 0; i--) {
            int id = i;
            threads[i] = new Thread(() -> {
                try {
                    for (int k = 0; k < 2; k++) turns.play(id, words[id]);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            });
            threads[i].start();
            Thread.sleep(20);
        }
        for (Thread thread : threads) thread.join();
    }
}
```
```output
раз
два
три
раз
два
три
```
:::

## Підсумок

- `wait` віддає монітор, засинає й перед поверненням бере монітор знову. `sleep` монітора не віддає.
- Викликати `wait` і `notify` можна лише з монітором того самого об'єкта.
- Чекайте на умову в циклі `while`: сигнали не зберігаються, пробудження буває хибним, а умову може зіпсувати інший.
- `notifyAll` — безпечний вибір, `notify` доречний, лише коли всі чекають на те саме.
- Обмежений буфер не лише передає дані, а й стримує надто швидкого виробника.
- У новому коді беріть `BlockingQueue` та інші готові засоби.

Ми щойно бачили, як усі потоки заснули, чекаючи одне на одного. Це було через загублений сигнал. Але для вічного сну досить і двох звичайних замків, узятих у різному порядку. Настав час дедлоку.
