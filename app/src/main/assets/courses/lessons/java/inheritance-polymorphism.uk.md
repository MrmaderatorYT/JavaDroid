# Поліморфізм і динамічний виклик

Служба доставки рахує вартість. Є кур'єр, пошта й самовивіз. Без успадкування код виглядав би так:

```java
static int price(String kind, int km) {
    if (kind.equals("кур'єр")) return 60 + km * 12;
    if (kind.equals("пошта")) return 85;
    if (kind.equals("самовивіз")) return 0;
    throw new IllegalArgumentException(kind);
}
```

Поруч живуть такі самі ланцюжки для терміну доставки, для опису, для максимальної ваги. Щоб додати дрон, треба знайти їх усі. Пропустите один — дізнаєтеся від клієнта.

Хотілося б, щоб кожен спосіб доставки сам знав свою ціну, а код, який рахує суму, не цікавився, хто саме перед ним. У минулому уроці ми вже бачили деталі цього механізму. Складімо їх докупи:

```java run
public class Main {
    public static void main(String[] args) {
        Delivery[] options = {new Courier(), new Post(), new Pickup()};
        for (Delivery d : options) {
            System.out.println(d.name() + ": " + d.price(10) + " грн");
        }
    }
}

class Delivery {
    String name() { return "невідомо"; }
    int price(int km) { return 0; }
}

class Courier extends Delivery {
    @Override
    String name() { return "кур'єр"; }

    @Override
    int price(int km) { return 60 + km * 12; }
}

class Post extends Delivery {
    @Override
    String name() { return "пошта"; }

    @Override
    int price(int km) { return 85; }
}

class Pickup extends Delivery {
    @Override
    String name() { return "самовивіз"; }
}
```
```output
кур'єр: 180 грн
пошта: 85 грн
самовивіз: 0 грн
```

У циклі один і той самий рядок `d.price(10)`, а виконується щоразу інший код. Щоб додати дрон, досить написати клас `Drone`; цикл чіпати не доведеться. Це і є **поліморфізм** (polymorphism, «багато форм»): одне звертання, різна поведінка залежно від того, хто відповідає.

## Два типи однієї змінної

У рядку `Delivery d = new Courier();` беруть участь два типи, і плутанина між ними породжує більшість непорозумінь:

- **статичний тип** — той, що оголошений: `Delivery`. Його знає компілятор, і він не змінюється.
- **динамічний тип** — клас справжнього об'єкта: `Courier`. Він відомий лише під час виконання і може змінитися після наступного присвоювання.

Вони ділять роботу. За статичним типом компілятор вирішує, *чи можна* викликати метод і *яка його сигнатура*. За динамічним JVM обирає, *чия версія* виконається. Це називають **динамічним викликом** (dynamic dispatch) або пізнім зв'язуванням.

## Як JVM знаходить потрібний метод

Чи шукає машина метод щоразу за назвою, від нащадка вгору до предка? Це було б правильно, але повільно. Насправді HotSpot, як і більшість віртуальних машин, готує таблицю наперед. Коли клас завантажено, для нього будують **таблицю віртуальних методів** (vtable): список адрес коду. Спершу копіюють таблицю предка, потім замінюють рядки перевизначених методів, а нові дописують у кінець.

```text
 Delivery vtable      Courier vtable       Pickup vtable
┌─────────────────┐ ┌─────────────────┐ ┌──────────────────┐
│ ... від Object  │ │ ... від Object  │ │ ... від Object   │
│ 5 Delivery.name │ │ 5 Courier.name  │ │ 5 Pickup.name    │
│ 6 Delivery.price│ │ 6 Courier.price │ │ 6 Delivery.price │
└─────────────────┘ └─────────────────┘ └──────────────────┘
         номер методу price в усіх однаковий: 6
```

(Номери тут умовні.) Головне те, що `price` має однаковий номер у всій родині. Тому інструкція байткоду `invokevirtual`, яка стоїть за викликом `d.price(10)`, зводиться до трьох кроків:

1. узяти з заголовка об'єкта посилання на його клас;
2. прочитати в таблиці класу рядок номер 6;
3. перейти за адресою.

Жодного пошуку, скільки б поверхів не мала ієрархія. `Pickup` ціну не перевизначив, тож у його таблиці просто лежить адреса версії предка.

> [!DEEP]
> У гарячому коді навіть цих кроків часто немає. JIT-компілятор стежить, які класи справді трапляються в певному місці. Якщо весь час один, він вбудовує (inline) тіло методу прямо в цикл, лишивши дешеву перевірку «це досі `Courier`?». Тож дрібні методи й перевизначення зазвичай нічого не коштують, і відмовлятися від них заради швидкості не треба. Про JIT є окремий урок.

:::quiz
`Delivery d = new Pickup(); d.price(10);` Хто на якому етапі вирішує, що виконати?
- [ ] Компілятор одразу підставляє адресу `Pickup.price`
- [ ] Компілятор підставляє `Delivery.price`, бо такий тип змінної
- [x] Компілятор перевіряє, що в `Delivery` є `price(int)`, а версію обирає JVM за справжнім класом
- [ ] JVM щоразу шукає метод за іменем серед усіх завантажених класів
! Обов'язки поділено: дозвіл і сигнатура — за статичним типом, вибір версії — за динамічним. `Pickup` ціну не перевизначав, тож у його таблиці стоїть версія предка, і результат 0, але дізнаємося ми про це лише під час виконання.
:::

## @Override: страховка від описки

Анотація `@Override` на роботу програми не впливає. Вона просить компілятор: «перевір, що я справді щось перевизначаю». Ось навіщо:

```java compile-fail
public class Main {
    public static void main(String[] args) {
        System.out.println(new Ticket());
    }
}

class Ticket {
    @Override
    public String tostring() {
        return "квиток";
    }
}
```

`method does not override or implement a method from a supertype`. Літера `s` мала бути великою. Без анотації код спокійно скомпілювався б, `println` викликав би справжній `toString()` з `Object`, і ви довго дивилися б на `Ticket@5ca881b5`. Пишіть `@Override` завжди.

Друга типова описка підступніша. Тут ім'я правильне, але інші параметри:

```java run
public class Main {
    public static void main(String[] args) {
        Point a = new Point(1, 2);
        Point b = new Point(1, 2);
        Object c = b;
        System.out.println(a.equals(b));
        System.out.println(a.equals(c));
    }
}

class Point {
    final int x;
    final int y;

    Point(int x, int y) {
        this.x = x;
        this.y = y;
    }

    // Схоже на перевизначення, але це перевантаження!
    boolean equals(Point other) {
        return x == other.x && y == other.y;
    }
}
```
```output
true
false
```

Об'єкт той самий, відповіді різні. У `Object` метод має сигнатуру `equals(Object)`, а ми додали *поруч* ще один, `equals(Point)`. Тепер у класі їх два, і вибір між ними робить компілятор за статичним типом аргументу. Колекції, до речі, викликають саме `equals(Object)`, тож нашу версію вони проігнорують.

## Перевантаження і перевизначення

Слова схожі, механізми протилежні:

| | Перевантаження (overload) | Перевизначення (override) |
|---|---|---|
| Що це | кілька методів з одним ім'ям і різними параметрами | нова версія методу предка з тими самими параметрами |
| Хто обирає | компілятор | JVM |
| За чим | за статичними типами аргументів | за динамічним типом об'єкта перед крапкою |

Обидва можуть зустрітися в одному виклику, і тоді важливо не загубитися:

```java run
public class Main {
    public static void main(String[] args) {
        Animal animal = new Cat();
        Vet vet = new Vet();
        vet.treat(animal);
        vet.treat(new Cat());
        animal.speak();
    }
}

class Vet {
    void treat(Animal a) { System.out.println("огляд тварини"); }
    void treat(Cat c) { System.out.println("огляд кота"); }
}

class Animal {
    void speak() { System.out.println("..."); }
}

class Cat extends Animal {
    @Override
    void speak() { System.out.println("няв"); }
}
```
```output
огляд тварини
огляд кота
няв
```

У першому виклику аргумент — кіт, але компілятор бачить змінну типу `Animal` і назавжди записує в байткод `treat(Animal)`. Аргументи в динамічному виборі участі не беруть, лише об'єкт перед крапкою. Тому поведінку, яка залежить від виду тварини, кладуть у саму тварину.

:::quiz
`Object[] items = {"текст", 42};` і методи `show(Object o)`, `show(String s)`, `show(Integer i)` в одному класі. Що викличе `for (Object o : items) show(o);`?
- [x] Двічі `show(Object)`
- [ ] `show(String)`, потім `show(Integer)`
- [ ] Нічого: виклик неоднозначний і не скомпілюється
- [ ] `show(String)`, потім `show(Object)`
! Змінна циклу має статичний тип `Object`, тож компілятор один раз і для всіх ітерацій обирає `show(Object)`. Перевантаження під час виконання вже не переглядають.
:::

## Що не поліморфне

Динамічний вибір діє тільки для звичайних методів екземпляра. Решта прив'язана до статичного типу:

```java run
public class Main {
    public static void main(String[] args) {
        Parent p = new Child();
        System.out.println(p.field);
        p.run();
        Parent.hello();
        Child.hello();
    }
}

class Parent {
    String field = "поле Parent";

    static void hello() { System.out.println("hello з Parent"); }

    private void step() { System.out.println("крок Parent"); }

    void run() { step(); }
}

class Child extends Parent {
    String field = "поле Child";

    static void hello() { System.out.println("hello з Child"); }

    void step() { System.out.println("крок Child"); }
}
```
```output
поле Parent
крок Parent
hello з Parent
hello з Child
```

- **Поля** приховуються. Адресу поля компілятор обчислює за типом змінної.
- **Приватні методи** нащадок не бачить, а отже, не може перевизначити. `Child.step()` — новий, незалежний метод з таким самим ім'ям. І це добре: внутрішня кухня предка захищена від випадкових збігів.
- **Статичні методи** належать класу, об'єкта перед ними немає, тож і обирати нема за чим. Однакові статичні методи теж *приховують* один одного.
- **Конструктори** викликаються за точним ім'ям класу.

## Правила перевизначення

Нащадка можуть використати всюди, де чекають предка. Тож його версія методу мусить виконувати обіцянки, які дав предок. Саме з цього принципу, а не з примхи, випливають усі правила:

- **Параметри** ті самі. Інакше це вже перевантаження.
- **Доступ** не вужчий. Якщо предок обіцяв `public`, зробити `private` не можна, бо хтось викликає метод через тип предка.
- **Результат** того самого типу або його підтипу. Це **коваріантний** результат (covariant return type): хто чекав `Animal`, той зрадіє і коту.
- **Перевірювані винятки** — не ширші за оголошені предком. Хто викликає, готувався лише до них. (Що це за винятки, розповість розділ про них.)
- Метод не `final`, не `static` і не `private`.

Найчастіше порушують правило доступу, коли перевизначають `toString`:

```java compile-fail
class Ticket {
    @Override
    String toString() {
        return "квиток";
    }
}
```

`attempting to assign weaker access privileges; was public`. У предка метод публічний, а ми забули `public`, і вийшов вужчий, пакетний доступ.

А ось коваріантний результат у дії. Нащадок уточнює, що повертає, і зайве приведення зникає:

```java run
public class Main {
    public static void main(String[] args) {
        CatShelter shelter = new CatShelter();
        shelter.adopt().purr();             // без приведення до Cat

        Shelter general = shelter;
        System.out.println(general.adopt().getClass().getSimpleName());
    }
}

class Animal {}

class Cat extends Animal {
    void purr() { System.out.println("мур"); }
}

class Shelter {
    Animal adopt() { return new Animal(); }
}

class CatShelter extends Shelter {
    @Override
    Cat adopt() { return new Cat(); }
}
```
```output
мур
Cat
```

> [!DEEP]
> Для JVM тип результату — частина підпису методу, тож `Animal adopt()` і `Cat adopt()` для неї різні. Щоб перевизначення спрацювало, `javac` потай додає в `CatShelter` ще й **міст** (bridge method) `Animal adopt()`, який просто викликає `Cat adopt()`. Його видно через `javap -v` за позначкою `ACC_BRIDGE`. Мости ще згадаємо в розділі про стирання типів.

## Навіщо це все

Поліморфізм перевертає залежності. У першому варіанті код, який рахував ціну, знав усі види доставки. У другому він знає лише слово `Delivery`, а види доставки можуть з'являтися після того, як його написано й скомпільовано, навіть іншими людьми. `println` написали в дев'яностих роках, а він друкує ваш сьогоднішній клас, бо домовився лише про `toString()`.

Умовні оператори від цього не стали поганими. Якщо видів завжди два й дія єдина, `if` простіший. Поліморфізм виграє, коли ті самі розгалуження за видом повторюються в різних місцях.

:::exercise Зарплата
Є клас `Employee` з іменем і ставкою. Допишіть нащадків так, щоб метод `payroll` порахував суму, **не використовуючи `instanceof`**.

- `Employee.pay()` повертає ставку.
- `Seller` отримує ставку плюс 10 % від продажів (ціле ділення: `sales / 10`).
- `Intern` отримує половину ставки (ціле ділення).
- `Manager` отримує ставку плюс 500 за кожного підлеглого.
- `payroll` друкує для кожного рядок `ім'я: сума`, а потім `разом: сума`.

@hint Поля `name` і `base` доступні нащадкам, бо мають пакетний доступ.
@hint У `Seller` і `Manager` можна викликати `super.pay()` і додати своє.

```java starter
public class Main {
    public static void main(String[] args) {
        payroll(new Employee[] {
            new Employee("Ганна", 20000),
            new Seller("Богдан", 12000, 95000),
            new Intern("Віра", 15001),
            new Manager("Данило", 30000, 4)
        });
    }

    static void payroll(Employee[] staff) {
        // TODO
    }
}

class Employee {
    final String name;
    final int base;

    Employee(String name, int base) {
        this.name = name;
        this.base = base;
    }

    int pay() {
        return base;
    }
}

class Seller extends Employee {
    final int sales;

    Seller(String name, int base, int sales) {
        super(name, base);
        this.sales = sales;
    }
    // TODO
}

class Intern extends Employee {
    Intern(String name, int base) {
        super(name, base);
    }
    // TODO
}

class Manager extends Employee {
    final int reports;

    Manager(String name, int base, int reports) {
        super(name, base);
        this.reports = reports;
    }
    // TODO
}
```
```java solution
public class Main {
    public static void main(String[] args) {
        payroll(new Employee[] {
            new Employee("Ганна", 20000),
            new Seller("Богдан", 12000, 95000),
            new Intern("Віра", 15001),
            new Manager("Данило", 30000, 4)
        });
    }

    static void payroll(Employee[] staff) {
        int total = 0;
        for (Employee e : staff) {
            int pay = e.pay();
            System.out.println(e.name + ": " + pay);
            total += pay;
        }
        System.out.println("разом: " + total);
    }
}

class Employee {
    final String name;
    final int base;

    Employee(String name, int base) {
        this.name = name;
        this.base = base;
    }

    int pay() {
        return base;
    }
}

class Seller extends Employee {
    final int sales;

    Seller(String name, int base, int sales) {
        super(name, base);
        this.sales = sales;
    }

    @Override
    int pay() {
        return super.pay() + sales / 10;
    }
}

class Intern extends Employee {
    Intern(String name, int base) {
        super(name, base);
    }

    @Override
    int pay() {
        return super.pay() / 2;
    }
}

class Manager extends Employee {
    final int reports;

    Manager(String name, int base, int reports) {
        super(name, base);
        this.reports = reports;
    }

    @Override
    int pay() {
        return super.pay() + 500 * reports;
    }
}
```
```output
Ганна: 20000
Богдан: 21500
Віра: 7500
Данило: 32000
разом: 81000
```
:::

## Підсумок

- Статичний тип визначає, що можна викликати, динамічний — чия версія методу виконається.
- `invokevirtual` бере адресу з таблиці методів класу; номер методу в усій родині однаковий, тож пошуку немає.
- Перевантаження обирає компілятор за типами аргументів, перевизначення — JVM за об'єктом перед крапкою.
- Поля, статичні та приватні методи не поліморфні.
- Перевизначений метод не може обіцяти менше за предка: ні вужчого доступу, ні ширшого результату.
- `@Override` пишіть завжди, він ловить описки.

Лишилася одна незручність: у `Delivery` довелося вигадати безглузді «невідомо» і нульову ціну. Навіщо версія, якої ніхто не має викликати? Відповідь дають абстрактні класи.
