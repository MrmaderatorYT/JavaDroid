# Динамічні проксі та MethodHandle

Є інтерфейс `Shop` на двадцять методів. Керівник просить: «Записуйте в журнал кожен виклик, його аргументи й результат». З розділу про композицію ви знаєте правильний прийом — декоратор:

```java
class LoggingShop implements Shop {
    private final Shop target;

    public int price(String item) {
        System.out.println("price(" + item + ")");
        int result = target.price(item);
        System.out.println("  = " + result);
        return result;
    }
    // …і ще дев'ятнадцять таких самих
}
```

Дев'ятнадцять разів той самий візерунок. А завтра те саме попросять для інтерфейсів `Users`, `Orders` і `Mail`. Хочеться сказати: «*Хоч би який* метод викликали, зроби ось це». Мова не має такого синтаксису, зате його має рефлексія.

## Об'єкт, якого ніхто не писав

`Proxy.newProxyInstance` створює об'єкт, що реалізує вказані інтерфейси. Класу для нього не існувало, JVM виготовляє його просто зараз. Кожен виклик будь-якого методу потрапляє в одне місце, в **`InvocationHandler`**:

```text
 shop.price("чай")
        │
        ▼
 ┌─ $Proxy0 ───────────┐    ┌─ InvocationHandler ─────┐
 │ price(...)  ────────┼───▶│ invoke(proxy, method,   │
 │ add(...)    ────────┼───▶│        args)            │
 │ будь-який   ────────┼───▶│  до ▸ справжній ▸ після │
 └─────────────────────┘    └───────────┬─────────────┘
                                        ▼
                                 справжній Shop
```

Напишімо журнал, який годиться для *будь-якого* інтерфейсу:

```java run
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.util.Arrays;

public class Main {
    interface Shop {
        int price(String item);
        void order(String item, int count);
    }

    static class RealShop implements Shop {
        public int price(String item) { return item.length() * 10; }
        public void order(String item, int count) {
            if (count <= 0) throw new IllegalArgumentException("скільки?");
        }
    }

    @SuppressWarnings("unchecked")
    static <T> T logged(Class<T> type, T target) {
        InvocationHandler handler = (proxy, method, args) -> {
            System.out.println("-> " + method.getName()
                    + Arrays.toString(args));
            try {
                Object result = method.invoke(target, args);
                System.out.println("<- " + result);
                return result;
            } catch (InvocationTargetException e) {
                System.out.println("!! " + e.getCause().getMessage());
                throw e.getCause();
            }
        };
        return (T) Proxy.newProxyInstance(type.getClassLoader(),
                new Class<?>[]{type}, handler);
    }

    public static void main(String[] args) {
        Shop shop = logged(Shop.class, new RealShop());
        int total = shop.price("чай") + shop.price("кава");
        System.out.println("разом " + total);
        shop.order("чай", 2);
        try {
            shop.order("чай", 0);
        } catch (IllegalArgumentException e) {
            System.out.println("упіймали " + e.getMessage());
        }
    }
}
```
```output
-> price[чай]
<- 30
-> price[кава]
<- 40
разом 70
-> order[чай, 2]
<- null
-> order[чай, 0]
!! скільки?
упіймали скільки?
```

Розберімо найважливіше.

**Три аргументи `newProxyInstance`**: завантажувач, у якому з'явиться новий клас; список інтерфейсів; обробник. Згадайте перший урок розділу про JVM: клас завжди комусь належить.

**`method.invoke(target, args)`** передає виклик справжньому об'єктові. Якщо забути й написати `method.invoke(proxy, args)`, проксі викличе сам себе, той знову обробник, і так до `StackOverflowError`.

**Розгортання `InvocationTargetException`.** Без цього викликач отримав би не `IllegalArgumentException`, якого чекає, а чужу обгортку. Якщо обробник кине перевірюваний виняток, якого метод інтерфейсу не оголошував, проксі загорне його в `UndeclaredThrowableException`. Побачили в журналі таку назву — шукайте обробник, що забув розгорнути причину.

> [!WARNING]
> Для методу без параметрів `args` — це `null`, а не порожній масив. `Arrays.toString(null)` надрукує `null`, а ось `args.length` упаде. Крім того, через обробник ідуть ще й `toString()`, `equals()` та `hashCode()`. Якщо в обробнику написати `println(proxy)`, він викличе `toString()` на проксі, тобто сам себе.

:::quiz
В обробнику журналу хтось дописав рядок `System.out.println("проксі: " + proxy);`. Що станеться при першому ж виклику `shop.price("чай")`?
- [ ] Надрукується `проксі: $Proxy0@…`
- [ ] Надрукується `проксі: null`
- [ ] Компілятор відмовиться: `proxy` не має типу `Shop`
- [x] `StackOverflowError`: `toString()` знову потрапляє в той самий обробник
! Конкатенація викликає `proxy.toString()`, а цей метод проксі теж передає обробникові, який знову друкує `proxy`. Виходить нескінченна рекурсія. Друкувати треба `target` або назву методу.
:::

## Кеш за анотацією

Тепер поєднаймо два уроки. Анотація позначає методи, результат яких можна запам'ятати, а проксі виконує обіцянку:

```java run
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class Main {
    @Retention(RetentionPolicy.RUNTIME)
    @interface Cached { }

    interface Weather {
        @Cached int forecast(String city);
        int now(String city);
    }

    static class Station implements Weather {
        public int forecast(String city) {
            System.out.println("  рахую прогноз: " + city);
            return city.length() * 3;
        }
        public int now(String city) {
            System.out.println("  дивлюся на термометр: " + city);
            return city.length();
        }
    }

    static Weather cached(Weather target) {
        Map<List<Object>, Object> cache = new HashMap<>();
        return (Weather) Proxy.newProxyInstance(
                Weather.class.getClassLoader(),
                new Class<?>[]{Weather.class},
                (proxy, method, args) -> {
                    boolean keep = method.isAnnotationPresent(Cached.class);
                    List<Object> key =
                            List.of(method, Arrays.asList(
                                    args == null ? new Object[0] : args));
                    if (keep && cache.containsKey(key)) {
                        return cache.get(key);
                    }
                    try {
                        Object result = method.invoke(target, args);
                        if (keep) cache.put(key, result);
                        return result;
                    } catch (InvocationTargetException e) {
                        throw e.getCause();
                    }
                });
    }

    public static void main(String[] args) {
        Weather weather = cached(new Station());
        System.out.println(weather.forecast("Львів"));
        System.out.println(weather.forecast("Львів"));
        System.out.println(weather.now("Львів"));
        System.out.println(weather.now("Львів"));
    }
}
```
```output
  рахую прогноз: Львів
15
15
  дивлюся на термометр: Львів
5
  дивлюся на термометр: Львів
5
```

Другого «рахую прогноз» немає, а термометр читають щоразу. Ключем кешу слугує пара «метод і список аргументів». Самого імені не вистачило б: перевантажені методи звуться однаково. Анотацію поставлено на метод *інтерфейсу*, бо саме його отримує обробник.

## Транзакція і пастка самовиклику

Найвідоміше застосування проксі — `@Transactional` у Spring. Перед методом відкрити транзакцію, після — зафіксувати, у разі винятку — скасувати. І з ним пов'язана помилка, на яку рано чи пізно натрапляє майже кожен, хто користується Spring. Відтворімо її в мініатюрі:

```java run
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;

public class Main {
    @Retention(RetentionPolicy.RUNTIME)
    @interface Transactional { }

    interface Bank {
        @Transactional void transfer(int sum);
        void payday();
    }

    static class SimpleBank implements Bank {
        public void transfer(int sum) {
            System.out.println("  переказ " + sum);
            if (sum > 1000) throw new IllegalStateException("ліміт");
        }
        public void payday() {
            transfer(500);             // тобто this.transfer(500)
        }
    }

    static Bank transactional(Bank target) {
        return (Bank) Proxy.newProxyInstance(
                Bank.class.getClassLoader(), new Class<?>[]{Bank.class},
                (proxy, method, args) -> {
                    boolean tx =
                            method.isAnnotationPresent(Transactional.class);
                    if (tx) System.out.println("BEGIN");
                    try {
                        Object result = method.invoke(target, args);
                        if (tx) System.out.println("COMMIT");
                        return result;
                    } catch (InvocationTargetException e) {
                        if (tx) System.out.println("ROLLBACK");
                        throw e.getCause();
                    }
                });
    }

    public static void main(String[] args) {
        Bank bank = transactional(new SimpleBank());
        bank.transfer(100);
        try {
            bank.transfer(5000);
        } catch (IllegalStateException e) {
            System.out.println("помилка: " + e.getMessage());
        }
        bank.payday();
    }
}
```
```output
BEGIN
  переказ 100
COMMIT
BEGIN
  переказ 5000
ROLLBACK
помилка: ліміт
  переказ 500
```

Останній переказ виконано **без транзакції**, хоча метод чесно позначено. Чому? Проксі — це окремий об'єкт, що стоїть *перед* справжнім. Виклик `payday()` пройшов крізь нього, а далі `SimpleBank` звернувся до `this`, тобто сам до себе, повз двері:

```text
 main ──▶ [ проксі ] ──▶ payday() ─┐
                        transfer()◀┘   this: повз проксі
```

Тепер ви розумієте це не як дивну особливість Spring, а як неминучий наслідок будови. Ліки теж випливають із неї: винести `transfer` в інший об'єкт або викликати його через проксі.

> [!NOTE]
> Стандартний `Proxy` вміє реалізовувати лише *інтерфейси*. Для звичайного класу бібліотеки (Byte Buddy, CGLIB) генерують на льоту *нащадка* й перевизначають методи. Тому їм не підкоряються `final`-класи та `final`-методи: перевизначити їх неможливо. Spring Boot типово теж іде цим шляхом, але пастка самовиклику нікуди не зникає: згенерований нащадок так само передає виклик окремому справжньому об'єктові.

:::quiz
Методи `a()` і `b()` одного класу позначено `@Cached`, а кеш зроблено через проксі. Зовнішній код викликає `service.a()`, а той усередині — `b()`. Для якого методу спрацює кеш?
- [ ] Для обох
- [x] Лише для `a()`
- [ ] Лише для `b()`
- [ ] Для жодного: вкладені виклики скасовують кешування
! Виклик `a()` прийшов ззовні крізь проксі. А `b()` викликано через `this`, на справжньому об'єкті, і обробник про нього не дізнався.
:::

## MethodHandle: вказівник на метод

Рефлексія створювалася, щоб *роздивлятися* класи, і виклик методу в ній — побічне вміння. Аргументи загортаються в масив, примітиви пакуються, доступ перевіряється при виклику. Java 7 додала інструмент, створений саме для викликів: **`MethodHandle`**. Це типізований вказівник на метод, конструктор чи поле, який JIT уміє вбудувати.

```java run jvm
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;

public class Main {
    static int add(int a, int b) { return a + b; }

    public static void main(String[] args) throws Throwable {
        MethodHandles.Lookup lookup = MethodHandles.lookup();

        MethodHandle length = lookup.findVirtual(String.class,
                "length", MethodType.methodType(int.class));
        MethodHandle add = lookup.findStatic(Main.class, "add",
                MethodType.methodType(int.class, int.class, int.class));

        System.out.println((int) length.invokeExact("маківка"));
        System.out.println((int) add.invokeExact(2, 3));
        System.out.println(length.type() + " " + add.type());
    }
}
```
```output
7
5
(String)int (int,int)int
```

Три нові поняття:

- **`Lookup`** — це «посвідчення». Він пам'ятає, *хто* його створив, і бачить рівно те, що бачить цей клас, зокрема й його приватні методи. Перевірка доступу відбувається один раз, при пошуку. Передаючи комусь свій `Lookup`, ви передаєте і свої права.
- **`MethodType`** описує сигнатуру: спершу тип результату, потім параметри.
- **Об'єкт-отримувач стає першим параметром.** Тому `length` має тип `(String)int`, хоча метод параметрів не має.

### Точність до типу

`invokeExact` вимагає, щоб типи у виклику *збігалися достеменно*, разом із типом результату. Компілятор тут не допоможе, а от JVM перевірить:

```java run jvm
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.invoke.WrongMethodTypeException;

public class Main {
    public static void main(String[] args) throws Throwable {
        MethodHandle max = MethodHandles.lookup().findStatic(Math.class,
                "max", MethodType.methodType(
                        long.class, long.class, long.class));

        System.out.println((long) max.invokeExact(3L, 8L));
        try {
            System.out.println((long) max.invokeExact(3, 8));
        } catch (WrongMethodTypeException e) {
            System.out.println("int не long");
        }
        System.out.println((long) max.invoke(3, 8));   // пристосується
    }
}
```
```output
8
int не long
8
```

М'якший `invoke` перетворить типи за звичайними правилами Java. Така суворість `invokeExact` і робить його швидким: перетворювати нічого не треба, лишається чистий виклик.

### Складаємо з деталей

Вказівники можна комбінувати, не пишучи жодного класу: прив'язати аргумент, змінити порядок, причепити обробку до чи після.

```java run jvm
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;

public class Main {
    static String shout(String s) { return s + "!"; }

    public static void main(String[] args) throws Throwable {
        var lookup = MethodHandles.lookup();
        var text = MethodType.methodType(String.class, String.class);

        MethodHandle concat =
                lookup.findVirtual(String.class, "concat", text);
        MethodHandle hello = concat.bindTo("Привіт, ");
        MethodHandle shout = lookup.findStatic(Main.class, "shout", text);
        MethodHandle greeting =
                MethodHandles.filterReturnValue(hello, shout);

        System.out.println((String) greeting.invokeExact("Марку"));
        System.out.println(greeting.type());
    }
}
```
```output
Привіт, Марку!
(String)String
```

Ми отримали нову «функцію» без лямбди й без класу. Для прикладного коду зручніші лямбди, а от автори мов програмування та бібліотек будують із таких деталей усе інше.

| | `Method` | `MethodHandle` |
|---|---|---|
| Для чого | роздивитися й викликати | лише викликати |
| Перевірка доступу | при виклику | при пошуку |
| Аргументи | масив `Object[]` | справжні типи |
| Помилка методу | в обгортці `InvocationTargetException` | летить як є |
| Анотації, імена параметрів | є | немає |
| Швидкість | добра | як у прямого виклику, якщо вказівник лежить у `static final` |

Цікаво, що від Java 18 сам `Method.invoke` усередині побудовано на `MethodHandle`.

## invokedynamic: виклик, який вирішують пізніше

Досі всі виклики в байткоді були сталими: у файлі класу записано, який метод якого класу кликати. Для Java цього вистачало, а динамічним мовам на JVM (JRuby, Groovy) — ні. У них лише під час виконання відомо, що означає `a + b`. Для них додали п'яту інструкцію виклику, **`invokedynamic`**:

```text
 перший раз:   invokedynamic ─▶ bootstrap: «що тут робити?»
                                     │
                                     ▼
                              CallSite з MethodHandle
 далі завжди:  invokedynamic ─────────▶ цей MethodHandle
```

Коли інструкція виконується вперше, JVM викликає вказаний у класі **bootstrap-метод**. Той один раз вирішує, куди вести виклик, і повертає `CallSite` з вказівником. Далі JVM іде прямо туди, а JIT може все вбудувати.

Потім виявилося, що цей механізм придасться й самій Java. Ви користуєтеся ним щодня:

- **Лямбди.** `list.forEach(x -> …)` не створює окремого `.class` при компіляції. У байткоді стоїть `invokedynamic`, а клас для лямбди JVM зробить при першому виконанні.
- **Конкатенація.** `"ціна: " + price` з Java 9 теж `invokedynamic`. Компілятор каже «склей це», а *як саме* склеювати, вирішує бібліотека. Старі програми пришвидшуються на новій JVM без перекомпіляції.
- **`switch` за типами** і методи `record` (`equals`, `hashCode`, `toString`).

`CallSite` можна помацати й руками. Візьмімо змінний варіант, у якого вказівник дозволено підмінити на ходу:

```java run jvm
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.invoke.MutableCallSite;

public class Main {
    static String slow(int x) { return "повільно " + x * x; }
    static String fast(int x) { return "швидко " + x * x; }

    public static void main(String[] args) throws Throwable {
        var lookup = MethodHandles.lookup();
        var type = MethodType.methodType(String.class, int.class);

        MutableCallSite site = new MutableCallSite(
                lookup.findStatic(Main.class, "slow", type));
        MethodHandle call = site.dynamicInvoker();

        System.out.println((String) call.invokeExact(7));
        site.setTarget(lookup.findStatic(Main.class, "fast", type));
        System.out.println((String) call.invokeExact(7));
    }
}
```
```output
повільно 49
швидко 49
```

Рядок виклику той самий, а виконалося інше. Саме так динамічна мова починає із загального повільного шляху, а дізнавшись справжні типи, перемикається на швидкий.

> [!DEEP]
> Родичем `MethodHandle` є `VarHandle`, про який ішлося в розділі про багатопотоковість. Перший вказує на метод, другий — на змінну й додає режими доступу до пам'яті: volatile, acquire/release, compareAndSet. Обидва здобувають через той самий `Lookup`.

На Android `MethodHandle` доступний від версії 8, лямбди D8 здебільшого перетворює на звичайні класи ще під час збірки, а динамічні проксі працюють від самого початку. Там на них побудовано, наприклад, Retrofit: ви описуєте мережевий сервіс інтерфейсом з анотаціями, а реалізацію створює `Proxy`.

:::quiz
Чому байткод конкатенації `"a" + b` перевели на `invokedynamic`, хоча старий спосіб зі `StringBuilder` працював?
- [ ] `StringBuilder` позначили застарілим
- [x] Спосіб склеювання тепер обирає JVM під час виконання, і його можна поліпшувати без перекомпіляції програм
- [ ] `invokedynamic` завжди швидший за звичайний виклик методу
- [ ] Інакше неможливо склеїти рядок із числом
! Раніше компілятор назавжди записував у файл класу конкретний рецепт. Тепер там лише намір, а рецепт дає бібліотека тієї JVM, на якій програма працює. Сама інструкція магічної швидкості не дає, а `StringBuilder` живий-здоровий.
:::

:::exercise Повтори, якщо не вийшло
Напишіть метод `retrying`, який загортає сервіс у проксі. Анотація `@Retry(times = N)` на методі інтерфейсу означає: якщо метод кинув виняток, спробувати ще, але всього не більше ніж `N` спроб. Методи без анотації викликаються один раз.

- Після кожної невдачі друкуйте `спроба K: ` і повідомлення *справжнього* винятку, де `K` починається з 1.
- Якщо вичерпано всі спроби, киньте справжній виняток останньої.

@hint Кількість спроб: `retry == null ? 1 : retry.times()`, де `retry = method.getAnnotation(Retry.class)`.
@hint Ловіть `InvocationTargetException` і беріть `getCause()`.
@hint Зручний цикл: `for (int k = 1; ; k++)`, де в `catch` після друку стоїть `if (k >= times) throw e.getCause();`.

```java starter
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.reflect.Proxy;

public class Main {
    @Retention(RetentionPolicy.RUNTIME)
    @interface Retry { int times(); }

    interface Net {
        @Retry(times = 3) String load(String page);
        String ping();
    }

    static class FlakyNet implements Net {
        private int calls;
        public String load(String page) {
            if (++calls % 3 != 0) throw new IllegalStateException("обрив");
            return "сторінка " + page;
        }
        public String ping() { throw new IllegalStateException("тиша"); }
    }

    static Net retrying(Net target) {
        return (Net) Proxy.newProxyInstance(Net.class.getClassLoader(),
                new Class<?>[]{Net.class},
                (proxy, method, args) -> "TODO");
    }

    public static void main(String[] args) {
        Net net = retrying(new FlakyNet());
        System.out.println(net.load("головна"));
        try {
            net.ping();
        } catch (IllegalStateException e) {
            System.out.println("здаюся: " + e.getMessage());
        }
    }
}
```
```java solution
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;

public class Main {
    @Retention(RetentionPolicy.RUNTIME)
    @interface Retry { int times(); }

    interface Net {
        @Retry(times = 3) String load(String page);
        String ping();
    }

    static class FlakyNet implements Net {
        private int calls;
        public String load(String page) {
            if (++calls % 3 != 0) throw new IllegalStateException("обрив");
            return "сторінка " + page;
        }
        public String ping() { throw new IllegalStateException("тиша"); }
    }

    static Net retrying(Net target) {
        return (Net) Proxy.newProxyInstance(Net.class.getClassLoader(),
                new Class<?>[]{Net.class},
                (proxy, method, args) -> {
                    Retry retry = method.getAnnotation(Retry.class);
                    int times = retry == null ? 1 : retry.times();
                    for (int k = 1; ; k++) {
                        try {
                            return method.invoke(target, args);
                        } catch (InvocationTargetException e) {
                            Throwable cause = e.getCause();
                            System.out.println("спроба " + k + ": "
                                    + cause.getMessage());
                            if (k >= times) throw cause;
                        }
                    }
                });
    }

    public static void main(String[] args) {
        Net net = retrying(new FlakyNet());
        System.out.println(net.load("головна"));
        try {
            net.ping();
        } catch (IllegalStateException e) {
            System.out.println("здаюся: " + e.getMessage());
        }
    }
}
```
```output
спроба 1: обрив
спроба 2: обрив
сторінка головна
спроба 1: тиша
здаюся: тиша
```
:::

## Підсумок

- Динамічний проксі реалізує інтерфейс на льоту й спрямовує кожен виклик в один `InvocationHandler`. Журнал, кеш, повтори й транзакції пишуться один раз для всіх.
- В обробнику розгортайте `InvocationTargetException`, пам'ятайте про `args == null` і не чіпайте сам `proxy`.
- Виклик через `this` оминає проксі. Звідси пастка `@Transactional`.
- `MethodHandle` — типізований вказівник на метод: доступ перевіряється при пошуку, а виклик JIT може вбудувати.
- `invokedynamic` відкладає рішення про ціль виклику до першого виконання. На ньому тримаються лямбди та склеювання рядків.

Тепер у нас є рефлексія, анотації та проксі, тобто всі деталі, з яких складено великі фреймворки. Залишилося зібрати власний.
