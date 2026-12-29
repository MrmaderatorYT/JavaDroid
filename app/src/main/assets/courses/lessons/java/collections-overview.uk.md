# Карта колекцій та ітератори

Досі нам вистачало двох способів зберігати багато речей: масив, коли кількість відома, і `ArrayList`, коли ні. Візьмімо задачу, де цього замало. Є журнал відвідувань сайту, мільйон рядків з іменами. Запитання прості:

- скільки було *різних* відвідувачів?
- хто заходив найчастіше?
- хто зайшов найпершим і хто останнім?

Зі списком на перше запитання доведеться для кожного імені переглядати всі попередні: мільйон на мільйон порівнянь. Потрібна структура, яка *сама* не пускає повторів. Для другого — структура, яка за іменем миттєво дає число. Усе це вже написано, лежить у пакеті `java.util` і зветься **Collections Framework**.

Перш ніж розбирати кожну структуру зсередини, подивимося на карту.

## Дерево інтерфейсів

Бібліотека розділяє дві речі: *що* колекція вміє (інтерфейс) і *як* вона це робить (клас).

```text
Iterable                   можна обійти циклом for-each
└── Collection             add, remove, contains, size
    ├── List               має порядок та індекси
    │     ArrayList, LinkedList
    ├── Set                без повторів
    │     HashSet, LinkedHashSet, TreeSet
    └── Queue              черга: взяти наступного
        │     PriorityQueue
        └── Deque          черга з двома кінцями
              ArrayDeque, LinkedList

Map                        ключ → значення (окреме дерево!)
      HashMap, LinkedHashMap, TreeMap
```

`Map` стоїть осторонь, і це не недогляд. Колекція зберігає *елементи*, а мапа — *пари*. Що мав би робити `add(x)` у мапі, якщо для запису потрібні двоє? Тому `Map` не успадковує `Collection`, але вміє показати себе як колекцію трьома способами: `keySet()`, `values()` та `entrySet()`.

Відповімо на запитання з початку уроку:

```java run
String[] log = {"Оля", "Іван", "Оля", "Зоя", "Іван", "Оля"};

Set<String> unique = new LinkedHashSet<>();
Map<String, Integer> visits = new LinkedHashMap<>();
for (String name : log) {
    unique.add(name);
    visits.put(name, visits.getOrDefault(name, 0) + 1);
}

System.out.println("різних: " + unique.size() + " " + unique);
System.out.println("візитів: " + visits);

for (Map.Entry<String, Integer> entry : visits.entrySet()) {
    if (entry.getValue() > 1) {
        System.out.println(entry.getKey() + " повертається");
    }
}
```
```output
різних: 3 [Оля, Іван, Зоя]
візитів: {Оля=3, Іван=2, Зоя=1}
Оля повертається
Іван повертається
```

Множина мовчки відкинула повтори. Мапа порахувала візити: `getOrDefault` повертає значення за ключем або запасне, якщо ключа ще немає.

### Спільна мова

Усе, що під `Collection`, розуміє однаковий набір слів: `add`, `remove`, `contains`, `size`, `isEmpty`, `clear`. Є й «гуртові» дії над цілими колекціями: `addAll`, `removeAll`, `retainAll`, `containsAll`. А ще майже кожен клас має конструктор, що приймає будь-яку іншу колекцію. Тому перекласти дані з однієї структури в іншу — це один рядок:

```java run
List<Integer> raw = List.of(30, 10, 20, 10, 30);

Set<Integer> sorted = new TreeSet<>(raw);      // без повторів
Deque<Integer> line = new ArrayDeque<>(sorted); // тепер черга
line.removeFirst();
List<Integer> result = new ArrayList<>(line);
result.addAll(raw);
System.out.println(sorted + " " + line);
System.out.println(result);

Integer[] array = result.toArray(new Integer[0]);
System.out.println(array.length);
```
```output
[10, 20, 30] [20, 30]
[20, 30, 30, 10, 20, 10, 30]
7
```

Копіюються лише *посилання*, самі елементи лишаються спільними. Останній рядок показує дорогу назад, до масиву: `toArray` потрібен зразок, з якого він дізнається тип, бо через стирання колекція його не пам'ятає.

> [!NOTE]
> Не кожна колекція дозволяє все, що є в інтерфейсі. Методи, які змінюють вміст, документація називає **необов'язковими**: `List.of(1, 2).add(3)` скомпілюється, а під час виконання кине `UnsupportedOperationException`. Окремого інтерфейсу для «колекцій тільки для читання» в Java немає.

## Програмуйте до інтерфейсу

У прикладі ліворуч стоїть `Set<String>`, а праворуч `new LinkedHashSet<>()`. Чому не однаково? Тип змінної — це обіцянка, *якими властивостями ми користуємося*. Нам потрібна відсутність повторів, і тип `Set` каже саме це. А `LinkedHashSet` — технічне рішення, яке завтра можна змінити в одному місці.

Найдужче це помітно в параметрах методів:

```java
int countLong(ArrayList<String> words) { … }   // тільки ArrayList
int countLong(List<String> words) { … }        // будь-який список
int countLong(Collection<String> words) { … }  // ще й множина
int countLong(Iterable<String> words) { … }    // усе, що обходиться
```

Приймайте найзагальніший тип, якого *вистачає* для роботи. Якщо метод лише перебирає елементи, йому досить `Collection`. Якщо звертається за індексом, потрібен `List`.

> [!NOTE]
> Правило не означає ховати все за `Collection`. Повертаючи результат, навпаки, корисно бути конкретним: `List` повідомляє, що порядок має значення, а `Set` — що повторів немає. Інтерфейс говорить читачеві про зміст.

## Як працює for-each

Цикл `for (String name : unique)` перебирає множину, у якої немає жодних індексів. Звідки він знає, де наступний елемент? Не знає. Він питає в **ітератора**.

Інтерфейс `Iterable` має один обов'язковий метод: `iterator()`. Той повертає об'єкт `Iterator` із двома головними методами: `hasNext()` («чи є ще?») і `next()` («дай наступний»). Компілятор перетворює for-each на звичайний `while`:

```java run
List<String> days = List.of("пн", "вт", "ср");

for (String day : days) System.out.print(day + " ");
System.out.println();

Iterator<String> it = days.iterator();
while (it.hasNext()) {
    String day = it.next();
    System.out.print(day + " ");
}
System.out.println();
```
```output
пн вт ср 
пн вт ср 
```

Ітератор — це закладка в книжці. Книжка (колекція) одна, а закладок може бути скільки завгодно, і кожна пам'ятає своє місце. Тому два вкладені цикли по тому самому списку не заважають один одному.

:::quiz
Чому стан обходу («де ми зараз») зберігає окремий об'єкт `Iterator`, а не сама колекція?
- [ ] Щоб колекція займала менше пам'яті
- [ ] Бо інтерфейси не можуть мати полів
- [x] Щоб одну колекцію могли обходити кілька циклів одночасно, кожен зі свого місця
- [ ] Щоб колекцію можна було обійти лише один раз
! Якби позиція лежала в колекції, внутрішній цикл збивав би зовнішній. Кожен виклик `iterator()` дає нову незалежну закладку, тож обходити можна скільки завгодно разів.
:::

## Своя колекція для for-each

Інтерфейс відкритий для всіх. Реалізуйте `Iterable`, і ваш клас запрацює в for-each нарівні зі стандартними. Зробімо діапазон чисел. Він узагалі не зберігає елементів, а обчислює їх на ходу:

```java run
import java.util.Iterator;
import java.util.NoSuchElementException;

public class Main {
    static class Range implements Iterable<Integer> {
        private final int from, to, step;

        Range(int from, int to, int step) {
            this.from = from;
            this.to = to;
            this.step = step;
        }

        @Override
        public Iterator<Integer> iterator() {
            return new Iterator<>() {
                private int next = from;        // закладка

                @Override
                public boolean hasNext() { return next < to; }

                @Override
                public Integer next() {
                    if (!hasNext()) throw new NoSuchElementException();
                    int result = next;
                    next += step;
                    return result;
                }
            };
        }
    }

    public static void main(String[] args) {
        Range tens = new Range(10, 40, 10);
        for (int n : tens) System.out.print(n + " ");
        System.out.println();
        for (int a : tens) {
            for (int b : tens) System.out.print(a + b + " ");
        }
        System.out.println();
    }
}
```
```output
10 20 30 
20 30 40 30 40 50 40 50 60 
```

Договір ітератора варто виконувати точно. `hasNext()` лише *питає* й нічого не змінює: його можуть викликати двічі поспіль. А `next()` без наступного елемента має кинути `NoSuchElementException`, а не повернути `null` чи нуль.

## Коли колекція змінюється під час обходу

У розділі про цикли ми бачили, що видаляти зі списку всередині for-each не можна. Тепер розберімо чому.

```java run
List<String> tasks = new ArrayList<>(
        List.of("код", "спам", "тест", "спам", "реліз"));
try {
    for (String task : tasks) {
        if (task.equals("спам")) tasks.remove(task);
    }
} catch (ConcurrentModificationException e) {
    System.out.println("обхід перервано: " + tasks);
}
```
```output
обхід перервано: [код, тест, спам, реліз]
```

Після видалення всі елементи праворуч зсунулися на один крок, а закладка про це не знає. Ітератор або пропустив би елемент, або вийшов би за край. Замість тихої помилки `ArrayList` воліє голосну.

Механізм простий. Список має лічильник `modCount`, що росте з кожною зміною структури, тобто з додаванням чи видаленням. Заміна елемента через `set` структури не міняє. Ітератор запам'ятовує його під час створення й звіряє в кожному `next()`. Не збіглося — `ConcurrentModificationException`. Таку поведінку називають **fail-fast**. Попри слово *concurrent* у назві, другий потік для цього не потрібен: ми впоралися самі.

> [!WARNING]
> Fail-fast — це найкраще зусилля, а не гарантія. Якщо видалити *передостанній* елемент, `hasNext()` побачить, що позиція дорівнює новому розміру, і цикл тихо завершиться, не глянувши на останній. Не будуйте логіку на перехопленні цього винятку: він лише повідомляє про помилку в коді.

Правильних способів два. Або видаляти *через ітератор*, тоді він сам оновить свою закладку, або доручити всю роботу методу `removeIf`:

```java run
List<String> first = new ArrayList<>(
        List.of("код", "спам", "тест", "спам", "реліз"));
Iterator<String> it = first.iterator();
while (it.hasNext()) {
    if (it.next().equals("спам")) it.remove();
}
System.out.println(first);

List<String> second = new ArrayList<>(
        List.of("код", "спам", "тест", "спам", "реліз"));
boolean changed = second.removeIf(task -> task.equals("спам"));
System.out.println(second + " " + changed);
```
```output
[код, тест, реліз]
[код, тест, реліз] true
```

`removeIf` приймає лямбду з умовою: «видали всіх, для кого це правда». Він не лише коротший, а й швидший. Ітератор після кожного видалення зсуває хвіст масиву, а `removeIf` спершу позначає зайві елементи, а потім ущільнює масив за один прохід.

:::quiz
`for (String s : list) { if (s.isEmpty()) list.remove(s); }` пройшов усі тести, а в користувача впав із `ConcurrentModificationException`. Як таке можливо?
- [ ] У користувача інша версія Java, де цей код заборонено
- [x] У тестах порожнього рядка не було або він стояв передостаннім
- [ ] Виняток виникає лише за наявності другого потоку
- [ ] `remove` інколи не змінює `modCount` на великих списках
! Якщо видаляти нема чого, усе працює. Якщо видалено передостанній, цикл завершиться раніше, ніж ітератор звірить лічильник. В усіх інших місцях наступний `next()` виявить зміну. Другий потік для цього не потрібен.
:::

### ListIterator: ходимо в обидва боки

Списки мають потужнішу закладку. `ListIterator` уміє рухатися назад (`hasPrevious`, `previous`), знає індекс і дозволяє замінювати та вставляти елементи на ходу:

```java run
List<String> words = new ArrayList<>(List.of("я", "люблю", "java"));
ListIterator<String> it = words.listIterator();
while (it.hasNext()) {
    int index = it.nextIndex();
    String word = it.next();
    if (word.equals("java")) it.set("Java");
    if (index == 0) it.add("дуже");
}
System.out.println(words);

while (it.hasPrevious()) System.out.print(it.previous() + " ");
System.out.println();
```
```output
[я, дуже, люблю, Java]
Java люблю дуже я 
```

## Впорядковані колекції: перший і останній

Лишилося третє запитання: хто був першим і хто останнім. Довго в Java на нього відповідали по-різному залежно від класу: `list.get(list.size() - 1)`, `deque.getLast()`, а для `LinkedHashSet` доводилося обходити всю множину. У Java 21 додали спільний інтерфейс **`SequencedCollection`** для всіх, хто має визначений порядок. Його реалізують списки, деки, `LinkedHashSet` і `TreeSet`, а для мап є рідня, `SequencedMap`:

```java run jvm
List<String> list = new ArrayList<>(List.of("а", "б", "в"));
System.out.println(list.getFirst() + " " + list.getLast());
System.out.println(list.reversed());

LinkedHashSet<String> set = new LinkedHashSet<>(list);
System.out.println(set.getLast() + " " + set.reversed());

LinkedHashMap<String, Integer> map = new LinkedHashMap<>();
map.put("один", 1);
map.put("два", 2);
System.out.println(map.lastEntry() + " " + map.reversed());
```
```output
а в
[в, б, а]
в [в, б, а]
два=2 {два=2, один=1}
```

Метод `reversed()` нічого не копіює. Він повертає *вид* на ту саму колекцію у зворотному порядку: зміните список, і зміниться вид. Про види буде окрема розмова.

> [!TIP]
> У проєктах під Android ці методи доступні лише на системах, де вони вже є в бібліотеці. На старшому телефоні `list.getFirst()` закінчиться `NoSuchMethodError` з попереднього розділу. Для сумісності пишіть `list.get(0)`.

:::exercise Кожен другий
Напишіть клас `EveryOther`, що обгортає `List<String>` і дозволяє обійти циклом for-each лише елементи з індексами 0, 2, 4 і так далі. Нових списків не створюйте: ітератор має брати елементи прямо з обгорнутого списку. `next()` без наступного елемента повинен кидати `NoSuchElementException`.

@hint Ітераторові досить одного поля — індексу наступного елемента.
@hint `hasNext()` — це `index < source.size()`, а `next()` збільшує індекс на 2.

```java starter
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;

public class Main {
    static class EveryOther implements Iterable<String> {
        private final List<String> source;

        EveryOther(List<String> source) { this.source = source; }

        @Override
        public Iterator<String> iterator() {
            return source.iterator();   // TODO
        }
    }

    public static void main(String[] args) {
        List<String> days = new ArrayList<>(
                List.of("пн", "вт", "ср", "чт", "пт"));
        EveryOther odd = new EveryOther(days);
        for (String day : odd) System.out.println(day);
        days.clear();
        try {
            odd.iterator().next();
        } catch (NoSuchElementException e) {
            System.out.println("порожньо");
        }
    }
}
```
```java solution
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;

public class Main {
    static class EveryOther implements Iterable<String> {
        private final List<String> source;

        EveryOther(List<String> source) { this.source = source; }

        @Override
        public Iterator<String> iterator() {
            return new Iterator<>() {
                private int index;

                @Override
                public boolean hasNext() {
                    return index < source.size();
                }

                @Override
                public String next() {
                    if (!hasNext()) throw new NoSuchElementException();
                    String result = source.get(index);
                    index += 2;
                    return result;
                }
            };
        }
    }

    public static void main(String[] args) {
        List<String> days = new ArrayList<>(
                List.of("пн", "вт", "ср", "чт", "пт"));
        EveryOther odd = new EveryOther(days);
        for (String day : odd) System.out.println(day);
        days.clear();
        try {
            odd.iterator().next();
        } catch (NoSuchElementException e) {
            System.out.println("порожньо");
        }
    }
}
```
```output
пн
ср
пт
порожньо
```
:::

## Підсумок

- Інтерфейс каже, що колекція вміє: `List` тримає порядок, `Set` не пускає повторів, `Queue` і `Deque` видають наступного, `Map` веде від ключа до значення.
- Змінні й параметри оголошують за інтерфейсом, конкретний клас з'являється лише поруч із `new`.
- For-each працює з усім, що реалізує `Iterable`; позицію тримає окремий об'єкт-ітератор.
- Зміна колекції під час обходу зазвичай дає `ConcurrentModificationException`. Видаляйте через `removeIf` або `Iterator.remove`.
- Java 21 дала впорядкованим колекціям спільні `getFirst`, `getLast` і `reversed`.

Карту маємо. Тепер розберемо по гвинтиках найуживаніший клас на ній, `ArrayList`.
