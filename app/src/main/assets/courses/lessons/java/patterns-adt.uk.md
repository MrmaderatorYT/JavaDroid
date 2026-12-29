# Проєкт: дерево виразів на sealed і record

Якщо дати комп'ютеру рядок `x^3 + 2 * x + 5`, він побачить п'ятнадцять символів, бо пробіли теж порахує. Людина бачить інше: суму, у якій є степінь, добуток і число. Людина бачить *структуру*, і тому може не лише порахувати вираз, а й спростити його чи взяти похідну.

У розділі про методи ми писали калькулятор, який обчислював вираз під час читання і відразу його забував. Сьогодні ми збережемо структуру в пам'яті, а потім напишемо для неї чотири операції: обчислення, друк, похідну і спрощення. Кожна вміститься в один екран. Так працюють усі компілятори, математичні пакети та рушії запитів до баз даних.

## «Або» і «та»: з чого складають типи

Спершу опишімо словами, що таке вираз. Вираз — це:

- число, **або**
- змінна, **або**
- сума: лівий вираз **та** правий вираз, **або**
- добуток: лівий вираз **та** правий вираз, **або**
- степінь: основа-вираз **та** показник.

В описі лише два сполучники, і для кожного в Java є свій інструмент. «Та» — це **запис**: він тримає всі компоненти разом. «Або» — це `sealed`-**інтерфейс**: значенням є рівно один із перелічених варіантів.

```java
sealed interface Expr permits Num, Var, Add, Mul, Pow {}
record Num(long value) implements Expr {}
record Var(String name) implements Expr {}
record Add(Expr left, Expr right) implements Expr {}
record Mul(Expr left, Expr right) implements Expr {}
record Pow(Expr base, int exponent) implements Expr {}
```

Теоретики називають це **алгебричними типами даних** (ADT). Назва звучить грізно, а сенс шкільний: треба порахувати, скільки значень має тип. Запис із двох `boolean` має 2 × 2 = 4 можливі значення, тому записи називають *добутком* типів. `sealed` із варіантів, що мають 4 і 3 значення, матиме 4 + 3 = 7, тож це *сума* типів.

> [!NOTE]
> Згадайте замовлення з чотирма прапорцями: це добуток, 16 значень, більшість із них безглузді. Enum — сума з п'яти одиниць, рівно 5. Добре дібраний тип має стільки значень, скільки є *змістовних* ситуацій. Тоді помилкову ситуацію неможливо навіть записати.

Визначення рекурсивне: `Add` містить `Expr`, а той може бути ще одним `Add`. Завдяки цьому вираз стає деревом:

```text
x^3 + 2 * x + 5

              Add
             /   \
          Add     Num 5
         /   \
     Pow       Mul
    /  \      /   \
Var x   3  Num 2  Var x
```

Дужок у дереві немає, і пріоритетів теж. Вони потрібні лише в тексті, щоб однозначно відновити структуру. У дереві вона вже є.

## Крок 1. Обчислення

Рекурсивні дані просять рекурсивної функції. Щоб обчислити суму, обчислюємо ліву частину, праву частину й додаємо. По гілці на кожне «або»:

```java run
import java.util.Map;

public class Main {
    sealed interface Expr permits Num, Var, Add, Mul, Pow {}
    record Num(long value) implements Expr {}
    record Var(String name) implements Expr {}
    record Add(Expr left, Expr right) implements Expr {}
    record Mul(Expr left, Expr right) implements Expr {}
    record Pow(Expr base, int exponent) implements Expr {}

    static long eval(Expr expr, Map<String, Long> values) {
        return switch (expr) {
            case Num(long value) -> value;
            case Var(String name) -> {
                Long value = values.get(name);
                if (value == null) {
                    throw new IllegalArgumentException("невідома " + name);
                }
                yield value;
            }
            case Add(Expr a, Expr b) -> eval(a, values) + eval(b, values);
            case Mul(Expr a, Expr b) -> eval(a, values) * eval(b, values);
            case Pow(Expr base, int n) -> {
                long factor = eval(base, values);
                long result = 1;
                for (int i = 0; i < n; i++) result *= factor;
                yield result;
            }
        };
    }

    public static void main(String[] args) {
        Expr x = new Var("x");
        Expr f = new Add(
                new Add(new Pow(x, 3), new Mul(new Num(2), x)),
                new Num(5));

        System.out.println(eval(f, Map.of("x", 2L)));
        System.out.println(eval(f, Map.of("x", 10L)));
        System.out.println(new Mul(new Num(2), x));
    }
}
```
```output
17
1025
Mul[left=Num[value=2], right=Var[name=x]]
```

Перевірмо на папері: 2³ + 2 · 2 + 5 = 17. Збіглося. Код майже дослівно повторює словесний опис виразу. А запис `Map.of("x", 2L)` каже, чому дорівнює змінна; літера `L` потрібна, бо словник тримає `Long`, а не `Integer`.

## Крок 2. Друк

Стандартний `toString` записів чесний, але для людини нестерпний. Надрукуймо вираз звично. Наївна спроба, `show(a) + " * " + show(b)`, зіпсує зміст: дерево «(x + 1), помножене на 2» перетвориться на `x + 1 * 2`.

Дужки потрібні тоді, коли дитина «слабша» за батька. Дамо кожному вузлу силу: сума — 1, добуток — 2, степінь — 3, числа й змінні — 4. Метод отримує ще й найменшу силу, яку терпить місце, де ми стоїмо:

```java run
public class Main {
    sealed interface Expr permits Num, Var, Add, Mul, Pow {}
    record Num(long value) implements Expr {}
    record Var(String name) implements Expr {}
    record Add(Expr left, Expr right) implements Expr {}
    record Mul(Expr left, Expr right) implements Expr {}
    record Pow(Expr base, int exponent) implements Expr {}

    static int strength(Expr expr) {
        return switch (expr) {
            case Num(long value) when value < 0 -> 0;
            case Num n -> 4;
            case Var v -> 4;
            case Add a -> 1;
            case Mul m -> 2;
            case Pow p -> 3;
        };
    }

    static String show(Expr expr) { return show(expr, 0); }

    static String show(Expr expr, int needed) {
        String text = switch (expr) {
            case Num(long value) -> Long.toString(value);
            case Var(String name) -> name;
            case Add(Expr a, Expr b) -> show(a, 1) + " + " + show(b, 1);
            case Mul(Expr a, Expr b) -> show(a, 2) + " * " + show(b, 2);
            case Pow(Expr base, int n) -> show(base, 4) + "^" + n;
        };
        return strength(expr) < needed ? "(" + text + ")" : text;
    }

    public static void main(String[] args) {
        Expr x = new Var("x");
        Expr sum = new Add(x, new Num(1));

        System.out.println(show(new Add(new Mul(new Num(2), x), sum)));
        System.out.println(show(new Mul(sum, new Num(2))));
        System.out.println(show(new Pow(sum, 2)));
        System.out.println(show(new Pow(new Num(-3), 2)));
    }
}
```
```output
2 * x + x + 1
(x + 1) * 2
(x + 1)^2
(-3)^2
```

Дужки з'явилися рівно там, де без них зміст змінився б. Від'ємним числам навмисно дано нульову силу: `-3^2` за шкільними правилами дорівнює −9, а в нашому дереві під степенем стоїть саме −3.

Помітьте, що типи `Expr` ми не чіпали. Нова операція — це новий метод збоку.

:::quiz
Що станеться з методами `eval`, `strength` і `show`, якщо додати до `permits` новий запис `Sub` (різниця)?
- [ ] Вони працюватимуть, а для `Sub` повернуть нуль або порожній рядок
- [x] Жоден із трьох не скомпілюється, доки в ньому не з'явиться гілка для `Sub`
- [ ] Не скомпілюється лише перший, у якому є гілка `Add`
- [ ] Вони скомпілюються, але для `Sub` кинуть `MatchException`
! У жодному методі немає `default`, тому кожен `switch` перестане бути вичерпним. Компілятор видасть повний перелік місць, які слід дописати. `MatchException` можливий лише тоді, коли код із `switch` забули перекомпілювати.
:::

## Крок 3. Похідна

Похідна показує, як швидко змінюється функція. Якщо ви її ще не вивчали або забули, не страшно: для нас це просто набір правил переписування дерева. Штрих означає «похідна від»:

```text
число'      = 0
x'          = 1           інша змінна' = 0
(a + b)'    = a' + b'
(a * b)'    = a' * b + a * b'
(a^n)'      = n * a^(n-1) * a'
```

Перекладімо їх на Java, рядок у рядок:

```java
static Expr derive(Expr expr, String by) {
    return switch (expr) {
        case Num n -> new Num(0);
        case Var(String name) -> new Num(name.equals(by) ? 1 : 0);
        case Add(Expr a, Expr b) ->
                new Add(derive(a, by), derive(b, by));
        case Mul(Expr a, Expr b) -> new Add(
                new Mul(derive(a, by), b),
                new Mul(a, derive(b, by)));
        case Pow(Expr base, int n) -> new Mul(
                new Mul(new Num(n), new Pow(base, n - 1)),
                derive(base, by));
    };
}
```

П'ять математичних правил, п'ять гілок. Дерево на вході не змінюється: записи незмінні, тож ми будуємо нове, а незачеплені шматки, як-от `b` у правилі добутку, просто спільні для обох дерев. Незмінність тут економить пам'ять, а не марнує її.

Одна біда: результат буде правильний, але потворний. Для `x^3 + 2 * x + 5` вийде `3 * x^2 * 1 + 0 * x + 2 * 1 + 0`.

## Крок 4. Спрощення

Прибираймо очевидне: додавання нуля, множення на нуль та одиницю, дії над двома числами. Спершу спрощуємо дітей, потім дивимося на *пару* результатів. Щоб зіставити зі зразком два значення відразу, загорнемо їх у маленький запис:

```java
static Expr add(Expr left, Expr right) {
    record Both(Expr a, Expr b) {}
    return switch (new Both(left, right)) {
        case Both(Num(long x), Num(long y)) -> new Num(x + y);
        case Both(Num(long x), Expr b) when x == 0 -> b;
        case Both(Expr a, Num(long y)) when y == 0 -> a;
        case Both(Expr a, Expr b) -> new Add(a, b);
    };
}
```

Прочитайте гілки вголос: «два числа — додай; нуль і щось — щось; щось і нуль — щось; інакше лиши суму». Це ті самі правила, які ви написали б на дошці. Для добутку потрібна така сама пара, тож у повній програмі запис `Both` стоїть поза методами. Складімо все разом:

```java run
public class Main {
    sealed interface Expr permits Num, Var, Add, Mul, Pow {}
    record Num(long value) implements Expr {}
    record Var(String name) implements Expr {}
    record Add(Expr left, Expr right) implements Expr {}
    record Mul(Expr left, Expr right) implements Expr {}
    record Pow(Expr base, int exponent) implements Expr {}

    record Both(Expr a, Expr b) {}

    static Expr derive(Expr expr, String by) {
        return switch (expr) {
            case Num n -> new Num(0);
            case Var(String name) -> new Num(name.equals(by) ? 1 : 0);
            case Add(Expr a, Expr b) ->
                    new Add(derive(a, by), derive(b, by));
            case Mul(Expr a, Expr b) -> new Add(
                    new Mul(derive(a, by), b),
                    new Mul(a, derive(b, by)));
            case Pow(Expr base, int n) -> new Mul(
                    new Mul(new Num(n), new Pow(base, n - 1)),
                    derive(base, by));
        };
    }

    static Expr simplify(Expr expr) {
        return switch (expr) {
            case Num n -> n;
            case Var v -> v;
            case Add(Expr a, Expr b) -> add(simplify(a), simplify(b));
            case Mul(Expr a, Expr b) -> mul(simplify(a), simplify(b));
            case Pow(Expr base, int n) when n == 0 -> new Num(1);
            case Pow(Expr base, int n) when n == 1 -> simplify(base);
            case Pow(Expr base, int n) -> new Pow(simplify(base), n);
        };
    }

    static Expr add(Expr left, Expr right) {
        return switch (new Both(left, right)) {
            case Both(Num(long x), Num(long y)) -> new Num(x + y);
            case Both(Num(long x), Expr b) when x == 0 -> b;
            case Both(Expr a, Num(long y)) when y == 0 -> a;
            case Both(Expr a, Expr b) -> new Add(a, b);
        };
    }

    static Expr mul(Expr left, Expr right) {
        return switch (new Both(left, right)) {
            case Both(Num(long x), Num(long y)) -> new Num(x * y);
            case Both(Num(long x), Expr b) when x == 0 -> new Num(0);
            case Both(Num(long x), Expr b) when x == 1 -> b;
            case Both(Num(long x), Mul(Num(long y), Expr b)) ->
                    mul(new Num(x * y), b);          // 2 * (3 * b)
            case Both(Expr a, Num y) -> mul(y, a);   // число — наперед
            case Both(Expr a, Expr b) -> new Mul(a, b);
        };
    }

    static int strength(Expr expr) {
        return switch (expr) {
            case Num(long value) when value < 0 -> 0;
            case Num n -> 4;
            case Var v -> 4;
            case Add a -> 1;
            case Mul m -> 2;
            case Pow p -> 3;
        };
    }

    static String show(Expr expr) { return show(expr, 0); }

    static String show(Expr expr, int needed) {
        String text = switch (expr) {
            case Num(long value) -> Long.toString(value);
            case Var(String name) -> name;
            case Add(Expr a, Expr b) -> show(a, 1) + " + " + show(b, 1);
            case Mul(Expr a, Expr b) -> show(a, 2) + " * " + show(b, 2);
            case Pow(Expr base, int n) -> show(base, 4) + "^" + n;
        };
        return strength(expr) < needed ? "(" + text + ")" : text;
    }

    public static void main(String[] args) {
        Expr x = new Var("x");
        Expr f = new Add(
                new Add(new Pow(x, 3), new Mul(new Num(2), x)),
                new Num(5));
        Expr raw = derive(f, "x");

        System.out.println("f   = " + show(f));
        System.out.println("f'  = " + show(raw));
        System.out.println("f'  = " + show(simplify(raw)));
        System.out.println("f'' = "
                + show(simplify(derive(simplify(raw), "x"))));

        Expr g = new Pow(new Add(new Mul(new Num(2), x), new Num(1)), 2);
        System.out.println("g   = " + show(g));
        System.out.println("g'  = " + show(simplify(derive(g, "x"))));
    }
}
```
```output
f   = x^3 + 2 * x + 5
f'  = 3 * x^2 * 1 + 0 * x + 2 * 1 + 0
f'  = 3 * x^2 + 2
f'' = 6 * x
g   = (2 * x + 1)^2
g'  = 4 * (2 * x + 1)
```

Сотня рядків, і маємо маленьку систему комп'ютерної алгебри. Погляньте на гілку `Both(Num(long x), Mul(Num(long y), Expr b))`: зразок сягає на три рівні вглиб і впізнає `2 * (3 * b)`. На `instanceof` із приведеннями це зайняло б рядків десять, і помилитися там було б легко.

> [!TIP]
> Сила такого підходу в тому, що правила спрощення можна додавати по одному, не боячись зламати решту. Спробуйте навчити `add` перетворювати `a + a` на `2 * a`: записи вже вміють `equals`, тож досить сторожа `when a.equals(b)`.

## Два способи поділити програму

Чому не зробити все по-об'єктному: метод `eval()` у кожному класі, `show()` у кожному класі? Можна. Уявімо таблицю, де рядки — типи, а стовпці — операції:

| | `eval` | `show` | `derive` |
|---|---|---|---|
| `Num` | … | … | … |
| `Add` | … | … | … |
| `Mul` | … | … | … |

Код треба написати для кожної клітинки, питання лише в тому, як розкласти їх по файлах. Поліморфізм ріже таблицю на *рядки*: клас `Add` знає все про себе. Зразки ріжуть на *стовпці*: метод `eval` знає все про обчислення.

| Що змінюється | Методи в класах | `sealed` + `switch` |
|---|---|---|
| Новий тип | один новий клас | гілка в кожному `switch` |
| Нова операція | метод у кожному класі | один новий метод |

Це давнє спостереження називають **проблемою виразу** (expression problem). Обирайте за тим, що змінюватиметься частіше. Плагіни, фігури в редакторі, пристрої — типів щоразу більше, операції сталі: беріть поліморфізм. Вирази, повідомлення протоколу, стани замовлення — набір варіантів сталий, а дій щоразу більше: беріть `sealed`.

:::quiz
Ви пишете редактор, до якого сторонні розробники додаватимуть власні інструменти малювання. Кожен інструмент уміє одне й те саме: реагувати на дотик і малювати значок. Що обрати?
- [ ] `sealed interface Tool` із вичерпним `switch`, бо це сучасніше
- [x] Звичайний інтерфейс `Tool` з методами, які реалізує кожен інструмент
- [ ] `enum Tool`, по константі на інструмент
- [ ] Запис `Tool` з рядковим полем `kind`
! Список типів відкритий, і поповнюють його чужі люди, а операцій мало й вони сталі. `sealed` та enum закривають список навмисно, тож сторонній розробник нічого не додав би. Рядкове поле повернуло б нас до часів без перевірки типів.
:::

## Той самий прийом: Result

Алгебричні типи корисні не лише для дерев. Метод, який може не впоратися, часто повертає `null` чи −1, і про це легко забути. Опишімо результат чесно: він або успіх зі значенням, **або** невдача з поясненням.

```java run
public class Main {
    sealed interface Result<T> permits Ok, Err {}
    record Ok<T>(T value) implements Result<T> {}
    record Err<T>(String message) implements Result<T> {}

    static Result<Integer> parseAge(String text) {
        if (!text.matches("\\d{1,9}")) {
            return new Err<>("«" + text + "» — не число");
        }
        int age = Integer.parseInt(text);
        return age <= 150 ? new Ok<>(age)
                : new Err<>(age + " років не буває");
    }

    static String report(String text) {
        return switch (parseAge(text)) {
            case Ok(Integer age) when age >= 18 -> "вхід дозволено";
            case Ok(Integer age) -> "ще " + (18 - age) + " р.";
            case Err(String message) -> "помилка: " + message;
        };
    }

    public static void main(String[] args) {
        System.out.println(report("30"));
        System.out.println(report("15"));
        System.out.println(report("сорок"));
        System.out.println(report("400"));
    }
}
```
```output
вхід дозволено
ще 3 р.
помилка: «сорок» — не число
помилка: 400 років не буває
```

Дістати вік, не розглянувши випадку `Err`, неможливо: значення просто немає в загальному типі. Компілятор змушує подумати про невдачу. Схожий на цей тип є в стандартній бібліотеці, `Optional`, тільки він не пояснює причини. А основним механізмом помилок у Java лишаються винятки, і коли обирати їх, а коли `Result`, ми обговоримо в їхньому розділі.

> [!DEEP]
> Ці ідеї прийшли з функційних мов, насамперед ML і Haskell, де суми типів і зіставлення зі зразком служать уже десятиліттями. У Rust вони є основою мови: тамтешній `enum` — це саме `sealed` із записами, а `Result` входить до стандартної бібліотеки. Java збирала цей набір поступово: записи у версії 16, `sealed` у 17, зразки у `switch` та зразки записів у 21.

:::exercise Логічні формули й закони де Моргана
Формула — це `Var(String name)`, `Not(Formula inner)`, `And(Formula a, Formula b)` або `Or(Formula a, Formula b)`. Допишіть метод `push`, який проштовхує заперечення до самих змінних:

- `!!a` стає `a`;
- `!(a & b)` стає `!a | !b`;
- `!(a | b)` стає `!a & !b`;
- решта вузлів лишається собою, але їхні частини теж треба обробити.

Результат сам має бути повністю обробленим: після `!!` чи `!(a & b)` проштовхуйте далі. Метод `show` готовий, він бере кожне `&` та `|` в дужки.

@hint Вкладені зразки впізнають потрібну форму відразу: `case Not(And(Formula a, Formula b)) -> ...`.
@hint Права частина для «і»: `new Or(push(new Not(a)), push(new Not(b)))`.
@hint Гілка `case Not(Var v)` нічого не змінює. Разом із `Not(Not)`, `Not(And)` та `Not(Or)` вона робить розбір `Not` вичерпним.

```java starter
public class Main {
    sealed interface Formula permits Var, Not, And, Or {}
    record Var(String name) implements Formula {}
    record Not(Formula inner) implements Formula {}
    record And(Formula a, Formula b) implements Formula {}
    record Or(Formula a, Formula b) implements Formula {}

    static Formula push(Formula formula) {
        return switch (formula) {
            case Var v -> v;
            case Not n -> n;                             // TODO
            case And(Formula a, Formula b) -> new And(push(a), push(b));
            case Or(Formula a, Formula b) -> new Or(push(a), push(b));
        };
    }

    static String show(Formula formula) {
        return switch (formula) {
            case Var(String name) -> name;
            case Not(Formula inner) -> "!" + show(inner);
            case And(Formula a, Formula b) ->
                    "(" + show(a) + " & " + show(b) + ")";
            case Or(Formula a, Formula b) ->
                    "(" + show(a) + " | " + show(b) + ")";
        };
    }

    public static void main(String[] args) {
        Formula rain = new Var("дощ");
        Formula wind = new Var("вітер");
        Formula snow = new Var("сніг");
        Formula[] samples = {
            new Not(new Not(rain)),
            new Not(new And(rain, wind)),
            new Not(new Or(new Not(rain), new And(wind, snow))),
            new Not(new Not(new Not(new Or(rain, wind))))
        };
        for (Formula sample : samples) {
            System.out.println(show(sample) + " = " + show(push(sample)));
        }
    }
}
```
```java solution
public class Main {
    sealed interface Formula permits Var, Not, And, Or {}
    record Var(String name) implements Formula {}
    record Not(Formula inner) implements Formula {}
    record And(Formula a, Formula b) implements Formula {}
    record Or(Formula a, Formula b) implements Formula {}

    static Formula push(Formula formula) {
        return switch (formula) {
            case Var v -> v;
            case Not(Var v) -> formula;
            case Not(Not(Formula a)) -> push(a);
            case Not(And(Formula a, Formula b)) ->
                    new Or(push(new Not(a)), push(new Not(b)));
            case Not(Or(Formula a, Formula b)) ->
                    new And(push(new Not(a)), push(new Not(b)));
            case And(Formula a, Formula b) -> new And(push(a), push(b));
            case Or(Formula a, Formula b) -> new Or(push(a), push(b));
        };
    }

    static String show(Formula formula) {
        return switch (formula) {
            case Var(String name) -> name;
            case Not(Formula inner) -> "!" + show(inner);
            case And(Formula a, Formula b) ->
                    "(" + show(a) + " & " + show(b) + ")";
            case Or(Formula a, Formula b) ->
                    "(" + show(a) + " | " + show(b) + ")";
        };
    }

    public static void main(String[] args) {
        Formula rain = new Var("дощ");
        Formula wind = new Var("вітер");
        Formula snow = new Var("сніг");
        Formula[] samples = {
            new Not(new Not(rain)),
            new Not(new And(rain, wind)),
            new Not(new Or(new Not(rain), new And(wind, snow))),
            new Not(new Not(new Not(new Or(rain, wind))))
        };
        for (Formula sample : samples) {
            System.out.println(show(sample) + " = " + show(push(sample)));
        }
    }
}
```
```output
!!дощ = дощ
!(дощ & вітер) = (!дощ | !вітер)
!(!дощ | (вітер & сніг)) = (дощ & (!вітер | !сніг))
!!!(дощ | вітер) = (!дощ & !вітер)
```
:::

## Підсумок

- Записи дають «та» (добуток типів), `sealed` — «або» (суму типів). Разом це алгебричні типи даних.
- Рекурсивний опис даних підказує рекурсивний код: по одній гілці на кожен варіант.
- Незмінні дерева безпечно ділять спільні частини; перетворення будує нове дерево, не псуючи старого.
- Проблема виразу: поліморфізм полегшує нові типи, `sealed` зі `switch` — нові операції. Дивіться, що змінюватиметься частіше.
- `Result<T>` робить можливу невдачу частиною типу, яку неможливо проігнорувати.

В останньому прикладі з'явилися кутові дужки `Result<T>`, і ми прийняли їх на віру. Наступний розділ повністю присвячено їм: звідки взялися узагальнення, від яких бід рятують і які дива ховають усередині.
