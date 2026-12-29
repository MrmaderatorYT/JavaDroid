# sealed-ієрархії

Крамниця приймає готівку й картку. Комісія залежить від способу оплати, і рахує її окремий модуль бухгалтерії:

```java run
public class Main {
    public static void main(String[] args) {
        Payment[] all = {new Cash(), new Card("Ощад"), new Voucher()};
        for (Payment p : all) {
            System.out.println(fee(p, 1000));
        }
    }

    static int fee(Payment p, int amount) {
        if (p instanceof Cash) return 0;
        if (p instanceof Card) return amount * 2 / 100;
        return 0;       // "іншого не буває"
    }
}

interface Payment { }

class Cash implements Payment { }

class Card implements Payment {
    final String bank;
    Card(String bank) { this.bank = bank; }
}

class Voucher implements Payment { }    // додали через пів року
```
```output
0
20
0
```

Коли писали `fee`, іншого справді не бувало. Через пів року хтось додав ваучери з комісією 5 %, і програма рахує їх безплатними. Ніхто не попередив, адже з погляду компілятора все гаразд: `Payment` може реалізувати будь-хто, тож останній рядок потрібен завжди.

Поліморфний метод `fee()` в самих платежах розв'язав би цю проблему. Але чи місце бухгалтерії в класі `Cash`? А податкам, а друку чека, а малюнку на екрані? Інколи види відомі наперед і їх небагато, зате операцій над ними багато, і з'являються вони в різних частинах програми. Для таких випадків потрібне інше: сказати мові, що перелік видів **закритий**.

## sealed: список допущених

З Java 17 (JEP 409) інтерфейс або клас можна *запечатати*:

```java run
public class Main {
    public static void main(String[] args) {
        Payment[] all = {new Cash(), new Card("Ощад"), new Voucher(300)};
        for (Payment p : all) {
            System.out.println(fee(p, 1000));
        }
    }

    static int fee(Payment p, int amount) {
        return switch (p) {
            case Cash c -> 0;
            case Card c -> amount * 2 / 100;
            case Voucher v -> Math.min(amount, v.limit) * 5 / 100;
        };
    }
}

sealed interface Payment permits Cash, Card, Voucher { }

final class Cash implements Payment { }

final class Card implements Payment {
    final String bank;
    Card(String bank) { this.bank = bank; }
}

final class Voucher implements Payment {
    final int limit;
    Voucher(int limit) { this.limit = limit; }
}
```
```output
0
20
15
```

`sealed` каже, що ієрархія запечатана, а `permits` перелічує всіх, кому дозволено бути безпосередніми нащадками. Стороннього класу компілятор не пустить:

```java compile-fail
sealed interface Payment permits Cash, Card { }

final class Cash implements Payment { }

final class Card implements Payment { }

final class Crypto implements Payment { }
```

`class is not allowed to extend sealed class: Payment (as it is not listed in its 'permits' clause)`.

У прикладі з'явився незвичний `switch`: він розгалужується не за значенням, а за *типом*. Рядок `case Voucher v ->` читайте так: «якщо це ваучер, назви його `v` і обчисли». Це водночас `instanceof`, приведення й оголошення змінної. Такий `switch` став частиною мови в Java 21, йому присвячено окремий розділ, а тут важливе одне: у ньому **немає `default`**.

## Вичерпність: компілятор рахує за вас

`switch`, який повертає значення, мусить мати відповідь на кожен випадок. Для запечатаної ієрархії компілятор знає всі випадки і бачить, що три гілки їх покривають. Подивіться, що станеться, коли видів побільшає, а гілку забудуть:

```java compile-fail
public class Main {
    static int fee(Payment p) {
        return switch (p) {
            case Cash c -> 0;
            case Card c -> 20;
        };
    }

    public static void main(String[] args) {
        System.out.println(fee(new Voucher()));
    }
}

sealed interface Payment permits Cash, Card, Voucher { }

final class Cash implements Payment { }

final class Card implements Payment { }

final class Voucher implements Payment { }
```

`the switch expression does not cover all possible input values`. Порівняйте з початком уроку. Там новий вид платежу тихо проскочив, тут він не дає зібрати програму, доки ви не обійдете *всі* місця, де треба ухвалити рішення. Компілятор склав для вас список справ.

> [!WARNING]
> Не додавайте до такого `switch` гілку `default` «про всяк випадок». Вона вмикає старий режим: новий вид знову тихо потрапить у загальну гілку. Уся користь від `sealed` саме в її відсутності.

Гарантія стосується як `switch`-виразу, так і `switch`-інструкції, якщо в її гілках є типи: вона теж мусить бути вичерпною.

:::quiz
У програмі п'ять вичерпних `switch` за запечатаним `Payment`, без `default`. Ви додали четвертий вид платежу до `permits`. Що станеться?
- [ ] Нічого, доки під час роботи не трапиться новий платіж
- [x] П'ять помилок компіляції, по одній на кожен `switch`
- [ ] Одна помилка компіляції біля `permits`
- [ ] Програма збереться, а нові платежі підуть у першу гілку
! Кожен із цих `switch` перестав бути вичерпним, і компілятор покаже всі. З `default` вийшов би перший варіант: програма зібралася б, а помилка чекала б на клієнта.
:::

## Правила гри

Кожен клас із `permits` мусить сказати, що буде *далі* вниз по ієрархії. Варіантів три:

- `final` — далі нікого;
- `sealed` — далі знову лише перелічені;
- `non-sealed` — тут печатку знято, успадковувати може хто завгодно.

Не написати нічого не можна, компілятор вимагає відповіді: `sealed, non-sealed or final modifiers expected`. Записи (record) неявно фінальні, а переліки (enum) не пускають сторонніх нащадків самі, тож їм додаткове слово не потрібне.

```text
 sealed Payment
 ├── final Cash
 ├── sealed Card
 │    ├── final Debit
 │    └── final Credit
 └── non-sealed Custom      ← тут двері відчинено
      ├── будь-що
      └── ...
```

Вичерпність від `non-sealed` не страждає: гілка `case Custom c` перехопить усіх його нащадків, навіть невідомих. Слово `non-sealed` вживають рідко, коли серед відомих видів свідомо лишають один для розширень.

Ще два обмеження:

- Нащадки мають бути поруч: в одному модулі з предком, а якщо модулів немає, то в одному пакеті. Печатка має сенс, лише коли всіх пише одна команда.
- Якщо всі нащадки оголошені в тому самому файлі, `permits` можна не писати, компілятор складе список сам. Для маленьких ієрархій так і роблять.

Запечатати можна й клас, зокрема абстрактний: `abstract sealed class Shape permits Circle, Rect`. Правила ті самі.

## Нащо sealed, якщо є enum

Перелік (enum), якому невдовзі присвятимо цілий розділ, теж задає закритий набір варіантів. Різниця в тому, *що* закрито:

| | `enum` | `sealed` |
|---|---|---|
| Закрито набір | значень (об'єктів) | типів |
| Скільки об'єктів | рівно по одному на варіант | скільки завгодно |
| Дані варіантів | однакові поля в усіх | у кожного свої |
| Приклад | день тижня, масть карти | вид платежу, результат запиту |

П'ятниця одна на всю програму, і більше даних, ніж в інших днів, у неї немає. Це `enum`. Карток мільйони, у кожної свій банк, а готівка банку не має. Це `sealed`.

## Стани, які неможливо переплутати

Найцікавіше застосування запечатаних типів — опис стану. Ось завантаження файла, записане «як зазвичай»:

```java
class Download {
    boolean started;
    boolean finished;
    int percent;            // якщо завантажується
    String path;            // якщо завершено
    String error;           // якщо не вдалося
}
```

Скільки станів насправді? Чотири: чекає, триває, готово, помилка. А скільки можна записати в ці поля? Безліч: `finished`, але `path` порожній; є водночас і `path`, і `error`; завершено, та ніколи не розпочато. Кожна така комбінація — потенційна помилка, і весь код навколо мусить бути готовим до абсурду.

Нехай кожен стан буде окремим типом і має рівно ті дані, які мають сенс саме для нього:

```java run
public class Main {
    public static void main(String[] args) {
        State[] history = {
            new Waiting(), new Running(40), new Running(95),
            new Done("звіт.pdf"), new Failed("немає мережі")
        };
        for (State s : history) {
            System.out.println(describe(s));
        }
    }

    static String describe(State s) {
        return switch (s) {
            case Waiting w -> "у черзі";
            case Running r when r.percent > 90 -> "майже готово";
            case Running r -> r.percent + "%";
            case Done d -> "збережено: " + d.path;
            case Failed f -> "помилка: " + f.reason;
        };
    }
}

sealed interface State { }

final class Waiting implements State { }

final class Running implements State {
    final int percent;
    Running(int percent) { this.percent = percent; }
}

final class Done implements State {
    final String path;
    Done(String path) { this.path = path; }
}

final class Failed implements State {
    final String reason;
    Failed(String reason) { this.reason = reason; }
}
```
```output
у черзі
40%
майже готово
збережено: звіт.pdf
помилка: немає мережі
```

Спитати шлях у завантаження, що триває, більше не вийде: у `Running` такого поля просто немає. Компілятор охороняє те, що раніше доводилося тримати в голові. Цю ідею формулюють так: **зробіть неправильні стани такими, що їх неможливо записати**.

Слово `when` додає до типу умову, гілки перевіряються зверху вниз. Гілка `case Running r` без умови все одно потрібна: компілятор не вгадує, чи покривають умови всі відсотки.

:::quiz
Чому для станів завантаження краще `sealed`, ніж `enum` зі значеннями `WAITING, RUNNING, DONE, FAILED`?
- [ ] `enum` не можна вживати у `switch`
- [ ] `enum` не гарантує вичерпності
- [ ] `sealed` витрачає менше пам'яті
- [x] Різні стани мають різні дані: відсоток, шлях, причину
! `switch` за `enum` працює й теж буває вичерпним, тож для самої лише назви стану вистачило б його. Але відсоток і шлях довелося б тримати десь поруч, у полях, які мають сенс не завжди, і ми повернулися б до початку.
:::

## Два способи додавати нове

Час зіставити цей підхід із поліморфізмом. Вони не конкуренти, а відповіді на різні запитання:

- **Відкрита ієрархія з методами.** Легко додати новий *вид*: пишете клас, решта не змінюється. Важко додати нову *операцію*: треба зайти в кожен клас.
- **Запечатана ієрархія зі `switch`.** Легко додати нову *операцію*: пишете один метод зі `switch`. Важко додати новий *вид*: треба оновити всі `switch`, зате компілятор покаже кожен.

Запитайте себе, що змінюватиметься частіше. Способи доставки, фільтри, теми оформлення, які дописуватимуть інші, — відкритий інтерфейс. Стани, результати запитів, вузли формули, види подій — запечатаний.

> [!DEEP]
> Що буде, коли `switch` скомпільовано за старим списком, а клас із новим видом додано пізніше, без перекомпіляції? Компілятор це передбачив і потай додав гілку, яка кидає `MatchException`. Тож навіть тоді програма не піде хибним шляхом мовчки. А сам список допущених зберігається в `.class` окремим атрибутом `PermittedSubclasses`, і HotSpot перевіряє його під час завантаження класу: підсунути зайвого нащадка в обхід компілятора теж не вийде.

:::exercise Операції з рахунком
Подія рахунка — це поповнення, зняття або блокування. Допишіть запечатану ієрархію `Event` і метод `apply`.

- `Deposit` має поле `int amount`, `Withdraw` — `int amount`, `Freeze` — `String reason`. Класи `final`, конструктори приймають це значення.
- `apply(int balance, Event e)` повертає новий баланс. Поповнення додає суму; зняття віднімає, але якщо грошей замало, баланс не змінюється; блокування баланс не змінює.
- `describe(Event e)` повертає `+сума`, `-сума` або `блок: причина`.

Обидва методи пишіть через `switch` **без** `default`. Програма друкує для кожної події опис і баланс після неї.

@hint `sealed interface Event { }` без `permits` підходить, бо всі класи в одному файлі.
@hint Недостачу зручно описати умовою: `case Withdraw w when w.amount > balance -> balance;`, а нижче звичайна гілка `case Withdraw w`.

```java starter
public class Main {
    public static void main(String[] args) {
        Event[] events = {
            new Deposit(500), new Withdraw(200), new Withdraw(900),
            new Freeze("підозра")
        };
        int balance = 0;
        for (Event e : events) {
            balance = apply(balance, e);
            System.out.println(describe(e) + " => " + balance);
        }
    }

    static int apply(int balance, Event e) {
        return balance; // TODO
    }

    static String describe(Event e) {
        return "?"; // TODO
    }
}

interface Event { } // TODO: запечатати

class Deposit implements Event {
    Deposit(int amount) { } // TODO
}

class Withdraw implements Event {
    Withdraw(int amount) { } // TODO
}

class Freeze implements Event {
    Freeze(String reason) { } // TODO
}
```
```java solution
public class Main {
    public static void main(String[] args) {
        Event[] events = {
            new Deposit(500), new Withdraw(200), new Withdraw(900),
            new Freeze("підозра")
        };
        int balance = 0;
        for (Event e : events) {
            balance = apply(balance, e);
            System.out.println(describe(e) + " => " + balance);
        }
    }

    static int apply(int balance, Event e) {
        return switch (e) {
            case Deposit d -> balance + d.amount;
            case Withdraw w when w.amount > balance -> balance;
            case Withdraw w -> balance - w.amount;
            case Freeze f -> balance;
        };
    }

    static String describe(Event e) {
        return switch (e) {
            case Deposit d -> "+" + d.amount;
            case Withdraw w -> "-" + w.amount;
            case Freeze f -> "блок: " + f.reason;
        };
    }
}

sealed interface Event { }

final class Deposit implements Event {
    final int amount;
    Deposit(int amount) { this.amount = amount; }
}

final class Withdraw implements Event {
    final int amount;
    Withdraw(int amount) { this.amount = amount; }
}

final class Freeze implements Event {
    final String reason;
    Freeze(String reason) { this.reason = reason; }
}
```
```output
+500 => 500
-200 => 300
-900 => 300
блок: підозра => 300
```
:::

## Підсумок

- `sealed` закриває перелік безпосередніх нащадків, `permits` його називає, а в межах одного файла список складається сам.
- Кожен нащадок оголошує себе `final`, `sealed` або `non-sealed`.
- `switch` за запечатаним типом вичерпний без `default`, і новий вид перетворює забудькуватість на помилку компіляції.
- `enum` закриває набір значень, `sealed` — набір типів із різними даними.
- Запечатаними типами зручно описувати стани так, щоб нісенітницю не можна було навіть записати.

Ми навчилися будувати власні типи та цілі їхні родини. Далі повернемося до кореня всіх класів, `Object`, і навчимо об'єкти правильно порівнюватися, друкуватися й упорядковуватися.
