# ArrayList зсередини

Масив у Java має сталу довжину: створили на 10 елементів, одинадцятий не влізе. `ArrayList` приймає скільки завгодно. При цьому всередині нього... звичайний масив. Як гумовий список зроблено з негумового матеріалу?

Відповідь проста, але за нею ховається цікаве питання про ціну. Якщо масив розтягують копіюванням, то додавання мільйона елементів мало б коштувати жахливо дорого. А воно коштує майже нічого. Розберімося, чому.

## Два поля

Якщо відкинути деталі, весь `ArrayList` тримається на двох полях:

```java
Object[] elementData;   // масив, більший, ніж треба
int size;               // скільки клітинок справді зайнято
```

Довжину масиву називають **ємністю** (capacity), а `size` — це те, що повертає метод `size()`. Поки ємність більша за розмір, `add` просто пише в наступну вільну клітинку:

```text
size = 5, ємність = 10

  0   1   2   3   4   5   6   7   8   9
┌───┬───┬───┬───┬───┬───┬───┬───┬───┬───┐
│ • │ • │ • │ • │ • │   │   │   │   │   │
└─┼─┴─┼─┴─┼─┴─┼─┴─┼─┴───┴───┴───┴───┴───┘
  ▼   ▼   ▼   ▼   ▼   ▲
 об'єкти десь у купі  сюди піде наступний
```

У клітинках лежать *посилання*, а не самі об'єкти. Звідси й тип `Object[]`: через стирання узагальнень під час виконання список не знає, рядки в ньому чи дати.

Метод `get(i)` бере `elementData[i]`. Це одна дія незалежно від того, десять елементів у списку чи десять мільйонів. Кажуть, що доступ за індексом коштує **O(1)**, тобто стільки ж за будь-якого розміру.

## Напишімо свій

Найкращий спосіб зрозуміти структуру — зробити її власноруч. Ось спрощений, але справний список:

```java run
import java.util.Arrays;

public class Main {
    static class SimpleList<E> {
        private Object[] data = new Object[2];
        private int size;

        void add(E value) {
            if (size == data.length) {
                int bigger = data.length + (data.length >> 1);
                data = Arrays.copyOf(data, bigger);
                System.out.println("  виросли до " + bigger);
            }
            data[size++] = value;
        }

        @SuppressWarnings("unchecked")
        E get(int index) {
            if (index < 0 || index >= size) {
                throw new IndexOutOfBoundsException(
                        "індекс " + index + ", розмір " + size);
            }
            return (E) data[index];
        }

        E remove(int index) {
            E old = get(index);
            int tail = size - index - 1;
            System.arraycopy(data, index + 1, data, index, tail);
            data[--size] = null;            // не тримаємо зайвого
            return old;
        }

        int size() { return size; }
    }

    public static void main(String[] args) {
        SimpleList<String> list = new SimpleList<>();
        for (String s : new String[]{"а", "б", "в", "г", "ґ"}) {
            System.out.println("add " + s);
            list.add(s);
        }
        System.out.println("прибрали " + list.remove(1));
        for (int i = 0; i < list.size(); i++) {
            System.out.print(list.get(i) + " ");
        }
        System.out.println();
        try {
            list.get(4);
        } catch (IndexOutOfBoundsException e) {
            System.out.println(e.getMessage());
        }
    }
}
```
```output
add а
add б
add в
  виросли до 3
add г
  виросли до 4
add ґ
  виросли до 6
прибрали б
а в г ґ 
індекс 4, розмір 4
```

Два рядки тут легко забути. Перший — перевірка індексу в `get`. Без неї `get(4)` повернув би `null` із порожньої клітинки замість помилки: масив же справді має шість місць. Другий — `data[--size] = null` під час видалення. Якби ми лише зменшили `size`, масив і далі тримав би посилання на видалений об'єкт, і збирач сміття не зміг би його прибрати. Це маленький витік пам'яті, і справжній `ArrayList` дбає про нього так само.

## У півтора раза

Коли місця немає, `ArrayList` створює новий масив приблизно в **1,5 раза** більший і копіює все туди. Порожній `new ArrayList<>()` спершу взагалі не виділяє клітинок, а з першим `add` отримує десять. Далі ємність росте так: 10, 15, 22, 33, 49, 73, 109…

Чому *множити*, а не додавати, скажімо, по 10 клітинок? Порахуймо, скільки елементів доведеться скопіювати, щоб набрати мільйон:

```java run
int n = 1_000_000;

long copiedPlus = 0;
for (int capacity = 10; capacity < n; capacity += 10) {
    copiedPlus += capacity;
}

long copiedTimes = 0;
int growths = 0;
for (int capacity = 10; capacity < n; capacity += capacity >> 1) {
    copiedTimes += capacity;
    growths++;
}

System.out.println("+10 щоразу: " + copiedPlus);
System.out.println("в 1,5 раза: " + copiedTimes
        + ", розширень " + growths);
```
```output
+10 щоразу: 49999500000
в 1,5 раза: 2430972, розширень 29
```

П'ятдесят мільярдів копіювань проти двох із половиною мільйонів. Додаючи сталу кількість, ми розширюємося сто тисяч разів, і щоразу тягнемо за собою дедалі довший хвіст, усього O(n²). Множачи, розширюємося 29 разів, і сума всіх копіювань лише в кілька разів більша за сам `n`.

Отже, *більшість* викликів `add` коштує одну дію, а зрідка трапляється дорогий. Якщо розподілити його ціну на всі дешеві, на кожен `add` припадає стала кількість роботи: у нас менш як три копіювання на елемент. Це називають **амортизованою** вартістю O(1). Як річний абонемент: заплатити за раз багато, але на один день виходять копійки.

> [!DEEP]
> Чому саме 1,5, а не 2? Більший множник означає менше копіювань, але більше порожнього місця: одразу після подвоєння половина масиву гуляє. Півтора — компроміс, за якого зайвого не більш ніж третина. Формула `old + (old >> 1)` ще й не вимагає множення дробів: зсув праворуч ділить на два.

:::quiz
Один виклик `add` на списку з мільйона елементів може скопіювати весь мільйон. Чому ж кажуть, що `add` у кінець коштує O(1)?
- [ ] Бо `System.arraycopy` копіює миттєво, незалежно від довжини
- [ ] Бо Java заздалегідь резервує місце на мільйон елементів
- [x] Бо такі виклики трапляються дедалі рідше, і в середньому на один `add` припадає стала робота
- [ ] Це помилка: насправді `add` коштує O(n)
! O(1) тут амортизоване. Після розширення до півтора мільйона наступні пів мільйона додавань обійдуться без копіювання й «відроблять» витрачене. `arraycopy` справді швидкий, але його час росте разом із довжиною.
:::

### Коли розмір відомий наперед

Якщо ви знаєте, що елементів буде сто тисяч, скажіть про це одразу: `new ArrayList<>(100_000)`. Жодного розширення не станеться. Для вже створеного списку є `ensureCapacity(n)`, а якщо список виріс і більше не змінюватиметься, `trimToSize()` обріже порожній хвіст. Обидва методи належать саме класові `ArrayList`, в інтерфейсі `List` їх немає, тож змінну доведеться оголосити як `ArrayList`.

> [!WARNING]
> Ємність — це не розмір. Після `new ArrayList<>(100)` список *порожній*, і `list.set(0, x)` кине `IndexOutOfBoundsException`. Місце підготовлено, але елементів у ньому немає.

## Вставка й видалення посередині

Масив не має дірок. Щоб вставити елемент на початок, треба посунути *всі* інші на одну клітинку. Що ближче до кінця вставка, то менше зсувів:

```text
add(1, X)
до:     A   B   C   D   _
             ╲   ╲   ╲
після:  A   X   B   C   D
```

Отже, `add(0, x)` та `remove(0)` коштують **O(n)**. Щоб відчути різницю, порахуймо зсуви для двох способів спорожнити список:

```java run
int n = 100_000;

long shiftsFromStart = 0;
for (int size = n; size > 0; size--) shiftsFromStart += size - 1;

long shiftsFromEnd = 0;     // remove(size - 1) нічого не зсуває

System.out.println("з початку: " + shiftsFromStart);
System.out.println("з кінця:   " + shiftsFromEnd);

List<Integer> list = new ArrayList<>();
for (int i = 0; i < 5; i++) list.add(i);
while (!list.isEmpty()) {
    System.out.print(list.remove(list.size() - 1) + " ");
}
System.out.println();
```
```output
з початку: 4999950000
з кінця:   0
4 3 2 1 0 
```

П'ять мільярдів проти нуля. Тож якщо вам потрібна черга, де беруть із початку, `ArrayList` — поганий вибір, і в наступному уроці з'явиться правильний. Зате як *стек*, де працюють лише з кінцем, він чудовий.

А якщо треба видалити багато елементів за умовою, згадайте `removeIf`: він ущільнює масив за один прохід, O(n) на всю роботу.

## Пастка: remove(int) чи remove(Object)

У списку чисел живе одна з найвідоміших пасток Java. Метод `remove` перевантажено: він приймає або *індекс*, або *елемент*.

```java run
List<Integer> numbers = new ArrayList<>(List.of(10, 20, 30, 2));

numbers.remove(2);                      // індекс 2
System.out.println(numbers);

numbers.remove(Integer.valueOf(2));     // елемент 2
System.out.println(numbers);

System.out.println(numbers.remove(Integer.valueOf(99)));
```
```output
[10, 20, 2]
[10, 20]
false
```

Літерал `2` має тип `int`, тому компілятор обирає `remove(int index)`: точний збіг завжди перемагає автопакування. Щоб видалити саме число, треба передати об'єкт. З рядками такої двозначності немає, і тому пастка завжди чекає там, де про неї забули.

Різниця є і в ціні. Видалення за об'єктом спершу *шукає* його від початку, викликаючи `equals`, а вже тоді зсуває хвіст. Це O(n) у будь-якому разі. Так само шукають `contains` та `indexOf`.

:::quiz
Список `ids` має тип `List<Integer>` і містить `[5, 6, 7]`. Що станеться після `ids.remove(5)`?
- [ ] Список стане `[6, 7]`
- [ ] Нічого, повернеться `false`
- [x] `IndexOutOfBoundsException`: елемента з індексом 5 немає
- [ ] Помилка компіляції через двозначність
! `5` — це `int`, тож викличеться `remove(int index)`, а в списку лише індекси 0–2. Двозначності немає: перевантаження без пакування має перевагу. Щоб видалити число п'ять, пишуть `ids.remove(Integer.valueOf(5))`.
:::

## subList: вікно, а не копія

`list.subList(from, to)` повертає частину списку від `from` включно до `to` *не включно*. Важливо, що нових клітинок при цьому не з'являється. Це **вид** (view): маленький об'єкт, що пам'ятає зсув і довжину та звертається до оригіналу.

```java run
List<String> days = new ArrayList<>(
        List.of("пн", "вт", "ср", "чт", "пт", "сб", "нд"));

List<String> weekend = days.subList(5, 7);
weekend.set(0, "СУБОТА");
System.out.println(days);

days.subList(1, 4).clear();             // виріжемо середину
System.out.println(days);

try {
    System.out.println(weekend.size());
} catch (ConcurrentModificationException e) {
    System.out.println("старе вікно більше не дійсне");
}
```
```output
[пн, вт, ср, чт, пт, СУБОТА, нд]
[пн, пт, СУБОТА, нд]
старе вікно більше не дійсне
```

Зміни проходять крізь вікно в обидва боки. Другий приклад — корисна ідіома: `subList(a, b).clear()` вирізає проміжок одним зсувом. А третій нагадує про межу: якщо структурно змінити оригінал *в обхід* вікна, воно стає недійсним.

> [!TIP]
> Є й тонша пастка. Маленьке вікно тримає посилання на весь великий список, тож зберегти `huge.subList(0, 10)` надовго означає не дати зникнути мільйону елементів. Потрібна незалежна частина — копіюйте: `new ArrayList<>(huge.subList(0, 10))`.

## Скільки це важить

Для списку `Integer` на мільйон елементів масив посилань займає близько 4 МБ (посилання на HotSpot зазвичай 4 байти, стиснені), та ще кожен об'єкт `Integer` — 16 байтів. Разом близько 20 МБ проти 4 МБ у `int[]`. Для більшості програм це дрібниця. Для обробки зображень чи звуку — привід повернутися до масивів примітивів.

Ось зведення:

| Операція | Вартість | Чому |
|---|---|---|
| `get(i)`, `set(i, x)` | O(1) | одна клітинка |
| `add(x)` у кінець | O(1) амортизовано | зрідка розширення |
| `remove(size - 1)` | O(1) | зсувати нічого |
| `add(0, x)`, `remove(0)` | O(n) | зсув усього |
| `contains`, `indexOf`, `remove(Object)` | O(n) | перегляд від початку |

:::exercise Вставка в SimpleList
Допишіть у спрощеному списку метод `add(int index, E value)`: він вставляє елемент перед тим, що стоїть на позиції `index`. Дозволені індекси від 0 до `size` *включно* (вставка в самий кінець). За інших індексів киньте `IndexOutOfBoundsException` із текстом `індекс I`, де I — переданий індекс. Не забудьте розширити масив, якщо він повний.

@hint Перевірте індекс до будь-яких змін, інакше список лишиться напівзміненим.
@hint Зсув праворуч: `System.arraycopy(data, index, data, index + 1, size - index)`. Метод коректно працює, навіть коли ділянки перекриваються.

```java starter
import java.util.Arrays;

public class Main {
    static class SimpleList<E> {
        private Object[] data = new Object[2];
        private int size;

        void add(int index, E value) {
            // TODO: перевірка, розширення, зсув
            data[size++] = value;
        }

        @Override
        public String toString() {
            return Arrays.toString(Arrays.copyOf(data, size));
        }
    }

    public static void main(String[] args) {
        SimpleList<String> list = new SimpleList<>();
        list.add(0, "в");
        list.add(0, "а");
        list.add(1, "б");
        list.add(3, "г");
        System.out.println(list);
        try {
            list.add(9, "?");
        } catch (IndexOutOfBoundsException e) {
            System.out.println(e.getMessage());
        }
        System.out.println(list);
    }
}
```
```java solution
import java.util.Arrays;

public class Main {
    static class SimpleList<E> {
        private Object[] data = new Object[2];
        private int size;

        void add(int index, E value) {
            if (index < 0 || index > size) {
                throw new IndexOutOfBoundsException("індекс " + index);
            }
            if (size == data.length) {
                data = Arrays.copyOf(data, size + (size >> 1));
            }
            System.arraycopy(data, index, data, index + 1, size - index);
            data[index] = value;
            size++;
        }

        @Override
        public String toString() {
            return Arrays.toString(Arrays.copyOf(data, size));
        }
    }

    public static void main(String[] args) {
        SimpleList<String> list = new SimpleList<>();
        list.add(0, "в");
        list.add(0, "а");
        list.add(1, "б");
        list.add(3, "г");
        System.out.println(list);
        try {
            list.add(9, "?");
        } catch (IndexOutOfBoundsException e) {
            System.out.println(e.getMessage());
        }
        System.out.println(list);
    }
}
```
```output
[а, б, в, г]
індекс 9
[а, б, в, г]
```
:::

## Підсумок

- `ArrayList` — це масив із запасом і лічильник зайнятих клітинок.
- Розширення в 1,5 раза робить `add` у кінець дешевим: O(1) амортизовано.
- Доступ за індексом миттєвий, а вставка й видалення спереду зсувають увесь хвіст.
- `remove(2)` видаляє за індексом, `remove(Integer.valueOf(2))` — за значенням.
- `subList` — вікно в оригінал, а не копія.

Ми з'ясували, що початок масиву — незручне місце. Далі подивимося на структури, які люблять працювати з обома кінцями, і на одну, яку всі вчать, але мало хто потребує.
