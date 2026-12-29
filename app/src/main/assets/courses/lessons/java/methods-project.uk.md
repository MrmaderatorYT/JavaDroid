# Проєкт: калькулятор виразів

Напишемо програму, яка отримує рядок `2 * (3 + 4) - 5` і відповідає 9. Звучить скромно, але тут сховано справжню інженерну задачу: комп'ютер має *зрозуміти* текст, а не лише прочитати. Так само починає роботу `javac`, коли бачить ваш код, і техніка в нього та сама.

Нових можливостей мови нам майже не треба. Рядки, методи, рекурсія та записи вже є, лишилося скласти їх разом. Рухатимемося маленькими кроками, і після кожного програма працюватиме.

## План

Перетворення тексту на відповідь зручно поділити на два етапи:

```text
"12 + 3*4"
     │
     ▼  токенізація: літери → слова
[12] [+] [3] [*] [4]
     │
     ▼  розбір: слова → структура → число
    24
```

Навіщо проміжний крок? Щоб розв'язувати одну проблему за раз. Перший етап думає про пробіли й про те, що `12` — це одне число, а не дві цифри. Другий уже не бачить символів, лише готові «слова», які називають **токенами** (token), і думає тільки про порядок дій. Поділ великої задачі на етапи, кожен зі своєю турботою, — мабуть, головна навичка програміста.

## Крок 1: токенізація

Ідемо рядком зліва направо. Пробіл пропускаємо. Побачивши цифру, забираємо все число до кінця. Знак дії чи дужка стають токеном самі по собі.

```java run
import java.util.ArrayList;
import java.util.List;

public class Main {
    static boolean isNumberPart(char c) {
        return c >= '0' && c <= '9' || c == '.';
    }

    static List<String> tokenize(String s) {
        List<String> tokens = new ArrayList<>();
        int i = 0;
        while (i < s.length()) {
            char c = s.charAt(i);
            if (Character.isWhitespace(c)) {
                i++;
            } else if (isNumberPart(c)) {
                int start = i;
                while (i < s.length() && isNumberPart(s.charAt(i))) i++;
                tokens.add(s.substring(start, i));
            } else {
                tokens.add(String.valueOf(c));
                i++;
            }
        }
        return tokens;
    }

    public static void main(String[] args) {
        System.out.println(tokenize("12 + 3*4"));
        System.out.println(tokenize("  2*(3.5 -1) "));
    }
}
```
```output
[12, +, 3, *, 4]
[2, *, (, 3.5, -, 1, )]
```

`List<String>` — список рядків, що росте сам: `add` дописує елемент, `get(i)` повертає за номером, `size()` каже, скільки їх. Наперед ми не знаємо кількості токенів, тож масив був би незручним.

Чому не `split(" ")`? Бо люди пишуть `3*4` без пробілів. Перевіряємо і вивід: другий рядок навмисно з зайвими пробілами й дужками.

## Крок 2: наївне обчислення

Найпростіша думка: беремо перше число, а далі по черзі «знак, число» і відразу рахуємо. Токени поки розділимо пробілами, щоб приклад був коротшим:

```java run
public class Main {
    static double naive(String[] t) {
        double value = Double.parseDouble(t[0]);
        for (int i = 1; i < t.length; i += 2) {
            double next = Double.parseDouble(t[i + 1]);
            switch (t[i]) {
                case "+" -> value += next;
                case "-" -> value -= next;
                case "*" -> value *= next;
                case "/" -> value /= next;
            }
        }
        return value;
    }

    public static void main(String[] args) {
        System.out.println(naive("10 - 4 - 3".split(" ")));
        System.out.println(naive("2 + 3 * 4".split(" ")));
    }
}
```
```output
3.0
20.0
```

Перша відповідь правильна, друга ні: `2 + 3 * 4` дорівнює 14. Програма поспішила додати, не дочекавшись множення. Можна спробувати латати: зробити два проходи, спершу множення, потім додавання. З пріоритетами це ще вийде, але дужки з їхньою необмеженою вкладеністю таку схему поховають. Потрібен опис того, **як вирази влаштовані**.

## Крок 3: граматика

Придивімося до `2 + 3 * 4 - 5 / 6`. На верхньому рівні це *сума* кількох шматків: `2`, `3 * 4`, `5 / 6`. Кожен шматок є *добутком* одного чи кількох чисел. Запишемо це правилами:

```text
вираз    =  доданок  { ("+" | "-") доданок }
доданок  =  множник  { ("*" | "/") множник }
множник  =  число
```

Фігурні дужки означають «нуль або більше разів», риска — «або». Такий набір правил називають **граматикою**. Читайте перше: «вираз — це доданок, після якого скільки завгодно разів ідуть плюс або мінус і ще один доданок».

Пріоритет операцій ніде не згадано словом, але він у самій структурі: множення лежить *глибше*, тому виконається раніше. Щоб почати додавати, треба мати готовий доданок, а отже, усі множення в ньому вже зроблено.

А тепер найкраще. Кожне правило перетворюється на метод **майже дослівно**: згадка іншого правила стає викликом методу, фігурні дужки — циклом. Цей спосіб зветься **рекурсивним спуском** (recursive descent).

```java run
public class Main {
    static String[] tokens;
    static int pos;                     // який токен читаємо

    static boolean accept(String expected) {
        if (pos < tokens.length && tokens[pos].equals(expected)) {
            pos++;
            return true;
        }
        return false;
    }

    static double expression() {
        double value = term();
        while (true) {
            if (accept("+")) value += term();
            else if (accept("-")) value -= term();
            else return value;
        }
    }

    static double term() {
        double value = factor();
        while (true) {
            if (accept("*")) value *= factor();
            else if (accept("/")) value /= factor();
            else return value;
        }
    }

    static double factor() {
        return Double.parseDouble(tokens[pos++]);
    }

    static double calculate(String text) {
        tokens = text.split(" ");
        pos = 0;
        return expression();
    }

    public static void main(String[] args) {
        System.out.println(calculate("2 + 3 * 4"));
        System.out.println(calculate("10 - 4 - 3"));
        System.out.println(calculate("2 * 3 + 8 / 4 / 2"));
    }
}
```
```output
14.0
3.0
7.0
```

Уся механіка тримається на методі `accept`: «якщо зараз стоїть такий токен, проковтни його і скажи `true`; якщо ні, нічого не чіпай». Змінні `tokens` та `pos` винесено в статичні поля, бо всі методи читають ту саму стрічку. У справжній програмі ми сховали б їх в об'єкт, і в розділі про класи ви зрозумієте навіщо.

Простежмо за `2 + 3 * 4`:

```text
expression
├─ term → factor → 2        наступний "+": term повертає 2
├─ accept("+")
└─ term
   ├─ factor → 3
   ├─ accept("*")
   └─ factor → 4            term повертає 12
   2 + 12 = 14
```

Метод `term` не віддав трійку, поки не перевірив, чи немає за нею множення. Ось і весь пріоритет.

:::quiz
Хтось переписав правило так: `вираз = доданок [ "-" вираз ]`, тобто праворуч від мінуса знову викликає `expression()`. Чому дорівнюватиме `10 - 4 - 3`?
- [ ] 3, результат не залежить від форми запису
- [x] 9
- [ ] 17
- [ ] Рекурсія не закінчиться
! Тепер вираз читається як 10 − (4 − 3) = 9: права частина обчислюється першою. Віднімання треба групувати зліва, і саме це робить цикл у нашому `expression`. Рекурсія закінчиться, бо кожен виклик забирає принаймні один токен.
:::

> [!WARNING]
> Є формально правильний запис «вираз = вираз "-" доданок». Перетворений на код дослівно, він дає метод, який першою ж дією викликає сам себе, не прочитавши жодного токена. Це рекурсія без просування до базового випадку, і закінчиться вона `StackOverflowError`. Таку граматику звуть ліворекурсивною, і її замінюють циклом, як у нас.

## Крок 4: дужки та унарний мінус

Що може стояти на місці числа? Вираз у дужках. А ще мінус перед чимось: `-5`, `-(2 + 3)`, навіть `--5`. Міняється одне правило:

```text
множник  =  число
         |  "(" вираз ")"
         |  "-" множник
```

Подивіться, що сталося: `вираз` містить `доданок`, той — `множник`, а `множник` знову `вираз`. Коло замкнулося, і саме завдяки цьому дужки можна вкладати як завгодно глибоко. У коді це три випадки в методі `factor`. Заразом під'єднаймо токенізатор із першого кроку, щоб пробіли перестали мати значення. Методи `expression` і `term` лишилися такими, як були:

```java run
import java.util.ArrayList;
import java.util.List;

public class Main {
    static List<String> tokens;
    static int pos;

    static boolean isNumberPart(char c) {
        return c >= '0' && c <= '9' || c == '.';
    }

    static List<String> tokenize(String s) {
        List<String> result = new ArrayList<>();
        int i = 0;
        while (i < s.length()) {
            char c = s.charAt(i);
            if (Character.isWhitespace(c)) {
                i++;
            } else if (isNumberPart(c)) {
                int start = i;
                while (i < s.length() && isNumberPart(s.charAt(i))) i++;
                result.add(s.substring(start, i));
            } else {
                result.add(String.valueOf(c));
                i++;
            }
        }
        return result;
    }

    static boolean accept(String expected) {
        if (pos < tokens.size() && tokens.get(pos).equals(expected)) {
            pos++;
            return true;
        }
        return false;
    }

    static double expression() {
        double value = term();
        while (true) {
            if (accept("+")) value += term();
            else if (accept("-")) value -= term();
            else return value;
        }
    }

    static double term() {
        double value = factor();
        while (true) {
            if (accept("*")) value *= factor();
            else if (accept("/")) value /= factor();
            else return value;
        }
    }

    static double factor() {
        if (accept("-")) return -factor();
        if (accept("(")) {
            double value = expression();    // спочатку, але всередині дужок
            accept(")");
            return value;
        }
        return Double.parseDouble(tokens.get(pos++));
    }

    static double calculate(String text) {
        tokens = tokenize(text);
        pos = 0;
        return expression();
    }

    public static void main(String[] args) {
        System.out.println(calculate("2*(3 + 4) - 5"));
        System.out.println(calculate("-(1.5 + 2.5) / 2"));
        System.out.println(calculate("((3)) - -2"));
        System.out.println(calculate("2 * (3 + 4"));    // забули дужку
    }
}
```
```output
9.0
-2.0
5.0
14.0
```

Як метод відрізняє мінус-віднімання від мінуса-знака? Ніяк, і це не потрібно. Віднімання перевіряє `expression` після готового доданка, а унарний мінус перевіряє `factor`, коли чекає на *початок* нового значення. У виразі `3 - -2` перший мінус забере один метод, другий — інший. Місце в граматиці визначає сенс.

## Крок 5: зрозумілі помилки

Останній рядок попереднього прикладу насторожує: на `2 * (3 + 4` без закривальної дужки програма спокійно відповіла 14. А на `2 + + 3` впаде зі скаргою десь із надр `parseDouble`. Користувач припускається помилок постійно, тож хороший розбирач відрізняється від поганого передусім тим, що він каже *в разі помилки*. Нам потрібно знати:

- що пішло не так;
- **де саме** в тексті.

Для другого кожен токен має пам'ятати свою позицію. Знадобиться запис: `record Token(String text, int at) {}`. А ще додамо в кінець списку порожній токен, «вартового». Тоді `tokens.get(pos)` ніколи не вийде за межі, і окремі перевірки кінця не потрібні.

Щоб повідомити про помилку з глибини рекурсії, скористаємося **винятком**: `throw` миттєво перериває всі незавершені методи, а `catch` у `main` ловить його й друкує повідомлення. Докладно про це буде цілий розділ, тут вистачить цих двох слів. Ось програма цілком:

```java run jvm
import java.util.ArrayList;
import java.util.List;

public class Main {
    record Token(String text, int at) {}

    static String source;
    static List<Token> tokens;
    static int pos;

    // ── Помилки ──────────────────────────────────────────

    static IllegalArgumentException error(String what, int at) {
        return new IllegalArgumentException(
                source + "\n" + " ".repeat(at) + "^ " + what);
    }

    // ── Токенізація ──────────────────────────────────────

    static boolean isNumberPart(char c) {
        return c >= '0' && c <= '9' || c == '.';
    }

    static List<Token> tokenize(String s) {
        List<Token> result = new ArrayList<>();
        int i = 0;
        while (i < s.length()) {
            char c = s.charAt(i);
            if (Character.isWhitespace(c)) {
                i++;
            } else if (isNumberPart(c)) {
                int start = i;
                while (i < s.length() && isNumberPart(s.charAt(i))) i++;
                result.add(new Token(s.substring(start, i), start));
            } else if ("+-*/()".indexOf(c) >= 0) {
                result.add(new Token(String.valueOf(c), i));
                i++;
            } else {
                throw error("незнайомий символ", i);
            }
        }
        result.add(new Token("", s.length()));      // вартовий
        return result;
    }

    // ── Розбір ───────────────────────────────────────────

    static boolean accept(String expected) {
        if (!tokens.get(pos).text().equals(expected)) return false;
        pos++;
        return true;
    }

    static double expression() {
        double value = term();
        while (true) {
            if (accept("+")) value += term();
            else if (accept("-")) value -= term();
            else return value;
        }
    }

    static double term() {
        double value = factor();
        while (true) {
            int at = tokens.get(pos).at();
            if (accept("*")) {
                value *= factor();
            } else if (accept("/")) {
                double divisor = factor();
                if (divisor == 0) throw error("ділення на нуль", at);
                value /= divisor;
            } else {
                return value;
            }
        }
    }

    static double factor() {
        if (accept("-")) return -factor();
        if (accept("(")) {
            double value = expression();
            if (!accept(")")) throw error("бракує )", tokens.get(pos).at());
            return value;
        }
        return number();
    }

    static double number() {
        Token t = tokens.get(pos);
        if (!t.text().matches("\\d+(\\.\\d+)?")) {
            throw error("тут має бути число", t.at());
        }
        pos++;
        return Double.parseDouble(t.text());
    }

    static double calculate(String text) {
        source = text;
        tokens = tokenize(text);
        pos = 0;
        double value = expression();
        if (pos < tokens.size() - 1) {
            throw error("зайве після виразу", tokens.get(pos).at());
        }
        return value;
    }

    public static void main(String[] args) {
        String[] inputs = {
            "2 * (3 + 4) - 5", "-(1.5 + 2.5) / 2", "3 - -2",
            "2 * (3 + 4", "2 + * 3", "7 $ 2", "1 / (2 - 2)", "2 (3)",
        };
        for (String input : inputs) {
            try {
                System.out.println(input + " = " + calculate(input));
            } catch (IllegalArgumentException e) {
                System.out.println(e.getMessage());
            }
        }
    }
}
```
```output
2 * (3 + 4) - 5 = 9.0
-(1.5 + 2.5) / 2 = -2.0
3 - -2 = 5.0
2 * (3 + 4
          ^ бракує )
2 + * 3
    ^ тут має бути число
7 $ 2
  ^ незнайомий символ
1 / (2 - 2)
  ^ ділення на нуль
2 (3)
  ^ зайве після виразу
```

Сто з гаком рядків, жодного складного. Зверніть увагу на кілька рішень.

**Перевірка кінця.** Без неї рядок `2 (3)` мовчки дав би 2: `expression` прочитав усе, що зумів, і зупинився. Кожен розбирач мусить наприкінці запитати: а чи все прочитано?

**Перевірка числа.** Токенізатор збирає цифри та крапки разом, тож `1.2.3` теж стане токеном. Регулярний вираз у `number` пропустить лише правильний запис. Він же відхилить і порожній токен-вартовий, тому `2 +` дасть зрозуміле «тут має бути число» з позначкою в кінці рядка.

**Ділення на нуль.** Для `double` воно винятком не є, вийшла б `Infinity`. Для калькулятора така відповідь формально можлива, але людині краще сказати прямо.

:::quiz
Що станеться, якщо в методі `calculate` прибрати рядок `pos = 0;`?
- [ ] Нічого: `pos` скидається під час кожного виклику `accept`
- [ ] Програма не скомпілюється, бо змінній не дали значення
- [x] Перший вираз порахується правильно, а далі розбір почнеться не з початку
- [ ] Кожен вираз дасть `StackOverflowError`
! Статичне поле живе, доки завантажено клас, а не доки працює метод. На початку воно дорівнює нулю, тож перший виклик вдалий, але після нього в `pos` лишається стара позиція. Це типова біда спільного стану, і саме тому такі змінні варто ховати в об'єкт, створений для одного обчислення.
:::

> [!DEEP]
> Скільки кадрів стоїть на стеку, коли ми всередині дужок? На кожен рівень вкладеності припадає три: `expression`, `term`, `factor`. Сотня дужок — це триста кадрів, дрібниця. Але рядок із сотні тисяч символів `(`, надісланий зумисно, закінчиться `StackOverflowError`. Тому розбирачі, що приймають чужі дані, обмежують глибину. Наш зміг би робити це лічильником у `factor`.

## Куди рости

Наш калькулятор обчислює відповідь одразу під час розбору. Справжні компілятори натомість будують **дерево** виразу, а вже потім обходять його: можна обчислити, спростити, надрукувати чи перетворити на байткод. Ми зробимо так у розділі про алгебраїчні типи й зіставлення зі зразком. А якби `expression` замість додавання дописував у список `add`, ви отримали б програму для стекової машини з попереднього уроку.

:::exercise Степінь
Додайте до калькулятора операцію `^`. Вимоги:

- вона сильніша за множення: `2 * 3 ^ 2` дорівнює 18;
- вона групується **справа**: `2 ^ 3 ^ 2` — це 2 ^ (3 ^ 2) = 512, а не 64;
- вона сильніша за унарний мінус ліворуч: `-2 ^ 2` дорівнює −4, як заведено в математиці;
- показник може мати мінус: `2 ^ -1` дорівнює 0.5.

Допоможе така граматика:

`множник = "-" множник | степінь`

`степінь = основа [ "^" множник ]`

`основа = число | "(" вираз ")"`

Токенізатор уже знає символ `^`. Допишіть метод `power`.

@hint Квадратні дужки означають «нуль або один раз», тож замість циклу потрібен звичайний `if`.
@hint Праворуч від `^` викликається `factor()`, а не `base()`. Саме це дає і групування справа, і мінус у показнику.
@hint Сам степінь рахує `Math.pow(value, exponent)`.

```java starter
import java.util.ArrayList;
import java.util.List;

public class Main {
    static List<String> tokens;
    static int pos;

    static List<String> tokenize(String s) {
        List<String> result = new ArrayList<>();
        int i = 0;
        while (i < s.length()) {
            int start = i;
            while (i < s.length() && "0123456789.".indexOf(s.charAt(i)) >= 0) i++;
            if (i > start) {
                result.add(s.substring(start, i));
            } else {
                if (s.charAt(i) != ' ') result.add(s.substring(i, i + 1));
                i++;
            }
        }
        result.add("");
        return result;
    }

    static boolean accept(String expected) {
        if (!tokens.get(pos).equals(expected)) return false;
        pos++;
        return true;
    }

    static double expression() {
        double value = term();
        while (true) {
            if (accept("+")) value += term();
            else if (accept("-")) value -= term();
            else return value;
        }
    }

    static double term() {
        double value = factor();
        while (true) {
            if (accept("*")) value *= factor();
            else if (accept("/")) value /= factor();
            else return value;
        }
    }

    static double factor() {
        if (accept("-")) return -factor();
        return power();
    }

    static double power() {
        return base();      // TODO: а якщо далі стоїть ^ ?
    }

    static double base() {
        if (accept("(")) {
            double value = expression();
            accept(")");
            return value;
        }
        return Double.parseDouble(tokens.get(pos++));
    }

    public static void main(String[] args) {
        String[] inputs = {"2 * 3 ^ 2", "2 ^ 3 ^ 2", "-2 ^ 2",
                "2 ^ -1", "(1 + 2) ^ 2 - 1"};
        for (String input : inputs) {
            tokens = tokenize(input);
            pos = 0;
            System.out.println(input + " = " + expression());
        }
    }
}
```
```java solution
import java.util.ArrayList;
import java.util.List;

public class Main {
    static List<String> tokens;
    static int pos;

    static List<String> tokenize(String s) {
        List<String> result = new ArrayList<>();
        int i = 0;
        while (i < s.length()) {
            int start = i;
            while (i < s.length() && "0123456789.".indexOf(s.charAt(i)) >= 0) i++;
            if (i > start) {
                result.add(s.substring(start, i));
            } else {
                if (s.charAt(i) != ' ') result.add(s.substring(i, i + 1));
                i++;
            }
        }
        result.add("");
        return result;
    }

    static boolean accept(String expected) {
        if (!tokens.get(pos).equals(expected)) return false;
        pos++;
        return true;
    }

    static double expression() {
        double value = term();
        while (true) {
            if (accept("+")) value += term();
            else if (accept("-")) value -= term();
            else return value;
        }
    }

    static double term() {
        double value = factor();
        while (true) {
            if (accept("*")) value *= factor();
            else if (accept("/")) value /= factor();
            else return value;
        }
    }

    static double factor() {
        if (accept("-")) return -factor();
        return power();
    }

    static double power() {
        double value = base();
        if (accept("^")) {
            double exponent = factor();
            return Math.pow(value, exponent);
        }
        return value;
    }

    static double base() {
        if (accept("(")) {
            double value = expression();
            accept(")");
            return value;
        }
        return Double.parseDouble(tokens.get(pos++));
    }

    public static void main(String[] args) {
        String[] inputs = {"2 * 3 ^ 2", "2 ^ 3 ^ 2", "-2 ^ 2",
                "2 ^ -1", "(1 + 2) ^ 2 - 1"};
        for (String input : inputs) {
            tokens = tokenize(input);
            pos = 0;
            System.out.println(input + " = " + expression());
        }
    }
}
```
```output
2 * 3 ^ 2 = 18.0
2 ^ 3 ^ 2 = 512.0
-2 ^ 2 = -4.0
2 ^ -1 = 0.5
(1 + 2) ^ 2 - 1 = 8.0
```
:::

> [!TIP]
> Хочете більше? Додайте остачу `%` поруч із множенням, сталу `pi` чи функцію `sqrt( … )`. Щоразу дійте однаково: спершу допишіть правило граматики на папері, а вже потім перекладіть його на код.

## Підсумок

- Текст розбирають поетапно: символи стають токенами, токени — структурою.
- Граматика описує вираз правилами. Чим вищий пріоритет операції, тим глибше її правило.
- Рекурсивний спуск перекладає кожне правило в метод: повторення — у цикл, вкладеність — у рекурсію.
- Цикл групує операції зліва, рекурсія праворуч — справа. Для віднімання і степеня це дає різні, але правильні відповіді.
- Хороше повідомлення про помилку каже, що саме не так і де. Закладайте позиції в токени від самого початку.

Єдине, що псує картину, — спільні статичні поля `tokens` і `pos`, які треба не забути скинути. Їм явно бракує власного дому, де дані й методи жили б разом. Такий дім зветься об'єктом, і з нього починається наступний розділ.
