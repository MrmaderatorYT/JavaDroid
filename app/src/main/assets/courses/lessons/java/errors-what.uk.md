# Що таке Error і чому його майже не ловлять

У попередньому розділі ми навчилися ловити винятки. Спробуймо застосувати це вміння на повну й захистити програму від усього одразу:

```java
try {
    processOrder(order);
} catch (Throwable t) {
    System.out.println("Щось не так, але працюємо далі");
}
```

Виглядає надійно: `Throwable` стоїть у самому корені дерева, повз такий `catch` не пролетить нічого. А тепер припустімо, що спіймався `OutOfMemoryError`. Пам'яті не стало просто посеред `processOrder`, десь між «списати гроші» та «створити замовлення». Програма бадьоро повідомляє, що працює далі. З чим саме вона працює далі?

Про такі випадки цей розділ. Ми розберемо другу велику гілку під `Throwable`, клас `Error`, і побачимо, чому звичні поради з розділу про винятки тут часто не діють.

## Чия це біда

`Exception` повідомляє про те, що пішло не так **у задачі програми**: файлу немає, число введено літерами, сервер мовчить. Автор коду міг це передбачити, і зазвичай є розумна відповідь: перепитати, повторити, узяти запасний варіант.

`Error` повідомляє про те, що зламалося **саме середовище**, у якому програма живе. Закінчилася пам'ять. Скінчився стек. Клас, із яким код компілювали, зник. Перевірка, яка «завжди істинна», виявилася хибною. Розумної відповіді всередині програми здебільшого немає, бо програма й є тим, що зламалося.

Порівняйте з поїздкою. «Міст закрито на ремонт» — це виняток, водій обере інший шлях. «У машини відпало колесо» — це помилка, і вправність у прокладанні маршрутів тут не зарадить.

Ось дерево з найважливішими гілками:

```text
Throwable
├── Exception …
└── Error
    ├── VirtualMachineError        JVM не може працювати
    │   ├── OutOfMemoryError       немає пам'яті
    │   ├── StackOverflowError     немає стеку
    │   └── InternalError          дефект у самій JVM
    ├── LinkageError               класи не стикуються
    │   ├── NoClassDefFoundError
    │   ├── ExceptionInInitializerError
    │   ├── UnsupportedClassVersionError
    │   └── … ще кілька
    └── AssertionError             порушено переконання автора
```

Три гілки — три різні історії. `VirtualMachineError` каже, що віртуальній машині забракло ресурсів або вона несправна. `LinkageError` — що програму зібрано з несумісних частин. `AssertionError` кидає вже не JVM, а сам програміст, коли виявив неможливе. Кожній з них далі присвячено окремі уроки.

> [!NOTE]
> Усі `Error` неперевірювані: компілятор не вимагає ні ловити їх, ні згадувати в `throws`. Причина проста. Пам'ять чи стек можуть скінчитися майже в будь-якому рядку, тож довелося б дописувати `throws OutOfMemoryError` до кожного методу на світі.

## Зловити можна

Поширений міф каже, що `Error` неможливо перехопити. Можна, і тим самим `catch`. Для JVM це такий самий об'єкт, що летить угору стеком.

```java run jvm
try {
    long[] everything = new long[Integer.MAX_VALUE - 8];
    System.out.println("виділено " + everything.length);
} catch (OutOfMemoryError e) {
    System.out.println("зловили: " + e);
}
System.out.println("програма жива");

try {
    Object text = "42";
    Integer number = (Integer) text;
} catch (Exception e) {
    System.out.println("а це звичайний виняток");
}
```
```output
зловили: java.lang.OutOfMemoryError: Java heap space
програма жива
а це звичайний виняток
```

Ми попросили майже 16 гігабайтів одним шматком. JVM подивилася, що стільки їй не дозволено, кинула помилку й спокійно пішла далі. Нічого не пошкодилося, бо масив *не встиг з'явитися*: до цього рядка пам'ять була в порядку, і після нього теж.

А ось `catch (Exception e)` тут не допоміг би. `Error` — не нащадок `Exception`, а його сусід по дереву, і це не випадковість. Розробники мови навмисно розвели гілки, щоб звичне «ловлю всі винятки» не проковтнуло аварію середовища.

:::quiz
Метод `load()` глибоко всередині кидає `StackOverflowError`. Виклик стоїть у `try { load(); } catch (Exception e) { … } finally { … }`. Що станеться?
- [ ] Спрацює `catch`, потім `finally`
- [ ] Не спрацює ні `catch`, ні `finally`: JVM зупиниться одразу
- [x] `catch` пропустить помилку, `finally` виконається, а помилка полетить далі
- [ ] Компілятор вимагатиме додати `catch (Error e)`
! `StackOverflowError` — нащадок `Error`, а не `Exception`, тож блок `catch` не підходить. Але `finally` виконується за будь-якого виходу з `try`, хоч би що звідти летіло. Компілятор мовчить, бо всі `Error` неперевірювані.
:::

## Чому ж тоді не ловлять

Отже, технічно все просто. Проблема в іншому: *у якому стані програма після цього?*

Звичайний виняток летить із відомого місця. Ви бачите в коді `throw` або знаєте з документації, що `parseInt` може не впоратися. Тож пишете код так, щоб у цьому місці нічого не було зроблено наполовину. А `OutOfMemoryError` може вилетіти там, де ви й не думали про небезпеку: у `list.add(x)`, у конкатенації рядків, в автопакуванні. Метод переривається посеред роботи, і об'єкт лишається напівзміненим.

Подивімося на це на прикладі сховища, яке веде два пов'язані поля: кількість записів і самі записи.

```java run jvm
import java.util.ArrayList;
import java.util.List;

public class Main {
    static class Archive {
        private final List<long[]> pages = new ArrayList<>();
        private int count;

        void add(int size) {
            count++;                       // уже порахували
            pages.add(new long[size]);     // а тут може не вистачити
        }

        String state() {
            return "count = " + count + ", сторінок = " + pages.size();
        }
    }

    public static void main(String[] args) {
        Archive archive = new Archive();
        archive.add(100);
        archive.add(200);
        System.out.println(archive.state());
        try {
            archive.add(Integer.MAX_VALUE - 8);
        } catch (OutOfMemoryError e) {
            System.out.println("нічого, працюємо далі");
        }
        System.out.println(archive.state());
    }
}
```
```output
count = 2, сторінок = 2
нічого, працюємо далі
count = 3, сторінок = 2
```

Лічильник каже «три», а сторінок дві. Програма не впала, але тепер *бреше*. Коли хтось звернеться до третьої сторінки, отримає `IndexOutOfBoundsException` в зовсім іншому місці, за годину чи за день, і шукатиме причину там, де її немає.

Тут вистачило б поміняти рядки місцями: спершу зробити те, що може не вдатися, а вже потім міняти лічильник. Це добра звичка. Але передбачити *кожне* виділення пам'яті в програмі, разом зі стандартною бібліотекою, неможливо. Тому після `Error` діє сувора презумпція: **стан програми під сумнівом, доки не доведено протилежне**.

Звідси й відома порада дати процесові впасти. Перезапущений процес починає з чистого, відомого стану. Процес, який «пережив» аварію, тягне за собою невідомо що.

> [!WARNING]
> Найгірше, що можна зробити з `Error`, — спіймати й промовчати. Порожній `catch (Throwable t) {}` перетворює голосну аварію з точним трасуванням на тиху хворобу без жодних симптомів у журналі.

## Коли Throwable все ж ловлять

Відкрийте код вебсервера, тестового фреймворка чи середовища розробки, і ви знайдете там `catch (Throwable t)`. Невже їхні автори не читали порад?

Читали. Просто ці програми стоять на **межі** між собою і чужим кодом. Тестовий фреймворк запускає тисячу тестів, і якщо сьомий упав зі `StackOverflowError`, решта 993 мають виконатися. Сервер обробляє запити незалежно, і один невдалий не повинен зупинити інші. JavaDroid, у якому ви читаєте цей урок, теж запускає вашу програму й показує, чим вона закінчилася.

Правила хорошої межі такі:

1. **Окрема порція роботи.** Те, що зламалося, відкидають повністю: об'єкти запиту чи тесту більше ніхто не використовує. Напівзмінений стан іде у смітник разом із порцією.
2. **Гучне повідомлення.** Помилку записують у журнал із повним трасуванням.
3. **Розбірливість.** Після `StackOverflowError` в одному запиті жити можна: стек розкрутився, місце звільнилося. Після `OutOfMemoryError` або `InternalError` розумніше записати помилку й завершити процес.

Напишімо маленький запускач завдань за цими правилами:

```java run jvm
import java.util.List;

public class Main {
    interface Job {
        void run();
    }

    static class DivideJob implements Job {
        public void run() { System.out.println(10 / 0); }
    }

    static class EndlessJob implements Job {
        public void run() { run(); }
    }

    static class HelloJob implements Job {
        public void run() { System.out.println("  привіт!"); }
    }

    static void runAll(List<Job> jobs) {
        for (Job job : jobs) {
            String name = job.getClass().getSimpleName();
            System.out.println(name);
            try {
                job.run();
                System.out.println("  успіх");
            } catch (OutOfMemoryError | InternalError e) {
                System.out.println("  середовище несправне");
                throw e;                       // далі не ризикуємо
            } catch (Throwable t) {            // межа: чужий код
                System.out.println("  провал: " + t);
            }
        }
    }

    public static void main(String[] args) {
        runAll(List.of(new DivideJob(), new EndlessJob(),
                new HelloJob()));
    }
}
```
```output
DivideJob
  провал: java.lang.ArithmeticException: / by zero
EndlessJob
  провал: java.lang.StackOverflowError
HelloJob
  привіт!
  успіх
```

Зверніть увагу на порядок `catch`: вужчі типи стоять першими. А ще на `throw e`: ми прибрали за собою й передали помилку далі, замість удавати, що її не було.

> [!TIP]
> У звичайному прикладному коді ловіть `Exception` або, ще краще, конкретний тип. Якщо рука тягнеться написати `Throwable`, запитайте себе: «Я зараз пишу межу, за якою живе чужий код?» Якщо ні, `Throwable` там зайвий.

:::quiz
Вебсервер ловить `Throwable` довкола обробки кожного запиту. Чому це прийнятно, а той самий `catch` усередині методу `transferMoney` — ні?
- [ ] Сервер написали досвідченіші програмісти
- [ ] У сервера більше пам'яті, тому помилки там рідші
- [x] Сервер відкидає весь невдалий запит разом зі станом, а метод переказу продовжив би працювати з напівзробленим
- [ ] `Throwable` дозволено ловити тільки в методі `main`
! Справа в тому, що відбувається після перехоплення. На межі зіпсоване викидають цілком. Усередині методу програма повертається до даних, про які вже невідомо, чи вони цілі: гроші могли списатися, але не зарахуватися.
:::

## Свій Error

Чи варто створювати власні класи-нащадки `Error`? Майже ніколи. Специфікація мови описує `Error` як ситуації, після яких від звичайної програми не чекають відновлення. Бізнес-правило «недостатньо коштів» сюди не підходить: це виняток.

Зате готовий `AssertionError` кидати самому цілком доречно. Він каже: «сюди неможливо потрапити, а якщо потрапили, то в програмі дефект».

```java run jvm throws
public class Main {
    static int weekendDaysLeft(String day) {
        switch (day) {
            case "субота": return 2;
            case "неділя": return 1;
            default:
                throw new AssertionError("не вихідний: " + day);
        }
    }

    public static void main(String[] args) {
        System.out.println(weekendDaysLeft("субота"));
        System.out.println(weekendDaysLeft("вівторок"));
    }
}
```
```output
2
Exception in thread "main" java.lang.AssertionError: не вихідний: вівторок
	at Main.weekendDaysLeft(Main.java:7)
	at Main.main(Main.java:13)
```

Чим це краще за `return -1`? Число -1 тихенько піде далі в обчислення. А `AssertionError` зупинить усе там, де переконання автора розійшлося з дійсністю. І навряд чи його випадково проковтне чийсь `catch (Exception e)`.

## Історія одного дивного Error

Є в родині й зовсім незвичний представник, `ThreadDeath`. Старі версії Java мали метод `Thread.stop()`, що вбивав чужий потік виконання. Працював він страхітливо: кидав у той потік `ThreadDeath` просто посеред довільного рядка. Помилка розкручувала стек, `finally` виконувалися, потік зникав.

Чим це погано, ви вже знаєте з прикладу з архівом: переривання в довільній точці лишає по собі напівзмінені дані. Тільки тепер їх бачать *інші* потоки. Метод оголосили застарілим ще 1998 року, у Java 1.2. З Java 20 він лише кидає `UnsupportedOperationException`, а в Java 26 його прибрали зовсім. Сам клас `ThreadDeath` ще лишився, але без діла, і позначений як приречений на видалення. Як зупиняти потоки ввічливо, розповімо в розділі про багатопотоковість.

> [!DEEP]
> Специфікація мови ділить винятки ще й на синхронні та **асинхронні**. Синхронний виникає в конкретному місці коду: ділення, звернення до масиву, `throw`. Асинхронний може статися будь-де, незалежно від того, який рядок виконується. `Thread.stop()` був одним джерелом асинхронних винятків. Друге лишилося: внутрішня несправність JVM або брак її ресурсів. Тоді вилітає якийсь із нащадків `VirtualMachineError`. Саме через них неможливо довести, що метод «точно не перерветься на цьому рядку».

:::exercise Межа для плагінів
Програма запускає чотири плагіни. Допишіть метод `runSafely`, щоб він:

- запускав плагін і повертав `"ok"`, якщо той завершився нормально;
- повертав `"exception"`, якщо плагін кинув будь-який `Exception`;
- повертав `"linkage"`, якщо вилетів `LinkageError` або його нащадок (плагін несумісний з програмою);
- усі інші помилки не чіпав, хай летять далі.

@hint Одному `try` можна дати кілька `catch`. Гілки `Exception` і `LinkageError` не перетинаються, тож їхній порядок тут байдужий.
@hint `NoClassDefFoundError` — нащадок `LinkageError`, окремо його ловити не треба.
@hint Щоб решта помилок полетіла далі, не треба робити нічого: досить не писати `catch (Throwable t)`.

```java starter
public class Main {
    interface Plugin {
        void launch();
    }

    static class Good implements Plugin {
        public void launch() { }
    }

    static class Careless implements Plugin {
        public void launch() { "abc".charAt(10); }
    }

    static class Outdated implements Plugin {
        public void launch() {
            throw new NoClassDefFoundError("com/example/OldApi");
        }
    }

    static class Impossible implements Plugin {
        public void launch() { throw new AssertionError("дефект"); }
    }

    static String runSafely(Plugin plugin) {
        plugin.launch();   // TODO
        return "ok";
    }

    public static void main(String[] args) {
        System.out.println(runSafely(new Good()));
        System.out.println(runSafely(new Careless()));
        System.out.println(runSafely(new Outdated()));
        try {
            System.out.println(runSafely(new Impossible()));
        } catch (AssertionError e) {
            System.out.println("пролетіло: " + e.getMessage());
        }
    }
}
```
```java solution
public class Main {
    interface Plugin {
        void launch();
    }

    static class Good implements Plugin {
        public void launch() { }
    }

    static class Careless implements Plugin {
        public void launch() { "abc".charAt(10); }
    }

    static class Outdated implements Plugin {
        public void launch() {
            throw new NoClassDefFoundError("com/example/OldApi");
        }
    }

    static class Impossible implements Plugin {
        public void launch() { throw new AssertionError("дефект"); }
    }

    static String runSafely(Plugin plugin) {
        try {
            plugin.launch();
            return "ok";
        } catch (Exception e) {
            return "exception";
        } catch (LinkageError e) {
            return "linkage";
        }
    }

    public static void main(String[] args) {
        System.out.println(runSafely(new Good()));
        System.out.println(runSafely(new Careless()));
        System.out.println(runSafely(new Outdated()));
        try {
            System.out.println(runSafely(new Impossible()));
        } catch (AssertionError e) {
            System.out.println("пролетіло: " + e.getMessage());
        }
    }
}
```
```output
ok
exception
linkage
пролетіло: дефект
```
:::

## Підсумок

- `Exception` — негаразди в задачі програми, `Error` — негаразди в середовищі, де вона працює, або доведений дефект.
- Головні гілки: `VirtualMachineError` (ресурси JVM), `LinkageError` (несумісні класи), `AssertionError` (порушене переконання автора).
- Перехопити `Error` технічно можна, але `catch (Exception e)` його не бачить.
- Після `Error` стан програми під сумнівом: метод міг урватися в місці, де ніхто на це не чекав.
- `Throwable` ловлять на межі з чужим кодом, де зіпсовану порцію роботи відкидають цілком, а помилку записують.

Почнемо з найбільш передбачуваного представника родини. `StackOverflowError` легко викликати, легко пояснити й майже завжди можна виправити.
