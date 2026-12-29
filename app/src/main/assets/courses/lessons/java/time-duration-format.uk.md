# Duration, Period та форматування

Скільки триває місяць? Дитяче запитання, а відповісти на нього неможливо: від 28 до 31 дня, залежно від місяця. А година? Рівно 3600 секунд, завжди. Виходить, проміжки часу бувають двох різних сортів: одні вимірюють **секундоміром**, інші **календарем**. Змішавши їх, ви рано чи пізно видасте підписку на 30 днів замість місяця, і хтось напише в підтримку.

У `java.time` на кожен сорт є свій тип. З них і почнемо, а потім навчимося показувати дати людям і читати те, що люди ввели.

## Duration: секундомір

`Duration` — це точна кількість секунд і наносекунд. Він не знає ні про дні тижня, ні про місяці:

```java run
Duration film = Duration.ofMinutes(135);
Duration credits = Duration.ofSeconds(260);

System.out.println(film);
System.out.println(film.plus(credits));
System.out.println(film.toHours() + " год " + film.toMinutesPart() + " хв");
System.out.println(film.compareTo(Duration.ofHours(2)) > 0);

Duration lesson = Duration.between(
        LocalTime.of(8, 30), LocalTime.of(9, 15));
System.out.println(lesson.toMinutes());
System.out.println(Duration.ofDays(1));
```
```output
PT2H15M
PT2H19M20S
2 год 15 хв
true
45
PT24H
```

Запис `PT2H15M` — теж ISO 8601: `P` від *period*, `T` починає частину з часом, далі години й хвилини. Людям його не показують, а от у файлах налаштувань він зручний, бо `Duration.parse("PT2H15M")` прочитає його назад.

Зверніть увагу на два схожі методи. `toMinutes()` перетворює **весь** проміжок на хвилини (135), а `toMinutesPart()` дає лише залишок після годин (15). Переплутати легко, і тоді фільм триватиме «2 год 135 хв».

Останній рядок показує характер: `ofDays(1)` надрукувався як `PT24H`. Для `Duration` доба — це рівно 24 години, а що буває неділя з 23 годин, йому байдуже.

## Period: календар

`Period` зберігає роки, місяці та дні окремо, **не** переводячи їх один в одного:

```java run
Period trial = Period.ofMonths(1);
System.out.println(LocalDate.of(2026, 2, 10).plus(trial));
System.out.println(LocalDate.of(2026, 3, 10).plus(trial));

LocalDate independence = LocalDate.of(1991, 8, 24);
Period age = Period.between(independence, LocalDate.of(2026, 12, 22));
System.out.println(age);
System.out.println(age.getYears() + " р. " + age.getMonths()
        + " міс. " + age.getDays() + " дн.");
System.out.println(Period.ofDays(30).equals(Period.ofMonths(1)));
```
```output
2026-03-10
2026-04-10
P35Y3M28D
35 р. 3 міс. 28 дн.
false
```

Перший «місяць» тривав 28 днів, другий 31, а `Period` той самий. Він описує не довжину, а **намір**: «те саме число наступного місяця». Тому `Period` не реалізує `Comparable`: що довше, місяць чи 30 днів? Залежить від місяця.

| | `Duration` | `Period` |
|---|---|---|
| Зберігає | секунди й наносекунди | роки, місяці, дні |
| Приклад | `PT24H` | `P1M` |
| Додають до | `Instant`, `LocalTime`, `LocalDateTime` | `LocalDate`, `LocalDateTime` |
| Порівняння | є | немає |
| Для чого | таймаути, тривалість дзвінка | підписки, вік, гарантія |

Якщо взяти не той тип, Java скаже про це, але вже під час виконання:

```java run jvm throws
import java.time.*;

public class Main {
    public static void main(String[] args) {
        LocalDate start = LocalDate.of(2026, 12, 1);
        LocalDate end = LocalDate.of(2026, 12, 22);
        System.out.println(Duration.between(start, end));
    }
}
```
```output
Exception in thread "main" java.time.temporal.UnsupportedTemporalTypeException: Unsupported unit: Seconds
	…
	at Main.main(Main.java:7)
```

У `LocalDate` немає секунд, тож і рахувати нічим. Скільки ж днів між датами?

## ChronoUnit: одне число

`Period.between` тут теж підведе. Погляньте:

```java run
LocalDate start = LocalDate.of(2026, 9, 1);
LocalDate exam = LocalDate.of(2026, 12, 22);

System.out.println(Period.between(start, exam).getDays());
System.out.println(ChronoUnit.DAYS.between(start, exam));
System.out.println(ChronoUnit.WEEKS.between(start, exam));
System.out.println(ChronoUnit.MONTHS.between(start, exam));
System.out.println(ChronoUnit.DAYS.between(exam, start));
```
```output
21
112
16
3
-112
```

`getDays()` віддав 21, бо весь період — це «3 місяці й 21 день». Одна з найпоширеніших помилок із `java.time`: на коротких проміжках у межах місяця все сходиться, тест зелений, а через місяць відповідь раптом меншає.

Коли потрібне **одне число в одних одиницях**, питайте `ChronoUnit`. Він рахує лише повні одиниці, неповний місяць відкидає, а якщо кінець раніше за початок, дає від'ємне число.

:::quiz
Тест перевіряв `Period.between(a, b).getDays()` на датах 1 та 20 березня й отримав 19. Що буде для 1 березня та 5 травня?
- [ ] 65, повна кількість днів
- [x] 4, лише залишок після двох повних місяців
- [ ] 0, бо метод рахує тільки в межах місяця
- [ ] Виняток: проміжок довший за місяць
! Період дорівнює `P2M4D`, і `getDays()` повертає тільки його денну частину. Для 65 потрібен `ChronoUnit.DAYS.between(a, b)`.
:::

## Показати людині

Формат ISO чудовий для машин, але в додатку очікують «22.12.2026» або «22 грудня». Для цього є `DateTimeFormatter` з власним шаблоном:

```java run
LocalDateTime t = LocalDateTime.of(2026, 12, 5, 9, 7);
Locale ukrainian = Locale.forLanguageTag("uk");

System.out.println(t.format(
        DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm", Locale.ROOT)));
System.out.println(t.format(
        DateTimeFormatter.ofPattern("d MMMM yyyy", ukrainian)));
System.out.println(t.format(
        DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.ENGLISH)));
System.out.println(t.format(
        DateTimeFormatter.ofPattern("H 'год' m 'хв'", Locale.ROOT)));
System.out.println(t.toLocalDate()
        .format(DateTimeFormatter.BASIC_ISO_DATE));
```
```output
05.12.2026 09:07
5 грудня 2026
5 December 2026
9 год 7 хв
20261205
```

Кількість літер має значення: `d` — день без нуля, `dd` — із нулем; `MM` — місяць цифрами, `MMMM` — словом. Звичайний текст беруть в одинарні лапки. Є й найпідступніша пара: `MM` — місяць, `mm` — хвилини. Шаблон `HH:MM` скомпілюється й о дев'ятій сьомій у грудні чесно покаже `09:12`.

Другий аргумент, **локаль**, відповідає за мову. Без нього форматер візьме мову пристрою, і на телефоні з англійським інтерфейсом «грудня» стане «December». Для людини саме це зазвичай і треба, тож тоді пишуть `Locale.getDefault()`. А для файлів і протоколів локаль вказують завжди, інакше одна програма запише дату так, що інша її не прочитає.

> [!NOTE]
> Українською «5 грудня», але «грудень 2026»: відмінки різні. Бібліотека це враховує: `MMMM` дає форму, що пасує після числа, а `LLLL` — самостійну, для заголовка календаря. Назви бере з бази CLDR, спільної для багатьох систем, і в різних версіях скорочення можуть трохи відрізнятися. Тому не порівнюйте такі рядки з константами.

### Пастка на кінець року

Чим `YYYY` відрізняється від `yyyy`? Більшу частину року нічим:

```java run
DateTimeFormatter good =
        DateTimeFormatter.ofPattern("yyyy-MM-dd", Locale.US);
DateTimeFormatter bad =
        DateTimeFormatter.ofPattern("YYYY-MM-dd", Locale.US);

for (String day : List.of("2024-06-15", "2024-12-28", "2024-12-30")) {
    LocalDate date = LocalDate.parse(day);
    System.out.println(date.format(good) + "   " + date.format(bad));
}
```
```output
2024-06-15   2024-06-15
2024-12-28   2024-12-28
2024-12-30   2025-12-30
```

Маємо 30 грудня **2025** року замість 2024-го. Велика `Y` означає *тижневий рік*: рік, якому належить тиждень. Понеділок 30 грудня 2024-го лежить у тижні, що містить 1 січня 2025-го, тож тиждень зарахували до нового року. Для бухгалтерських звітів «за перший тиждень» це має сенс. Для звичайної дати це бомба, яка вибухає раз на рік, в останні дні грудня, коли всі у відпустці. На неї натрапляли й великі компанії.

Тим самим хворіє `DD`: велика `D` — це день *року*, від 1 до 366. У січні все гаразд, а далі починаються несподіванки.

> [!TIP]
> Замість `yyyy` документація дає змогу писати `uuuu`. Різниця в тому, що `y` — це «рік ери», і 5 рік до нашої ери він покаже просто як 5, а `u` дасть −4. Для сучасних дат вони однакові, але в суворому режимі розбору, про який зараз, потрібне саме `uuuu`.

:::quiz
У грудні о 15:42 програма з шаблоном `"YYYY-MM-dd HH:MM"` показує дивний час. Які дві помилки в шаблоні?
- [ ] Замість `HH` має бути `hh`
- [x] Замість `YYYY` має бути `yyyy` або `uuuu`
- [ ] Замість `dd` має бути `DD`
- [x] Замість останнього `MM` має бути `mm`
! `YYYY` — тижневий рік, він зрадить наприкінці грудня. `MM` після двокрапки — це місяць, тож замість 15:42 буде 15:12. `HH` правильне: години від 0 до 23, тоді як `hh` — від 1 до 12.
:::

## Прочитати, що ввели

Той самий форматер працює й у зворотний бік. Те, що ввела людина, треба зустрічати з підозрою:

```java run
DateTimeFormatter f =
        DateTimeFormatter.ofPattern("dd.MM.yyyy", Locale.ROOT);

for (String text : List.of("22.12.2026", "5.1.2027",
        "завтра", "32.01.2026", "31.02.2026")) {
    try {
        System.out.println(text + " -> " + LocalDate.parse(text, f));
    } catch (DateTimeParseException e) {
        System.out.println(text + " -> помилка на позиції "
                + e.getErrorIndex());
    }
}
```
```output
22.12.2026 -> 2026-12-22
5.1.2027 -> помилка на позиції 0
завтра -> помилка на позиції 0
32.01.2026 -> помилка на позиції 0
31.02.2026 -> 2026-02-28
```

Розберемо. `5.1.2027` не прийнято, бо `dd` вимагає рівно двох цифр; для вільнішого вводу беріть `d.M.yyyy`, він зрозуміє й `05.01.2027`. Слово «завтра» і 32-ге число закономірно відхилено. `DateTimeParseException` — виняток неперевірюваний, компілятор про нього не нагадає, тому ловити його треба пам'ятати самим.

Але останній рядок! 31 лютого прийняли й мовчки замінили на 28-ме. Форматер зі своїм шаблоном за замовчуванням працює в «розумному» режимі, SMART: день у межах 1–31, решту підправимо. Для форми реєстрації це неприпустимо. Суворий режим вмикають окремо, і саме він потребує `uuuu`:

```java run
DateTimeFormatter strict = DateTimeFormatter
        .ofPattern("dd.MM.uuuu", Locale.ROOT)
        .withResolverStyle(ResolverStyle.STRICT);

System.out.println(LocalDate.parse("28.02.2026", strict));
try {
    LocalDate.parse("31.02.2026", strict);
} catch (DateTimeParseException e) {
    System.out.println("такої дати немає");
}
```
```output
2026-02-28
такої дати немає
```

(Чому `yyyy` не підходить? Рік ери без самої ери неоднозначний, і суворий режим вимагає її назвати.) Стандартний розбір, `LocalDate.parse(text)` без форматера, суворий від початку, тому в уроці про `LocalDate` 29 лютого 2023-го й не пройшло.

> [!DEEP]
> `DateTimeFormatter` незмінний і безпечний для потоків, тож його створюють раз і тримають у `static final` полі. Його попередник `SimpleDateFormat` зберігав проміжний стан розбору в самому об'єкті. Спільне статичне поле з ним на сервері давало чужі дати в чужих замовленнях, причому лише під навантаженням.

## Чим вимірювати швидкість

Наостанок про секундомір для коду. Кандидатів два, і вибір важливіший, ніж здається.

`System.currentTimeMillis()` (і `Instant.now()`) — це **настінний годинник**. Він відповідає, котра зараз година. Але його підводять: телефон звіряє час із мережею, користувач міняє його вручну. Якщо годинник поправили на дві секунди назад посеред вимірювання, вийде, що ваш код виконався за мінус дві секунди.

`System.nanoTime()` — це **секундомір**. Його число саме нічого не означає: відлік починається від довільної точки, часто від увімкнення пристрою. Зате він ніколи не йде назад, і різниця двох показів чесна.

```java run
long start = System.nanoTime();
long sum = 0;
for (int i = 0; i < 3_000_000; i++) sum += i % 7;
Duration spent = Duration.ofNanos(System.nanoTime() - start);

System.out.println("сума " + sum);
System.out.println("минуло " + spent.toMillis() + " мс ("
        + spent + ")");
```
```output any
сума 8999994
минуло 6 мс (PT0.006214S)
```

Отже: «*коли* це сталося» — `Instant.now()`, «*скільки* це тривало» — `nanoTime()`. Порівнювати покази `nanoTime` з різних пристроїв або з різних запусків програми безглуздо. На Android є ще одна тонкість: у глибокому сні телефона `nanoTime` зупиняється, тож для довгих проміжків там беруть системний `SystemClock.elapsedRealtime()`.

:::exercise Щоденник тренувань
Кожен запис має вигляд `дата початок кінець`, наприклад `05.12.2026 07:40 08:25`. Тренування може перетнути північ: якщо кінець раніший за початок, воно скінчилося наступного дня.

Програма має надрукувати:

1. для кожного запису `2026-12-05: 45 хв`;
2. для зіпсованого запису (неможлива дата або час) `пропущено: ` і сам рядок;
3. наприкінці `усього: H год M хв`.

Дату розбирайте **суворо**: 31 листопада має потрапити в пропущені.

@hint Форматер дати: шаблон `dd.MM.uuuu` і `ResolverStyle.STRICT`. Час `07:40` розбере звичайний `LocalTime.parse`.
@hint `Duration.between(from, to)` для часу через північ від'ємний: тоді додайте `plusDays(1)`.
@hint Загальну суму тримайте в `Duration total = Duration.ZERO` і не забудьте присвоювати результат `plus`.

```java starter
import java.time.*;
import java.time.format.*;
import java.util.*;

public class Main {
    static final DateTimeFormatter DATE = DateTimeFormatter
            .ofPattern("dd.MM.yyyy", Locale.ROOT);   // TODO: суворо

    public static void main(String[] args) {
        List<String> log = List.of(
                "05.12.2026 07:40 08:25",
                "31.11.2026 10:00 11:00",
                "12.12.2026 23:30 00:50");
        Duration total = Duration.ZERO;
        for (String line : log) {
            String[] parts = line.split(" ");
            // TODO: розберіть, порахуйте, надрукуйте
        }
        System.out.println("усього: " + total.toHours() + " год "
                + total.toMinutesPart() + " хв");
    }
}
```
```java solution
import java.time.*;
import java.time.format.*;
import java.util.*;

public class Main {
    static final DateTimeFormatter DATE = DateTimeFormatter
            .ofPattern("dd.MM.uuuu", Locale.ROOT)
            .withResolverStyle(ResolverStyle.STRICT);

    public static void main(String[] args) {
        List<String> log = List.of(
                "05.12.2026 07:40 08:25",
                "31.11.2026 10:00 11:00",
                "12.12.2026 23:30 00:50");
        Duration total = Duration.ZERO;
        for (String line : log) {
            String[] parts = line.split(" ");
            try {
                LocalDate date = LocalDate.parse(parts[0], DATE);
                Duration time = Duration.between(
                        LocalTime.parse(parts[1]),
                        LocalTime.parse(parts[2]));
                if (time.isNegative()) time = time.plusDays(1);
                total = total.plus(time);
                System.out.println(date + ": "
                        + time.toMinutes() + " хв");
            } catch (DateTimeParseException e) {
                System.out.println("пропущено: " + line);
            }
        }
        System.out.println("усього: " + total.toHours() + " год "
                + total.toMinutesPart() + " хв");
    }
}
```
```output
2026-12-05: 45 хв
пропущено: 31.11.2026 10:00 11:00
2026-12-12: 80 хв
усього: 2 год 5 хв
```
:::

## Підсумок

- `Duration` вимірює секундоміром, `Period` — календарем. Таймаути — перше, підписки й вік — друге.
- Одне число в одних одиницях дає `ChronoUnit.X.between`. `Period.getDays()` — лише залишок після місяців.
- `DateTimeFormatter` форматує й розбирає. Локаль указуйте явно, а форматер зберігайте в константі.
- Пильнуйте літери: `yyyy`, а не `YYYY`; `mm` для хвилин, `MM` для місяців.
- Для введених дат вмикайте `ResolverStyle.STRICT` з `uuuu`, інакше 31 лютого стане 28-м.
- Тривалість коду вимірюйте `nanoTime()`, а настінний годинник лишіть для запитання «коли».

Розділ завершено, а з ним і знайомство з даними, що живуть у пам'яті. Далі програма вийде назовні: ми відкриємо перший файл і побачимо, що всередині будь-якого файлу, картинки й мережевого з'єднання тече те саме — байти.
