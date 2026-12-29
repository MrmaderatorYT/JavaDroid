# try-with-resources і пригнічені винятки

Застосунок працює добу, дві, а на третю починає сипати дивними повідомленнями «Too many open files», причому в місцях, де ніхто нічого нового не відкривав. Пам'яті вдосталь, код не змінювали. Перезапуск допомагає, знов на три доби.

Це **витік ресурсу**. Збирач сміття прибирає непотрібні об'єкти, але знає він тільки про пам'ять. Відкритий файл, мережеве з'єднання, курсор бази даних належать операційній системі, і вона видає їх кожному процесові обмежену кількість. Такі речі треба повертати явно, методом `close()`. Скажімо, процесові дозволено 1024 відкриті файли. Забуваєте закрити п'ятнадцять за годину, і на третю добу ліміт вичерпано.

Чому ж їх не повертають? Здебільшого не через забудькуватість, а через винятки.

## Як губиться close

Щоб бачити все на власні очі, зробимо іграшковий ресурс, який розповідає про себе:

```java run
public class Main {
    static class Door {
        final String name;
        Door(String name) {
            this.name = name;
            System.out.println("відчинено: " + name);
        }
        void close() { System.out.println("зачинено: " + name); }
    }

    static void work(int divisor) {
        Door door = new Door("склад");
        System.out.println("результат " + 10 / divisor);
        door.close();
    }

    public static void main(String[] args) {
        work(5);
        try {
            work(0);
        } catch (ArithmeticException e) {
            System.out.println("помилка, йдемо далі");
        }
    }
}
```
```output
відчинено: склад
результат 2
зачинено: склад
відчинено: склад
помилка, йдемо далі
```

Другого «зачинено» немає. `close()` у коді стоїть, рецензент його бачить, тести проходять. Але виняток перестрибнув через нього. Витоки тому й підступні: вони трапляються лише тоді, коли щось пішло не так.

З попередніх уроків ви знаєте ліки: `finally`. Закриймо двері там:

```java
Door door = new Door("склад");
try {
    System.out.println("результат " + 10 / divisor);
} finally {
    door.close();
}
```

Для одного слухняного ресурсу цього досить. Тепер уявіть справжні умови: ресурсів два, другий може не відкритися, а `close()` сам кидає `IOException`. Правильний варіант розростається до двох вкладених `try`/`finally`, а якщо й робота, і закриття закінчаться винятками, то другий, як ми бачили, витіснить перший, і справжня причина зникне. Довгі роки цей код писали руками, і довгі роки в ньому помилялися, навіть автори підручників.

## try-with-resources

Java 7 передала цю роботу компілятору. Ресурс оголошують у круглих дужках після `try`, і він закриється сам, хоч як завершиться блок:

```java run
public class Main {
    static class Door implements AutoCloseable {
        final String name;
        Door(String name) {
            this.name = name;
            System.out.println("відчинено: " + name);
        }
        @Override
        public void close() {
            System.out.println("зачинено: " + name);
        }
    }

    static void work(int divisor) {
        try (Door gate = new Door("брама");
             Door store = new Door("склад")) {
            System.out.println("результат " + 10 / divisor);
        } catch (ArithmeticException e) {
            System.out.println("catch: ділення на нуль");
        } finally {
            System.out.println("finally");
        }
    }

    public static void main(String[] args) {
        work(5);
        System.out.println("---");
        work(0);
    }
}
```
```output
відчинено: брама
відчинено: склад
результат 2
зачинено: склад
зачинено: брама
finally
---
відчинено: брама
відчинено: склад
зачинено: склад
зачинено: брама
catch: ділення на нуль
finally
```

Єдина вимога до ресурсу — реалізувати інтерфейс **`AutoCloseable`** з одним методом `close()`. Його реалізують усі потоки вводу-виводу, сокети, з'єднання з базами, а з Java 19 навіть пули потоків. Дві речі в цьому виводі варті уваги.

**Порядок закриття зворотний.** Останній відчинений зачиняється першим, як у стеку. Це не випадковість: пізніший ресурс часто залежить від ранішого. Не можна зачинити браму, поки хтось ходить складом.

```text
відкрити A ─▶ відкрити B ─▶ робота ─▶ закрити B ─▶ закрити A
     └────────────┴────── у зворотному порядку ──┴────────┘
```

**`catch` і `finally` виконуються після закриття.** Коли ви опинилися в обробнику, ресурси вже закриті, і змінні `gate` та `store` там недоступні. Тож якщо для обробки помилки потрібен сам ресурс, обробник має бути всередині блоку.

Якщо другий ресурс не відкрився, перший усе одно закриється. Якщо змінна ресурсу дорівнює `null`, для неї `close()` просто не викликають, без жодного `NullPointerException`.

:::quiz
У `try (A a = new A(); B b = new B()) { … }` конструктор `B` кинув виняток. Що станеться?
- [ ] Нічого не закриється, бо блок не почався
- [ ] Закриються обидва, `b` першим
- [x] Закриється тільки `a`, а виняток полетить далі
- [ ] Виконається тіло блоку, але без `b`
! Кожен ресурс під захистом від миті, коли його відкрито. `a` вже існує, отже його треба закрити; `b` так і не з'явився, закривати нема чого. У тіло блоку входять лише тоді, коли відкрилися всі.
:::

## Пригнічені винятки

А тепер найгірший збіг: робота зірвалася, *і* закриття зірвалося теж. Винятків два, а летіти вгору може лише один. Який?

Важливіший, звісно, перший: він пояснює, що насправді сталося. Другий часто є лише наслідком. Але й викидати другий шкода. try-with-resources робить розумно: кидає перший, а другий **чіпляє до нього** як **пригнічений** (suppressed):

```java run
public class Main {
    static class Disk implements AutoCloseable {
        void write() {
            throw new IllegalStateException("місце скінчилося");
        }
        @Override
        public void close() {
            throw new IllegalStateException("не вдалося дописати буфер");
        }
    }

    public static void main(String[] args) {
        try (Disk disk = new Disk()) {
            disk.write();
        } catch (IllegalStateException e) {
            System.out.println("головний: " + e.getMessage());
            for (Throwable t : e.getSuppressed()) {
                System.out.println("пригнічений: " + t.getMessage());
            }
        }
    }
}
```
```output
головний: місце скінчилося
пригнічений: не вдалося дописати буфер
```

Порівняйте це з `finally`, де вижив би тільки другий, про буфер. Дістати пригнічені можна методом `getSuppressed()`, а в трасуванні вони з'являються самі, з відступом і словом `Suppressed`:

```java run jvm throws
public class Main {
    static class Disk implements AutoCloseable {
        void write() {
            throw new IllegalStateException("місце скінчилося");
        }
        @Override
        public void close() {
            throw new IllegalStateException("не вдалося дописати буфер");
        }
    }

    public static void main(String[] args) {
        try (Disk disk = new Disk()) {
            disk.write();
        }
    }
}
```
```output
Exception in thread "main" java.lang.IllegalStateException: місце скінчилося
	at Main$Disk.write(Main.java:4)
	at Main.main(Main.java:14)
	Suppressed: java.lang.IllegalStateException: не вдалося дописати буфер
		at Main$Disk.close(Main.java:8)
		at Main.main(Main.java:13)
```

Якщо ж робота пройшла добре, а зірвалося лише закриття, його виняток полетить як звичайний, головний. І це правильно. Коли файл записують через буфер, останні дані потрапляють на диск саме під час `close()`. Помилка там означає, що файл неповний.

## У що це перетворюється

Жодної нової можливості JVM тут не знадобилося. Компілятор розгортає блок приблизно в такий код:

```java
Disk disk = new Disk();
Throwable main = null;
try {
    disk.write();
} catch (Throwable t) {
    main = t;                      // запам'ятали головний
    throw t;
} finally {
    if (disk != null) {
        if (main != null) {
            try {
                disk.close();
            } catch (Throwable extra) {
                main.addSuppressed(extra);
            }
        } else {
            disk.close();          // помилка закриття — головна
        }
    }
}
```

Сучасний `javac` генерує трохи компактніший варіант, але зміст той самий. Прочитайте його уважно: ось скільки треба було б писати *для кожного ресурсу*, щоб усе було як слід. Метод `addSuppressed` відкритий, ним можна користуватися й самостійно, коли ви, наприклад, обробляєте список і хочете зібрати всі помилки разом.

## Дрібниці, які варто знати

### Ресурс, оголошений раніше

З Java 9 у дужках можна написати вже наявну змінну, якщо вона `final` або **ефективно фінальна**, тобто їй ніде більше нічого не присвоюють:

```java run
import java.io.*;

public class Main {
    static int countLines(BufferedReader reader) throws IOException {
        try (reader) {
            int count = 0;
            while (reader.readLine() != null) count++;
            return count;
        }
    }

    public static void main(String[] args) throws IOException {
        String poem = "рядок\nще рядок\nостанній";
        BufferedReader source = new BufferedReader(new StringReader(poem));
        System.out.println(countLines(source));
        try {
            source.read();
        } catch (IOException e) {
            System.out.println("джерело вже закрито");
        }
    }
}
```
```output
3
джерело вже закрито
```

Вимога фінальності логічна: якби змінну перевели на інший об'єкт, кого тоді закривати? Приклад показує й питання етикету: метод закрив те, чого не відкривав, і викликач може здивуватися. Загальне правило — **хто відкрив, той і закриває**, а відступи від нього треба описувати в документації.

### Обгортки

Потоки часто вкладають: `new BufferedReader(new FileReader(name))`. Закриття зовнішнього закриває й внутрішній, тож вистачає однієї змінної. Є, однак, щілина: якщо внутрішній уже відкрився, а конструктор зовнішнього кинув виняток, закрити внутрішній буде нікому, бо змінної в нього немає. Для `BufferedReader` це майже неймовірно, а для обгорток, що одразу читають дані (`GZIPInputStream` перевіряє заголовок архіву ще в конструкторі), цілком реально. Безпечний запис простий: оголосити обидва окремо.

```java
try (InputStream file = new FileInputStream("log.gz");
     InputStream unzipped = new GZIPInputStream(file)) {
    // ...
}
```

`file` закриють двічі: спершу через `unzipped`, потім напряму. Для стандартних потоків це безпечно.

### AutoCloseable чи Closeable

Є два схожі інтерфейси. `Closeable` старший, живе в `java.io`, його `close()` кидає `IOException` і зобов'язаний спокійно терпіти повторний виклик. `AutoCloseable` загальніший: його `close()` оголошує аж `throws Exception`, а повторний виклик лише *радять* зробити безпечним. У власному класі не копіюйте `throws Exception`: звузьте до того, що справді можливо, або приберіть зовсім, як у нашій `Door`. Інакше кожен користувач мусить ловити загальний `Exception`.

> [!WARNING]
> Деякі методи повертають відкритий ресурс, і назва про це не натякає. `Files.lines(path)` віддає стрім рядків, прив'язаний до відкритого файлу, а `Files.list(path)` — до відкритого каталогу. Їх теж треба брати в `try (…)`. Документація Java згадує про це, а `javac` мовчить.

> [!DEEP]
> Хіба збирач сміття не може закривати файли сам? Колись для цього існував метод `finalize()`, який викликали перед знищенням об'єкта. Ідея провалилася: ніхто не гарантує, *коли* це станеться і чи станеться взагалі. `finalize()` визнали застарілим ще в Java 9, а з Java 18 усю фіналізацію призначено до вилучення. Частина класів має запобіжник на основі `Cleaner`, але це страхувальна сітка, а не спосіб закривати ресурси.

:::quiz
Робота в блоці кинула виняток A, а `close()` ресурсу — виняток B. Що отримає викликач у разі try-with-resources?
- [x] A, а B буде в масиві `A.getSuppressed()`
- [ ] B, а A буде в масиві `B.getSuppressed()`
- [ ] Спершу A, а після його обробки — B
- [ ] Новий виняток, який містить обидва
! Летіти може тільки один, і це перший, бо він ближчий до причини. Другий приєднують викликом `addSuppressed`. Варіант, де вижив би лише B, — це поведінка ручного `finally`.
:::

## Не лише файли

`AutoCloseable` описує будь-яку пару «почав — закінчив», де друге не можна забути. Файлів тут може й не бути. Ось вимірювач часу, який сам друкує підсумок:

```java run
public class Main {
    static class Timer implements AutoCloseable {
        private final String label;
        private final long started = System.nanoTime();

        Timer(String label) { this.label = label; }

        @Override
        public void close() {
            long micros = (System.nanoTime() - started) / 1000;
            System.out.println(label + ": " + micros + " мкс");
        }
    }

    public static void main(String[] args) {
        long sum = 0;
        try (Timer all = new Timer("усього")) {
            try (Timer part = new Timer("  цикл")) {
                for (int i = 0; i < 1_000_000; i++) sum += i % 7;
            }
            System.out.println("  сума " + sum);
        }
    }
}
```
```output any
  цикл: 9316 мкс
  сума 2999997
усього: 9731 мкс
```

У конструкторі починаємо, у `close()` підбиваємо підсумок. Забути про другу половину неможливо, і виняток посередині нічого не зіпсує. Так само оформлюють замки, транзакції, тимчасову зміну налаштувань. В інших мовах цей прийом має власні назви: RAII в C++, `defer` у Go, `with` у Python.

:::exercise Транзакція
Банківський переказ має або відбутися цілком, або не відбутися зовсім. Напишіть клас `Transaction implements AutoCloseable`:

- конструктор приймає `Account` і запам'ятовує його поточний залишок;
- `commit()` позначає, що все вдалося;
- `close()` друкує `підтверджено`, якщо `commit()` викликали. Якщо ні — повертає рахунку старий залишок і друкує `відкочено`.

Метод `transfer` уже написано. Програма має надрукувати:

`підтверджено`, `залишок 70`, `відкочено`, `збій: зв'язок втрачено`, `залишок 70` — кожне з нового рядка.

@hint Потрібні три поля: рахунок, старий залишок і `boolean committed`.
@hint `close()` не повинен оголошувати `throws Exception`, інакше `transfer` не скомпілюється.
@hint Перевірте, чому «відкочено» стоїть раніше за «збій»: обробник працює вже після закриття ресурсу.

```java starter
public class Main {
    static class Account {
        int balance = 100;
    }

    static class Transaction implements AutoCloseable {
        Transaction(Account account) { }   // TODO
        void commit() { }                  // TODO

        @Override
        public void close() { }            // TODO
    }

    static void transfer(Account account, int amount, boolean failure) {
        try (Transaction tx = new Transaction(account)) {
            account.balance -= amount;
            if (failure) throw new IllegalStateException("зв'язок втрачено");
            tx.commit();
        } catch (IllegalStateException e) {
            System.out.println("збій: " + e.getMessage());
        }
        System.out.println("залишок " + account.balance);
    }

    public static void main(String[] args) {
        Account account = new Account();
        transfer(account, 30, false);
        transfer(account, 50, true);
    }
}
```
```java solution
public class Main {
    static class Account {
        int balance = 100;
    }

    static class Transaction implements AutoCloseable {
        private final Account account;
        private final int before;
        private boolean committed;

        Transaction(Account account) {
            this.account = account;
            this.before = account.balance;
        }

        void commit() { committed = true; }

        @Override
        public void close() {
            if (committed) {
                System.out.println("підтверджено");
            } else {
                account.balance = before;
                System.out.println("відкочено");
            }
        }
    }

    static void transfer(Account account, int amount, boolean failure) {
        try (Transaction tx = new Transaction(account)) {
            account.balance -= amount;
            if (failure) throw new IllegalStateException("зв'язок втрачено");
            tx.commit();
        } catch (IllegalStateException e) {
            System.out.println("збій: " + e.getMessage());
        }
        System.out.println("залишок " + account.balance);
    }

    public static void main(String[] args) {
        Account account = new Account();
        transfer(account, 30, false);
        transfer(account, 50, true);
    }
}
```
```output
підтверджено
залишок 70
відкочено
збій: зв'язок втрачено
залишок 70
```
:::

## Підсумок

- Збирач сміття звільняє пам'ять, а файли, сокети та з'єднання треба закривати явно, і саме винятки найчастіше заважають це зробити.
- `try (ресурс)` закриває все, що реалізує `AutoCloseable`, у зворотному порядку, до виконання `catch` і `finally`.
- Якщо зірвалися і робота, і закриття, летить виняток роботи, а другий чекає в `getSuppressed()`.
- Кілька ресурсів, зокрема вкладені обгортки, надійніше оголошувати окремо.
- Прийом годиться для будь-якої пари «почав — закінчив»: таймерів, транзакцій, замків.

Пригнічений виняток — це «сталося ще й таке». А буває зв'язок міцніший: «сталося це, *бо* сталося те». Про ланцюжки причин і довгі трасування — наступний урок.
