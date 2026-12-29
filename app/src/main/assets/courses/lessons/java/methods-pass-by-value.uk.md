# Передача за значенням: головний міф Java

Спитайте знайомих програмістів, як Java передає аргументи в методи, і багато хто відповість: «примітиви за значенням, а об'єкти за посиланням». Це класична хибна відповідь на співбесідах. Звучить вона переконливо, бо ніби пояснює такий код:

```java run
public class Main {
    static void change(int x) {
        x = 100;
    }

    static void change(int[] a) {
        a[0] = 100;
    }

    public static void main(String[] args) {
        int number = 1;
        change(number);
        System.out.println(number);

        int[] array = {1, 2, 3};
        change(array);
        System.out.println(array[0]);
    }
}
```
```output
1
100
```

Число не змінилося, а масив змінився. Здається, правила справді два. Але правило одне, і другого в мові немає: **Java завжди передає копію значення**. Уся хитрість у тому, *що* є значенням змінної.

## Що лежить у змінній

Згадаймо урок про масиви. Змінна типу `int` містить саме число. Змінна типу `int[]` чи `String` містить не об'єкт, а **посилання** на нього, щось на зразок адреси. Під час виклику методу JVM копіює вміст змінної в параметр. Для числа це копія числа. Для масиву це копія адреси.

Уявіть, що друг просить ключ від вашої дачі. Ви робите **дублікат** і віддаєте. Друг може викинути свій ключ, вашому від того нічого не буде. Але якщо він тим дублікатом відчинить двері й перефарбує стіни, ви побачите нові стіни, бо дача одна.

Так і тут. Подивімося на пам'ять у мить, коли `change(array)` щойно почав виконуватися. Змінні кожного методу лежать в окремій ділянці, **кадрі стеку** (stack frame), а масив — у спільній **купі** (heap):

```text
 стек                                 купа
┌───────────────────┐
│ change            │
│   a      = ● ─────┼──────────┐
├───────────────────┤          ▼
│ main              │      ┌───┬───┬───┐
│   array  = ● ─────┼─────▶│ 1 │ 2 │ 3 │
│   number = 1      │      └───┴───┴───┘
└───────────────────┘
```

Стрілок дві, масив один. Команда `a[0] = 100` каже: «піди за стрілкою і поміняй там перше число». Після завершення методу його кадр зникає разом зі змінною `a`, а змінене число лишається.

## Вирішальний експеримент

Якби об'єкти передавалися за посиланням, параметр був би *іншим іменем тієї самої змінної*. Тоді присвоєння параметру нового об'єкта змінило б і змінну в `main`. Перевірмо:

```java run
import java.util.Arrays;

public class Main {
    static void replace(int[] a) {
        a = new int[]{7, 8, 9};
        a[0] = 100;
        System.out.println("усередині: " + Arrays.toString(a));
    }

    public static void main(String[] args) {
        int[] array = {1, 2, 3};
        replace(array);
        System.out.println("зовні:     " + Arrays.toString(array));
    }
}
```
```output
усередині: [100, 8, 9]
зовні:     [1, 2, 3]
```

Зовні нічого не змінилося. Рядок `a = new int[]{…}` перевів на новий масив лише локальну копію посилання. Стрілка в `main` далі показує туди, куди й показувала:

```text
 стек                                 купа
┌───────────────────┐
│ replace           │      ┌─────┬───┬───┐
│   a      = ● ─────┼─────▶│ 100 │ 8 │ 9 │
├───────────────────┤      └─────┴───┴───┘
│ main              │      ┌───┬───┬───┐
│   array  = ● ─────┼─────▶│ 1 │ 2 │ 3 │
└───────────────────┘      └───┴───┴───┘
```

Запам'ятайте цю пару, у ній уся суть:

- `a[0] = …` або `user.name = …` — іде **за** посиланням і змінює спільний об'єкт. Зовні видно.
- `a = …` — змінює **саму змінну**, тобто копію. Зовні не видно ніколи.

> [!NOTE]
> У C++ справжня передача за посиланням існує: параметр оголошують як `int& x`, і присвоєння `x = 100` змінює змінну того, хто викликав. У Java такого механізму немає для жодного типу. Плутанина виникла через слово: Java називає *посиланням* значення, яке зберігається у змінній, а «передача за посиланням» — це назва зовсім іншого способу передавання.

:::quiz
Що надрукує програма, якщо метод такий: `static void f(StringBuilder sb) { sb.append("B"); sb = new StringBuilder("C"); sb.append("D"); }`, а в `main` стоїть `StringBuilder s = new StringBuilder("A"); f(s); System.out.println(s);`?
- [ ] `A`
- [x] `AB`
- [ ] `CD`
- [ ] `ABD`
! Перший `append` пішов за посиланням і змінив спільний об'єкт. Далі `sb` перевели на новий об'єкт, про який `main` нічого не знає, тож `D` дописалося туди. `CD` ми побачили б лише за справжньої передачі за посиланням.
:::

## Чому не працює swap

Звідси відома задача: написати метод, який міняє дві змінні місцями. Наївна спроба приречена, а от із елементами масиву все вдається:

```java run
public class Main {
    static void swap(int x, int y) {
        int tmp = x;
        x = y;
        y = tmp;
    }

    static void swap(int[] a, int i, int j) {
        int tmp = a[i];
        a[i] = a[j];
        a[j] = tmp;
    }

    public static void main(String[] args) {
        int p = 1;
        int q = 2;
        swap(p, q);
        System.out.println(p + " " + q);

        int[] pair = {1, 2};
        swap(pair, 0, 1);
        System.out.println(pair[0] + " " + pair[1]);
    }
}
```
```output
1 2
2 1
```

Перший метод сумлінно поміняв місцями *свої* `x` та `y`, які зникли разом із кадром. З рядками чи іншими об'єктами було б те саме: помінялися б копії посилань. Метод у Java не має способу дотягнутися до локальних змінних того, хто його викликав. Це навіть приємно: прочитавши `swap(p, q)`, ви точно знаєте, що `p` та `q` вціліли.

### А як же рядки?

Рядок — об'єкт, але зміни рядка зовні ніколи не видно. Не через особливе правило передачі, а тому що рядок незмінний: єдине, що метод може зробити, — це перевести свою копію на новий об'єкт.

```java run
public class Main {
    static void addMark(String s) {
        s = s + "!";
    }

    static void addMark(StringBuilder sb) {
        sb.append("!");
    }

    public static void main(String[] args) {
        String text = "привіт";
        addMark(text);
        System.out.println(text);

        StringBuilder builder = new StringBuilder("привіт");
        addMark(builder);
        System.out.println(builder);
    }
}
```
```output
привіт
привіт!
```

Оператор `=` проти виклику методу, що змінює об'єкт, — знову та сама пара. Обгортки на зразок `Integer` теж незмінні й поводяться, як рядки.

## Небезпека спільного об'єкта

Передавши масив, ви передаєте право його змінювати. Помилка нижче невидима ні в `main`, ні в методі окремо, лише разом:

```java run
import java.util.Arrays;

public class Main {
    static int[] topThree(int[] scores) {
        Arrays.sort(scores);
        int n = scores.length;
        return new int[]{scores[n - 1], scores[n - 2], scores[n - 3]};
    }

    public static void main(String[] args) {
        String[] names = {"Ада", "Лесь", "Марко", "Ніна"};
        int[] scores = {70, 95, 60, 88};
        System.out.println("Найкращі: " + Arrays.toString(topThree(scores)));
        for (int i = 0; i < names.length; i++) {
            System.out.println(names[i] + ": " + scores[i]);
        }
    }
}
```
```output
Найкращі: [95, 88, 70]
Ада: 60
Лесь: 70
Марко: 88
Ніна: 95
```

Три найкращі бали правильні, але після сортування бали перестали відповідати іменам. Ада, яка мала 70, раптом отримала 60. Метод мав би сортувати копію: `int[] sorted = scores.clone()`. Такий прийом зветься **захисною копією** (defensive copy), і він потрібен в обидва боки: копіюйте те, що змінюватимете, і не віддавайте назовні масив, від якого залежите самі.

> [!WARNING]
> Ключове слово `final` перед параметром від цього не рятує. `static void f(final int[] a)` забороняє лише присвоєння `a = …`, а `a[0] = 100` компілятор спокійно пропустить. `final` робить незмінною змінну, а не об'єкт, на який вона вказує.

:::quiz
Метод оголошено як `static void reset(final int[] data)`. Який рядок у його тілі **не** скомпілюється?
- [ ] `data[0] = 0;`
- [ ] `Arrays.fill(data, 0);`
- [ ] `int[] other = data; other[0] = 0;`
- [x] `data = new int[data.length];`
! `final` фіксує вміст самої змінної, тобто посилання, тож заборонене тільки присвоєння `data`. Усі інші рядки змінюють об'єкт за посиланням, і `final` на них не впливає.
:::

## Як повернути кілька значень

У мовах із передачею за посиланням метод інколи «повертає» друге значення через параметр. У Java це не вийде, а `return` віддає рівно одне. Що ж робити, коли потрібні й мінімум, і максимум?

Найпростіше — повернути масив. Але погляньте, як це читається:

```java
int[] r = minMax(data);
System.out.println(r[1] - r[0]);   // а що було під індексом 0?
```

Компілятор не підкаже, якщо ви переплутаєте індекси, і всі значення мусять мати один тип. Краще дати частинам **імена**. З Java 16 для цього є **запис** (record): крихітний тип, який описують одним рядком.

```java run
public class Main {
    record Stats(int min, int max, double average) {}

    static Stats analyse(int[] data) {
        int min = data[0];
        int max = data[0];
        long sum = 0;
        for (int x : data) {
            if (x < min) min = x;
            if (x > max) max = x;
            sum += x;
        }
        return new Stats(min, max, (double) sum / data.length);
    }

    public static void main(String[] args) {
        Stats s = analyse(new int[]{4, 9, 2, 7});
        System.out.println("від " + s.min() + " до " + s.max());
        System.out.println("середнє " + s.average());
        System.out.println(s);
    }
}
```
```output
від 2 до 9
середнє 5.5
Stats[min=2, max=9, average=5.5]
```

Рядок `record Stats(int min, int max, double average) {}` оголошує новий тип із трьома полями. Об'єкт створюють через `new`, а поля читають методами з тими самими іменами. Друк зі зрозумілим текстом отримуємо задарма. Про записи буде окремий урок, але користуватися ними можна вже зараз.

Метод `analyse` все одно повертає одне значення: посилання на один об'єкт. Просто в цьому об'єкті лежить усе потрібне.

> [!DEEP]
> Чи не марнотратно створювати об'єкт заради одного виклику? Зазвичай ні. JIT-компілятор HotSpot спершу вбудовує короткий метод у місце виклику. Якщо після цього видно, що об'єкт нікуди більше не потрапляє, компілятор може взагалі не виділяти пам'ять, а розкласти поля по регістрах процесора. Це називають escape analysis, і ми поговоримо про нього в уроці про стек і купу.

:::exercise Ділення з остачею
Запис `Division` уже оголошено, у ньому два поля: `quotient` (частка) і `remainder` (остача). Допишіть метод `divide(a, b)`, який повертає обидва значення одразу.

Потім допишіть метод `normalize(data)`: він повертає **новий** масив, у якому від кожного елемента віднято мінімум масиву. Початковий масив має лишитися незмінним, `main` це перевірить.

@hint Частку дає `a / b`, остачу — `a % b`, а обидва разом — `new Division(…, …)`.
@hint У `normalize` спершу знайдіть мінімум, а потім заповніть `new int[data.length]`.

```java starter
import java.util.Arrays;

public class Main {
    record Division(int quotient, int remainder) {}

    static Division divide(int a, int b) {
        return new Division(0, 0);      // TODO
    }

    static int[] normalize(int[] data) {
        return data;                    // TODO
    }

    public static void main(String[] args) {
        Division d = divide(47, 6);
        System.out.println(d.quotient() + " і " + d.remainder());
        System.out.println(divide(9, 3));

        int[] heights = {182, 175, 190};
        System.out.println(Arrays.toString(normalize(heights)));
        System.out.println(Arrays.toString(heights));
    }
}
```
```java solution
import java.util.Arrays;

public class Main {
    record Division(int quotient, int remainder) {}

    static Division divide(int a, int b) {
        return new Division(a / b, a % b);
    }

    static int[] normalize(int[] data) {
        int min = data[0];
        for (int x : data) min = Math.min(min, x);
        int[] result = new int[data.length];
        for (int i = 0; i < data.length; i++) result[i] = data[i] - min;
        return result;
    }

    public static void main(String[] args) {
        Division d = divide(47, 6);
        System.out.println(d.quotient() + " і " + d.remainder());
        System.out.println(divide(9, 3));

        int[] heights = {182, 175, 190};
        System.out.println(Arrays.toString(normalize(heights)));
        System.out.println(Arrays.toString(heights));
    }
}
```
```output
7 і 5
Division[quotient=3, remainder=0]
[7, 0, 15]
[182, 175, 190]
```
:::

## Підсумок

- Java завжди передає копію значення змінної. Для об'єктів цим значенням є посилання, тож копіюється посилання, а не об'єкт.
- Зміна об'єкта за посиланням видна зовні, присвоєння параметру — ні. Тому `swap(p, q)` написати неможливо.
- Переданий масив чи інший змінний об'єкт стає спільним. Якщо метод має щось у ньому міняти для себе, беріть копію.
- `final` захищає змінну, а не об'єкт.
- Кілька значень повертайте записом із промовистими іменами.

Ви, певно, помітили, що в прикладах поруч жили два методи `swap` і два `addMark` з різними параметрами. Як компілятор обирає потрібний і коли його вибір вас здивує, дізнаємося далі.
