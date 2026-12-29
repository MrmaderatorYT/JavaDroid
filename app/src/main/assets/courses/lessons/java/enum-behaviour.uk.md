# Поведінка в enum: власні тіла й інтерфейси

Напишемо серце калькулятора. Є чотири дії, у кожної свій символ і своє обчислення. З попереднього уроку ми знаємо, як додати символ. А обчислення? Перша думка знову `switch`:

```java run
public class Main {
    enum Operation {
        PLUS("+"), MINUS("-"), TIMES("*");

        final String symbol;
        Operation(String symbol) { this.symbol = symbol; }

        double apply(double a, double b) {
            switch (this) {
                case PLUS: return a + b;
                case MINUS: return a - b;
                default: return 0;
            }
        }
    }

    public static void main(String[] args) {
        for (Operation op : Operation.values()) {
            System.out.println("6 " + op.symbol + " 3 = " + op.apply(6, 3));
        }
    }
}
```
```output
6 + 3 = 9.0
6 - 3 = 3.0
6 * 3 = 0.0
```

Множення додали в список, а в `switch` забули, і `default` мовчки повернув нуль. Можна написати `switch`-вираз без `default`, і компілятор підстрахує. Але навіть тоді одна дія описана у двох місцях: символ угорі, обчислення внизу. Що більше в операції методів, то сильніше її розірвано. Хочеться, щоб кожна константа *сама* знала, що робити.

## Тіло для кожної константи

Після константи можна відкрити фігурні дужки й написати методи лише для неї. А в самому enum оголосити ці методи абстрактними:

```java run
public class Main {
    enum Operation {
        PLUS("+") {
            @Override double apply(double a, double b) { return a + b; }
        },
        MINUS("-") {
            @Override double apply(double a, double b) { return a - b; }
        },
        TIMES("*") {
            @Override double apply(double a, double b) { return a * b; }
        },
        DIVIDE("/") {
            @Override double apply(double a, double b) { return a / b; }
        };

        final String symbol;
        Operation(String symbol) { this.symbol = symbol; }

        abstract double apply(double a, double b);
    }

    public static void main(String[] args) {
        for (Operation op : Operation.values()) {
            System.out.println("6 " + op.symbol + " 3 = " + op.apply(6, 3));
        }
    }
}
```
```output
6 + 3 = 9.0
6 - 3 = 3.0
6 * 3 = 18.0
6 / 3 = 2.0
```

Це називають **тілом константи** (constant-specific class body). Виклик `op.apply(6, 3)` — звичайний поліморфізм із розділу про успадкування: віртуальна машина дивиться, *чий* це об'єкт, і запускає його версію методу. `switch` зник, бо вибір тепер робить динамічний виклик.

Найцінніше, що забути нову дію вже неможливо. Додамо константу без тіла:

```java compile-fail
enum Operation {
    PLUS {
        @Override double apply(double a, double b) { return a + b; }
    },
    POWER;          // а як рахувати, не сказали

    abstract double apply(double a, double b);
}
```

Компілятор відповість `Operation is abstract; cannot be instantiated`: у `POWER` лишився нереалізований `apply`, тож створити таку константу не можна. Абстрактний метод перетворив усну домовленість «не забудьте про нову константу» на правило, яке перевіряє машина.

Необов'язково робити метод абстрактним. Якщо більшість констант поводиться однаково, дайте загальну реалізацію і перевизначте її лише для винятків.

> [!DEEP]
> Константа з тілом — це екземпляр *анонімного підкласу* enum. Компілятор створить файли `Main$Operation$1.class`, `Main$Operation$2.class` і так далі. Тому `Operation.PLUS.getClass()` повертає не `Operation`, а цей безіменний клас! Якщо потрібен саме тип переліку, викликайте `getDeclaringClass()`. Це єдиний випадок, коли в enum є підкласи; оголосити їх самостійно мова не дозволяє.

## Коротше: лямбда як параметр

Чотири тіла з `@Override` виглядають важкувато для чотирьох коротких формул. Якщо поведінка вміщується в один вираз, її можна передати в конструктор, як звичайне значення:

```java run
import java.util.function.DoubleBinaryOperator;

public class Main {
    enum Operation {
        PLUS("+", (a, b) -> a + b),
        MINUS("-", (a, b) -> a - b),
        TIMES("*", (a, b) -> a * b),
        DIVIDE("/", (a, b) -> a / b),
        MAX("max", Math::max);

        private final String symbol;
        private final DoubleBinaryOperator formula;

        Operation(String symbol, DoubleBinaryOperator formula) {
            this.symbol = symbol;
            this.formula = formula;
        }

        double apply(double a, double b) {
            return formula.applyAsDouble(a, b);
        }

        @Override
        public String toString() { return symbol; }
    }

    public static void main(String[] args) {
        System.out.println(Operation.TIMES.apply(6, 7));
        System.out.println(Operation.MAX + " " + Operation.MAX.apply(6, 7));
    }
}
```
```output
42.0
max 7.0
```

`DoubleBinaryOperator` — готовий інтерфейс зі стандартної бібліотеки з одним методом: два `double` на вході, один на виході. Лямбда `(a, b) -> a + b` стає його реалізацією, а `Math::max` — посиланням на наявний метод. Розділ про лямбди ще попереду; зараз досить бачити в них «шматок поведінки, який можна покласти в поле».

Як обрати між двома способами?

| | Тіло константи | Лямбда в полі |
|---|---|---|
| Короткий вираз | громіздко | ідеально |
| Кілька різних методів | природно | по полю на кожен |
| Довгий алгоритм | добре | погано читається |
| Доступ до полів своєї константи | є | немає |

Останній рядок важливий: лямбду створюють *до* об'єкта, ще як аргумент конструктора, тож `this` там недоступний.

:::quiz
Чому в enum з абстрактним методом компілятор вимагає тіла для кожної константи, хоча сам enum не позначено словом `abstract`?
- [ ] Бо всі методи enum обов'язково перевизначати
- [x] Константа — це готовий об'єкт, а об'єкт не може мати методу без реалізації
- [ ] Бо інакше `switch` за цим enum не буде вичерпним
- [ ] Компілятор цього не вимагає, помилка виникне під час виклику
! Об'єкти констант створюються відразу під час ініціалізації класу. Константа без тіла була б екземпляром самого enum, у якого `apply` не реалізований, а створювати екземпляри абстрактного класу не можна.
:::

## Enum реалізує інтерфейс

Успадковуватися enum не може: предок у нього вже є, `java.lang.Enum`. А інтерфейсів може реалізувати скільки завгодно. Навіщо це потрібно, видно на прикладі розширення.

Припустімо, ви випускаєте калькулятор як бібліотеку. Користувачі хочуть додавати власні операції, але дописати константу до чужого enum неможливо. Розв'язання: хай увесь код залежить не від переліку, а від інтерфейсу.

```java run
public class Main {
    interface Operation {
        double apply(double a, double b);
        String symbol();
    }

    enum BasicOperation implements Operation {
        PLUS("+") {
            public double apply(double a, double b) { return a + b; }
        },
        MINUS("-") {
            public double apply(double a, double b) { return a - b; }
        };

        private final String symbol;
        BasicOperation(String symbol) { this.symbol = symbol; }
        public String symbol() { return symbol; }
    }

    // чужий код, про який автори бібліотеки не знають
    enum ScienceOperation implements Operation {
        POWER {
            public double apply(double a, double b) { return Math.pow(a, b); }
            public String symbol() { return "^"; }
        },
        REMAINDER {
            public double apply(double a, double b) { return a % b; }
            public String symbol() { return "%"; }
        }
    }

    static void show(Operation[] operations, double a, double b) {
        for (Operation op : operations) {
            System.out.println(a + " " + op.symbol() + " " + b
                    + " = " + op.apply(a, b));
        }
    }

    public static void main(String[] args) {
        show(BasicOperation.values(), 2, 5);
        show(ScienceOperation.values(), 2, 5);
    }
}
```
```output
2.0 + 5.0 = 7.0
2.0 - 5.0 = -3.0
2.0 ^ 5.0 = 32.0
2.0 % 5.0 = 2.0
```

Метод `show` не знає жодного з двох переліків. Кожен enum лишається закритим списком, а множина всіх операцій відкрита. Так улаштовані й деякі частини стандартної бібліотеки: `StandardOpenOption` реалізує інтерфейс `OpenOption`, і методи роботи з файлами приймають саме інтерфейс.

Зауважте компроміс: із типом `Operation` ви втрачаєте вичерпний `switch` і зручний `valueOf`. Не робіть інтерфейсу про запас, лише коли розширення справді потрібне.

## Стратегія: коли поведінка спільна для груп

Буває складніше: констант багато, а варіантів поведінки мало. Візьмімо магазин із вигаданими правилами: книжки продають без податку, їжу з невеликим, решту зі звичайним, а дуже дорогі розкоші — з подвійним. Категорій товару може бути двадцять, правил — чотири.

Тіло для кожної категорії означало б двадцять тіл, більшість однакові. Спільна реалізація за замовчуванням небезпечна: додасте категорію, забудете перевизначити, і вона мовчки отримає звичайний податок. Краще змусити автора кожної константи *обрати* правило. Для цього правила самі стають enum:

```java run
public class Main {
    enum TaxRule {
        FREE {
            long tax(long kopecks) { return 0; }
        },
        REDUCED {
            long tax(long kopecks) { return kopecks * 5 / 100; }
        },
        STANDARD {
            long tax(long kopecks) { return kopecks * 20 / 100; }
        },
        LUXURY {
            long tax(long kopecks) {
                long base = STANDARD.tax(kopecks);
                return kopecks > 1_000_000 ? base * 2 : base;
            }
        };

        abstract long tax(long kopecks);
    }

    enum Category {
        BOOK(TaxRule.FREE),
        BREAD(TaxRule.REDUCED),
        MILK(TaxRule.REDUCED),
        PHONE(TaxRule.STANDARD),
        YACHT(TaxRule.LUXURY);

        private final TaxRule rule;
        Category(TaxRule rule) { this.rule = rule; }

        long priceWithTax(long kopecks) {
            return kopecks + rule.tax(kopecks);
        }
    }

    public static void main(String[] args) {
        System.out.println(Category.BOOK.priceWithTax(30_000));
        System.out.println(Category.MILK.priceWithTax(6_000));
        System.out.println(Category.PHONE.priceWithTax(500_000));
        System.out.println(Category.YACHT.priceWithTax(5_000_000));
    }
}
```
```output
30000
6300
600000
7000000
```

Суми тут у копійках: телефон за 5000 грн коштує з податком 6000 грн. Це патерн **стратегія**: змінний алгоритм винесено в окремий об'єкт, який передають як параметр. Нова категорія не скомпілюється без правила, нове правило не чіпає категорій, а кожну формулу написано один раз.

> [!WARNING]
> Не переносьте в enum те, що змінюється без перевипуску програми. Справжні ставки податків визначає закон, і в них є дати початку дії. Числа, які може змінити хтось, крім програміста, мають жити в налаштуваннях або базі даних, а в enum доречно лишити хіба що *спосіб* обчислення.

## Коли switch усе ж кращий

Після всього сказаного може здатися, що `switch` за enum — завжди погано. Ні. Поведінку варто вкладати в enum, якщо вона належить до самої суті константи: як операція рахує, як ранг називається. А от яким кольором малювати статус на екрані — справа екрана, і enum з бізнес-логіки не повинен нічого знати про кольори. Тут вичерпний `switch` у коді інтерфейсу доречніший. Також `switch` лишається єдиним шляхом, коли enum чужий.

:::quiz
У грі є `enum Terrain { GRASS, SWAMP, ROAD }`. Куди покласти швидкість руху по місцевості й куди — вибір звуку кроків у модулі звуку?
- [ ] Обидва — в абстрактні методи `Terrain`
- [ ] Обидва — у `switch` там, де вони потрібні
- [x] Швидкість — у поле `Terrain`, звук — у `switch` модуля звуку
- [ ] Швидкість — у `switch`, звук — у поле `Terrain`
! Швидкість є правилом гри й властивістю місцевості. Звук — деталь одного конкретного модуля. Якби `Terrain` посилався на звукові файли, гру не можна було б протестувати чи запустити без звуку, а кожен новий модуль додавав би в enum свої поля.
:::

:::exercise Калькулятор зворотного польського запису
У зворотному польському записі знак стоїть *після* чисел: `3 4 +` — це 7, а `3 4 + 2 *` — 14. Обчислюють його за допомогою стека: число кладемо зверху, а операція забирає два верхні числа й кладе результат.

Допишіть enum `Op` з операціями `+`, `-`, `*`, `/` (цілочисловими, тип `long`) і методом `find`, який повертає операцію за символом або `null`. Клас, що веде стек, готовий. Для `10 4 -` має вийти 6, а не −6: другим операндом є верхнє число.

@hint Поле `formula` може мати тип `LongBinaryOperator` з пакета `java.util.function`, його метод — `applyAsLong`.
@hint Константи запишіть як `PLUS("+", (a, b) -> a + b)`.
@hint `find` — статичний метод із циклом по `values()` і `symbol.equals(text)`.

```java starter
public class Main {
    enum Op {
        PLUS("+");      // TODO: решта операцій

        private final String symbol;
        Op(String symbol) { this.symbol = symbol; }

        long apply(long a, long b) {
            return 0;       // TODO
        }

        static Op find(String text) {
            return null;    // TODO
        }
    }

    static long evaluate(String expression) {
        String[] tokens = expression.split(" ");
        long[] stack = new long[tokens.length];
        int size = 0;
        for (String token : tokens) {
            Op op = Op.find(token);
            if (op == null) {
                try {
                    stack[size++] = Long.parseLong(token);
                } catch (NumberFormatException e) {
                    return -1;      // не число і не операція
                }
            } else {
                long b = stack[--size];
                long a = stack[--size];
                stack[size++] = op.apply(a, b);
            }
        }
        return stack[0];
    }

    public static void main(String[] args) {
        System.out.println(evaluate("3 4 + 2 *"));
        System.out.println(evaluate("10 4 -"));
        System.out.println(evaluate("100 7 / 2 3 * -"));
    }
}
```
```java solution
import java.util.function.LongBinaryOperator;

public class Main {
    enum Op {
        PLUS("+", (a, b) -> a + b),
        MINUS("-", (a, b) -> a - b),
        TIMES("*", (a, b) -> a * b),
        DIVIDE("/", (a, b) -> a / b);

        private final String symbol;
        private final LongBinaryOperator formula;

        Op(String symbol, LongBinaryOperator formula) {
            this.symbol = symbol;
            this.formula = formula;
        }

        long apply(long a, long b) {
            return formula.applyAsLong(a, b);
        }

        static Op find(String text) {
            for (Op op : values()) {
                if (op.symbol.equals(text)) return op;
            }
            return null;
        }
    }

    static long evaluate(String expression) {
        String[] tokens = expression.split(" ");
        long[] stack = new long[tokens.length];
        int size = 0;
        for (String token : tokens) {
            Op op = Op.find(token);
            if (op == null) {
                try {
                    stack[size++] = Long.parseLong(token);
                } catch (NumberFormatException e) {
                    return -1;      // не число і не операція
                }
            } else {
                long b = stack[--size];
                long a = stack[--size];
                stack[size++] = op.apply(a, b);
            }
        }
        return stack[0];
    }

    public static void main(String[] args) {
        System.out.println(evaluate("3 4 + 2 *"));
        System.out.println(evaluate("10 4 -"));
        System.out.println(evaluate("100 7 / 2 3 * -"));
    }
}
```
```output
14
6
8
```
:::

## Підсумок

- Кожна константа може мати власне тіло з перевизначеними методами. Абстрактний метод у enum гарантує, що про нову константу не забудуть.
- Коротку поведінку зручно передати лямбдою в конструктор і зберегти в полі.
- Enum не успадковується, але реалізує інтерфейси. Через інтерфейс закритий перелік можна розширити другим переліком.
- Коли груп поведінки менше, ніж констант, винесіть поведінку в окремий enum-стратегію.
- Властивості самої константи кладіть у enum, а деталі окремого модуля лишайте у `switch`.

Константи вже мають дані й характер. Час зазирнути під капот: на що перетворює enum компілятор і чому для них існують особливі, напрочуд швидкі колекції.
