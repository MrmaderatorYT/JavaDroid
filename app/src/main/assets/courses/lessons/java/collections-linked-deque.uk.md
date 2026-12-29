# LinkedList, ArrayDeque і стек

У `ArrayList` вставка на початок зсуває всі елементи. Просте міркування підказує вихід: не зберігаймо елементи підряд, хай кожен знає свого сусіда. Тоді вставка — це переставити два посилання. Так народжується **зв'язаний список**, гордість усіх підручників зі структур даних.

Автор `LinkedList` у Java, Джошуа Блох, 2015 року поцікавився в Twitter, чи хтось узагалі ним користується: сам він цей клас написав, але не користується ніколи. Дивна рекомендація від батька. У цьому уроці з'ясуємо, що не так з гарною ідеєю, і знайдемо кращу структуру для черг і стеків.

## Ланцюжок вузлів

Кожен елемент `LinkedList` лежить в окремому об'єкті-**вузлі**, який тримає значення й посилання на обох сусідів:

```text
first                                         last
  │                                             │
  ▼                                             ▼
┌──────┐  next   ┌──────┐  next   ┌──────┐
│ "А"  ├────────►│ "Б"  ├────────►│ "В"  │──► null
│      │◄────────┤      │◄────────┤      │
└──────┘  prev   └──────┘  prev   └──────┘
```

Збудуймо маленьку версію, щоб побачити, як змінюються посилання:

```java run
public class Main {
    static class Chain<E> {
        private static class Node<E> {
            final E value;
            Node<E> prev, next;
            Node(E value) { this.value = value; }
        }

        private Node<E> first, last;

        void addFirst(E value) {
            Node<E> node = new Node<>(value);
            node.next = first;
            if (first == null) last = node;
            else first.prev = node;
            first = node;
        }

        void addLast(E value) {
            Node<E> node = new Node<>(value);
            node.prev = last;
            if (last == null) first = node;
            else last.next = node;
            last = node;
        }

        E get(int index) {
            Node<E> node = first;
            for (int i = 0; i < index; i++) node = node.next;
            return node.value;
        }

        @Override
        public String toString() {
            StringBuilder text = new StringBuilder();
            for (Node<E> n = first; n != null; n = n.next) {
                if (n != first) text.append(" ⇄ ");
                text.append(n.value);
            }
            return text.toString();
        }
    }

    public static void main(String[] args) {
        Chain<String> chain = new Chain<>();
        chain.addLast("Б");
        chain.addLast("В");
        chain.addFirst("А");
        System.out.println(chain);
        System.out.println(chain.get(2));
    }
}
```
```output
А ⇄ Б ⇄ В
В
```

Додати з будь-якого краю — кілька присвоєнь, без копіювань і зсувів. Тут `LinkedList` справді має O(1). Але погляньте на `get`: індексів немає, доводиться *йти* ланцюжком. Справжній клас починає з ближчого кінця, та це однаково O(n).

> [!WARNING]
> Цикл `for (int i = 0; i < list.size(); i++) list.get(i)` на `LinkedList` перетворюється на O(n²): кожен `get` починає шлях від краю. Для списку на 100 000 елементів це мільярди кроків. Цикл for-each проходить ланцюжок один раз, бо ітератор пам'ятає свій вузол.

## Чому він програє навіть там, де мав би виграти

«Гаразд, — скаже читач, — але ж вставка *посередині* дешева!» Дешевою є лише сама вставка, коли ви вже стоїте на потрібному вузлі. А до нього треба дійти, і це O(n). Тож у нотації O обидва списки рівні. На практиці ж масив перемагає з великим відривом, і причин дві.

**Пам'ять.** На кожен елемент потрібен окремий вузол: заголовок об'єкта, три посилання. На 64-бітному HotSpot це 24 байти проти 4 байтів клітинки в масиві.

**Кеш процесора.** Пригадайте урок про багатовимірні масиви: процесор читає пам'ять цілими рядками по 64 байти. Клітинки масиву лежать поруч, тож наступні півтора десятка посилань уже завантажено. Вузли ж розкидані купою. Кожен `node.next` може означати похід в основну пам'ять, а це приблизно сотня наносекунд проти однієї. До того ж процесор не може підвантажити наступний вузол заздалегідь: його адресу він дізнається, лише прочитавши попередній.

А зсув масиву, якого ми так боялися? `System.arraycopy` пересуває суцільний блок, і сучасний процесор робить це гігабайтами за секунду. Погляньмо на вставку в середину:

```java run
int n = 20_000;
List<List<Integer>> lists = List.of(
        new ArrayList<Integer>(), new LinkedList<Integer>());
for (List<Integer> list : lists) {
    long start = System.nanoTime();
    for (int i = 0; i < n; i++) {
        list.add(list.size() / 2, i);
    }
    long ms = (System.nanoTime() - start) / 1_000_000;
    System.out.println(list.getClass().getSimpleName()
            + ": " + ms + " мс");
}
```
```output any
ArrayList: 10 мс
LinkedList: 167 мс
```

Конкретні числа залежать від пристрою, але переможець майже завжди той самий. «Структура для вставок посередині» програла саме на вставках посередині.

Коли ж `LinkedList` доречний? Коли ви йдете списком через `ListIterator` і водночас багато вставляєте й видаляєте *поруч із закладкою*. Таке буває рідко. Для всього іншого є ліпші варіанти.

:::quiz
Програма часто робить `list.add(list.size() / 2, x)` на списку з десятків тисяч елементів. Чому `LinkedList` тут повільніший за `ArrayList`?
- [ ] Бо `LinkedList` щоразу копіює всі вузли в новий ланцюжок
- [x] Бо до середини треба йти від вузла до вузла, а вони розкидані по пам'яті
- [ ] Бо `LinkedList` перевіряє елементи методом `equals`
- [ ] Бо в `ArrayList` вставка посередині коштує O(1)
! Обидва виконують O(n) роботи. Але масив зсувається одним суцільним блоком, а ланцюжок змушує процесор стрибати пам'яттю та чекати на кожен вузол. Самі посилання змінюються миттєво, дорогий саме шлях.
:::

## Кільцевий буфер

Тепер зробімо чергу як слід. Потрібен масив, який уміє дешево віддавати елементи *спереду*. Ідея несподівано проста: не зсуваймо елементи, зсуваймо **початок**.

Тримаємо два індекси: `head` — перший елемент, `tail` — місце для наступного. Забрали перший — `head` посунувся на один. Дійшли до краю масиву — перескакуємо на нуль. Масив ніби згорнуто в кільце:

```text
порядок елементів: C D E F G

  0   1   2   3   4   5   6   7
┌───┬───┬───┬───┬───┬───┬───┬───┐
│ F │ G │   │   │   │ C │ D │ E │
└───┴───┴───┴───┴───┴───┴───┴───┘
          ▲           ▲
         tail        head
```

Так улаштований **`ArrayDeque`**. Слово *deque* (читається «дек») — скорочення від double-ended queue, черга з двома кінцями. Додати чи забрати з будь-якого краю — O(1), пам'ять суцільна, вузлів немає. Коли кільце заповниться, воно переїде в більший масив, і вартість знову буде амортизованою.

Напишімо серце цієї структури, щоб побачити перескок:

```java run
import java.util.Arrays;

public class Main {
    static class Ring {
        private final String[] data = new String[4];
        private int head;
        private int size;

        void offer(String value) {
            if (size == data.length) {
                throw new IllegalStateException("повно");
            }
            data[(head + size) % data.length] = value;
            size++;
        }

        String poll() {
            if (size == 0) return null;
            String value = data[head];
            data[head] = null;
            head = (head + 1) % data.length;
            size--;
            return value;
        }

        @Override
        public String toString() {
            return Arrays.toString(data) + " head=" + head;
        }
    }

    public static void main(String[] args) {
        Ring ring = new Ring();
        for (String s : new String[]{"A", "B", "C", "D"}) ring.offer(s);
        System.out.println(ring);
        System.out.println(ring.poll() + ring.poll());
        ring.offer("E");
        System.out.println(ring);
        System.out.println(ring.poll() + ring.poll() + ring.poll());
        System.out.println(ring.poll());
    }
}
```
```output
[A, B, C, D] head=0
AB
[E, null, C, D] head=2
CDE
null
```

Елемент `E` фізично лежить у клітинці 0, *перед* `C`, але в черзі він останній. Операція `% data.length` і є тим перескоком.

> [!NOTE]
> `ArrayDeque` не приймає `null`: `add(null)` кине `NullPointerException`. Причина видна з нашого коду: `poll()` повертає `null`, коли черга порожня, і відрізнити «порожньо» від «там лежав null» стало б неможливо.

## Дві родини методів

У черг є дратівлива на перший погляд особливість: кожну дію можна зробити двома методами. Відрізняються вони тим, що стається в разі невдачі.

| Дія | Кидає виняток | Повертає особливе значення |
|---|---|---|
| додати в кінець | `add(x)` | `offer(x)` → `false` |
| забрати перший | `remove()` | `poll()` → `null` |
| подивитися на перший | `element()` | `peek()` → `null` |

Обирайте за змістом. Якщо порожня черга — звичайна річ (роботи поки немає), підходить `poll`. Якщо порожньою вона *не може* бути, беріть `remove`: помилка виявиться на місці, а не вилізе потім через `null`. Для `offer` різниця помітна лише в чергах з обмеженим розміром.

Дек додає до цього пари `addFirst`/`addLast`, `pollFirst`/`pollLast`, `peekFirst`/`peekLast`. З ними завжди видно, з яким кінцем працюють.

```java run
Deque<String> queue = new ArrayDeque<>();
queue.offer("перший");
queue.offer("другий");
queue.offerFirst("з дитиною");       // пропустімо вперед

while (!queue.isEmpty()) System.out.println(queue.poll());

System.out.println(queue.poll());
try {
    queue.remove();
} catch (NoSuchElementException e) {
    System.out.println("remove() на порожній черзі не жартує");
}
```
```output
з дитиною
перший
другий
null
remove() на порожній черзі не жартує
```

## Стек

Черга працює за правилом «перший прийшов, перший вийшов» (FIFO). **Стек** навпаки: «останній прийшов, перший вийшов» (LIFO), як стос тарілок. Скасування дії, кнопка «Назад», обхід каталогів без рекурсії — усе це стеки.

У Java є клас, який так і зветься, `java.util.Stack`. Не беріть його. Він з'явився в Java 1.0 і успадковує `Vector`, а отже, вміє вставляти елемент у середину стосу й видаляти знизу. Це той випадок, коли успадкування зруйнувало саму ідею. До того ж його методи щоразу беруть замок, хоча потік зазвичай один. Документація самого класу радить користуватися `Deque`:

```java run
Deque<String> undo = new ArrayDeque<>();
undo.push("набрано «Привіт»");
undo.push("набрано «світе»");
undo.push("вставлено картинку");

System.out.println("скасовано: " + undo.pop());
System.out.println("наступне:  " + undo.peek());
System.out.println(undo);
```
```output
скасовано: вставлено картинку
наступне:  набрано «світе»
[набрано «світе», набрано «Привіт»]
```

`push` кладе на *початок* дека, `pop` забирає звідти ж. Тому вивід іде від верхівки до дна. У старого `Stack` усе було навпаки, і про це варто пам'ятати, переписуючи давній код.

### Класична задача: дужки

Чи правильно розставлено дужки у виразі `{[()]}`? Лічильника замало: у `(]` кількості збігаються, а порядок неправильний. Закривна дужка має пасувати до *останньої* відкритої, а «останній» — це слово-підказка для стека.

```java run
import java.util.ArrayDeque;
import java.util.Deque;

public class Main {
    static boolean balanced(String text) {
        Deque<Character> expected = new ArrayDeque<>();
        for (char c : text.toCharArray()) {
            switch (c) {
                case '(' -> expected.push(')');
                case '[' -> expected.push(']');
                case '{' -> expected.push('}');
                case ')', ']', '}' -> {
                    if (expected.isEmpty() || expected.pop() != c) {
                        return false;
                    }
                }
                default -> { }
            }
        }
        return expected.isEmpty();
    }

    public static void main(String[] args) {
        System.out.println(balanced("int[] a = {f(1), b[2]};"));
        System.out.println(balanced("(]"));
        System.out.println(balanced("((1 + 2)"));
        System.out.println(balanced(")("));
    }
}
```
```output
true
false
false
false
```

Хитрість у тому, що ми кладемо не відкриту дужку, а ту, яку *очікуємо* побачити. Тоді перевірка зводиться до одного порівняння. Три способи помилитися дають три перевірки: не та дужка, закривна без відкритої (стек порожній) і незакрита (стек не порожній наприкінці). Саме так ваш редактор підсвічує парні дужки.

:::quiz
Що надрукує код?
`Deque<Integer> d = new ArrayDeque<>(); d.push(1); d.addLast(2); d.push(3); System.out.println(d);`
- [ ] `[1, 2, 3]`
- [ ] `[3, 2, 1]`
- [x] `[3, 1, 2]`
- [ ] `[2, 1, 3]`
! `push` додає на початок, `addLast` — у кінець. Після першого кроку `[1]`, після другого `[1, 2]`, після третього `[3, 1, 2]`. Варіант `[1, 2, 3]` вийшов би, якби всі три методи додавали в кінець.
:::

:::exercise Історія браузера
Реалізуйте клас `Browser` з кнопками «Назад» і «Вперед» на двох стеках.

- `open(page)` відкриває нову сторінку; попередня потрапляє в історію «назад», а історія «вперед» очищується;
- `back()` повертає на попередню сторінку, а поточна переходить у стек «вперед». Якщо повертатися нікуди, нічого не змінюється;
- `forward()` робить те саме в інший бік.

Кожен метод повертає поточну сторінку. Починаємо зі сторінки `дім`.

@hint У `back()` спершу перевірте `behind.isEmpty()`.
@hint Порядок дій у `back()`: покласти поточну в `ahead`, узяти нову з `behind`.

```java starter
import java.util.ArrayDeque;
import java.util.Deque;

public class Main {
    static class Browser {
        private final Deque<String> behind = new ArrayDeque<>();
        private final Deque<String> ahead = new ArrayDeque<>();
        private String current = "дім";

        String open(String page) {
            current = page;      // TODO
            return current;
        }

        String back() {
            return current;      // TODO
        }

        String forward() {
            return current;      // TODO
        }
    }

    public static void main(String[] args) {
        Browser b = new Browser();
        System.out.println(b.open("новини"));
        System.out.println(b.open("погода"));
        System.out.println(b.back());
        System.out.println(b.back());
        System.out.println(b.back());
        System.out.println(b.forward());
        System.out.println(b.open("музика"));
        System.out.println(b.forward());
        System.out.println(b.back());
    }
}
```
```java solution
import java.util.ArrayDeque;
import java.util.Deque;

public class Main {
    static class Browser {
        private final Deque<String> behind = new ArrayDeque<>();
        private final Deque<String> ahead = new ArrayDeque<>();
        private String current = "дім";

        String open(String page) {
            behind.push(current);
            ahead.clear();
            current = page;
            return current;
        }

        String back() {
            if (!behind.isEmpty()) {
                ahead.push(current);
                current = behind.pop();
            }
            return current;
        }

        String forward() {
            if (!ahead.isEmpty()) {
                behind.push(current);
                current = ahead.pop();
            }
            return current;
        }
    }

    public static void main(String[] args) {
        Browser b = new Browser();
        System.out.println(b.open("новини"));
        System.out.println(b.open("погода"));
        System.out.println(b.back());
        System.out.println(b.back());
        System.out.println(b.back());
        System.out.println(b.forward());
        System.out.println(b.open("музика"));
        System.out.println(b.forward());
        System.out.println(b.back());
    }
}
```
```output
новини
погода
новини
дім
дім
новини
музика
музика
новини
```
:::

## Підсумок

- `LinkedList` зберігає елементи в окремих вузлах: краї дешеві, а доступ за індексом — O(n).
- Навіть вставки посередині він зазвичай програє `ArrayList` через розкидані вузли та промахи кешу.
- `ArrayDeque` — це кільце в масиві: додати й забрати з обох кінців коштує O(1).
- Для стека беріть `Deque` з `push`, `pop` і `peek`, а клас `Stack` лишіть старому коду.
- `add`/`remove`/`element` кидають винятки, `offer`/`poll`/`peek` повертають `false` або `null`.

Усі ці структури шукають елемент перебором. Настав час познайомитися з тією, що знаходить його майже миттєво, і зрозуміти, у чому її фокус.
