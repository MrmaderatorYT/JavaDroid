# instanceof зі зразком

Метод отримує `Object`, і треба зрозуміти, що всередині. Так буває частіше, ніж хотілося б: значення з JSON, повідомлення з черги, аргумент `equals`. До Java 16 це завжди робили в три кроки:

```java
if (value instanceof String) {
    String text = (String) value;
    System.out.println(text.length());
}
```

Прочитайте вголос: «якщо значення — рядок, то візьми його *як рядок* і поклади в змінну *типу рядок*». Тричі сказано те саме. Нудно, але біда не в нудьзі, а в тому, що три згадки можуть розійтися:

```java run jvm throws
public class Main {
    static String describe(Object value) {
        if (value instanceof Integer) {
            Integer number = (Integer) value;
            return "число " + number;
        }
        if (value instanceof Long) {
            Integer number = (Integer) value;   // скопіювали й забули
            return "довге число " + number;
        }
        return "щось інше";
    }

    public static void main(String[] args) {
        System.out.println(describe(5));
        System.out.println(describe(5L));
    }
}
```
```output
число 5
Exception in thread "main" java.lang.ClassCastException: class java.lang.Long cannot be cast to class java.lang.Integer (java.lang.Long and java.lang.Integer are in module java.base of loader 'bootstrap')
	at Main.describe(Main.java:8)
	at Main.main(Main.java:16)
```

Для компілятора приведення `(Integer) value` — ваше чесне слово, і він не звіряє його з перевіркою рядком вище. Хотілося б, щоб перевірка й приведення були однією дією, яку неможливо зробити наполовину.

## Перевірка, що дає ім'я

```java run
Object value = "підручник";

if (value instanceof String text) {
    System.out.println(text.length() + " літер, перша " + text.charAt(0));
}

Object nothing = null;
System.out.println(nothing instanceof String text2);
```
```output
9 літер, перша п
false
```

Праворуч від `instanceof` тепер стоїть не тип, а **зразок** (pattern): `String text`. Він читається так: «чи схоже це на рядок? якщо так, назви його `text`». Змінну `text` називають **змінною зразка**. Їй присвоюють значення, лише якщо перевірка вдалася, і приведення типу вже виконано. Розійтися більше нічому.

`null` не збігається з жодним таким зразком, як і в старому `instanceof`. Тому всередині `if` змінна гарантовано не порожня.

Зразки типу (type pattern) — перша цеглинка великої ідеї, **зіставлення зі зразком** (pattern matching). Замість того щоб розбирати дані покроковими командами, ви описуєте *форму*, яку очікуєте, і мова дістає з неї частини. У наступних уроках ця ідея виросте до `switch` і розбирання записів.

## Де живе змінна зразка

Звичайна локальна змінна видима від оголошення до кінця блока. Зі змінною зразка так не можна: якщо перевірка не вдалася, значення в ній немає. Тому Java застосовує інше правило: змінна видима там, де компілятор може *довести*, що зразок збігся. Це називають **потоковою областю видимості** (flow scoping).

### Після && можна

```java run
Object value = "Java";
if (value instanceof String text && text.length() > 3) {
    System.out.println("довгий рядок: " + text);
}
```
```output
довгий рядок: Java
```

Права частина `&&` обчислюється, тільки якщо ліва істинна. Отже, у ній `text` уже існує. А от із `||` усе навпаки:

```java compile-fail
Object value = "Java";
if (value instanceof String text || text.length() > 3) {
    System.out.println("рядок");
}
```

Права частина `||` виконується, якщо ліва *хибна*, тобто саме тоді, коли рядка немає. Компілятор каже `cannot find symbol`: для нього змінної `text` у цьому місці просто не існує.

### Заперечення й ранній вихід

Найцікавіше стається, коли перевірку перевернути. Якщо зразок *не* збігся, ми виходимо з методу; отже, у всьому коді нижче він збігся:

```java run
public class Main {
    static String shout(Object value) {
        if (!(value instanceof String text)) {
            return "це не рядок";
        }
        // сюди доходимо лише з рядком, і text видно
        String loud = text.strip();
        return loud + "!".repeat(loud.length());
    }

    public static void main(String[] args) {
        System.out.println(shout(" ура "));
        System.out.println(shout(42));
    }
}
```
```output
ура!!!
це не рядок
```

Змінну оголошено всередині умови `if`, а живе вона після нього. Спершу це дивує, та логіка залізна: інакше ніж через успішну перевірку сюди не потрапити. Такий стиль «відсіяв непридатне на початку, далі працюю без вкладень» робить довгі методи значно читабельнішими.

```text
value instanceof String text
            │
     ┌──────┴───────┐
   true           false
     │              │
 text є         text немає
     │              │
 тіло if      else, права частина ||,
 права        код усередині if (!(...))
 частина &&
```

Дужки навколо `value instanceof String text` після знака `!` обов'язкові: заперечення має вищий пріоритет за `instanceof`.

:::quiz
У якому з рядків змінна `s` доступна в місці, позначеному `/* тут */`?
- [ ] `if (o instanceof String s || /* тут */)`
- [ ] `if (!(o instanceof String s)) { /* тут */ }`
- [x] `while (!(o instanceof String s)) { o = next(); } /* тут */`
- [ ] `if (o instanceof String s) { } else { /* тут */ }`
! Цикл завершується лише тоді, коли умова стала хибною, тобто зразок збігся, і якщо всередині немає `break`, компілятор це розуміє. В інших трьох місцях ми опиняємося саме тоді, коли зразок не збігся.
:::

> [!WARNING]
> Змінна зразка може затінити поле з тим самим ім'ям, але лише там, де вона видима. У класі з полем `name` умова `if (o instanceof String name) { … } else { … }` означатиме в гілці `if` змінну, а в `else` — поле. Програма скомпілюється, а читач заплутається. Обирайте інші імена.

## equals в один вираз

Пригадайте канонічний `equals` з уроку про контракт об'єкта: перевірка типу, приведення, порівняння полів. Зі зразком він стискається до одного виразу:

```java run
import java.util.Objects;

public class Main {
    static final class City {
        private final String name;
        private final int founded;

        City(String name, int founded) {
            this.name = name;
            this.founded = founded;
        }

        @Override
        public boolean equals(Object obj) {
            return obj instanceof City other
                    && founded == other.founded
                    && name.equals(other.name);
        }

        @Override
        public int hashCode() { return Objects.hash(name, founded); }
    }

    public static void main(String[] args) {
        City a = new City("Львів", 1256);
        System.out.println(a.equals(new City("Львів", 1256)));
        System.out.println(a.equals("Львів"));
        System.out.println(a.equals(null));
    }
}
```
```output
true
false
false
```

Усе на місці: чужий тип і `null` відсіває зразок, а далі працює `&&`. Якщо клас має підкласи зі своїми полями, згадані в тому уроці застереження щодо `getClass()` лишаються чинними. Зразок скорочує запис, а не розв'язує проблему симетрії.

## Чого компілятор не дозволить

Якщо перевірка безглузда, краще дізнатися про це відразу. Число ніколи не стане рядком:

```java compile-fail
Integer number = 5;
if (number instanceof String text) {
    System.out.println(text);
}
```

`incompatible types: Integer cannot be converted to String`. Жоден із цих класів не є предком іншого, а предок-клас у Java лише один, тож об'єкта, який був би і тим, і тим, існувати не може.

Цікавіший випадок — списки. Параметр у кутових дужках потрібен компіляторові, а під час виконання його вже немає: віртуальна машина бачить просто `List`. Це називають **стиранням типів**, і йому присвячено урок у розділі про узагальнення. Тому запитати «чи це список *рядків*?» неможливо:

```java compile-fail
Object value = new ArrayList<String>();
if (value instanceof List<String> names) {
    System.out.println(names.size());
}
```

Компілятор відповідає, що `Object` не можна безпечно привести до `List<String>`. Запитати можна про те, що машина справді здатна перевірити: `List<?>`, тобто «список невідомо чого». А якщо параметр типу вже відомий зі змінної, перевіряти його не треба, і все дозволено:

```java run
import java.util.ArrayList;
import java.util.List;

public class Main {
    static String inspect(Object value) {
        if (value instanceof List<?> list && !list.isEmpty()) {
            return "список, перший: " + list.get(0);
        }
        return "не список або порожньо";
    }

    static void trim(List<String> names) {
        if (names instanceof ArrayList<String> array) {
            array.trimToSize();        // є лише в ArrayList
            System.out.println("пам'ять звільнено");
        }
    }

    public static void main(String[] args) {
        System.out.println(inspect(List.of(7, 8)));
        System.out.println(inspect("текст"));
        trim(new ArrayList<>(List.of("а", "б")));
    }
}
```
```output
список, перший: 7
не список або порожньо
пам'ять звільнено
```

## Порядок перевірок

Часто перевірок кілька поспіль. Тоді починати треба з найконкретнішої. Погляньте на помилку, про яку компілятор мовчить:

```java run
public class Main {
    static String kind(Object value) {
        if (value instanceof Number n) {
            return "число " + n;
        } else if (value instanceof Integer i) {
            return "ціле " + i;            // сюди ніхто не дійде
        } else if (value instanceof String s && s.isBlank()) {
            return "порожній рядок";
        } else if (value instanceof String s) {
            return "рядок " + s;
        }
        return "невідомо що";
    }

    public static void main(String[] args) {
        System.out.println(kind(5));
        System.out.println(kind("  "));
        System.out.println(kind("ок"));
    }
}
```
```output
число 5
порожній рядок
рядок ок
```

Кожен `Integer` є також `Number`, тому перша гілка забирає його собі. Кажуть, що зразок `Number n` **домінує** над `Integer i`. З рядками зроблено правильно: спершу випадок із додатковою умовою, потім загальний. У ланцюжку `if` за цим мусите стежити ви. У `switch`, який ми побачимо далі, стежитиме компілятор.

> [!DEEP]
> Швидкодії така перевірка майже не коштує. Для фінального класу досить порівняти вказівник на клас у заголовку об'єкта. Для звичайного класу HotSpot тримає в кожному класі маленьку таблицю предків, тож `instanceof` — це одне-два читання пам'яті. Дорожчі лише перевірки на інтерфейс, і навіть для них є кеш останнього результату. Приведення після вдалої перевірки компілятор JIT зазвичай викидає зовсім.

## Коли instanceof — поганий знак

Зручний інструмент спокушає. Побачивши таке, зупиніться:

```java
double area(Shape shape) {
    if (shape instanceof Circle c) return Math.PI * c.r() * c.r();
    if (shape instanceof Square s) return s.side() * s.side();
    return 0;    // трикутник? який ще трикутник?
}
```

Ця задача розв'язується поліморфізмом: абстрактний метод `area()` у кожній фігурі, і забути трикутник неможливо. `instanceof` доречний, коли класи не ваші, коли тип справді невідомий (`Object` ззовні) або коли всередині `equals`. Є й третій шлях: закрита `sealed`-ієрархія з вичерпним `switch`. До нього ми якраз підходимо.

:::quiz
Що надрукує `Object o = "7"; if (o instanceof Integer n && n > 5) System.out.println("A"); else if (o instanceof String s && s.length() > 5) System.out.println("B"); else System.out.println("C");`?
- [ ] `A`
- [ ] `B`
- [x] `C`
- [ ] Програма впаде з `ClassCastException`
! Рядок `"7"` не є `Integer`, хоч і містить цифру, тож перша умова хибна вже на перевірці типу. Другий зразок збігається, але довжина рядка 1. Лишається `C`. Зіставлення зі зразком ніколи не кидає `ClassCastException`: воно або збігається, або ні.
:::

:::exercise Сума розсипаних чисел
Метод `sum` отримує `Object`, у якому може бути що завгодно, і повертає `long` за такими правилами:

- `Integer` або `Long` — саме число;
- `String`, який складається лише з цифр і не порожній, — число, записане в ньому;
- `Object[]` — сума для всіх елементів, які теж можуть бути масивами;
- решта, зокрема `null`, — нуль.

Перевірку рядка робіть через `text.matches("\\d+")`.

@hint Правила лягають на ланцюжок `if (value instanceof … name) return …;`.
@hint Для рядка додайте умову після `&&`: змінна зразка в ній уже видима.
@hint Для масиву пройдіться по елементах і викликайте `sum` рекурсивно.

```java starter
public class Main {
    static long sum(Object value) {
        return 0;   // TODO
    }

    public static void main(String[] args) {
        System.out.println(sum(5));
        System.out.println(sum("120"));
        System.out.println(sum("12 мавп"));
        Object[] box = {
            1, 2L, "30", null, 'x',
            new Object[] {400, "5000", new Object[] {60_000L}}
        };
        System.out.println(sum(box));
    }
}
```
```java solution
public class Main {
    static long sum(Object value) {
        if (value instanceof Integer number) return number;
        if (value instanceof Long number) return number;
        if (value instanceof String text && text.matches("\\d+")) {
            return Long.parseLong(text);
        }
        if (value instanceof Object[] items) {
            long total = 0;
            for (Object item : items) total += sum(item);
            return total;
        }
        return 0;
    }

    public static void main(String[] args) {
        System.out.println(sum(5));
        System.out.println(sum("120"));
        System.out.println(sum("12 мавп"));
        Object[] box = {
            1, 2L, "30", null, 'x',
            new Object[] {400, "5000", new Object[] {60_000L}}
        };
        System.out.println(sum(box));
    }
}
```
```output
5
120
0
65433
```
:::

## Підсумок

- `value instanceof String text` перевіряє тип, приводить і називає результат однією дією. Помилитися в приведенні стає неможливо.
- Змінна зразка видима там, де доведено, що зразок збігся: праворуч від `&&`, у тілі `if`, а після `if (!(…)) return;` — у всьому подальшому коді.
- `null` не збігається зі зразком типу.
- Перевірити параметр узагальненого типу під час виконання не можна; пишіть `List<?>`.
- У ланцюжку перевірок конкретніше має стояти перед загальнішим.

Ланцюжок `if … else if` із п'яти зразків працює, але виглядає, як старі сходи. Наступний урок замінить їх ліфтом: `switch`, який розуміє типи.
