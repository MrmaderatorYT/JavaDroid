# volatile і подвійна перевірка

Додамо до програми, що зависла в минулому уроці, одне слово:

```java run jvm
public class Main {
    static volatile boolean ready = false;

    public static void main(String[] args) throws InterruptedException {
        Thread reader = new Thread(() -> {
            while (!ready) Thread.onSpinWait();
            System.out.println("побачив!");
        });
        reader.setDaemon(true);
        reader.start();

        Thread.sleep(200);
        ready = true;
        reader.join(5000);
        System.out.println("читач досі чекає: " + reader.isAlive());
    }
}
```
```output
побачив!
читач досі чекає: false
```

Без `volatile` потік крутився вічно, з ним прокидається миттєво. Спокусливо зробити висновок, що `volatile` — це такий легкий `synchronized`, і розставити його всюди. Багато хто так і робить, а потім дивується. Розберімо, що саме обіцяє це слово, чого не обіцяє і як на цій різниці спіткнулося ціле покоління програмістів.

## Дві обіцянки

Модифікатор `volatile` ставлять лише перед *полем* (локальні змінні й так нікому не видно). Він дає дві гарантії.

**Видимість.** Кожне читання повертає найсвіжіше записане значення. Компілятор не має права запам'ятати його в регістрі чи винести читання з циклу.

**Порядок.** Це третє правило з минулого уроку: запис у `volatile` happens-before кожного наступного читання тієї ж змінної. А завдяки транзитивності разом із прапорцем «приїжджає» й усе, що було записано до нього:

```java run jvm
public class Main {
    static int[] data;                  // звичайне поле!
    static int checksum;                // і це теж
    static volatile boolean ready;

    public static void main(String[] args) throws InterruptedException {
        Thread reader = new Thread(() -> {
            while (!ready) Thread.onSpinWait();
            System.out.println("елементів: " + data.length
                    + ", сума: " + checksum);
        });
        reader.start();

        data = new int[]{10, 20, 12};
        checksum = 42;
        ready = true;                   // записуємо ОСТАННІМ
        reader.join();
    }
}
```
```output
елементів: 3, сума: 42
```

`data` і `checksum` не позначені нічим, проте читач гарантовано бачить їх готовими. Ланцюг такий: запис у `data` → запис у `ready` → читання `ready` → читання `data`. Порядок рядків тут має вагу. Якби `ready = true` стояло вище, гарантія зникла б.

```text
 писець                     читач
 data = ...    ─┐
 checksum = 42  │ нижче прапорця
 ready = true ──┴─────────▶ ready == true
   (volatile)               checksum   → 42
                            data       → готовий
```

> [!NOTE]
> Скільки це коштує? Читання `volatile` на сучасних процесорах майже таке ж дешеве, як звичайне. Запис дорожчий, бо процесор мусить подбати про порядок. Головна втрата непряма: компілятор позбавляється багатьох оптимізацій навколо такої змінної.

## Чого volatile не вміє

А тепер лічильник із першого уроку розділу. Позначмо його `volatile`:

```java run jvm
public class Main {
    static volatile int counter = 0;

    public static void main(String[] args) throws InterruptedException {
        Runnable sell = () -> {
            for (int i = 0; i < 100_000; i++) counter++;
        };
        Thread first = new Thread(sell);
        Thread second = new Thread(sell);
        first.start();
        second.start();
        first.join();
        second.join();
        System.out.println("очікували 200000, вийшло " + counter);
    }
}
```
```output any
очікували 200000, вийшло 131758
```

Тепер кожне читання справді свіже, а результат усе одно хибний. Бо `counter++` лишився *трьома* кроками. Обидва потоки читають свіжу п'ятірку, обидва додають, обидва записують шістку. `volatile` робить видимими окремі читання й записи, але не склеює їх. Іншими словами, він не дає **атомарності** (atomicity) складеної дії.

Коли ж його достатньо? Коли нове значення *не залежить* від старого або коли пише лише один потік:

| Ситуація | `volatile` вистачить? |
|---|---|
| прапорець «зупинися» чи «готово» | так |
| один потік публікує нову конфігурацію, решта читає | так |
| лічильник, який збільшують кілька потоків | ні, потрібен замок або `AtomicInteger` |
| «якщо порожньо, то створити» | ні |
| два поля, пов'язані правилом | ні: між двома записами хтось прочитає |

:::quiz
Поле `volatile int max` тримає найбільшу побачену температуру. Кілька потоків виконують `if (t > max) max = t;`. Чи є помилка?
- [ ] Ні: `volatile` гарантує свіже значення під час порівняння
- [x] Так: між порівнянням і записом інший потік може записати більше значення, і його затруть меншим
- [ ] Ні: присвоєння `int` неподільне
- [ ] Так, але лише для типу `double`
! Це «перевірив, подіяв». Потік A бачить max = 10 і хоче записати 20, потік B встигає записати 30, після чого A кладе свої 20. Кожна дія окремо видима й неподільна, а разом вони дають хибний максимум. Тут потрібен замок або `AtomicInteger.accumulateAndGet`.
:::

## Ледаче створення

Перейдімо до знаменитої історії. Є об'єкт, дорогий у створенні, скажімо словник на мегабайт. Хочемо створити його *лише коли знадобиться* і *лише один раз*. Без потоків це тривіально:

```java
static Dictionary instance;

static Dictionary get() {
    if (instance == null) instance = new Dictionary();
    return instance;
}
```

З потоками маємо «перевірив, подіяв»: двоє побачать `null`, і словників буде два. Додаємо `synchronized` до методу, і все правильно:

```java
static synchronized Dictionary get() {
    if (instance == null) instance = new Dictionary();
    return instance;
}
```

Але замок потрібен лише першого разу, а платимо за нього завжди, навіть коли словник давно готовий. Хтось дотепний придумав: перевірмо спершу *без замка*, і лише коли там `null`, беремо замок і перевіряємо ще раз. Так народилася **подвійна перевірка** (double-checked locking):

```java
static Dictionary instance;               // ЗЛАМАНО

static Dictionary get() {
    if (instance == null) {               // 1: без замка
        synchronized (Main.class) {
            if (instance == null) {       // 2: під замком
                instance = new Dictionary();
            }
        }
    }
    return instance;
}
```

Друга перевірка потрібна, бо поки ми чекали на замок, інший міг усе створити. Виглядає бездоганно. Цей прийом роками передруковували книжки, доки знавці моделі пам'яті не показали, що він зламаний.

Згадайте три кроки `new` з минулого уроку: виділити пам'ять, виконати конструктор, записати посилання. Кроки 2 і 3 дозволено переставити. Тоді:

```text
 потік A (під замком)            потік B (перевірка 1)
 виділив пам'ять
 instance = адреса
                                 instance != null!
                                 return instance
                                 instance.find("кіт")
                                   → словник порожній
 конструктор заповнює словник
```

Потік B замка не брав, тому жоден зв'язок happens-before його не захищає. Він дістає посилання на недобудований об'єкт. Найгірше те, що на x86 помилка проявлялася дуже рідко, тож скептики роками вимагали доказів.

Ліки — одне слово. Якщо `instance` оголошено `volatile`, запис посилання happens-before читання в потоці B, а конструктор іде перед записом, отже B побачить усе заповненим. Повна правильна версія:

```java run jvm
public class Main {
    static class Dictionary {
        static int created = 0;
        int words;

        Dictionary() {
            created++;                    // лише під замком
            words = 42;
        }
    }

    static volatile Dictionary instance;

    static Dictionary get() {
        Dictionary local = instance;      // одне volatile-читання
        if (local == null) {
            synchronized (Main.class) {
                local = instance;
                if (local == null) {
                    local = new Dictionary();
                    instance = local;
                }
            }
        }
        return local;
    }

    public static void main(String[] args) throws InterruptedException {
        Thread[] threads = new Thread[20];
        boolean[] complete = new boolean[20];
        for (int i = 0; i < 20; i++) {
            int id = i;
            threads[i] = new Thread(() -> complete[id] = get().words == 42);
            threads[i].start();
        }
        int good = 0;
        for (int i = 0; i < 20; i++) {
            threads[i].join();
            if (complete[i]) good++;
        }
        System.out.println("створено: " + Dictionary.created);
        System.out.println("бачили цілим: " + good);
    }
}
```
```output
створено: 1
бачили цілим: 20
```

Локальна змінна `local` зменшує кількість `volatile`-читань із двох до одного на звичайному шляху. Дрібниця, але в бібліотечному коді ви побачите саме такий запис.

:::quiz
Навіщо в подвійній перевірці *друга* умова `instance == null`, уже під замком?
- [ ] Щоб прочитати свіже значення: перша перевірка могла повернути сміття з пам'яті
- [ ] Без неї код не скомпілюється
- [x] Поки потік чекав на замок, інший міг уже створити об'єкт
- [ ] Щоб захиститися від винятку в конструкторі
! Двоє потоків могли разом пройти першу перевірку. Один узяв замок і створив об'єкт, другий зайшов слідом. Без другої умови він створив би ще один. Сміття ж модель пам'яті не дозволяє взагалі: можна побачити `null` або посилання, але не випадкове число.
:::

## Простіше і краще

Подвійна перевірка — чудовий урок, але рідко найкраще рішення. JVM сама вміє ліниво й безпечно створювати одне: *класи*. Клас ініціалізується під час першого звернення, рівно один раз, а JVM тримає при цьому внутрішній замок. На цьому стоїть **ідіома власника** (holder idiom):

```java run
public class Main {
    static class Dictionary {
        Dictionary() { System.out.println("створюю словник"); }

        private static class Holder {
            static final Dictionary INSTANCE = new Dictionary();
        }

        static Dictionary get() {
            return Holder.INSTANCE;      // тут ініціалізується Holder
        }
    }

    public static void main(String[] args) {
        System.out.println("програма почалася");
        Dictionary first = Dictionary.get();
        Dictionary second = Dictionary.get();
        System.out.println("той самий: " + (first == second));
    }
}
```
```output
програма почалася
створюю словник
той самий: true
```

Немає ні `volatile`, ні `synchronized`, ні жодної умови, а працює ліниво, безпечно й швидко. Якщо ж лінь не потрібна, усе ще простіше: `static final Dictionary INSTANCE = new Dictionary();`. А для справжнього одинака згодиться `enum` з однією константою, який до того ж не можна здублювати через рефлексію чи серіалізацію:

```java
enum Dictionary {
    INSTANCE;
    String find(String word) { ... }
}
```

Подвійну перевірку лишають для полів *екземпляра*, де класового власника не зробиш, і лише коли замок справді став вузьким місцем.

## Дрібний шрифт

**Масиви.** `volatile int[] cells` робить volatile-змінною *посилання*, а не комірки. Запис `cells[0] = 5` — звичайний, без жодних гарантій. Те саме з об'єктами: `volatile Config config` не робить `volatile` його поля. Для комірок існують `AtomicIntegerArray` і `VarHandle` з наступного розділу.

Правильний прийом із посиланням — замінити вміст *цілком*. Готуємо новий незмінний об'єкт збоку й публікуємо одним записом:

```java run jvm
public class Main {
    record Config(String host, int port) {}

    static volatile Config config = new Config("старий", 1);

    public static void main(String[] args) throws InterruptedException {
        int[] mixed = new int[1];
        Thread reader = new Thread(() -> {
            for (int i = 0; i < 100_000; i++) {
                Config now = config;           // один знімок
                boolean old = now.host().equals("старий");
                if (old != (now.port() == 1)) mixed[0]++;
            }
        });
        reader.start();
        for (int i = 0; i < 1000; i++) {
            config = new Config("новий", 2);   // обидва поля разом
            config = new Config("старий", 1);
        }
        reader.join();
        System.out.println("мішанини побачено: " + mixed[0]);
    }
}
```
```output
мішанини побачено: 0
```

Два пов'язані поля змінюються разом, і без замка! Уся хитрість у рядку `Config now = config`: читач бере один знімок і далі працює з ним. Якби він двічі звертався до `config`, то міг би отримати хост від однієї версії, а порт від іншої.

**`long` і `double`.** Специфікація (розділ 17.7) дозволяє JVM записати звичайне 64-бітне значення двома окремими половинами по 32 біти. Читач тоді може побачити покруч: верхня половина від нового числа, нижня від старого. Це **розрив** (tearing). На 64-бітних JVM так на практиці не стається, але 32-бітний пристрій має на це право. Для `volatile long` і `volatile double` неподільність гарантовано завжди. Посилання й решта примітивів не розриваються ніколи.

> [!DEEP]
> У C і C++ теж є `volatile`, але означає він інше: «не викидай звернень до цієї адреси, там залізо». Ні порядку між потоками, ні захисту від розриву він там не дає. Програміст, що приніс звичку з C, у Java отримує більше, ніж чекав, а в зворотному напрямку — небезпечно менше. Найближчий родич Java-версії в C++ — це `std::atomic` зі стандартними налаштуваннями.

> [!WARNING]
> `volatile` привабливий тим, що короткий. Перед тим як його поставити, скажіть уголос: «нове значення не залежить від старого, і ця змінна ні з чим не пов'язана правилом». Не виходить сказати — беріть замок або атомарний клас.

:::exercise Гаряча заміна курсу валют
Сервіс зберігає курс купівлі та продажу. Правило: `sell` завжди рівно на 1 більший за `buy`. Один потік постійно оновлює курс, другий читає. Зараз поля окремі, і читач бачить мішанину.

Перепишіть клас `Rates` *без замків*: зробіть незмінний `record Pair(int buy, int sell)` і одне `volatile`-поле типу `Pair`. Метод `update(int buy)` публікує нову пару, метод `spread()` повертає різницю `sell - buy`.

@hint `private volatile Pair pair = new Pair(0, 1);`
@hint У `spread()` прочитайте поле один раз у локальну змінну, а тоді рахуйте різницю з неї.

```java starter jvm
public class Main {
    static class Rates {
        private int buy = 0;
        private int sell = 1;

        void update(int value) {        // TODO
            buy = value;
            sell = value + 1;
        }

        int spread() {                  // TODO
            return sell - buy;
        }
    }

    public static void main(String[] args) throws InterruptedException {
        Rates rates = new Rates();
        Thread writer = new Thread(() -> {
            for (int i = 1; i <= 300_000; i++) rates.update(i);
        });
        writer.start();
        int wrong = 0;
        while (writer.isAlive()) {
            if (rates.spread() != 1) wrong++;
        }
        writer.join();
        System.out.println("хибних різниць: " + wrong);
        System.out.println("остання різниця: " + rates.spread());
    }
}
```
```java solution jvm
public class Main {
    record Pair(int buy, int sell) {}

    static class Rates {
        private volatile Pair pair = new Pair(0, 1);

        void update(int value) {
            pair = new Pair(value, value + 1);
        }

        int spread() {
            Pair now = pair;
            return now.sell() - now.buy();
        }
    }

    public static void main(String[] args) throws InterruptedException {
        Rates rates = new Rates();
        Thread writer = new Thread(() -> {
            for (int i = 1; i <= 300_000; i++) rates.update(i);
        });
        writer.start();
        int wrong = 0;
        while (writer.isAlive()) {
            if (rates.spread() != 1) wrong++;
        }
        writer.join();
        System.out.println("хибних різниць: " + wrong);
        System.out.println("остання різниця: " + rates.spread());
    }
}
```
```output
хибних різниць: 0
остання різниця: 1
```
:::

## Підсумок

- `volatile` гарантує свіжість читання і порядок: усе записане до прапорця видно після того, як його прочитали.
- Атомарності складених дій він не дає. `counter++` і «перевірив, подіяв» лишаються гонитвою.
- Подвійна перевірка правильна лише з `volatile`-полем, інакше читач може отримати недобудований об'єкт.
- Для ледачого одинака простіша ідіома власника або `enum`.
- Пов'язані поля можна міняти без замка, якщо публікувати їх одним незмінним об'єктом.
- `volatile`-масив захищає посилання, а не комірки.

Наш читач дочекався прапорця, але якою ціною: він крутився в циклі й палив ядро на повну. Нормальний потік мав би заснути, а прокинутися, коли покличуть. Для цього в кожного об'єкта Java є два старовинні методи.
