# Optional: чесна відсутність

У 1965 році Тоні Гоар проєктував систему типів для мови ALGOL W і додав до неї порожнє посилання. Зробив він це, як сам згадував у 2009-му, просто тому, що реалізувати його було дуже легко. Тоді ж він назвав це своєю **мільярдною помилкою**: стільки, на його думку, коштували світові збої через `null`.

Біда не в тому, що значення може бути відсутнім. Не в кожного користувача є телефон, не кожен пошук щось знаходить. Біда в тому, що `null` про це **мовчить**:

```java
String findEmail(String login)
```

Чи може цей метод повернути `null`? Із сигнатури не дізнаєтеся. Може, про це є рядок у документації, може, немає. Компілятор не попередить, а програма впаде згодом, коли хтось у зовсім іншому файлі викличе `email.length()`.

## Тип, який не приховує

Ідея `Optional<T>`, що з'явився в Java 8, дуже скромна: це коробка, у якій або лежить одне значення, або немає нічого. Нова тут не коробка, а те, що її **видно в типі**:

```java
Optional<String> findEmail(String login)
```

Тепер сигнатура каже правду: «пошти може й не бути». І забути про це не вийде, бо `Optional<String>` — це не `String`. Викликати на ньому `length()` компілятор не дасть, спершу доведеться відкрити коробку.

Створюють її трьома способами:

```java run
Optional<String> full = Optional.of("є");
Optional<String> empty = Optional.empty();

String fromOldCode = null;
Optional<String> maybe = Optional.ofNullable(fromOldCode);

System.out.println(full);
System.out.println(empty);
System.out.println(maybe);
System.out.println(full.isPresent() + " " + maybe.isEmpty());
```
```output
Optional[є]
Optional.empty
Optional.empty
true true
```

`ofNullable` — місток зі старого світу: `null` перетворюється на порожню коробку. А `Optional.of(null)` одразу кине `NullPointerException`. Це не вада, а перевірка: кажучи `of`, ви стверджуєте, що значення точно є. Якщо помилилися, краще дізнатися тут.

## Наївний спосіб і чому він нічого не дає

Перше, що спадає на думку, — перевірити й дістати:

```java
Optional<String> email = findEmail("olena");
if (email.isPresent()) {
    System.out.println(email.get());
}
```

Працює. Але порівняйте з `if (email != null)`. Нічого не змінилося, лише літер побільшало. До того ж `get()` на порожній коробці кидає `NoSuchElementException`, тож ми поміняли один виняток на інший.

Сила `Optional` в іншому: замість питати «є чи немає?» і відкривати коробку, можна сказати їй, *що зробити зі вмістом*. Якщо вмісту немає, вона просто нічого не зробить. Тут і стають у пригоді лямбди.

## map, filter, flatMap

Метод `map` бере функцію й застосовує її до значення всередині. Результат теж у коробці:

```java run
import java.util.*;

public class Main {
    static final Map<String, String> EMAILS = Map.of(
            "olena", "Olena@Example.com",
            "ihor", "ihor(at)example.com");

    static Optional<String> findEmail(String login) {
        return Optional.ofNullable(EMAILS.get(login));
    }

    static Optional<String> domain(String login) {
        return findEmail(login)
                .filter(e -> e.contains("@"))
                .map(e -> e.substring(e.indexOf('@') + 1))
                .map(d -> d.toLowerCase(Locale.ROOT));
    }

    public static void main(String[] args) {
        System.out.println(domain("olena"));
        System.out.println(domain("ihor"));
        System.out.println(domain("nobody"));
    }
}
```
```output
Optional[example.com]
Optional.empty
Optional.empty
```

Прочитайте метод `domain` ще раз: у ньому жодного `if`, але враховано і «немає користувача», і «адреса без собачки». Коробка проходить конвеєром, і щойно вона спорожніла, решта кроків пропускаються:

```text
        filter(є «@»)   після «@»       малі літери
olena  ─► [Olena@…] ───► [Example.com] ─► [example.com]
ihor   ─► [       ] ─ ─► [           ] ─► [           ]
nobody ─► [       ] ─ ─► [           ] ─► [           ]
```

`filter` лишає значення, тільки якщо воно пройшло перевірку. `map` перетворює. А якщо функція в `map` поверне `null`, вийде порожня коробка, а не коробка з `null` усередині: такої не буває.

### Навіщо flatMap

Що, як сама функція повертає `Optional`? Нехай у користувача може бути керівник, а в керівника може бути телефон:

```java run
import java.util.Optional;

public class Main {
    record User(String name, Optional<String> phone, User boss) {
        Optional<User> findBoss() { return Optional.ofNullable(boss); }
    }

    public static void main(String[] args) {
        User director = new User("Ганна", Optional.of("044-100"), null);
        User clerk = new User("Петро", Optional.empty(), director);

        Optional<Optional<String>> nested =
                clerk.findBoss().map(b -> b.phone());
        Optional<String> flat =
                clerk.findBoss().flatMap(b -> b.phone());

        System.out.println(nested);
        System.out.println(flat);
        System.out.println(director.findBoss().flatMap(User::phone));
    }
}
```
```output
Optional[Optional[044-100]]
Optional[044-100]
Optional.empty
```

`map` чесно поклав результат у коробку, і вийшла коробка в коробці. `flatMap` чекає, що функція поверне *готову* коробку, і другої не робить. Просте правило: функція повертає значення — `map`, повертає `Optional` — `flatMap`. Цю саму пару ви зустрінете в стрімах і в `CompletableFuture`; зрозумівши її тут, там ви лише кивнете.

(Запис `User` з полем типу `Optional` зроблено заради короткого прикладу. Чому так робити не варто, розберемо нижче.)

## Як вийти з коробки

Рано чи пізно значення треба дістати й вирішити, що робити, коли його немає. Вихід обирають за ситуацією:

| Метод | Якщо порожньо |
|---|---|
| `orElse(value)` | повертає готове запасне значення |
| `orElseGet(supplier)` | обчислює запасне |
| `orElseThrow(supplier)` | кидає ваш виняток |
| `orElseThrow()` | кидає `NoSuchElementException` |
| `ifPresent(action)` | не робить нічого |
| `ifPresentOrElse(a, b)` | виконує другу дію |
| `or(supplier)` | пробує інший `Optional` |

### orElse обчислюється завжди

Між `orElse` і `orElseGet` є різниця, яка щороку комусь псує вечір:

```java run
import java.util.Optional;

public class Main {
    static String createGuest() {
        System.out.println("  створюю гостя в базі");
        return "гість";
    }

    public static void main(String[] args) {
        Optional<String> user = Optional.of("Олена");

        System.out.println("orElse:");
        System.out.println(user.orElse(createGuest()));

        System.out.println("orElseGet:");
        System.out.println(user.orElseGet(() -> createGuest()));
    }
}
```
```output
orElse:
  створюю гостя в базі
Олена
orElseGet:
Олена
```

Користувачка є, запасний варіант не потрібен, а гостя в базі створено! Винен не `Optional`, а звичайне правило Java: аргументи обчислюються до виклику методу. `orElse` отримує вже готове значення. `orElseGet` отримує *функцію* і викликає її лише за потреби. Це той самий `Supplier` і та сама лінивість, з якою ми познайомилися раніше.

Тож `orElse` — для констант і вже наявних значень: `orElse("")`, `orElse(0)`. Щойно в дужках з'явився виклик методу, подумайте про `orElseGet`.

:::quiz
Що станеться з `Optional.of(5).orElse(Integer.parseInt("п'ять"))`?
- [ ] Поверне 5, бо коробка не порожня
- [x] Кине `NumberFormatException`
- [ ] Поверне 0
- [ ] Не скомпілюється
! Аргумент `orElse` обчислюється ще до виклику, і `parseInt` падає раніше, ніж `Optional` встигне щось вирішити. З `orElseGet(() -> Integer.parseInt("п'ять"))` вийшло б 5: до лямбди черга не дійшла б.
:::

### Виняток або дія

Якщо відсутність значення — це помилка, скажіть про неї своїми словами. Якщо це звичайна ситуація з двома варіантами, візьміть `ifPresentOrElse`:

```java run
import java.util.*;

public class Main {
    static final Map<Integer, String> BOOKS =
            Map.of(1, "Кобзар", 2, "Енеїда");

    static Optional<String> find(int id) {
        return Optional.ofNullable(BOOKS.get(id));
    }

    public static void main(String[] args) {
        find(1).ifPresentOrElse(
                b -> System.out.println("знайдено: " + b),
                () -> System.out.println("немає такої"));
        find(7).ifPresentOrElse(
                b -> System.out.println("знайдено: " + b),
                () -> System.out.println("немає такої"));

        System.out.println(find(7).or(() -> find(2)).orElse("—"));

        try {
            find(7).orElseThrow(() ->
                    new IllegalArgumentException("книжки 7 немає"));
        } catch (IllegalArgumentException e) {
            System.out.println("виняток: " + e.getMessage());
        }
    }
}
```
```output
знайдено: Кобзар
немає такої
Енеїда
виняток: книжки 7 немає
```

Метод `or` з'явився в Java 9 і дає змогу пошукати деінде: спершу в кеші, потім у базі, потім на сервері. Кожне наступне джерело — у лямбді, тож до нього звернуться лише за потреби.

Метод `orElseThrow()` без аргументів робить те саме, що `get()`. Чому їх два? Назва `get` звучить безневинно, як звичайний геттер, і люди викликали її без перевірки. У Java 10 додали двійника з чесним ім'ям, а документація тепер радить уживати саме його.

## Де Optional не місце

`Optional` задумали для однієї ролі: **тип результату методу**, коли відсутність результату є нормальною. Спроби застосувати його деінде зазвичай шкодять.

**Не робіть `Optional` полем.** Це ще один об'єкт на купі для кожного поля. До того ж він не реалізує `Serializable`, що зроблено свідомо. Тримайте в полі звичайне посилання, яке може бути `null`, а `Optional` повертайте з методу доступу, як `findBoss` вище.

**Не робіть `Optional` параметром.** Метод `search(String text, Optional<Integer> limit)` змушує кожного, хто його викликає, загортати аргумент, та ще й лишає *три* стани замість двох: є, порожньо і `null` замість самого `Optional`. Зробіть два перевантажені методи.

**Не загортайте колекції.** У списку вже є природне «нічого» — порожній список. `Optional<List<X>>` лише змушує читача гадати, чим порожня коробка відрізняється від коробки з порожнім списком.

**Ніколи не повертайте `null` з методу, що обіцяв `Optional`.** Це зрада найвищого ґатунку: людина повірила типу, а отримала `NullPointerException` саме там, де його нібито не могло бути.

**Не створюйте `Optional` заради одного `if`.** Рядок `Optional.ofNullable(x).ifPresent(v -> print(v))` повільніший і довший за `if (x != null) print(x);`, а користі від нього жодної.

> [!NOTE]
> Для примітивів є окремі `OptionalInt`, `OptionalLong` та `OptionalDouble`: вони не пакують значення. Зате бідніші, без `map` та `filter`. Ви зустрінете їх як результат `max()` або `average()` у примітивних стрімах.

> [!DEEP]
> `Optional` — звичайний клас з одним полем `value`, порожня коробка нині одна на всю програму. Але покладатися на `==` не можна: документація називає `Optional` *класом на основі значення* (value-based) і просить не порівнювати посилання й не синхронізуватися на ньому. Порівнюйте через `equals`: `Optional.of("а").equals(Optional.of("а"))` дає `true`.

:::quiz
Метод шукає всі замовлення клієнта. Що краще повернути, якщо замовлень немає?
- [ ] `null`
- [ ] `Optional<List<Order>>` з порожньою коробкою
- [x] Порожній список
- [ ] Кинути `NoSuchElementException`
! Порожній список — це правильна відповідь на запитання «які замовлення?». Цикл по ньому просто нічого не зробить, додаткових перевірок не треба. `Optional` потрібен там, де результат один і власного «порожнього» значення не має.
:::

## Чи переміг Optional null

Ні, і не намагався. `null` лишився в мові, старі бібліотеки повертають його й далі, та й сама змінна типу `Optional` може бути `null`. Є мови, де цю проблему розв'язано в системі типів: у Kotlin `String` і `String?` — різні типи, і компілятор вимагає перевірки. Java такого поки що не вміє.

`Optional` дає менше: спосіб чесно сказати в сигнатурі «може не бути» і зручні інструменти для обробки цієї відсутності. Разом зі звичкою перевіряти вхідні дані через `Objects.requireNonNull` на межі свого коду цього досить, щоб `NullPointerException` з гостя, що приходить щодня, став рідкістю.

:::exercise Знижка за промокодом
Магазин перевіряє промокод. Допишіть метод `discount(String code)`, який повертає `Optional<Integer>`:

1. `code` може бути `null`: тоді результат порожній;
2. приберіть пробіли з країв і переведіть код у верхній регістр (`Locale.ROOT`);
3. знайдіть відсоток у мапі `CODES`; невідомий код дає порожній результат;
4. відсотки, більші за 50, вважаються помилкою бази: теж порожньо.

Потім допишіть `message`: якщо знижка є, повертає `-N%`, інакше `без знижки`. Обидва методи напишіть одним ланцюжком, без `if`.

@hint Почніть з `Optional.ofNullable(code)`.
@hint Крок 3: `.map(c -> CODES.get(c))`. Якщо `get` поверне `null`, `map` сам зробить коробку порожньою.
@hint `message`: `discount(code).map(p -> "-" + p + "%").orElse("без знижки")`.

```java starter
import java.util.*;

public class Main {
    static final Map<String, Integer> CODES =
            Map.of("VESNA", 15, "ZYMA", 30, "OOPS", 500);

    static Optional<Integer> discount(String code) {
        return Optional.empty();   // TODO
    }

    static String message(String code) {
        return "";                 // TODO
    }

    public static void main(String[] args) {
        System.out.println(message(" vesna "));
        System.out.println(message("ZYMA"));
        System.out.println(message("oops"));
        System.out.println(message("LITO"));
        System.out.println(message(null));
    }
}
```
```java solution
import java.util.*;

public class Main {
    static final Map<String, Integer> CODES =
            Map.of("VESNA", 15, "ZYMA", 30, "OOPS", 500);

    static Optional<Integer> discount(String code) {
        return Optional.ofNullable(code)
                .map(c -> c.strip().toUpperCase(Locale.ROOT))
                .map(c -> CODES.get(c))
                .filter(p -> p <= 50);
    }

    static String message(String code) {
        return discount(code)
                .map(p -> "-" + p + "%")
                .orElse("без знижки");
    }

    public static void main(String[] args) {
        System.out.println(message(" vesna "));
        System.out.println(message("ZYMA"));
        System.out.println(message("oops"));
        System.out.println(message("LITO"));
        System.out.println(message(null));
    }
}
```
```output
-15%
-30%
без знижки
без знижки
без знижки
```
:::

## Підсумок

- `Optional<T>` робить відсутність результату видимою в сигнатурі, і забути про неї компілятор не дасть.
- `map` перетворює вміст, `flatMap` — коли функція сама повертає `Optional`, `filter` відкидає непридатне. Порожня коробка проходить усі кроки без змін.
- Аргумент `orElse` обчислюється завжди. Для дорогих запасних варіантів беріть `orElseGet`.
- Коли відсутність є помилкою, пишіть `orElseThrow` зі змістовним винятком. Голого `get` уникайте.
- Місце `Optional` — тип результату. Не поле, не параметр і не обгортка для колекції.

`Optional` — це конвеєр, крізь який проходить щонайбільше одне значення. А що, як значень тисяча? Саме з цього запитання починається Stream API, наш наступний розділ.
