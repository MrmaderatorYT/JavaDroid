# Множини

Лотерея обіцяє шість *різних* чисел від 1 до 49. Програма тягне випадкові числа й кладе їх у список. Перевірили — працює. А за місяць клієнт надсилає квиток, у якому число 23 стоїть двічі.

Звісно, перед кожним додаванням можна робити `if (!list.contains(n))`. Доведеться не забути про це в кожному місці, де список змінюють. І платити переглядом усього списку. **Множина** (set) розв'язує обидві проблеми: вона *не вміє* зберігати повтори, а перевіряє за O(1).

```java run
Random random = new Random(2024);
Set<Integer> ticket = new TreeSet<>();
int attempts = 0;
while (ticket.size() < 6) {
    ticket.add(random.nextInt(49) + 1);
    attempts++;
}
System.out.println("різних чисел: " + ticket.size());
System.out.println("спроб не менше шести: " + (attempts >= 6));

Set<String> guests = new HashSet<>();
System.out.println(guests.add("Оля"));
System.out.println(guests.add("Оля"));
System.out.println(guests.size());
```
```output
різних чисел: 6
спроб не менше шести: true
true
false
1
```

Зверніть увагу: `add` повертає `boolean`. Він відповідає на запитання «чи змінилася множина?», і ця дрібниця нам скоро дуже придасться.

## Усередині — мапа

Влаштування `HashSet` вміщується в один рядок: це `HashMap`, у якого ключі — ваші елементи, а значення — та сама порожня заглушка для всіх.

```java
// скорочений код зі стандартної бібліотеки
public class HashSet<E> {
    private transient HashMap<E, Object> map;
    static final Object PRESENT = new Object();

    public boolean add(E e) {
        return map.put(e, PRESENT) == null;
    }
}
```

Тож усе, що ви дізналися про `HashMap`, діє й тут: кошики, хеші, подвоєння, дерева, відсутність порядку. Є й інші пари:

| Множина | Усередині | Порядок | `add`, `contains` |
|---|---|---|---|
| `HashSet` | `HashMap` | немає | O(1) |
| `LinkedHashSet` | `LinkedHashMap` | вставки | O(1) |
| `TreeSet` | `TreeMap` | за зростанням | O(log n) |
| `EnumSet` | біти в `long` | як в `enum` | O(1), одна побітова дія |

## Унікальність — це equals

Множина не допускає *рівних* елементів. А хто рівний, вирішує ваш клас. Забули `equals` і `hashCode` — множина чесно зберігає дублікати:

```java run
import java.util.HashSet;
import java.util.Set;

public class Main {
    static class PlainPoint {
        final int x, y;
        PlainPoint(int x, int y) { this.x = x; this.y = y; }
    }

    record Point(int x, int y) { }

    public static void main(String[] args) {
        Set<PlainPoint> plain = new HashSet<>();
        plain.add(new PlainPoint(1, 2));
        plain.add(new PlainPoint(1, 2));
        System.out.println("клас без equals: " + plain.size());

        Set<Point> points = new HashSet<>();
        points.add(new Point(1, 2));
        points.add(new Point(1, 2));
        System.out.println("запис: " + points.size());
        System.out.println(points.contains(new Point(1, 2)));
    }
}
```
```output
клас без equals: 2
запис: 1
true
```

Два `PlainPoint` з однаковими координатами — різні об'єкти, і успадкований від `Object` метод `equals` порівнює їх за посиланням. Запис порівнює вміст, тому поводиться так, як чекають від точки.

`TreeSet`, як і `TreeMap`, `equals` не питає взагалі: для нього елементи рівні, коли `compare` повернув нуль. Це може розійтися з `HashSet` навіть на бібліотечних класах:

```java run
BigDecimal a = new BigDecimal("1.0");
BigDecimal b = new BigDecimal("1.00");

Set<BigDecimal> hash = new HashSet<>(List.of(a, b));
Set<BigDecimal> tree = new TreeSet<>(List.of(a, b));
System.out.println("HashSet: " + hash.size());
System.out.println("TreeSet: " + tree);
```
```output
HashSet: 2
TreeSet: [1.0]
```

Для `equals` у `BigDecimal` кількість знаків після крапки має значення, а для `compareTo` важлива лише величина. Жоден із них не помиляється, просто вони відповідають на різні запитання. Обираючи множину, ви обираєте й означення рівності.

:::quiz
Об'єкт `user` поклали в `HashSet`, а потім змінили його поле `email`, яке бере участь у `hashCode`. Що поверне `set.contains(user)`?
- [ ] Завжди `true`: це ж той самий об'єкт
- [x] Майже напевно `false`: шукатимуть у кошику за новим хешем, а лежить він у старому
- [ ] Кине `ConcurrentModificationException`
- [ ] `true`, бо `HashSet` перераховує хеші під час пошуку
! Хеш збережено в записі в мить додавання. Після зміни пошук іде в інший кошик. Навіть якщо кошик випадково той самий, збережений хеш не збіжиться з новим, і до `equals` не дійде. Елементами множини мають бути незмінні об'єкти.
:::

## Операції з множинами

Зі школи ви пам'ятаєте об'єднання, перетин і різницю. У Java це три методи, що змінюють множину, *на якій* їх викликали:

```text
  A = {кава, чай, сік}      B = {чай, вода}

  A ∪ B   addAll      {кава, чай, сік, вода}
  A ∩ B   retainAll   {чай}
  A \ B   removeAll   {кава, сік}
  B ⊆ A   containsAll  так чи ні
```

Оскільки оригінал зазвичай ще потрібен, спершу роблять копію:

```java run
Set<String> anna = new TreeSet<>(List.of("кіно", "гори", "джаз"));
Set<String> boris = new TreeSet<>(List.of("гори", "шахи", "джаз"));

Set<String> common = new TreeSet<>(anna);
common.retainAll(boris);
System.out.println("спільне: " + common);

Set<String> onlyAnna = new TreeSet<>(anna);
onlyAnna.removeAll(boris);
System.out.println("лише в Анни: " + onlyAnna);

Set<String> all = new TreeSet<>(anna);
all.addAll(boris);
System.out.println("усе: " + all);

System.out.println(anna.containsAll(common));
System.out.println(Collections.disjoint(onlyAnna, boris));
```
```output
спільне: [гори, джаз]
лише в Анни: [кіно]
усе: [гори, джаз, кіно, шахи]
true
true
```

Методи `retainAll` та `removeAll` теж повертають `boolean`: чи змінилося щось. А `Collections.disjoint` перевіряє, чи *немає* спільних елементів, і робить це без створення копій.

> [!TIP]
> `retainAll`, а часто й `removeAll`, перевіряє кожен елемент через `contains` другої колекції. Якщо нею є список на тисячі елементів, кожна перевірка — це перегляд списку. Перекладіть його в множину: `anna.removeAll(new HashSet<>(list))`.

## Пошук дублікатів

Ось де окупається `boolean`, який повертає `add`. Задача: знайти в списку всі значення, що трапляються більше ніж раз, але кожне показати один раз.

```java run
List<String> emails = List.of("a@x.ua", "b@x.ua", "a@x.ua",
        "c@x.ua", "b@x.ua", "a@x.ua");

Set<String> seen = new HashSet<>();
Set<String> repeated = new LinkedHashSet<>();
for (String email : emails) {
    if (!seen.add(email)) repeated.add(email);
}
System.out.println("повторюються: " + repeated);

List<String> clean = new ArrayList<>(new LinkedHashSet<>(emails));
System.out.println("без повторів: " + clean);
```
```output
повторюються: [a@x.ua, b@x.ua]
без повторів: [a@x.ua, b@x.ua, c@x.ua]
```

Один прохід, O(n). Наївний варіант із двома вкладеними циклами на сотні тисяч адрес працював би хвилини, а цей упорається за мить.

Останні два рядки — ідіома, яку варто пам'ятати: пропустити список через `LinkedHashSet`, щоб прибрати повтори й зберегти порядок. З `HashSet` порядок загубився б.

:::quiz
Перевіряємо мільйон слів, чи є кожне в словнику на 100 000 слів. Словник прочитано в `List<String>`. Що зміниться, якщо перекласти його в `HashSet`?
- [ ] Нічого, `contains` скрізь однаковий
- [ ] Стане повільніше: рахувати хеші дорого
- [ ] Відповіді стануть іншими через колізії хешів
- [x] Замість перегляду до 100 000 слів на кожну перевірку буде приблизно одне порівняння
! `contains` у списку — це O(n), разом до 10¹¹ порівнянь. У `HashSet` — O(1) у середньому, разом близько мільйона. Колізії на правильність не впливають: у кошику остаточно вирішує `equals`.
:::

## Множина як пам'ять: де ми вже були

Пригадайте подружжя з розділу про `StackOverflowError`: об'єкти посилалися один на одного, і обхід не мав кінця. Те саме чекає на кожного, хто ходить мережею зв'язків. Сторінки сайту посилаються одна на одну, друзі дружать навзаєм, каталог може містити посилання на власного предка.

Ліки прості: пам'ятати, де вже були. Множина для цього створена, а `add` одним рухом і питає, і записує:

```java run
Map<String, List<String>> links = Map.of(
        "головна", List.of("блог", "про нас"),
        "блог", List.of("стаття", "головна"),
        "стаття", List.of("блог", "про нас"),
        "про нас", List.of("головна"));

Set<String> visited = new LinkedHashSet<>();
Deque<String> todo = new ArrayDeque<>();
todo.add("головна");
int skipped = 0;
while (!todo.isEmpty()) {
    String page = todo.poll();
    if (!visited.add(page)) {        // уже були
        skipped++;
        continue;
    }
    todo.addAll(links.get(page));
}
System.out.println(visited);
System.out.println("зайвих заходів уникнули: " + skipped);
```
```output
[головна, блог, про нас, стаття]
зайвих заходів уникнули: 4
```

Без `visited` цикл не закінчився б ніколи: «головна» веде на «блог», а «блог» назад. З множиною кожну сторінку відвідано рівно раз. Черга `todo` при цьому задає порядок: спершу все, що за один крок від початку, потім за два. Такий обхід зветься **пошуком у ширину**. Замініть `poll()` на `pollLast()`, тобто чергу на стек, і отримаєте пошук у глибину.

## TreeSet і сусіди

`TreeSet` реалізує `NavigableSet`, тож має ті самі запитання про сусідів, що й `TreeMap`: `floor`, `ceiling`, `lower`, `higher`. До них додаються `first`, `last`, `pollFirst` (забрати найменший) і `descendingSet` (вид у зворотному порядку):

```java run
TreeSet<Integer> free = new TreeSet<>(
        List.of(3, 7, 8, 15, 21, 22));      // вільні місця

System.out.println("найближче від 10 і далі: " + free.ceiling(10));
System.out.println("найближче до 10: " + free.floor(10));
System.out.println("перший ряд (1–9): " + free.headSet(10));
System.out.println("з кінця: " + free.descendingSet());

System.out.println("продали " + free.pollFirst());
System.out.println(free);
```
```output
найближче від 10 і далі: 15
найближче до 10: 8
перший ряд (1–9): [3, 7, 8]
з кінця: [22, 21, 15, 8, 7, 3]
продали 3
[7, 8, 15, 21, 22]
```

Список із сортуванням після кожної зміни дав би ті самі відповіді, але дорожче. Дерево тримає порядок постійно, і кожна зміна коштує O(log n).

> [!NOTE]
> Множини порівнюються за вмістом, без огляду на порядок і клас: `new HashSet<>(List.of(1, 2)).equals(new TreeSet<>(List.of(2, 1)))` дає `true`. Зате множина ніколи не дорівнює списку, навіть з однаковими елементами: для списку порядок є частиною змісту.

:::exercise Спільні друзі
Мапа `friends` веде від імені до множини друзів. Напишіть метод `suggest(friends, name)`: він повертає людей, яких варто запропонувати користувачеві `name`. Це друзі його друзів, крім нього самого й тих, з ким він уже дружить. Поверніть `TreeSet`, щоб імена йшли за абеткою.

@hint Зберіть у `result` множини друзів усіх друзів за допомогою `addAll`.
@hint Наприкінці приберіть зайвих: `result.removeAll(friends.get(name))` і `result.remove(name)`.
@hint Оригінальні множини змінювати не можна, інакше другий виклик дасть іншу відповідь.

```java starter
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

public class Main {
    static Set<String> suggest(Map<String, Set<String>> friends,
                               String name) {
        return new TreeSet<>();   // TODO
    }

    public static void main(String[] args) {
        Map<String, Set<String>> friends = new HashMap<>();
        friends.put("Ада", Set.of("Бен", "Віра"));
        friends.put("Бен", Set.of("Ада", "Ганна"));
        friends.put("Віра", Set.of("Ада", "Бен", "Ганна", "Дан"));
        friends.put("Ганна", Set.of("Бен", "Віра"));
        friends.put("Дан", Set.of("Віра"));

        System.out.println(suggest(friends, "Ада"));
        System.out.println(suggest(friends, "Дан"));
        System.out.println(suggest(friends, "Віра"));
    }
}
```
```java solution
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

public class Main {
    static Set<String> suggest(Map<String, Set<String>> friends,
                               String name) {
        Set<String> result = new TreeSet<>();
        for (String friend : friends.get(name)) {
            result.addAll(friends.get(friend));
        }
        result.removeAll(friends.get(name));
        result.remove(name);
        return result;
    }

    public static void main(String[] args) {
        Map<String, Set<String>> friends = new HashMap<>();
        friends.put("Ада", Set.of("Бен", "Віра"));
        friends.put("Бен", Set.of("Ада", "Ганна"));
        friends.put("Віра", Set.of("Ада", "Бен", "Ганна", "Дан"));
        friends.put("Ганна", Set.of("Бен", "Віра"));
        friends.put("Дан", Set.of("Віра"));

        System.out.println(suggest(friends, "Ада"));
        System.out.println(suggest(friends, "Дан"));
        System.out.println(suggest(friends, "Віра"));
    }
}
```
```output
[Ганна, Дан]
[Ада, Бен, Ганна]
[]
```
:::

## Підсумок

- Множина не зберігає рівних елементів; `add` повертає `false`, якщо такий уже є.
- `HashSet`, `LinkedHashSet` і `TreeSet` — це відповідні мапи без значень, з тими самими ціною та порядком.
- Рівність визначають `equals` із `hashCode`, а в `TreeSet` — компаратор.
- `addAll`, `retainAll` і `removeAll` дають об'єднання, перетин і різницю та змінюють множину на місці.
- `if (!seen.add(x))` — найкоротший спосіб помітити повтор.

`TreeSet` тримає впорядкованим усе. А якщо потрібен щоразу лише *найменший*? Для цього є дешевша структура, і вона вміщується у звичайний масив.
