# Незмінні колекції, види та Collections

Клас `Team` дбає про свої дані. Поле приватне, сетера немає, є лише метод, що дозволяє подивитися на склад:

```java run
import java.util.ArrayList;
import java.util.List;

public class Main {
    static class Team {
        private final List<String> players = new ArrayList<>();

        void join(String name) {
            if (players.size() == 3) {
                throw new IllegalStateException("команда повна");
            }
            players.add(name);
        }

        List<String> players() { return players; }
    }

    public static void main(String[] args) {
        Team team = new Team();
        team.join("Ірина");
        team.join("Марко");

        List<String> list = team.players();
        list.add("Зайвий 1");
        list.add("Зайвий 2");
        list.remove("Ірина");
        System.out.println(team.players());
    }
}
```
```output
[Марко, Зайвий 1, Зайвий 2]
```

Правило «не більше трьох» обійдено, капітанку вигнано, а в класі `Team` ніхто нічого не порушив. Метод віддав не список, а *ключі від нього*. Слово `final` не допомогло: воно забороняє замінити посилання, а не вміст.

Виходів кілька, і вони різні на смак: копія, вид і незмінна колекція. Їх постійно плутають, тож розкладімо все по поличках.

## Вид: вікно з ґратами

`Collections.unmodifiableList(list)` повертає обгортку. Вона читає з оригіналу, а на будь-яку спробу змінити щось кидає `UnsupportedOperationException`:

```java run
List<String> original = new ArrayList<>(List.of("а", "б"));
List<String> view = Collections.unmodifiableList(original);
List<String> copy = List.copyOf(original);

try {
    view.add("в");
} catch (UnsupportedOperationException e) {
    System.out.println("через вікно не можна");
}

original.add("в");            // а господар може
System.out.println("вид:   " + view);
System.out.println("копія: " + copy);
```
```output
через вікно не можна
вид:   [а, б, в]
копія: [а, б]
```

Ось уся різниця між **видом** і **копією**. Вид — це вікно: елементів у ньому немає, видно те, що відбувається в кімнаті *зараз*. Копія — фотографія: кімната живе далі, знімок не змінюється.

Для `Team` підійде будь-що з двох. Вид дешевий, O(1), і завжди свіжий. Копія коштує O(n), зате читач може спокійно зберегти її й не боятися змін за спиною. Слово *unmodifiable* означає «ти не можеш змінити», а не «ніхто не змінить».

:::quiz
Метод повертає `Collections.unmodifiableList(items)`. Той, хто викликав, отримав список із 5 елементів і зберіг його. За хвилину в списку стало 6. Чому?
- [ ] Хтось зумів викликати `add` на обгортці
- [x] Клас додав елемент у свій `items`, а обгортка показує його поточний вміст
- [ ] `unmodifiableList` блокує лише видалення
- [ ] Таке неможливо, список незмінний
! Обгортка не зберігає елементів, вона переадресовує читання оригіналу. Господар змінює свій список прямо, і це видно крізь вікно. Щоб віддати знімок, потрібен `List.copyOf(items)`.
:::

## Справжня незмінність: List.of

Методи `List.of`, `Set.of` і `Map.of` створюють колекції, у яких немає господаря. Їх не може змінити ніхто, бо немає ні методу, ні прихованого оригіналу. `List.copyOf` та решта `copyOf` роблять таку ж колекцію з наявної, а якщо вона *вже* незмінна, просто повертають її ж, не копіюючи.

У цієї родини суворий характер:

```java run
List<String> colors = List.of("синій", "жовтий");
try {
    colors.set(0, "червоний");
} catch (UnsupportedOperationException e) {
    System.out.println("set: не можна навіть замінити");
}
try {
    List.of("а", null);
} catch (NullPointerException e) {
    System.out.println("null не приймаю");
}
try {
    System.out.println(colors.contains(null));
} catch (NullPointerException e) {
    System.out.println("і навіть запитань про null не приймаю");
}
try {
    Set.of("а", "б", "а");
} catch (IllegalArgumentException e) {
    System.out.println("Set.of: " + e.getMessage());
}
```
```output
set: не можна навіть замінити
null не приймаю
і навіть запитань про null не приймаю
Set.of: duplicate element: а
```

Останній випадок дивує: множина ж мала б мовчки пропустити повтор? Але `Set.of` призначено для переліку, *записаного в коді*. Якщо там двічі стоїть те саме, це майже напевно описка, і про неї краще сказати одразу.

> [!WARNING]
> Незмінною є колекція, але не її елементи. `List.of(new StringBuilder("а"))` не дозволить замінити білдер іншим, зате дописати в нього літери зможе будь-хто. Незмінність «до самого дна» можлива, лише якщо незмінні й елементи.

### Мапа, записана в коді

`Map.of` приймає ключі та значення впереміш: ключ, значення, ключ, значення. Перевантажених варіантів вистачає на десять пар. Коли пар більше або хочеться бачити, де закінчується одна й починається друга, беруть `Map.ofEntries`:

```java run
Map<String, Integer> small = Map.of("січень", 31, "лютий", 28);
Map<String, Integer> clear = Map.ofEntries(
        Map.entry("січень", 31),
        Map.entry("лютий", 28));

System.out.println(small.equals(clear));
System.out.println(small.get("лютий"));
System.out.println(new TreeMap<>(small));
```
```output
true
28
{лютий=28, січень=31}
```

Мапу загорнуто в `TreeMap` лише заради друку. Навіщо, стане зрозуміло просто зараз.

### Порядок, що змінюється навмисно

Запустіть цей приклад кілька разів:

```java run jvm
Set<String> letters = Set.of("а", "б", "в", "г", "ґ", "д");
System.out.println(letters);
```
```output any
[ґ, д, а, б, в, г]
```

Порядок раз у раз інший, хоча дані ті самі. У `HashSet` порядок теж не обіцяно, але на практиці він сталий, і люди починають на нього покладатися. Автори `Set.of` вирішили цього не допустити: під час запуску JVM обирає випадкове число, **сіль**, і воно впливає на порядок обходу. Прихована залежність зламається вже на вашому столі, а не після оновлення Java в клієнта.

> [!DEEP]
> Незмінність дає ще й економію. `List.of(…)` з одного чи двох елементів — це об'єкт із двома полями, без жодного масиву. А `Set.of` і `Map.of` тримають елементи просто в масиві з відкритою адресацією: зайнято клітинку — дивись у наступну. Вузлів, як у `HashMap`, немає зовсім.

## Arrays.asList: ні те, ні се

Є ще один старий знайомий. Він схожий на `List.of`, але поводиться зовсім інакше:

```java run
String[] array = {"а", "б", "в"};
List<String> list = Arrays.asList(array);

list.set(0, "Я");
System.out.println(Arrays.toString(array));
array[1] = "О";
System.out.println(list);

try {
    list.add("г");
} catch (UnsupportedOperationException e) {
    System.out.println("додати не можна");
}
```
```output
[Я, б, в]
[Я, О, в]
додати не можна
```

`Arrays.asList` — це *вид на масив*. Замінювати елементи можна, і зміни видно по обидва боки. Змінити довжину неможливо, бо масив не росте. Тож якщо хочете з масиву звичайний список, загорніть: `new ArrayList<>(Arrays.asList(array))`.

Зведімо все докупи:

| | `set` | `add` | `null` | Чужі зміни видно |
|---|---|---|---|---|
| `new ArrayList<>(x)` | так | так | так | ні |
| `Collections.unmodifiableList(x)` | ні | ні | як в `x` | **так** |
| `Arrays.asList(масив)` | **так** | ні | так | **так** |
| `list.subList(a, b)` | так | так | як у `list` | лише заміни |
| `List.copyOf(x)`, `List.of(…)` | ні | ні | **ні** | ні |

Вікон у Java взагалі багато: `map.keySet()`, `map.values()`, `treeMap.headMap(…)`, `list.reversed()`. Усі вони працюють за одним принципом. `map.values().removeIf(v -> v == 0)` справді видалить записи з мапи, і це зручний прийом, а не випадковість.

## Незмінність за замовчуванням

Чому незмінні колекції радять брати першими? Причини ті самі, що й для незмінних класів:

- їх не треба копіювати «про всяк випадок», коли передаєш у чужий метод;
- їх безпечно читати з багатьох потоків;
- вони годяться в ключі мап та елементи множин: якщо незмінні й самі елементи, хеш не зміниться;
- читач коду не шукає, де ж цей список змінюють.

Типовий шлях даних такий: зібрали в `ArrayList`, а віддали `List.copyOf`. У записах та конструкторах це робиться на вході, і тоді захищено обидва боки:

```java run
import java.util.ArrayList;
import java.util.List;

public class Main {
    record Order(String client, List<String> items) {
        Order {
            items = List.copyOf(items);
        }
    }

    public static void main(String[] args) {
        List<String> cart = new ArrayList<>(List.of("чай", "мед"));
        Order order = new Order("Соломія", cart);
        cart.clear();                   // кошик спорожнів
        System.out.println(order);
        try {
            order.items().add("телевізор");
        } catch (UnsupportedOperationException e) {
            System.out.println("замовлення вже оформлено");
        }
    }
}
```
```output
Order[client=Соломія, items=[чай, мед]]
замовлення вже оформлено
```

:::quiz
Що надрукує код?
`Integer[] a = {3, 1, 2}; List<Integer> l = Arrays.asList(a); Collections.sort(l); System.out.println(a[0]);`
- [ ] 3: сортувався список, масив лишився як був
- [x] 1: список — це вид на масив, тож відсортовано сам масив
- [ ] Нічого: `sort` кине `UnsupportedOperationException`
- [ ] Помилка компіляції
! Сортування лише *замінює* елементи, а це `Arrays.asList` дозволяє, і зміни пишуться прямо в масив. Виняток був би для `List.of(3, 1, 2)`: там заборонено й заміну.
:::

## Скринька інструментів: Collections

Клас `Collections` (з «s» наприкінці, не плутайте з інтерфейсом `Collection`) збирає статичні методи для щоденних потреб:

```java run
List<Integer> n = new ArrayList<>(List.of(5, 2, 8, 2, 9));

Collections.sort(n);
System.out.println(n + " max=" + Collections.max(n));
Collections.reverse(n);
System.out.println(n);
Collections.swap(n, 0, 4);
System.out.println(n);
Collections.rotate(n, 2);               // зсув по колу
System.out.println(n);
System.out.println("двійок: " + Collections.frequency(n, 2));
System.out.println(Collections.nCopies(3, "ля"));

List<Integer> one = new ArrayList<>(List.of(1, 2, 3, 4, 5));
List<Integer> two = new ArrayList<>(one);
Collections.shuffle(one, new Random(42));
Collections.shuffle(two, new Random(42));
System.out.println("однакове тасування: " + one.equals(two));
```
```output
[2, 2, 5, 8, 9] max=9
[9, 8, 5, 2, 2]
[2, 8, 5, 2, 9]
[2, 9, 2, 8, 5]
двійок: 2
[ля, ля, ля]
однакове тасування: true
```

Тасування із заданим зерном повторюване: той самий `Random(42)` дає той самий порядок. У тестах та іграх, де треба відтворити партію, це знахідка. Без другого аргументу порядок щоразу новий.

> [!NOTE]
> `nCopies(1000, "ля")` не займає тисячу клітинок: усередині одне посилання й число. Це теж вид, тільки на те, чого немає.

### Синхронізовані обгортки

Ще одна родина обгорток, `Collections.synchronizedList`, `synchronizedMap` та інші, бере замок довкола *кожного* виклику. Здається, цього досить, щоб працювати з кількох потоків? На жаль, ні. Кожен окремий метод безпечний, а їх *послідовність* — ні:

```java
List<String> list = Collections.synchronizedList(new ArrayList<>());

if (!list.isEmpty()) {          // замок узяли й відпустили
    // тут інший потік міг забрати останній елемент
    list.remove(0);             // і маємо виняток
}
```

Те саме з обходом: на весь час for-each документація вимагає тримати замок самому, `synchronized (list) { … }`. Тому сьогодні частіше беруть `ConcurrentHashMap` та інші колекції, спроєктовані для потоків. Їм буде присвячено окремий урок.

:::exercise Незмінний розклад
Клас `Schedule` зберігає мапу «день → список занять». Зараз він віддає все нагору. Зробіть його незмінним:

1. конструктор копіює мапу *разом зі списками*, щоб подальші зміни ззовні не впливали;
2. метод `lessons(day)` повертає список, який неможливо змінити, а для невідомого дня — порожній незмінний список.

@hint Зберіть у конструкторі нову `HashMap`: пройдіть `entrySet()` і покладіть `List.copyOf(entry.getValue())`.
@hint `Map.copyOf(source)` сам по собі не досить: він скопіює мапу, але списки всередині лишаться чужими.
@hint Для невідомого дня: `getOrDefault(day, List.of())`.

```java starter
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class Main {
    static class Schedule {
        private final Map<String, List<String>> days;

        Schedule(Map<String, List<String>> source) {
            days = source;                       // TODO
        }

        List<String> lessons(String day) {
            return days.get(day);                // TODO
        }
    }

    public static void main(String[] args) {
        Map<String, List<String>> draft = new HashMap<>();
        draft.put("пн", new ArrayList<>(List.of("алгебра", "хімія")));
        Schedule schedule = new Schedule(draft);

        draft.get("пн").add("співи");
        draft.put("вт", new ArrayList<>(List.of("танці")));

        System.out.println(schedule.lessons("пн"));
        System.out.println(schedule.lessons("вт"));
        try {
            schedule.lessons("пн").clear();
            System.out.println("стерто!");
        } catch (UnsupportedOperationException e) {
            System.out.println("захищено");
        }
    }
}
```
```java solution
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class Main {
    static class Schedule {
        private final Map<String, List<String>> days;

        Schedule(Map<String, List<String>> source) {
            days = new HashMap<>();
            for (Map.Entry<String, List<String>> e : source.entrySet()) {
                days.put(e.getKey(), List.copyOf(e.getValue()));
            }
        }

        List<String> lessons(String day) {
            return days.getOrDefault(day, List.of());
        }
    }

    public static void main(String[] args) {
        Map<String, List<String>> draft = new HashMap<>();
        draft.put("пн", new ArrayList<>(List.of("алгебра", "хімія")));
        Schedule schedule = new Schedule(draft);

        draft.get("пн").add("співи");
        draft.put("вт", new ArrayList<>(List.of("танці")));

        System.out.println(schedule.lessons("пн"));
        System.out.println(schedule.lessons("вт"));
        try {
            schedule.lessons("пн").clear();
            System.out.println("стерто!");
        } catch (UnsupportedOperationException e) {
            System.out.println("захищено");
        }
    }
}
```
```output
[алгебра, хімія]
[]
захищено
```
:::

## Підсумок

- `Collections.unmodifiableX` — вид: змінити через нього не можна, але зміни оригіналу видно.
- `List.of` і `List.copyOf` дають справді незмінні колекції; вони не терплять `null`, а `Set.of` — ще й повторів.
- `Arrays.asList` — вид на масив: заміняти можна, додавати ні.
- Порядок обходу `Set.of` та `Map.of` навмисно змінюється від запуску до запуску.
- Віддавайте назовні незмінне, а на вході копіюйте: так захищено обидва боки.
- `Collections` має готові `sort`, `shuffle`, `reverse`, `frequency` та інші дрібниці.

Ми розглянули всі головні колекції поодинці. Лишилося зібрати їх в одну картину й навчитися обирати без вагань.
