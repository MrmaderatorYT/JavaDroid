# Буферизація і ціна системного виклику

Дві програми пишуть у файл ті самі 100 000 байтів. Відрізняються вони одним словом:

```java run
Path file = Files.createTempFile("cost", ".bin");
try {
    long t0 = System.nanoTime();
    try (OutputStream out = new FileOutputStream(file.toFile())) {
        for (int i = 0; i < 100_000; i++) out.write(i);
    }
    long t1 = System.nanoTime();
    try (OutputStream out = new BufferedOutputStream(
            new FileOutputStream(file.toFile()))) {
        for (int i = 0; i < 100_000; i++) out.write(i);
    }
    long t2 = System.nanoTime();
    System.out.println("без буфера: " + (t1 - t0) / 1000 + " мкс");
    System.out.println("з буфером:  " + (t2 - t1) / 1000 + " мкс");
} finally {
    Files.delete(file);
}
```
```output any
без буфера: 187412 мкс
з буфером:  2893 мкс
```

Різниця в десятки разів, хоча цикл однаковий, диск однаковий і результат на диску теж. Куди подівся час? Не на роботу, а на походи по дозвіл.

## Програма не вміє писати на диск

Ваш код не має доступу до диска, мережі чи екрана. Процесор виконує його в обмеженому режимі, де звертатися до пристроїв заборонено. Повноваження має лише **ядро** операційної системи. Інакше будь-яка гра могла б прочитати ваше листування просто із секторів накопичувача.

Коли програмі треба записати байт, вона просить ядро. Це прохання і є **системним викликом** (system call). Процесор перемикається в привілейований режим, ядро перевіряє, чи відкрито файл і чи маєте ви право писати, копіює дані до себе й повертає керування. Сама копія одного байта майже нічого не коштує, а от увесь обряд навколо неї займає від сотень наносекунд до мікросекунд. На тлі додавання двох чисел, яке триває менше наносекунди, це вічність.

Головне спостереження: **ціна обряду майже не залежить від обсягу**. Записати 1 байт чи 8000 байтів коштує приблизно однаково. Уявіть, що до крамниці двадцять хвилин пішки, а вам треба 30 яєць. Можна принести їх за тридцять походів, а можна взяти лоток.

## Рахуємо походи

Час залежить від пристрою, а кількість викликів ні. Напишімо декоратор, який прикидається файлом і рахує, скільки разів до нього звернулися:

```java run
import java.io.*;

public class Main {
    static class CallCounter extends OutputStream {
        int calls;
        long bytes;
        @Override public void write(int b) {
            calls++;
            bytes++;
        }
        @Override public void write(byte[] b, int off, int len) {
            calls++;
            bytes += len;
        }
    }

    static void fill(OutputStream out) throws IOException {
        for (int i = 0; i < 100_000; i++) out.write(i);
        out.flush();
    }

    public static void main(String[] args) throws IOException {
        CallCounter direct = new CallCounter();
        fill(direct);
        System.out.println(direct.calls + " викликів, "
                + direct.bytes + " байтів");

        CallCounter target = new CallCounter();
        fill(new BufferedOutputStream(target, 8192));
        System.out.println(target.calls + " викликів, "
                + target.bytes + " байтів");
    }
}
```
```output
100000 викликів, 100000 байтів
13 викликів, 100000 байтів
```

Сто тисяч проти тринадцяти: дванадцять повних порцій по 8192 і залишок. Кожен виклик на рівні `FileOutputStream` перетворюється приблизно на один системний, тож другу програму врятувало саме це.

## Що всередині буфера

`BufferedOutputStream` нічого чарівного не робить. Усередині лежить масив і лічильник зайнятих комірок:

```text
write(b) ──► [ x x x x x x · · · · ]     count = 6
                          ▲
             масив повний або flush()?
                          │
                          ▼
             out.write(buf, 0, count)    один виклик
             count = 0
```

Байт кладуть у масив, і це звичайний запис у пам'ять. Коли місце скінчилося, увесь масив одним махом іде у внутрішній потік. Якщо ж вам і так треба записати великий шматок, не менший за буфер, `BufferedOutputStream` спорожнить свій масив і передасть ваш напряму, без зайвого копіювання.

Для читання все дзеркально. `BufferedInputStream` просить у файлу одразу 8192 байти, а потім роздає їх по одному з масиву. Програма бачить `read()` по байту, а ядро бачить рідкісні великі запити.

Звідси просте правило, коли буфер потрібен:

- читаєте чи пишете **дрібно** (байт, `readInt`, рядок) — обгортайте;
- читаєте чи пишете **великими масивами** самі — обгортка нічого не додасть, ви вже й є буфер.

Розмір 8 КБ підходить майже завжди. Перехід від 1 байта до 8 КБ зменшує кількість викликів у 8192 рази, а від 8 до 64 КБ лише у 8, і до того часу обряд уже не є головною витратою. Мегабайтний буфер здебільшого марнує пам'ять.

:::quiz
Програма копіює файл циклом із `byte[] chunk = new byte[65536]` та `in.read(chunk)`. Колега радить обгорнути обидва потоки в `Buffered…`. Що зміниться?
- [ ] Прискориться приблизно у 8 разів, бо стандартний буфер має 8 КБ
- [x] Майже нічого, бо порції й без того більші за буфер
- [ ] Сповільниться вдвічі через подвійне копіювання кожного байта
- [ ] Копія стане надійнішою, бо буфер перевіряє помилки
! Буфер допомагає, лише коли звернення дрібні. Для запиту, не меншого за власний масив, `Buffered`-потоки передають роботу напряму внутрішньому потоку, тож ані прискорення, ані подвійного копіювання не буде. Помилок буфер не перевіряє.
:::

## Підглянути й повернутися

Буфер дає ще одну здатність, якої сирий файловий потік не має: повернутися трохи назад. `mark(n)` запам'ятовує місце й обіцяє, що ви відійдете не далі як на `n` байтів, а `reset()` повертає туди. Так визначають формат файлу за першими байтами, не зіпсувавши потік для того, хто читатиме його по-справжньому:

```java run jvm
import java.io.*;

public class Main {
    static String detect(InputStream in) throws IOException {
        in.mark(4);
        byte[] head = in.readNBytes(4);
        in.reset();
        if (head.length >= 2 && head[0] == 'P' && head[1] == 'K')
            return "ZIP-архів";
        if (head.length == 4 && head[1] == 'P' && head[2] == 'N')
            return "зображення PNG";
        return "щось інше";
    }

    public static void main(String[] args) throws IOException {
        byte[] file = {'P', 'K', 3, 4, 20, 0};
        InputStream in = new BufferedInputStream(
                new ByteArrayInputStream(file));
        System.out.println(detect(in));
        System.out.println("лишилося байтів: "
                + in.readAllBytes().length);
    }
}
```
```output
ZIP-архів
лишилося байтів: 6
```

Не кожен потік це вміє. Спитати можна методом `markSupported()`: `FileInputStream` відповість `false`, `BufferedInputStream` відповість `true`. Прочитаєте після `mark` більше обіцяного, і `reset()` має право кинути `IOException`.

## Коли дані зникають

За все треба платити. Поки байти лежать у масиві, на диску їх **немає**. Програма, що забула закрити потік, лишає їх там назавжди:

```java run jvm
Path file = Files.createTempFile("lost", ".txt");
try {
    Writer writer = new BufferedWriter(new FileWriter(file.toFile()));
    writer.write("важливий запис");
    System.out.println("після write: " + Files.size(file));
    writer.flush();
    System.out.println("після flush: " + Files.size(file));
    writer.write(", і ще один");
    // close() забули
    System.out.println(Files.readString(file));
    writer.close();
    System.out.println(Files.readString(file));
} finally {
    Files.delete(file);
}
```
```output
після write: 0
після flush: 27
важливий запис
важливий запис, і ще один
```

Метод `flush()` виштовхує накопичене далі, а `close()` спершу робить `flush()`, а потім закриває. Збирач сміття за вас цього не зробить: він прибере масив разом із вашими байтами.

Помилка має впізнаваний почерк. Файл або порожній (даних було менше за буфер), або обірваний посеред слова, а його розмір ділиться на 8192. Побачили таке, шукайте незакритий потік. Ліки ви вже знаєте: `try-with-resources`, причому закривати треба *зовнішній* шар. Якщо закрити сам `FileOutputStream`, байти в `BufferedOutputStream` над ним так і лишаться.

Коли `flush()` потрібен явно? Коли хтось чекає на ваші дані просто зараз: співрозмовник на іншому кінці мережі, людина перед екраном, журнал, який хочеться мати цілим навіть після аварії. А викликати його після кожного рядка у звичайному файлі означає викинути буфер на смітник і повернутися до тисяч походів.

> [!DEEP]
> `flush()` ще не гарантує, що дані на *диску*. Він віддає їх ядру, а ядро кладе в свій кеш у пам'яті й запише на пристрій згодом. Аварію програми такі дані переживуть, а раптове вимкнення живлення ні. Базі даних цього замало, тому вона просить `FileChannel.force(true)` або `FileDescriptor.sync()`: виклик повернеться, лише коли пристрій підтвердить запис. Коштує це мілісекунди, тож по одному разу на транзакцію, а не на байт.

```text
ваш масив ──flush()──► кеш ядра ──force()──► накопичувач
   │                      │                      │
   гине разом             гине разом             переживе
   із програмою           із живленням           обидва випадки
```

## PrintStream, старий знайомий

`System.out`, яким ви користувалися з першого уроку, теж є потоком із декораторів. Його тип `PrintStream`, і він має дві особливості.

Перша: він **ніколи не кидає** `IOException`. Обірвався зв'язок чи скінчилося місце, `println` змовчить і лише підніме внутрішній прапорець. Дізнатися про нього можна методом `checkError()`:

```java run
OutputStream broken = new OutputStream() {
    @Override public void write(int b) throws IOException {
        throw new IOException("диск повний");
    }
};
PrintStream out = new PrintStream(broken);
out.println("важливі дані");
System.out.println("винятку не було, помилка: " + out.checkError());
```
```output
винятку не було, помилка: true
```

Для консолі це розумно: ніхто не хоче `try` навколо кожного `println`. Для файлу зі звітом це пастка, тому там краще `BufferedWriter`.

Друга особливість: `PrintStream` може скидати буфер на кожному `println` (параметр `autoFlush`). Через це виведення тисяч рядків у циклі повільне. Якщо треба надрукувати багато, зберіть текст у `StringBuilder` і виведіть одним разом:

```java
// 10 000 звернень до консолі
for (int i = 0; i < 10_000; i++) System.out.println(i);

// одне велике
StringBuilder text = new StringBuilder();
for (int i = 0; i < 10_000; i++) text.append(i).append('\n');
System.out.print(text);
```

:::quiz
Програма пише журнал через `new PrintWriter(new BufferedWriter(new FileWriter("log.txt")))` і раптово завершується викликом `Runtime.halt`. У файлі бракує останніх рядків. Де вони були?
- [ ] У кеші ядра, яке не встигло записати їх на диск
- [x] У масиві `BufferedWriter`, у купі самої програми
- [ ] На диску, але без позначки кінця файлу
- [ ] У стеку методу, який викликав `println`
! Без `flush` чи `close` рядки не дійшли навіть до ядра. Якби дійшли, пережили б завершення процесу: кеш ядра від нього не залежить. Тож для журналів вмикають автоскидання або викликають `flush` на важливих записах.
:::

:::exercise Власний буфер
Напишіть `MiniBuffer`, спрощений `BufferedOutputStream` із буфером на 4 байти. Внутрішній потік `Tap` друкує кожну порцію, яку отримав, у квадратних дужках.

Правила: байт кладемо в масив; коли масив став повним, *одразу* віддаємо його внутрішньому потоку одним викликом. `flush()` віддає те, що накопичилося, але порожню порцію віддавати не можна. `close()` викликає `flush()`.

@hint Потрібні поля `byte[] buf = new byte[4]` та `int count`.
@hint Винесіть «віддати накопичене» в приватний метод `drain()`. Його викликають і `write`, коли `count == buf.length`, і `flush()`.
@hint У `drain()` спершу перевірте `count > 0`, а після запису обнуліть лічильник.

```java starter
import java.io.*;

public class Main {
    static class Tap extends OutputStream {
        @Override public void write(int b) {
            System.out.println("[" + (char) b + "]");
        }
        @Override public void write(byte[] b, int off, int len) {
            System.out.println("[" + new String(b, off, len) + "]");
        }
    }

    static class MiniBuffer extends OutputStream {
        private final OutputStream out;
        MiniBuffer(OutputStream out) { this.out = out; }

        @Override public void write(int b) throws IOException {
            out.write(b);   // TODO: накопичуйте по 4 байти
        }
    }

    public static void main(String[] args) throws IOException {
        try (var out = new MiniBuffer(new Tap())) {
            for (char c : "HELLO".toCharArray()) out.write(c);
            out.flush();
            out.flush();
            for (char c : "BUFFERS".toCharArray()) out.write(c);
        }
    }
}
```
```java solution
import java.io.*;

public class Main {
    static class Tap extends OutputStream {
        @Override public void write(int b) {
            System.out.println("[" + (char) b + "]");
        }
        @Override public void write(byte[] b, int off, int len) {
            System.out.println("[" + new String(b, off, len) + "]");
        }
    }

    static class MiniBuffer extends OutputStream {
        private final OutputStream out;
        private final byte[] buf = new byte[4];
        private int count;
        MiniBuffer(OutputStream out) { this.out = out; }

        @Override public void write(int b) throws IOException {
            buf[count++] = (byte) b;
            if (count == buf.length) drain();
        }
        private void drain() throws IOException {
            if (count > 0) {
                out.write(buf, 0, count);
                count = 0;
            }
        }
        @Override public void flush() throws IOException {
            drain();
            out.flush();
        }
        @Override public void close() throws IOException {
            flush();
            out.close();
        }
    }

    public static void main(String[] args) throws IOException {
        try (var out = new MiniBuffer(new Tap())) {
            for (char c : "HELLO".toCharArray()) out.write(c);
            out.flush();
            out.flush();
            for (char c : "BUFFERS".toCharArray()) out.write(c);
        }
    }
}
```
```output
[HELL]
[O]
[BUFF]
[ERS]
```
:::

## Підсумок

- Кожне пряме звернення до файлу чи мережі є системним викликом, і його ціна майже не залежить від кількості байтів.
- Буфер збирає дрібні звернення у великі: 100 000 викликів стали тринадцятьма.
- Поки дані в буфері, назовні їх немає. `close()` на зовнішньому потоці обов'язковий, а `flush()` потрібен, коли хтось чекає.
- `flush()` передає дані ядру, `force()` змушує записати їх на пристрій.
- `PrintStream` ховає помилки. Для важливих файлів беріть потоки, які кидають винятки.

Ми весь час писали в якісь тимчасові файли, не пояснюючи, звідки вони беруться. Наступний урок про файлову систему: шляхи, теки та все, що з ними роблять.
