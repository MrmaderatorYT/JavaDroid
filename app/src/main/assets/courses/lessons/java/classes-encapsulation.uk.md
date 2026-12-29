# Інкапсуляція, пакети та модифікатори доступу

Конструктор рахунка перевіряє, що баланс не від'ємний. Ми пишалися цією перевіркою цілих два уроки. А тепер хтось пише один рядок:

```java run
public class Main {
    public static void main(String[] args) {
        Account account = new Account(100);
        account.withdraw(500);
        System.out.println(account.balance);

        account.balance -= 500;     // а можна й так
        System.out.println(account.balance);
    }
}

class Account {
    int balance;

    Account(int balance) {
        if (balance < 0) throw new IllegalArgumentException("борг");
        this.balance = balance;
    }

    void withdraw(int amount) {
        if (amount <= 0 || amount > balance) {
            System.out.println("відмовлено");
            return;
        }
        balance -= amount;
    }
}
```
```output
відмовлено
100
-400
```

Метод `withdraw` пильно охороняє двері, а стіни поруч немає. Поле відкрите, і всі перевірки обходяться одним `-=`. Якщо таке можливо в одному місці, то баланс уже не можна вважати невід'ємним *ніде*, і кожен метод знову мусить усе перевіряти.

## Стіна довкола даних

Виправлення складається з одного слова:

```java compile-fail
public class Main {
    public static void main(String[] args) {
        Account account = new Account();
        account.balance -= 500;
    }
}

class Account {
    private int balance = 100;
}
```

`balance has private access in Account`. Тепер баланс міняють лише методи самого класу. Їх кілька, вони поруч, і всі можна прочитати за хвилину. Якщо кожен із них залишає баланс невід'ємним, а конструктор починає з невід'ємного, то баланс невід'ємний *завжди*. Це справжній доказ, а не надія. Умову, яка виконується між усіма викликами методів, ми вже назвали **інваріантом**, і саме закриті поля дають змогу її гарантувати.

Цей прийом називають **інкапсуляцією** (encapsulation). Клас ділиться на дві частини:

- **інтерфейс** — те, що обіцяно іншим: конструктори й методи, видимі ззовні;
- **реалізація** — те, як це зроблено: поля, допоміжні методи.

Другу перевагу помітно пізніше, коли програма росте. Те, чого ніхто не бачить, можна вільно міняти. Захочете зберігати гроші в копійках у `long` — перепишете кілька методів одного класу. З відкритим полем довелося б шукати всі місця, де його читали.

> [!NOTE]
> `private` охороняє від помилок програміста, а не від зловмисника. Рефлексія, з якою ми познайомимося ближче до кінця курсу, уміє читати й приватні поля. Паролі модифікатором доступу не захищають.

### Приватне для класу, а не для об'єкта

Тонкість, яка дивує: два рахунки бачать приватні поля один одного.

```java run
public class Main {
    public static void main(String[] args) {
        Account olena = new Account(300);
        Account marko = new Account(50);
        System.out.println(olena.transfer(marko, 120));
        System.out.println(olena.transfer(marko, 1000));
        System.out.println(olena.balance() + " " + marko.balance());
    }
}

class Account {
    private int balance;

    Account(int balance) {
        this.balance = balance;
    }

    boolean transfer(Account to, int amount) {
        if (amount <= 0 || amount > balance) return false;
        balance -= amount;
        to.balance += amount;       // чуже приватне поле!
        return true;
    }

    int balance() {
        return balance;
    }
}
```
```output
true
false
180 170
```

Так задумано. Межа проходить навколо *коду* класу: хто пише `Account`, той знає його правила й не порушить їх в іншому екземплярі. Без цього ані переказ, ані порівняння двох об'єктів не написати, не відкривши поле всім.

## Пакети: прізвища для класів

Перш ніж говорити про інші рівні доступу, потрібне поняття **пакета** (package). Стандартна бібліотека містить тисячі класів, ваша програма має свої, сторонні бібліотеки — свої. Рано чи пізно два класи назвуть однаково. Пакет додає до імені «прізвище»: повна назва `String` — це `java.lang.String`.

Пакет оголошують на самому початку файла (вище можуть стояти тільки коментарі), і тека має йому відповідати:

```java
// файл ua/clinic/billing/Invoice.java
package ua.clinic.billing;

import java.time.LocalDate;     // один клас
import java.util.*;             // усі класи пакета java.util

public class Invoice {
    private LocalDate issued;
}
```

Щоб назви не збігалися в усьому світі, пакет починають із домену, який вам належить, записаного навпаки: `com.google.gson`, `org.junit`.

Про `import` побутує міф, ніби він щось завантажує чи сповільнює програму. Насправді це суто скорочення для компілятора: дозвіл писати `LocalDate` замість `java.time.LocalDate`. У байткоді завжди стоять повні імена, а рядків `import` там немає взагалі. Класи з `java.lang` та з власного пакета доступні без імпорту.

Якщо зірочки з двох пакетів принесли однакове ім'я, компілятор не вгадуватиме:

```java compile-fail
import java.sql.*;
import java.util.*;

public class Main {
    public static void main(String[] args) {
        Date today = null;
    }
}
```

`reference to Date is ambiguous`: клас `Date` є і в `java.sql`, і в `java.util`. Лікується точним імпортом потрібного (`import java.util.Date;` сильніший за зірочку) або повним ім'ям на місці.

Назви схожі на дерево, але мова його не бачить. Для неї `java.util` і `java.util.concurrent` — два незалежні пакети, і `import java.util.*` не охоплює другий.

> [!WARNING]
> Файл без рядка `package` потрапляє в *пакет за замовчуванням*. Для вправ у цьому курсі це зручно, для справжніх програм погано: імпортувати клас із безіменного пакета неможливо, тож код з інших пакетів його просто не побачить.

:::quiz
Програма містить `import java.util.*;`. Чого можна очікувати?
- [ ] Усі класи `java.util` буде завантажено під час запуску
- [ ] Класи з `java.util.concurrent` теж можна писати коротко
- [x] На швидкість виконання це не вплине
- [ ] Готовий файл `.class` помітно збільшиться
! Імпорт існує лише для компілятора. JVM завантажує клас тоді, коли він уперше знадобиться, хай там скільки імпортів у файлі. А `java.util.concurrent` — окремий пакет, і зірочка до нього не дістає.
:::

## Чотири рівні доступу

Тепер картина повна. Кожне поле, метод чи конструктор має один із чотирьох рівнів:

| Модифікатор | Той самий клас | Той самий пакет | Нащадок в іншому пакеті | Будь-хто |
|---|---|---|---|---|
| `private` | так | ні | ні | ні |
| (нічого) | так | так | ні | ні |
| `protected` | так | так | так | ні |
| `public` | так | так | так | так |

Коли не написати нічого, вийде **пакетний** доступ (package-private). Окремого слова для нього немає. Класи верхнього рівня мають лише два варіанти: `public` або пакетний.

Пакетний доступ недооцінюють. Уявіть пакет `ua.clinic.billing` із десятком класів, які тісно співпрацюють. Назовні потрібен тільки `Invoice`, тож лише він `public`. Решта — внутрішня кухня, яку можна переробити в п'ятницю ввечері, і ніхто за межами пакета цього не помітить.

Загальне правило: **починайте з найвужчого доступу** й розширюйте, коли є потреба. Відкрити закрите легко. Закрити відкрите — значить зламати код усім, хто встиг ним скористатися.

### Чим хитрий protected

`protected` задумано для нащадків, але в Java він поступливіший, ніж здається, і суворіший водночас. Поступливіший, бо відкриває доступ ще й усьому пакету. А суворіший ось у чому: нащадок з *іншого* пакета має доступ до захищеного члена лише через посилання на власний тип.

Перевірити це легко на методі `clone()`, який у класі `Object` (пакет `java.lang`) оголошено як `protected`. Будь-який клас є нащадком `Object`, проте:

```java compile-fail
public class Main {
    public static void main(String[] args) throws Exception {
        Object something = new Object();
        something.clone();
    }
}
```

Компілятор: `clone() has protected access in Object`. `Main` — нащадок `Object`, але змінна `something` може вказувати на що завгодно, і `Main` не має права порпатися в нутрощах сторонньої родини. Виклик `this.clone()` усередині `Main` був би дозволений. Сенс захисту такий: нащадок відповідає за *свою* частину, а не за всіх родичів.

Пам'ятайте також, що `protected` — це обіцянка. Нащадка може написати хтось у світі, про кого ви не знаєте, тож захищене поле змінити не легше, ніж публічне.

:::quiz
Метод оголошено як `void recalculate()` без модифікатора в класі `ua.shop.Cart`. Хто може його викликати?
- [ ] Лише сам клас `Cart`
- [ ] Будь-який клас, адже обмежень не вказано
- [ ] Класи `ua.shop` і нащадки `Cart` з будь-яких пакетів
- [x] Класи пакета `ua.shop`
! Відсутність модифікатора означає пакетний доступ. Нащадкам з інших пакетів він закритий, для них існує `protected`. І підпакет `ua.shop.reports` теж сторонній: для мови це зовсім інший пакет.
:::

## Гетери й сетери без фанатизму

Багато підручників зводять інкапсуляцію до рецепта: поле `private`, а поруч `getX()` і `setX()`. Середовище розробки генерує їх однією кнопкою. Погляньмо, що дала така «інкапсуляція»:

```java
class Account {
    private int balance;
    public int getBalance() { return balance; }
    public void setBalance(int balance) { this.balance = balance; }
}
```

`account.setBalance(-400)` працює так само добре, як `account.balance = -400`. Поле формально закрите, а інваріанта немає. Сетер без думки — це публічне поле з довшим записом.

Запитання має бути не «які поля є», а «що з цим об'єктом *роблять*». Рахунок поповнюють, з нього знімають, переказують. Жодна з цих дій не зветься «встановити баланс». Тому в хорошого рахунка є `deposit` і `withdraw`, є метод, який показує баланс, а сетера немає.

Сам по собі метод читання нормальний, коли значення справді комусь потрібне. (Назва `getBalance()` узвичаєна у багатьох бібліотеках і на Android; у новішому коді й у записах (record) пишуть просто `balance()`.) Сетер теж буває доречним, якщо властивість справді можна вільно змінювати, наприклад колір пензля. Просто пишіть їх тому, що треба, а не за звичкою.

### Не питай, а кажи

Схожа пастка чатує з боку того, хто користується об'єктом. Порівняйте два стилі:

```java
// Питаємо і вирішуємо за нього
if (thermostat.getTemperature() < thermostat.getTarget()) {
    thermostat.setHeating(true);
}

// Кажемо, чого хочемо
thermostat.update(currentTemperature);
```

У першому варіанті правило «коли гріти» живе поза термостатом. Скопіюють його в три місця, а виправлять у двох. Другий стиль називають **tell, don't ask**: тримайте рішення поряд із даними, на яких воно ґрунтується. Ось повний клас, у якого назовні стирчать тільки дії:

```java run
public class Main {
    public static void main(String[] args) {
        Thermostat t = new Thermostat(20);
        int[] readings = {18, 19, 20, 21, 20, 19, 18};
        StringBuilder log = new StringBuilder();
        for (int r : readings) {
            t.update(r);
            log.append(r).append(t.isHeating() ? "+ " : "- ");
        }
        System.out.println(log.toString().trim());
    }
}

class Thermostat {
    private static final int GAP = 1;
    private final int target;
    private boolean heating;

    Thermostat(int target) {
        if (target < 5 || target > 30) {
            throw new IllegalArgumentException("ціль поза межами");
        }
        this.target = target;
    }

    void update(int temperature) {
        if (temperature < target - GAP) heating = true;
        if (temperature >= target) heating = false;
    }

    boolean isHeating() {
        return heating;
    }
}
```
```output
18+ 19+ 20- 21- 20- 19- 18+
```

При 19 градусах термостат то гріє, то ні, залежно від того, звідки ми прийшли. Так зроблено навмисно, щоб котел не клацав щохвилини. Якби правило лишили зовнішньому коду, він майже напевно цю деталь проґавив би.

> [!TIP]
> Приватне поле не рятує, якщо метод віддає назовні сам масив або інший змінюваний об'єкт: `return scores;` вручає сторонньому ключ від ваших даних. Як із цим боротися, розповість наступний урок.

:::exercise Склад
Напишіть клас `Warehouse`, у якого кількість товару завжди лежить у межах від 0 до місткості.

- Конструктор `Warehouse(int capacity)`: склад спершу порожній.
- `int put(int amount)` кладе товар і повертає, скільки одиниць *не вмістилося*. Від'ємну кількість ігнорує, повертаючи 0.
- `boolean take(int amount)` забирає товар і повертає `true`; якщо стільки немає або число від'ємне, нічого не змінює й повертає `false`.
- `String status()` повертає рядок на зразок `80 з 100`.

Усі поля мають бути приватними.

@hint Скільки влізе: `Math.min(amount, capacity - count)`.
@hint Перевірки пишіть на початку методу, до будь-яких змін полів.

```java starter
public class Main {
    public static void main(String[] args) {
        Warehouse w = new Warehouse(100);
        System.out.println(w.put(80));
        System.out.println(w.put(50));
        System.out.println(w.status());
        System.out.println(w.take(30));
        System.out.println(w.take(500));
        System.out.println(w.take(-5));
        System.out.println(w.put(-20));
        System.out.println(w.status());
    }
}

class Warehouse {
    // TODO: поля

    Warehouse(int capacity) {
        // TODO
    }

    int put(int amount) {
        return 0; // TODO
    }

    boolean take(int amount) {
        return false; // TODO
    }

    String status() {
        return ""; // TODO
    }
}
```
```java solution
public class Main {
    public static void main(String[] args) {
        Warehouse w = new Warehouse(100);
        System.out.println(w.put(80));
        System.out.println(w.put(50));
        System.out.println(w.status());
        System.out.println(w.take(30));
        System.out.println(w.take(500));
        System.out.println(w.take(-5));
        System.out.println(w.put(-20));
        System.out.println(w.status());
    }
}

class Warehouse {
    private final int capacity;
    private int count;

    Warehouse(int capacity) {
        if (capacity < 0) {
            throw new IllegalArgumentException("від'ємна місткість");
        }
        this.capacity = capacity;
    }

    int put(int amount) {
        if (amount < 0) return 0;
        int accepted = Math.min(amount, capacity - count);
        count += accepted;
        return amount - accepted;
    }

    boolean take(int amount) {
        if (amount < 0 || amount > count) return false;
        count -= amount;
        return true;
    }

    String status() {
        return count + " з " + capacity;
    }
}
```
```output
0
30
100 з 100
true
false
false
0
70 з 100
```
:::

## Підсумок

- Приватні поля дають змогу довести інваріант: досить перевірити методи одного класу.
- `private` діє на рівні класу, тож об'єкти одного класу бачать нутрощі один одного.
- Пакет дає класові повне ім'я, а `import` — лише право писати його коротко. Підпакети незалежні.
- Рівні доступу від найвужчого: `private`, пакетний, `protected`, `public`. Починайте з найвужчого.
- `protected` відкриває доступ і всьому пакету, а нащадкам з інших пакетів — лише через посилання власного типу.
- Замість пари гетер-сетер давайте об'єктові осмислені дії.

Зачинені двері не допоможуть, якщо винести дані через вікно. Далі поговоримо про об'єкти, які не змінюються взагалі, і про те, скільки турбот це знімає.
