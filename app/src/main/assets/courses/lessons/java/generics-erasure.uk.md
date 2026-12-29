# Стирання типів і його наслідки

Маємо два списки: один для рядків, другий для чисел. Компілятор їх чітко розрізняє й сплутати не дасть. Запитаймо про те саме в JVM:

```java run
List<String> words = new ArrayList<>();
List<Integer> numbers = new ArrayList<>();
System.out.println(words.getClass() == numbers.getClass());
System.out.println(words.getClass().getName());
System.out.println(words.equals(numbers));
```
```output
true
java.util.ArrayList
true
```

Для JVM це той самий клас. Жодного `ArrayList<String>` під час виконання немає, є просто `ArrayList`. А третій рядок узагалі каже, що порожній список рядків дорівнює порожньому списку чисел.

Куди поділося те, що ми писали в кутових дужках? Його **стерли** (type erasure). Generics у Java живуть переважно в компіляторі: він перевіряє все, що ми обіцяли, а потім видаляє аргументи типів і лишає звичайний код. З цього одного рішення випливає ціла низка дивних заборон, і в цьому уроці ми їх не вивчатимемо напам'ять, а виведемо.

## Що робить компілятор

Візьмімо знайому коробку. Ось що ми пишемо:

```java
class Box<T> {
    private T value;
    void put(T value) { this.value = value; }
    T take() { return value; }
}

Box<String> box = new Box<>();
box.put("скло");
String s = box.take();
```

А ось що, по суті, потрапляє в байткод:

```java
class Box {
    private Object value;
    void put(Object value) { this.value = value; }
    Object take() { return value; }
}

Box box = new Box();
box.put("скло");
String s = (String) box.take();   // приведення вставив компілятор
```

Правил усього три:

1. Кожен параметр типу замінюють його **першою межею**. Немає межі — `Object`. Для `<T extends Comparable<T>>` поле матиме тип `Comparable`, для `<T extends Number>` — `Number`.
2. Кожен параметризований тип замінюють сирим: `List<String>` стає `List`.
3. Там, де результат використовують як конкретний тип, вставляють **приведення**.

Переконатися можна в байткоді. Утиліта `javap -c` показує для останнього рядка:

```text
invokevirtual Box.take:()Ljava/lang/Object;
checkcast     java/lang/String
astore_2
```

Ось воно, `checkcast`. Це та сама перевірка, яку до Java 5 програмісти писали руками. Тепер зрозуміло, чому в першому уроці розділу програма впала в циклі `for`, де ніякого приведення не видно: його дописав компілятор.

Отже, коробка з generics і коробка з `Object` після компіляції майже однакові. Різниця в тому, що компілятор *довів* правильність цих приведень. Якщо не було попереджень *unchecked*, жодне з них не впаде.

:::quiz
У що перетвориться поле `T value` класу `class Range<T extends Comparable<T>>` після стирання?
- [ ] `Object value`
- [x] `Comparable value`
- [ ] Поле того типу, який вказав користувач: `Integer value`, `String value`…
- [ ] `Comparable<T> value`
! Параметр замінюють першою межею, а в неї теж стирають аргументи. Окремої версії класу для кожного аргументу не існує: клас один на всіх, тож типу користувача в ньому бути не може.
:::

## Чому саме так

Інші мови обрали інакше. C# 2.0 додав generics із повною підтримкою в середовищі виконання: там `List<string>` і `List<int>` — різні типи й під час роботи. Чому Java не зробила так само?

Причина в 2004 році. На той час Java мала величезну кількість скомпільованих бібліотек, і багато з них приймали й повертали `List`. Якби новий `ArrayList<String>` був *іншим* класом, ніж старий `ArrayList`, то стара бібліотека й новий код не змогли б обмінюватися списками. Довелося б чекати, доки весь світ перепише свої бібліотеки, причому одночасно. (У C# з'явилися окремі нові колекції поряд зі старими. Мова була молодша, і це минулося легше.)

Стирання дало змогу додати параметри до `ArrayList`, `Map`, `Comparable` так, що старий скомпільований код узагалі нічого не помітив. Бібліотеки переходили на generics кожна своїм темпом. Ціна цього — усе, про що йтиметься далі.

> [!NOTE]
> Звідси ж і заборона на `Box<int>`. Якщо поле після стирання має тип `Object`, то `int` туди просто не покласти: це не посилання. Доводиться пакувати в `Integer`.

## Місток, якого ви не писали

Стирання створює одну технічну проблему, і розв'язано її дуже елегантно. Погляньте на запис із порівнянням:

```java run
import java.lang.reflect.Method;
import java.util.*;

public class Main {
    record Version(int major, int minor) implements Comparable<Version> {
        public int compareTo(Version other) {
            int byMajor = Integer.compare(major, other.major);
            return byMajor != 0 ? byMajor : Integer.compare(minor, other.minor);
        }
    }

    public static void main(String[] args) {
        List<String> found = new ArrayList<>();
        for (Method m : Version.class.getDeclaredMethods()) {
            if (!m.getName().equals("compareTo")) continue;
            found.add(m.getParameterTypes()[0].getSimpleName()
                    + ", місток: " + m.isBridge());
        }
        Collections.sort(found);
        for (String line : found) System.out.println(line);
    }
}
```
```output
Object, місток: true
Version, місток: false
```

(Тут ми розпитуємо клас про його власні методи; це *рефлексія*, їй присвячено окремий розділ.) Ми написали один `compareTo`, а в класі їх два! Звідки другий?

Інтерфейс `Comparable<T>` після стирання вимагає методу `compareTo(Object)`. А ми написали `compareTo(Version)`. Для JVM це методи з *різними* сигнатурами, тож наш нічого не перевизначав би, і сортування його не знайшло б. Тому компілятор дописує **метод-місток** (bridge method):

```java
public int compareTo(Object other) {
    return compareTo((Version) other);   // виклик нашого методу
}
```

Поліморфізм врятовано. І ще одна деталь: у містку є приведення. Якщо хтось через сирий тип передасть туди не ту річ, вибухне саме воно:

```java run jvm throws
public class Main {
    record Version(int major) implements Comparable<Version> {
        public int compareTo(Version other) {
            return Integer.compare(major, other.major);
        }
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    public static void main(String[] args) {
        Comparable raw = new Version(21);
        System.out.println(raw.compareTo("17"));
    }
}
```
```output
Exception in thread "main" java.lang.ClassCastException: class java.lang.String cannot be cast to class Main$Version (java.lang.String is in module java.base of loader 'bootstrap'; Main$Version is in unnamed module of loader 'app')
	at Main$Version.compareTo(Main.java:2)
	at Main.main(Main.java:11)
```

Трасування вказує на рядок 2, де оголошено сам запис. Якщо побачите `ClassCastException` на рядку з назвою класу, тепер ви знаєте: це місток.

## Чого не можна, і чому

Тепер складімо список заборон. Для кожної ставте одне запитання: *чи знатиме JVM під час виконання, що таке T?*

```java compile-fail
import java.util.*;

class Pool<T> {
    T fresh = new T();              // якого класу створити об'єкт?
    T[] slots = new T[10];          // масив чого?

    boolean owns(Object o) {
        return o instanceof T;      // порівняти з чим?
    }
}

class Printer {
    void print(List<String> list) {}
    void print(List<Integer> list) {}   // той самий print(List)
}

class Failure<T> extends Exception {}   // catch не розрізнить
```

| Заборонено | Причина |
|---|---|
| `new T()` | клас невідомий; `Object` створювати безглуздо |
| `new T[10]`, `new List<String>[10]` | масив мусить пам'ятати точний тип елементів, а його стерто |
| `o instanceof T`, `o instanceof List<String>` | перевіряти нема чого, JVM бачить тільки `List` |
| `T.class`, `List<String>.class` | такого класу не існує |
| `print(List<String>)` поряд із `print(List<Integer>)` | після стирання це два однакові методи |
| `class Failure<T> extends Exception` | `catch (Failure<String> e)` не відрізнити від `catch (Failure<Integer> e)` |
| `static T value` | поле одне на всі `Box<…>`, як ми бачили в уроці про обмеження |

Для перевірки «чи це взагалі список» пишіть `o instanceof List<?>`: маска чесно зізнається, що про елементи нічого не відомо.

> [!DEEP]
> Іноді `instanceof` з аргументом типу все ж дозволено. Починаючи з Java 16 для змінної `Collection<String> c` можна написати `c instanceof List<String>`. Компілятор сам доводить: якщо це колекція рядків і водночас список, то список саме рядків. JVM перевіряє лише `List`. А от для `Object o` довести нічого не можна, і ви побачите «Object cannot be safely cast to List<String>».

### Масив із T: як це обходять

Масив для узагальненого стека все-таки потрібен. Найпоширеніший обхід — створити `Object[]` і привести:

```java run jvm throws
public class Main {
    static class Pool<T> {
        @SuppressWarnings("unchecked")
        final T[] slots = (T[]) new Object[2];

        T first() { return slots[0]; }
    }

    public static void main(String[] args) {
        Pool<String> pool = new Pool<>();
        pool.slots[0] = "а";
        System.out.println(pool.first());
        String[] all = pool.slots;
        System.out.println(all.length);
    }
}
```
```output
Exception in thread "main" java.lang.ClassCastException: class [Ljava.lang.Object; cannot be cast to class [Ljava.lang.String; ([Ljava.lang.Object; and [Ljava.lang.String; are in module java.base of loader 'bootstrap')
	at Main.main(Main.java:11)
```

Приведення `(T[])` саме нічого не перевіряє: після стирання це приведення до `Object[]`. Усередині класу все працює, бо там `slots` і є `Object[]`. А ззовні компілятор вірить, що це `String[]`, і вставляє перевірку, якої масив не витримує, причому вже на рядку 11, де ми лише хотіли записати елемент. (Запис `[Ljava.lang.String;` — це внутрішнє ім'я типу «масив рядків».)

Висновок: такий масив має бути `private` і ніколи не виходити назовні. Саме так зроблено в `ArrayList`: у ньому лежить `Object[]`, а приведення сховане в одному внутрішньому методі. У наступному уроці ми зробимо так само.

:::quiz
Чому приведення `(T) object` всередині узагальненого класу компілюється лише з попередженням, а не перевіряється?
- [ ] Компілятор довів, що воно завжди правильне
- [ ] Перевірку вимкнено заради швидкості
- [x] Після стирання перевіряти нема з чим: `T` перетворилося на `Object` або межу
- [ ] Перевірка відбудеться в конструкторі класу
! JVM виконує `checkcast` лише до реального класу. Справжнього значення `T` в байткоді немає, тому помилковий об'єкт пройде далі й вибухне там, де його використають як конкретний тип. Попередження *unchecked* якраз про це.
:::

## Забруднення купи

Коли змінна типу `List<String>` вказує на список, де насправді є не рядки, кажуть про **забруднення купи** (heap pollution). Без попередження компілятора таке статися не може. Є три способи до нього дійти: сирі типи, неперевірювані приведення та методи зі змінною кількістю аргументів.

Третій найменш очевидний. Метод `T... items` отримує аргументи *масивом*, а масивів узагальнених типів не буває. Тож для `List<String>... lists` компілятор створює просто `List[]` і попереджає: «Possible heap pollution from parameterized vararg type».

Чи небезпечно це насправді, залежить від методу. Якщо він лише *читає* елементи масиву, усе гаразд. Якщо щось у масив записує або віддає його назовні — ні. Ось метод, який масив віддає:

```java run jvm throws
public class Main {
    static <T> T[] toArray(T... items) {
        return items;                 // масив виходить назовні
    }

    static <T> T[] pair(T first, T second) {
        return toArray(first, second);
    }

    public static void main(String[] args) {
        String[] direct = toArray("а", "б");
        System.out.println(direct.length);
        String[] nested = pair("а", "б");
        System.out.println(nested.length);
    }
}
```
```output
2
Exception in thread "main" java.lang.ClassCastException: class [Ljava.lang.Object; cannot be cast to class [Ljava.lang.String; ([Ljava.lang.Object; and [Ljava.lang.String; are in module java.base of loader 'bootstrap')
	at Main.main(Main.java:13)
```

Масив для `T...` створює той, хто *викликає* метод. У першому виклику компілятор знає, що `T` — це `String`, і створює `String[]`. А всередині `pair` справжній тип уже стерто, тож там з'являється `Object[]`. Назовні він виходить під виглядом `String[]`, і вставлена перевірка це викриває.

Наш `toArray` заслужив своє попередження. Проте компілятор не аналізує, що метод робить із масивом, і так само попереджає про цілком безпечні. За такий метод автор може поручитися анотацією `@SafeVarargs`:

```java run
import java.util.*;

public class Main {
    @SafeVarargs
    static <T> List<T> concat(List<? extends T>... parts) {
        List<T> result = new ArrayList<>();
        for (List<? extends T> part : parts) result.addAll(part);
        return result;
    }

    public static void main(String[] args) {
        List<Number> all = concat(List.of(1, 2), List.of(0.5), List.of(7L));
        System.out.println(all);
    }
}
```
```output
[1, 2, 0.5, 7]
```

Анотація нічого не виправляє, вона лише прибирає попередження у вас і в усіх, хто метод викликає. Ставте її, коли справді перевірили. Дозволена вона там, де метод не можна перевизначити: на `static`, `final`, `private` методах і конструкторах. Інакше нащадок міг би порушити вашу обіцянку.

## Повернути тип: токен Class<T>

Якщо JVM не знає `T`, їй можна про нього *сказати*. Для цього передають об'єкт `Class`: літерал `String.class` має тип `Class<String>`, тобто значення й тип пов'язані між собою. Такий параметр називають **токеном типу**.

```java run
import java.util.*;

public class Main {
    static class Registry {
        private final Map<Class<?>, Object> services = new HashMap<>();

        <T> void put(Class<T> type, T service) {
            services.put(type, service);
        }

        <T> T get(Class<T> type) {
            return type.cast(services.get(type));
        }
    }

    public static void main(String[] args) {
        Registry registry = new Registry();
        registry.put(String.class, "uk");
        registry.put(Integer.class, 30);

        String language = registry.get(String.class);
        int timeout = registry.get(Integer.class);
        System.out.println(language + " " + timeout);
        System.out.println(registry.get(Double.class));
    }
}
```
```output
uk 30
null
```

Один словник зберігає значення різних типів, а приведень у коді користувача немає. Метод `type.cast(…)` — справжня перевірка: на відміну від `(T)`, він знає, з чим порівнювати. Так само `type.isInstance(o)` замінює заборонений `o instanceof T`. Цей прийом ви зустрінете всюди: в Android це `getSystemService(LocationManager.class)`, у бібліотеках для JSON — `fromJson(text, User.class)`.

## Стерто, та не все

Токен має межу: `List<String>.class` не існує. Як тоді бібліотека JSON дізнається, що їй потрібен саме список *користувачів*?

Виявляється, стирають типи **у коді й об'єктах**, а от в **оголошеннях** вони лишаються. Клас-файл має атрибут `Signature`, де записано, що поле мало тип `List<String>` або що клас успадковує `Base<Integer>`. JVM його ігнорує, але рефлексія прочитати може. На цьому збудовано гарний трюк:

```java run
import java.lang.reflect.*;
import java.util.*;

public class Main {
    abstract static class TypeRef<T> {
        final Type type;

        TypeRef() {
            ParameterizedType parent =
                    (ParameterizedType) getClass().getGenericSuperclass();
            type = parent.getActualTypeArguments()[0];
        }
    }

    public static void main(String[] args) {
        TypeRef<?> ref = new TypeRef<Map<String, List<Integer>>>() {};
        System.out.println(ref.type);
    }
}
```
```output
java.util.Map<java.lang.String, java.util.List<java.lang.Integer>>
```

Уся сіль у фігурних дужках `{}` наприкінці. Вони створюють **анонімний підклас**, і в його оголошенні записано: «успадковує `TypeRef<Map<String, List<Integer>>>`». Оголошення не стирають! Конструктор питає в класу, хто його предок, і дістає аргумент. Під назвами `TypeToken` (Gson) і `TypeReference` (Jackson) цей трюк працює в мільйонах застосунків.

:::quiz
Чому `new TypeRef<List<String>>() {}` зберігає аргумент типу, а `new ArrayList<String>()` — ні?
- [ ] `TypeRef` абстрактний, а абстрактні класи не стирають
- [ ] `ArrayList` видаляє інформацію у своєму конструкторі
- [ ] Анонімні класи JVM виконує в особливому режимі
- [x] У першому випадку оголошується новий клас, і тип записано в його оголошенні
! Об'єкт не зберігає аргументів типу ніколи. Але оголошення класу «я успадковую `TypeRef<List<String>>`» лишається в клас-файлі. `new ArrayList<String>()` нового класу не оголошує, тож записати тип немає куди.
:::

:::exercise Фільтр за типом
Напишіть метод `only(items, type)`, який із довільного списку вибирає елементи заданого класу й повертає їх як список **саме цього типу**. Порядок зберігається, `null` не потрапляє нікуди.

`main` готовий: він сумує числа й з'єднує рядки, не роблячи жодного приведення. Програма має надрукувати `15` і `Київ-Одеса`. Приведення `(T)` та `@SuppressWarnings` не використовуйте.

@hint Сигнатура: `static <T> List<T> only(List<?> items, Class<T> type)`.
@hint Замість `item instanceof T` пишіть `type.isInstance(item)`. Для `null` він повертає `false`.
@hint Перетворити `Object` на `T` без попередження вміє `type.cast(item)`.

```java starter
import java.util.*;

public class Main {
    static <T> List<T> only(List<?> items, Class<T> type) {
        List<T> result = new ArrayList<>();
        // TODO
        return result;
    }

    public static void main(String[] args) {
        List<Object> mixed = new ArrayList<>();
        Collections.addAll(mixed, "Київ", 7, null, 2.5, "Одеса", 8);

        int sum = 0;
        for (int n : only(mixed, Integer.class)) sum += n;
        System.out.println(sum);
        System.out.println(String.join("-", only(mixed, String.class)));
    }
}
```
```java solution
import java.util.*;

public class Main {
    static <T> List<T> only(List<?> items, Class<T> type) {
        List<T> result = new ArrayList<>();
        for (Object item : items) {
            if (type.isInstance(item)) result.add(type.cast(item));
        }
        return result;
    }

    public static void main(String[] args) {
        List<Object> mixed = new ArrayList<>();
        Collections.addAll(mixed, "Київ", 7, null, 2.5, "Одеса", 8);

        int sum = 0;
        for (int n : only(mixed, Integer.class)) sum += n;
        System.out.println(sum);
        System.out.println(String.join("-", only(mixed, String.class)));
    }
}
```
```output
15
Київ-Одеса
```
:::

## Підсумок

- Після компіляції `T` перетворюється на першу межу або `Object`, а компілятор вставляє потрібні приведення. Клас один на всі аргументи.
- Так зробили заради сумісності: старий скомпільований код і новий обмінюються тими самими колекціями.
- Методи-містки узгоджують ваш `compareTo(Version)` зі стертим `compareTo(Object)`.
- Усе, що потребує знати `T` під час виконання (`new T()`, `new T[]`, `instanceof T`), заборонено.
- Тип можна передати явно токеном `Class<T>` або зберегти в оголошенні підкласу, як робить `TypeReference`.

Теорії досить. У наступному уроці напишемо власні стек, зв'язаний список і кеш, і все вивчене про параметри, межі, маски та стирання знадобиться одразу.
