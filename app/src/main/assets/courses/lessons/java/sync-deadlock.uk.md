# Дедлок: чотири умови та ліки

Оля переказує Петрові сто гривень. Тієї ж миті Петро переказує п'ятдесят Олі. Програміст усе прочитав про гонитви й сумлінно захистив переказ: спершу замок на рахунок, з якого беремо, потім на той, куди кладемо. Обидва замки потрібні, бо змінюються обидва баланси.

```java
void transfer(Account from, Account to, int sum) {
    synchronized (from) {
        synchronized (to) {
            from.balance -= sum;
            to.balance += sum;
        }
    }
}
```

Код бездоганно проходить тести, пів року працює, а одного дня банк застигає. Без винятків, без навантаження на процесор, просто тиша. Два потоки взяли по одному замку й чекають на другий, який тримає сусід. Кожен готовий поступитися, *щойно отримає своє*. Це **взаємне блокування**, або дедлок (deadlock):

```text
            тримає                       чекає
 потік Оля  ──────▶ [рахунок Олі]  ◀──────  потік Петро
     │                                          │
     │ чекає                             тримає │
     └────────────▶ [рахунок Петра] ◀───────────┘
```

Гонитва псує дані, дедлок не псує нічого, він просто зупиняє життя. У певному сенсі він чесніший: його видно. Сьогодні ми спіймаємо його живцем, розберемо на чотири складники й навчимося прибирати хоча б один.

## Дедлок під мікроскопом

Щоб зависло напевно, потоки мають зустрітися між двома замками: кожен уже взяв перший і ще не просив другого. Для цього візьмемо `CountDownLatch(2)`, «засув» із лічильником: `await()` не пускає далі, доки `countDown()` не викличуть двічі (докладніше про нього в наступному розділі). Потоки зробимо демонами, інакше програма не завершиться ніколи. А спостерігати за бідою попросимо саму JVM: вона вміє шукати цикли серед замків.

```java run jvm
import java.lang.management.ManagementFactory;
import java.lang.management.ThreadInfo;
import java.lang.management.ThreadMXBean;
import java.util.Arrays;
import java.util.concurrent.CountDownLatch;

public class Main {
    static class Account {
        int balance = 1000;
    }

    static final CountDownLatch bothInside = new CountDownLatch(2);

    static void meet() {
        bothInside.countDown();
        try {
            bothInside.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    static void transfer(Account from, Account to, int sum) {
        synchronized (from) {
            meet();                        // щоб напевно зіткнулися
            synchronized (to) {
                from.balance -= sum;
                to.balance += sum;
            }
        }
    }

    static void pause(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    static String describe(ThreadInfo info) {
        return "  " + info.getThreadName() + ": " + info.getThreadState()
                + ", замок тримає " + info.getLockOwnerName();
    }

    static void launch(String name, Runnable task) {
        Thread thread = new Thread(task, name);
        thread.setDaemon(true);
        thread.start();
    }

    public static void main(String[] args) {
        Account olya = new Account();
        Account petro = new Account();
        launch("Оля", () -> transfer(olya, petro, 100));
        launch("Петро", () -> transfer(petro, olya, 50));

        ThreadMXBean jvm = ManagementFactory.getThreadMXBean();
        long[] stuck = null;
        for (int i = 0; i < 500 && stuck == null; i++) {
            pause(10);
            stuck = jvm.findDeadlockedThreads();
        }
        if (stuck == null) {
            System.out.println("дедлоку немає");
            return;
        }
        System.out.println("у пастці потоків: " + stuck.length);
        Arrays.stream(jvm.getThreadInfo(stuck))
                .map(Main::describe).sorted()
                .forEach(System.out::println);
        System.out.println("баланси: " + olya.balance
                + " і " + petro.balance);
    }
}
```
```output
у пастці потоків: 2
  Оля: BLOCKED, замок тримає Петро
  Петро: BLOCKED, замок тримає Оля
баланси: 1000 і 1000
```

`findDeadlockedThreads` проходить ланцюжком «потік → замок, на який він чекає → власник замка → …» і шукає в ньому кільце. Знайшовши, повертає номери учасників, а коли дедлоку немає, — `null`. Далі JVM *не робить нічого*. Бази даних у такій ситуації обирають жертву й скасовують її транзакцію, а Java не може: ми вже знаємо, що зупинити потік силоміць безпечно не вийде. Лишається перезапуск програми.

Дамп потоків (`jstack` або `jcmd`) розповість іще більше, наприкінці він має окремий розділ:

```text
Found one Java-level deadlock:
=============================
"Оля":
  waiting to lock monitor 0x...
  (object 0x..., a Main$Account),
  which is held by "Петро"

"Петро":
  waiting to lock monitor 0x...
  (object 0x..., a Main$Account),
  which is held by "Оля"
```

> [!NOTE]
> Повільне завантаження й дедлок зовні схожі. Відрізнити просто: дедлок не споживає процесора і не мине сам. Два дампи з паузою в кілька секунд будуть однаковими. Зважте також, що `findDeadlockedThreads` бачить лише платформні потоки, віртуальних у його звіті немає.

:::quiz
Якщо прибрати `meet()` із `transfer`, що станеться з дедлоком?
- [ ] Він зникне: потоки встигатимуть узяти обидва замки разом
- [x] Він стане рідкісним, але лишиться можливим
- [ ] Він перетвориться на гонитву, і баланси зіпсуються
- [ ] JVM переставить замки в безпечному порядку
! Зустріч лише гарантує, що обидва потоки опиняться між двома замками. Без неї цей проміжок вузький, проте планувальник однаково може вклинитися туди. Виходить найгірша помилка: у тестах немає, у користувачів є. Баланси при цьому не псуються, бо замки свою роботу роблять.
:::

## Чотири умови

У 1971 році Едвард Коффман із колегами показав, що дедлок можливий, лише коли *водночас* виконано чотири умови:

1. **Взаємне виключення.** Ресурс не можна поділити: замок тримає хтось один.
2. **Утримання й очікування.** Потік тримає одне й чекає на інше.
3. **Без примусового забирання.** Відняти ресурс у власника не можна, він віддає сам.
4. **Колове чекання.** Є кільце потоків, у якому кожен чекає на наступного.

Слово «водночас» тут головне. Досить зруйнувати *одну* умову, і дедлок стане неможливим. Не малоймовірним, а саме неможливим. Тому ліки не треба вигадувати, їх рівно чотири види. Пройдімося від найкорисніших.

## Ліки перші: порядок замків

Руйнуємо колове чекання. Якщо всі потоки беруть замки в *одному й тому самому* порядку, кільце не складеться. Доведення коротке: пронумеруймо замки. Кожен чекає на замок із більшим номером, ніж ті, що вже має. Йдучи кільцем, номери мусили б весь час рости й водночас повернутися до початку, а так не буває.

У переказі порядок задавали аргументи, тож у двох викликах він був протилежним. Візьмімо щось стале, наприклад номер рахунку:

```java run jvm
public class Main {
    static class Account {
        final int id;
        int balance = 100_000;
        Account(int id) { this.id = id; }
    }

    static void transfer(Account from, Account to, int sum) {
        if (from == to) return;
        Account first = from.id < to.id ? from : to;
        Account second = from.id < to.id ? to : from;
        synchronized (first) {               // завжди менший номер
            synchronized (second) {
                from.balance -= sum;
                to.balance += sum;
            }
        }
    }

    public static void main(String[] args) throws InterruptedException {
        Account olya = new Account(1);
        Account petro = new Account(2);
        Thread there = new Thread(() -> {
            for (int i = 0; i < 50_000; i++) transfer(olya, petro, 3);
        });
        Thread back = new Thread(() -> {
            for (int i = 0; i < 50_000; i++) transfer(petro, olya, 2);
        });
        there.start();
        back.start();
        there.join();
        back.join();
        System.out.println("Оля: " + olya.balance);
        System.out.println("Петро: " + petro.balance);
    }
}
```
```output
Оля: 50000
Петро: 150000
```

Сто тисяч зустрічних переказів, жодного зависання. Напрямок грошей і порядок замків — різні речі, і варто їх не плутати.

Порядок — найпоширеніші ліки, бо нічого не коштують під час роботи. Але це знову домовленість, якої компілятор не перевірить. Записуйте її в коментарі: «спершу `accountsLock`, потім `journalLock`».

> [!DEEP]
> А якщо в об'єктів немає природного номера? Можна впорядкувати за `System.identityHashCode`, він не змінюється протягом життя об'єкта. Щоправда, зрідка в двох різних об'єктів він збігається. На цей випадок заводять третій, спільний замок «для нічиїх»: коли хеші рівні, спершу беруть його, і вже тоді порядок решти двох неважливий. Цей прийом описано в книжці Браяна Ґетца *Java Concurrency in Practice*.

## Ліки другі: не чекати вічно

Руйнуємо другу й третю умови: якщо другий замок не дають, *віддай перший*, перепочинь і спробуй заново. `synchronized` так не вміє, він чекає до скону. Зате вміє клас `ReentrantLock`, замок-об'єкт із методами `lock()` і `unlock()`. Докладна розмова про нього в наступному розділі, а нас цікавить метод `tryLock(час)`: він повертає `false`, якщо замка не дочекалися.

```java run jvm
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;

public class Main {
    static class Account {
        final ReentrantLock lock = new ReentrantLock();
        int balance = 1000;
    }

    static void transfer(Account from, Account to, int sum)
            throws InterruptedException {
        while (true) {
            if (from.lock.tryLock(10, TimeUnit.MILLISECONDS)) {
                try {
                    if (to.lock.tryLock(10, TimeUnit.MILLISECONDS)) {
                        try {
                            from.balance -= sum;
                            to.balance += sum;
                            return;
                        } finally {
                            to.lock.unlock();
                        }
                    }
                } finally {
                    from.lock.unlock();      // не вийшло, віддаємо
                }
            }
            Thread.sleep(ThreadLocalRandom.current().nextInt(1, 5));
        }
    }

    static Thread start(Account from, Account to, int sum) {
        Thread thread = new Thread(() -> {
            try {
                for (int i = 0; i < 100; i++) transfer(from, to, sum);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        thread.start();
        return thread;
    }

    public static void main(String[] args) throws InterruptedException {
        Account olya = new Account();
        Account petro = new Account();
        Thread there = start(olya, petro, 3);
        Thread back = start(petro, olya, 2);
        there.join();
        back.join();
        System.out.println(olya.balance + " і " + petro.balance);
    }
}
```
```output
900 і 1100
```

Порядок замків тут навмисно «неправильний», а програма жива. Ціна помітна: коду втричі більше, є повторні спроби. І зверніть увагу на *випадкову* паузу. Якби вона була однаковою, двоє могли б вічно відступати й наступати синхронно, наче перехожі у вузькому коридорі. Це вже інша хвороба, livelock, про неї наступний урок.

Беріть цей спосіб, коли порядок установити не можна: замки надають різні бібліотеки, або користувачеві краще показати «спробуйте пізніше», ніж мовчати.

:::quiz
Команда ввела правило: кожен потік бере всі потрібні йому замки завжди за абеткою їхніх назв. Яку з умов Коффмана це руйнує?
- [ ] Взаємне виключення
- [ ] Утримання й очікування
- [ ] Відсутність примусового забирання
- [x] Колове чекання
! Замки так само належать одному потокові, ніхто їх не віднімає, і потік так само може тримати «А», чекаючи на «Б». Але кільце неможливе: у ньому хтось мав би тримати «Б» і чекати на «А», а правило це забороняє.
:::

## Ліки треті: один замок або жодного

Руйнуємо другу умову напряму: не тримай одного, чекаючи на інше. Найпростіше взяти *один* замок на весь банк. Перекази вишикуються в чергу, зате другого замка немає, тож немає й дедлоку. Для застосунку, де переказ стається раз на хвилину, це чудове рішення. Складність додають, коли виміри показали, що треба.

А перша умова зникає, якщо позбутися замків узагалі: незмінні дані, ізоляція в одному потоці, атомарні класи. Знайомі ліки з уроку про гонитву, і тут вони теж найкращі.

## Підступний випадок: чужий код під замком

Перекази легко перевірити, бо обидва замки видно поруч. Частіше дедлок ховається за викликом методу:

```java
class Player {
    synchronized void nextTrack() {
        current++;
        listener.onTrackChanged(current);   // а що там усередині?
    }
    synchronized int position() { return current; }
}

class Screen implements TrackListener {
    synchronized void onTrackChanged(int track) { redraw(track); }
    synchronized void refresh() { redraw(player.position()); }
}
```

Жоден клас не бере двох замків. Проте `nextTrack` тримає замок `Player` і через слухача просить замок `Screen`. А `refresh` тримає `Screen` і просить `Player`. Кільце замкнулося, хоча в жодному файлі його не видно.

Тому є правило: **не викликайте чужого коду, тримаючи замок**. Чужий — це слухачі, лямбди, які вам передали, методи інших синхронізованих об'єктів. Виклик без замка називають *відкритим* (open call). Змінили стан під замком, зробили копію потрібного, вийшли, і вже тоді кличемо:

```java
void nextTrack() {
    int now;
    synchronized (this) {
        now = ++current;             // лише своє
    }
    listener.onTrackChanged(now);    // уже без замка
}
```

> [!TIP]
> Під час рев'ю шукайте вкладеність: `synchronized` усередині `synchronized` і виклики незнайомих методів між фігурними дужками замка. Якщо не можете за десять секунд відповісти, у якому порядку беруться замки, цього не зможе ніхто.

## Філософи за вечерею

Найвідоміша притча про дедлок належить Едсгерові Дейкстрі. П'ятеро філософів сидять за круглим столом. Між сусідами лежить по одній виделці, отже їх теж п'ять. Щоб їсти, потрібні *дві*: ліва і права. Філософ думає, потім бере ліву, потім праву, їсть і кладе обидві.

```text
              Ф0
        в0          в1
     Ф4                Ф1
        в4          в2
          Ф3     Ф2
              в3
```

Одного разу всі п'ятеро зголодніли водночас. Кожен узяв ліву виделку. Правих на столі не лишилося: кожна в руці сусіда. Усі ввічливо чекають. Це той самий переказ, лише кільце з п'яти потоків, а не з двох.

Ліки вам відомі. Пронумеруйте виделки й домовтеся брати спершу ту, що має *менший* номер. Перші четверо цього й не помітять, у них ліва й так менша. А от останній, який сидить між виделками 4 і 0, почне з правої. Кільце розірвано одним упертим філософом. У вправі ви зробите це власноруч.

:::exercise Нагодуйте філософів
Зараз кожен філософ бере спершу ліву виделку, потім праву, і програма зависає (сторож у `main` через дві секунди це помітить). Змініть метод `dine` так, щоб філософ брав першою виделку з *меншим* номером, а другою — з більшим. Усе інше лишіть.

Виделка філософа `id` ліворуч має номер `id`, праворуч — `(id + 1) % 5`. Програма має надрукувати `усі поїли: 15`.

@hint Обчисліть `int low = Math.min(left, right);` і `int high = Math.max(left, right);`.
@hint Замки тоді беруться так: `synchronized (forks[low])`, а всередині `synchronized (forks[high])`.

```java starter jvm
public class Main {
    static final Object[] forks = new Object[5];
    static final Object counterLock = new Object();
    static int meals = 0;

    static void dine(int id) {
        int left = id;
        int right = (id + 1) % 5;
        synchronized (forks[left]) {          // TODO: змінити порядок
            pause(10);
            synchronized (forks[right]) {
                synchronized (counterLock) { meals++; }
            }
        }
    }

    static void pause(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    public static void main(String[] args) throws InterruptedException {
        for (int i = 0; i < 5; i++) forks[i] = new Object();
        Thread[] philosophers = new Thread[5];
        for (int i = 0; i < 5; i++) {
            int id = i;
            philosophers[i] = new Thread(() -> {
                for (int k = 0; k < 3; k++) dine(id);
            });
            philosophers[i].setDaemon(true);
            philosophers[i].start();
        }
        long deadline = System.nanoTime() + 2_000_000_000L;
        for (Thread philosopher : philosophers) {
            long left = (deadline - System.nanoTime()) / 1_000_000;
            philosopher.join(Math.max(1, left));
            if (philosopher.isAlive()) {
                System.out.println("зависли з виделками в руках");
                return;
            }
        }
        System.out.println("усі поїли: " + meals);
    }
}
```
```java solution jvm
public class Main {
    static final Object[] forks = new Object[5];
    static final Object counterLock = new Object();
    static int meals = 0;

    static void dine(int id) {
        int left = id;
        int right = (id + 1) % 5;
        int low = Math.min(left, right);
        int high = Math.max(left, right);
        synchronized (forks[low]) {
            pause(10);
            synchronized (forks[high]) {
                synchronized (counterLock) { meals++; }
            }
        }
    }

    static void pause(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    public static void main(String[] args) throws InterruptedException {
        for (int i = 0; i < 5; i++) forks[i] = new Object();
        Thread[] philosophers = new Thread[5];
        for (int i = 0; i < 5; i++) {
            int id = i;
            philosophers[i] = new Thread(() -> {
                for (int k = 0; k < 3; k++) dine(id);
            });
            philosophers[i].setDaemon(true);
            philosophers[i].start();
        }
        long deadline = System.nanoTime() + 2_000_000_000L;
        for (Thread philosopher : philosophers) {
            long left = (deadline - System.nanoTime()) / 1_000_000;
            philosopher.join(Math.max(1, left));
            if (philosopher.isAlive()) {
                System.out.println("зависли з виделками в руках");
                return;
            }
        }
        System.out.println("усі поїли: " + meals);
    }
}
```
```output
усі поїли: 15
```
:::

## Підсумок

- Дедлок — це кільце потоків, де кожен тримає те, на що чекає наступний. Сам він не мине, і JVM його не розірве.
- Потрібні одразу чотири умови: взаємне виключення, утримання з очікуванням, неможливість забрати, колове чекання. Зруйнуйте будь-яку.
- Найкращі ліки — єдиний для всіх порядок замків. Запасні — `tryLock` із лімітом і випадковою паузою.
- Не викликайте чужого коду під замком: кільце може замкнутися через слухача.
- Знайти дедлок допоможуть `jstack`, `jcmd` і `ThreadMXBean.findDeadlockedThreads()`.

У дедлоку потоки сплять. Але можна не спати ні хвилини, старанно працювати й однаково не зрушити з місця. Останній урок розділу про ці дивніші хвороби.
