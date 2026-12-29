# ReadWriteLock і StampedLock

Уявіть довідник курсів валют. Його читають тисячу разів на секунду, а оновлюють раз на хвилину. Якщо захистити його звичайним замком, читачі стоятимуть у черзі одне за одним, хоча жоден із них нічого не псує. Двоє людей можуть спокійно читати ту саму дошку оголошень. Проблема виникає тільки тоді, коли хтось підходить із маркером.

Виходить, замок забороняє більше, ніж треба. Гонитва даних неможлива без *запису*, тож читачам можна дозволити працювати разом. Для цього в пакеті є два інструменти: зрозумілий `ReentrantReadWriteLock` і хитрий `StampedLock`. А наприкінці уроку буде чесна розмова про те, чому жоден із них часто не потрібен.

## Один замок, дві двері

`ReadWriteLock` — це пара замків, що знають один про одного. Правило вміщується в таблицю:

| Хто всередині | Прийшов читач | Прийшов письменник |
|---|---|---|
| нікого | заходить | заходить |
| читачі | заходить | чекає |
| письменник | чекає | чекає |

Кажуть, що замок читання **спільний** (shared), а замок запису **виключний** (exclusive). Переконаймося, що читачі справді заходять разом. Перший читач тримає свій замок, а інші спробують приєднатися:

```java run jvm
import java.util.concurrent.locks.ReentrantReadWriteLock;

public class Main {
    static final ReentrantReadWriteLock lock = new ReentrantReadWriteLock();

    static void visitor() {
        boolean read = lock.readLock().tryLock();
        System.out.println("  читати:  " + (read ? "можна" : "зайнято"));
        if (read) lock.readLock().unlock();

        boolean write = lock.writeLock().tryLock();
        System.out.println("  писати:  " + (write ? "можна" : "зайнято"));
        if (write) lock.writeLock().unlock();
    }

    static void inOtherThread() throws InterruptedException {
        Thread thread = new Thread(() -> visitor());
        thread.start();
        thread.join();
    }

    public static void main(String[] args) throws InterruptedException {
        System.out.println("нікого немає");
        inOtherThread();

        lock.readLock().lock();
        System.out.println("усередині читач");
        inOtherThread();
        lock.readLock().unlock();

        lock.writeLock().lock();
        System.out.println("усередині письменник");
        inOtherThread();
        lock.writeLock().unlock();
    }
}
```
```output
нікого немає
  читати:  можна
  писати:  можна
усередині читач
  читати:  можна
  писати:  зайнято
усередині письменник
  читати:  зайнято
  писати:  зайнято
```

Вивід слово в слово повторює таблицю.

> [!NOTE]
> Правило «читачі заходять до читачів» має виняток. Уявіть потік читачів, що не вривається: письменник не дочекався б своєї черги ніколи. Тому, якщо першим у черзі вже стоїть письменник, новий `readLock().lock()` стане *за ним*, хоча всередині самі читачі. А `tryLock()` без часу, як у нашому досліді, на чергу не зважає.

А ось як це виглядає в типовому коді, тобто в довіднику курсів:

```java run
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.locks.ReadWriteLock;
import java.util.concurrent.locks.ReentrantReadWriteLock;

public class Main {
    static class Rates {
        private final Map<String, Integer> kopiykas = new TreeMap<>();
        private final ReadWriteLock lock = new ReentrantReadWriteLock();

        int get(String currency) {
            lock.readLock().lock();
            try {
                return kopiykas.getOrDefault(currency, 0);
            } finally {
                lock.readLock().unlock();
            }
        }

        void replaceAll(Map<String, Integer> fresh) {
            lock.writeLock().lock();
            try {
                kopiykas.clear();           // читач цього не побачить
                kopiykas.putAll(fresh);
            } finally {
                lock.writeLock().unlock();
            }
        }
    }

    public static void main(String[] args) {
        Rates rates = new Rates();
        rates.replaceAll(Map.of("USD", 4150, "EUR", 4820));
        System.out.println("USD: " + rates.get("USD"));
        System.out.println("EUR: " + rates.get("EUR"));
    }
}
```
```output
USD: 4150
EUR: 4820
```

Між `clear()` і `putAll()` довідник порожній, але жоден читач цього не застане: доки письменник усередині, усі чекають. Замок захищає не окрему операцію, а **проміжок**, коли дані неузгоджені.

> [!NOTE]
> Читання теж потрібно захищати. Спокуса не брати замок у `get()` («я ж нічого не змінюю») повертає всі біди без синхронізації: можна побачити недороблену структуру або взагалі не помітити нових даних.

## Чому не можна «підвищитися»

Поширений сценарій: читач виявив, що даних немає, і хоче їх додати. Рука сама тягнеться взяти замок запису, не відпускаючи замка читання. Спробуймо, щоправда, обережно, через `tryLock`:

```java run
var lock = new java.util.concurrent.locks.ReentrantReadWriteLock();

lock.readLock().lock();
System.out.println("читання → запис: " + lock.writeLock().tryLock());
lock.readLock().unlock();

lock.writeLock().lock();
System.out.println("запис → читання: " + lock.readLock().tryLock());
lock.writeLock().unlock();
System.out.println("лишилося читачів: " + lock.getReadLockCount());
System.out.println("письменник є: " + lock.isWriteLocked());
```
```output
читання → запис: false
запис → читання: true
лишилося читачів: 1
письменник є: false
```

З `lock()` замість `tryLock()` перший рядок завис би назавжди. Потік чекав би, доки вийдуть усі читачі, а один із цих читачів — він сам. І навіть якби розробники зробили виняток для єдиного читача, лишалася б біда з двома: обидва тримають читання, обидва хочуть запис, кожен чекає на другого. Класичний дедлок. Тому **підвищення** (upgrade) заборонено взагалі.

Правильна послідовність така: відпустити читання, взяти запис і **перевірити ще раз**. Поки ми були без замка, дані міг додати хтось інший.

```java
String load(String key) {
    lock.readLock().lock();
    try {
        String cached = cache.get(key);
        if (cached != null) return cached;
    } finally {
        lock.readLock().unlock();
    }
    lock.writeLock().lock();        // тут уже міг хтось побувати
    try {
        String cached = cache.get(key);
        if (cached == null) {
            cached = readFromDisk(key);
            cache.put(key, cached);
        }
        return cached;
    } finally {
        lock.writeLock().unlock();
    }
}
```

У зворотний бік усе гаразд, і це корисно. **Зниження** (downgrade): письменник бере замок читання, а потім відпускає запис. Він переходить у читачі, не даючи нікому вклинитися між змінами й подальшим читанням. Так роблять, коли після короткого оновлення довго формують звіт саме з *цих* даних.

```java
lock.writeLock().lock();
try {
    prices.putAll(fresh);
    lock.readLock().lock();         // беремо читання, ще тримаючи запис
} finally {
    lock.writeLock().unlock();      // тепер ми звичайний читач
}
try {
    printReport(prices);            // інші читачі вже поруч
} finally {
    lock.readLock().unlock();
}
```

:::quiz
Два потоки одночасно тримають замок читання `ReentrantReadWriteLock`, і обидва викликають `writeLock().lock()`. Що станеться?
- [ ] Перший отримає запис, другий зачекає
- [ ] Обидва отримають `IllegalMonitorStateException`
- [ ] Обидва почнуть писати, і виникне гонитва
- [x] Обидва заснуть назавжди
! Запис надають тільки тоді, коли не лишилося жодного читача. Кожен із потоків сам є читачем і не відпустить свій замок, доки не отримає запис. Винятку замок не кидає, тож дедлок буде мовчазним.
:::

## Ціна обліку

Здавалося б, читачі тепер зовсім не заважають одне одному. На жаль, заважають. Щоб письменник знав, чи можна заходити, замок має *рахувати* читачів. Кожен `readLock().lock()` змінює спільний лічильник, і кожен `unlock()` теж.

> [!DEEP]
> Усередині той самий AQS з одним `int state`. У старших 16 бітах лежить кількість захоплень на читання, у молодших 16 — глибина захоплення на запис. Звідси дивне обмеження з документації: не більше ніж 65 535 рекурсивних записів і стільки ж читань. Коли десять ядер роблять по два атомарні записи в одне поле, рядок кешу з цим полем мандрує між ядрами, і вони чекають уже не на замок, а на пам'ять.

Якщо під замком читання ви робите щось коротке, як-от `map.get`, то облік коштує дорожче, ніж саме читання. Виграш з'являється, коли читання **довге** (обійти велику структуру, скласти звіт), читачів **багато**, а записів **мало**. Якщо хоч одна умова не виконується, звичайний замок буде не гіршим, а то й швидшим.

## StampedLock: прочитати й перевірити

У Java 8 з'явився радикальніший підхід. Що, як читач узагалі не залишатиме слідів? Прочитає дані на свій страх і ризик, а *потім* перевірить, чи не писав хтось саме тоді. Не писав — результат добрий. Писав — викинути прочитане й спробувати чесно.

Так працює **оптимістичне читання** у `StampedLock`. Кожна операція тут повертає *штамп* — число типу `long`, схоже на номер версії. Запис змінює версію, і `validate(штамп)` каже, чи лишилася вона тією самою.

```java run
import java.util.concurrent.locks.StampedLock;

public class Main {
    static class Point {
        private final StampedLock lock = new StampedLock();
        private double x, y;

        void move(double dx, double dy) {
            long stamp = lock.writeLock();
            try {
                x += dx;
                y += dy;
            } finally {
                lock.unlockWrite(stamp);
            }
        }

        double distance() {
            long stamp = lock.tryOptimisticRead();
            double cx = x;                  // 1. копіюємо в локальні
            double cy = y;
            if (!lock.validate(stamp)) {    // 2. чи ніхто не писав?
                stamp = lock.readLock();    // 3. писали: читаємо чесно
                try {
                    cx = x;
                    cy = y;
                } finally {
                    lock.unlockRead(stamp);
                }
            }
            return Math.sqrt(cx * cx + cy * cy);   // 4. рахуємо
        }
    }

    public static void main(String[] args) {
        Point point = new Point();
        point.move(3, 4);
        System.out.println(point.distance());
        point.move(3, 4);
        System.out.println(point.distance());
    }
}
```
```output
5.0
10.0
```

Порядок кроків тут важить усе. Спершу штамп, потім копіювання полів у локальні змінні, потім перевірка, і лише *після* неї обчислення. Поки `validate` не сказав `true`, прочитані `cx` і `cy` можуть бути з різних епох: x уже новий, а y ще старий.

```text
читач:      штамп=7  x      y      validate(7)? ні
              │      │      │         │
письменник:   ·   x=6 ── y=8 ·   версія 7 → 8
```

Побачити провалену перевірку легко навіть в одному потоці: візьмемо штамп, а запис зробимо самі.

```java run
var lock = new java.util.concurrent.locks.StampedLock();

long before = lock.tryOptimisticRead();
System.out.println("спокійно: " + lock.validate(before));

long write = lock.writeLock();
System.out.println("під час запису: " + (lock.tryOptimisticRead() == 0));
lock.unlockWrite(write);

System.out.println("старий штамп: " + lock.validate(before));
System.out.println("новий штамп: " + lock.validate(lock.tryOptimisticRead()));
```
```output
спокійно: true
під час запису: true
старий штамп: false
новий штамп: true
```

Нуль як штамп означає «зараз хтось пише», і `validate(0)` завжди дає `false`.

> [!WARNING]
> В оптимістичному режимі не можна ходити за посиланнями й індексами так, ніби все гаразд. Прочитали `size` від нового масиву, а `array` старий — і маєте `ArrayIndexOutOfBoundsException` *ще до* перевірки. Копіюйте кілька примітивних полів, перевіряйте, а тоді користуйтеся. Якщо логіка складніша, беріть справжній замок читання.

### Чим доводиться платити

Швидкість куплено за рахунок зручності й безпеки.

- `StampedLock` **не реентерабельний**. Потік, що тримає запис і викликає інший метод під тим самим замком, засне назавжди, чекаючи сам на себе.
- У замка немає поняття власника. Штамп — це просто число, і відімкнути ним може інший потік. Замок перевіряє сам штамп, а не те, хто його приніс. Зручно для асинхронного коду, але якщо чужий потік відімкне ваш замок, ніхто цього не помітить.
- `Condition` він не підтримує: `asWriteLock().newCondition()` кидає `UnsupportedOperationException`.
- Чесного режиму немає.

Зате є підвищення: `tryConvertToWriteLock(stamp)` спробує перетворити ваш штамп на штамп запису й поверне 0, якщо не вийшло. Оскільки метод не чекає, а чесно відмовляє, дедлок, який ми щойно розбирали, тут не виникає.

:::quiz
Програміст написав так: `long s = lock.tryOptimisticRead(); if (lock.validate(s)) return x + y;`. Що тут не так?
- [x] Поля читаються після перевірки, тож вона нічого не гарантує про прочитане
- [ ] Не викликано `unlockRead(s)`
- [ ] `validate` можна викликати, лише тримаючи замок запису
- [ ] Нічого, це правильний взірець
! Між `validate` і читанням `x` та `y` письменник може встигнути змінити одне з полів. Спершу копіюємо, потім перевіряємо копії. Відпускати нічого не треба: оптимістичне читання замка не захоплює, а `validate` доступний кожному.
:::

## Коли обійтися без усього цього

Згадайте довідник курсів. Його оновлюють *цілком* і рідко. Навіщо тоді замки, якщо в нас є незмінні об'єкти й `volatile`?

```java run
import java.util.Map;

public class Main {
    static class Rates {
        private volatile Map<String, Integer> current = Map.of();

        int get(String currency) {
            return current.getOrDefault(currency, 0);
        }

        void replaceAll(Map<String, Integer> fresh) {
            current = Map.copyOf(fresh);    // один запис посилання
        }
    }

    public static void main(String[] args) {
        Rates rates = new Rates();
        rates.replaceAll(Map.of("USD", 4150, "EUR", 4820));
        System.out.println("USD: " + rates.get("USD"));
    }
}
```
```output
USD: 4150
```

Письменник готує нову мапу осторонь і одним записом у `volatile`-поле показує її світові. Читач бере посилання й спокійно дочитує *той* знімок, який узяв, навіть якщо за мить з'явився новіший. Ніхто нікого не чекає, рахувати читачів не треба, помилитися майже ніде.

| Ситуація | Що взяти |
|---|---|
| Дані рідко змінюються цілком | незмінний знімок + `volatile` |
| Мапа, до якої звертаються за ключем | `ConcurrentHashMap` |
| Довге читання зі складним станом, рідкий запис | `ReentrantReadWriteLock` |
| Кілька чисел, гаряча точка, виміряно | `StampedLock` |
| Не знаєте напевно | `synchronized` або `ReentrantLock` |

> [!TIP]
> `StampedLock` — інструмент для авторів бібліотек. Беріть його, коли профайлер показав, що саме цей замок гальмує програму, а не тому, що назва обіцяє швидкість.

:::exercise Кеш із подвійною перевіркою
Допишіть метод `get` кешу квадратів. Алгоритм:

1. Під замком читання шукаємо ключ у `cache`. Знайшли — повертаємо.
2. Відпускаємо читання, беремо запис і шукаємо **ще раз**.
3. Якщо досі немає, викликаємо `compute(key)`, кладемо результат у `cache` і повертаємо.

Метод `compute` друкує `рахую N`, тож за виводом видно, скільки разів виконувалася робота: для кожного ключа рівно один.

@hint Кожен `lock()` закриваємо власним `try` … `finally`.
@hint Не можна брати запис усередині блоку, який тримає читання: дочекайтеся `finally`.

```java starter
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.locks.ReentrantReadWriteLock;

public class Main {
    static final Map<Integer, Integer> cache = new HashMap<>();
    static final ReentrantReadWriteLock lock = new ReentrantReadWriteLock();

    static int compute(int key) {
        System.out.println("рахую " + key);
        return key * key;
    }

    static int get(int key) {
        // TODO: читання, потім запис із повторною перевіркою
        return compute(key);
    }

    public static void main(String[] args) {
        System.out.println(get(7));
        System.out.println(get(7));
        System.out.println(get(9));
        System.out.println(get(7));
        System.out.println(lock.getReadLockCount() + " " + lock.isWriteLocked());
    }
}
```
```java solution
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.locks.ReentrantReadWriteLock;

public class Main {
    static final Map<Integer, Integer> cache = new HashMap<>();
    static final ReentrantReadWriteLock lock = new ReentrantReadWriteLock();

    static int compute(int key) {
        System.out.println("рахую " + key);
        return key * key;
    }

    static int get(int key) {
        lock.readLock().lock();
        try {
            Integer found = cache.get(key);
            if (found != null) return found;
        } finally {
            lock.readLock().unlock();
        }
        lock.writeLock().lock();
        try {
            Integer found = cache.get(key);
            if (found == null) {
                found = compute(key);
                cache.put(key, found);
            }
            return found;
        } finally {
            lock.writeLock().unlock();
        }
    }

    public static void main(String[] args) {
        System.out.println(get(7));
        System.out.println(get(7));
        System.out.println(get(9));
        System.out.println(get(7));
        System.out.println(lock.getReadLockCount() + " " + lock.isWriteLocked());
    }
}
```
```output
рахую 7
49
49
рахую 9
81
49
0 false
```
:::

## Підсумок

- `ReadWriteLock` пускає багатьох читачів або одного письменника. Виграш є, коли читання довгі й часті, а записи рідкі.
- Із читання в запис перейти не можна, це дедлок. Відпустіть, візьміть запис і перевірте умову ще раз. Навпаки, із запису в читання, можна.
- `StampedLock` вміє читати без захоплення: штамп, копія, `validate`. Він не реентерабельний і не має умов.
- Незмінний знімок у `volatile`-полі часто простіший і швидший за обидва замки.

Останній приклад натякає на дещо цікавіше: обійтися взагалі без замків можна й тоді, коли дані *змінюються*. Як саме, покажуть атомарні класи.
