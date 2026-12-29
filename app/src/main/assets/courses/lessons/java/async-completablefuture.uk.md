# CompletableFuture: ланцюги

Екран профілю: завантажити користувача, за його номером — замовлення, порахувати суму, показати. З `Future` це виглядає так:

```java
Future<User> user = pool.submit(() -> loadUser(id));
User u = user.get();                        // потік стоїть
Future<List<Order>> orders = pool.submit(() -> loadOrders(u));
show(total(orders.get()));                  // і знову стоїть
```

Кожен `get()` — це потік, який нічого не робить, лише займає місце. Квитанція `Future` пасивна: по неї можна прийти, а сказати «коли буде готово, зроби ось це» не можна.

Друга відома спроба — передавати функцію, яку викличуть після завершення (зворотний виклик, callback). Потоки вже не стоять, зате з'являється пекло вкладеності:

```java
loadUser(id, user ->
    loadOrders(user, orders ->
        loadPrices(orders, prices ->
            show(total(orders, prices)),
            error -> showError(error)),
        error -> showError(error)),
    error -> showError(error));
```

Код повзе вправо, обробка помилок повторюється на кожному рівні, а «зачекай на обидва» взагалі незрозуміло як записати.

`CompletableFuture<T>` поєднує краще з обох світів. Це квитанція, до якої можна *дочепити продовження*, і кожне дочеплене продовження само є квитанцією. Ланцюг читається згори вниз, як звичайна послідовність дій.

## Перший ланцюг

```java run jvm
import java.util.concurrent.CompletableFuture;

public class Main {
    static String download(String city) {
        pause(300);                         // вдаємо мережу
        return city + ":-3";
    }

    static void pause(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    public static void main(String[] args) {
        CompletableFuture<Void> done = CompletableFuture
                .supplyAsync(() -> download("Львів"))       // String
                .thenApply(text -> text.split(":")[1])      // String
                .thenApply(number -> Integer.parseInt(number))
                .thenApply(t -> t < 0 ? "мороз" : "тепло")
                .thenAccept(word -> System.out.println("надворі " + word));

        System.out.println("запит надіслано, main вільний");
        done.join();
    }
}
```
```output
запит надіслано, main вільний
надворі мороз
```

`supplyAsync` запускає завдання в пулі й одразу повертає `CompletableFuture`. Далі йдуть перетворення: кожне описує, *що* зробити з результатом, коли він з'явиться. Жоден рядок ланцюга не чекає. Чекає лише останній `join()`, і то тільки тому, що програма інакше закінчилася б раніше за завдання.

Видів продовжень три, залежно від того, чи беруть вони значення й чи повертають нове:

| Метод | Функція | Результат |
|---|---|---|
| `thenApply` | `T → U` | `CompletableFuture<U>` |
| `thenAccept` | `T → нічого` | `CompletableFuture<Void>` |
| `thenRun` | нічого → нічого | `CompletableFuture<Void>` |

Якщо ви пам'ятаєте `map` у стрімів і `Optional`, то `thenApply` — це він і є, тільки значення ще в дорозі.

## Коли наступний крок теж асинхронний

Користувача завантажили, тепер за ним завантажуємо замовлення. Другий крок сам повертає `CompletableFuture`. Із `thenApply` вийде матрьошка, квитанція на квитанцію:

```java
CompletableFuture<CompletableFuture<List<String>>> nested =
        loadUser(7).thenApply(user -> loadOrders(user));
```

Щоб її розгорнути, є `thenCompose`, рідний брат `flatMap`:

```java run jvm
import java.util.List;
import java.util.concurrent.CompletableFuture;

public class Main {
    static CompletableFuture<String> loadUser(int id) {
        return CompletableFuture.supplyAsync(() -> "користувач-" + id);
    }

    static CompletableFuture<List<String>> loadOrders(String user) {
        return CompletableFuture.supplyAsync(
                () -> List.of(user + "/чай", user + "/кава"));
    }

    public static void main(String[] args) {
        String report = loadUser(7)
                .thenCompose(user -> loadOrders(user))
                .thenApply(orders -> "замовлень " + orders.size() + ": " + orders)
                .join();
        System.out.println(report);
    }
}
```
```output
замовлень 2: [користувач-7/чай, користувач-7/кава]
```

> [!TIP]
> Правило вибору одне. Функція повертає звичайне значення — `thenApply`. Функція повертає `CompletableFuture` — `thenCompose`. Якщо в типі з'явилося подвійне `CompletableFuture<CompletableFuture<…>>`, ви помилилися методом.

## Злити дві гілки

`thenCompose` пов'язує кроки *послідовно*: другий залежить від першого. А коли справи незалежні, їх запускають одночасно й зливають через `thenCombine`:

```java run jvm
import java.util.concurrent.CompletableFuture;

public class Main {
    static CompletableFuture<Integer> ask(String shop, int price) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                Thread.sleep(150);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return price;
        });
    }

    public static void main(String[] args) {
        long start = System.nanoTime();
        CompletableFuture<Integer> tea = ask("чай", 80);
        CompletableFuture<Integer> cups = ask("чашки", 240);
        int total = tea.thenCombine(cups, (a, b) -> a + b).join();
        long millis = (System.nanoTime() - start) / 1_000_000;

        System.out.println("разом " + total + " грн");
        System.out.println("близько " + millis + " мс, а не 300");
    }
}
```
```output any
разом 320 грн
близько 156 мс, а не 300
```

Обидва запити вже летіли, коли ми дійшли до `thenCombine`. Якби `ask("чашки", …)` викликали всередині `thenCompose` першого, вийшло б триста.

```text
thenCompose:  ├── чай ──┤├── чашки ──┤→ сума

thenCombine:  ├── чай ────┤
              ├── чашки ──┤→ сума
```

:::quiz
Треба завантажити курс валют і незалежно від нього список товарів, а потім порахувати ціни в євро. Яке поєднання правильне?
- [ ] `loadRate().thenCompose(rate -> loadGoods())`
- [x] Запустити обидва й викликати `rate.thenCombine(goods, …)`
- [ ] `loadRate().thenApply(rate -> loadGoods())`
- [ ] `loadRate().thenRun(() -> loadGoods())`
! Справи незалежні, тож мають іти паралельно, а результат потребує обох значень. У варіанті з `thenCompose` товари почнуть вантажити лише після курсу, та й сам курс загубиться. `thenApply` дасть вкладену квитанцію, а `thenRun` викине обидва результати.
:::

## Багато одразу: allOf і anyOf

Для довільної кількості є статичні `allOf` і `anyOf`. Перший має незручність, об яку спотикаються всі: він повертає `CompletableFuture<Void>`. Він повідомляє *коли*, але не *що*. Результати беруть із самих квитанцій, які на той час уже точно готові:

```java run jvm
import java.util.List;
import java.util.concurrent.CompletableFuture;

public class Main {
    static CompletableFuture<Integer> length(String word) {
        return CompletableFuture.supplyAsync(() -> word.length());
    }

    static <T> CompletableFuture<List<T>> all(List<CompletableFuture<T>> parts) {
        return CompletableFuture
                .allOf(parts.toArray(new CompletableFuture[0]))
                .thenApply(nothing -> parts.stream()
                        .map(part -> part.join())   // уже готово, не чекає
                        .toList());
    }

    public static void main(String[] args) {
        List<CompletableFuture<Integer>> parts =
                List.of("потік", "замок", "черга!").stream()
                        .map(word -> length(word))
                        .toList();
        System.out.println(all(parts).join());
    }
}
```
```output
[5, 5, 6]
```

Метод `all` варто мати під рукою: він перетворює список квитанцій на квитанцію зі списком і зберігає порядок.

> [!WARNING]
> Проміжний `toList()` тут не випадковий. Стріми ліниві: якби написати `.map(length).map(cf -> cf.join())` в одному конвеєрі, перший елемент запустився б, дочекався, і аж тоді запустився б другий. Спершу запустіть усі, тобто зберіть список, а потім чекайте.

`anyOf` завершується разом із першим із переданих, хоч успішним, хоч невдалим. Повертає він `CompletableFuture<Object>`, бо типи в учасників могли бути різні. Решта завдань при цьому не скасовується.

## Який потік це виконує

Питання, без відповіді на яке легко заморозити екран чи покласти спільний пул. Правило таке:

- `supplyAsync(f)` виконує `f` у `ForkJoinPool.commonPool()` (на Java 21, якщо в машини лише одне-два ядра, то в новому потоці);
- `thenApply(f)` **без** `Async` виконує `f` потік, що *завершив* попередній крок. А якщо той уже завершено, то потік, що саме викликає `thenApply`;
- `thenApplyAsync(f)` віддає `f` у спільний пул;
- `thenApplyAsync(f, executor)` — у ваш пул.

Другий пункт дивний, тому перевірмо. Створимо порожню квитанцію й завершимо її вручну методом `complete` з окремого потоку:

```java run jvm
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class Main {
    static String me() {
        return Thread.currentThread().getName();
    }

    public static void main(String[] args) throws InterruptedException {
        CompletableFuture<String> parcel = new CompletableFuture<>();

        CompletableFuture<Void> before =
                parcel.thenAccept(x -> System.out.println("дочеплено до:    " + me()));

        Thread courier = new Thread(() -> parcel.complete("посилка"), "кур'єр");
        courier.start();
        courier.join();
        before.join();

        parcel.thenAccept(x -> System.out.println("дочеплено після: " + me()));

        try (ExecutorService disk = Executors.newSingleThreadExecutor(
                task -> new Thread(task, "диск"))) {
            parcel.thenAcceptAsync(
                    x -> System.out.println("свій пул:        " + me()), disk);
        }
    }
}
```
```output
дочеплено до:    кур'єр
дочеплено після: main
свій пул:        диск
```

Той самий рядок коду виконав то кур'єр, то `main`, залежно від того, хто встиг раніше. Для дрібних перетворень байдуже. Для важких — ні: можна ненароком загрузити потік мережевої бібліотеки, який завершував вашу квитанцію, або потік інтерфейсу.

> [!WARNING]
> Спільний пул має приблизно стільки потоків, скільки ядер, і розрахований на обчислення. Мережа, диск і база в `supplyAsync(f)` без другого аргументу швидко його заб'ють. Для блокувальної роботи завжди передавайте свій executor.

На Android останній крок ланцюга часто має торкнутися інтерфейсу. Для цього передають executor головного потоку: `thenAcceptAsync(text -> view.setText(text), context.getMainExecutor())`.

> [!NOTE]
> Потоки спільного пулу — daemon. Якщо `main` закінчиться, не дочекавшись ланцюга через `join()`, програма завершиться мовчки, і частина роботи просто не виконається. Якщо «нічого не надрукувалося», перевірте це першим.

:::quiz
Ланцюг: `supplyAsync(download, ioPool).thenApply(parse)`. Де виконається `parse`?
- [ ] Завжди в `ioPool`
- [ ] Завжди у спільному пулі
- [x] Зазвичай у потоці `ioPool`, але якщо завантаження вже скінчилося, то в потоці, який будує ланцюг
- [ ] У новому окремому потоці
! Метод без `Async` нового місця не обирає. Його виконує той, хто завершив попередній крок, а якщо крок уже завершено, то той, хто дочіплює продовження. Щоб `parse` гарантовано виконався у відомому місці, напишіть `thenApplyAsync(parse, cpuPool)`.
:::

## join чи get

Обидва чекають і повертають результат. `get()` успадковано від `Future`: він кидає перевірювані `ExecutionException` та `InterruptedException`. `join()` кидає неперевірюваний `CompletionException`, тому зручний у лямбдах, як у нашому методі `all`. Різниця ще й у тому, що `join()` не реагує на переривання.

Але найважливіше правило стосується обох: **не викликайте їх усередині ланцюга** на незавершених квитанціях. Чекати в продовженні означає блокувати потік пулу, заради уникнення чого все й починалося. Правильне місце для `join()` — самий край програми: `main`, тест, обробник запиту.

> [!DEEP]
> Усередині `CompletableFuture` два поля: `result` і `stack`. Друге — це вершина стеку Трайбера з уроку про атоми, і в ньому лежать дочеплені продовження. Завершення — це один CAS, що записує `result`, а потім обхід стеку. Оскільки це стек, кілька продовжень, дочеплених до *однієї* квитанції, можуть виконатися не в тому порядку, в якому ви їх писали. Потрібен порядок — будуйте ланцюг, а не «віяло».

:::exercise Чек із магазину
Є три готові асинхронні методи: `findUser(id)` повертає ім'я, `discount(user)` — знижку у відсотках, `price(item)` — ціну товару. Складіть метод `receipt`, не викликаючи всередині `join()` на незавершених квитанціях:

1. знижку знайти ланцюгом `findUser` → `discount`;
2. ціни всіх товарів запитати паралельно й скласти;
3. злити обидві гілки в рядок `до сплати N`, де N = сума мінус сума × знижка / 100 (ціле ділення).

@hint Перша гілка: `findUser(id).thenCompose(user -> discount(user))`.
@hint Суму зручно зібрати без `allOf`: почніть з `CompletableFuture.completedFuture(0)` і в циклі робіть `sum = sum.thenCombine(price(item), Integer::sum)`.
@hint Наприкінці ще один `thenCombine` зливає суму і знижку.

```java starter jvm
import java.util.List;
import java.util.concurrent.CompletableFuture;

public class Main {
    static CompletableFuture<String> findUser(int id) {
        return CompletableFuture.supplyAsync(() -> id == 1 ? "Оля" : "Гість");
    }

    static CompletableFuture<Integer> discount(String user) {
        return CompletableFuture.supplyAsync(() -> user.equals("Оля") ? 10 : 0);
    }

    static CompletableFuture<Integer> price(String item) {
        return CompletableFuture.supplyAsync(() -> item.length() * 100);
    }

    static CompletableFuture<String> receipt(int id, List<String> items) {
        // TODO
        return CompletableFuture.completedFuture("до сплати ?");
    }

    public static void main(String[] args) {
        System.out.println(receipt(1, List.of("чай", "кава", "сир")).join());
        System.out.println(receipt(2, List.of("чай", "кава", "сир")).join());
        System.out.println(receipt(1, List.of()).join());
    }
}
```
```java solution jvm
import java.util.List;
import java.util.concurrent.CompletableFuture;

public class Main {
    static CompletableFuture<String> findUser(int id) {
        return CompletableFuture.supplyAsync(() -> id == 1 ? "Оля" : "Гість");
    }

    static CompletableFuture<Integer> discount(String user) {
        return CompletableFuture.supplyAsync(() -> user.equals("Оля") ? 10 : 0);
    }

    static CompletableFuture<Integer> price(String item) {
        return CompletableFuture.supplyAsync(() -> item.length() * 100);
    }

    static CompletableFuture<String> receipt(int id, List<String> items) {
        CompletableFuture<Integer> percent =
                findUser(id).thenCompose(user -> discount(user));

        CompletableFuture<Integer> sum = CompletableFuture.completedFuture(0);
        for (String item : items) {
            sum = sum.thenCombine(price(item), Integer::sum);
        }
        return sum.thenCombine(percent,
                (s, p) -> "до сплати " + (s - s * p / 100));
    }

    public static void main(String[] args) {
        System.out.println(receipt(1, List.of("чай", "кава", "сир")).join());
        System.out.println(receipt(2, List.of("чай", "кава", "сир")).join());
        System.out.println(receipt(1, List.of()).join());
    }
}
```
```output
до сплати 900
до сплати 1000
до сплати 0
```
:::

## Підсумок

- `CompletableFuture` — квитанція, до якої дочіплюють продовження. Ланцюг не блокує жодного потоку.
- `thenApply` для звичайної функції, `thenCompose` для функції, що сама повертає квитанцію, `thenCombine` для двох незалежних гілок.
- `allOf` каже лише «усі готові», результати збираємо з самих квитанцій. Спершу запустити всі, потім чекати.
- Без `Async` продовження виконує той, хто завершив попередній крок. Для блокувальної роботи передавайте свій executor.
- `join()` — лише на краю програми.

Поки що в наших ланцюгах усе вдавалося. Мережа так не вміє, тож далі розберемо помилки, таймаути й скасування.
