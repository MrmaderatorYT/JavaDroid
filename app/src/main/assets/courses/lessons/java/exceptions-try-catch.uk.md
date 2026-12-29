# try, catch, finally

Спробуйте вгадати, що надрукує ця програма. Не поспішайте, варіантів небагато: 1, 2 або помилка.

```java run
public class Main {
    @SuppressWarnings("finally")
    static int riddle() {
        try {
            throw new IllegalStateException("усе пропало");
        } catch (IllegalStateException e) {
            return 1;
        } finally {
            return 2;
        }
    }

    public static void main(String[] args) {
        System.out.println(riddle());
    }
}
```
```output
2
```

Метод уже сказав `return 1`, а повернулося 2. Якщо це здається несправедливим, ви на правильному шляху: так писати не слід, і наприкінці уроку буде зрозуміло чому. Але спершу пройдемо конструкцію від початку, щоб кожна її частина стала передбачуваною.

## Одна спроба, кілька обробників

Блок `try` охоплює дії, які можуть зірватися. За ним ідуть один або кілька `catch`, і кожен називає тип винятку, на який погоджується. JVM переглядає їх **згори вниз** і входить у *перший*, що підходить. Решту пропускають, навіть якщо вони теж підійшли б.

```java run
public class Main {
    static String describe(String[] args, int index) {
        try {
            String text = args[index];
            int divisor = Integer.parseInt(text);
            return "100 / " + divisor + " = " + 100 / divisor;
        } catch (NumberFormatException e) {
            return "це не число";
        } catch (ArithmeticException e) {
            return "на нуль не ділимо";
        } catch (RuntimeException e) {
            return "інше: " + e.getClass().getSimpleName();
        }
    }

    public static void main(String[] args) {
        String[] data = {"4", "нуль", "0"};
        for (int i = 0; i < 4; i++) {
            System.out.println(describe(data, i));
        }
    }
}
```
```output
100 / 4 = 25
це не число
на нуль не ділимо
інше: ArrayIndexOutOfBoundsException
```

«Підходить» означає «є цим типом або його нащадком», як в `instanceof`. Останній `catch (RuntimeException e)` прийняв би всі три помилки, та йому дісталася лише та, від якої відмовилися попередні. Тому обробники пишуть **від вузького до широкого**. А якщо переплутати?

```java compile-fail
import java.io.*;

class Demo {
    static int read(InputStream in) {
        try {
            return in.read();
        } catch (IOException e) {
            return -1;
        } catch (FileNotFoundException e) {
            return -2;
        }
    }
}
```

```text
error: exception FileNotFoundException has already been caught
```

`FileNotFoundException` — нащадок `IOException`, тож до другого обробника справа ніколи не дійде. Компілятор помічає мертвий код і не дає його залишити.

### Коли реакція однакова

Буває, що на різні винятки відповідь одна. Копіювати тіло не треба, типи з'єднують рискою `|`. Це **multi-catch**, він з'явився в Java 7:

```java run
import java.time.LocalDate;
import java.time.format.DateTimeParseException;

public class Main {
    static int daysInYear(String text) {
        try {
            int dash = text.indexOf('-');
            if (dash < 0) return LocalDate.of(
                    Integer.parseInt(text), 1, 1).lengthOfYear();
            return LocalDate.parse(text).lengthOfYear();
        } catch (NumberFormatException | DateTimeParseException e) {
            System.out.println("  не зрозумів: " + text);
            return 0;
        }
    }

    public static void main(String[] args) {
        System.out.println(daysInYear("2024"));
        System.out.println(daysInYear("2026-12-22"));
        System.out.println(daysInYear("торік"));
        System.out.println(daysInYear("22-12-2026"));
    }
}
```
```output
366
365
  не зрозумів: торік
0
  не зрозумів: 22-12-2026
0
```

Типи в multi-catch мають бути *непов'язаними*: `IOException | FileNotFoundException` не скомпілюється, бо друге вже входить у перше. А сама змінна `e` тут неявно `final`, присвоїти їй щось інше не можна. Її тип — найближчий спільний предок перелічених класів, тож доступні лише методи цього предка, а не власні методи кожного з них.

:::quiz
Після `try` стоять `catch (IllegalArgumentException e)` і `catch (NumberFormatException e)`, саме в такому порядку. Що буде?
- [ ] `NumberFormatException` потрапить у другий обробник, бо він точніший
- [ ] Виконаються обидва обробники, один за одним
- [ ] Програма скомпілюється, але другий обробник ніколи не спрацює
- [x] Програма не скомпілюється
! JVM бере перший підхожий обробник, а не найточніший, і `NumberFormatException` є нащадком `IllegalArgumentException`. Отже, другий був би недосяжним, і компілятор вважає це помилкою, а не просто попередженням.
:::

## Що видно всередині

Фігурні дужки `try` — звичайна область видимості. Змінна, оголошена всередині, ззовні не існує, зокрема в `catch` та `finally`:

```java
try {
    int count = Integer.parseInt(text);
} catch (NumberFormatException e) {
    System.out.println(count);   // помилка: count невідома
}
```

Це не примха. Якщо виняток виник у першому ж рядку, `count` могла й не з'явитися. Потрібна змінна після блоку — оголосіть її до нього.

Ще одне непорозуміння стосується самих обробників. `catch` захищає тільки свій `try`, а не сусідні `catch`. Якщо новий виняток виник *в обробнику*, сусід нижче його не зловить: він полетить назовні, до того, хто викликав метод. Цим часто користуються навмисно: зловили, записали в журнал, кинули далі тим самим `throw e;`.

> [!NOTE]
> Не робіть `try` на півсторінки. Що менше всередині рядків, то ясніше, *що саме* може зірватися. Великий блок із десятком дій і одним `catch` не дає змоги зрозуміти, до якої з них дійшла справа.

## finally: що б не сталося

Іноді дію треба виконати *за будь-якого* перебігу: сховати індикатор завантаження, відпустити замок, повернути лічильник на місце. Просто написати рядок після `try` мало: якщо виняток полетить далі, до нього не дійдуть. Для цього є блок `finally`.

Простежмо всі три можливі шляхи:

```java run
public class Main {
    static void step(String text) {
        System.out.println("початок " + text);
        try {
            int n = Integer.parseInt(text);
            System.out.println("  try: " + 10 / n);
        } catch (NumberFormatException e) {
            System.out.println("  catch");
        } finally {
            System.out.println("  finally");
        }
        System.out.println("  після");
    }

    public static void main(String[] args) {
        step("5");       // без винятку
        step("п'ять");   // виняток спіймано
        try {
            step("0");   // виняток не спіймано всередині
        } catch (ArithmeticException e) {
            System.out.println("main: ділення на нуль");
        }
    }
}
```
```output
початок 5
  try: 2
  finally
  після
початок п'ять
  catch
  finally
  після
початок 0
  finally
main: ділення на нуль
```

Третій випадок найцікавіший. Підхожого `catch` немає, виняток летить назовні, але *перед тим* як викинути кадр `step`, JVM виконує його `finally`. Рядок «після» вже не надрукувався. Тобто `finally` — це єдине місце в методі, повз яке не пройде ані звичайне завершення, ані виняток, ані `return`, ані `break`.

```text
          try ──────── без винятку ───────┐
           │                              │
        виняток                           ▼
           │                           finally ──▶ далі
     ┌─────┴──────┐                       ▲
     ▼            ▼                       │
  catch є ────────┼───────────────────────┘
               catch немає ──▶ finally ──▶ виняток
                                           летить вище
```

### Чи справді завжди

Майже. `finally` не виконається, якщо зникає сама JVM: викликали `System.exit`, систему вимкнули, процес убили ззовні.

```java run jvm
try {
    System.out.println("працюю");
    System.exit(0);
} finally {
    System.out.println("цього ніхто не побачить");
}
```
```output
працюю
```

Нескінченний цикл або дедлок усередині `try` теж не дадуть дійти до `finally`. На Android це важливо й з іншої причини: система може прибрати процес застосунку, щоб звільнити пам'ять, без жодного попередження для вашого коду. Тому не покладайте на `finally` збереження даних, втрата яких неприпустима. Зберігайте їх одразу.

:::quiz
У `try` стоїть `return compute();`, а у `finally` — `System.out.println("кінець");`. Метод `compute` друкує `рахую` й нормально завершується. Що виведе програма?
- [ ] Лише `рахую`: після `return` метод завершено
- [x] `рахую`, потім `кінець`
- [ ] `кінець`, потім `рахую`
- [ ] `рахую`, а `кінець` — тільки якщо `compute` кине виняток
! Спершу обчислюється вираз після `return`, його результат запам'ятовують. Потім, до справжнього виходу з методу, виконується `finally`. І лише після цього значення віддають тому, хто викликав.
:::

## Дві пастки finally

### return, що ковтає

Тепер зрозуміла загадка з початку уроку. `return 1` у `catch` запам'ятав значення 1 і пішов виконувати `finally`. А там стоїть *власний* `return 2`. Він починає нове завершення методу й скасовує попереднє, хоч яким воно було. Якби попереднім завершенням був виняток, зник би й він:

```java run
public class Main {
    @SuppressWarnings("finally")
    static boolean save(String data) {
        boolean ok = false;
        try {
            if (data == null) {
                throw new IllegalArgumentException("нема чого зберігати");
            }
            ok = true;
        } finally {
            return ok;      // виняток щойно зник
        }
    }

    static int counter() {
        int n = 1;
        try {
            return n;
        } finally {
            n = 100;        // запізно
        }
    }

    public static void main(String[] args) {
        System.out.println(save(null));
        System.out.println(counter());
    }
}
```
```output
false
1
```

Метод `save` не мав жодного `catch`, а `IllegalArgumentException` розчинився без сліду. Ось чому `return`, `break`, `continue` і `throw` у `finally` вважають помилкою. Компілятор попереджає про це з опцією `-Xlint:finally`: «finally clause cannot complete normally».

Метод `counter` показує протилежне. Простому присвоєнню змінити результат уже не вдалося: значення `n` скопіювали ще на `return n`. Але якби `n` була посиланням на список, а `finally` додав би до списку елемент, зміну було б видно: скопіювали посилання, а об'єкт той самий.

### Виняток, що затуляє інший

Якщо виняток виникне в самому `finally`, він витіснить той, що вже летів:

```java run
try {
    try {
        throw new IllegalStateException("диск заповнено");
    } finally {
        String name = null;
        System.out.println("прибираю...");
        name.length();     // помилка у прибиранні
    }
} catch (RuntimeException e) {
    System.out.println("дізналися про: " + e.getClass().getSimpleName());
}
```
```output
прибираю...
дізналися про: NullPointerException
```

Справжня причина, заповнений диск, утрачена. Ви шукатимете, чому `name` порожня, хоча біда зовсім в іншому. Тому в `finally` мають бути найпростіші дії, які не здатні зірватися. Для закриття ресурсів, де зірватися може будь-що, існує кращий інструмент — try-with-resources, і ми дійдемо до нього через урок.

> [!DEEP]
> У байткоді немає інструкції «finally». Компілятор просто **копіює** тіло блоку в кожне місце, звідки можна вийти: після `try`, після кожного `catch`, перед кожним `return`, а ще додає обробник для «будь-якого іншого винятку», який виконує копію й кидає виняток далі. У ранніх версіях Java замість копій була внутрішня підпрограма (інструкції `jsr` і `ret`), але вона ускладнювала перевірку байткоду, і від неї відмовилися.

## Порожній catch

Один із найдорожчих фрагментів, які можна написати на Java:

```java
try {
    saveDocument();
} catch (Exception e) {
}
```

Документ не зберігся, а програма поводиться так, ніби все гаразд. Користувач дізнається про це завтра, а ви — ніколи, бо слідів не лишилося. Якщо ви справді вирішили нічого не робити, напишіть, *чому*, і звузьте тип:

```java
try {
    cacheFile.close();
} catch (IOException e) {
    // кеш тимчасовий: якщо не закрився, його видалить система
}
```

Коментар змушує сформулювати причину. Часто саме під час цього стає видно, що причини немає.

Окремий випадок — `InterruptedException`. Він означає не збій, а прохання: «потоку, будь ласка, завершуйся». Порожній `catch` це прохання губить. Правильна реакція — оголосити `throws InterruptedException`, а коли це неможливо, повернути прапорець на місце:

```java
try {
    Thread.sleep(500);
} catch (InterruptedException e) {
    Thread.currentThread().interrupt();   // не губимо прохання
    return;
}
```

Чому саме так, розберемо в розділі про потоки.

:::quiz
Чому `return` усередині `finally` вважають помилкою?
- [ ] Компілятор забороняє його
- [ ] Він робить метод повільнішим
- [x] Він скасовує попереднє завершення методу, тож може непомітно знищити виняток
- [ ] Через нього блок `finally` виконується двічі
! Код компілюється, хоча з `-Xlint:finally` буде попередження. Справжня шкода в тому, що викликач не дізнається про виняток, який уже летів до нього, і отримає звичайне на вигляд значення.
:::

:::exercise Калькулятор ділення
Допишіть метод `calculate(String text)`. На вхід приходить рядок виду `a/b`. Метод повертає:

- частку, наприклад `5` для `10/2`;
- `не число`, якщо якась частина не є цілим числом;
- `ділення на нуль`, якщо `b` дорівнює нулю;
- текст винятку, якщо в рядку немає `/`. Для цього випадку метод `split` із заготовки кидає `IllegalArgumentException` з готовим повідомленням.

Хоч як завершиться обчислення, лічильник `attempts` має збільшитися на 1, причому рівно в одному місці програми.

@hint `NumberFormatException` — нащадок `IllegalArgumentException`. Подумайте про порядок обробників.
@hint Лічильник збільшуйте у `finally`. Повертати звідти нічого не треба.
@hint Повідомлення винятку дає `e.getMessage()`.

```java starter
public class Main {
    static int attempts = 0;

    static String[] split(String text) {
        int slash = text.indexOf('/');
        if (slash < 0) {
            throw new IllegalArgumentException("немає риски: " + text);
        }
        return new String[] {
                text.substring(0, slash), text.substring(slash + 1)};
    }

    static String calculate(String text) {
        String[] parts = split(text);
        int a = Integer.parseInt(parts[0]);
        int b = Integer.parseInt(parts[1]);
        return String.valueOf(a / b);    // TODO: try, catch, finally
    }

    public static void main(String[] args) {
        String[] inputs = {"10/2", "7/0", "сім/1", "42"};
        for (String input : inputs) {
            System.out.println(calculate(input));
        }
        System.out.println("спроб: " + attempts);
    }
}
```
```java solution
public class Main {
    static int attempts = 0;

    static String[] split(String text) {
        int slash = text.indexOf('/');
        if (slash < 0) {
            throw new IllegalArgumentException("немає риски: " + text);
        }
        return new String[] {
                text.substring(0, slash), text.substring(slash + 1)};
    }

    static String calculate(String text) {
        try {
            String[] parts = split(text);
            int a = Integer.parseInt(parts[0]);
            int b = Integer.parseInt(parts[1]);
            return String.valueOf(a / b);
        } catch (NumberFormatException e) {
            return "не число";
        } catch (IllegalArgumentException e) {
            return e.getMessage();
        } catch (ArithmeticException e) {
            return "ділення на нуль";
        } finally {
            attempts++;
        }
    }

    public static void main(String[] args) {
        String[] inputs = {"10/2", "7/0", "сім/1", "42"};
        for (String input : inputs) {
            System.out.println(calculate(input));
        }
        System.out.println("спроб: " + attempts);
    }
}
```
```output
5
ділення на нуль
не число
немає риски: 42
спроб: 4
```
:::

## Підсумок

- Обробники переглядають згори вниз, спрацьовує перший підхожий. Пишіть їх від вузького типу до широкого.
- Multi-catch `A | B` об'єднує непов'язані типи з однаковою реакцією.
- `finally` виконується за будь-якого виходу з блоку: звичайного, через `return` чи через виняток. Не виконається, лише якщо зникне сама JVM або `try` ніколи не скінчиться.
- `return` і `throw` у `finally` нищать виняток, який уже летів. Не робіть цього.
- Порожній `catch` — це помилка, яку ви вирішили не помічати.

Ловити навчилися. Далі — друга половина справи: як кидати винятки так, щоб тому, хто їх ловить, було з чим працювати.
