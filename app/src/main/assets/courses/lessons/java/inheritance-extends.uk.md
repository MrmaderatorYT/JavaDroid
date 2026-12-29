# extends і super

Бібліотека видає книжки й журнали. Класи для них майже однакові: в обох є назва, рік, метод опису. Відрізняється дрібниця: книжка має автора, журнал — номер випуску. Можна скопіювати клас і поміняти два рядки. Потім додати плату за прострочення, спершу до книжки, і забути про журнал. Далі з'являться карти, ноти, диски, і в кожному сиділа б власна копія тих самих помилок.

Спільне варто записати один раз. Для цього в Java є **успадкування** (inheritance): новий клас бере за основу наявний і додає своє.

```java run
public class Main {
    public static void main(String[] args) {
        Book book = new Book();
        book.title = "Кобзар";              // поле від Item
        book.year = 1840;                   // теж від Item
        book.author = "Тарас Шевченко";     // власне поле
        System.out.println(book.label() + ", " + book.author);
        System.out.println(book.age(2026));
    }
}

class Item {
    String title;
    int year;

    String label() {
        return title + " (" + year + ")";
    }

    int age(int currentYear) {
        return currentYear - year;
    }
}

class Book extends Item {
    String author;
}
```
```output
Кобзар (1840), Тарас Шевченко
186
```

У тілі `Book` один рядок, а об'єкт має три поля й два методи. `Item` називають **суперкласом** (superclass), або предком, `Book` — **підкласом** (subclass), або нащадком.

## Один об'єкт, а не два

Легко уявити, ніби всередині книжки лежить окремий об'єкт `Item`. Це не так. Об'єкт один, просто його поля розкладено шарами: спершу шар предка, за ним шар нащадка.

```text
      об'єкт Book у купі
 ┌─────────────────────────┐
 │ заголовок: клас Book    │
 ├─────────────────────────┤
 │ title  ●──► "Кобзар"    │  шар Item
 │ year   1840             │
 ├─────────────────────────┤
 │ author ●──► "Тарас Ш…"  │  шар Book
 └─────────────────────────┘
```

Завдяки цьому метод `label()`, скомпільований колись для `Item`, працює з книжкою без змін: шар `Item` у неї на тому самому місці, що й у звичайного `Item`.

Що саме переходить у спадок?

- **Поля** — всі. Приватні теж *присутні* в об'єкті, але звернутися до них із коду нащадка не можна.
- **Методи** — всі, крім приватних. Нащадок з іншого пакета не отримає ще й методів із пакетним доступом.
- **Конструктори** — ні. Їх кожен клас пише сам.

Успадковувати можна лише від одного класу. Так Java уникає запитання, чий метод брати, якщо два предки мають однаковий. Поділити поведінку між кількома джерелами дозволяють інтерфейси, про які буде окремий урок.

## Коли це доречно: «є різновидом»

Успадкування обіцяє більше, ніж економію рядків. Воно стверджує: **кожна книжка є предметом бібліотеки** (is-a). Скрізь, де очікують `Item`, має підійти `Book`. Перевіряйте себе вголос. «Кіт є твариною» — добре. «Автомобіль є двигуном» — нісенітниця: автомобіль *має* двигун, отже, двигун повинен бути полем. Успадкувати тільки заради зручних методів — поширена помилка, і про неї ми поговоримо в уроці про композицію.

## Конструктор предка: super(...)

Досі наші поля були відкриті та заповнювалися вручну. Відновімо порядок, конструктор з обов'язковими параметрами:

```java compile-fail
class Item {
    private final String title;

    Item(String title) {
        this.title = title;
    }
}

class Book extends Item {
    private final String author;

    Book(String title, String author) {
        this.author = author;
    }
}
```

Компілятор: `constructor Item in class Item cannot be applied to given types`. Чому, адже ми нічого не викликали? Викликали, тільки невидимо. Кожен конструктор спершу звертається до конструктора предка, і якщо не вказати до якого, підставляється `super()`. А в `Item` конструктора без параметрів немає.

Шар предка може збудувати лише сам предок: його поля приватні, його перевірки відомі тільки йому. Тож передаймо йому те, що він просить:

```java run
public class Main {
    public static void main(String[] args) {
        Book book = new Book("Кобзар", 1840, "Тарас Шевченко");
        System.out.println(book.label());
        Magazine magazine = new Magazine("Наука", 2026, 7);
        System.out.println(magazine.label());
    }
}

class Item {
    private final String title;
    private final int year;

    Item(String title, int year) {
        if (title.isBlank()) throw new IllegalArgumentException("назва?");
        this.title = title;
        this.year = year;
    }

    String label() {
        return title + " (" + year + ")";
    }
}

class Book extends Item {
    private final String author;

    Book(String title, int year, String author) {
        super(title, year);             // спершу шар Item
        this.author = author;           // потім власний
    }

    @Override
    String label() {
        return author + ", " + super.label();
    }
}

class Magazine extends Item {
    private final int issue;

    Magazine(String title, int year, int issue) {
        super(title, year);
        this.issue = issue;
    }

    @Override
    String label() {
        return super.label() + ", №" + issue;
    }
}
```
```output
Тарас Шевченко, Кобзар (1840)
Наука (2026), №7
```

`super(title, year)` має стояти першим (у Java 25 це послабили, як ми згадували в уроці про конструктори). Далі ланцюжок іде вгору: конструктор `Book` викликає `Item`, той — свій невидимий `super()`, тобто `Object`. Тіла виконуються у зворотному порядку, від кореня до листя.

## super.method(): доповнити, а не переписати

У тому ж прикладі нащадки **перевизначили** (override) метод `label()`, тобто дали власну версію з такою самою сигнатурою. Позначка `@Override` просить компілятор перевірити, що такий метод у предка справді є.

Якщо стара версія ще потрібна, її викликають через `super.label()`. Зверніть увагу: `Book` не бачить приватних полів `title` та `year`, та вони йому й не потрібні. Він просить готовий опис і додає своє. Якщо завтра `Item` почне друкувати рік інакше, обидва нащадки підхоплять це самі.

Чому не можна просто написати `label()`? Бо це виклик власного методу, який знову викличе себе, і так без кінця, аж до `StackOverflowError`. А `super.super.label()` у мові не існує взагалі: перестрибнути через предка означало б обійти його правила.

:::quiz
Клас `A` має єдиний конструктор `A(int x)`. Клас `B extends A` не оголошує жодного конструктора. Що буде?
- [x] Клас `B` не скомпілюється
- [ ] `B` успадкує конструктор, і запрацює `new B(5)`
- [ ] Запрацює `new B()`, а поле в `A` дорівнюватиме нулю
- [ ] Помилка виникне під час виконання, при першому `new B()`
! Конструктори не успадковуються. Компілятор додасть до `B` конструктор за замовчуванням, у якому стоїть `super()`, а конструктора `A()` немає. Доведеться написати власний і викликати `super(...)` з аргументом.
:::

## Object: спільний корінь

Якщо в класу немає `extends`, його предком стає `java.lang.Object`. Тому будь-який клас, прямо чи через предків, є нащадком `Object`, і в кожного об'єкта вже є кілька методів:

| Метод | Що робить типово |
|---|---|
| `toString()` | текст на зразок `Book@1b6d3586` |
| `equals(other)` | порівнює посилання, як `==` |
| `hashCode()` | число, узгоджене з `equals` |
| `getClass()` | справжній клас об'єкта |

Саме тому `println` уміє друкувати що завгодно: він викликає `toString()`, а той є в усіх. Як перевизначити ці методи правильно, розповість наступний розділ курсу.

## Угору й униз по ієрархії

Книжка є предметом, тому посилання на неї можна покласти у змінну типу `Item`. Це **висхідне приведення** (upcast). Воно відбувається саме й завжди безпечне:

```java run
public class Main {
    public static void main(String[] args) {
        Item[] shelf = {
            new Book("Лісова пісня", "Леся Українка"),
            new Item("Карта Карпат"),
            new Book("Камінний хрест", "Стефаник")
        };
        for (Item item : shelf) {
            System.out.print(item.title);
            if (item instanceof Book) {
                Book book = (Book) item;        // тепер безпечно
                System.out.print(" / " + book.author);
            }
            System.out.println();
        }
        System.out.println(null instanceof Item);
    }
}

class Item {
    final String title;
    Item(String title) { this.title = title; }
}

class Book extends Item {
    final String author;
    Book(String title, String author) {
        super(title);
        this.author = author;
    }
}
```
```output
Лісова пісня / Леся Українка
Карта Карпат
Камінний хрест / Стефаник
false
```

Масив предметів приймає і книжки, і все інше. Але через змінну типу `Item` видно тільки те, що є в `Item`: написати `item.author` компілятор не дасть. Сам об'єкт від цього не змінився, автор у ньому лишається. Змінився лише «отвір», крізь який ми дивимося.

Щоб дістатися до автора, потрібне **низхідне приведення** (downcast), `(Book) item`. Тут компілятор вірить вам на слово, а JVM перевіряє під час виконання. Не кожен предмет є книжкою, тому спершу запитуємо оператором `instanceof`. Він повертає `true`, якщо об'єкт належить цьому класу або його нащадкові, а для `null` завжди `false`.

А якщо не спитати?

```java run jvm throws
public class Main {
    public static void main(String[] args) {
        Item item = new Magazine();
        Book book = (Book) item;
        System.out.println(book);
    }
}

class Item {}
class Book extends Item {}
class Magazine extends Item {}
```
```output
Exception in thread "main" java.lang.ClassCastException: class Magazine cannot be cast to class Book (Magazine and Book are in unnamed module of loader 'app')
	at Main.main(Main.java:4)
```

`ClassCastException` означає: «ви обіцяли книжку, а тут журнал». Приведення посилань ніколи не *перетворює* об'єкт. Це не `(int) 3.7`, де народжується нове число. Воно лише змінює погляд на той самий об'єкт, а якщо погляд неможливий, програма зупиняється.

> [!TIP]
> З Java 16 перевірку і приведення пишуть одним рухом: `if (item instanceof Book book) { ... book.author ... }`. Це початок великої теми зіставлення зі зразком, їй присвячено окремий розділ. А часте `instanceof` узагалі натякає, що поведінку краще перенести в самі класи, і про це буде вже наступний урок.

:::quiz
`Item x = new Book("Лісова пісня", "Леся Українка");` Чому `x.author` не компілюється?
- [ ] Поле `author` зникло під час присвоювання змінній типу `Item`
- [x] Компілятор зважає на тип змінної, а в `Item` немає поля `author`
- [ ] Поля нащадків завжди приватні
- [ ] Спершу треба викликати `super.author`
! Об'єкт цілий, у ньому є й автор. Але компілятор перевіряє код за оголошеним типом змінної, бо в загальному випадку не знає, що в ній лежить. Доступ повертає приведення `((Book) x).author`.
:::

## Поля не перевизначаються

Методи нащадок може замінити. А що буде, коли оголосити поле з таким самим ім'ям? Нічого доброго:

```java run
public class Main {
    public static void main(String[] args) {
        Book book = new Book();
        Item sameBook = book;
        System.out.println(book.type);
        System.out.println(sameBook.type);
        System.out.println(book.describe());
    }
}

class Item {
    String type = "предмет";

    String describe() {
        return "Це " + type;
    }
}

class Book extends Item {
    String type = "книжка";
}
```
```output
книжка
предмет
Це предмет
```

В одному об'єкті тепер *два* поля `type`, по одному в кожному шарі. Нижнє **приховує** (hides) верхнє, а не замінює його. Яке саме ви прочитаєте, вирішує тип змінної ще під час компіляції. Метод `describe()` написано в `Item`, тож він бачить поле `Item`. Користі з цього немає, лише плутанина, тому не повторюйте імен полів предка. Приватні поля роблять цю проблему майже невидимою, і це ще один аргумент за них.

## final: крапка в ієрархії

Іноді продовження не потрібне. `final class` не може мати нащадків, а `final` метод не можна перевизначити:

```java compile-fail
class Fake extends String {
}
```

`cannot inherit from final String`. Уявіть, що було б інакше. Хтось створює рядок, який на першу перевірку відповідає «шлях безпечний», а на другу віддає інший текст. Увесь захист, що покладається на незмінність рядків, розсипався б. Тому `String`, `Integer`, `LocalDate` фінальні.

Успадкування робить нащадка залежним від нутрощів предка, і писати клас, придатний для цього, складно. Розумна звичка така: якщо клас не задумано як основу для інших, зробіть його `final`. Зняти це обмеження колись потім можна, нікому не зашкодивши, а от додати вже ні.

:::exercise Тварини в притулку
Є клас `Animal` з ім'ям та віком. Напишіть двох нащадків.

- `Dog` має додаткове поле `int walks` (прогулянок на день). Його `card()` повертає картку предка й додає `, прогулянок: 2`.
- `Parrot` має поле `String phrase`. Його `card()` додає `, каже: "Агов"`.
- Метод `talkative(Animal[] all)` у `Main` рахує, скільки в масиві папуг.

Обидва конструктори приймають ім'я, вік і додаткове значення, саме в такому порядку.

@hint Перший рядок конструктора — `super(name, age);`.
@hint Не повторюйте формат картки, а викличте `super.card()`.
@hint Лапки всередині рядка записують як `\"`.

```java starter
public class Main {
    public static void main(String[] args) {
        Animal[] all = {
            new Dog("Рекс", 4, 2),
            new Parrot("Жако", 11, "Агов"),
            new Animal("Мурчик", 3),
            new Parrot("Кеша", 2, "Привіт")
        };
        for (Animal a : all) {
            System.out.println(a.card());
        }
        System.out.println("папуг: " + talkative(all));
    }

    static int talkative(Animal[] all) {
        return 0; // TODO
    }
}

class Animal {
    private final String name;
    private final int age;

    Animal(String name, int age) {
        this.name = name;
        this.age = age;
    }

    String card() {
        return name + ", років: " + age;
    }
}

class Dog extends Animal {
    Dog(String name, int age, int walks) {
        super(name, age);
        // TODO
    }
}

class Parrot extends Animal {
    Parrot(String name, int age, String phrase) {
        super(name, age);
        // TODO
    }
}
```
```java solution
public class Main {
    public static void main(String[] args) {
        Animal[] all = {
            new Dog("Рекс", 4, 2),
            new Parrot("Жако", 11, "Агов"),
            new Animal("Мурчик", 3),
            new Parrot("Кеша", 2, "Привіт")
        };
        for (Animal a : all) {
            System.out.println(a.card());
        }
        System.out.println("папуг: " + talkative(all));
    }

    static int talkative(Animal[] all) {
        int count = 0;
        for (Animal a : all) {
            if (a instanceof Parrot) count++;
        }
        return count;
    }
}

class Animal {
    private final String name;
    private final int age;

    Animal(String name, int age) {
        this.name = name;
        this.age = age;
    }

    String card() {
        return name + ", років: " + age;
    }
}

class Dog extends Animal {
    private final int walks;

    Dog(String name, int age, int walks) {
        super(name, age);
        this.walks = walks;
    }

    @Override
    String card() {
        return super.card() + ", прогулянок: " + walks;
    }
}

class Parrot extends Animal {
    private final String phrase;

    Parrot(String name, int age, String phrase) {
        super(name, age);
        this.phrase = phrase;
    }

    @Override
    String card() {
        return super.card() + ", каже: \"" + phrase + "\"";
    }
}
```
```output
Рекс, років: 4, прогулянок: 2
Жако, років: 11, каже: "Агов"
Мурчик, років: 3
Кеша, років: 2, каже: "Привіт"
папуг: 2
```
:::

## Підсумок

- `extends` додає до шару предка власний шар полів і методів. Об'єкт при цьому один.
- Успадковуйте, лише коли справджується «є різновидом», а не заради економії рядків.
- Конструктори не успадковуються: нащадок викликає `super(...)`, щоб предок сам збудував свою частину.
- `super.method()` дає змогу доповнити поведінку предка, а не копіювати її.
- Угору приводити безпечно, униз — після перевірки `instanceof`, інакше чекайте на `ClassCastException`.
- Поля не перевизначаються, а приховуються. Уникайте однакових імен.

У вправі рядок `a.card()` щоразу викликав іншу версію методу, хоча змінна мала тип `Animal`. Як JVM обирає потрібну, з'ясуємо в уроці про поліморфізм.
