# Навіщо потрібні generics

Уявіть, що ви пишете клас-коробку: в неї щось кладуть, а потім дістають. Що саме, наперед невідомо: сьогодні рядок, завтра число, післязавтра об'єкт класу, якого ще ніхто не написав. Який тип дати полю?

Ви вже знаєте тип, під який підходить усе: `Object`. Саме так і писали на Java перші вісім років її життя. Спробуймо й ми:

```java run jvm throws
public class Main {
    static class Box {
        private Object value;

        void put(Object value) { this.value = value; }
        Object take() { return value; }
    }

    static void fill(Box box) {
        box.put(42);                         // хтось поклав число
    }

    static void printLabel(Box box) {
        String label = (String) box.take();  // а тут чекають рядок
        System.out.println(label.toUpperCase());
    }

    public static void main(String[] args) {
        Box box = new Box();
        fill(box);
        printLabel(box);
    }
}
```
```output
Exception in thread "main" java.lang.ClassCastException: class java.lang.Integer cannot be cast to class java.lang.String (java.lang.Integer and java.lang.String are in module java.base of loader 'bootstrap')
	at Main.printLabel(Main.java:14)
	at Main.main(Main.java:21)
```

Програма скомпілювалася без жодного зауваження, а під час роботи впала. Та найприкріше навіть не це. Подивіться, *де* вона впала: у методі `printLabel`, на рядку 14. Але `printLabel` ні в чому не винен! Помилку зробив `fill`, який поклав у коробку не те, і його в повідомленні взагалі немає.

У навчальній програмі між причиною та наслідком чотири рядки. У справжній між ними можуть бути година роботи, три екрани й чужа бібліотека. Коробку наповнили зранку, а відкрили ввечері, і тепер ви шукаєте, хто з двохсот викликів `put` помилився.

## Чому Object не годиться

Сформулюймо, чого нам бракує. Автор коду *знає*, що в цій коробці мають лежати рядки. Це знання є в його голові, можливо, у коментарі або в назві змінної. Але компілятору він про нього не сказав, бо сказати було ніяк. Тож компілятор не може перевірити ні `put`, ні `take`, і замість перевірки вимагає від нас приведення типу `(String)`. А приведення — це обіцянка: «повір мені, там рядок». Перевіряють її вже під час виконання.

Можна піти іншим шляхом і написати окремий клас для кожного вмісту:

```java
class StringBox {
    private String value;
    void put(String value) { this.value = value; }
    String take() { return value; }
}

class IntegerBox {
    private Integer value;
    void put(Integer value) { this.value = value; }
    Integer take() { return value; }
}
```

Тепер компілятор перевіряє все, і приведень немає. Зате є дві копії того самого класу, що різняться одним словом. Знайдете помилку в одній — виправляйте в усіх. А якщо ви автор бібліотеки, то класу `Invoice` свого користувача взагалі ніколи не бачили й коробку для нього написати не можете.

Отже, вибір такий: або один клас без перевірок, або перевірки ціною копіювання. Хочеться третього: написати клас **один раз**, залишивши тип вмісту невідомим, і щоб той, хто користується класом, цей тип назвав.

## Параметр, але для типу

Ми вже вміємо робити таке зі значеннями. Метод `square(int n)` написано один раз для невідомого `n`, а конкретне число підставляє той, хто метод викликає. Узагальнення (generics) роблять те саме, тільки невідомим стає *тип*:

```java run
public class Main {
    static class Box<T> {
        private T value;

        void put(T value) { this.value = value; }
        T take() { return value; }
    }

    public static void main(String[] args) {
        Box<String> label = new Box<String>();
        label.put("обережно, скло");
        String text = label.take();          // приведення не потрібне
        System.out.println(text.toUpperCase());

        Box<Integer> weight = new Box<Integer>();
        weight.put(42);
        System.out.println(weight.take() + 1);
    }
}
```
```output
ОБЕРЕЖНО, СКЛО
43
```

`<T>` після назви класу оголошує **параметр типу** (type parameter). Усередині класу `T` поводиться як звичайний тип: таким може бути поле, параметр методу, тип результату. Коли ж ми пишемо `Box<String>`, то передаємо **аргумент типу** (type argument), і для цієї змінної компілятор читає клас так, ніби замість кожного `T` стоїть `String`.

Сам `Box` називають *узагальненим класом*, а `Box<String>` — *параметризованим типом*. Один клас, скільки завгодно типів.

А тепер повторімо помилку, з якої почали:

```java compile-fail
class Box<T> {
    private T value;
    void put(T value) { this.value = value; }
    T take() { return value; }
}

class Demo {
    static void fill(Box<String> box) {
        box.put(42);
    }
}
```

Компілятор відповідає:

```text
error: incompatible types: int cannot be converted to String
        box.put(42);
                ^
```

Ось і весь сенс generics. Помилка нікуди не зникла, люди так само помиляються. Але тепер про неї дізнаються **раніше** (до запуску) і **в тому місці, де її зробили** (у `fill`, а не в `printLabel`). Крім того, сигнатура `fill(Box<String> box)` стала документацією, яка не застаріє: те, що раніше жило в голові автора, тепер написано в коді й перевірено.

> [!NOTE]
> Generics з'явилися в Java 5 у 2004 році. Їхній попередник — дослідницька мова GJ (Generic Java), серед авторів якої були Мартін Одерскі, згодом творець Scala, та Філіп Вадлер, один із творців Haskell. Параметричні типи прийшли в Java саме зі світу функційних мов.

:::quiz
Що найважливішого дає заміна `Box` з полем `Object` на `Box<T>`?
- [ ] Програма працює швидше, бо зникли об'єкти
- [ ] У коробку тепер можна покласти більше різних типів
- [x] Невідповідність типів виявляється під час компіляції, там, де поклали не те
- [ ] JVM більше ніколи не кидає `ClassCastException`
! Об'єкти ті самі, і в `Object` можна було покласти що завгодно, тож дозволів стало менше, а не більше. `ClassCastException` теж не зник назавжди: він лишається для явних приведень і сирих типів, про які йтиметься нижче. Змінився момент і місце, де ви дізнаєтеся про помилку.
:::

## Діамант: не повторюйте очевидного

У рядку `Box<String> label = new Box<String>()` слово `String` написано двічі. Поки це один короткий тип, терпимо, але з типом на кшталт `Map<String, List<Integer>>` дратує. Починаючи з Java 7 праворуч досить порожніх дужок, які за форму прозвали **діамантом** (diamond):

```java run
Map<String, List<Integer>> marks = new HashMap<>();
marks.put("Олена", new ArrayList<>());
marks.get("Олена").add(12);
marks.get("Олена").add(10);
System.out.println(marks);

var names = new ArrayList<>();      // а тут підказки немає
names.add("Іван");
names.add(7);
System.out.println(names);
```
```output
{Олена=[12, 10]}
[Іван, 7]
```

`List` — це список, який росте за потреби, а `Map` — словник «ключ → значення». Обидва узагальнені, і саме заради колекцій generics передусім і додавали; докладно ми розберемо їх у розділі про колекції.

Діамант каже компілятору: «виведи аргумент типу з контексту». Контекст — це тип змінної ліворуч, тип параметра, куди об'єкт передають, і аргументи самого конструктора. Тепер погляньте на `names`: `var` ліворуч типу не називає, конструктор викликано без аргументів, підказати нікому, і компілятор узяв найзагальніше — `ArrayList<Object>`. Тому туди спокійно влізла сімка. Просте правило для порожніх колекцій: слово `var` або діамант, але не обидва разом. Пишіть або `var names = new ArrayList<String>()`, або `List<String> names = new ArrayList<>()`.

> [!WARNING]
> `new Box<>()` і `new Box()` — різні речі. Перше означає «виведи тип», друге створює *сирий тип* і вимикає перевірки. Різниця у два символи, а наслідки ми побачимо за кілька хвилин.

## Імена параметрів

Замість `T` можна написати будь-який ідентифікатор, навіть `Contents`. Проте склалася угода: одна велика літера. Вона допомагає з першого погляду відрізнити параметр типу від справжнього класу.

| Літера | Від слова | Де трапляється |
|---|---|---|
| `T` | type | просто якийсь тип |
| `E` | element | елемент колекції: `List<E>` |
| `K`, `V` | key, value | словник: `Map<K, V>` |
| `R` | result | тип результату: `Function<T, R>` |
| `N` | number | числовий тип |
| `S`, `U` | наступні після `T` | другий і третій типи |

Угоду порушують тоді, коли параметрів багато й літери починають плутатися. Компілятору однаково, а от називати параметр `String` чи `Integer` не варто: `class Box<String>` скомпілюється, але всередині слово `String` означатиме вже не рядок, а ваш параметр, і зрозуміти повідомлення про помилки буде непросто.

## Кілька параметрів

Параметрів може бути скільки завгодно. Типовий випадок — пара значень різних типів. Записи (records), з якими ми познайомилися в розділі про контракт об'єкта, теж бувають узагальненими:

```java run
public class Main {
    record Pair<A, B>(A first, B second) {
        Pair<B, A> swap() {
            return new Pair<>(second, first);
        }

        <C> Pair<A, C> withSecond(C other) {
            return new Pair<>(first, other);
        }
    }

    public static void main(String[] args) {
        Pair<String, Integer> city = new Pair<>("Львів", 1256);
        int year = city.second();
        System.out.println(city.first() + " згадано " + year + " року");

        Pair<Integer, String> swapped = city.swap();
        System.out.println(swapped);

        Pair<String, Pair<Double, Double>> onMap =
                city.withSecond(new Pair<>(49.84, 24.03));
        System.out.println(onMap.second().first());
    }
}
```
```output
Львів згадано 1256 року
Pair[first=1256, second=Львів]
49.84
```

Зверніть увагу на `swap`: у типі результату параметри помінялися місцями, і компілятор це відстежує. Якщо написати `Pair<String, Integer> swapped = city.swap()`, він не пропустить. Метод `withSecond` має ще й *власний* параметр `<C>`; такими методами ми займемося в наступному уроці.

Аргументом типу може бути інший параметризований тип, як у `onMap`. Чим глибше вкладення, тим важче читати, і десь на третьому рівні варто замислитися, чи не краще завести запис із нормальною назвою: `record Coordinates(double latitude, double longitude)` каже більше, ніж `Pair<Double, Double>`.

Узагальненими бувають і інтерфейси. З одним ви вже працювали: `Comparable<T>`. Коли клас пише `implements Comparable<Person>`, він підставляє `Person` на місце `T`, і метод `compareTo(T other)` перетворюється на `compareTo(Person other)`, без жодних приведень.

### А примітиви?

`Box<int>` не скомпілюється: аргументом типу може бути тільки посилальний тип. Тому пишуть `Box<Integer>`, а перетворення між `int` та `Integer` бере на себе автопакування. Саме воно спрацювало в `weight.put(42)` і в `int year = city.second()`. Згадайте й про його пастку: якщо в коробці лежить `null`, то розпакування в `int` закінчиться `NullPointerException`. Чому примітиви не допускаються, стане зрозуміло в уроці про стирання типів.

:::quiz
Яким буде тип `x` у рядку `var x = new Pair<>("a", 1).swap();`, якщо `Pair` той самий, що вище?
- [ ] `Pair<Object, Object>`
- [x] `Pair<Integer, String>`
- [ ] `Pair<String, Integer>`
- [ ] `Pair<int, String>`
! Діамант має з чого виводити: аргументи конструктора дають `Pair<String, Integer>`. Метод `swap` повертає `Pair<B, A>`, тобто `Pair<Integer, String>`. `int` аргументом типу бути не може, тож літерал `1` запаковано в `Integer`.
:::

## Сирі типи: двері в минуле

Коли generics з'явилися, у світі вже були мільйони рядків коду, де писали просто `List` і `Box`, без кутових дужок. Зламати цей код означало б поховати нову версію мови. Тому Java дозволяє використати узагальнений клас без аргументів. Такий тип називають **сирим** (raw type), і поводиться він як колись: замість `T` усюди `Object`, перевірки вимкнено.

Подивімося, чим це закінчується, коли старий метод зустрічається з новим кодом:

```java run jvm throws
public class Main {
    static void legacyAdd(java.util.List list) {   // сирий тип
        list.add(2004);
    }

    public static void main(String[] args) {
        java.util.List<String> names = new java.util.ArrayList<>();
        names.add("Марта");
        legacyAdd(names);
        System.out.println("у списку " + names.size() + " елементи");

        for (String name : names) {
            System.out.println(name);
        }
    }
}
```
```output
у списку 2 елементи
Марта
Exception in thread "main" java.lang.ClassCastException: class java.lang.Integer cannot be cast to class java.lang.String (java.lang.Integer and java.lang.String are in module java.base of loader 'bootstrap')
	at Main.main(Main.java:12)
```

Ми повернулися рівно туди, звідки починали. У списку, оголошеному як `List<String>`, лежить число, а виняток вистрілив не в `legacyAdd`, а в циклі, де немає жодного видимого приведення. (Насправді воно там є: компілятор вставив його за нас. Про це — в уроці про стирання.)

Компілятор, щоправда, не мовчав. Він видав попередження, яке часто проґавлюють:

```text
Note: Main.java uses unchecked or unsafe operations.
Note: Recompile with -Xlint:unchecked for details.
```

*Unchecked* тут означає «цю дію я перевірити не можу, відповідальність на вас». Якщо у вашому проєкті немає жодного такого попередження, то `ClassCastException` може прилетіти лише від приведення, яке ви написали власноруч. Тому проєкт без жодного попередження — мета практична, а не косметична.

Не плутайте сирий `List` із `List<Object>`. Другий — цілком законний тип: «список, у який свідомо кладуть будь-що». Компілятор його перевіряє й передати туди `List<String>` не дасть, а в сирий `List` — дасть. Чи не єдине місце, де сирий тип доводиться писати, — літерал класу: `List.class` існує, а `List<String>.class` ні.

> [!TIP]
> Побачили в чужому коді сирий тип — допишіть аргумент. Якщо справді однаково, що всередині, пишіть `List<?>`: ця *маска* зберігає перевірки. Про маски буде окремий урок.

:::quiz
Метод приймає параметр сирого типу `List`. Що станеться, якщо він додасть число до переданого списку `List<String>`?
- [ ] Метод не скомпілюється
- [ ] Виклик `add` одразу кине `ClassCastException`
- [ ] Число мовчки перетвориться на рядок
- [x] Число потрапить у список, а програма впаде пізніше, коли елемент прочитають як `String`
! Для сирого типу компілятор обмежується попередженням, а сам список під час виконання не знає, що мав зберігати рядки. Перетворень Java теж не робить. Вибух відкладено до першого місця, де елемент використають як рядок.
:::

:::exercise Комірка з пам'яттю
Напишіть узагальнений клас `Undo<T>`, який зберігає поточне значення й одне попереднє:

- конструктор приймає початкове значення; попереднє спершу `null`;
- `get()` повертає поточне значення;
- `set(T next)` запам'ятовує поточне як попереднє і ставить `next`;
- `undo()` міняє поточне й попереднє місцями.

Програма має надрукувати три рядки: `чернетка`, `чистовик`, `11`. У `main` нічого не змінюйте, крім сирих типів: допишіть аргументи так, щоб зникли обидва приведення.

@hint Клас оголошують як `static class Undo<T>`, а поля матимуть тип `T`.
@hint В `undo` потрібна допоміжна змінна: `T old = previous;`.
@hint `Undo<Integer> counter = new Undo<>(10);` — після цього `counter.get() + 1` працює без приведення.

```java starter
public class Main {
    static class Undo {
        private Object current;

        Undo(Object initial) { current = initial; }
        Object get() { return current; }
        void set(Object next) { current = next; }
        void undo() { /* TODO */ }
    }

    public static void main(String[] args) {
        Undo text = new Undo("чернетка");
        text.set("чистовик");
        text.undo();
        String restored = (String) text.get();
        System.out.println(restored);
        text.undo();
        System.out.println(text.get());

        Undo counter = new Undo(10);
        counter.set(99);
        counter.undo();
        System.out.println((Integer) counter.get() + 1);
    }
}
```
```java solution
public class Main {
    static class Undo<T> {
        private T current;
        private T previous;

        Undo(T initial) { current = initial; }
        T get() { return current; }

        void set(T next) {
            previous = current;
            current = next;
        }

        void undo() {
            T old = previous;
            previous = current;
            current = old;
        }
    }

    public static void main(String[] args) {
        Undo<String> text = new Undo<>("чернетка");
        text.set("чистовик");
        text.undo();
        String restored = text.get();
        System.out.println(restored);
        text.undo();
        System.out.println(text.get());

        Undo<Integer> counter = new Undo<>(10);
        counter.set(99);
        counter.undo();
        System.out.println(counter.get() + 1);
    }
}
```
```output
чернетка
чистовик
11
```
:::

## Підсумок

- Поле типу `Object` приймає все, але перевірка відкладається до приведення, і `ClassCastException` вистрілює далеко від справжньої помилки.
- Параметр типу `T` — це невідоме, яке заповнює користувач класу: `Box<String>`. Компілятор перевіряє всі виклики й сам дбає про приведення.
- Діамант `<>` виводить аргументи з контексту. Разом із `var` підказати тип можуть лише аргументи конструктора, а без них вийде `Object`.
- Аргументами бувають лише посилальні типи; для чисел працює автопакування.
- Сирі типи лишили заради старого коду. Вони вимикають перевірки, тож у новому коді їм не місце.

Поки що параметр був у класу. Далі навчимо параметрів окремі методи й дізнаємося, як сказати компілятору «підійде будь-який тип, але такий, що вміє порівнюватися».
