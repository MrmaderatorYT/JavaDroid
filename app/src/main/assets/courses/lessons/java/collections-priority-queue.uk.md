# PriorityQueue і купа

У приймальне відділення лікарні заходять люди: один із подряпиною, другий із нежитем, третього привезли з інфарктом. Звичайна черга обслужила б їх за порядком приходу. Лікарня чинить інакше й щоразу обирає *найтяжчого* з тих, хто чекає.

Як це запрограмувати? Список потребував би перегляду всіх пацієнтів щоразу: O(n). Відсортований список знаходить потрібного миттєво, але вставка нового зсуває елементи: знову O(n). `TreeSet` дає O(log n) на все, але він не терпить двох однакових і тримає у суворому порядку *всіх*, хоча нам потрібен лише один. Навіщо сортувати тих, до кого черга дійде через три години?

Структура, що робить рівно стільки, скільки треба, зветься **купою** (heap). У Java вона живе в класі `PriorityQueue`.

> [!NOTE]
> Купа як структура даних і купа як область пам'яті JVM — просто тезки. Між ними немає нічого спільного.

## Перше знайомство

```java run
PriorityQueue<Integer> queue = new PriorityQueue<>();
for (int n : new int[]{7, 3, 9, 1, 5}) queue.offer(n);

System.out.println("найменший: " + queue.peek());
System.out.println("надрукувати: " + queue);

System.out.print("забирати:   ");
while (!queue.isEmpty()) System.out.print(queue.poll() + " ");
System.out.println();
```
```output
найменший: 1
надрукувати: [1, 3, 9, 7, 5]
забирати:   1 3 5 7 9 
```

Забираємо — порядок ідеальний. Друкуємо — якась мішанина: 9 перед 7, а 7 перед 5. Це не помилка. Черга з пріоритетом обіцяє лише одне: **`poll` поверне найменший**. Про порядок решти вона мовчить, і цикл for-each теж покаже мішанину. Щоб побачити елементи за порядком, їх треба забирати.

Та мішанина насправді має строгу будову. Розгляньмо її.

## Дерево, складене в масив

Купа — це двійкове дерево з єдиним правилом: **батько не більший за своїх дітей**. Між собою брати можуть стояти як завгодно.

```text
              1                індекс 0
           /     \
          3       9            індекси 1, 2
        /   \
       7     5                 індекси 3, 4

масив:  [ 1 | 3 | 9 | 7 | 5 ]
          0   1   2   3   4
```

Правило слабше, ніж у дерева пошуку, і цього вистачає. Якщо кожен батько не більший за дітей, то корінь не більший за всіх. Мінімум завжди нагорі, дістати його — O(1).

А найкраще те, що дереву не потрібні вузли й посилання. Рівні заповнюють щільно, зліва направо, тому родичів знаходять арифметикою:

```text
батько(i)        = (i - 1) / 2
лівий син(i)     = 2 * i + 1
правий син(i)    = 2 * i + 2
```

Перевірте на малюнку: елемент 7 має індекс 3, його батько — (3 − 1) / 2 = 1, тобто 3. Збігається. Дерево лежить у суцільному масиві, тож окремих вузлів, як у `LinkedList`, немає, і пам'яті на посилання між ними не треба.

## Спливти й потонути

Лишилося навчитися міняти купу так, щоб правило не порушувалося. Дій дві.

**Додавання.** Ставимо новий елемент у кінець масиву. Він може бути меншим за батька. Тоді міняємо їх місцями й дивимося вище. Елемент *спливає*, доки не знайде своє місце. Це `siftUp`. Додаймо 2:

```text
      1                 1                 1
    /   \             /   \             /   \
   3     9    ──►    3     2    ──►    3     2
  / \   /           / \   /           / \   /
 7   5 2           7   5 9           7   5 9

 2 < 9: міняємо    2 > 1: стоп        готово
```

**Забирання.** Корінь віддаємо, а на його місце ставимо *останній* елемент масиву: так дерево лишиться щільним. Він, певно, завеликий для вершини. Міняємо його з меншим із двох синів і дивимося нижче. Елемент *тоне*: `siftDown`.

Обидва шляхи не довші за висоту дерева, а висота щільного двійкового дерева з n елементів — близько log₂ n. Для мільйона пацієнтів щонайбільше двадцять обмінів.

Тепер напишімо це власноруч:

```java run
import java.util.Arrays;

public class Main {
    static class MinHeap {
        private int[] data = new int[4];
        private int size;

        void add(int value) {
            if (size == data.length) {
                data = Arrays.copyOf(data, size * 2);
            }
            data[size] = value;
            siftUp(size++);
        }

        int poll() {
            if (size == 0) throw new IllegalStateException("порожньо");
            int top = data[0];
            data[0] = data[--size];
            siftDown(0);
            return top;
        }

        private void siftUp(int i) {
            while (i > 0) {
                int parent = (i - 1) / 2;
                if (data[parent] <= data[i]) return;
                swap(i, parent);
                i = parent;
            }
        }

        private void siftDown(int i) {
            while (2 * i + 1 < size) {
                int child = 2 * i + 1;
                if (child + 1 < size && data[child + 1] < data[child]) {
                    child++;                    // менший із синів
                }
                if (data[i] <= data[child]) return;
                swap(i, child);
                i = child;
            }
        }

        private void swap(int a, int b) {
            int t = data[a];
            data[a] = data[b];
            data[b] = t;
        }

        @Override
        public String toString() {
            return Arrays.toString(Arrays.copyOf(data, size));
        }
    }

    public static void main(String[] args) {
        MinHeap heap = new MinHeap();
        for (int n : new int[]{7, 3, 9, 1, 5}) heap.add(n);
        System.out.println(heap);
        heap.add(2);
        System.out.println(heap);
        System.out.println(heap.poll() + " " + heap);
        System.out.println(heap.poll() + " " + heap);
    }
}
```
```output
[1, 3, 9, 7, 5]
[1, 3, 2, 7, 5, 9]
1 [2, 3, 9, 7, 5]
2 [3, 5, 9, 7]
```

Перший рядок збігся з тим, що показав справжній `PriorityQueue`. Алгоритм той самий, лише без зайвих обмінів: бібліотечний клас тримає елемент «у руці» й записує його раз, коли знайде місце.

> [!DEEP]
> Чому тонути треба з *меншим* сином? Після обміну він стане батьком свого брата. Якби піднявся більший, правило порушилося б одразу. А ще купу можна збудувати з готового масиву за O(n), а не O(n log n): потопити по черзі всіх батьків, починаючи з останнього. Більшість їх стоїть унизу, тож тонути їм майже нікуди. Саме так працює конструктор `new PriorityQueue<>(collection)`.

:::quiz
У масиві купи лежить `[2, 5, 3, 9, 6, 4]`. Чи правильна це купа?
- [ ] Ні, бо масив не відсортовано
- [ ] Ні, бо 5 стоїть перед 3
- [x] Так: кожен батько не більший за своїх дітей
- [ ] Так, бо найменший елемент стоїть першим, а більше нічого й не треба
! Перевіряємо батьків: 2 ≤ 5 і 2 ≤ 3; 5 ≤ 9 і 5 ≤ 6; 3 ≤ 4. Брати (5 і 3) можуть стояти в будь-якому порядку. Остання відповідь схожа на правду, але мінімуму в корені замало: правило діє для *кожного* батька, інакше після першого `poll` нагорі опиниться не той елемент.
:::

## Свій пріоритет

Для власних об'єктів черга користується `Comparable` або компаратором із конструктора. Планувальник задач:

```java run
import java.util.Comparator;
import java.util.PriorityQueue;

public class Main {
    record Task(String name, int priority, int order) { }

    public static void main(String[] args) {
        PriorityQueue<Task> tasks = new PriorityQueue<>(
                Comparator.comparingInt(Task::priority).reversed()
                        .thenComparingInt(Task::order));

        int order = 0;
        tasks.add(new Task("полити квіти", 1, order++));
        tasks.add(new Task("загасити пожежу", 10, order++));
        tasks.add(new Task("відповісти на лист", 3, order++));
        tasks.add(new Task("зателефонувати мамі", 3, order++));

        while (!tasks.isEmpty()) {
            Task task = tasks.poll();
            System.out.println(task.priority() + " " + task.name());
        }
    }
}
```
```output
10 загасити пожежу
3 відповісти на лист
3 зателефонувати мамі
1 полити квіти
```

Навіщо поле `order`? Купа не гарантує нічого щодо *рівних* елементів: два завдання з пріоритетом 3 могли б вийти в будь-якому порядку. Порядковий номер робить чергу справедливою: за однакової важливості перший прийшов, перший вийшов.

> [!WARNING]
> Не змінюйте пріоритет об'єкта, що вже лежить у черзі. Вона про це не дізнається, і правило купи тихо зламається. Треба змінити — видаліть, змініть і додайте знову. Врахуйте, що `remove(object)` шукає перебором за O(n).

## Топ-K: коли найбільших шукає мінімум

Задача з будь-якої співбесіди: з мільйона оцінок знайти три найбільші. Відсортувати все — O(n log n), та ще й треба тримати мільйон у пам'яті. Є спосіб кращий і трохи парадоксальний: тримати купу з *найменшим* нагорі, але не більшу за K елементів.

```java run
int[] scores = {71, 95, 60, 88, 99, 42, 91, 77};
int k = 3;

PriorityQueue<Integer> best = new PriorityQueue<>();
for (int score : scores) {
    best.offer(score);
    if (best.size() > k) {
        System.out.print("вибув " + best.poll() + "; ");
    }
}
System.out.println();
while (!best.isEmpty()) System.out.print(best.poll() + " ");
System.out.println();
```
```output
вибув 60; вибув 71; вибув 42; вибув 88; вибув 77; 
91 95 99 
```

Подумайте про нагороду «топ-3» зі списком призерів. Коли з'являється новий претендент, його порівнюють із *найслабшим* із призерів. Саме він і має бути під рукою, нагорі купи. Разом O(n log k), а в пам'яті лише K елементів, хоч скільки їх протече повз.

:::quiz
Потрібно знайти 10 *найдешевших* товарів з мільйона, не тримаючи всіх у пам'яті. Яка купа потрібна?
- [ ] На 10 елементів, нагорі найдешевший
- [x] На 10 елементів, нагорі найдорожчий із відібраних
- [ ] На мільйон елементів, нагорі найдешевший
- [ ] На мільйон елементів, нагорі найдорожчий
! Новий товар змагається з найгіршим із десятки, а найгірший тут найдорожчий. Його й треба вміти миттєво знаходити та викидати: `new PriorityQueue<>(Comparator.reverseOrder())`. Купа на мільйон дала б правильну відповідь, але порушила б умову про пам'ять.
:::

## Найкоротший шлях

Наостанок — алгоритм, який прокладає маршрути в навігаторах. Є міста й дороги з відстанями, потрібен найкоротший шлях. **Алгоритм Дейкстри** каже: щоразу бери місто, до якого *найближче* з іще не оброблених, і перевір, чи не коротше через нього дістатися сусідів. «Щоразу бери найближче» — це робота для черги з пріоритетом.

```text
        4          5
   A ───────► B ───────► D
   │          ▲          ▲
   │ 1        │ 2        │
   └────────► C ─────────┘
                   8
```

```java run
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;

public class Main {
    record Road(String to, int length) { }
    record Step(String city, int distance) { }

    static int shortest(Map<String, List<Road>> map,
                        String from, String to) {
        Map<String, Integer> best = new HashMap<>();
        PriorityQueue<Step> queue = new PriorityQueue<>(
                Comparator.comparingInt(Step::distance));
        best.put(from, 0);
        queue.add(new Step(from, 0));

        while (!queue.isEmpty()) {
            Step step = queue.poll();
            if (step.city().equals(to)) return step.distance();
            if (step.distance() > best.get(step.city())) continue;

            for (Road road : map.getOrDefault(step.city(), List.of())) {
                int total = step.distance() + road.length();
                Integer known = best.get(road.to());
                if (known == null || total < known) {
                    best.put(road.to(), total);
                    queue.add(new Step(road.to(), total));
                }
            }
        }
        return -1;
    }

    public static void main(String[] args) {
        Map<String, List<Road>> map = Map.of(
                "A", List.of(new Road("B", 4), new Road("C", 1)),
                "B", List.of(new Road("D", 5)),
                "C", List.of(new Road("B", 2), new Road("D", 8)));
        System.out.println("A → B: " + shortest(map, "A", "B"));
        System.out.println("A → D: " + shortest(map, "A", "D"));
        System.out.println("D → A: " + shortest(map, "D", "A"));
    }
}
```
```output
A → B: 3
A → D: 8
D → A: -1
```

До B пряма дорога довжиною 4, але через C лише 1 + 2 = 3. А до D найкоротше 1 + 2 + 5 = 8.

Чому можна зупинитися, щойно дістали з черги потрібне місто? Бо черга віддає відстані за зростанням. Усі, хто ще чекає, не ближчі, а дороги від'ємної довжини не буває, тож коротшого обхідного шляху вже не знайдеться. Якби «довжини» могли бути від'ємними (скажімо, прибуток на ділянці), це міркування розсипалося б, і Дейкстра помилявся б.

Зверніть увагу на рядок із `continue`. Коли знаходимо коротший шлях, ми не шукаємо старий запис у черзі, щоб його виправити: це було б O(n). Просто додаємо новий, а застарілий, коли до нього дійде, впізнаємо й пропускаємо. Поширений прийом, що обходить слабке місце купи.

:::quiz
Чому в алгоритмі Дейкстри не вистачить звичайної черги `ArrayDeque`?
- [ ] Вона не приймає записів `Step`
- [ ] Вона повільніша за `PriorityQueue`
- [ ] У ній не може бути двох записів про те саме місто
- [x] Вона віддає місто, додане першим, а не найближче, тож перша знайдена відповідь може бути не найкоротшою
! У прикладі місто B потрапило б у чергу з відстанню 4 і вийшло б раніше за C, хоча через C до нього 3. `ArrayDeque` якраз швидша за купу, але порядок у неї інший. Її вистачило б, якби всі дороги мали однакову довжину: тоді «раніше додане» й «ближче» збігаються.
:::

:::exercise Злиття черг
Є кілька відсортованих масивів. Зберіть їх у один відсортований список, користуючись `PriorityQueue`, у якій одночасно лежить *не більше одного елемента від кожного масиву*. Так зливають журнали з різних серверів, що не вміщуються в пам'ять.

@hint У черзі тримайте не самі числа, а запис `Cursor(int[] source, int index)`. Порівнюйте за `source[index]`.
@hint Спершу покладіть по одному курсору з індексом 0 для кожного непорожнього масиву.
@hint Забрали курсор — допишіть його число в результат. Якщо в тому масиві є наступний елемент, покладіть `new Cursor(source, index + 1)`.

```java starter
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.PriorityQueue;

public class Main {
    record Cursor(int[] source, int index) {
        int value() { return source[index]; }
    }

    static List<Integer> merge(int[]... sources) {
        List<Integer> result = new ArrayList<>();
        PriorityQueue<Cursor> queue = new PriorityQueue<>(
                Comparator.comparingInt(Cursor::value));
        // TODO
        return result;
    }

    public static void main(String[] args) {
        System.out.println(merge(
                new int[]{1, 4, 9},
                new int[]{},
                new int[]{2, 3, 10, 11},
                new int[]{5}));
    }
}
```
```java solution
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.PriorityQueue;

public class Main {
    record Cursor(int[] source, int index) {
        int value() { return source[index]; }
    }

    static List<Integer> merge(int[]... sources) {
        List<Integer> result = new ArrayList<>();
        PriorityQueue<Cursor> queue = new PriorityQueue<>(
                Comparator.comparingInt(Cursor::value));
        for (int[] source : sources) {
            if (source.length > 0) queue.add(new Cursor(source, 0));
        }
        while (!queue.isEmpty()) {
            Cursor cursor = queue.poll();
            result.add(cursor.value());
            int next = cursor.index() + 1;
            if (next < cursor.source().length) {
                queue.add(new Cursor(cursor.source(), next));
            }
        }
        return result;
    }

    public static void main(String[] args) {
        System.out.println(merge(
                new int[]{1, 4, 9},
                new int[]{},
                new int[]{2, 3, 10, 11},
                new int[]{5}));
    }
}
```
```output
[1, 2, 3, 4, 5, 9, 10, 11]
```
:::

## Підсумок

- `PriorityQueue` віддає найменший елемент: `peek` за O(1), `offer` і `poll` за O(log n).
- Усередині — двійкове дерево в масиві, де батько не більший за дітей. Решта порядку не гарантована, тому `toString` і for-each показують мішанину.
- Новий елемент спливає (`siftUp`), а після `poll` останній тоне (`siftDown`).
- Для K найбільших тримають купу з K елементів, де нагорі *найменший* із них.
- Рівні пріоритети виходять у довільному порядку, якщо не додати порядковий номер.

Усі колекції, які ми розглядали, можна змінювати. Часом це саме те, чого хочеться уникнути, і в Java є для цього кілька несхожих між собою способів.
