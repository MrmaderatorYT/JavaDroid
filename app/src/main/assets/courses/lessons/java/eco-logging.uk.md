# Журналювання

Субота, третя ночі. Сервер клініки перестав записувати пацієнтів. Ви відкриваєте його вивід і бачите таке:

```text
тут
тут2
null
!!!!
помилка
тут
```

Кожен рядок колись комусь допоміг. Але коли це сталося? У якому класі? Для якого пацієнта? Це одна проблема чи три? `System.out.println` чудовий для навчання й для швидкої перевірки, а для програми, що живе без нагляду, він закороткий. Вона мусить вести **журнал** (log): записи, з яких чужа людина через місяць відновить, що відбувалося.

Чого саме бракує `println`? Часу. Джерела. Ступеня важливості, щоб відрізнити «почав роботу» від «втрачаємо дані». Змоги вимкнути балаканину, не перекомпільовуючи програму. І змоги писати не лише в консоль, а й у файл чи по мережі. Усе це дає бібліотека журналювання.

## Те, що вже є в JDK

Пакет `java.util.logging`, скорочено JUL, входить у стандартну бібліотеку, тож підключати нічого не треба:

```java run jvm
import java.util.logging.*;

public class Main {
    private static final Logger LOG =
            Logger.getLogger(Main.class.getName());

    public static void main(String[] args) {
        LOG.info("Реєстратуру відкрито");
        LOG.warning("Черга довша за 20 осіб");
        LOG.fine("Перевірив розклад лікарів");
    }
}
```
```output any
Dec 22, 2026 9:15:04 AM Main main
INFO: Реєстратуру відкрито
Dec 22, 2026 9:15:04 AM Main main
WARNING: Черга довша за 20 осіб
```

Час, клас, метод і важливість з'явилися самі. А третього повідомлення немає, і це не помилка. Воно має рівень `FINE`, «подробиці», а такі за замовчуванням вимкнено. Розберемося, хто це вирішив.

## Рівні: наскільки це важливо

Кожен запис має **рівень** (level). У різних бібліотек назви трохи різні, а сенс спільний:

| JUL | SLF4J та інші | Коли |
|---|---|---|
| `SEVERE` | `ERROR` | щось не зроблено, потрібна людина |
| `WARNING` | `WARN` | дивно, але впоралися: повторили, взяли запасне |
| `INFO` | `INFO` | головні події: старт, зупинка, замовлення прийнято |
| `CONFIG` | — | з якими налаштуваннями запустилися |
| `FINE` | `DEBUG` | подробиці для того, хто шукає помилку |
| `FINER`, `FINEST` | `TRACE` | кожен крок |

Спитайте себе не «наскільки це погано», а «хто має на це відреагувати». Якщо `ERROR` сиплеться сотнями й ніхто не ворушиться, то це не `ERROR`. Користувач тричі помилився в паролі — для програми це звичайний день, `INFO`. База не відповідає — `ERROR`.

У робочій системі зазвичай вмикають `INFO` і все важливіше. `DEBUG` вмикають на годину, коли щось розслідують, і саме тому його варто розставити заздалегідь.

## Шлях одного запису

Повідомлення проходить через кілька рук, і кожну можна замінити:

```text
 LOG.info(…)
     │
     ▼
 Logger ── рівень? ──▶ нижчий за поріг: відкинути
     │
     ▼ LogRecord (час, рівень, текст, виняток, потік)
     │
 Handler ── рівень? ──▶ нижчий за поріг: відкинути
     │                  ConsoleHandler, FileHandler, …
     ▼
 Formatter ──▶ рядок тексту
```

**Logger** приймає запис і вирішує, чи він цікавий. **Handler** знає, куди писати. **Formatter** знає, у якому вигляді. Складемо власний ланцюжок: короткий формат і вивід у звичайний `System.out`. (Стандартний `ConsoleHandler` пише в `System.err`.)

```java run jvm
import java.util.logging.*;

public class Main {
    static class Short extends Formatter {
        @Override
        public String format(LogRecord r) {
            return "%-7s %s: %s%n".formatted(r.getLevel().getName(),
                    r.getLoggerName(), formatMessage(r));
        }
    }

    static Handler console() {
        Handler handler = new StreamHandler(System.out, new Short());
        handler.setLevel(Level.ALL);
        return handler;
    }

    public static void main(String[] args) {
        Logger log = Logger.getLogger("ua.clinic");
        log.setUseParentHandlers(false);
        Handler handler = console();
        log.addHandler(handler);

        log.setLevel(Level.INFO);
        log.fine("цього не видно");
        log.info("прийом почався");

        log.setLevel(Level.FINE);
        log.fine("а тепер видно");
        handler.flush();
    }
}
```
```output
INFO    ua.clinic: прийом почався
FINE    ua.clinic: а тепер видно
```

Зверніть увагу, що поріг є і в логера, і в обробника. Звідси найпоширеніша скарга на JUL: «поставив логеру `FINE`, а нічого не з'явилося». Стандартний `ConsoleHandler` має свій поріг `INFO`, і запис, пропущений першим, відкидає другий.

### Дерево імен

Логер шукають за іменем, а імена утворюють дерево за крапками: `ua.clinic.billing` — дитина `ua.clinic`, а той, зрештою, дитина кореня з порожнім іменем. Якщо логеру не задали рівня, він питає в батька. А запис, який логер прийняв, піднімається й до обробників усіх предків.

```java run jvm
import java.util.logging.*;

public class Main {
    static final Logger CLINIC = Logger.getLogger("ua.clinic");
    static final Logger BILLING =
            Logger.getLogger("ua.clinic.billing");

    static void check(String name) {
        Logger log = Logger.getLogger(name);
        System.out.println(name + ": " + log.getLevel() + ", FINE "
                + (log.isLoggable(Level.FINE) ? "видно" : "сховано"));
    }

    public static void main(String[] args) {
        CLINIC.setLevel(Level.WARNING);
        BILLING.setLevel(Level.FINE);

        check("ua.clinic");
        check("ua.clinic.queue");
        check("ua.clinic.billing");
        check("ua.clinic.billing.cards");
    }
}
```
```output
ua.clinic: WARNING, FINE сховано
ua.clinic.queue: null, FINE сховано
ua.clinic.billing: FINE, FINE видно
ua.clinic.billing.cards: null, FINE видно
```

Саме тому логер називають повним іменем класу, `Main.class.getName()`. Пакети вже утворюють дерево, і ви можете розв'язати язика одній лише частині програми, а решту лишити мовчазною. Інша сторона медалі: якщо додати обробник і дитині, і батькові, кожен рядок з'явиться двічі. Ліки ви бачили: `setUseParentHandlers(false)`.

> [!DEEP]
> `LogManager` тримає логери слабкими посиланнями. Напишете `Logger.getLogger("ua.clinic").setLevel(Level.FINE);`, нікуди не зберігши результат, і збирач сміття колись прибере логер разом із вашим налаштуванням. Наступний `getLogger` створить новий, з типовим рівнем. Тому логер завжди тримають у статичному полі, як `CLINIC` і `BILLING` у прикладі.

:::quiz
Для `ua.clinic` поставлено рівень `WARNING`, для `ua.clinic.lab` рівня не задано. Що станеться з `Logger.getLogger("ua.clinic.lab").info("аналіз готовий")`?
- [ ] Запис з'явиться, бо `ua.clinic.lab` не має обмежень
- [x] Запис буде відкинуто: рівень успадковано від `ua.clinic`
- [ ] Запис відкине обробник батька, а сам логер його прийме
- [ ] Запис з'явиться як `WARNING`
! Логер без власного рівня бере рівень найближчого предка, у якого він є. `INFO` нижчий за `WARNING`, тож запис відкидають одразу, ще до обробників. Рівень самого повідомлення ніхто ніколи не підвищує.
:::

## Повідомлення, якого ніхто не прочитає

Погляньте на безневинний рядок:

```java
log.fine("Стан черги: " + queue.describe());
```

`FINE` вимкнено, на екрані нічого. Але аргументи обчислюються *до* виклику методу. Отже, `describe()` щоразу чесно обходить чергу, рядок склеюється і летить у сміття. Якщо це стоїть у гарячому циклі, ви платите за журнал, якого не ведете.

Рішення знайоме з розділу про лямбди: передати не рядок, а *рецепт* рядка.

```java run jvm
import java.util.logging.*;

public class Main {
    static int calls;

    static String describe() {
        calls++;
        return "18 осіб";
    }

    public static void main(String[] args) {
        Logger log = Logger.getLogger("ua.clinic");
        log.setLevel(Level.INFO);

        for (int i = 0; i < 1000; i++) log.fine("черга " + describe());
        System.out.println("рядком:  " + calls);

        calls = 0;
        for (int i = 0; i < 1000; i++) log.fine(() -> "черга " + describe());
        System.out.println("лямбдою: " + calls);
    }
}
```
```output
рядком:  1000
лямбдою: 0
```

JUL приймає `Supplier<String>` і викличе його лише тоді, коли запис справді потрібен.

Є й друга форма, із заповнювачами: `log.log(Level.INFO, "кабінет {0}", room)`. Вона теж відкладає складання рядка, але має пастку, у яку українська мова потрапляє особливо часто:

```java run jvm
import java.util.logging.*;

public class Main {
    static String text(String pattern, Object argument) {
        LogRecord record = new LogRecord(Level.INFO, pattern);
        record.setParameters(new Object[] { argument });
        return new SimpleFormatter().formatMessage(record);
    }

    public static void main(String[] args) {
        System.out.println(text("Кабінет {0} вільний", "12"));
        System.out.println(text("З'єднано з {0}", "12"));
        System.out.println(text("З''єднано з {0}", "12"));
    }
}
```
```output
Кабінет 12 вільний
Зєднано з {0}
З'єднано з 12
```

Під капотом працює `MessageFormat`, для якого апостроф починає цитату: усе після нього вважається буквальним текстом. Або подвоюйте апостроф, або пишіть через лямбду, і проблема зникне. Друга несподіванка звідти ж: числа `MessageFormat` прикрашає за правилами мови пристрою, і замовлення `5821` стане в журналі `5 821` або `5,821`. Пошук за номером його не знайде, тож номери передавайте рядком: `String.valueOf(id)`.

## Виняток треба віддати цілим

Ось рядок, після якого розслідування заходить у глухий кут:

```java
catch (IOException e) {
    log.severe("помилка: " + e.getMessage());
}
```

У журналі буде `помилка: null` або `помилка: 12`. Тип винятку, місце, причина — усе пропало. Виняток передають окремим аргументом, і тоді в журнал піде повний stack trace з усіма `Caused by`:

```java
log.log(Level.SEVERE, "Не збережено візит " + visitId, e);
```

І тут-таки згадайте правило з розділу про винятки: або обробіть, або прокиньте далі. Хто робить і те й інше (`log` і `throw`), той отримує той самий виняток у журналі п'ять разів, по разу на кожен поверх, і читач шукає п'ять помилок замість однієї.

## Що писати, а чого ніколи

Корисний запис відповідає на запитання «що, з чим, чим скінчилося». `Оплату відхилено` змушує копати далі, а `Оплату відхилено: замовлення 5821, банк відповів INSUFFICIENT_FUNDS, 340 мс` уже майже відповідь. Пишіть ідентифікатори, а не цілі об'єкти.

А тепер зворотний бік. Журнали копіюють, пересилають, зберігають роками й показують людям, які не мають доступу до бази. Тому в них **ніколи** не має бути:

- паролів, навіть неправильних: людина помилилася на одну літеру або ввела пароль від пошти;
- токенів, ключів, кукі, повних рядків під'єднання до бази;
- номерів карток, медичних даних, документів.

Найчастіше секрет потрапляє туди випадково: хтось записав увесь об'єкт, а `record` чемно надрукував усі поля. Захистіться там, де дані народжуються:

```java run jvm
import java.util.logging.*;

public class Main {
    record Login(String user, String password) { }

    record SafeLogin(String user, String password) {
        @Override
        public String toString() {
            return "SafeLogin[user=" + user + ", password=***]";
        }
    }

    static String oneLine(String s) {
        return s.replace("\r", "\\r").replace("\n", "\\n");
    }

    public static void main(String[] args) {
        System.out.println(new Login("olia", "квітень26"));
        System.out.println(new SafeLogin("olia", "квітень26"));

        String name = "x\nINFO    вхід адміністратора успішний";
        System.out.println("WARNING невдалий вхід: " + name);
        System.out.println("WARNING невдалий вхід: " + oneLine(name));
    }
}
```
```output
Login[user=olia, password=квітень26]
SafeLogin[user=olia, password=***]
WARNING невдалий вхід: x
INFO    вхід адміністратора успішний
WARNING невдалий вхід: x\nINFO    вхід адміністратора успішний
```

Друга половина прикладу про інше лихо. Ім'я користувача містило перенос рядка, і зловмисник *дописав у ваш журнал* запис, якого не було. Це зветься **ін'єкцією в журнал** (log injection). Усе, що прийшло ззовні, перед записом позбавляють переносів.

:::quiz
Який запис найкорисніший о третій ночі?
- [ ] `log.severe("Виняток у методі process()")`
- [ ] `log.log(Level.SEVERE, "Помилка для " + user, e)`, де `user` — запис із паролем
- [ ] `log.severe(e.getMessage())`
- [x] `log.log(Level.SEVERE, "Не прийнято оплату " + orderId, e)`
! Останній каже, що не вдалося, з чим саме, і зберігає повний слід винятку. Перший варіант не називає ані причини, ані об'єкта. Другий зберіг би слід, та разом із ним пароль. А третій може надрукувати просто `null`, бо повідомлення у винятку не обов'язкове.
:::

## Журнал для машин

Один сервер читають очима. Сто серверів — пошуковою системою, а їй незручно виколупувати номер замовлення з речення. Тому великі системи ведуть **структурований журнал**: кожен запис — окремий рядок JSON з іменованими полями.

```java run jvm
import java.time.Instant;
import java.util.logging.*;

public class Main {
    static class Json extends Formatter {
        static String quote(String s) {
            return '"' + s.replace("\\", "\\\\").replace("\"", "\\\"")
                    .replace("\n", "\\n").replace("\r", "\\r") + '"';
        }

        @Override
        public String format(LogRecord r) {
            return "{\"time\":" + quote(r.getInstant().toString())
                    + ",\"level\":" + quote(r.getLevel().getName())
                    + ",\"message\":" + quote(formatMessage(r))
                    + "}\n";
        }
    }

    public static void main(String[] args) {
        LogRecord record = new LogRecord(Level.WARNING,
                "лікар \"Рак\"\nзапізнюється");
        record.setInstant(Instant.parse("2026-12-22T07:15:00Z"));
        System.out.print(new Json().format(record));
    }
}
```
```output
{"time":"2026-12-22T07:15:00Z","level":"WARNING","message":"лікар \"Рак\"\nзапізнюється"}
```

Заразом зникла ін'єкція: перенос рядка всередині JSON екранований. (У робочому коді екранування віддають бібліотеці: наш метод знає лише чотири символи, а JSON вимагає екранувати всі керівні.) До таких записів додають **ідентифікатор запиту**: випадковий рядок, який народжується на вході й супроводжує запит через усі служби. Тоді з мільйона рядків одним пошуком дістають усю історію одного пацієнта. Технічно його кладуть у `ThreadLocal`, у світі SLF4J для цього є готовий `MDC`.

## SLF4J: мова, якою говорять усі

JUL ви побачите нечасто. Більшість бібліотек пише журнал через **SLF4J**. Це не журнал, а лише *фасад*: набір інтерфейсів. Хто насправді пише, вирішує застосунок, поклавши на classpath одну з реалізацій, найчастіше Logback або Log4j 2. Так усі сто залежностей пишуть в один журнал, хоча їхні автори ніколи не домовлялися. Наступний фрагмент потребує бібліотеки, тому тут не запускається:

```java
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

class Payments {
    private static final Logger log =
            LoggerFactory.getLogger(Payments.class);

    void pay(long orderId, int kopecks) {
        log.info("Оплата: замовлення {}, сума {}", orderId, kopecks);
        try {
            bank.charge(orderId, kopecks);
        } catch (BankException e) {
            log.error("Банк відмовив: замовлення {}", orderId, e);
        }
    }
}
```

Заповнювачі тут порожні, `{}`, і апострофи нікому не заважають. Рядок складається, лише якщо рівень увімкнено. А останній зайвий аргумент, якщо це виняток, друкується з повним слідом.

У самому JDK 9 з'явився свій фасад, `System.Logger`. Він потрібен авторам бібліотек, які не хочуть жодних залежностей. Без додаткових налаштувань він пише через JUL, а застосунок може спрямувати його куди завгодно через `ServiceLoader`:

```java run jvm
System.Logger log = System.getLogger("ua.clinic");
System.out.println(log.getName());
System.out.println(log.isLoggable(System.Logger.Level.INFO));
System.out.println(log.isLoggable(System.Logger.Level.DEBUG));
```
```output
ua.clinic
true
false
```

> [!WARNING]
> Наприкінці 2021 року в Log4j 2 знайшли вразливість Log4Shell. Бібліотека шукала в тексті повідомлення вирази `${…}` і виконувала їх, зокрема завантажувала код за адресою. Досить було надіслати такий рядок як ім'я користувача, і сервер, що просто *записав* його в журнал, опинявся в чужих руках. Не рятувало навіть те, що текст передавали окремим аргументом. Звідси два уроки: чужий текст не можна *виконувати* в жодному вигляді, а залежності треба вміти оновлювати за лічені години.

## Щоб диск не скінчився

Журнал росте вічно, а диск ні. Програма, яка впала, бо власний журнал зайняв усе місце, — класика жанру. Тому файли **обертають** (rotation): дописали до межі, почали новий, найстаріший видалили. У JUL це вміє `FileHandler`:

```java
new FileHandler("clinic-%g.log", 1_000_000, 5, true);
// шаблон імені, межа в байтах, скільки файлів, дописувати
```

П'ять файлів приблизно по мільйону байтів, і більше журнал не займе. На серверах у контейнерах часто не роблять і цього: програма пише у стандартний вивід, а збирає й обертає вже середовище.

> [!NOTE]
> На Android є власний журнал, `android.util.Log`, і його читає Logcat. Рівні ті самі: `Log.e`, `Log.w`, `Log.i`, `Log.d`. JUL там теж існує і пише туди ж. Правила про паролі діють і на телефоні.

:::exercise Чорна скринька
Подробиці потрібні тоді, коли сталося лихо, а решту часу заважають. Літаки вирішили це чорною скринькою, зробіть таку саму для журналу.

Напишіть обробник `BlackBox`, який пам'ятає останні `size` записів. Поки все гаразд, він мовчить. Коли приходить запис рівня `SEVERE`, він друкує рядок `--- що було перед збоєм ---`, потім усі збережені записи від найстарішого, а тоді сам цей запис. Після цього пам'ять очищується. Кожен запис друкується як рівень, пробіл, повідомлення.

@hint Для пам'яті підійде `ArrayDeque`: нові додаєте в кінець, а коли їх більше за `size`, прибираєте з початку.
@hint Чи це біда, показує `record.getLevel().intValue() >= Level.SEVERE.intValue()`.
@hint Сам запис `SEVERE` не займає місця серед `size` збережених: спершу перевіряйте рівень, а вже потім додавайте.

```java starter jvm
import java.util.*;
import java.util.logging.*;

public class Main {
    static class BlackBox extends Handler {
        private final int size;
        BlackBox(int size) { this.size = size; }

        @Override
        public void publish(LogRecord record) {
            // TODO
        }

        @Override public void flush() { }
        @Override public void close() { }
    }

    public static void main(String[] args) {
        Logger log = Logger.getLogger("ua.clinic.box");
        log.setUseParentHandlers(false);
        log.setLevel(Level.ALL);
        log.addHandler(new BlackBox(3));

        log.info("старт");
        log.fine("читаю розклад");
        log.fine("знайдено 14 лікарів");
        log.fine("відкриваю базу");
        log.severe("база не відповідає");
        log.fine("пробую запасну");
        log.severe("запасна теж мовчить");
    }
}
```
```java solution jvm
import java.util.*;
import java.util.logging.*;

public class Main {
    static class BlackBox extends Handler {
        private final int size;
        private final Deque<LogRecord> last = new ArrayDeque<>();
        BlackBox(int size) { this.size = size; }

        private static void print(LogRecord r) {
            System.out.println(r.getLevel() + " " + r.getMessage());
        }

        @Override
        public synchronized void publish(LogRecord record) {
            if (record.getLevel().intValue()
                    >= Level.SEVERE.intValue()) {
                System.out.println("--- що було перед збоєм ---");
                last.forEach(BlackBox::print);
                last.clear();
                print(record);
                return;
            }
            last.addLast(record);
            if (last.size() > size) last.removeFirst();
        }

        @Override public void flush() { }
        @Override public void close() { }
    }

    public static void main(String[] args) {
        Logger log = Logger.getLogger("ua.clinic.box");
        log.setUseParentHandlers(false);
        log.setLevel(Level.ALL);
        log.addHandler(new BlackBox(3));

        log.info("старт");
        log.fine("читаю розклад");
        log.fine("знайдено 14 лікарів");
        log.fine("відкриваю базу");
        log.severe("база не відповідає");
        log.fine("пробую запасну");
        log.severe("запасна теж мовчить");
    }
}
```
```output
--- що було перед збоєм ---
FINE читаю розклад
FINE знайдено 14 лікарів
FINE відкриваю базу
SEVERE база не відповідає
--- що було перед збоєм ---
FINE пробую запасну
SEVERE запасна теж мовчить
```
:::

## Підсумок

- Журнал пишуть для людини, якої поруч не було: коли, де, що і з чим сталося.
- Рівень визначає, хто має відреагувати. Поріг є і в логера, і в обробника, а незаданий успадковується за деревом імен.
- Дорогі повідомлення передавайте лямбдою або заповнювачами, виняток — окремим аргументом, цілим.
- Паролі, токени й особисті дані в журналі не бувають. Чужий текст очищайте від переносів рядка.
- У проєктах зазвичай пишуть через SLF4J, а реалізацію обирає застосунок.

Ми кілька разів згадали секрети: паролі, токени, хеші. Час поговорити, звідки вони беруться і чому `Random` для них не годиться.
