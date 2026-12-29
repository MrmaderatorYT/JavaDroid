# Композиція проти успадкування

Нам потрібна множина рядків, яка рахує, скільки разів до неї намагалися щось додати. Множина в бібліотеці вже є, `HashSet`. Здається, це ідеальна нагода для успадкування: беремо готовий клас, перевизначаємо два методи додавання, і готово.

```java run
import java.util.Collection;
import java.util.HashSet;
import java.util.List;

public class Main {
    public static void main(String[] args) {
        CountingSet set = new CountingSet();
        set.addAll(List.of("а", "б", "в"));
        System.out.println("спроб: " + set.attempts());
    }
}

class CountingSet extends HashSet<String> {
    private int attempts = 0;

    @Override
    public boolean add(String s) {
        attempts++;
        return super.add(s);
    }

    @Override
    public boolean addAll(Collection<? extends String> all) {
        attempts += all.size();
        return super.addAll(all);
    }

    int attempts() {
        return attempts;
    }
}
```
```output
спроб: 6
```

(Запис `Collection<? extends String>` означає «колекція рядків»; він має саме таку форму, бо так оголошено метод предка. Подробиці чекають у розділі про узагальнення.)

Ми додали три елементи, а лічильник показує шість. Кожен наш метод окремо правильний. Розгадка захована в чужому коді: `addAll`, успадкований від `HashSet`, додає елементи по одному, викликаючи `add`. А `add` ми перевизначили. Динамічний виклик чесно знаходить нашу версію, і кожен елемент пораховано двічі.

```text
set.addAll([а, б, в])
 └─ CountingSet.addAll     attempts += 3   → 3
     └─ super.addAll
         ├─ this.add(а) → CountingSet.add  → 4
         ├─ this.add(б) → CountingSet.add  → 5
         └─ this.add(в) → CountingSet.add  → 6
```

## Крихкий базовий клас

Можна прибрати перевизначення `addAll`, і тоді все зійдеться. Але на чому триматиметься правильність? На тому, що `addAll` усередині кличе `add`. Контракт `Set` нічого такого не обіцяє. Це подробиця реалізації, успадкованої від `AbstractCollection`, і `HashSet` має право будь-коли замінити її власною. Якщо в наступній версії її автори додадуть елементи швидшим способом, наш лічильник показуватиме нуль, і жоден рядок *нашого* коду при цьому не зміниться.

Такий стан справ називають проблемою **крихкого базового класу** (fragile base class). Успадкування пробиває інкапсуляцію: нащадок залежить не лише від того, *що* робить предок, а й від того, *як*. Є й інші прояви:

- Предок одержав ще один метод додавання. Лічильник про нього не знає, і частина елементів проходить непоміченою.
- Предок одержав метод із такими самими ім'ям і параметрами, як ваш, але з іншим типом результату. Ваш клас перестає компілюватися.
- Нащадок успадкував *усе*, навіть зайве. Класичний приклад із самої Java — `java.util.Stack`, що розширює `Vector`. Тому зі «стека» можна вийняти елемент посередині через `remove(3)`. Виправити це вже не можна, бо зламається чужий код.

## Не бути, а мати

Поміркуймо інакше. Нам не треба *бути* `HashSet`. Нам треба *мати* множину й рахувати звертання до неї. Покладімо її в приватне поле:

```java run
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public class Main {
    public static void main(String[] args) {
        CountingSet set = new CountingSet(new HashSet<>());
        set.addAll(List.of("а", "б", "в"));
        set.add("а");
        System.out.println("спроб: " + set.attempts());
        System.out.println("різних: " + set.size());
    }
}

class CountingSet {
    private final Set<String> items;        // має, а не є
    private int attempts = 0;

    CountingSet(Set<String> items) {
        this.items = items;
    }

    boolean add(String s) {
        attempts++;
        return items.add(s);
    }

    boolean addAll(List<String> all) {
        attempts += all.size();
        return items.addAll(all);
    }

    int size() {
        return items.size();
    }

    int attempts() {
        return attempts;
    }
}
```
```output
спроб: 4
різних: 3
```

Це **композиція** (composition): об'єкт складено з інших об'єктів. А передача роботи внутрішньому об'єктові, як у `size()`, зветься **делегуванням** (delegation). Тепер байдуже, як `HashSet.addAll` влаштований усередині. Якщо він викличе `add`, то *свій*, а не наш, адже про існування `CountingSet` він навіть не здогадується.

З'явилися й подарунки. Рахувати можна для будь-якої множини: передайте `TreeSet`, і лічильник працюватиме з упорядкованою. Назовні видно тільки те, що ми самі вирішили показати.

Ціна — кілька рядків делегування. Якщо обгортка має бути справжнім `Set`, їх набереться пара десятків. Нудно, але писати це доводиться один раз, а середовище розробки згенерує все за секунду.

:::quiz
Чому в новій версії `items.addAll(all)` не збільшує лічильник удруге?
- [x] Бо `HashSet` викликає `add` на собі, а наш `add` належить іншому об'єктові
- [ ] Бо поле `items` оголошено `final`
- [ ] Бо `List` не викликає методів `Set`
- [ ] Бо приватні поля вимикають динамічний виклик
! Динамічний виклик працює, як і раніше, але `this` усередині `HashSet` — це сама множина типу `HashSet`, а не обгортка. Об'єктів тепер два, і чужий код не може ненароком забрести до нашого.
:::

## Декоратор: шар за шаром

Нехай обгортка реалізує *той самий інтерфейс*, що й об'єкт усередині. Тоді її можна підставити замість нього, а згодом загорнути ще раз. Візьмімо `Notifier` із минулого уроку:

```java run
public class Main {
    public static void main(String[] args) {
        Notifier console = new ConsoleNotifier();
        Notifier fancy = new Numbered(new Loud(console));
        fancy.send("доставлено");
        fancy.send("оплачено");

        Notifier other = new Loud(new Numbered(console));
        other.send("повернуто");
    }
}

interface Notifier {
    void send(String text);
}

class ConsoleNotifier implements Notifier {
    @Override
    public void send(String text) {
        System.out.println(text);
    }
}

class Loud implements Notifier {
    private final Notifier inner;

    Loud(Notifier inner) { this.inner = inner; }

    @Override
    public void send(String text) {
        inner.send(text + "!!!");
    }
}

class Numbered implements Notifier {
    private final Notifier inner;
    private int count = 0;

    Numbered(Notifier inner) { this.inner = inner; }

    @Override
    public void send(String text) {
        count++;
        inner.send(count + ") " + text);
    }
}
```
```output
1) доставлено!!!
2) оплачено!!!
1) повернуто!!!
```

Це патерн **декоратор** (Decorator). Кожен шар робить одну дрібницю й передає далі:

```text
fancy.send("доставлено")
┌─ Numbered ───────────────────────────┐
│ "1) доставлено"                      │
│ ┌─ Loud ───────────────────────────┐ │
│ │ "1) доставлено!!!"               │ │
│ │ ┌─ ConsoleNotifier ────────────┐ │ │
│ │ │ println                      │ │ │
│ │ └──────────────────────────────┘ │ │
│ └──────────────────────────────────┘ │
└──────────────────────────────────────┘
```

Порахуймо, скільки класів знадобилося б з успадкуванням. Гучний, нумерований, гучний нумерований, і все це окремо для консолі, пошти й тестової заглушки. Три канали, кожен у чотирьох виглядах (простий, гучний, нумерований, гучний нумерований), дають дванадцять класів, навіть якщо не зважати на порядок прикрас. З композицією вистачає п'яти класів, а набір прикрас можна міняти під час роботи програми.

Цей патерн ви бачитимете в бібліотеці на кожному кроці. `new BufferedReader(new InputStreamReader(stream))` — це декоратор над перетворювачем над потоком байтів.

## Квадрат — це не прямокутник

Іноді успадкування підводить навіть тоді, коли «є різновидом» звучить бездоганно. Кожен учень знає, що квадрат є прямокутником. Запишемо:

```java run
public class Main {
    public static void main(String[] args) {
        System.out.println(stretch(new Rect()));
        System.out.println(stretch(new Square()));
    }

    // Обіцянка Rect: сторони незалежні
    static int stretch(Rect r) {
        r.setWidth(5);
        r.setHeight(4);
        return r.area();
    }
}

class Rect {
    protected int width;
    protected int height;

    void setWidth(int w) { width = w; }
    void setHeight(int h) { height = h; }
    int area() { return width * height; }
}

class Square extends Rect {
    @Override
    void setWidth(int w) { width = w; height = w; }

    @Override
    void setHeight(int h) { width = h; height = h; }
}
```
```output
20
16
```

Метод `stretch` написано правильно: якщо в прямокутника ширина 5, а висота 4, площа дорівнює 20. З квадратом це не так, бо він потай змінює другу сторону. Компілятор задоволений, а програма бреше.

Помилка в тому, що ми порівнювали *означення*, а важить *поведінка*. Прямокутник із сетерами обіцяє, що сторони змінюються незалежно, а квадрат дотримати цього не здатен. **Принцип підстановки Лісков** (Liskov substitution principle, LSP) вимагає: об'єкт нащадка має годитися всюди, де чекають предка, і програма при цьому не повинна поводитися хибно. Барбара Лісков сформулювала цю ідею наприкінці 1980-х.

Цікаво, що незмінні прямокутник і квадрат таких клопотів не мають: немає сетерів, немає й обіцянки про незалежну зміну. Проблему створила змінюваність.

Ознаки порушення LSP у коді легко впізнати: нащадок кидає `UnsupportedOperationException` там, де предок працював, перевизначає метод порожнім тілом або змушує код запитувати `instanceof`, щоб обійти свою особливість.

:::quiz
Клас `ReadOnlyFile extends File`, у якому `write()` кидає виняток «не можна», а предок обіцяв запис. Яке рішення найкраще?
- [ ] Залишити: виняток чесно повідомляє про проблему
- [ ] Зробити тіло `write()` порожнім, щоб нічого не падало
- [ ] Перевіряти `instanceof ReadOnlyFile` перед кожним записом
- [x] Виділити інтерфейс лише для читання, а запис дати тільки тим, хто справді його вміє
! Перші три варіанти лишають клас, який бреше про свої можливості, а порожнє тіло ще й губить дані мовчки. Якщо контракти розділено, спроба записати у файл лише для читання навіть не скомпілюється.
:::

## Коли успадкування доречне

Не робіть висновку, що `extends` варто забути. Воно добре служить, коли:

- нащадок справді виконує *всі* обіцянки предка;
- предок **спроєктований** для успадкування: документація каже, які методи що викликають, а решта закрита `final`. Такими є `AbstractList` і шаблони з уроку про абстрактні класи;
- обидва класи пише одна команда в одному пакеті, і міняються вони разом.

Успадковуючи звичайний клас із чужої бібліотеки, ви покладаєтеся на те, чого вам ніхто не обіцяв. Відповідне правило для своїх класів таке: або продумайте клас для нащадків, або зробіть його `final`.

> [!TIP]
> Перевірне запитання: «чи хочу я показати назовні *всі* методи предка, тепер і в майбутньому»? Якщо ні, вам потрібне поле, а не `extends`.

## SOLID стисло

П'ять порад, які часто згадують разом, ми вже майже всі зустріли на практиці:

| Літера | Принцип | Простими словами |
|---|---|---|
| S | єдина відповідальність | клас має одну причину для змін |
| O | відкритість/закритість | нове додають новим класом, а не правками в старих |
| L | підстановка Лісков | нащадок виконує обіцянки предка |
| I | розділення інтерфейсів | кілька малих контрактів кращі за один великий |
| D | інверсія залежностей | залежати від інтерфейсів, а не від конкретних класів |

Наш декоратор показує одразу кілька: кожна обгортка робить одну справу (S), нову прикрасу додають, не чіпаючи наявних (O), і всі знають тільки `Notifier` (D). Ставтеся до них як до запитань, які варто поставити своєму коду, а не як до закону. Програма на сто рядків із двадцятьма інтерфейсами не стала від цього кращою.

:::exercise Кеш і журнал
Є інтерфейс `Source` з методом `int load(int id)` і повільне джерело `SlowSource`, яке рахує справжні звертання в полі `calls`. Напишіть два декоратори.

- `Cached` запам'ятовує результати для `id` від 0 до 99. Повторний запит повертає збережене значення й не турбує внутрішнє джерело.
- `Logged` перед кожним запитом друкує `запит N`, де N — це `id`, а потім передає запит далі.

`main` перевіряє дві різні послідовності загортання. Подумайте, чому кількість рядків журналу різна.

@hint Для кешу зручні два масиви на 100 елементів: `int[] values` і `boolean[] known`.
@hint Обидва класи приймають `Source` у конструкторі, зберігають його в приватному полі й самі реалізують `Source`.

```java starter
public class Main {
    public static void main(String[] args) {
        SlowSource slow = new SlowSource();
        Source a = new Logged(new Cached(slow));
        System.out.println(a.load(7) + a.load(7));
        System.out.println("справжніх: " + slow.calls);

        SlowSource slow2 = new SlowSource();
        Source b = new Cached(new Logged(slow2));
        System.out.println(b.load(5) + b.load(5) + b.load(6));
        System.out.println("справжніх: " + slow2.calls);
    }
}

interface Source {
    int load(int id);
}

class SlowSource implements Source {
    int calls = 0;

    @Override
    public int load(int id) {
        calls++;
        return id * id;
    }
}

class Cached implements Source {
    Cached(Source inner) {
        // TODO
    }

    @Override
    public int load(int id) {
        return 0; // TODO
    }
}

class Logged implements Source {
    Logged(Source inner) {
        // TODO
    }

    @Override
    public int load(int id) {
        return 0; // TODO
    }
}
```
```java solution
public class Main {
    public static void main(String[] args) {
        SlowSource slow = new SlowSource();
        Source a = new Logged(new Cached(slow));
        System.out.println(a.load(7) + a.load(7));
        System.out.println("справжніх: " + slow.calls);

        SlowSource slow2 = new SlowSource();
        Source b = new Cached(new Logged(slow2));
        System.out.println(b.load(5) + b.load(5) + b.load(6));
        System.out.println("справжніх: " + slow2.calls);
    }
}

interface Source {
    int load(int id);
}

class SlowSource implements Source {
    int calls = 0;

    @Override
    public int load(int id) {
        calls++;
        return id * id;
    }
}

class Cached implements Source {
    private final Source inner;
    private final int[] values = new int[100];
    private final boolean[] known = new boolean[100];

    Cached(Source inner) {
        this.inner = inner;
    }

    @Override
    public int load(int id) {
        if (!known[id]) {
            values[id] = inner.load(id);
            known[id] = true;
        }
        return values[id];
    }
}

class Logged implements Source {
    private final Source inner;

    Logged(Source inner) {
        this.inner = inner;
    }

    @Override
    public int load(int id) {
        System.out.println("запит " + id);
        return inner.load(id);
    }
}
```
```output
запит 7
запит 7
98
справжніх: 1
запит 5
запит 6
86
справжніх: 2
```
:::

## Підсумок

- Успадкування прив'язує нащадка до того, як предок влаштований усередині. Зміна предка може зламати нащадка мовчки.
- Композиція тримає інший об'єкт у приватному полі й делегує йому роботу. Залежність лишається тільки від публічного контракту.
- Декоратор реалізує той самий інтерфейс, що й загорнутий об'єкт, тому шари можна комбінувати.
- LSP: нащадок мусить виконувати обіцянки предка. Дивіться на поведінку, а не на означення з підручника геометрії.
- Успадковуйте від класів, спроєктованих для цього. Решту своїх класів робіть `final`.

Між «успадковуй хто хоче» і `final` є проміжний варіант: дозволити рівно тих нащадків, яких ви перелічили. Його дають sealed-ієрархії.
