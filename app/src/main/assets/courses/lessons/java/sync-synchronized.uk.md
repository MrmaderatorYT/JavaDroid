# synchronized і монітори

У минулому уроці ми загорнули `counter++` у `synchronized`, і лічильник став точним. Спробуймо повторити успіх. Програміст зробив усе «як треба»: ключове слово на місці, код усередині блоку.

```java run jvm
public class Main {
    static int counter = 0;

    static void sell() {
        Object lock = new Object();
        for (int i = 0; i < 100_000; i++) {
            synchronized (lock) {
                counter++;
            }
        }
    }

    public static void main(String[] args) throws InterruptedException {
        Thread first = new Thread(Main::sell);
        Thread second = new Thread(Main::sell);
        first.start();
        second.start();
        first.join();
        second.join();
        System.out.println(counter);
    }
}
```
```output any
158803
```

Знову хибно. Замок є, а захисту немає. Щоб побачити чому, треба відповісти на запитання, яке новачки часто пропускають: *що саме* замикає `synchronized`?

## Замок висить на об'єкті

`synchronized` не замикає код. Він замикає **об'єкт**, указаний у дужках. У кожного об'єкта Java є невидимий вбудований замок, **монітор** (monitor), і тримати його водночас може лише один потік.

```text
 synchronized (lock) {     1. взяти монітор об'єкта lock;
                              зайнятий? чекати (BLOCKED)
     counter++;            2. працювати
 }                         3. віддати монітор
```

Уявіть кімнату, ключ від якої висить на гачку. Гачок — це об'єкт. Хто взяв ключ, той заходить. У зламаній програмі `new Object()` створюється всередині методу, тож кожен потік приніс *власний гачок із власним ключем*. Обидва чемно відмикають, заходять і зустрічаються в одній кімнаті.

Звідси головне правило: **усі, хто працює зі спільними даними, мають брати один і той самий замок**. Замок захищає дані не фізично, а за домовленістю. Якщо десь у програмі хтось змінить `counter` без `synchronized`, JVM його не зупинить і навіть не попередить.

:::quiz
Потік A перебуває в `synchronized (account) { ... }`. Потік B викликає `account.balance = 0;` без жодного `synchronized`. Що станеться?
- [ ] B чекатиме, поки A вийде з блоку
- [x] B одразу змінить поле
- [ ] Буде `IllegalMonitorStateException`
- [ ] Компілятор не дозволить доступу до поля замкненого об'єкта
! Монітор зупиняє лише тих, хто сам намагається його взяти. Звичайний доступ до полів замка не перевіряє. Тому дисципліна потрібна всім, хто торкається даних, а поле варто сховати за `private`.
:::

## Синхронізований метод

Замок і дані, які він захищає, зручно тримати в одному об'єкті. Для цього є коротка форма, слово `synchronized` у заголовку методу:

```java run jvm
public class Main {
    static class Account {
        private long balance;

        synchronized void deposit(long sum) {
            balance += sum;
        }

        synchronized boolean withdraw(long sum) {
            if (balance < sum) return false;     // перевірив
            balance -= sum;                      // і подіяв, неподільно
            return true;
        }

        synchronized long balance() {
            return balance;
        }
    }

    public static void main(String[] args) throws InterruptedException {
        Account account = new Account();
        account.deposit(1000);
        int[] served = new int[2];
        Thread[] clients = new Thread[2];
        for (int c = 0; c < 2; c++) {
            int id = c;
            clients[c] = new Thread(() -> {
                for (int i = 0; i < 900; i++) {
                    if (account.withdraw(1)) served[id]++;
                }
            });
            clients[c].start();
        }
        for (Thread client : clients) client.join();
        System.out.println("видано: " + (served[0] + served[1]));
        System.out.println("лишилося: " + account.balance());
    }
}
```
```output
видано: 1000
лишилося: 0
```

Клієнти разом просили 1800, а отримали рівно 1000. Скільки дісталося кожному, залежить від планувальника, але сума завжди точна.

Чий монітор бере такий метод? Для звичайного методу це `this`, тобто сам рахунок. Для `static`-методу об'єкта `this` немає, тому береться об'єкт класу, `Main.class`. Перевірмо за допомогою `Thread.holdsLock`, який каже, чи тримає поточний потік монітор указаного об'єкта:

```java run
public class Main {
    synchronized void instance() {
        System.out.println("метод об'єкта: this=" + Thread.holdsLock(this)
                + ", клас=" + Thread.holdsLock(Main.class));
    }

    static synchronized void common() {
        System.out.println("static метод:  клас="
                + Thread.holdsLock(Main.class));
    }

    public static void main(String[] args) {
        new Main().instance();
        common();
        System.out.println("поза методами: "
                + Thread.holdsLock(Main.class));
    }
}
```
```output
метод об'єкта: this=true, клас=false
static метод:  клас=true
поза методами: false
```

З цього випливає кілька наслідків, які часто дивують:

- два потоки можуть водночас виконувати синхронізований метод *різних* об'єктів, бо замки різні;
- два *різні* синхронізовані методи одного об'єкта водночас не виконуються, бо замок спільний;
- `static synchronized` і звичайний `synchronized` одне одному не заважають. Якщо обидва чіпають статичне поле, маєте гонитву.

> [!WARNING]
> Читання теж треба синхронізувати. Метод `balance()` лише повертає число, і хочеться зняти з нього замок «для швидкості». Не варто. Без замка читач може побачити проміжний стан або навіть безнадійно застаріле значення. Чому застаріле, пояснить наступний урок.

## Той самий ключ двічі

Синхронізований метод викликає інший синхронізований метод того самого об'єкта. Перший уже тримає замок. Чи не заблокує потік сам себе?

```java run
public class Main {
    private int level;

    synchronized void outer() {
        level++;
        System.out.println("зовнішній, рівень " + level);
        inner();
        System.out.println("досі тримаю: " + Thread.holdsLock(this));
    }

    synchronized void inner() {
        level++;
        System.out.println("внутрішній, рівень " + level);
    }

    public static void main(String[] args) {
        new Main().outer();
    }
}
```
```output
зовнішній, рівень 1
внутрішній, рівень 2
досі тримаю: true
```

Ні. Монітори в Java **реентерабельні** (reentrant): вони пам'ятають власника й лічильник входів. Власник заходить скільки завгодно разів, лічильник росте, а замок звільниться, коли той повернеться до нуля. Без цього не можна було б навіть викликати `super.method()` із синхронізованого методу.

А що, коли всередині станеться виняток? Замок буде відпущено. Скільки б шляхів не вело з блоку (кінець, `return`, `break`, виняток), монітор звільниться на кожному. Забути ключ у кишені неможливо:

```java run jvm
Object room = new Object();
try {
    synchronized (room) {
        throw new IllegalStateException("пожежа");
    }
} catch (IllegalStateException e) {
    System.out.println(e.getMessage() + ", ключ у мене: "
            + Thread.holdsLock(room));
}
Thread next = new Thread(() -> {
    synchronized (room) {
        System.out.println("наступний зайшов");
    }
});
next.start();
next.join();
```
```output
пожежа, ключ у мене: false
наступний зайшов
```

Зручно, проте згадайте розповідь про `stop()`. Замок відпущено, а дані? Якщо виняток стався посеред зміни, наступний зайде й побачить безлад. Тому всередині критичної секції спершу перевіряйте й обчислюйте, а поля змінюйте наприкінці, коли падати вже нема чому.

## Що згенерував компілятор

Дві форми виглядають у байткоді по-різному. Блок перетворюється на пару інструкцій, а метод лише отримує прапорець, на який JVM зважає під час виклику:

```text
synchronized (lock) { ... }        synchronized void run()

  aload      lock                    flags: ACC_SYNCHRONIZED
  monitorenter                       (monitorenter немає,
  ...                                 JVM бере замок сама)
  monitorexit      ← звичайний вихід
  goto  далі
  monitorexit      ← вихід через виняток
  athrow
```

Інструкцій `monitorexit` дві. Другу компілятор додав до таблиці винятків, як невидимий `finally`. Ось звідки береться гарантія «ключ повернуть завжди».

> [!DEEP]
> Де саме об'єкт зберігає замок? У заголовку кожного об'єкта є службове поле **mark word**. Кілька його бітів описують стан замка. Поки за об'єкт ніхто не бореться, замикання обходиться однією атомарною зміною цих бітів, без жодного звернення до операційної системи. Лише коли з'являється суперник (або хтось викликає `wait`), JVM «надуває» замок: створює окремий об'єкт-монітор із чергою, де потоки по-справжньому сплять. Тому `synchronized` без суперництва коштує дуже мало, і давня порада «уникайте його, бо повільний» застаріла. Дорогою є не сама пара дужок, а черга перед ними.

## Замки, яких краще не брати

Замком може бути будь-який об'єкт, але не кожен для цього годиться.

**Число-обгортка.** Код нижче намагається замкнути сам лічильник:

```java
Integer count = 0;
synchronized (count) {
    count++;            // count тепер посилається на ІНШИЙ об'єкт
}
```

`Integer` незмінний, тож `count++` створює нове число й кладе посилання на нього у змінну. Після кожного збільшення гачок із ключем переїжджає, і потоки хапають різні замки. До того ж малі `Integer` беруться з кешу, спільного для всієї програми. Компілятор попереджає про це: `attempt to synchronize on an instance of a value-based class`.

**Рядковий літерал.** Два незнайомі класи написали `synchronized ("lock")`. Літерали інтерновані, пам'ятаєте? Отже, це той самий об'єкт:

```java run
public class Main {
    static class Printer {
        private final String lock = "lock";
        void print(Runnable inside) {
            synchronized (lock) { inside.run(); }
        }
    }

    static class Network {
        private final String lock = "lock";
        boolean blocked() { return Thread.holdsLock(lock); }
    }

    public static void main(String[] args) {
        Network network = new Network();
        new Printer().print(() -> System.out.println(
                "мережу замкнув принтер: " + network.blocked()));
    }
}
```
```output
мережу замкнув принтер: true
```

**Публічний об'єкт, зокрема `this`.** Коли замком є сам об'єкт, узяти його може будь-хто сторонній: `synchronized (account) { Thread.sleep(60_000); }`. Рахунок замовкне на хвилину, хоча у вашому класі жодної помилки. Тому в бібліотечному коді заведено **приватний замок**:

```java
class Account {
    private final Object lock = new Object();   // гачок усередині
    private long balance;

    void deposit(long sum) {
        synchronized (lock) {
            balance += sum;
        }
    }
}
```

Слово `final` тут важливе. Якби поле можна було переприсвоїти, хтось одного дня поміняв би гачок, доки інші тримають старий ключ. А `null` замком не буває: `synchronized (null)` закінчиться `NullPointerException`.

:::quiz
У класі два незалежні поля, `errors` і `downloads`. Їх збільшують різні потоки, обидва методи `synchronized`. Код правильний. Що дасть перехід на два приватні замки, окремо для кожного поля?
- [ ] Нічого: замок у програмі однаково один
- [ ] З'явиться гонитва, бо для одного об'єкта потрібен один замок
- [x] Потоки, які змінюють різні поля, перестануть чекати одне на одного
- [ ] Програма перестане компілюватися: `synchronized` приймає лише `this`
! Замок захищає дані, а не об'єкт. Якщо поля не пов'язані між собою жодним правилом, їм можна дати різні замки. Якби ж вони були пов'язані (наприклад, `total` завжди дорівнює сумі двох), замок мусив би бути спільним.
:::

## Скільки замикати

Замок захищає **інваріант**, тобто правило, яке завжди має бути правдою: «баланс не від'ємний», «початок діапазону не більший за кінець». Усі поля, пов'язані правилом, мають змінюватися в одній критичній секції й під одним замком. Якщо розрізати її навпіл, у проміжку хтось побачить порушене правило.

А от зайвого всередині тримати не слід. Поки один потік у кімнаті спить, качає файл чи друкує звіт, решта стоїть. Порівняймо:

```java run jvm
public class Main {
    static final Object lock = new Object();
    static int total = 0;

    static int slowDownload() {
        try {
            Thread.sleep(50);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return 1;
    }

    static void wide() {
        synchronized (lock) {
            total += slowDownload();       // усі чекають на завантаження
        }
    }

    static void narrow() {
        int piece = slowDownload();        // водночас, без замка
        synchronized (lock) {
            total += piece;                // мить
        }
    }

    static long measure(Runnable task) throws InterruptedException {
        Thread[] threads = new Thread[5];
        long start = System.nanoTime();
        for (int i = 0; i < 5; i++) {
            threads[i] = new Thread(task);
            threads[i].start();
        }
        for (Thread thread : threads) thread.join();
        return (System.nanoTime() - start) / 1_000_000;
    }

    public static void main(String[] args) throws InterruptedException {
        System.out.println("широка секція: " + measure(Main::wide) + " мс");
        System.out.println("вузька секція: " + measure(Main::narrow) + " мс");
        System.out.println("разом: " + total);
    }
}
```
```output any
широка секція: 264 мс
вузька секція: 54 мс
разом: 10
```

Обидва варіанти правильні, але перший перетворив п'ять потоків на один. Це закон Амдала в дії: усе, що під замком, є послідовною частиною. Орієнтир такий: *усе потрібне для інваріанта — всередину, усе повільне — назовні*. І ніколи не чекайте під замком на мережу, диск чи користувача.

> [!TIP]
> Записуйте домовленість. Рядок `// захищено lock` біля поля коштує п'ять секунд, а тому, хто через пів року додаватиме новий метод, заощадить тиждень. Є навіть анотація `@GuardedBy("lock")` з бібліотек статичного аналізу, яку вміють перевіряти інструменти.

:::exercise Гаманець, що не губить гроші
У гаманці дві кишені: `cash` і `card`, разом завжди 1000. Два потоки перекладають гроші туди й назад, а ревізор постійно перевіряє суму. Зараз він бачить порушення, бо методи не захищено.

Зробіть клас `Wallet` потокобезпечним за допомогою *приватного* замка. Метод `move` перекладає `sum` із готівки на картку (від'ємне число — у зворотний бік). Якщо після цього якась із кишень стала б від'ємною, він нічого не змінює. Метод `total` повертає суму кишень. Друк у `main` вже готовий.

@hint Оголосіть `private final Object lock = new Object();`.
@hint Перевірка й обидві зміни мають бути в одному блоці.
@hint Ревізорові теж потрібен замок: `total()` читає два поля, і між читаннями може втрутитися `move`.

```java starter jvm
public class Main {
    static class Wallet {
        private int cash = 500;
        private int card = 500;

        void move(int sum) {              // TODO: захистити
            if (cash - sum < 0 || card + sum < 0) return;
            cash -= sum;
            card += sum;
        }

        int total() {                     // TODO: захистити
            return cash + card;
        }
    }

    public static void main(String[] args) throws InterruptedException {
        Wallet wallet = new Wallet();
        Thread there = new Thread(() -> {
            for (int i = 0; i < 200_000; i++) wallet.move(3);
        });
        Thread back = new Thread(() -> {
            for (int i = 0; i < 200_000; i++) wallet.move(-2);
        });
        there.start();
        back.start();
        int broken = 0;
        while (there.isAlive() || back.isAlive()) {
            if (wallet.total() != 1000) broken++;
        }
        there.join();
        back.join();
        System.out.println("порушень: " + broken);
        System.out.println("разом: " + wallet.total());
    }
}
```
```java solution jvm
public class Main {
    static class Wallet {
        private final Object lock = new Object();
        private int cash = 500;           // захищено lock
        private int card = 500;           // захищено lock

        void move(int sum) {
            synchronized (lock) {
                if (cash - sum < 0 || card + sum < 0) return;
                cash -= sum;
                card += sum;
            }
        }

        int total() {
            synchronized (lock) {
                return cash + card;
            }
        }
    }

    public static void main(String[] args) throws InterruptedException {
        Wallet wallet = new Wallet();
        Thread there = new Thread(() -> {
            for (int i = 0; i < 200_000; i++) wallet.move(3);
        });
        Thread back = new Thread(() -> {
            for (int i = 0; i < 200_000; i++) wallet.move(-2);
        });
        there.start();
        back.start();
        int broken = 0;
        while (there.isAlive() || back.isAlive()) {
            if (wallet.total() != 1000) broken++;
        }
        there.join();
        back.join();
        System.out.println("порушень: " + broken);
        System.out.println("разом: " + wallet.total());
    }
}
```
```output
порушень: 0
разом: 1000
```
:::

## Підсумок

- `synchronized` замикає не код і не дані, а монітор конкретного об'єкта. Працює це, лише коли всі беруть той самий монітор.
- Звичайний метод бере `this`, статичний — об'єкт класу. Це різні замки.
- Монітор реентерабельний і відпускається за будь-якого виходу з блоку, зокрема через виняток.
- Замком має бути приватний незмінний `Object`, а не `Integer`, рядок чи щось, видиме назовні.
- Під замком тримайте весь інваріант, але нічого повільного.

Ми двічі натякали, що читання без замка може повернути «застаріле» значення. Звідки воно візьметься, якщо змінна в пам'яті одна? Відповідь змінить ваше уявлення про те, як комп'ютер виконує програму.
