# Проєкт: банк із конкурентними переказами

Переказ грошей уміщується у два рядки. Від одного рахунку відняти, до іншого додати. Чому ж банки тримають цілі відділи, які стежать, щоб ці два рядки працювали? Бо між ними може статися все: інший потік, помилка, нестача грошей, вимкнене світло.

У цьому проєкті ми напишемо невеликий, але чесний банк. Він не пустить рахунок у мінус, не загубить копійки, хоч би скільки потоків переказували гроші одночасно, і зможе довести кожну цифру журналом. Йтимемо маленькими кроками. На двох із них програма зламається, і це найкорисніші кроки.

Домовмося про правила, **інваріанти**. Вони мають бути правдою завжди:

1. переказ не створює й не знищує грошей: сума на всіх рахунках незмінна;
2. залишок не буває від'ємним;
3. переказ або відбувся повністю, або не відбувся зовсім;
4. журнал операцій пояснює кожен залишок.

## Крок 1. Слова нашої мови

Перш ніж щось рахувати, назвімо речі. Гроші — не `double`, це ми вирішили ще в розділі про числа: 0.1 у ньому не існує. Беремо цілі копійки. Але й голий `long` небезпечний: переплутати суму з номером рахунку чи гривні з копійками компілятор дозволить. Тому загорнемо його в `record`.

Рахунок може бути активним або замороженим, це `enum`. Операцій скінченна кількість видів, і в кожної свої дані, а це `sealed`-інтерфейс із записами. Відмови теж мають види, і викликач захоче їх розрізняти:

```java run
public class Main {
    record Money(long kopecks) implements Comparable<Money> {
        static Money uah(long hryvnias) {
            return new Money(Math.multiplyExact(hryvnias, 100L));
        }
        Money plus(Money other) {
            return new Money(Math.addExact(kopecks, other.kopecks));
        }
        Money minus(Money other) {
            return new Money(
                    Math.subtractExact(kopecks, other.kopecks));
        }
        boolean isPositive() { return kopecks > 0; }

        @Override
        public int compareTo(Money other) {
            return Long.compare(kopecks, other.kopecks);
        }
        @Override
        public String toString() {
            long k = Math.abs(kopecks % 100);
            return (kopecks < 0 ? "-" : "") + Math.abs(kopecks / 100)
                    + (k < 10 ? ",0" : ",") + k + " грн";
        }
    }

    enum State { ACTIVE, FROZEN }

    sealed interface Entry {
        record Opened(int id, Money initial) implements Entry { }
        record Moved(int from, int to, Money sum) implements Entry { }
    }

    public static void main(String[] args) {
        Money salary = Money.uah(20_000);
        Money coffee = new Money(6_505);
        System.out.println(salary.minus(coffee));
        System.out.println(coffee.minus(salary));
        System.out.println(new Entry.Moved(1, 2, coffee));
        try {
            new Money(Long.MAX_VALUE).plus(new Money(1));
        } catch (ArithmeticException e) {
            System.out.println("забагато грошей: " + e.getMessage());
        }
    }
}
```
```output
19934,95 грн
-19934,95 грн
Moved[from=1, to=2, sum=65,05 грн]
забагато грошей: long overflow
```

`addExact` тут не прикраса. Звичайний `+` при переповненні зробив би мільярдера боржником, причому мовчки.

`Money` допускає від'ємне значення, бо різниця двох сум цілком може бути від'ємною. Заборона мінуса — правило *рахунку*, а не грошей, і жити вона має там.

## Крок 2. Банк для одного потоку

Тепер рахунки й перекази. Відмови зробимо власними винятками зі спільним предком: хто хоче, ловить усі разом, хто хоче, окремо кожну.

```java
static class BankException extends RuntimeException {
    BankException(String message) { super(message); }
}
static class NoSuchAccount extends BankException {
    NoSuchAccount(int id) { super("немає рахунку " + id); }
}
static class NotEnoughMoney extends BankException {
    NotEnoughMoney(int id, Money has, Money needs) {
        super("на рахунку " + id + " лише " + has
                + ", а треба " + needs);
    }
}
```

Повідомлення містить усе, що потрібно для розслідування. А тепер серце програми. (Щоб приклад умістився на екран, гроші в ньому поки що `long` у копійках, а винятки стандартні. `Money` і власні винятки повернуться у фінальній версії.)

```java run
import java.util.*;

public class Main {
    static class Account {
        final int id;
        long balance;
        Account(int id, long balance) {
            this.id = id;
            this.balance = balance;
        }
    }

    static class Bank {
        private final Map<Integer, Account> accounts = new HashMap<>();

        void open(int id, long balance) {
            if (accounts.putIfAbsent(id, new Account(id, balance))
                    != null) {
                throw new IllegalStateException("рахунок " + id
                        + " уже є");
            }
        }
        private Account find(int id) {
            Account a = accounts.get(id);
            if (a == null) {
                throw new IllegalStateException("немає рахунку " + id);
            }
            return a;
        }
        void transfer(int fromId, int toId, long sum) {
            if (sum <= 0) {
                throw new IllegalArgumentException("сума " + sum);
            }
            Account from = find(fromId);
            Account to = find(toId);
            if (from.balance < sum) {
                throw new IllegalStateException("бракує грошей");
            }
            from.balance -= sum;
            to.balance += sum;
        }
        long total() {
            return accounts.values().stream()
                    .mapToLong(a -> a.balance).sum();
        }
    }

    static void attempt(Bank bank, int from, int to, long sum) {
        try {
            bank.transfer(from, to, sum);
            System.out.println("переказано " + sum);
        } catch (RuntimeException e) {
            System.out.println("відмова: " + e.getMessage());
        }
    }

    public static void main(String[] args) {
        Bank bank = new Bank();
        bank.open(1, 100_00);
        bank.open(2, 0);
        attempt(bank, 1, 2, 30_00);
        attempt(bank, 2, 1, 50_00);
        attempt(bank, 1, 7, 10_00);
        attempt(bank, 1, 2, -70_00);
        System.out.println("разом " + bank.total());
    }
}
```
```output
переказано 3000
відмова: бракує грошей
відмова: немає рахунку 7
відмова: сума -7000
разом 10000
```

Зверніть увагу на порядок у `transfer`. Спершу *всі* перевірки, і лише потім зміни. Якби пошук рахунку 7 стояв після віднімання, гроші зникли б разом із винятком. А перевірка на від'ємну суму закриває стару шахрайську діру: переказ мінус сімдесяти гривень — це крадіжка в отримувача.

Чотири спроби, три відмови, сума не змінилася. Для однопотокового світу банк готовий.

## Крок 3. Відчиняємо двері натовпу

Тепер нехай чотири потоки одночасно ганяють гроші між десятьма рахунками. Код банку той самий, лише стиснутий до масиву:

```java run jvm
import java.util.*;
import java.util.concurrent.*;

public class Main {
    static final long[] balance = new long[10];

    static void transfer(int from, int to, long sum) {
        if (balance[from] < sum) return;
        balance[from] -= sum;
        balance[to] += sum;
    }

    public static void main(String[] args) throws Exception {
        Arrays.fill(balance, 1_000_00);
        long before = Arrays.stream(balance).sum();

        var pool = Executors.newFixedThreadPool(4);
        for (int t = 0; t < 4; t++) {
            pool.submit(() -> {
                var random = ThreadLocalRandom.current();
                for (int i = 0; i < 500_000; i++) {
                    transfer(random.nextInt(10), random.nextInt(10),
                            random.nextLong(1, 100));
                }
            });
        }
        pool.shutdown();
        pool.awaitTermination(10, TimeUnit.SECONDS);

        long after = Arrays.stream(balance).sum();
        System.out.println("було   " + before);
        System.out.println("стало  " + after);
        System.out.println("різниця " + (after - before));
    }
}
```
```output any
було   1000000
стало  1181907
різниця 181907
```

Банк надрукував грошей. Наступного разу міг би й загубити: `balance[to] += sum` — це прочитати, додати й записати, і два потоки затирають роботу один одного. Стан гонитви, який ми розбирали докладно. Але тут він показує ще й другу біду. Навіть якби кожне `+=` було атомарним, між перевіркою залишку й відніманням хтось устиг би забрати ті самі гроші. Захистити треба *всю дію*, від перевірки до запису.

:::quiz
Колега пропонує замінити `long balance` на `AtomicLong`, а `transfer` лишити як є: перевірка, `addAndGet(-sum)`, `addAndGet(sum)`. Які інваріанти тепер під загрозою?
- [ ] Жодного, `AtomicLong` розв'язує обидві проблеми
- [ ] Лише сума на всіх рахунках після завершення потоків
- [x] Залишок може стати від'ємним, а сторонній спостерігач побачить неповну суму
- [ ] Кожен інваріант, бо `addAndGet` не атомарний
! Окремі додавання вже нічого не гублять, тож підсумок наприкінці зійдеться. Але два потоки можуть разом пройти перевірку «вистачає» й зняти двічі. А хто порахує суму між відніманням і додаванням, той не долічиться грошей у дорозі. Атомарні дії не складаються в атомарну операцію самі собою.
:::

## Крок 4. Замок на кожен рахунок і нова біда

Найпростіше — один замок на весь банк. Це правильно, але мільйон клієнтів стане в одну чергу, хоча Оля переказує Іванові, а Петро — Марії, і заважати одне одному їм нема чого. Тож дамо замок кожному рахунку й братимемо два: відправника та отримувача.

```java
from.lock.lock();
try {
    to.lock.lock();
    try { /* перевірити й переказати */ }
    finally { to.lock.unlock(); }
} finally { from.lock.unlock(); }
```

Гроші більше не губляться. Зате одного дня банк зупиниться. Оля переказує Іванові тієї самої миті, коли Іван — Олі:

```text
 потік А: 1 → 2          потік Б: 2 → 1
 бере замок 1            бере замок 2
 чекає замок 2  ◀──────▶ чекає замок 1
          обоє чекатимуть вічно
```

Відтворімо це навмисно й попросимо JVM поставити діагноз. Бар'єр подбає, щоб обидва потоки встигли взяти по першому замку, тож дедлок станеться щоразу, а не як пощастить. Потоки зробимо daemon, інакше вони не дали б програмі завершитися:

```java run jvm
import java.lang.management.ManagementFactory;
import java.util.concurrent.*;
import java.util.concurrent.locks.*;

public class Main {
    static final Lock[] locks =
            { new ReentrantLock(), new ReentrantLock() };
    static final CyclicBarrier together = new CyclicBarrier(2);

    static void transfer(int from, int to) {
        locks[from].lock();
        try {
            together.await();           // обидва взяли по одному
            locks[to].lock();
            System.out.println("сюди ніхто не дійде");
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    public static void main(String[] args) throws Exception {
        Thread.ofPlatform().daemon().start(() -> transfer(0, 1));
        Thread.ofPlatform().daemon().start(() -> transfer(1, 0));

        var threads = ManagementFactory.getThreadMXBean();
        for (int i = 0; i < 500; i++) {
            long[] stuck = threads.findDeadlockedThreads();
            if (stuck != null) {
                System.out.println("дедлок, потоків: " + stuck.length);
                return;
            }
            Thread.sleep(20);
        }
        System.out.println("дедлоку не знайдено");
    }
}
```
```output
дедлок, потоків: 2
```

Одну з чотирьох умов дедлоку, кільце очікування, розриває **єдиний порядок**. Нехай усі потоки завжди беруть замок із меншим номером рахунку першим, хоч би в який бік ішли гроші. Тоді потік, що тримає замок 2, ніколи не чекає на замок 1, і кільцю нема звідки взятися.

## Крок 5. Журнал, який усе пам'ятає

Залишок 5820 гривень сам по собі нічого не пояснює. Справжні банки зберігають насамперед *операції*, а залишок уважають їхнім наслідком. Ми теж додамо запис про кожен рух. Важливе слово — *де*: усередині замків, разом зі зміною. Якщо записувати після `unlock`, хтось побачить нові залишки без пояснення.

З журналу можна порахувати всі залишки заново, від нуля. Якщо відповідь збіглася, банк доводить свою чесність:

```java
Map<Integer, Money> replay() {
    Map<Integer, Money> result = new TreeMap<>();
    for (Entry entry : journal) {
        switch (entry) {
            case Entry.Opened o -> result.put(o.id(), o.initial());
            case Entry.Moved m -> {
                result.merge(m.from(), m.sum(), Money::minus);
                result.merge(m.to(), m.sum(), Money::plus);
            }
        }
    }
    return result;
}
```

`switch` тут без `default`, і це навмисно. Коли завтра з'явиться операція «комісія», компілятор сам приведе вас у це місце.

Сам журнал — `ConcurrentLinkedQueue`: різні пари рахунків пишуть у нього одночасно, під різними замками.

## Крок 6. Усе разом і під навантаженням

Остання деталь — `total()`. Якщо просто обійти рахунки під час роботи, можна застати гроші в дорозі. Правильний знімок потребує всіх замків одразу, і брати їх треба в тому самому порядку, за номерами. Рахунки в `TreeMap` уже впорядковані. А щоб карта не змінювалася під час обходу, набір рахунків ми задаємо при створенні банку.

Перевіряти будемо жорстко. Чотири потоки переказують навмання, а **аудитор** увесь цей час рахує суму й кричить, якщо вона хоч раз не зійдеться.

```java run jvm
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.concurrent.locks.*;

public class Main {
    record Money(long kopecks) implements Comparable<Money> {
        static final Money ZERO = new Money(0);
        Money plus(Money o) {
            return new Money(Math.addExact(kopecks, o.kopecks));
        }
        Money minus(Money o) {
            return new Money(Math.subtractExact(kopecks, o.kopecks));
        }
        public int compareTo(Money o) {
            return Long.compare(kopecks, o.kopecks);
        }
        public String toString() { return kopecks + " коп."; }
    }

    enum State { ACTIVE, FROZEN }

    sealed interface Entry {
        record Opened(int id, Money initial) implements Entry { }
        record Moved(int from, int to, Money sum) implements Entry { }
    }

    static class BankException extends RuntimeException {
        BankException(String message) { super(message); }
    }
    static class NoSuchAccount extends BankException {
        NoSuchAccount(int id) { super("немає рахунку " + id); }
    }
    static class NotEnoughMoney extends BankException {
        NotEnoughMoney(int id, Money has, Money needs) {
            super("на рахунку " + id + " лише " + has
                    + ", а треба " + needs);
        }
    }

    private static class Account {
        final int id;
        final Lock lock = new ReentrantLock();
        Money balance;                      // під lock
        State state = State.ACTIVE;         // під lock
        Account(int id, Money balance) {
            this.id = id;
            this.balance = balance;
        }
    }

    static class Bank {
        private final NavigableMap<Integer, Account> accounts;
        private final Queue<Entry> journal =
                new ConcurrentLinkedQueue<>();

        Bank(Map<Integer, Money> initial) {
            var map = new TreeMap<Integer, Account>();
            initial.forEach((id, money) -> {
                map.put(id, new Account(id, money));
                journal.add(new Entry.Opened(id, money));
            });
            accounts = Collections.unmodifiableNavigableMap(map);
        }

        private Account find(int id) {
            Account a = accounts.get(id);
            if (a == null) {
                throw new NoSuchAccount(id);
            }
            return a;
        }

        void transfer(int fromId, int toId, Money sum) {
            if (sum.compareTo(Money.ZERO) <= 0 || fromId == toId) {
                throw new BankException("безглуздий переказ");
            }
            Account from = find(fromId);
            Account to = find(toId);
            Account first = fromId < toId ? from : to;
            Account second = first == from ? to : from;

            first.lock.lock();
            try {
                second.lock.lock();
                try {
                    move(from, to, sum);
                } finally {
                    second.lock.unlock();
                }
            } finally {
                first.lock.unlock();
            }
        }

        /** Викликати, лише тримаючи обидва замки. */
        private void move(Account from, Account to, Money sum) {
            if (from.state == State.FROZEN
                    || to.state == State.FROZEN) {
                throw new BankException("рахунок заморожено");
            }
            if (from.balance.compareTo(sum) < 0) {
                throw new NotEnoughMoney(from.id, from.balance, sum);
            }
            Money left = from.balance.minus(sum);
            Money right = to.balance.plus(sum);  // може кинути виняток
            from.balance = left;
            to.balance = right;
            journal.add(new Entry.Moved(from.id, to.id, sum));
        }

        void freeze(int id) {
            Account a = find(id);
            a.lock.lock();
            try {
                a.state = State.FROZEN;
            } finally {
                a.lock.unlock();
            }
        }

        /** Знімок усіх залишків в одну мить. */
        Map<Integer, Money> snapshot() {
            for (Account a : accounts.values()) a.lock.lock();
            try {
                Map<Integer, Money> result = new TreeMap<>();
                accounts.forEach((id, a) -> result.put(id, a.balance));
                return result;
            } finally {
                for (Account a : accounts.values()) a.lock.unlock();
            }
        }

        Money total() {
            return snapshot().values().stream()
                    .reduce(Money.ZERO, Money::plus);
        }

        Map<Integer, Money> replay() {
            Map<Integer, Money> result = new TreeMap<>();
            for (Entry entry : journal) {
                switch (entry) {
                    case Entry.Opened o ->
                            result.put(o.id(), o.initial());
                    case Entry.Moved m -> {
                        result.merge(m.from(), m.sum(), Money::minus);
                        result.merge(m.to(), m.sum(), Money::plus);
                    }
                }
            }
            return result;
        }
    }

    static void check(String what, boolean ok) {
        System.out.println((ok ? "[ок]     " : "[ПРОВАЛ] ") + what);
    }

    public static void main(String[] args) throws Exception {
        Map<Integer, Money> initial = new TreeMap<>();
        for (int id = 1; id <= 10; id++) {
            initial.put(id, new Money(1_000_00));
        }
        Bank bank = new Bank(initial);
        Money before = bank.total();

        var pool = Executors.newFixedThreadPool(5);
        var running = new AtomicBoolean(true);
        Future<Integer> auditor = pool.submit(() -> {
            int wrong = 0;
            while (running.get()) {
                if (!bank.total().equals(before)) wrong++;
            }
            return wrong;
        });

        List<Future<Integer>> clerks = new ArrayList<>();
        for (int t = 0; t < 4; t++) {
            int seed = t;
            clerks.add(pool.submit(() -> {
                Random random = new Random(seed);
                int refused = 0;
                for (int i = 0; i < 10_000; i++) {
                    try {
                        bank.transfer(1 + random.nextInt(10),
                                1 + random.nextInt(10),
                                new Money(1 + random.nextInt(900_00)));
                    } catch (BankException e) {
                        refused++;
                    }
                }
                return refused;
            }));
        }
        int refused = 0;
        for (var clerk : clerks) refused += clerk.get();
        running.set(false);

        check("аудитор жодного разу не помилився", auditor.get() == 0);
        check("сума та сама", bank.total().equals(before));
        check("немає від'ємних залишків", bank.snapshot().values()
                .stream().allMatch(m -> m.kopecks() >= 0));
        check("журнал пояснює залишки",
                bank.replay().equals(bank.snapshot()));
        check("були й відмови, і перекази",
                refused > 0 && refused < 40_000);

        bank.freeze(3);
        try {
            bank.transfer(1, 3, new Money(1));
        } catch (BankException e) {
            check("відмова: " + e.getMessage(), true);
        }
        try {
            bank.transfer(1, 99, new Money(1));
        } catch (NoSuchAccount e) {
            check("відмова: " + e.getMessage(), true);
        }
        pool.shutdown();
    }
}
```
```output
[ок]     аудитор жодного разу не помилився
[ок]     сума та сама
[ок]     немає від'ємних залишків
[ок]     журнал пояснює залишки
[ок]     були й відмови, і перекази
[ок]     відмова: рахунок заморожено
[ок]     відмова: немає рахунку 99
```

Програма довга, але в ній немає жодного рядка, якого ви б не розуміли. Пройдімося по місцях, де легко помилитися.

**`move` спершу рахує, потім присвоює.** Якби `to.balance.plus(sum)` кинуло виняток переповнення вже після того, як гроші знято, інваріант 3 було б порушено. Обчислення, що може впасти, стоїть до першої зміни.

**Поля `balance` і `state` не `volatile`.** Їх читають і пишуть лише під замком рахунку, а замок дає і взаємне виключення, і видимість. Коментар «під lock» поруч із полем нагадує про цю угоду наступному читачеві.

**Замки беруть до `try`.** Якщо `lock()` не вдався, відпускати нічого, і `unlock` у `finally` кинув би `IllegalMonitorStateException`.

> [!WARNING]
> У `snapshot` сховано умовність: якщо посеред циклу `lock()` щось обірветься, узяті замки лишаться закритими. Для `ReentrantLock.lock()` це майже неможливо, адже він не реагує на переривання. Із `lockInterruptibly` чи `tryLock` тут довелося б пам'ятати, які саме замки вже взято, і відпускати тільки їх.

:::quiz
Чому `transfer` забороняє `fromId == toId`, хоча `ReentrantLock` дозволяє взяти той самий замок двічі?
- [ ] Інакше потік заблокує сам себе
- [x] `move` порахував би `left` і `right` від того самого залишку, і другий запис створив би гроші з повітря
- [ ] `TreeMap` не дозволяє двічі отримати той самий рахунок
- [ ] Це потрібно лише для гарного журналу
! З реентерабельним замком дедлоку не буде, але `from` і `to` — це той самий об'єкт. Після `from.balance = left` рядок `to.balance = right` перепише його на «початкове плюс сума». Переказав собі сто гривень і маєш на сто більше. Такі крайові випадки й ловлять тести.
:::

## Що далі

Наш банк живе в пам'яті й зникає разом із процесом. Ось що можна додати.

- **Збереження.** Журнал уже містить усю правду, лишилося писати його на диск *до* зміни залишків. Рівно це зробить наступний за сервером проєкт.
- **Повторні запити.** Телефон надіслав переказ, зв'язок урвався, телефон надіслав ще раз. Щоб гроші не пішли двічі, клієнт додає унікальний ключ операції, а банк пам'ятає виконані ключі. У розділі про обробку помилок ми таке вже будували.
- **Бази даних.** У справжньому банку замки на рядки бере база, а `BEGIN … COMMIT` дає «все або нічого». Але дедлоки там такі самі, і порядок за номером рахунку рятує так само.

:::exercise Виписка
Клієнт просить виписку. Напишіть `statement(int id, List<Entry> journal)`, який іде журналом по порядку й для кожної операції, що стосується рахунку `id`, друкує рядок:

- відкриття: `відкрито: 10000`;
- гроші прийшли: `+3000 від 2, залишок 13000`;
- гроші пішли: `-500 до 3, залишок 12500`.

Чужі операції пропускайте. Суми друкуйте в копійках, без форматування.

@hint Тримайте змінну `balance` і міняйте її перед друком рядка.
@hint У `switch` зручні умови `when`: `case Moved m when m.from() == id -> …`.
@hint Компілятор вимагатиме гілку для решти `Moved`. Порожнє тіло `{ }` — цілком чесна відповідь.

```java starter
import java.util.*;

public class Main {
    sealed interface Entry { }
    record Opened(int id, long initial) implements Entry { }
    record Moved(int from, int to, long sum) implements Entry { }

    static void statement(int id, List<Entry> journal) {
        // TODO
    }

    public static void main(String[] args) {
        List<Entry> journal = List.of(
                new Opened(1, 10_000), new Opened(2, 5_000),
                new Opened(3, 0), new Moved(2, 1, 3_000),
                new Moved(2, 3, 1_000), new Moved(1, 3, 500));
        for (int id = 1; id <= 3; id++) {
            System.out.println("рахунок " + id);
            statement(id, journal);
        }
    }
}
```
```java solution
import java.util.*;

public class Main {
    sealed interface Entry { }
    record Opened(int id, long initial) implements Entry { }
    record Moved(int from, int to, long sum) implements Entry { }

    static void statement(int id, List<Entry> journal) {
        long balance = 0;
        for (Entry entry : journal) {
            switch (entry) {
                case Opened o when o.id() == id -> {
                    balance = o.initial();
                    System.out.println("відкрито: " + balance);
                }
                case Moved m when m.to() == id -> {
                    balance += m.sum();
                    System.out.println("+" + m.sum() + " від "
                            + m.from() + ", залишок " + balance);
                }
                case Moved m when m.from() == id -> {
                    balance -= m.sum();
                    System.out.println("-" + m.sum() + " до "
                            + m.to() + ", залишок " + balance);
                }
                case Opened o -> { }
                case Moved m -> { }
            }
        }
    }

    public static void main(String[] args) {
        List<Entry> journal = List.of(
                new Opened(1, 10_000), new Opened(2, 5_000),
                new Opened(3, 0), new Moved(2, 1, 3_000),
                new Moved(2, 3, 1_000), new Moved(1, 3, 500));
        for (int id = 1; id <= 3; id++) {
            System.out.println("рахунок " + id);
            statement(id, journal);
        }
    }
}
```
```output
рахунок 1
відкрито: 10000
+3000 від 2, залишок 13000
-500 до 3, залишок 12500
рахунок 2
відкрито: 5000
-3000 до 1, залишок 2000
-1000 до 3, залишок 1000
рахунок 3
відкрито: 0
+1000 від 2, залишок 1000
+500 від 1, залишок 1500
```
:::

:::exercise Зарплатна відомість
Фірма платить усім працівникам одним махом: або зарплату отримали всі, або ніхто. Допишіть `payAll(int from, Map<Integer, Long> salaries)`: якщо на рахунку `from` вистачає грошей на всю суму, перекажіть кожному його частину й поверніть `true`, інакше нічого не змінюйте й поверніть `false`.

Метод викликають з багатьох потоків, зокрема дві фірми платять одна одній, тож замки всіх учасників треба взяти в порядку номерів. Програма перевіряє суму й друкує результати.

@hint Зберіть усі номери, разом із `from`, у `TreeSet<Integer>`: він і впорядкує, і прибере повтори.
@hint Візьміть усі замки в циклі, а у `finally` відпустіть усі.
@hint Перевірка залишку має стояти після взяття замків, а не до.

```java starter jvm
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.locks.*;

public class Main {
    static final int N = 6;
    static final long[] balance = new long[N];
    static final Lock[] locks = new Lock[N];

    static boolean payAll(int from, Map<Integer, Long> salaries) {
        return false;       // TODO
    }

    public static void main(String[] args) throws Exception {
        for (int i = 0; i < N; i++) locks[i] = new ReentrantLock();
        balance[0] = 1_000;
        balance[1] = 1_000;
        System.out.println(payAll(0, Map.of(2, 600L, 3, 500L)));
        System.out.println(Arrays.toString(balance));
        System.out.println(payAll(0, Map.of(2, 600L, 3, 400L)));
        System.out.println(Arrays.toString(balance));

        balance[0] = 1_000;
        var pool = Executors.newFixedThreadPool(2);
        for (int t = 0; t < 2; t++) {
            int me = t;
            pool.submit(() -> {
                for (int i = 0; i < 5_000; i++) {
                    payAll(me, Map.of(1 - me, 3L, 4, 1L));
                    payAll(4, Map.of(me, 1L));
                }
            });
        }
        pool.shutdown();
        System.out.println(pool.awaitTermination(
                10, TimeUnit.SECONDS));
        System.out.println(Arrays.stream(balance).sum());
    }
}
```
```java solution jvm
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.locks.*;

public class Main {
    static final int N = 6;
    static final long[] balance = new long[N];
    static final Lock[] locks = new Lock[N];

    static boolean payAll(int from, Map<Integer, Long> salaries) {
        var ids = new TreeSet<>(salaries.keySet());
        ids.add(from);
        for (int id : ids) locks[id].lock();
        try {
            long all = salaries.values().stream()
                    .mapToLong(Long::longValue).sum();
            if (balance[from] < all) return false;
            balance[from] -= all;
            salaries.forEach((id, sum) -> balance[id] += sum);
            return true;
        } finally {
            for (int id : ids) locks[id].unlock();
        }
    }

    public static void main(String[] args) throws Exception {
        for (int i = 0; i < N; i++) locks[i] = new ReentrantLock();
        balance[0] = 1_000;
        balance[1] = 1_000;
        System.out.println(payAll(0, Map.of(2, 600L, 3, 500L)));
        System.out.println(Arrays.toString(balance));
        System.out.println(payAll(0, Map.of(2, 600L, 3, 400L)));
        System.out.println(Arrays.toString(balance));

        balance[0] = 1_000;
        var pool = Executors.newFixedThreadPool(2);
        for (int t = 0; t < 2; t++) {
            int me = t;
            pool.submit(() -> {
                for (int i = 0; i < 5_000; i++) {
                    payAll(me, Map.of(1 - me, 3L, 4, 1L));
                    payAll(4, Map.of(me, 1L));
                }
            });
        }
        pool.shutdown();
        System.out.println(pool.awaitTermination(
                10, TimeUnit.SECONDS));
        System.out.println(Arrays.stream(balance).sum());
    }
}
```
```output
false
[1000, 1000, 0, 0, 0, 0]
true
[0, 1000, 600, 400, 0, 0]
true
3000
```
:::

## Підсумок

- Спершу домен: `record` для грошей і подій, `enum` для станів, `sealed` для скінченного набору операцій. Половина помилок зникає ще на компіляції.
- Сформулюйте інваріанти словами до першого рядка коду. Потім вони стануть тестами.
- Захищати треба дію цілком: перевірку, зміну й запис у журнал під тими самими замками.
- Кілька замків беруть в одному порядку, для всіх і завжди.
- Журнал операцій дозволяє перерахувати стан із нуля й довести, що він правильний.

Банк є, але клієнти до нього поки не достукаються. Наступний проєкт відчинить двері в мережу: напишемо HTTP-сервер.
