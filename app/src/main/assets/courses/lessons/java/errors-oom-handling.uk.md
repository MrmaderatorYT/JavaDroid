# Як пережити OutOfMemoryError

Редактор фотографій відкриває знімок на 108 мегапікселів. На дорогому телефоні все гаразд, на дешевому пам'яті не вистачає. Що має зробити програма? «Впасти» — чесна, але прикра відповідь: у користувача відкрито ще три знімки з незбереженими правками. Краще сказати «знімок завеликий, відкрити зменшену копію?» і жити далі.

А тепер інша програма: сервер, що працює третій тиждень, і раптом кожен новий запит на ньому закінчується `OutOfMemoryError`. Тут жити далі не варто, це вже не життя.

Обидва рази вилетіла помилка того самого класу з тим самим текстом. Різниця в тому, *що саме* не вмістилося й *що лишилося після*. У цьому уроці навчимося розрізняти ці випадки, а головне — писати так, щоб до них не доходило.

## Коли ловити доречно

Перехоплення має сенс, якщо виконано три умови:

1. **Виділення велике й одиничне.** Падає саме воно, а не випадковий `new String` по сусідству.
2. **Є запасний план**, що потребує значно менше пам'яті.
3. **Нічого не зіпсовано наполовину**: до невдалого рядка ми ще не чіпали спільних даних.

Редактор знімків проходить за всіма трьома:

```java run jvm
public class Main {
    /** Скільки байтів треба на знімок: 4 байти на піксель. */
    static byte[] loadPixels(int width, int height, int shrink) {
        long size = 4L * (width / shrink) * (height / shrink);
        if (size > Integer.MAX_VALUE - 8) {
            throw new OutOfMemoryError("не вміститься в масив");
        }
        return new byte[(int) size];
    }

    static byte[] open(int width, int height) {
        for (int shrink = 1; shrink <= 16; shrink *= 2) {
            try {
                byte[] pixels = loadPixels(width, height, shrink);
                System.out.println("відкрито, зменшення у " + shrink);
                return pixels;
            } catch (OutOfMemoryError e) {
                System.out.println("не влізло, зменшення у " + shrink);
            }
        }
        throw new IllegalStateException("знімок завеликий");
    }

    public static void main(String[] args) {
        open(400, 300);
        open(12_000, 9_000);
    }
}
```
```output
відкрито, зменшення у 1
не влізло, зменшення у 1
відкрито, зменшення у 2
```

Повний знімок потребує 432 МБ, зменшений удвічі за кожною стороною — 108 МБ, і це вже вміщується. Коли `new byte[…]` не вдається, масив просто не з'являється. Купа така сама, як мить тому, в ній лишилося повно місця для дрібних об'єктів.

> [!TIP]
> Ще краще порахувати наперед. Розміри знімка записано на початку файла, тож програма може обрати масштаб *до* першої спроби, порівнявши потребу з доступним місцем. Перехоплення хай лишається страховкою, а не основним способом керування.

## Коли catch теж падає

Протилежний випадок: купу заповнили тисячі дрібних об'єктів, і все ще живі. Помилка вилетить у першому-ліпшому рядку, а в `catch` нас чекає сюрприз:

```java run jvm
List<byte[]> hoard = new ArrayList<>();
try {
    while (true) hoard.add(new byte[1_000_000]);
} catch (OutOfMemoryError e) {
    System.out.println("рятуємося: готуємо звіт");
    try {
        byte[] report = new byte[2_000_000];
        System.out.println("звіт готовий: " + report.length);
    } catch (OutOfMemoryError again) {
        System.out.println("а на звіт пам'яті теж немає");
    }
}
hoard.clear();
byte[] report = new byte[2_000_000];
System.out.println("спершу звільнили, тепер вийшло");
```
```output
рятуємося: готуємо звіт
а на звіт пам'яті теж немає
спершу звільнили, тепер вийшло
```

Список `hoard` оголошено *перед* `try`, тому в блоці `catch` він досі досяжний, і вся пам'ять досі зайнята. Навіть скромне `"помилка: " + e` створює нові об'єкти й може впасти вдруге. Тоді перша помилка загубиться, а з `catch` вилетить друга.

Звідси порядок дій: **спершу відпустити, потім говорити**. Обнуліть посилання на великі дані, очистьте колекцію, вийдіть із методу, де вони жили, а вже тоді пишіть у журнал.

> [!DEEP]
> Чи вистачить пам'яті на сам об'єкт `OutOfMemoryError`? HotSpot про це подбав: кілька примірників помилки створюються заздалегідь, під час запуску. Якщо виділити нову неможливо, кинуть готову. Саме тому в журналах інколи трапляється `OutOfMemoryError` без жодного рядка трасування: запасні з трасуванням скінчилися, лишився найпростіший.

### Резервний буфер

Старий прийом дає змогу попрощатися гідно. Програма від самого початку тримає «недоторканний запас» і в критичну мить його спалює:

```java run jvm
import java.util.ArrayList;
import java.util.List;

public class Main {
    static byte[] reserve = new byte[8_000_000];
    static final List<byte[]> cache = new ArrayList<>();

    public static void main(String[] args) {
        try {
            while (true) cache.add(new byte[1_000_000]);
        } catch (OutOfMemoryError e) {
            reserve = null;                    // запас іде в діло
            byte[] draft = new byte[2_000_000];
            System.out.println("чернетку збережено, байтів: "
                    + draft.length);
        }
    }
}
```
```output
чернетку збережено, байтів: 2000000
```

Тепер у `catch` є кілька мегабайтів, щоб записати відкритий документ на диск і завершитися. Зверніть увагу: мета тут — *зберегти й вийти*, а не працювати далі, ніби нічого не сталося.

:::quiz
Чому в першому прикладі з `hoard` звіт не вдалося створити, хоча цикл, що заповнював пам'ять, уже перервався?
- [ ] Збирач сміття не працює всередині блоку `catch`
- [x] На `hoard` і далі є посилання, тож жоден масив не став сміттям
- [ ] Після `OutOfMemoryError` JVM забороняє нові виділення
- [ ] Масив на 2 МБ перевищує внутрішнє обмеження JVM
! Збирач прибирає те, до чого не дістатися з живих змінних. Список оголошено перед `try` і використано після, тому він живий разом з усім вмістом. Щойно викликали `clear()`, ті самі 2 МБ виділилися без проблем.
:::

## Один потік упав, інші живуть

`OutOfMemoryError` летить угору стеком того потоку, якому не пощастило просити пам'ять. Інші потоки про це не дізнаються:

```java run jvm
import java.util.ArrayList;
import java.util.List;

public class Main {
    static void greedy() {
        List<byte[]> hoard = new ArrayList<>();
        while (true) hoard.add(new byte[1_000_000]);
    }

    public static void main(String[] args) throws Exception {
        Thread worker = new Thread(Main::greedy, "ненажера");
        worker.setUncaughtExceptionHandler((thread, error) ->
                System.out.println(thread.getName() + ": " + error));
        worker.start();
        worker.join();

        System.out.println("потік живий? " + worker.isAlive());
        byte[] mine = new byte[50_000_000];
        System.out.println("головний потік працює: " + mine.length);
    }
}
```
```output
ненажера: java.lang.OutOfMemoryError: Java heap space
потік живий? false
головний потік працює: 50000000
```

Коли потік «ненажера» завершився, його локальна змінна `hoard` зникла разом зі стеком, і вся пам'ять знову вільна. Ніби чудовий результат. Але погляньте на це очима сервера. Упав потік, що *розсилав листи*. Сайт відкривається, замовлення приймаються, моніторинг зелений, а листи не йдуть уже другий день. Напівжива програма часто гірша за мертву, бо мертву помітять і перезапустять.

Є й гірше. Купа спільна, тож помилку отримує не той, хто її з'їв, а той, хто *наступним* попросив. Ненажера може зайняти 99 % і спокійно працювати, а падатимуть невинні сусіди.

## Нехай падає голосно

Тому для серверів звичайна порада така: дозвольте процесові померти, але з користю. HotSpot має для цього параметри запуску:

```text
-XX:+ExitOnOutOfMemoryError
      завершити процес одразу після першої такої помилки
-XX:+CrashOnOutOfMemoryError
      те саме, але зі звітом про аварію
-XX:+HeapDumpOnOutOfMemoryError
      перед цим зберегти знімок купи у файл .hprof
-XX:HeapDumpPath=/шлях
      куди саме
```

Перший параметр у парі з наглядачем, який перезапускає процес (systemd, Docker, Kubernetes), дає просту й надійну схему: упав, піднявся, працює з чистою пам'яттю. Врахуйте одну тонкість: параметр спрацьовує в мить, коли JVM кидає помилку, навіть якщо ваш код збирався її перехопити. Тож прийом із фотографією з першого прикладу разом із `ExitOnOutOfMemoryError` не працює, і обирати доводиться щось одне.

А `HeapDumpOnOutOfMemoryError` на сервері варто вмикати завжди: у звичайному житті він не коштує нічого, а в день аварії дасть єдиний справжній доказ.

> [!WARNING]
> Знімок купи містить *усе*, що було в пам'яті: паролі, токени, листування користувачів. Поводьтеся з файлом `.hprof` як із резервною копією бази даних і не надсилайте його в загальний чат.

## Як не дійти до краю

Найкращий спосіб пережити `OutOfMemoryError` — не викликати його. Майже всі прийоми зводяться до одного запитання: **чи є в цього числа верхня межа?**

### Обробляти потоком, а не цілком

Різниця між «прочитати файл» і «читати файл» — це різниця між O(n) та O(1) пам'яті. Порахуймо суму п'яти мільйонів чисел, кожне в окремому рядку. Якби скласти всі ці рядки в список, вони не вмістилися б у нашу купу на 256 МБ:

```java run jvm
import java.io.BufferedReader;
import java.io.IOException;
import java.io.Reader;

public class Main {
    /** Удаваний файл: видає рядок "7\n" задану кількість разів. */
    static class Endless extends Reader {
        private long left;
        Endless(long lines) { left = lines * 2; }

        @Override
        public int read(char[] buffer, int off, int len) {
            if (left == 0) return -1;
            int n = (int) Math.min(len, left);
            for (int i = 0; i < n; i++) {
                buffer[off + i] = (left-- % 2 == 0) ? '7' : '\n';
            }
            return n;
        }

        @Override
        public void close() { }
    }

    public static void main(String[] args) throws IOException {
        long sum = 0;
        long lines = 0;
        try (BufferedReader in = new BufferedReader(new Endless(5_000_000))) {
            String line;
            while ((line = in.readLine()) != null) {
                sum += Integer.parseInt(line);
                lines++;
            }
        }
        System.out.println(lines + " рядків, сума " + sum);
    }
}
```
```output
5000000 рядків, сума 35000000
```

У пам'яті щомиті живе один рядок, а не п'ять мільйонів. Якби ми збирали їх у `List<String>`, самі лише об'єкти забрали б близько 240 МБ (кожен `String` разом зі своїм масивом байтів — 48 байтів), та ще 20 МБ пішло б на посилання. Програма працювала б на тестовому файлі й падала на справжньому.

### Ставити межі

- **Черга** між тим, хто створює роботу, і тим, хто її виконує, повинна мати максимальний розмір. Необмежена черга — це витік, що чекає на повільний день.
- **Кеш** повинен викидати старе. Як зробити кеш на 100 записів у десять рядків, побачимо в розділі про колекції.
- **Розмір, що прийшов іззовні**, перевіряють до `new byte[size]`. Інакше хтось напише у заголовку «довжина 2 000 000 000» і покладе вас чотирма байтами.

### М'які посилання

Інколи хочеться сказати збирачеві: «Тримай це, поки місце є, а як притисне, викидай». Саме це робить `SoftReference`. Специфікація гарантує: усі м'яко досяжні об'єкти буде прибрано *до* того, як вилетить `OutOfMemoryError`.

```java run jvm
import java.lang.ref.SoftReference;
import java.util.ArrayList;
import java.util.List;

public class Main {
    public static void main(String[] args) {
        SoftReference<byte[]> preview =
                new SoftReference<>(new byte[20_000_000]);
        System.out.println("у кеші: " + (preview.get() != null));

        List<byte[]> pressure = new ArrayList<>();
        try {
            while (true) pressure.add(new byte[5_000_000]);
        } catch (OutOfMemoryError e) {
            pressure.clear();
        }
        System.out.println("після тиску: " + (preview.get() != null));
    }
}
```
```output
у кеші: true
після тиску: false
```

Щоразу, коли берете з такого кешу, треба бути готовим до `null` і вміти створити об'єкт заново. М'які посилання зручні для дрібниць, але справжнього кешу не замінять: ви не керуєте тим, що й коли зникне, а збирач додатково навантажується. Обмежений розмір передбачуваніший. Докладніше про види посилань — у розділі про JVM.

## Полювання на витік

Припустімо, пам'ять таки тане. Діємо як детективи, по кроках:

1. **Підтвердити.** Дивимося на зайняту пам'ять після повних збирань. Росте безперестанку — витік є.
2. **Зробити знімок купи.** На живому процесі це команда `jcmd <pid> GC.heap_dump файл.hprof`, після аварії — файл від `HeapDumpOnOutOfMemoryError`.
3. **Відкрити в аналізаторі.** Eclipse MAT, VisualVM або Android Studio покажуть, об'єкти якого класу займають найбільше.
4. **Знайти, хто тримає.** Головне запитання не «чого багато?», а «*чому* воно живе?». Аналізатор побудує ланцюжок посилань від **кореня** (статичного поля, стеку потоку) до об'єкта.
5. **Порівняти два знімки**, зроблені з проміжком у часі. Клас, кількість якого тільки росте, і є підозрюваним.

Ланцюжок зазвичай виглядає так:

```text
static Map SESSIONS            ← корінь: живе вічно
  └─ HashMap$Node
       └─ Session              ← мала зникнути після виходу
            └─ User
                 └─ byte[] avatar   (2 МБ)
```

Аватарки на 2 МБ тут жертви, а винна статична мапа, з якої забули видалити сесію. Зверніть увагу: шукати доводиться *знизу вгору*, від великого об'єкта до того, хто за нього вчепився.

:::quiz
Аналізатор показав: 80 % купи займають `byte[]`. Який наступний крок?
- [ ] Замінити масиви байтів на `ArrayList<Byte>`
- [ ] Збільшити `-Xmx`, бо масиви завжди великі
- [x] Простежити ланцюжок посилань від цих масивів до кореня
- [ ] Обгорнути всі `new byte[]` у `try … catch`
! `byte[]` лежить усередині рядків, буферів і картинок, тому сам по собі цей факт майже нічого не каже. Важливо, чому масиви досі досяжні. `ArrayList<Byte>` витратив би пам'яті в кілька разів більше, а решта варіантів лікує симптом.
:::

:::exercise Кеш із совістю
Допишіть клас `PreviewCache`, що зберігає зображення (масиви байтів) за іменем, але не більше ніж `limit` байтів **разом**. Правила для `put(name, data)`:

- якщо масив сам більший за `limit`, його не беруть і повертають `false`;
- інакше викидають найдавніше додані записи, доки новий не вміститься, додають його й повертають `true`.

Метод `names()` повертає список імен у порядку додавання, `used()` — кількість зайнятих байтів. Імена не повторюються.

@hint Тримайте два списки, `names` і `blobs`, на однакових позиціях. Найдавніший запис має індекс 0.
@hint Перевірку «більший за limit» зробіть найпершою, інакше цикл викине все й однаково не допоможе.
@hint Цикл: `while (used + data.length > limit)` видаляйте нульовий елемент з обох списків і зменшуйте `used` на довжину видаленого масиву.

```java starter
import java.util.ArrayList;
import java.util.List;

public class Main {
    static class PreviewCache {
        private final long limit;
        private long used;
        private final List<String> names = new ArrayList<>();
        private final List<byte[]> blobs = new ArrayList<>();

        PreviewCache(long limit) { this.limit = limit; }

        boolean put(String name, byte[] data) {
            names.add(name);          // TODO: а межа?
            blobs.add(data);
            used += data.length;
            return true;
        }

        List<String> names() { return names; }
        long used() { return used; }
    }

    public static void main(String[] args) {
        PreviewCache cache = new PreviewCache(1000);
        System.out.println(cache.put("кіт", new byte[400]));
        System.out.println(cache.put("пес", new byte[500]));
        System.out.println(cache.put("кит", new byte[300]));
        System.out.println(cache.names() + " " + cache.used());
        System.out.println(cache.put("слон", new byte[5000]));
        System.out.println(cache.put("жук", new byte[900]));
        System.out.println(cache.names() + " " + cache.used());
    }
}
```
```java solution
import java.util.ArrayList;
import java.util.List;

public class Main {
    static class PreviewCache {
        private final long limit;
        private long used;
        private final List<String> names = new ArrayList<>();
        private final List<byte[]> blobs = new ArrayList<>();

        PreviewCache(long limit) { this.limit = limit; }

        boolean put(String name, byte[] data) {
            if (data.length > limit) return false;
            while (used + data.length > limit) {
                names.remove(0);
                used -= blobs.remove(0).length;
            }
            names.add(name);
            blobs.add(data);
            used += data.length;
            return true;
        }

        List<String> names() { return names; }
        long used() { return used; }
    }

    public static void main(String[] args) {
        PreviewCache cache = new PreviewCache(1000);
        System.out.println(cache.put("кіт", new byte[400]));
        System.out.println(cache.put("пес", new byte[500]));
        System.out.println(cache.put("кит", new byte[300]));
        System.out.println(cache.names() + " " + cache.used());
        System.out.println(cache.put("слон", new byte[5000]));
        System.out.println(cache.put("жук", new byte[900]));
        System.out.println(cache.names() + " " + cache.used());
    }
}
```
```output
true
true
true
[пес, кит] 800
false
true
[жук] 900
```
:::

## Підсумок

- Ловити `OutOfMemoryError` доречно довкола одного великого виділення, коли є дешевший план і нічого не зроблено наполовину.
- У `catch` спершу відпускають пам'ять, а потім пишуть звіт: інакше впаде й сам обробник.
- Помилка вбиває один потік, решта живе. Для сервера це часто гірше, ніж повна зупинка, тому допомагають `ExitOnOutOfMemoryError` і знімок купи.
- Черги, кеші та розміри, що прийшли ззовні, повинні мати межу, а великі дані обробляють порціями.
- Витік шукають за ланцюжком посилань від об'єкта до кореня.

Пам'ять скінчитися може в кожного. А ось наступні помилки з'являються, коли програму зібрали з одних класів, а запустили з іншими.
