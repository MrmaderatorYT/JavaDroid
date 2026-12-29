# Слабкі посилання, Cleaner і витоки пам'яті

Застосунок показує картинки, і ми хочемо пам'ятати, хто яку завантажив. Клас `Image` чужий, поля «автор» у ньому немає, тож заводимо мапу збоку:

```java
static final Map<Image, String> AUTHORS = new HashMap<>();
```

Тиждень усе гаразд. Потім приходить скарга: застосунок з'їв усю пам'ять. Картинок давно ніхто не показує, але жодна не зникла. Кожна є ключем мапи, мапа лежить у статичному полі, а статичне поле — це корінь. Ми хотіли *приписати* до картинки автора, а натомість дали їй безсмертя.

Нам потрібне посилання, яке каже збирачеві: «Я знаю про цей об'єкт, але через мене його не тримай». У Java такі є, і навіть трьох сортів.

## Чотири сили тяжіння

Звичайне посилання, з яким ви працювали досі, називають **сильним** (strong). Решта — це об'єкти-обгортки з пакета `java.lang.ref`:

| Посилання | Клас | Коли об'єкт прибирають | Для чого |
|---|---|---|---|
| сильне | звичайна змінна | ніколи, доки посилання досяжне | усе |
| м'яке | `SoftReference` | коли пам'яті обмаль | кеш «поки не заважає» |
| слабке | `WeakReference` | при найближчому збиранні | додаткові дані, виявлення витоків |
| фантомне | `PhantomReference` | сповіщає після смерті | прибирання ресурсів |

Діє правило найсильнішого: доки до об'єкта веде хоч один ланцюжок сильних посилань, слабкі ролі не грають. Подивімося:

```java run jvm
import java.lang.ref.WeakReference;

public class Main {
    static class Image {
        final byte[] pixels = new byte[1_000_000];
    }

    public static void main(String[] args) {
        Image image = new Image();
        WeakReference<Image> weak = new WeakReference<>(image);

        System.gc();
        System.out.println("є сильне: " + (weak.get() != null));

        image = null;
        System.gc();
        System.out.println("лише слабке: " + (weak.get() != null));
    }
}
```
```output
є сильне: true
лише слабке: false
```

`get()` повертає об'єкт або `null`, якщо його вже немає. Поки ви *користуєтеся* результатом, тримайте його в звичайній змінній, інакше він може зникнути між двома рядками:

```java
if (weak.get() != null) {
    weak.get().draw();        // небезпечно: могло статися збирання
}

Image alive = weak.get();     // правильно: тепер є сильне
if (alive != null) alive.draw();
```

Знайома помилка «перевірив, а потім зробив», тільки суперником тут виступає не інший потік, а збирач.

> [!NOTE]
> У прикладах цього уроку ми кличемо `System.gc()` і одразу бачимо наслідок. HotSpot справді виконує збирання негайно, але специфікація цього не гарантує. У робочому коді *ніколи* не розраховуйте на те, що слабке посилання очиститься до певної миті.

## WeakHashMap

Тепер вилікуймо мапу авторів. `WeakHashMap` тримає ключі слабкими посиланнями: щойно ключ помер, запис зникає сам.

```java run jvm
import java.util.HashMap;
import java.util.Map;
import java.util.WeakHashMap;

public class Main {
    static class Image { }

    static int survivors(Map<Image, String> authors, int expected)
            throws InterruptedException {
        Image cover = new Image();
        authors.put(cover, "Леся");
        for (int i = 0; i < 100; i++) {
            authors.put(new Image(), "автор " + i);
        }
        System.gc();
        for (int i = 0; i < 300 && authors.size() > expected; i++) {
            Thread.sleep(10);       // сповіщення приходять не вмить
        }
        System.out.println("обкладинку намалювала " + authors.get(cover));
        return authors.size();
    }

    public static void main(String[] args) throws Exception {
        System.out.println(survivors(new HashMap<>(), 101));
        System.out.println(survivors(new WeakHashMap<>(), 1));
    }
}
```
```output
обкладинку намалювала Леся
101
обкладинку намалювала Леся
1
```

У звичайній мапі лишилися всі, у слабкій — тільки обкладинка, бо змінна `cover` ще жива. Очікування в циклі (не довше ніж три секунди) потрібне тому, що про смерть ключів мапі повідомляє окремий потік JVM; як саме, побачимо за хвилину. Виглядає як чарівний кеш, але має дві пастки, і в кожну хтось потрапляє щодня.

**Значення посилається на ключ.** Ключі слабкі, а значення сильні. Якщо покласти `map.put(image, new Info(image))`, то мапа тримає `Info`, `Info` тримає `image`, і ключ безсмертний. Слабка мапа нишком стала звичайною.

**Ключ живе сам по собі.** Рядкові літерали та маленькі `Integer` не зникають, бо їх тримає сама JVM: літерал — доки завантажено його клас, маленькі `Integer` — завжди. `WeakHashMap<String, …>` з літералами на практиці не очиститься ніколи. А якщо рядок створено на льоту, запис, навпаки, може зникнути одразу, хоча ви розраховували на кеш.

:::quiz
`WeakHashMap<User, Profile>`, де `Profile` має поле `final User owner`. Програма більше не посилається на користувача. Що станеться із записом?
- [ ] Зникне при найближчому збиранні сміття
- [ ] Зникне, коли пам'яті стане обмаль
- [x] Лишиться: значення тримає ключ сильним посиланням
- [ ] Програма впаде з `ConcurrentModificationException`
! Ланцюжок мапа → `Profile` → `owner` складається із сильних посилань, тож користувач досяжний. Щоб мапа спрацювала, `Profile` не повинен посилатися на свій ключ або має робити це теж слабко.
:::

## Черга поминальних листів

Звідки `WeakHashMap` дізнається, які записи викинути? Перевіряти щоразу всі ключі було б довго. Збирач сам залишає повідомлення: створюючи посилання, можна вказати **`ReferenceQueue`**, і коли об'єкт помре, *саме посилання* (порожнє) ляже в чергу.

```java run jvm
import java.lang.ref.ReferenceQueue;
import java.lang.ref.WeakReference;

public class Main {
    static class Tag extends WeakReference<Object> {
        final String name;
        Tag(Object target, String name, ReferenceQueue<Object> queue) {
            super(target, queue);
            this.name = name;
        }
    }

    public static void main(String[] args) throws Exception {
        ReferenceQueue<Object> queue = new ReferenceQueue<>();
        Object kept = new Object();
        Tag a = new Tag(kept, "потрібний", queue);
        Tag b = new Tag(new Object(), "забутий", queue);

        System.gc();
        Tag dead = (Tag) queue.remove(3000);   // чекати до 3 с
        System.out.println("помер: " + dead.name);
        System.out.println("його об'єкт: " + dead.get());
        System.out.println("це наше b? " + (dead == b));
        System.out.println("ще хтось? " + queue.poll());
        System.out.println("потрібний живий? " + (a.get() == kept));
    }
}
```
```output
помер: забутий
його об'єкт: null
це наше b? true
ще хтось? null
потрібний живий? true
```

Самого об'єкта вже не дістати, тому все потрібне для прибирання (тут ім'я) зберігають *у посиланні*. Так і влаштована `WeakHashMap`: її вузол успадковує `WeakReference` на ключ, а майже перед кожною операцією вона спорожнює чергу й викидає записи померлих.

Є тонкість: саме посилання теж звичайний об'єкт. Якщо ніхто не тримає `Tag`, його приберуть разом із ціллю, і лист до черги не прийде. Тому посилання з чергою завжди десь зберігають: у вузлі мапи, у списку або, як у нас, у змінній `b`, яку ми ще читаємо після збирання.

## М'які й фантомні

**`SoftReference`** ви вже бачили в уроці про `OutOfMemoryError`: об'єкт живе, доки пам'яті досить, і гарантовано зникає до того, як летить помилка. HotSpot зважає на те, коли до об'єкта востаннє зверталися, і тримає його тим довше, чим більше вільної купи. Кеш на м'яких посиланнях звучить спокусливо, але некерований. Він розростається на всю купу, змушує збирач працювати частіше й зникає весь одразу, саме тоді, коли системі й так важко. Документація Android прямо радить замість нього `LruCache` з чітким обмеженням розміру.

**`PhantomReference`** найдивніше: його `get()` *завжди* повертає `null`. Навіщо посилання, яке нічого не показує? Воно потрібне лише заради черги. Ви дізнаєтеся, що об'єкт помер, і гарантовано не зможете його воскресити. Напряму ним майже ніхто не користується, бо є зручна обгортка — `Cleaner`.

## Cleaner: страховка, а не план

Об'єкт у купі може представляти щось поза нею: відкритий файл, з'єднання, шматок нативної пам'яті. Збирач прибере об'єкт, а про файл не знає нічого. Правильна відповідь вам відома: `AutoCloseable` і try-with-resources. Але користувач вашої бібліотеки може забути `close()`. `Cleaner` (Java 9) дає змогу підстелити соломки:

```java run jvm
import java.lang.ref.Cleaner;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

public class Main {
    static final Cleaner CLEANER = Cleaner.create();
    static final CountDownLatch cleaned = new CountDownLatch(2);

    static class Buffer implements AutoCloseable {
        /** Усе, що треба прибрати. На Buffer не посилається! */
        private record State(String name) implements Runnable {
            public void run() {
                System.out.println("звільнено " + name);
                cleaned.countDown();
            }
        }

        private final Cleaner.Cleanable cleanable;

        Buffer(String name) {
            cleanable = CLEANER.register(this, new State(name));
        }

        @Override
        public void close() { cleanable.clean(); }
    }

    public static void main(String[] args) throws Exception {
        try (Buffer good = new Buffer("закритий чемно")) {
            System.out.println("працюємо");
        }

        new Buffer("забутий");          // ніхто не викличе close()
        System.gc();
        System.out.println(cleaned.await(5, TimeUnit.SECONDS));
    }
}
```
```output
працюємо
звільнено закритий чемно
звільнено забутий
true
```

Прибирання відбудеться не більш ніж один раз: або його викличе `close()`, або окремий потік `Cleaner`, коли об'єкт стане недосяжним. Повторний `close()` нічого не зробить.

> [!WARNING]
> Дія прибирання **не повинна посилатися на сам об'єкт**. Напишіть `CLEANER.register(this, () -> free(this.handle))` — і лямбда захопить `this`, `Cleaner` триматиме лямбду, а об'єкт житиме вічно. Тому стан винесено в окремий `record` чи *статичний* вкладений клас.

Розраховувати на цю страховку не можна. Збирання може статися за годину або не статися до кінця програми, а відкриті файли тим часом скінчаться. План — це `close()`, а `Cleaner` лише пом'якшує падіння.

### Чому не finalize

У старому коді вам трапиться метод `finalize()`: JVM викликала його перед смертю об'єкта. Задум той самий, а виконання вийшло таким, що метод позначили на видалення (JEP 421, Java 18). Ось чому:

- невідомо, коли його викличуть і чи викличуть узагалі;
- винятки з нього тихо зникають;
- усередині об'єкт може записати `this` у статичне поле й *воскреснути*, хоча збирач його вже поховав;
- через це об'єкт із `finalize` звільняють щонайменше за два збирання замість одного.

Побачите `finalize` — замінюйте на `AutoCloseable`.

:::quiz
Чому дія, яку передають у `Cleaner.register`, не повинна захоплювати сам об'єкт?
- [x] Бо `Cleaner` сильно тримає дію, а через неї об'єкт лишався б досяжним завжди
- [ ] Бо поля об'єкта на той момент уже обнулено збирачем
- [ ] Бо `Cleaner` приймає лише `record`
- [ ] Бо лямбди з захопленням виконуються в іншому потоці
! `Cleaner` чекає, поки об'єкт стане недосяжним, а дія з посиланням на об'єкт робить його досяжним. Виходить замкнене коло, і прибирання не настане ніколи. `record` тут просто зручний: він не має прихованого посилання на зовнішній об'єкт.
:::

## Галерея витоків

Витік у Java — це завжди та сама історія: хтось довгоживучий тримає посилання на того, хто мав би піти. Різниться лише те, *хто* тримає. Познайомтеся з постійними мешканцями галереї.

**1. Статична колекція.** Мапа сесій, список «останніх запитів», саморобний кеш без межі. Ліки: межа розміру, термін життя, видалення.

**2. Слухачі.** Вікно підписалося на події й закрилося, а відписатися забуло. Той, хто розсилає події, тримає список слухачів, а отже, і вікно з усім умістом. Зловимо такий витік на гарячому, маючи тепер потрібний інструмент:

```java run jvm
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;

public class Main {
    static final List<Runnable> LISTENERS = new ArrayList<>();

    static class Window {
        final byte[] content = new byte[5_000_000];
        final Runnable onChange = () ->
                System.out.println("оновити " + content.length);

        void open() { LISTENERS.add(onChange); }
        void close() { LISTENERS.remove(onChange); }
    }

    static boolean leaks(boolean polite) {
        Window window = new Window();
        window.open();
        if (polite) window.close();

        WeakReference<Window> probe = new WeakReference<>(window);
        window = null;
        System.gc();
        return probe.get() != null;
    }

    public static void main(String[] args) {
        System.out.println("з відпискою, витік: " + leaks(true));
        System.out.println("без відписки, витік: " + leaks(false));
    }
}
```
```output
з відпискою, витік: false
без відписки, витік: true
```

Зверніть увагу: у списку лежить не вікно, а лямбда. Але лямбда читає поле `content`, отже, захопила `this`.

**3. Внутрішній клас.** Нестатичний вкладений або анонімний клас має приховане посилання на зовнішній об'єкт. (Від Java 18 `javac` його не додає, якщо код класу зовнішнім об'єктом не користується, але покладатися на це не варто.) Віддали такий об'єкт у довгу чергу чи таймер — віддали й зовнішній. Ліки: `static` або лямбда, що не торкається `this`.

**4. `ThreadLocal` у пулі потоків.** Значення прив'язане до потоку, а потік пулу часто живе, доки живе сервер. Поклали туди дані користувача й не викликали `remove()` — вони лишаться там, доки потік не помре або хтось не перезапише значення. Ліки: `remove()` у блоці `finally`.

**5. Змінений ключ.** Поклали об'єкт у `HashSet`, потім змінили поле, яке впливає на `hashCode`. Тепер `remove` шукає його в іншому кошику й не знаходить. Запис є, а видалити його неможливо.

**6. Незакриті ресурси.** Потоки вводу, з'єднання, `ExecutorService` без `shutdown()`. Живий потік — це корінь, і все, чого торкається його завдання, живе разом із ним.

### Витік Activity в Android

На телефоні найвідоміша версія цієї історії стосується `Activity`. Вона тримає весь екран: кнопки, картинки, стилі, часто десятки мегабайтів. Система знищує й створює її заново після кожного повороту телефона. Якщо щоразу хтось притримує стару, після десяти поворотів у пам'яті десять зайвих екранів.

```java
public class MainActivity extends Activity {
    static View lastTouched;              // View знає свою Activity

    private final Handler handler =       // анонімний клас
            new Handler(Looper.getMainLooper()) {
        @Override public void handleMessage(Message m) { refresh(); }
    };

    void start() {
        handler.sendEmptyMessageDelayed(0, 600_000);  // 10 хвилин
    }
}
```

Тут одразу два витоки: статичне поле з `View` і відкладене повідомлення, що десять хвилин тримає `Handler`, а той — `MainActivity`. Ліки ті самі: не зберігати `View` і `Activity` у статиці, скасовувати відкладене в `onDestroy`, а довгоживучим об'єктам давати `getApplicationContext()`.

Бібліотека LeakCanary знаходить такі помилки сама, і ви вже знаєте як. Після `onDestroy` вона бере `Activity` на `WeakReference` із чергою, трохи чекає, просить зібрати сміття й перевіряє, чи прийшло повідомлення про смерть. Не прийшло — робить знімок купи й шукає найкоротший ланцюжок до кореня.

> [!TIP]
> Не лікуйте витоки, загортаючи все поспіль у `WeakReference`. Слухач, якого тримають лише слабко, може зникнути, коли він ще потрібен, і події почнуть губитися випадковим чином. Спершу з'ясуйте, хто за чий час життя відповідає, і відписуйтеся явно.

:::quiz
Виберіть усі випадки, де об'єкт `Report` лишиться в пам'яті після завершення методу, який його створив.
- [x] Метод поклав `() -> report.print()` у статичний список завдань
- [ ] Метод зберіг `report` у локальній змінній і забув присвоїти `null`
- [x] Метод викликав `CACHE.set(report)` для `ThreadLocal` у потоці пулу
- [ ] Два `Report` посилаються один на одного, і більше на них ніхто не посилається
! Лямбда захоплює `report`, а статичний список — корінь. `ThreadLocal` тримає значення разом із потоком пулу. Локальна змінна зникає з кадром сама, а коло без зовнішніх посилань недосяжне.
:::

:::exercise Чемний підписник
Шина подій `Bus` тримає слухачів. Екран підписується в конструкторі, а `close()` нічого не робить, тому екрани течуть. Виправте це:

1. метод `subscribe` нехай повертає `Runnable`, виклик якого видаляє саме цього слухача;
2. `Screen` нехай зберігає його в полі, а `close()` викликає.

Програма відкриває й закриває п'ять екранів і рахує, скільки їх лишилося в пам'яті. Після виправлення обидва числа мають стати нулями.

@hint Результат `subscribe` — це лямбда: `() -> listeners.remove(listener)`.
@hint У `Screen` додайте поле `private final Runnable unsubscribe` і присвойте його в конструкторі.

```java starter jvm
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;

public class Main {
    static class Bus {
        final List<Runnable> listeners = new ArrayList<>();

        void subscribe(Runnable listener) {
            listeners.add(listener);
        }
    }

    static class Screen implements AutoCloseable {
        private int refreshes;

        Screen(Bus bus) {
            bus.subscribe(() -> refreshes++);
        }

        @Override
        public void close() { }      // TODO
    }

    public static void main(String[] args) {
        Bus bus = new Bus();
        List<WeakReference<Screen>> probes = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            try (Screen screen = new Screen(bus)) {
                probes.add(new WeakReference<>(screen));
            }
        }
        System.gc();
        long alive = probes.stream().filter(p -> p.get() != null).count();
        System.out.println("слухачів: " + bus.listeners.size());
        System.out.println("екранів у пам'яті: " + alive);
    }
}
```
```java solution jvm
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;

public class Main {
    static class Bus {
        final List<Runnable> listeners = new ArrayList<>();

        Runnable subscribe(Runnable listener) {
            listeners.add(listener);
            return () -> listeners.remove(listener);
        }
    }

    static class Screen implements AutoCloseable {
        private final Runnable unsubscribe;
        private int refreshes;

        Screen(Bus bus) {
            unsubscribe = bus.subscribe(() -> refreshes++);
        }

        @Override
        public void close() { unsubscribe.run(); }
    }

    public static void main(String[] args) {
        Bus bus = new Bus();
        List<WeakReference<Screen>> probes = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            try (Screen screen = new Screen(bus)) {
                probes.add(new WeakReference<>(screen));
            }
        }
        System.gc();
        long alive = probes.stream().filter(p -> p.get() != null).count();
        System.out.println("слухачів: " + bus.listeners.size());
        System.out.println("екранів у пам'яті: " + alive);
    }
}
```
```output
слухачів: 0
екранів у пам'яті: 0
```
:::

## Підсумок

- Слабке посилання не заважає збирачеві, м'яке здається лише під тиском, фантомне тільки сповіщає. Вирішує найсильніше з наявних.
- Результат `get()` спершу кладуть у змінну, а вже потім перевіряють і використовують.
- `WeakHashMap` пасує для додаткових даних про чужі об'єкти, якщо значення не посилається на ключ.
- `Cleaner` — це страховка для забутого `close()`, а `finalize` лишився в минулому.
- Витік завжди має того, хто живе довше: статичне поле, слухача, `ThreadLocal`, внутрішній клас, живий потік. `WeakReference` разом із `System.gc()` дає змогу написати на нього тест.

Пам'ять ми приборкали. Залишилася друга половина JVM, найхитріша: та, що перетворює повільний байткод на швидкий машинний код, поки програма працює.
