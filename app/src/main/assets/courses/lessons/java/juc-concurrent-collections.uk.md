# Конкурентні колекції

`HashMap` не призначений для кількох потоків. Це написано в документації, і це легко пропустити повз вуха, бо зазвичай «наче працює». Подивімося, як саме воно не працює:

```java run jvm
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public class Main {
    static int fill(Map<Integer, Integer> map) throws InterruptedException {
        Thread[] threads = new Thread[4];
        for (int t = 0; t < threads.length; t++) {
            int from = t * 5_000;
            threads[t] = new Thread(() -> {
                for (int i = 0; i < 5_000; i++) map.put(from + i, i);
            });
            threads[t].start();
        }
        for (Thread thread : threads) thread.join();
        return map.size();
    }

    public static void main(String[] args) throws InterruptedException {
        System.out.println("HashMap:           " + fill(new HashMap<>()));
        System.out.println("ConcurrentHashMap: "
                + fill(new ConcurrentHashMap<>()));
    }
}
```
```output any
HashMap:           14327
ConcurrentHashMap: 20000
```

Усі ключі різні, жоден потік не перезаписує чужого, а тисячі записів зникли. Два потоки поклали вузли в один порожній кошик, і другий затер першого. Або один розширював таблицю, поки інший дописував у стару. Та й сам розмір `HashMap` рахує звичайним `++size`, який губить збільшення так само, як `visits++`. Винятку немає, просто немає даних.

Перше, що спадає на думку, — загорнути мапу в замок. Подивімося, чому цього замало, а потім розберемо, як `ConcurrentHashMap` обходиться майже без замків.

## Чому не вистачає synchronizedMap

`Collections.synchronizedMap(map)` повертає обгортку, у якій кожен метод виконується під одним монітором. Мапа вже не псується, проте лишаються дві біди.

**Черга.** Один замок на все: потік, що читає ключ «Львів», чекає на того, хто пише «Одеса», хоча ці кошики не мають нічого спільного.

**Складені дії.** Кожен метод атомарний окремо, а код зазвичай робить кілька кроків:

```java
Map<String, Integer> visits = Collections.synchronizedMap(new HashMap<>());

Integer old = visits.get(city);              // замок узяли й віддали
visits.put(city, old == null ? 1 : old + 1); // знову взяли, але пізно
```

Між двома рядками інший потік устигне зробити те саме, і одне відвідування зникне. Знайома гонитва «прочитав, змінив, записав», лише тепер у ролі змінної ціла мапа. Обхід теж треба захищати вручну, блоком `synchronized (visits) { … }` навколо всього циклу, інакше отримаєте `ConcurrentModificationException`.

## Замок на кошик, а не на мапу

Згадайте будову `HashMap`: масив кошиків, у кожному ланцюжок вузлів або дерево. `ConcurrentHashMap` влаштований так само, але на кожному кроці шукає найдешевший спосіб не заважати іншим.

```text
таблиця
 [0] ─→ null            put: CAS(null → вузол), без замка
 [1] ─→ (Львів) ─→ (Одеса)
          ↑ put: synchronized на цьому вузлі
 [2] ─→ null
 [3] ─→ (Київ)          get: просто читаємо, без замка
```

- **Читання** не бере замка ніколи. Значення й посилання на наступний вузол `volatile`, тож `get` іде ланцюжком і бачить свіжі значення.
- **Запис у порожній кошик** — один CAS. Не вийшло, отже, хтось випередив, і спробуємо інакше.
- **Запис у непорожній кошик** бере `synchronized` на *першому вузлі* саме цього кошика. Решта таблиці вільна.
- **Розширення** виконують гуртом: потік, який натрапив на таблицю в процесі переїзду, допомагає переносити кошики, а не чекає.

У добре заповненій мапі кошиків тисячі, тож імовірність, що два потоки зійдуться на одному, мала. Тому й говорять, що мапа *масштабується*: більше ядер — більше роботи за секунду.

> [!NOTE]
> У Java 7 і раніше мапу ділили на сегменти, типово 16, кожен із власним замком. Про ці сегменти досі розповідають у старих статтях і на співбесідах. Із Java 8 їх немає, а параметр `concurrencyLevel` у конструкторі лишився тільки підказкою про початковий розмір.

## Складені дії одним викликом

Мапа, у якій кожен метод безпечний, не рятує від гонитви *між* методами. Тому `ConcurrentHashMap` пропонує атомарні «комбіновані» операції. Уся логіка передається функцією і виконується, доки кошик належить нам.

```java run jvm
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

public class Main {
    public static void main(String[] args) throws InterruptedException {
        String[] pages = {
            "кіт спить кіт муркоче",
            "пес спить",
            "кіт та пес спить"
        };
        ConcurrentMap<String, Integer> words = new ConcurrentHashMap<>();

        Thread[] threads = new Thread[pages.length];
        for (int t = 0; t < pages.length; t++) {
            String page = pages[t];
            threads[t] = new Thread(() -> {
                for (String word : page.split(" ")) {
                    words.merge(word, 1, Integer::sum);
                }
            });
            threads[t].start();
        }
        for (Thread thread : threads) thread.join();
        System.out.println(new TreeMap<>(words));
    }
}
```
```output
{кіт=3, муркоче=1, пес=2, спить=3, та=1}
```

`merge(ключ, 1, Integer::sum)` читається так: немає ключа — поклади 1, є — заміни старе на суму. Ось уся родина:

| Метод | Коли викликає функцію |
|---|---|
| `putIfAbsent(k, v)` | функції немає; кладе, якщо порожньо |
| `computeIfAbsent(k, f)` | лише якщо ключа немає |
| `computeIfPresent(k, f)` | лише якщо ключ є |
| `compute(k, f)` | завжди; старе значення може бути `null` |
| `merge(k, v, f)` | якщо ключ є, інакше кладе `v` |
| `replace(k, old, new)` | функції немає; замінює, якщо там досі `old` (через `equals`) |

Якщо функція повернула `null`, запис видаляють (а `computeIfAbsent` його просто не створює). Найкорисніший у щоденній роботі `computeIfAbsent`: ним роблять кеш («порахуй один раз») і мапу списків.

```java run
ConcurrentHashMap<String, String> cache = new ConcurrentHashMap<>();
Function<String, String> slow = key -> {
    System.out.println("рахую для " + key);
    return key.toUpperCase(Locale.ROOT);
};
System.out.println(cache.computeIfAbsent("java", slow));
System.out.println(cache.computeIfAbsent("java", slow));
System.out.println(cache.putIfAbsent("java", "інше"));
System.out.println(cache);
```
```output
рахую для java
JAVA
JAVA
JAVA
{java=JAVA}
```

`ConcurrentHashMap` обіцяє, що для відсутнього ключа функція виконається рівно один раз, навіть якщо по нього прийшли десять потоків. Дев'ять зачекають на результат десятого.

> [!WARNING]
> Функція працює, тримаючи замок кошика. Тому вона має бути короткою й **не чіпати ту саму мапу**. Довгий запит до мережі всередині `computeIfAbsent` заблокує всіх, хто потрапив у той самий кошик, а рекурсивне оновлення закінчиться `IllegalStateException: Recursive update` або зависанням.

:::quiz
Код: `if (!map.containsKey(id)) map.put(id, createSession(id));`, де `map` — `ConcurrentHashMap`. Що може піти не так?
- [ ] Нічого, обидва методи потокобезпечні
- [ ] Мапа пошкодиться зсередини
- [x] Два потоки створять дві сесії, і один працюватиме з тією, якої в мапі вже немає
- [ ] `put` кине `ConcurrentModificationException`
! Структура мапи ціла, зламано логіку: обидва потоки побачили «немає», обидва створили. Останній `put` перезаписав попередній. Ліки — `map.computeIfAbsent(id, key -> createSession(key))`.
:::

## Чому немає null

`HashMap` дозволяє `null` і як ключ, і як значення, а `ConcurrentHashMap` кидає `NullPointerException` на обидва. Це не недогляд. Якщо `get(key)` повернув `null`, що це означає: ключа немає чи під ним лежить `null`? У `HashMap` можна перепитати через `containsKey`. А в конкурентній мапі між двома запитаннями її могли змінити, тож відповідь на друге вже нічого не каже про перше. Заборона `null` робить `get` однозначним: `null` — отже, ключа не було.

## Колекція, яка змінюється на очах

Що робити з обходом? Обіцяти точний знімок дорого, кидати `ConcurrentModificationException` безглуздо, адже зміни тут норма. Тому ітератори **слабко узгоджені** (weakly consistent). Вони:

- ніколи не кидають `ConcurrentModificationException`;
- кожен елемент віддають не більше одного разу;
- зміни, зроблені після початку обходу, *можуть* показати, а можуть і ні.

```java run
ConcurrentMap<Integer, String> map = new ConcurrentHashMap<>();
for (int i = 1; i <= 5; i++) map.put(i, "n" + i);

for (Integer key : map.keySet()) {
    if (key % 2 == 0) map.remove(key);   // у HashMap тут був би виняток
}
System.out.println(map.size() + " " + map.containsKey(4));
```
```output
3 false
```

З тієї ж причини приблизний і `size()`. Мапа рахує елементи так, як `LongAdder`: комірками, а потім додає. Поки її змінюють, відповідь — це «десь стільки було щойно». Умова `if (map.size() < 100) map.put(…)` не втримає ліміт; для лімітів є семафор. Для великих мап є `mappingCount()`, який повертає `long`.

:::quiz
Під час обходу `ConcurrentHashMap` інший потік додав новий ключ. Чи побачить його ітератор?
- [ ] Так, обов'язково
- [ ] Ні, ітератор обходить знімок, зроблений на початку
- [ ] Буде `ConcurrentModificationException`
- [x] Невідомо: залежить від того, чи пройшов він уже відповідний кошик
! Ітератор іде таблицею кошик за кошиком. Ключ потрапив попереду — побачить, позаду — ні. Знімок робить `CopyOnWriteArrayList`, а винятків слабко узгоджені ітератори не кидають. Код, який обходить конкурентну мапу, має бути готовий до обох варіантів.
:::

Є й множина: `ConcurrentHashMap.newKeySet()`. Це та сама мапа, у якої видно лише ключі.

## CopyOnWriteArrayList: копія на кожен запис

Список слухачів подій: додають раз при старті, обходять тисячі разів. Для такого профілю є радикальне рішення. `CopyOnWriteArrayList` тримає звичайний масив і **ніколи його не змінює**. Кожен `add` копіює весь масив, дописує й одним записом підміняє посилання. Впізнаєте? Це той самий незмінний знімок у `volatile`-полі з уроку про `ReadWriteLock`.

```java run
List<String> listeners = new CopyOnWriteArrayList<>(List.of("журнал", "звук"));

for (String listener : listeners) {
    System.out.println("подія → " + listener);
    if (listener.equals("журнал")) listeners.add("вібрація");
}
System.out.println(listeners);

Iterator<String> iterator = listeners.iterator();
iterator.next();
try {
    iterator.remove();
} catch (UnsupportedOperationException e) {
    System.out.println("знімок змінювати не можна");
}
```
```output
подія → журнал
подія → звук
[журнал, звук, вібрація]
знімок змінювати не можна
```

Слухач, доданий посеред обходу, у цьому обході не з'явився: цикл іде старим масивом. Читання не коштує нічого, зате запис копіює все. Тисяча `add` поспіль у такий список — це близько пів мільйона скопійованих посилань. Багато елементів і часті зміни — не його клієнт.

## ConcurrentSkipListMap: порядок без дерева

`TreeMap` тримає ключі впорядкованими завдяки червоно-чорному дереву. Його балансування перевішує вузли в кількох місцях одразу, і зробити таке без великого замка дуже складно. Тому впорядкована конкурентна мапа збудована на іншій структурі, на **списку з пропусками** (skip list).

```text
рівень 2:  3 ─────────────────→ 21 ──────────→ ∅
рівень 1:  3 ───────→ 9 ──────→ 21 ──────────→ ∅
рівень 0:  3 → 5 → 7 → 9 → 14 → 21 → 27 → 30 → ∅
```

Унизу звичайний відсортований список. Над ним рідші «експреси»: кожен вузол потрапляє на вищий рівень випадково. Шукаючи 27, їдемо експресом до 21, спускаємося й робимо крок. У середньому виходить O(log n), як у дерева. А вставка змінює лише кілька сусідніх посилань, кожне через CAS.

```java run
NavigableMap<Integer, String> stops = new ConcurrentSkipListMap<>();
stops.put(900, "Полтава");
stops.put(730, "Київ");
stops.put(1115, "Харків");

System.out.println(stops);
System.out.println("після 8:00 → " + stops.ceilingEntry(800));
System.out.println("до 10:00 → " + stops.headMap(1000).values());
```
```output
{730=Київ, 900=Полтава, 1115=Харків}
після 8:00 → 900=Полтава
до 10:00 → [Київ, Полтава]
```

Множина-близнюк зветься `ConcurrentSkipListSet`.

## Що обрати

| Потрібно | Колекція |
|---|---|
| Мапа для кількох потоків | `ConcurrentHashMap` |
| Те саме, але впорядкована | `ConcurrentSkipListMap` |
| Множина | `ConcurrentHashMap.newKeySet()` |
| Малий список, майже лише читання | `CopyOnWriteArrayList` |
| Черга без очікування | `ConcurrentLinkedQueue` |
| Черга, яка вміє чекати | `BlockingQueue`, наступний урок |
| Дані ніколи не змінюються | `List.of`, `Map.copyOf` |

> [!TIP]
> Оголошуючи змінну, пишіть `ConcurrentMap` або `ConcurrentHashMap`, а не просто `Map`. Інтерфейс `Map` теж має `merge` і `compute`, але не обіцяє атомарності. Тип у сигнатурі чесно попередить того, хто читатиме код.

:::exercise Покажчик до книжки
Три потоки читають по одній сторінці. Побудуйте покажчик: для кожного слова — множина номерів сторінок, де воно трапляється. Надрукуйте слова за абеткою, по рядку на слово, у форматі `слово: [1, 3]`, сторінки за зростанням.

Допишіть метод `index`. Мапа й множини мають витримувати одночасну роботу потоків.

@hint Множину для нового слова створює `computeIfAbsent(word, w -> …)`, і він же повертає її, тож `.add(page)` можна дописати одразу.
@hint `new ConcurrentSkipListSet<>()` безпечна для потоків і сама тримає порядок.

```java starter jvm
import java.util.Set;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.ConcurrentSkipListMap;
import java.util.concurrent.ConcurrentSkipListSet;

public class Main {
    static final ConcurrentMap<String, Set<Integer>> book =
            new ConcurrentSkipListMap<>();

    static void index(int page, String text) {
        // TODO: кожне слово додати до покажчика
    }

    public static void main(String[] args) throws InterruptedException {
        String[] pages = {"потік замок черга", "замок атом", "черга потік атом потік"};
        Thread[] threads = new Thread[pages.length];
        for (int t = 0; t < pages.length; t++) {
            int page = t + 1;
            String text = pages[t];
            threads[t] = new Thread(() -> index(page, text));
            threads[t].start();
        }
        for (Thread thread : threads) thread.join();
        book.forEach((word, where) -> System.out.println(word + ": " + where));
    }
}
```
```java solution jvm
import java.util.Set;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.ConcurrentSkipListMap;
import java.util.concurrent.ConcurrentSkipListSet;

public class Main {
    static final ConcurrentMap<String, Set<Integer>> book =
            new ConcurrentSkipListMap<>();

    static void index(int page, String text) {
        for (String word : text.split(" ")) {
            book.computeIfAbsent(word, w -> new ConcurrentSkipListSet<>())
                    .add(page);
        }
    }

    public static void main(String[] args) throws InterruptedException {
        String[] pages = {"потік замок черга", "замок атом", "черга потік атом потік"};
        Thread[] threads = new Thread[pages.length];
        for (int t = 0; t < pages.length; t++) {
            int page = t + 1;
            String text = pages[t];
            threads[t] = new Thread(() -> index(page, text));
            threads[t].start();
        }
        for (Thread thread : threads) thread.join();
        book.forEach((word, where) -> System.out.println(word + ": " + where));
    }
}
```
```output
атом: [2, 3]
замок: [1, 2]
потік: [1, 3]
черга: [1, 3]
```
:::

> [!DEEP]
> У вправі для мапи взято `ConcurrentSkipListMap`, і тут є тонкість. Його `computeIfAbsent` не гарантує єдиного виклику функції: два потоки можуть створити по множині, але в мапу потрапить одна, і її ж отримають обидва. Зайва порожня множина піде до сміття. Якби функція відкривала файл, це вже була б проблема, а `ConcurrentHashMap` таку гарантію дає.

## Підсумок

- `ConcurrentHashMap` читає без замків, у порожній кошик пише через CAS, а в зайнятий — під замком на першому вузлі.
- Безпечні методи не роблять безпечною їхню послідовність. Для «перевір і зміни» беріть `merge`, `compute`, `computeIfAbsent`.
- `null` заборонено, бо інакше `get` був би двозначним. `size()` приблизний, ітератори слабко узгоджені.
- `CopyOnWriteArrayList` — для рідких змін і частих обходів, `ConcurrentSkipListMap` — коли потрібен порядок.

Лишилася остання колекція, найважливіша для архітектури програм: черга, яка вміє змусити почекати і того, хто бере, і того, хто кладе.
