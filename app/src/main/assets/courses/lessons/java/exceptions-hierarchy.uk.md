# Ієрархія: Throwable, Error, checked і unchecked

Ось метод із двома викликами. Обидва можуть закінчитися винятком: перший, якщо рядок не є числом, другий, якщо сон перервуть.

```java compile-fail
class Demo {
    static void pause(String text) {
        int millis = Integer.parseInt(text);
        Thread.sleep(millis);
    }
}
```

```text
error: unreported exception InterruptedException;
       must be caught or declared to be thrown
        Thread.sleep(millis);
                    ^
```

До `parseInt`, який падає щодня в тисячах програм, компілятор байдужий. А через `Thread.sleep`, що кидає виняток украй рідко, відмовляється збирати програму. Чому такі подвійні стандарти?

Відповідь захована в родинному дереві винятків. Від того, чий нащадок ваш виняток, залежить і те, чи втрутиться компілятор, і те, чи варто його ловити.

## Дерево

Кинути через `throw` можна не будь-що, а тільки об'єкт класу `Throwable` або його нащадка. Ось головні гілки:

```text
Object
└── Throwable
    ├── Error                             біда із середовищем
    │   ├── OutOfMemoryError
    │   └── StackOverflowError …
    └── Exception
        ├── IOException                   ┐
        ├── InterruptedException          │ перевірювані
        ├── …                             ┘
        └── RuntimeException              ┐
            ├── NullPointerException      │ неперевірювані
            ├── IllegalArgumentException  │
            └── …                         ┘
```

Насправді `OutOfMemoryError` і `StackOverflowError` сидять на поверх нижче, під `VirtualMachineError`, але для загальної картини це неважливо.

У `Throwable` зібрано все спільне: повідомлення (`getMessage()`), трасування (`getStackTrace()`), причина (`getCause()`), про яку буде окремий урок. Нащадки майже нічого не додають. Їхня головна цінність — сам *тип*: за ним обробник вирішує, чи це його справа.

Подивімося на родоводи кількох знайомих:

```java run
import java.io.FileNotFoundException;

public class Main {
    static void lineage(Throwable t) {
        StringBuilder line = new StringBuilder();
        Class<?> type = t.getClass();
        while (type != Object.class) {
            line.append(type.getSimpleName());
            type = type.getSuperclass();
            if (type != Object.class) line.append(" → ");
        }
        System.out.println(line);
    }

    public static void main(String[] args) {
        lineage(new NumberFormatException());
        lineage(new FileNotFoundException());
        lineage(new ArrayIndexOutOfBoundsException());
        lineage(new AssertionError());
    }
}
```
```output
NumberFormatException → IllegalArgumentException → RuntimeException → Exception → Throwable
FileNotFoundException → IOException → Exception → Throwable
ArrayIndexOutOfBoundsException → IndexOutOfBoundsException → RuntimeException → Exception → Throwable
AssertionError → Error → Throwable
```

У ланцюжках видно логіку. «Рядок не є числом» — окремий випадок «поганого аргументу». «Файл не знайдено» — окремий випадок «негаразди з вводом-виводом». Чим ближче до кореня, тим загальніше твердження. Це дає обробникові вибір: реагувати на точну проблему чи на цілу родину.

Останній рядок показує, що гілка `Error` не лише про хворобу самої JVM. `AssertionError` кидає код, який виявив, що порушено його власне базове припущення. Спільне в усіх `Error` інше: звичайна програма не повинна розраховувати, що оговтається після них.

## Два світи: перевірювані й неперевірювані

Тепер про подвійні стандарти. Усі винятки діляться на дві групи, і межа проходить просто по дереву:

- **Неперевірювані** (unchecked): `RuntimeException`, `Error` та всі їхні нащадки.
- **Перевірювані** (checked): *усе інше*, тобто `Exception` з рештою його нащадків і навіть сам `Throwable`.

Для перевірюваних діє правило «**обробити або оголосити**» (catch or declare). Якщо в методі може виникнути такий виняток, метод має або спіймати його, або чесно написати про нього в заголовку словом `throws`. Третього компілятор не дозволить.

У прикладі нам допоможе `Reader` — джерело тексту зі стандартної бібліотеки. Ним може бути файл, мережеве з'єднання або, як у нас, звичайний рядок (`StringReader`). Читання з нього оголошує перевірюваний `IOException`:

```java run
import java.io.*;

public class Main {
    // варіант 1: оголосити, хай вирішує той, хто викликав
    static String firstLine(Reader source) throws IOException {
        BufferedReader reader = new BufferedReader(source);
        return reader.readLine();
    }

    // варіант 2: обробити тут
    static String titleOrDefault(Reader source) {
        try {
            return firstLine(source);
        } catch (IOException e) {
            return "(без назви)";
        }
    }

    public static void main(String[] args) {
        System.out.println(titleOrDefault(new StringReader("Тигролови\n…")));

        Reader broken = new StringReader("Місто");
        try {
            broken.close();
        } catch (IOException e) {
            System.out.println("закрити не вдалося");
        }
        System.out.println(titleOrDefault(broken));   // уже закрито
    }
}
```
```output
Тигролови
(без назви)
```

Неперевірювані винятки можна кидати й не згадувати ніде. Саме тому `parseInt` компілятора не турбує: `NumberFormatException` — нащадок `RuntimeException`.

Перевіряє все це тільки **компілятор**. У JVM різниці між групами немає: у байткоді обидві літають однаково.

### Навіщо поділили

Задум був таким. Помилки бувають двох видів.

Перші — **зовнішні обставини**: файл видалили, мережа зникла, сервер відповів дурницею. Програма може бути написана бездоганно, а вони однаково стануться. Автор методу знає про них наперед і хоче, щоб той, хто метод викликає, *не зміг* про них забути. Звідси й обов'язкова обробка.

Другі — **помилки програміста**: вийшли за межі масиву, викликали метод на `null`, передали від'ємний вік. Від них не «відновлюються», їх *виправляють* у коді. Якби кожен доступ до масиву вимагав `try`, програму стало б неможливо читати.

> [!NOTE]
> Поділ важливий, але не ідеальний, і `NumberFormatException` — гарний приклад. Якщо число ввів користувач, то це зовнішня обставина, хоча виняток і неперевірюваний. Компілятор про нього не нагадає, тож пам'ятати маєте ви самі.

:::quiz
Клас оголошено як `class PaymentException extends Exception`. Метод кидає його й не згадує про це в заголовку. Що буде?
- [ ] Усе гаразд: власні винятки компілятор не перевіряє
- [ ] Програма скомпілюється, але виняток перетвориться на `RuntimeException`
- [x] Помилка компіляції: виняток перевірюваний, його треба обробити або оголосити
- [ ] Компілятор видасть попередження, а програма працюватиме
! Перевірюваність визначається місцем у дереві, а не тим, чий це клас. `PaymentException` успадковує `Exception` в обхід `RuntimeException`, отже він перевірюваний. Жодних перетворень JVM не робить.
:::

## Суперечка завдовжки в три десятиліття

Перевірювані винятки — одна з найсуперечливіших ідей Java. З відомих мов, що прийшли пізніше, її майже ніхто не повторив: C#, Kotlin, Scala обходяться без них. Чому?

Прихильники кажуть: сигнатура стає чесною. З заголовка `readLine() throws IOException` видно, що може піти не так, і не треба шукати це в документації.

Критики відповідають, що на практиці люди втомлюються й роблять гірше. Найгірше виглядає так:

```java
try {
    config.load();
} catch (IOException e) {
    // не може бути
}
```

Компілятор замовк, а помилка зникла безслідно. Інша біда — масштаб: якщо метод на дні великої системи почав кидати новий перевірюваний виняток, заголовки доводиться правити по всьому ланцюжку викликів. А коли в Java 8 з'явилися лямбди, виявилося, що стандартні функціональні інтерфейси на кшталт `Function` перевірюваних винятків не оголошують, і використати в них метод із `throws IOException` просто так не можна.

Сучасна практика десь посередині. Багато бібліотек, зокрема Spring, свідомо перейшли на неперевірювані винятки. Проте перевірювані лишаються розумним вибором, коли викликач *справді може* щось зробити: спробувати ще раз, показати повідомлення, взяти резервну копію. Як обирати для власних класів, поговоримо через один урок.

### Компілятор стежить і за catch

Правило працює і в зворотний бік. Ловити перевірюваний виняток, який узагалі не може виникнути, заборонено:

```java compile-fail
import java.io.IOException;

class Demo {
    static int add(int a, int b) {
        try {
            return a + b;
        } catch (IOException e) {
            return 0;
        }
    }
}
```

```text
error: exception IOException is never thrown
       in body of corresponding try statement
```

Це корисно: якщо метод перестав кидати `IOException`, компілятор укаже на всі обробники, що стали зайвими. Для `Exception` і `Throwable` зроблено виняток із правила (вибачте за каламбур): їх ловити можна завжди, бо серед їхніх нащадків є неперевірювані, а ті можуть виникнути де завгодно.

## Найпоширеніші знайомі

Ці винятки ви зустрінете першими. Майже за кожним стоїть типова причина, і знати її — це вже половина діагнозу.

| Виняток | Коли виникає | Що зазвичай сталося |
|---|---|---|
| `NullPointerException` | виклик методу чи поля на `null` | забули ініціалізувати поле або не перевірили результат `map.get(…)` |
| `ArrayIndexOutOfBoundsException` | індекс поза масивом | `<=` замість `<` у циклі |
| `StringIndexOutOfBoundsException` | те саме для рядка | `substring` на коротшому рядку, ніж чекали |
| `ClassCastException` | хибне приведення | сирий тип або забута перевірка `instanceof` |
| `NumberFormatException` | `Integer.parseInt("12 ")` | зайвий пробіл, порожній рядок, дріб замість цілого |
| `ArithmeticException` | ціле ділення на нуль | порожній набір даних при обчисленні середнього |
| `IllegalArgumentException` | метод не приймає значення | порушено умови, описані в документації |
| `IllegalStateException` | дія не на часі | скажімо, об'єкт уже закрито або ще не запущено |
| `UnsupportedOperationException` | дію не підтримано | зміна незмінної колекції, наприклад `List.of(1).add(2)` |
| `ConcurrentModificationException` | колекцію змінили під час обходу | видалення елементів прямо в циклі `for` |
| `IOException` | збій вводу-виводу | зник файл, розірвано з'єднання |
| `InterruptedException` | потік попросили зупинитися | про це — в розділі про потоки |

Два рядки з таблиці дивують новачків найбільше, тож відтворимо їх:

```java run
public class Main {
    public static void main(String[] args) {
        java.util.List<Integer> fixed = java.util.List.of(1, 2, 3);
        try {
            fixed.add(4);
        } catch (UnsupportedOperationException e) {
            System.out.println("цей список незмінний");
        }

        var numbers = new java.util.ArrayList<>(fixed);
        try {
            for (Integer n : numbers) {
                if (n == 1) numbers.remove(n);
            }
        } catch (java.util.ConcurrentModificationException e) {
            System.out.println("змінили під час обходу: " + numbers);
        }

        numbers.removeIf(n -> n == 2);     // а так можна
        System.out.println(numbers);
    }
}
```
```output
цей список незмінний
змінили під час обходу: [2, 3]
[3]
```

У другому випадку слово *concurrent* збиває з пантелику: потік тут один. Просто «закладка» циклу (ітератор) помітила, що книжку переписали без її відома, і відмовилася читати далі. Зверніть увагу, що саме видалення *відбулося*, а виняток з'явився на наступному кроці.

> [!TIP]
> Сучасна JVM у повідомленні `NullPointerException` називає, *що саме* було `null` (можливість з'явилася в Java 14, а з 15 її ввімкнено за замовчуванням): наприклад, `Cannot invoke "String.length()" because "this.name" is null`. Якщо в рядку кілька крапок поспіль, це економить багато часу. На Android текст інший (`Attempt to invoke virtual method … on a null object reference`), але метод, який намагалися викликати, він теж назве. Читайте повідомлення, а не тільки назву класу.

## Що ловити, а що ні

З дерева випливають прості правила.

**Error зазвичай не ловлять.** Пам'ять скінчилася, стек переповнився, класу не знайдено — це негаразди з самим середовищем, і в більшості програм розумної реакції на них немає. Винятки з цього правила існують, їм присвячено весь наступний розділ.

**RuntimeException — ознака помилки в коді.** Ловити `NullPointerException`, щоб програма «не падала», — як заклеїти лампочку «перевірте двигун». Виправляйте причину. Виняток із правила: неперевірювані, що насправді описують зовнішні дані, як-от `NumberFormatException` при введенні користувача.

**Ловіть найвужчий тип, з яким знаєте, що робити.** Обробник `catch (Exception e)` хапає все підряд, зокрема й те, про що ви не подумали:

```java run
public class Main {
    static String userName = null;    // забули заповнити

    static int port(String text) {
        try {
            System.out.println("читає " + userName.trim());
            return Integer.parseInt(text);
        } catch (Exception e) {
            return 8080;              // "мабуть, не число"
        }
    }

    public static void main(String[] args) {
        System.out.println(port("9000"));
    }
}
```
```output
8080
```

Рядок `"9000"` бездоганний, а порт однаково 8080. Справжню помилку, `NullPointerException` на `userName`, проковтнув обробник, розрахований на щось інше. З `catch (NumberFormatException e)` програма впала б одразу й показала точний рядок. Не довелося б годинами шукати, чому «налаштування не застосовуються».

Ловити `Exception` цілком усе ж доводиться, але в особливих місцях: на межах застосунку, де важливо, щоб збій однієї дії не поклав усю програму. Про них — урок «Обробники».

:::quiz
Програма читає вік із текстового поля й викликає `Integer.parseInt`. Як правильно повестися з `NumberFormatException`?
- [x] Спіймати саме його й попросити ввести число ще раз
- [ ] Не ловити: це `RuntimeException`, отже помилка програміста
- [ ] Спіймати `Exception`, щоб не пропустити нічого
- [ ] Оголосити `throws NumberFormatException` і більше нічого не робити
! Хибне введення — звичайна обставина, а не баг, і розумна реакція на неї є. Правило «RuntimeException не ловлять» — про помилки в коді. `catch (Exception e)` сховає й справжні баги, а `throws` для неперевірюваного винятку нічого не змінює: програма впаде.
:::

:::exercise Сортувальник винятків
Напишіть метод `kind`, який для будь-якого `Throwable` повертає одне з трьох слів:

- `error` — для `Error` та нащадків;
- `unchecked` — для `RuntimeException` та нащадків;
- `checked` — для всього іншого.

Програма друкує для кожного об'єкта ім'я класу, двокрапку й результат. Останній об'єкт у списку, `Throwable`, навмисно підступний: згадайте точне формулювання правила.

@hint Перевіряйте через `instanceof`, починаючи з `Error` і `RuntimeException`.
@hint Не порівнюйте імена класів: `NumberFormatException` треба впізнати за предком, а не за назвою.

```java starter
import java.io.*;

public class Main {
    static String kind(Throwable t) {
        return "?";   // TODO
    }

    public static void main(String[] args) {
        Throwable[] all = {
                new NumberFormatException(),
                new EOFException(),
                new AssertionError(),
                new InterruptedException(),
                new UncheckedIOException(new IOException()),
                new Throwable()
        };
        for (Throwable t : all) {
            System.out.println(t.getClass().getSimpleName() + ": " + kind(t));
        }
    }
}
```
```java solution
import java.io.*;

public class Main {
    static String kind(Throwable t) {
        if (t instanceof Error) return "error";
        if (t instanceof RuntimeException) return "unchecked";
        return "checked";
    }

    public static void main(String[] args) {
        Throwable[] all = {
                new NumberFormatException(),
                new EOFException(),
                new AssertionError(),
                new InterruptedException(),
                new UncheckedIOException(new IOException()),
                new Throwable()
        };
        for (Throwable t : all) {
            System.out.println(t.getClass().getSimpleName() + ": " + kind(t));
        }
    }
}
```
```output
NumberFormatException: unchecked
EOFException: checked
AssertionError: error
InterruptedException: checked
UncheckedIOException: unchecked
Throwable: checked
```
:::

## Підсумок

- Кидати можна лише `Throwable` та нащадків. Дві великі гілки — `Error` (біда із середовищем) і `Exception` (решта).
- Неперевірювані — це `RuntimeException`, `Error` і їхні нащадки. Усе інше, навіть сам `Throwable`, перевірюване.
- Перевірюваний виняток компілятор вимагає обробити або оголосити через `throws`. JVM про цей поділ не знає.
- Задум: перевірювані — для обставин, на які можна зреагувати, неперевірювані — для помилок у коді. На практиці межа розмита.
- Ловіть найвужчий тип. Надто широкий `catch` ховає справжні помилки.

Кілька разів ми вже писали `try` і `catch` ніби мимохідь. Тепер розберемо цю конструкцію докладно, разом із `finally`, що вміє неприємно здивувати.
