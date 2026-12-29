# Проєкт: власні Stack, LinkedList та Pair

У стандартній бібліотеці вже є і стеки, і зв'язані списки, і кеші. Навіщо писати свої? З тієї ж причини, з якої майбутній механік розбирає двигун: щоб перестати бачити в ньому чорну скриньку. До того ж колекція — найкращий полігон для generics. Тут потрібні й параметри, і маски, і навіть обхід заборони на `new T[]`.

План такий. Спершу зробимо зв'язаний список і навчимо його працювати в циклі `for`. Потім додамо перетворення елементів, стек на масиві, пари й нарешті складемо з готових деталей маленький кеш. На кожному кроці матимемо програму, яка запускається.

## Крок 1. Ланцюжок вузлів

Масив зберігає елементи поруч, тому додати щось на його початок дорого: треба посунути решту. Зв'язаний список відмовляється від сусідства. Кожен елемент лежить в окремому об'єкті, **вузлі**, а вузол пам'ятає, хто наступний:

```text
 head                                      tail
  │                                         │
  ▼                                         ▼
┌─────┬───┐     ┌─────┬───┐     ┌─────┬──────┐
│ "а" │ ●─┼────▶│ "б" │ ●─┼────▶│ "в" │ null │
└─────┴───┘     └─────┴───┘     └─────┴──────┘
```

Щоб додати елемент на початок, досить створити вузол і показати ним на старий `head`. Щоб додати в кінець, тримаємо ще й посилання `tail`. Обидві дії не залежать від довжини списку.

Назвемо клас `Chain`, щоб не плутати зі стандартним `LinkedList`:

```java run
public class Main {
    static class Chain<T> {
        private static class Node<E> {
            final E value;
            Node<E> next;
            Node(E value) { this.value = value; }
        }

        private Node<T> head;
        private Node<T> tail;
        private int size;

        void addLast(T value) {
            Node<T> node = new Node<>(value);
            if (head == null) head = node;
            else tail.next = node;
            tail = node;
            size++;
        }

        void addFirst(T value) {
            Node<T> node = new Node<>(value);
            node.next = head;
            head = node;
            if (tail == null) tail = node;
            size++;
        }

        int size() { return size; }
        T first() { return head.value; }
        T last() { return tail.value; }
    }

    public static void main(String[] args) {
        Chain<String> stops = new Chain<>();
        stops.addLast("Стрий");
        stops.addLast("Сколе");
        stops.addFirst("Львів");
        System.out.println(stops.size() + ": "
                + stops.first() + " … " + stops.last());
    }
}
```
```output
3: Львів … Сколе
```

Зупинімося на одному слові: `static` у класі `Node`. Вузлу не потрібен доступ до списку, він лише тримає значення й сусіда. Якби `static` не було, кожен вузол потай зберігав би посилання на свій `Chain`, а це зайва пам'ять на кожному елементі. Ми говорили про це в уроці про вкладені класи.

А ось наслідок для generics: статичний вкладений клас **не бачить** параметра `T` зовнішнього класу, тому має власний. Я навмисно назвав його `E`, щоб було видно: це інше невідоме. Зв'язок між ними з'являється там, де ми пишемо `Node<T>`: «вузол, у якого `E` дорівнює моєму `T`».

> [!TIP]
> Коли пишете `addFirst` чи `addLast`, завжди перевіряйте окремо порожній список. Більшість помилок у зв'язаних структурах сидить саме на межах: перший елемент, останній, єдиний.

## Крок 2. Щоб працював for

Список, який не можна обійти, нікому не потрібен. Найпростіша ідея — метод `get(int index)`, що відлічує вузли від початку. Але тоді цикл по всіх елементах щоразу починає від `head`: для тисячі елементів це близько пів мільйона кроків замість тисячі.

Правильно тримати «закладку», яка пам'ятає, де ми зупинилися. У Java така закладка описана інтерфейсом `Iterator<T>` із двома методами: `hasNext()` — чи є ще щось, `next()` — віддай наступне й просунься. А тип, який уміє видавати свіжі закладки, реалізує `Iterable<T>`. Саме цього інтерфейсу вимагає цикл `for (T x : …)`. Компілятор перетворює його приблизно на таке:

```java
Iterator<String> it = stops.iterator();
while (it.hasNext()) {
    String stop = it.next();
    System.out.println(stop);
}
```

Реалізуймо:

```java run
import java.util.*;

public class Main {
    static class Chain<T> implements Iterable<T> {
        private static class Node<E> {
            final E value;
            Node<E> next;
            Node(E value) { this.value = value; }
        }

        private Node<T> head;
        private Node<T> tail;

        void addLast(T value) {
            Node<T> node = new Node<>(value);
            if (head == null) head = node;
            else tail.next = node;
            tail = node;
        }

        @Override
        public Iterator<T> iterator() {
            return new Walker();
        }

        private class Walker implements Iterator<T> {
            private Node<T> current = head;

            public boolean hasNext() { return current != null; }

            public T next() {
                if (current == null) throw new NoSuchElementException();
                T value = current.value;
                current = current.next;
                return value;
            }
        }
    }

    public static void main(String[] args) {
        Chain<Integer> sides = new Chain<>();
        for (int i = 1; i <= 3; i++) sides.addLast(i);

        for (int a : sides) {
            for (int b : sides) System.out.print(a * b + " ");
            System.out.println();
        }
    }
}
```
```output
1 2 3 
2 4 6 
3 6 9 
```

Вкладені цикли по *тому самому* списку працюють правильно, бо кожен виклик `iterator()` створює нову закладку. Якби ми зберігали поточну позицію в самому списку, внутрішній цикл зіпсував би зовнішній. Тому це два різні інтерфейси: `Iterable` — книжка, `Iterator` — закладка в ній.

`Walker`, на відміну від `Node`, *не* статичний. Йому потрібен `head` конкретного списку, тож прихований зв'язок із зовнішнім об'єктом тут доречний. Разом із ним він бачить і класове `T`, тому власного параметра не потребує.

Угода про `next()` вимагає: коли елементи скінчилися, кинути `NoSuchElementException`. Повернути `null` було б брехнею, бо `null` міг бути справжнім елементом.

:::quiz
Чому `Node` оголошено з власним параметром `E`, а `Walker` користується `T` списку?
- [ ] `Walker` реалізує інтерфейс, а такі класи не можуть мати параметрів
- [ ] `Node` приватний, а `Walker` ні
- [x] `Node` статичний і не прив'язаний до об'єкта `Chain`, тому не бачить його `T`
- [ ] Без цього імена параметрів конфліктували б
! Параметр класу належить об'єктові, а статичний вкладений клас існує без зовнішнього об'єкта. Внутрішній клас `Walker` завжди живе в конкретному списку й успадковує його `T`. Обидва класи тут приватні, а параметри може мати й клас, що реалізує інтерфейс.
:::

## Крок 3. map із масками

Часто з одного списку треба отримати інший: з імен — довжини, з цін — ціни з податком. Щоразу писати цикл нудно. Хочеться передати списку *дію* й отримати результат.

Дію описує інтерфейс `Function<T, R>` з пакета `java.util.function`. У ньому один метод: `R apply(T value)`, тобто «візьми `T`, поверни `R`». Перший варіант сигнатури виглядає так:

```java
<R> Chain<R> map(Function<T, R> action)
```

Працює, але вимогливіше, ніж треба. Нехай маємо `Chain<Integer>` і дію `Function<Object, String>`, яка вміє перетворити на рядок *що завгодно*. Вона впорається й із числами, а компілятор її не прийме, бо `Function<Object, String>` — не `Function<Integer, String>`. Інваріантність.

Згадаймо PECS. Дія *споживає* елементи списку, отже її перший параметр `? super T`. Дія *виробляє* результати, отже другий `? extends R`:

```java run
import java.util.*;
import java.util.function.Function;

public class Main {
    static class Chain<T> implements Iterable<T> {
        private final List<T> cells = new ArrayList<>();   // тимчасово

        void addLast(T value) { cells.add(value); }
        public Iterator<T> iterator() { return cells.iterator(); }

        <R> Chain<R> map(Function<? super T, ? extends R> action) {
            Chain<R> result = new Chain<>();
            for (T value : this) result.addLast(action.apply(value));
            return result;
        }

        void addAll(Iterable<? extends T> source) {
            for (T value : source) addLast(value);
        }
    }

    static class Describe implements Function<Object, String> {
        public String apply(Object value) { return "<" + value + ">"; }
    }

    public static void main(String[] args) {
        Chain<Integer> numbers = new Chain<>();
        numbers.addAll(List.of(5, 10));

        Chain<String> described = numbers.map(new Describe());
        for (String s : described) System.out.print(s + " ");
        System.out.println();

        Chain<Number> halves = numbers.map(n -> n / 4.0);
        halves.addAll(numbers);
        for (Number n : halves) System.out.print(n + " ");
        System.out.println();
    }
}
```
```output
<5> <10> 
1.25 2.5 5 10 
```

Щоб не повторювати вузли, у цьому прикладі `Chain` зберігає елементи в `ArrayList`. Зовні різниці немає: `map` і `addAll` користуються лише `iterator()` та `addLast`. Це ще один доказ, що інкапсуляція корисна.

Рядок `n -> n / 4.0` — це **лямбда**, коротка форма запису класу з одним методом. Читайте її «візьми `n`, поверни `n / 4.0`». Лямбдам присвячено цілий розділ попереду, а поки досить того, що вона робить те саме, що й `Describe`, тільки в один рядок.

Маски спрацювали тут тричі. `Function<Object, String>` підійшла до списку цілих завдяки `? super T`. Результат-`Double` потрапив у `Chain<Number>`: тут `R` стало `Number`. І нарешті `halves.addAll(numbers)` прийняв список *цілих* у список *чисел* завдяки `? extends T`.

## Крок 4. Стек на масиві

**Стек** — колекція, де останній доданий елемент виходить першим, як стос тарілок. Три дії: `push` кладе, `pop` знімає, `peek` дивиться на верхній. Стек легко зробити з `Chain` і `addFirst`, та ми візьмемо масив, бо хочемо побачити, як живуть generics із масивами.

`new T[capacity]` писати не можна, про це був попередній урок. Тому тримаємо `Object[]`, а приведення ховаємо в одному місці:

```java run
import java.util.*;

public class Main {
    static class Stack<T> {
        private Object[] items = new Object[2];
        private int size;

        void push(T value) {
            if (size == items.length) {
                items = Arrays.copyOf(items, size * 2);
            }
            items[size++] = value;
        }

        T pop() {
            T top = peek();
            items[--size] = null;      // не тримаємо зайвого
            return top;
        }

        @SuppressWarnings("unchecked")  // кладе лише push(T)
        T peek() {
            if (size == 0) throw new NoSuchElementException("стек порожній");
            return (T) items[size - 1];
        }

        boolean isEmpty() { return size == 0; }
    }

    static boolean balanced(String text) {
        Stack<Character> open = new Stack<>();
        for (char c : text.toCharArray()) {
            switch (c) {
                case '(' -> open.push(')');
                case '[' -> open.push(']');
                case '{' -> open.push('}');
                case ')', ']', '}' -> {
                    if (open.isEmpty() || open.pop() != c) return false;
                }
                default -> { }
            }
        }
        return open.isEmpty();
    }

    public static void main(String[] args) {
        System.out.println(balanced("int[] a = {f(1), g(2)};"));
        System.out.println(balanced("f(a[1)]"));
        System.out.println(balanced("((("));
    }
}
```
```output
true
false
false
```

Метод `balanced` перевіряє дужки так, як це робить підсвітка в редакторі, де ви зараз пишете код. Відкрили дужку — кладемо в стек ту, якою її мають закрити. Зустріли закривальну — вона мусить збігтися з верхньою. Наприкінці стек має бути порожній.

Тут є дві тонкощі, які відрізняють акуратну колекцію від навчальної.

**Попередження приглушено обґрунтовано.** `@SuppressWarnings` стоїть на одному методі, а не на класі, і поруч записано, чому приведення безпечне: у `items` пише лише `push(T)`, а сам масив приватний. Без цього доказу анотація була б просто заклеєною лампочкою на панелі приладів.

**Знятий елемент затирають.** Якби `pop` лише зменшував `size`, посилання на об'єкт лишилося б у масиві. Програма до нього вже не дістанеться, але збирач сміття побачить посилання й не зможе його прибрати. Об'єкт витрачатиме пам'ять, доки комірку не перезапишуть. Саме так у Java й з'являються витоки пам'яті: не через забуте звільнення, а через забуте посилання.

> [!NOTE]
> У `open.pop() != c` порівнюються `Character` і `char`. Коли хоч один бік примітивний, другий розпаковується, тож порівнюються значення. Якби обидва були `Character`, оператор `!=` порівняв би посилання, і програма помилялася б для символів поза кешем.

:::quiz
Що станеться, якщо в `pop()` прибрати рядок із `= null` і лише зменшувати `size`?
- [x] Стек працюватиме правильно, але утримуватиме зняті об'єкти в пам'яті
- [ ] Наступний `peek()` поверне вже знятий елемент
- [ ] `push` почне пропускати комірки
- [ ] Компілятор попередить про heap pollution
! Правильність забезпечує `size`: усе, що вище за нього, для методів не існує. Але для збирача сміття масив лишається масивом, і посилання в ньому тримає об'єкт живим. Heap pollution — про невідповідність типів, а тут типи в порядку.
:::

## Крок 5. Pair і кеш

Лишилося скласти деталі докупи. **Кеш** зберігає результати дорогих обчислень: якщо вже рахували — віддай готове, інакше порахуй і запам'ятай. Щоб кеш не ріс вічно, обмежимо його розмір: коли місця немає, викидаємо найстаріший запис.

Ключ і значення зберігатимемо як `Pair<K, V>`, а спосіб обчислення передасть користувач. За PECS функція-обчислювач споживає ключ і виробляє значення:

```java run
import java.util.*;
import java.util.function.Function;

public class Main {
    record Pair<A, B>(A first, B second) {
        static <A, B> Pair<A, B> of(A first, B second) {
            return new Pair<>(first, second);
        }
    }

    static class Cache<K, V> {
        private final Deque<Pair<K, V>> entries = new ArrayDeque<>();
        private final int limit;
        private final Function<? super K, ? extends V> loader;

        Cache(int limit, Function<? super K, ? extends V> loader) {
            this.limit = limit;
            this.loader = loader;
        }

        V get(K key) {
            for (Pair<K, V> entry : entries) {
                if (entry.first().equals(key)) return entry.second();
            }
            V value = loader.apply(key);
            if (entries.size() == limit) entries.removeFirst();
            entries.addLast(Pair.of(key, value));
            return value;
        }
    }

    static class SlowSquare implements Function<Integer, Long> {
        public Long apply(Integer n) {
            System.out.println("  рахую " + n);
            return (long) n * n;
        }
    }

    public static void main(String[] args) {
        Cache<Integer, Long> squares = new Cache<>(2, new SlowSquare());
        System.out.println(squares.get(9));
        System.out.println(squares.get(9));
        System.out.println(squares.get(100_000));
        System.out.println(squares.get(3));      // 9 витіснено
        System.out.println(squares.get(9));
    }
}
```
```output
  рахую 9
81
81
  рахую 100000
10000000000
  рахую 3
9
  рахую 9
81
```

`Deque` — стандартна двобічна черга; наш `Chain` підійшов би теж, якби вмів `removeFirst`. Додати його ви можете просто зараз, у вправі нижче.

Зверніть увагу на `Pair.of`. Статична фабрика виводить обидва типи з аргументів, і в коді не лишається жодної кутової дужки. Тут це дрібниця, але до появи діаманта лише так і можна було не повторювати довгі типи двічі.

Наш кеш шукає ключ перебором, тому годиться для десятків записів. Для тисяч потрібен `HashMap`, який знаходить ключ майже миттєво. Як йому це вдається, розповість розділ про колекції. А ще наш кеш викидає запис, який найдавніше *додали*, навіть якщо ним щойно користувалися. Розумніше викидати той, який найдавніше *використовували*. Цю стратегію, LRU (least recently used), теж побачимо там.

:::exercise Черга з ланцюжка
Допишіть до `Chain` два методи:

- `removeFirst()` знімає перший вузол і повертає його значення; якщо список порожній, кидає `NoSuchElementException`;
- `drainTo(target)` перекладає всі елементи цього списку в кінець іншого, поки цей не спорожніє. `target` може бути списком ширшого типу: з `Chain<Integer>` можна злити в `Chain<Number>`.

Очікуваний вивід: `1`, потім `true`, потім `0.5 2 3 4` в одному рядку (кожен елемент друкується з пробілом після нього).

@hint У `removeFirst`: запам'ятайте `head.value`, посуньте `head = head.next`.
@hint Якщо після цього `head == null`, список спорожнів, і `tail` теж треба обнулити. Інакше наступний `addLast` почепить вузол до вже видаленого.
@hint Елементи споживає `target`, тож параметр — `Chain<? super T> target`.

```java starter
import java.util.*;

public class Main {
    static class Chain<T> {
        private static class Node<E> {
            final E value;
            Node<E> next;
            Node(E value) { this.value = value; }
        }

        private Node<T> head;
        private Node<T> tail;

        boolean isEmpty() { return head == null; }

        void addLast(T value) {
            Node<T> node = new Node<>(value);
            if (head == null) head = node;
            else tail.next = node;
            tail = node;
        }

        T removeFirst() {
            return null;    // TODO
        }

        // TODO: drainTo
    }

    public static void main(String[] args) {
        Chain<Integer> queue = new Chain<>();
        for (int i = 1; i <= 3; i++) queue.addLast(i);
        System.out.println(queue.removeFirst());

        Chain<Number> all = new Chain<>();
        all.addLast(0.5);
        // queue.drainTo(all);
        System.out.println(queue.isEmpty());

        queue.addLast(4);
        // queue.drainTo(all);
        // while (!all.isEmpty()) System.out.print(all.removeFirst() + " ");
        System.out.println();
    }
}
```
```java solution
import java.util.*;

public class Main {
    static class Chain<T> {
        private static class Node<E> {
            final E value;
            Node<E> next;
            Node(E value) { this.value = value; }
        }

        private Node<T> head;
        private Node<T> tail;

        boolean isEmpty() { return head == null; }

        void addLast(T value) {
            Node<T> node = new Node<>(value);
            if (head == null) head = node;
            else tail.next = node;
            tail = node;
        }

        T removeFirst() {
            if (head == null) throw new NoSuchElementException();
            T value = head.value;
            head = head.next;
            if (head == null) tail = null;
            return value;
        }

        void drainTo(Chain<? super T> target) {
            while (!isEmpty()) target.addLast(removeFirst());
        }
    }

    public static void main(String[] args) {
        Chain<Integer> queue = new Chain<>();
        for (int i = 1; i <= 3; i++) queue.addLast(i);
        System.out.println(queue.removeFirst());

        Chain<Number> all = new Chain<>();
        all.addLast(0.5);
        queue.drainTo(all);
        System.out.println(queue.isEmpty());

        queue.addLast(4);
        queue.drainTo(all);
        while (!all.isEmpty()) System.out.print(all.removeFirst() + " ");
        System.out.println();
    }
}
```
```output
1
true
0.5 2 3 4 
```
:::

## Підсумок

- Вузол списку — статичний вкладений клас із власним параметром, ітератор — внутрішній клас, який користується параметром списку.
- `Iterable` видає закладки, `Iterator` сам є закладкою. Реалізуйте перший, і цикл `for` запрацює з вашим класом.
- `map(Function<? super T, ? extends R>)`: функція споживає елементи й виробляє результати. Це PECS у найчастішому вжитку.
- Узагальнений масив ховають у приватному `Object[]`, а неперевірюване приведення роблять в одному місці з поясненням.
- Знятий елемент треба затерти, інакше масив утримає об'єкт у пам'яті.

Кілька разів у цьому проєкті ми писали `throw new NoSuchElementException()` і йшли далі. Що насправді відбувається після слова `throw`, куди летить цей об'єкт і хто його ловить? З цього починається наступний розділ.
