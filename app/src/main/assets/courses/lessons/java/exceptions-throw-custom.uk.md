# throw, throws і власні винятки

Рахунок створили зранку. Увечері програма впала, коли друкувала виписку. Де помилка?

```java run jvm throws
public class Main {
    static class Account {
        final String owner;
        int balance;

        Account(String owner, int balance) {
            this.owner = owner;
            this.balance = balance;
        }

        String title() {
            return owner.toUpperCase() + ": " + balance;
        }
    }

    public static void main(String[] args) {
        Account account = new Account(null, -500);
        System.out.println("рахунок створено");
        // ...минуло пів дня...
        System.out.println(account.title());
    }
}
```
```output
рахунок створено
Exception in thread "main" java.lang.NullPointerException: Cannot invoke "String.toUpperCase()" because "this.owner" is null
	at Main$Account.title(Main.java:12)
	at Main.main(Main.java:20)
```

Трасування показує на `title()`, але метод не винен. Винен той, хто створив рахунок без власника та ще й із від'ємним залишком, а конструктор це мовчки прийняв. Знайома ситуація: ми бачили її з коробкою типу `Object`. Помилка народилася в одному місці, а вибухнула в іншому.

Перший крок до добрих винятків — кидати їх **рано**. Метод має перевірити, що отримав, до того як щось зробити, і відмовитися одразу. Цей принцип зветься **fail fast**: падай швидко, поруч із причиною.

## throw: перевіряємо на вході

```java run
import java.util.Objects;

public class Main {
    static class Account {
        final String owner;
        int balance;

        Account(String owner, int balance) {
            this.owner = Objects.requireNonNull(owner, "owner");
            if (balance < 0) {
                throw new IllegalArgumentException(
                        "початковий залишок має бути >= 0, отримано "
                        + balance);
            }
            this.balance = balance;
        }
    }

    static void open(String owner, int balance) {
        try {
            Account account = new Account(owner, balance);
            System.out.println("відкрито: " + account.owner);
        } catch (NullPointerException | IllegalArgumentException e) {
            System.out.println(e.getClass().getSimpleName()
                    + ": " + e.getMessage());
        }
    }

    public static void main(String[] args) {
        open("Леся", 100);
        open(null, 100);
        open("Іван", -500);
    }
}
```
```output
відкрито: Леся
NullPointerException: owner
IllegalArgumentException: початковий залишок має бути >= 0, отримано -500
```

`Objects.requireNonNull` перевіряє аргумент і *повертає його*, тому зручно стоїть просто в присвоєнні. Для `null` він кидає `NullPointerException`: у стандартній бібліотеці саме так заведено повідомляти про непроханий `null`.

Коли виняток вилітає з конструктора, об'єкт так і не стає доступним: вираз `new` не повертає нічого, і змінна `account` не отримує значення. Отже, рахунка з від'ємним залишком у програмі **не існує й не може існувати**. Усі інші методи класу можуть на це покластися й нічого не перевіряти повторно.

Для таких перевірок зазвичай вистачає трьох стандартних класів:

| Клас | Коли кидати |
|---|---|
| `NullPointerException` | аргумент `null`, а не мав би |
| `IllegalArgumentException` | значення аргументу неприйнятне саме по собі |
| `IllegalStateException` | аргументи гарні, але об'єкт зараз не готовий: закритий, порожній, не запущений |

> [!NOTE]
> Для індексів є готове `Objects.checkIndex(index, length)`: або поверне індекс, або кине `IndexOutOfBoundsException` зі зрозумілим текстом. Писати цю перевірку власноруч більше не треба.

## throw і throws

Два слова різняться однією літерою, і їх плутають усі. Насправді вони роблять геть різне.

| | `throw` | `throws` |
|---|---|---|
| Де стоїть | у тілі методу | у заголовку методу |
| Що робить | кидає *об'єкт* просто зараз | попереджає, які *типи* можуть вилетіти |
| Після нього | один вираз: `throw new X()` | перелік класів: `throws A, B` |

`throws` нічого не кидає. Це частина договору, як тип параметра. Для перевірюваних винятків без нього не обійтися, про це був урок про ієрархію. Для неперевірюваних писати його можна, але компілятор на це не зважає; краще згадати про них у документації, у рядку `@throws`.

### Перевизначення звужує, а не розширює

Договір має наслідок для успадкування. Хто працює з об'єктом через інтерфейс, той готується лише до винятків, оголошених в інтерфейсі. Тому реалізація не має права додати нових перевірюваних:

```java compile-fail
import java.io.IOException;

interface Greeting {
    String text();
}

class FileGreeting implements Greeting {
    public String text() throws IOException {
        return "привіт";
    }
}
```

```text
error: text() in FileGreeting cannot implement
       text() in Greeting
    public String text() throws IOException {
                  ^
  overridden method does not throw IOException
```

А от пообіцяти *менше* можна завжди: якщо в інтерфейсі написано `throws IOException`, реалізація може оголосити лише `FileNotFoundException` або не оголосити нічого. Викликач приготувався до гіршого, і приємний сюрприз йому не зашкодить:

```java run
import java.io.*;

public class Main {
    interface Source {
        String load() throws IOException;
    }

    static class Memory implements Source {
        public String load() { return "дані з пам'яті"; }   // без throws
    }

    static class Missing implements Source {
        public String load() throws FileNotFoundException {
            throw new FileNotFoundException("notes.txt");
        }
    }

    public static void main(String[] args) {
        Memory memory = new Memory();
        System.out.println(memory.load());       // try не потрібен

        Source[] sources = {memory, new Missing()};
        for (Source source : sources) {
            try {
                System.out.println("є: " + source.load());
            } catch (IOException e) {
                System.out.println("немає: " + e.getMessage());
            }
        }
    }
}
```
```output
дані з пам'яті
є: дані з пам'яті
немає: notes.txt
```

Для змінної типу `Memory` компілятор знає, що винятків не буде, і `try` не вимагає. Для змінної типу `Source` того самого об'єкта — вимагає. Усе вирішує *оголошений тип* змінної, а не те, що в ній лежить.

:::quiz
Інтерфейс оголошує `void run()` без `throws`. Реалізація викликає метод, що кидає перевірюваний `IOException`. Що можна зробити?
- [ ] Дописати `throws IOException` у реалізації
- [x] Спіймати його й кинути неперевірюваний виняток, передавши `IOException` як причину
- [ ] Нічого: такий інтерфейс реалізувати неможливо
- [ ] Дописати `throws RuntimeException`, і компілятор пропустить `IOException`
! Розширити договір реалізація не може. Лишається обробити виняток на місці або загорнути в неперевірюваний, скажімо, `UncheckedIOException`. Слово `throws RuntimeException` дозволу на `IOException` не дає: це різні гілки дерева. Про обгортання й причини буде окремий урок.
:::

## Власний клас винятку

Користувач переказує 300 гривень, а на рахунку 120. Що кинути? `IllegalStateException` підійде за змістом. Але той, хто ловить, захоче показати «Бракує 180 грн, поповнити?». Де взяти 180? Хіба що розбирати текст повідомлення, а це жах: хтось виправить у ньому кому, і програма зламається.

Повідомлення пишуть для людини. Для програми потрібні **тип** і **поля**:

```java run
public class Main {
    static class InsufficientFundsException extends Exception {
        private final int balance;
        private final int requested;

        InsufficientFundsException(int balance, int requested) {
            super("потрібно " + requested + ", доступно " + balance);
            this.balance = balance;
            this.requested = requested;
        }

        int missing() { return requested - balance; }
    }

    static class Account {
        private int balance;

        Account(int balance) { this.balance = balance; }

        void withdraw(int amount) throws InsufficientFundsException {
            if (amount <= 0) {
                throw new IllegalArgumentException("сума: " + amount);
            }
            if (amount > balance) {
                throw new InsufficientFundsException(balance, amount);
            }
            balance -= amount;
        }

        void deposit(int amount) { balance += amount; }
    }

    public static void main(String[] args) {
        Account account = new Account(120);
        try {
            account.withdraw(300);
        } catch (InsufficientFundsException e) {
            System.out.println("Не вийшло: " + e.getMessage());
            System.out.println("Поповніть на " + e.missing() + " грн");
        }
    }
}
```
```output
Не вийшло: потрібно 300, доступно 120
Поповніть на 180 грн
```

Клас винятку — звичайний клас. Успадкували потрібного предка, передали повідомлення в `super(…)`, додали поля. Поля роблять `final`: виняток — це звіт про подію, а події не змінюються.

Подивіться, як у `withdraw` розведено два випадки. Від'ємна сума — помилка того, хто пише код, тому неперевірюваний `IllegalArgumentException`. Брак грошей — звичайне життя, до якого інтерфейс мусить бути готовим, тому перевірюваний виняток у заголовку. І зверніть увагу на порядок: спочатку всі перевірки, і лише *потім* зміна `balance`. Якби навпаки, після винятку рахунок лишився б зіпсованим.

> [!TIP]
> У реальному проєкті додайте й другий конструктор — із параметром `Throwable cause`, який передають у `super(message, cause)`. Без нього ваш виняток не зможе зберегти першопричину, а вона, як ми побачимо за два уроки, часто найцінніша.

### Коли власний клас зайвий

Створюйте його, якщо хтось ловитиме *саме цей* випадок або читатиме поля. В інших випадках стандартні класи кращі, бо їх усі знають. Клас `MyAppException`, який означає «щось сталося», не додає нічого, крім файла в проєкті.

:::quiz
Навіщо в `InsufficientFundsException` окремі поля, якщо в повідомленні вже є обидва числа?
- [ ] Поля роблять виняток перевірюваним
- [ ] Без полів JVM не запише трасування
- [x] Програма зможе взяти числа напряму, не розбираючи текст, який будь-коли можуть змінити
- [ ] Повідомлення губиться, коли виняток кидають далі
! Текст призначено людині: його перекладають, уточнюють, скорочують. Код, що залежить від формулювання, ламається непомітно. На перевірюваність впливає лише предок, а трасування й повідомлення є в кожного винятку.
:::

## Перевірюваний чи ні

Найчастіше запитання про власні винятки. Спростімо його до двох перевірок.

1. Чи може той, хто викликає метод, **запобігти** помилці? Якщо так (передати правильний аргумент, спершу запитати `isEmpty()`), виняток вказує на баг. Робіть неперевірюваний.
2. Якщо запобігти не можна, чи зможе він **відреагувати**? Є сенс спробувати ще раз, запропонувати інше, пояснити користувачеві? Тоді перевірюваний виправданий. Якщо ж майже всі лише прокидатимуть його далі, неперевірюваний позбавить їх зайвого клопоту.

Коли вагаєтеся, беріть неперевірюваний: він не змушує всіх писати обробку, від якої, можливо, немає користі. Але вирішуйте до того, як методом почнуть користуватися, бо перехід у будь-який бік ламає чужий код. Додали перевірюваний виняток — кожен виклик без `try` перестане компілюватися. Прибрали — компілятор відкине обробники, яким уже нема чого ловити.

### Родина винятків

Якщо в модулі кілька споріднених проблем, дайте їм спільного предка. Тоді викликач сам обирає, наскільки докладно реагувати:

```java run
public class Main {
    static class PaymentException extends RuntimeException {
        PaymentException(String message) { super(message); }
    }

    static class CardExpiredException extends PaymentException {
        CardExpiredException(String month) {
            super("картка дійсна до " + month);
        }
    }

    static class LimitException extends PaymentException {
        final int limit;
        LimitException(int limit) {
            super("денний ліміт " + limit);
            this.limit = limit;
        }
    }

    static void pay(int amount) {
        if (amount > 1000) throw new LimitException(1000);
        if (amount == 13) throw new CardExpiredException("11/2026");
        if (amount == 0) throw new PaymentException("порожній платіж");
    }

    public static void main(String[] args) {
        for (int amount : new int[] {5000, 13, 0, 250}) {
            try {
                pay(amount);
                System.out.println(amount + ": сплачено");
            } catch (LimitException e) {
                System.out.println(amount + ": спробуйте " + e.limit);
            } catch (PaymentException e) {
                System.out.println(amount + ": " + e.getMessage());
            }
        }
    }
}
```
```output
5000: спробуйте 1000
13: картка дійсна до 11/2026
0: порожній платіж
250: сплачено
```

Для ліміту є особлива реакція, решта платіжних проблем обробляється однаково, а `NullPointerException` чи інший баг пройде повз обидва обробники й не сховається під виглядом «проблеми з оплатою».

> [!DEEP]
> Чи може винятком бути запис (record)? Ні: кожен запис уже успадковує `java.lang.Record`, а другого предка в Java бути не може. Узагальненим клас винятку теж не зробити, про причину йшлося в уроці про стирання. Зате ієрархію можна оголосити `sealed`, і тоді `switch` за типом винятку компілятор перевірить на повноту.

## Повідомлення, що допомагають

Повідомлення читатиме стомлена людина, можливо ви, о другій ночі, маючи тільки цей рядок. Порівняйте:

| Погано | Добре |
|---|---|
| `помилка` | `вік має бути від 0 до 150, отримано -7` |
| `неправильний файл` | `settings.txt, рядок 12: очікував 'ключ=значення', а там 'port 80'` |
| `null` | `customer.email не заповнено, customer.id=4711` |

Добре повідомлення відповідає на три запитання: **що** не так, **яке значення** отримали, **чого** чекали. Значення беріть у лапки, інакше порожнього рядка чи зайвого пробілу не видно.

> [!WARNING]
> Не кладіть у повідомлення паролів, токенів, номерів карток. Тексти винятків потрапляють у журнали та системи збору помилок, а журнали читає значно більше людей, ніж ви думаєте.

:::exercise Склад без сюрпризів
Напишіть клас `OutOfStockException`, який успадковує `Exception`, зберігає кількість товару на складі й має метод `available()`. Повідомлення: `просили 10, є 4` (з відповідними числами).

Метод `Warehouse.take(int count)`:

- для `count <= 0` кидає `IllegalArgumentException` з текстом `кількість має бути > 0, отримано 0`;
- якщо товару бракує, кидає `OutOfStockException`, не змінюючи залишку;
- інакше зменшує залишок.

Метод `takeAsMuchAsPossible` у `main` бере скільки просили, а коли бракує, друкує повідомлення винятку й бере все, що є.

@hint Конструктор винятку викликає `super("просили " + requested + ", є " + available)`.
@hint `take` має оголосити `throws OutOfStockException`, а `IllegalArgumentException` оголошувати не треба.
@hint Порядок: спершу обидві перевірки, потім `stock -= count`.

```java starter
public class Main {
    // TODO: static class OutOfStockException extends Exception

    static class Warehouse {
        int stock;
        Warehouse(int stock) { this.stock = stock; }

        void take(int count) {
            stock -= count;   // TODO: перевірки
        }
    }

    static void takeAsMuchAsPossible(Warehouse warehouse, int count) {
        warehouse.take(count);   // TODO: try/catch
    }

    public static void main(String[] args) {
        Warehouse warehouse = new Warehouse(7);
        takeAsMuchAsPossible(warehouse, 3);
        System.out.println("лишилося " + warehouse.stock);
        takeAsMuchAsPossible(warehouse, 10);
        System.out.println("лишилося " + warehouse.stock);
        try {
            warehouse.take(0);
        } catch (Exception e) {
            System.out.println(e.getMessage());
        }
    }
}
```
```java solution
public class Main {
    static class OutOfStockException extends Exception {
        private final int available;

        OutOfStockException(int requested, int available) {
            super("просили " + requested + ", є " + available);
            this.available = available;
        }

        int available() { return available; }
    }

    static class Warehouse {
        int stock;
        Warehouse(int stock) { this.stock = stock; }

        void take(int count) throws OutOfStockException {
            if (count <= 0) {
                throw new IllegalArgumentException(
                        "кількість має бути > 0, отримано " + count);
            }
            if (count > stock) throw new OutOfStockException(count, stock);
            stock -= count;
        }
    }

    static void takeAsMuchAsPossible(Warehouse warehouse, int count) {
        try {
            warehouse.take(count);
        } catch (OutOfStockException e) {
            System.out.println(e.getMessage());
            warehouse.stock -= e.available();
        }
    }

    public static void main(String[] args) {
        Warehouse warehouse = new Warehouse(7);
        takeAsMuchAsPossible(warehouse, 3);
        System.out.println("лишилося " + warehouse.stock);
        takeAsMuchAsPossible(warehouse, 10);
        System.out.println("лишилося " + warehouse.stock);
        try {
            warehouse.take(0);
        } catch (Exception e) {
            System.out.println(e.getMessage());
        }
    }
}
```
```output
лишилося 4
просили 10, є 4
лишилося 0
кількість має бути > 0, отримано 0
```
:::

## Підсумок

- Перевіряйте аргументи на вході й кидайте одразу. Тоді трасування показує на справжнього винуватця, а зіпсованих об'єктів не існує.
- `throw` кидає об'єкт, `throws` описує договір. Перевизначений метод може обіцяти менше перевірюваних винятків, але не більше.
- Власний клас виправданий, коли його ловитимуть окремо або читатимуть поля. Дані для програми — у полях, а текст — для людей.
- Можна запобігти — неперевірюваний, не можна запобігти, але можна відреагувати — перевірюваний.
- Добре повідомлення каже, що не так, яке значення отримали й чого чекали.

Досі наші методи, що падали, нічого за собою не лишали. А якщо метод устиг відкрити файл або з'єднання? Хто їх закриє, коли прилетить виняток?
