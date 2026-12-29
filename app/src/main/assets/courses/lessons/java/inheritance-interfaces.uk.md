# Інтерфейси: контракти, default, static, private

Програма має вміти повідомляти: про нове замовлення, про помилку, про день народження. Сьогодні вона пише в консоль, завтра надсилатиме листи, а під час тестів має просто запам'ятовувати, що хотіла сказати. Електронна пошта, консоль і тестова заглушка не мають нічого спільного: ні полів, ні предка, ні алгоритму. Спільне лише одне: кожному можна дати текст, і він його комусь донесе.

Абстрактний клас тут зайвий, адже й писати в нього нічого. Потрібна чиста домовленість:

```java run
public class Main {
    public static void main(String[] args) {
        Shop real = new Shop(new ConsoleNotifier());
        real.order("чайник");

        MemoryNotifier memory = new MemoryNotifier();
        Shop tested = new Shop(memory);
        tested.order("ліхтар");
        tested.order("намет");
        System.out.println("запам'ятали: " + memory.log);
    }
}

interface Notifier {
    void send(String text);
}

class ConsoleNotifier implements Notifier {
    @Override
    public void send(String text) {
        System.out.println(">> " + text);
    }
}

class MemoryNotifier implements Notifier {
    String log = "";

    @Override
    public void send(String text) {
        log += "[" + text + "]";
    }
}

class Shop {
    private final Notifier notifier;

    Shop(Notifier notifier) {
        this.notifier = notifier;
    }

    void order(String item) {
        notifier.send("замовлено " + item);
    }
}
```
```output
>> замовлено чайник
запам'ятали: [замовлено ліхтар][замовлено намет]
```

**Інтерфейс** (interface) — це контракт: перелік того, що об'єкт уміє, без жодного слова про те, як. Клас, який підписує контракт словом `implements`, зобов'язується реалізувати всі методи. Компілятор стежить за цим так само, як з абстрактними класами.

Погляньте на `Shop`. Він не знає ні про консоль, ні про пошту, ні про тести. Він знає лише `Notifier`, і саме тому ми змогли підмінити справжній канал заглушкою, не змінивши в магазині жодного рядка. Принцип звучить так: **залежте від абстракцій, а не від конкретних класів**. Об'єкт, від якого залежить магазин, передали ззовні через конструктор; це називають *впровадженням залежностей* (dependency injection), і заради нього не обов'язково мати великий фреймворк.

## Дрібний шрифт контракту

Кілька правил, які діють мовчки:

- Методи інтерфейсу без тіла неявно `public abstract`. Писати ці слова не треба.
- Тому реалізація мусить бути `public`. Забудете слово, і компілятор поскаржиться на `weaker access privileges`, як у випадку з `toString`.
- Поля інтерфейсу неявно `public static final`, тобто константи. Власного стану в інтерфейсу немає.
- Конструктора немає, `new Notifier()` не компілюється.
- Інтерфейс теж є типом: змінні, параметри, масиви, `instanceof` працюють звично.

> [!NOTE]
> Колись було модно складати константи в інтерфейс і «реалізовувати» його, щоб писати їх коротко. Не робіть так: константи стають частиною публічного контракту класу назавжди. Для цього є утилітний клас і `import static`.

## Кілька контрактів одночасно

Предок у класу один, а от інтерфейсів може бути скільки завгодно. Качка плаває й літає, пінгвін лише плаває, літак лише літає. Дерево успадкування для такого не побудуєш, а контрактами це записати просто:

```java run
public class Main {
    public static void main(String[] args) {
        Object[] all = {new Duck(), new Penguin(), new Plane()};
        for (Object o : all) {
            String line = o.getClass().getSimpleName() + ":";
            if (o instanceof Swimmer) line += " " + ((Swimmer) o).swim();
            if (o instanceof Flyer) line += " " + ((Flyer) o).fly();
            System.out.println(line);
        }
    }
}

interface Swimmer { String swim(); }
interface Flyer { String fly(); }

class Bird { }

class Duck extends Bird implements Swimmer, Flyer {
    @Override
    public String swim() { return "пливе"; }

    @Override
    public String fly() { return "летить"; }
}

class Penguin extends Bird implements Swimmer {
    @Override
    public String swim() { return "пірнає"; }
}

class Plane implements Flyer {
    @Override
    public String fly() { return "гуде"; }
}
```
```output
Duck: пливе летить
Penguin: пірнає
Plane: гуде
```

Чому тоді не дозволити й кілька класів-предків? Уся складність множинного успадкування — у *стані*. Якщо два предки мають поле `name`, скільки їх у нащадка, і чий конструктор його заповнює? В інтерфейсів полів екземпляра немає, тож запитання відпадає.

Інтерфейс може розширювати інші інтерфейси, причому одразу кілька: `interface Amphibian extends Swimmer, Walker { }`.

:::quiz
Клас `Report` має метод `String print()`, але не пише `implements Printable`, де оголошено рівно такий метод. Чи можна передати `Report` туди, де чекають `Printable`?
- [ ] Так, бо метод збігається за ім'ям і типом
- [ ] Так, але спершу треба зробити приведення `(Printable) report`
- [ ] Ні, бо `Printable` — абстрактний, а `Report` — звичайний клас
- [x] Ні: у Java контракт треба підписати явно
! Збіг методів сам по собі нічого не означає, важить лише `implements` (так зване номінальне типізування). Приведення не допоможе, воно закінчиться `ClassCastException`. У мовах на зразок Go правила інші, там досить збігу.
:::

## default: як змінити контракт, що вже підписали мільйони

Наближається Java 8. Автори бібліотеки хочуть, щоб кожна колекція вміла `forEach` та `stream`. Методи треба додати в інтерфейси `Iterable` і `Collection`. Але щойно там з'явиться новий абстрактний метод, перестануть компілюватися всі класи світу, які реалізували `Collection` самостійно. Контракт, підписаний мільйонами людей, змінити не можна.

Вихід — додати метод разом із реалізацією за замовчуванням. Хто нічого не знає про новинку, просто отримає типову версію:

```java run
public class Main {
    public static void main(String[] args) {
        Notifier plain = new PlainNotifier();
        plain.send("просте");
        plain.urgent("пожежа");

        Notifier loud = new LoudNotifier();
        loud.urgent("пожежа");
    }
}

interface Notifier {
    void send(String text);

    default void urgent(String text) {      // додали через рік
        send("УВАГА! " + text);
    }
}

class PlainNotifier implements Notifier {   // старий клас, не чіпали
    @Override
    public void send(String text) {
        System.out.println(text);
    }
}

class LoudNotifier implements Notifier {
    @Override
    public void send(String text) {
        System.out.println(text);
    }

    @Override
    public void urgent(String text) {
        send("!!! " + text + " !!!");
    }
}
```
```output
просте
УВАГА! пожежа
!!! пожежа !!!
```

**Default-метод** має тіло, але не має доступу до полів об'єкта, бо інтерфейс їх не оголошує і про поля реалізації не знає. Він може спиратися тільки на інші методи контракту. Саме так у Java 8 з'явилися `Iterable.forEach`, `Collection.stream`, `Map.getOrDefault`, `Comparator.reversed`.

Реалізатор може перевизначити такий метод, якщо вміє краще. Наприклад, `ArrayList` має власний, швидший `forEach`.

## Ромб: хто кого переважить

Реалізація в інтерфейсі повертає стару проблему в новому одязі: що робити, коли два контракти пропонують однаковий метод із різними тілами? Ієрархію такої форми називають ромбом (diamond). Java розв'язує її трьома правилами:

1. **Клас перемагає.** Метод, успадкований від класу-предка, важливіший за будь-який `default`.
2. **Конкретніший інтерфейс перемагає.** Якщо `B extends A` і обидва мають `m()`, діє версія `B`.
3. **Інакше вирішуйте самі.** Компілятор не вгадує, а вимагає перевизначити метод.

Перші два правила в дії:

```java run
public class Main {
    public static void main(String[] args) {
        System.out.println(new Robot().hello());
        System.out.println(new Parrot().hello());
    }
}

interface Polite {
    default String hello() { return "Добрий день"; }
}

interface VeryPolite extends Polite {
    @Override
    default String hello() { return "Моє шанування"; }
}

class Machine {
    public String hello() { return "БІП"; }
}

class Robot extends Machine implements Polite { }

class Parrot implements Polite, VeryPolite { }
```
```output
БІП
Моє шанування
```

Навіщо «клас перемагає»? Щоб новий `default` у бібліотеці не міг тихо змінити поведінку вашого класу, у якому такий метод уже був.

А тепер справжній конфлікт:

```java compile-fail
interface Camera {
    default String status() { return "камера готова"; }
}

interface Phone {
    default String status() { return "мережа є"; }
}

class Smartphone implements Camera, Phone {
}
```

`types Camera and Phone are incompatible`, пояснює компілятор: клас успадковує непов'язані типові реалізації `status()`. Щоб помирити їх, напишіть власну версію. У ній можна послатися на будь-яку з батьківських за допомогою особливого запису `Інтерфейс.super.метод()`:

```java run
public class Main {
    public static void main(String[] args) {
        System.out.println(new Smartphone().status());
    }
}

interface Camera {
    default String status() { return "камера готова"; }
}

interface Phone {
    default String status() { return "мережа є"; }
}

class Smartphone implements Camera, Phone {
    @Override
    public String status() {
        return Camera.super.status() + ", " + Phone.super.status();
    }
}
```
```output
камера готова, мережа є
```

:::quiz
Клас `C extends Base implements I`. І `Base`, і `I` мають метод `void log()`: у `Base` він звичайний публічний, а в `I` — `default`. Сам `C` метод `log` не оголошує. Що виконає `new C().log()`?
- [x] Версію з `Base`
- [ ] Версію з `I`, бо інтерфейс записано останнім
- [ ] Нічого: клас `C` не скомпілюється через конфлікт
- [ ] Обидві, спершу `Base`, потім `I`
! Метод класу завжди сильніший за `default`, і порядок запису ні на що не впливає. Конфлікт, який треба розв'язувати вручну, виникає лише між двома інтерфейсами, жоден з яких не розширює інший.
:::

## static і private в інтерфейсі

Інтерфейс може мати й **статичні** методи. Зазвичай це фабрики або допоміжні функції, яким природно жити поруч із контрактом: `List.of(...)`, `Comparator.naturalOrder()`, `Path.of(...)`. Викликають їх лише через ім'я інтерфейсу, класи-реалізатори їх не успадковують.

А якщо два `default`-методи мають спільний шматок коду, його виносять у **приватний** метод (з Java 9), і він не стає частиною контракту:

```java run
public class Main {
    public static void main(String[] args) {
        Discount sale = Discount.percent(20);
        System.out.println(sale.apply(500));
        System.out.println(sale.receipt(500));
        System.out.println(sale.receipt(499));
    }
}

interface Discount {
    int apply(int price);

    static Discount percent(int percent) {      // фабрика
        return price -> price - price * percent / 100;
    }

    default String receipt(int price) {
        return line("ціна", price) + line("зі знижкою", apply(price));
    }

    private String line(String label, int value) {
        return "[" + label + ": " + value + "]";
    }
}
```
```output
400
[ціна: 500][зі знижкою: 400]
[ціна: 499][зі знижкою: 400]
```

(499 · 20 / 100 дає 99 у цілих числах, тому 499 − 99 = 400.)

Метод `percent` повертає лямбду: `price` ліворуч від стрілки — параметр методу `apply`, вираз праворуч — його результат. Це можливо, бо `Discount` має рівно **один абстрактний метод**. Такі інтерфейси називають **функціональними**: лямбда стає реалізацією цього єдиного методу, а `default`, `static` і `private` методи не рахуються. З функціональних інтерфейсів виростає цілий стиль програмування, до якого ми дійдемо в розділі про лямбди.

> [!DEEP]
> Виклик через інтерфейс — окрема інструкція байткоду, `invokeinterface`. У таблиці віртуальних методів кожен метод родини має сталий номер, але з інтерфейсами так не вийде: `Duck` і `Plane` реалізують `Flyer` незалежно, і `fly` у них опиниться на різних місцях. Тому клас тримає для кожного інтерфейсу окрему табличку (itable), і JVM спершу шукає потрібну. На практиці різниці майже ніколи не видно, бо JIT запам'ятовує клас, який трапився на цьому місці минулого разу.

## Як спроєктувати добрий інтерфейс

- **Маленький.** Краще три інтерфейси по два методи, ніж один на дванадцять. Кому потрібне лише читання, того не змушуйте реалізовувати запис.
- **Названий за роллю.** `Comparable`, `Runnable`, `Notifier` кажуть, що об'єкт уміє. Префікс `I` чи суфікс `Impl` не кажуть нічого.
- **З описаними обіцянками.** Компілятор перевіряє сигнатури, а зміст — ні. Чи може `find` повернути `null`? Чи можна кликати `send` з кількох потоків? Напишіть у коментарі.
- **Коли він потрібен.** Інтерфейс з однією реалізацією «про всяк випадок» лише додає файл. Він доречний, коли реалізацій справді кілька, хоча б одна з них у тестах.

І звичка для щоденного коду: змінні та параметри оголошуйте типом інтерфейсу, `List<String> names = new ArrayList<>();`. Конкретний клас згадано один раз, і замінити його легко.

:::exercise Фільтри повідомлень
Чат перевіряє повідомлення фільтрами. Кожен фільтр реалізує інтерфейс `Filter`.

- Абстрактний метод `boolean allows(String text)`.
- `default Filter and(Filter other)` повертає новий фільтр, який дозволяє текст, лише якщо згодні обидва.
- `default Filter not()` повертає протилежний фільтр.
- `static Filter maxLength(int n)` — фабрика: дозволяє тексти не довші за `n` символів.
- Клас `NoWord` реалізує `Filter` і забороняє тексти, що містять задане слово.

@hint У `default`-методі `this` — це поточний фільтр. У лямбді `text -> allows(text) && other.allows(text)` викликається саме його `allows`.
@hint Фабрика може повернути лямбду: `return text -> text.length() <= n;`.

```java starter
public class Main {
    public static void main(String[] args) {
        Filter clean = new NoWord("спам");
        Filter shortText = Filter.maxLength(12);
        Filter both = clean.and(shortText);

        String[] texts = {"привіт", "це спам", "дуже довге повідомлення"};
        for (String t : texts) {
            System.out.println(t + ": " + clean.allows(t) + " "
                    + shortText.allows(t) + " " + both.allows(t)
                    + " " + both.not().allows(t));
        }
    }
}

interface Filter {
    boolean allows(String text);

    default Filter and(Filter other) {
        return this; // TODO
    }

    default Filter not() {
        return this; // TODO
    }

    static Filter maxLength(int n) {
        return text -> true; // TODO
    }
}

class NoWord implements Filter {
    private final String word;

    NoWord(String word) {
        this.word = word;
    }

    @Override
    public boolean allows(String text) {
        return true; // TODO
    }
}
```
```java solution
public class Main {
    public static void main(String[] args) {
        Filter clean = new NoWord("спам");
        Filter shortText = Filter.maxLength(12);
        Filter both = clean.and(shortText);

        String[] texts = {"привіт", "це спам", "дуже довге повідомлення"};
        for (String t : texts) {
            System.out.println(t + ": " + clean.allows(t) + " "
                    + shortText.allows(t) + " " + both.allows(t)
                    + " " + both.not().allows(t));
        }
    }
}

interface Filter {
    boolean allows(String text);

    default Filter and(Filter other) {
        return text -> allows(text) && other.allows(text);
    }

    default Filter not() {
        return text -> !allows(text);
    }

    static Filter maxLength(int n) {
        return text -> text.length() <= n;
    }
}

class NoWord implements Filter {
    private final String word;

    NoWord(String word) {
        this.word = word;
    }

    @Override
    public boolean allows(String text) {
        return !text.contains(word);
    }
}
```
```output
привіт: true true true false
це спам: false true false true
дуже довге повідомлення: true false false true
```
:::

## Підсумок

- Інтерфейс описує, що об'єкт уміє. Клас підписує контракт явно, через `implements`, і контрактів може бути кілька.
- Код, що залежить від інтерфейсу, легко перемкнути на іншу реалізацію, зокрема тестову.
- `default`-методи з'явилися в Java 8, щоб розширювати контракти, не ламаючи старих реалізацій.
- При збігу перемагає клас, потім конкретніший інтерфейс, а нерозв'язний конфлікт усуває програміст через `A.super.m()`.
- Статичні методи інтерфейсу — зручне місце для фабрик, приватні — для спільного коду `default`-методів.
- Інтерфейс з одним абстрактним методом можна реалізувати лямбдою.

Тепер у нас є два способи будувати нове на основі наявного: успадкувати клас або тримати його всередині за інтерфейсом. Котрий кращий, з'ясуємо на прикладі, де успадкування підводить.
