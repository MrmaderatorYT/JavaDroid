# Анотації

Форма реєстрації: ім'я не може бути порожнім, вік — від 14 до 120, пароль — щонайменше 8 символів. Класична перевірка виглядає так:

```java
static List<String> check(SignUp form) {
    List<String> errors = new ArrayList<>();
    if (form.name == null || form.name.isBlank())
        errors.add("name: порожнє");
    if (form.age < 14 || form.age > 120)
        errors.add("age: має бути від 14 до 120");
    // … ще вісім полів, а потім ще двадцять форм
    return errors;
}
```

Правило про вік живе за сто рядків від самого віку. Додасте поле — забудете про перевірку. Хотілося б написати вимогу там, де вона має сенс, просто над полем:

```java
@NotBlank String name;
@Range(min = 14, max = 120) int age;
```

До кінця уроку ці два рядки запрацюють. Але спершу треба позбутися найпоширенішої помилки: думки, що анотація щось *робить*.

## Наліпка на коробці

**Анотація** — це наліпка. На коробці написано «крихке». Наліпка не ловить коробку, коли та падає. Вона має сенс лише тому, що вантажник її *читає* й поводиться обережніше. Зніміть вантажника, і напис перетвориться на прикрасу.

У Java читачів буває троє:

```text
 @Анотація у тексті
      │
      ├─▶ компілятор           @Override, @FunctionalInterface
      ├─▶ генератор коду       Dagger, Room, Lombok
      │   (під час компіляції)
      └─▶ програма             JUnit, Spring, наш валідатор
          (рефлексія)
```

Вбудовані анотації, які ви вже зустрічали, читає компілятор:

| Анотація | Що каже |
|---|---|
| `@Override` | «я перевизначаю метод предка», інакше помилка |
| `@FunctionalInterface` | «тут рівно один абстрактний метод» |
| `@Deprecated` | «не користуйтеся цим»; `since` каже відколи, `forRemoval = true` обіцяє видалення |
| `@SuppressWarnings("unchecked")` | «я знаю про попередження, не показуй» |
| `@SafeVarargs` | «з узагальненим varargs я поводжуся безпечно» |

```java compile-fail
class Report {
    @Override
    public String tostring() { return "звіт"; }
}
```

Тут компілятор відмовиться збирати програму: `method does not override or implement a method from a supertype`. Без наліпки він промовчав би, а ви довго шукали б, чому друкується `Report@1b6d3586`.

## Власна анотація

Оголошення схоже на інтерфейс, тільки зі знаком `@`. Методи без параметрів описують **елементи**, тобто дані на наліпці:

```java
@interface Range {
    int min() default 0;       // є значення за замовчуванням
    int max();                 // обов'язковий
}
```

Тип елемента може бути лише таким, що його можна записати просто у файл класу: примітив, `String`, `Class`, enum, інша анотація або масив із цього. Значення має бути сталою, відомою під час компіляції, і ніколи `null`:

```java compile-fail
@interface Range { int max(); }

class Form {
    static int limit = readLimit();
    static int readLimit() { return 120; }

    @Range(max = limit)        // не стала!
    int age;
}
```

Компілятор відповість `element value must be a constant expression`. Воно й логічно: наліпку клеять на фабриці, а `limit` стане відомим лише в крамниці.

Є приємне скорочення. Якщо елемент зветься `value` і ви задаєте тільки його, ім'я можна не писати: `@Column("user_name")` замість `@Column(value = "user_name")`. А масив з одного елемента можна писати без фігурних дужок.

### Чому моя анотація не працює

Прикрасьмо клас і спробуймо прочитати наліпку рефлексією:

```java run
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;

public class Main {
    @interface Silent { String value(); }

    @Retention(RetentionPolicy.RUNTIME)
    @interface Loud { String value(); }

    @Silent("тс-с-с")
    @Loud("агов")
    static class Box { }

    public static void main(String[] args) {
        System.out.println(Box.class.getAnnotation(Silent.class));
        System.out.println(Box.class.getAnnotation(Loud.class).value());
        System.out.println(Box.class.getAnnotations().length);
    }
}
```
```output
null
агов
1
```

Перша анотація зникла безслідно. Річ у тому, *доки живе* наліпка, і це визначає **`@Retention`**:

| Політика | Де анотація є | Кому потрібна |
|---|---|---|
| `SOURCE` | лише в тексті | компіляторові та генераторам коду |
| `CLASS` | ще й у файлі `.class` | інструментам, що читають байткод |
| `RUNTIME` | доступна рефлексії | самій програмі |

Якщо нічого не вказати, діє `CLASS`. Саме тому `getAnnotation` повернув `null`, хоча у файлі класу наліпка була. Забутий `@Retention(RUNTIME)` — помилка номер один у кожного, хто пише першу анотацію: усе компілюється, нічого не падає, просто нічого не відбувається.

Друга корисна мітка — **`@Target`**. Вона обмежує, куди можна клеїти: `TYPE`, `FIELD`, `METHOD`, `PARAMETER`, `CONSTRUCTOR` тощо. З нею безглузде використання спинить компілятор:

```java compile-fail
import java.lang.annotation.ElementType;
import java.lang.annotation.Target;

@Target(ElementType.FIELD)
@interface NotBlank { }

@NotBlank                      // клас не поле
class Form { }
```

Анотації, що описують анотації, звуться **метаанотаціями**. Їх лише кілька, і дві найважливіші ви вже знаєте.

:::quiz
Ви написали `@interface Audit { }`, позначили нею метод, а `method.isAnnotationPresent(Audit.class)` повертає `false`. Найімовірніша причина?
- [ ] Анотація без елементів вважається порожньою і не зберігається
- [ ] Метод приватний, тож спершу потрібен `setAccessible(true)`
- [x] Бракує `@Retention(RetentionPolicy.RUNTIME)`
- [ ] Бракує `@Target(ElementType.METHOD)`
! Без явної політики анотація лишається у файлі класу, але рефлексія її не бачить. Без `@Target` клеїти якраз можна майже будь-куди. Порожні анотації-мітки цілком звичні, а для читання анотацій доступ відчиняти не треба.
:::

## Валідатор

Маємо все потрібне. Напишімо дві анотації та «вантажника», який їх читає:

```java run
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.lang.reflect.Field;
import java.util.List;
import java.util.TreeSet;

public class Main {
    @Retention(RetentionPolicy.RUNTIME)
    @Target(ElementType.FIELD)
    @interface NotBlank { }

    @Retention(RetentionPolicy.RUNTIME)
    @Target(ElementType.FIELD)
    @interface Range {
        int min() default 0;
        int max();
    }

    static class SignUp {
        @NotBlank String name;
        @Range(min = 14, max = 120) int age;
        String about;                       // без вимог

        SignUp(String name, int age) {
            this.name = name;
            this.age = age;
        }
    }

    static List<String> validate(Object form)
            throws IllegalAccessException {
        var errors = new TreeSet<String>();  // сталий порядок
        for (Field field : form.getClass().getDeclaredFields()) {
            field.setAccessible(true);
            Object value = field.get(form);

            if (field.isAnnotationPresent(NotBlank.class)
                    && (value == null || value.toString().isBlank())) {
                errors.add(field.getName() + ": порожнє");
            }
            Range range = field.getAnnotation(Range.class);
            if (range != null) {
                int number = (int) value;
                if (number < range.min() || number > range.max()) {
                    errors.add(field.getName() + ": " + number
                            + " не в межах " + range.min()
                            + "–" + range.max());
                }
            }
        }
        return List.copyOf(errors);
    }

    public static void main(String[] args) throws Exception {
        System.out.println(validate(new SignUp("Оля", 30)));
        System.out.println(validate(new SignUp("  ", 7)));
    }
}
```
```output
[]
[age: 7 не в межах 14–120, name: порожнє]
```

Валідатор нічого не знає про `SignUp`. Додайте двадцять форм, і жодного рядка перевірок писати не доведеться. Правило стоїть над полем, його видно з першого погляду, забути про нього важче. Приблизно так і працює Jakarta Validation у великих вебзастосунках, тільки правил там кількадесят.

> [!DEEP]
> Що таке `range`, у якого ми викликаємо `min()`? Класу, що реалізує `Range`, ви не писали. У файлі класу лежать лише пари «ім'я — значення», а бібліотека рефлексії при читанні створює на льоту об'єкт-посередник, який відповідає на виклик `min()` значенням із мапи. Це динамічний проксі, і наступний урок навчить вас робити такі самі.

### Де мають бути перевірки

Анотації легко перетворити на другу мову програмування. Коли бачите `@If(field = "country", is = "UA", then = @Required)`, час зупинитися: логіка, яку не можна ні налагодити, ні протестувати окремо, повинна жити у звичайному коді. Наліпка добра для коротких тверджень про *одну* річ: «обов'язкове», «від 1 до 100», «колонка зветься так».

:::quiz
Що зміниться в роботі програми, якщо видалити валідатор, а анотації `@NotBlank` і `@Range` над полями лишити?
- [x] Нічого не перевірятиметься, але програма збиратиметься й працюватиме
- [ ] Компілятор попередить, що анотації ніхто не читає
- [ ] JVM сама перевірятиме значення, коли їх присвоюють
- [ ] Програма впаде з помилкою під час завантаження класу
! Анотація — це дані. Без коду, який їх читає, вона не має жодного ефекту. JVM не знає змісту ваших анотацій і нічого не робить від їхнього імені.
:::

## Успадкування та повторення

Ще дві метаанотації трапляються рідше, але без них поведінка може здивувати.

**`@Inherited`**: за замовчуванням нащадок наліпки предка не отримує. Ця метаанотація змінює правило, проте діє *лише для класів і лише через `extends`*. На інтерфейси та перевизначені методи вона не впливає.

**`@Repeatable`** дозволяє клеїти ту саму анотацію кілька разів. Для цього оголошують ще й анотацію-контейнер, куди компілятор складе всі примірники:

```java run
import java.lang.annotation.Inherited;
import java.lang.annotation.Repeatable;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;

public class Main {
    @Inherited
    @Retention(RetentionPolicy.RUNTIME)
    @interface Audited { }

    @Retention(RetentionPolicy.RUNTIME)
    @interface Table { String value(); }

    @Retention(RetentionPolicy.RUNTIME)
    @interface Schedules { Schedule[] value(); }

    @Repeatable(Schedules.class)
    @Retention(RetentionPolicy.RUNTIME)
    @interface Schedule { String day(); int hour() default 9; }

    @Audited @Table("base")
    static class Job { }

    @Schedule(day = "пн")
    @Schedule(day = "пт", hour = 18)
    static class Backup extends Job { }

    public static void main(String[] args) {
        Class<?> type = Backup.class;
        System.out.println(type.isAnnotationPresent(Audited.class));
        System.out.println(type.isAnnotationPresent(Table.class));

        for (Schedule s : type.getAnnotationsByType(Schedule.class)) {
            System.out.println(s.day() + " о " + s.hour());
        }
        System.out.println(type.getAnnotation(Schedule.class));
    }
}
```
```output
true
false
пн о 9
пт о 18
null
```

Останній рядок — та сама пастка. Коли примірників кілька, на класі висить контейнер `Schedules`, а окремої `Schedule` формально немає. Користуйтеся `getAnnotationsByType`: він зазирає і в контейнер.

## Генерування коду під час компіляції

Рефлексія має дві вади: коштує часу під час роботи й знаходить помилки запізно. Друга група читачів анотацій працює інакше. **Обробник анотацій** (annotation processor) — це додаток до компілятора. Компілятор показує йому позначені елементи, а той може або поскаржитися, або *написати новий файл*:

```text
 раунд 1:  ваші файли ─▶ обробник ─▶ UserDao_Impl.java
 раунд 2:  UserDao_Impl.java ─▶ обробник ─▶ нічого нового
           компіляція всього разом ─▶ .class
```

Раунди повторюються, доки з'являються нові файли: згенерований код теж може містити анотації. Сам обробник виглядає приблизно так:

```java
@SupportedAnnotationTypes("app.Entity")
public class EntityProcessor extends AbstractProcessor {
    @Override
    public boolean process(Set<? extends TypeElement> annotations,
                           RoundEnvironment round) {
        for (Element e : round.getElementsAnnotatedWith(Entity.class)) {
            if (e.getKind() != ElementKind.CLASS) {
                processingEnv.getMessager().printMessage(
                        Diagnostic.Kind.ERROR, "лише для класів", e);
            }
            // processingEnv.getFiler().createSourceFile(...)
        }
        return true;
    }
}
```

Зверніть увагу: тут немає `Class` і `Field`, а є `Element`. Класи ще не скомпільовано, завантажити їх неможливо, обробник бачить лише структуру тексту.

| | Рефлексія | Обробник анотацій |
|---|---|---|
| Коли працює | під час виконання | під час компіляції |
| Помилку видно | у користувача | у вас на екрані |
| Швидкість роботи | є накладні витрати | звичайний код, витрат немає |
| Складність | кілька рядків | окремий модуль і збірка |
| Хто так робить | JUnit, Spring, Gson | Room, Dagger, MapStruct |

На Android другий шлях особливо популярний: рефлексія там сповільнює старт і погано дружить зі стисканням коду. Дещо окремо стоїть Lombok: він не створює нових файлів, а змінює внутрішнє дерево компілятора, використовуючи непублічні можливості.

:::quiz
Бібліотека перевіряє SQL-запит усередині `@Query("SELECT * FROM usr")` і відмовляється збирати проєкт, бо таблиці `usr` немає. Як вона це робить?
- [ ] Через рефлексію в статичному блоці
- [ ] Завдяки `@Retention(RUNTIME)` JVM перевіряє рядок при завантаженні класу
- [x] Це обробник анотацій, що працює всередині компілятора
- [ ] Компілятор Java знає синтаксис SQL
! Помилка з'явилася *під час збірки*, отже, код програми ще не виконувався. Таке вміє лише обробник анотацій. Так працює Room на Android. Рефлексія виявила б помилку вже після запуску.
:::

:::exercise Таблиця з класу
Напишіть метод `ddl(Class<?> type)`, який будує команду створення таблиці з анотацій. Клас позначено `@Table("ім'я")`, поля — `@Column(order, name, type, key)`.

- Поля без `@Column` пропускайте.
- Колонки йдуть за зростанням `order`, бо порядок полів у рефлексії не гарантовано.
- Якщо `name` порожній рядок, візьміть ім'я самого поля.
- Для `key = true` допишіть ` PRIMARY KEY` після типу.
- Якщо клас не має `@Table`, киньте `IllegalArgumentException` з текстом `немає @Table: ` та простим іменем класу.

Формат: `CREATE TABLE users (id INTEGER PRIMARY KEY, email TEXT)`.

@hint Зберіть поля з `@Column` у список і відсортуйте: `Comparator.comparingInt(f -> f.getAnnotation(Column.class).order())`.
@hint Для ком згодиться `StringJoiner(", ", "CREATE TABLE … (", ")")`.

```java starter
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;

public class Main {
    @Retention(RetentionPolicy.RUNTIME)
    @interface Table { String value(); }

    @Retention(RetentionPolicy.RUNTIME)
    @interface Column {
        int order();
        String name() default "";
        String type() default "TEXT";
        boolean key() default false;
    }

    @Table("users")
    static class User {
        @Column(order = 2) String email;
        @Column(order = 3, name = "birth_year", type = "INTEGER") int year;
        @Column(order = 1, type = "INTEGER", key = true) long id;
        boolean selected;
    }

    static class Plain { }

    static String ddl(Class<?> type) {
        return "TODO";
    }

    public static void main(String[] args) {
        System.out.println(ddl(User.class));
        try {
            System.out.println(ddl(Plain.class));
        } catch (IllegalArgumentException e) {
            System.out.println(e.getMessage());
        }
    }
}
```
```java solution
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.StringJoiner;

public class Main {
    @Retention(RetentionPolicy.RUNTIME)
    @interface Table { String value(); }

    @Retention(RetentionPolicy.RUNTIME)
    @interface Column {
        int order();
        String name() default "";
        String type() default "TEXT";
        boolean key() default false;
    }

    @Table("users")
    static class User {
        @Column(order = 2) String email;
        @Column(order = 3, name = "birth_year", type = "INTEGER") int year;
        @Column(order = 1, type = "INTEGER", key = true) long id;
        boolean selected;
    }

    static class Plain { }

    static String ddl(Class<?> type) {
        Table table = type.getAnnotation(Table.class);
        if (table == null) {
            throw new IllegalArgumentException(
                    "немає @Table: " + type.getSimpleName());
        }
        List<Field> fields = new ArrayList<>();
        for (Field field : type.getDeclaredFields()) {
            if (field.isAnnotationPresent(Column.class)) fields.add(field);
        }
        fields.sort(Comparator.comparingInt(
                f -> f.getAnnotation(Column.class).order()));

        var sql = new StringJoiner(", ",
                "CREATE TABLE " + table.value() + " (", ")");
        for (Field field : fields) {
            Column column = field.getAnnotation(Column.class);
            String name = column.name().isEmpty()
                    ? field.getName() : column.name();
            sql.add(name + " " + column.type()
                    + (column.key() ? " PRIMARY KEY" : ""));
        }
        return sql.toString();
    }

    public static void main(String[] args) {
        System.out.println(ddl(User.class));
        try {
            System.out.println(ddl(Plain.class));
        } catch (IllegalArgumentException e) {
            System.out.println(e.getMessage());
        }
    }
}
```
```output
CREATE TABLE users (id INTEGER PRIMARY KEY, email TEXT, birth_year INTEGER)
немає @Table: Plain
```
:::

Ви щойно написали серцевину ORM, бібліотеки, що пов'язує класи з таблицями бази даних. Решта тисяч її рядків займається крайовими випадками.

## Підсумок

- Анотація — це дані біля елемента програми. Діє не вона, а той, хто її читає: компілятор, генератор коду чи ваша програма.
- Для читання рефлексією потрібна політика `RUNTIME`. Без неї анотація мовчки невидима.
- `@Target` не дає клеїти анотацію куди не слід, `@Inherited` передає її класам-нащадкам, `@Repeatable` дозволяє кілька примірників.
- Значення елементів — лише сталі часу компіляції, і ніколи `null`.
- Обробник анотацій переносить роботу з часу виконання в час компіляції: швидше, з ранніми помилками, але складніше.

Залишилася загадка: звідки взявся об'єкт, який відповідав на `range.min()`? У наступному уроці ми створимо такі об'єкти власноруч і перехопимо будь-який виклик.
