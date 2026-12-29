# LocalDate, LocalTime, LocalDateTime

Спробуйте передбачити, яку дату описує цей рядок:

```java
new Date(124, 1, 29)
```

29 січня 124 року? Ні: це **29 лютого 2024-го**. Рік тут відлічується від 1900, місяці нумеруються з нуля, а дні чомусь з одиниці. Клас `java.util.Date` з'явився в найпершій версії Java, 1996 року, і ця трійка правил дісталася йому у спадок від мови C.

Невдовзі додали `Calendar`, який мав усе виправити. Місяці там так само з нуля, об'єкт змінний, і метод, якому ви дали дату прочитати, міг її непомітно пересунути. А клас для форматування, `SimpleDateFormat`, псував дані, якщо ним користувалися два потоки одночасно. Роками програмісти рятувалися сторонньою бібліотекою Joda-Time. Урешті її автор, Стівен Коулборн, допоміг спроєктувати заміну в самій Java. Так у Java 8 з'явився пакет `java.time`, і саме ним ми користуватимемося. Старі класи зустрінете хіба що в чужому коді.

## Спершу запитання: про який час мова

Головна думка `java.time`: «час» — це не одне поняття, а кілька, і для кожного є власний тип.

- День народження — це **дата** без години. `LocalDate`.
- Будильник на 7:30 — це **час** без дати. `LocalTime`.
- «Концерт 5 травня о 19:00» — дата **і** час на афіші. `LocalDateTime`.
- «Мить, коли надіслали повідомлення» — точка на осі часу, однакова для всієї планети. Це `Instant`, і про нього буде наступний урок.

Слово *Local* означає «як на місцевому настінному годиннику, а де саме висить годинник, невідомо». Афіша каже «19:00», і цього досить кожному, хто прийде до тієї зали. Але сказати, *скільки секунд* лишилося до концерту, за самою афішею не можна: спершу треба знати місто.

## Створюємо

Конструктори закрито, замість них — методи `of`. Місяці нарешті людські:

```java run
LocalDate birthday = LocalDate.of(1991, 8, 24);
LocalDate same = LocalDate.of(1991, Month.AUGUST, 24);
LocalTime alarm = LocalTime.of(7, 30);
LocalDateTime concert = LocalDateTime.of(2027, 5, 5, 19, 0);

System.out.println(birthday);
System.out.println(birthday.equals(same));
System.out.println(alarm);
System.out.println(concert);
System.out.println(LocalDate.parse("2026-12-22").getDayOfWeek());
System.out.println(birthday.atTime(alarm));
```
```output
1991-08-24
true
07:30
2027-05-05T19:00
TUESDAY
1991-08-24T07:30
```

Запис `2026-12-22` — це міжнародний стандарт ISO 8601: від більшого до меншого, рік, місяць, день. Його друкує `toString` і розуміє `parse`. Літера `T` відділяє дату від часу. У такого формату є приємна властивість: рядки можна сортувати за алфавітом, і вийде порядок за часом.

Поточну дату дає `LocalDate.now()`. У прикладах цього уроку його майже немає, бо щодня він друкував би інше. У своїх програмах теж варто викликати `now()` в одному місці, а далі передавати дату параметром. Метод «скільки днів до свята», який сам питає про сьогодні, неможливо перевірити.

Неможливих дат бібліотека не приймає:

```java run
String[] candidates = {"2024-02-29", "2023-02-29", "2024-04-31"};
for (String text : candidates) {
    try {
        System.out.println(LocalDate.parse(text) + " існує");
    } catch (DateTimeException e) {
        System.out.println(text + " не існує");
    }
}
```
```output
2024-02-29 існує
2023-02-29 не існує
2024-04-31 не існує
```

Старий `Calendar` у такому разі мовчки перетворив би 29 лютого 2023-го на 1 березня. Дані зіпсовано, і ніхто не дізнався.

## Арифметика

Дати вміють додавати й віднімати, і тут перша пастка чекає не в бібліотеці, а в нашій звичці:

```java run
LocalDate day = LocalDate.of(2026, 12, 22);
day.plusDays(10);
System.out.println(day);

day = day.plusDays(10);
System.out.println(day);

LocalTime late = LocalTime.of(23, 30);
System.out.println(late.plusHours(2));
```
```output
2026-12-22
2027-01-01
01:30
```

Перший `plusDays` нічого не змінив! Усі класи `java.time` **незмінні**, точнісінько як `String`: метод повертає новий об'єкт, а старий лишається собою. Забули присвоїти результат — втратили його. Зате дату можна сміливо віддати будь-якому методу чи потоку: ніхто її не пересуне.

Рік перемкнувся сам, це зручно. А `LocalTime` просто пройшов по колу через північ: про дату він не знає, тож і сказати «це вже завтра» не може.

### Місяці бувають різні

Додати 10 днів легко. А що таке «плюс місяць»?

```java run
LocalDate end = LocalDate.of(2026, 1, 31);
System.out.println(end.plusMonths(1));
System.out.println(end.plusMonths(1).plusMonths(1));
System.out.println(end.plusMonths(2));

LocalDate leapDay = LocalDate.of(2024, 2, 29);
System.out.println(leapDay.plusYears(1));
System.out.println(leapDay.plusYears(4));
```
```output
2026-02-28
2026-03-28
2026-03-31
2025-02-28
2028-02-29
```

31 лютого не буває, тож бібліотека бере останній дійсний день місяця. Розумно. Але погляньте на другий і третій рядки: «плюс місяць, плюс місяць» дало 28 березня, а «плюс два місяці» — 31-ше. Заокруглення дорогою з'їло три дні, і назад їх не повернути.

```text
31 січ ──+1──► 28 лют ──+1──► 28 бер     дні загублено
31 січ ─────────+2──────────► 31 бер     усе гаразд
```

Звідси практичне правило для щомісячних платежів: рахуйте кожну дату **від початкової**, а не від попередньої. `start.plusMonths(i)`, а не `date = date.plusMonths(1)`. Інакше клієнт, якого списували 31-го, після лютого назавжди перейде на 28-ме.

:::quiz
Що надрукує `LocalDate d = LocalDate.of(2026, 3, 31); d.minusMonths(1); System.out.println(d);`?
- [ ] `2026-02-28`
- [ ] `2026-03-01`
- [x] `2026-03-31`
- [ ] Виняток, бо 31 лютого не існує
! Результат `minusMonths` ніхто не зберіг, а сам `d` незмінний. Якби його присвоїли, вийшло б `2026-02-28`: неможливий день бібліотека замінює останнім днем місяця, а не винятком.
:::

## Високосні роки

«Кожен четвертий» — правда не вся. Земля обертається довкола Сонця приблизно за 365,2422 доби. Якби високосним був кожен четвертий рік, середній тривав би 365,25, і календар розходився б із порами року на добу кожні 128 років. Тому в 1582 році григоріанська реформа додала винятки: роки, що діляться на 100, **не** високосні, крім тих, що діляться на 400.

```java run
for (int year : new int[] {1900, 2000, 2024, 2026, 2100}) {
    System.out.println(year + ": " + Year.isLeap(year)
            + ", днів " + Year.of(year).length());
}
System.out.println(LocalDate.of(2024, 12, 31).getDayOfYear());
System.out.println(YearMonth.of(2024, 2).lengthOfMonth());
System.out.println(YearMonth.of(2026, 2).atEndOfMonth());
```
```output
1900: false, днів 365
2000: true, днів 366
2024: true, днів 366
2026: false, днів 365
2100: false, днів 365
366
29
2026-02-28
```

Ми побачили ще два корисні типи: `Year` та `YearMonth`. Останній ідеальний для терміну дії банківської картки, де день узагалі не вказано.

> [!DEEP]
> `LocalDate` усередині — це рік, місяць і день. Для арифметики він переводить їх у *день епохи*: скільки діб минуло від 1 січня 1970 року (`toEpochDay()`). Додати 10 днів — це додати 10 до цілого числа й перевести назад. Григоріанські правила при цьому діють на всю історію, навіть до 1582 року, коли такого календаря ще не було. Для дат давніх подій `java.time` може розійтися з історичними джерелами.

## Порівняння

Дати порівнюють словами, і це читається краще за будь-які оператори:

```java run
LocalDate deadline = LocalDate.of(2027, 1, 15);
LocalDate today = LocalDate.of(2026, 12, 22);

System.out.println(today.isBefore(deadline));
System.out.println(today.isAfter(deadline));
System.out.println(today.isEqual(deadline));

List<LocalDate> dates = new ArrayList<>(List.of(
        deadline, today, LocalDate.of(2026, 5, 1)));
Collections.sort(dates);
System.out.println(dates);
System.out.println(Collections.max(dates));
```
```output
true
false
false
[2026-05-01, 2026-12-22, 2027-01-15]
2027-01-15
```

Оператор `<` для об'єктів не працює, а `==` порівнює посилання, як і для рядків. Для рівності беріть `equals` або `isEqual`. Для «не пізніше» зручно заперечення: `!today.isAfter(deadline)`.

## Перший понеділок місяця

«Збори щомісяця, першого понеділка». «Зарплата останнього робочого дня». Такі правила просто додаванням не виразиш. Є метод `with`, який повертає *скориговану* дату, і набір готових коригувальників, `TemporalAdjusters`:

```java run
import java.time.*;
import java.time.temporal.*;

public class Main {
    static LocalDate lastWorkday(LocalDate anyDay) {
        LocalDate last = anyDay.with(TemporalAdjusters.lastDayOfMonth());
        return switch (last.getDayOfWeek()) {
            case SATURDAY -> last.minusDays(1);
            case SUNDAY -> last.minusDays(2);
            default -> last;
        };
    }

    public static void main(String[] args) {
        LocalDate d = LocalDate.of(2026, 12, 22);

        System.out.println(d.with(TemporalAdjusters
                .firstInMonth(DayOfWeek.MONDAY)));
        System.out.println(d.with(TemporalAdjusters
                .next(DayOfWeek.FRIDAY)));
        System.out.println(d.with(TemporalAdjusters
                .firstDayOfNextMonth()));
        System.out.println(d.withDayOfMonth(1));
        System.out.println(lastWorkday(LocalDate.of(2027, 1, 5)));
    }
}
```
```output
2026-12-07
2026-12-25
2027-01-01
2026-12-01
2027-01-29
```

`next` шукає строго *після* дати, а його брат `nextOrSame` погодиться й на сьогодні. `TemporalAdjuster` — функціональний інтерфейс, тож власне правило можна написати лямбдою й передати в той самий `with`. А `DayOfWeek` є звичайним enum, тож у `switch` його значення пишуть коротко, без назви типу.

## Скільки вам років

Здається, найпростіша задача: відняти рік від року. Але 2026 − 1991 = 35 буде правдою, лише якщо день народження цього року вже минув. Наївні програмісти пишуть громіздкі `if` про місяці й дні, а ще наївніші ділять кількість днів на 365. Для людини 80 років це дасть помилку майже у 20 днів, бо високосних років у її житті було близько двадцяти.

Є готове запитання: скільки *повних* років між датами?

```java run
import java.time.*;
import java.time.temporal.ChronoUnit;

public class Main {
    static long age(LocalDate born, LocalDate today) {
        return ChronoUnit.YEARS.between(born, today);
    }

    public static void main(String[] args) {
        LocalDate born = LocalDate.of(1991, 8, 24);
        System.out.println(age(born, LocalDate.of(2026, 8, 23)));
        System.out.println(age(born, LocalDate.of(2026, 8, 24)));

        LocalDate leap = LocalDate.of(2008, 2, 29);
        System.out.println(age(leap, LocalDate.of(2026, 2, 28)));
        System.out.println(age(leap, LocalDate.of(2026, 3, 1)));
    }
}
```
```output
34
35
17
18
```

Цікавий випадок — народжені 29 лютого. Для Java 28 лютого невисокосного року вісімнадцять їм *ще не* виповнилося, вони стануть повнолітніми першого березня. Чи так само вважає закон, залежить від країни. Бібліотека дає визначення, а відповідальність за нього лишається вам.

`ChronoUnit` і його товариш `Period` детальніше розглянемо за один урок.

> [!TIP]
> Метод `age` приймає `today` параметром. Саме тому ми змогли перевірити його на двох сусідніх днях. Якби всередині стояло `LocalDate.now()`, перевірити межу вдалося б раз на рік.

:::quiz
Для чого з переліченого `LocalDateTime` — хибний вибір?
- [ ] Розклад уроків у школі
- [ ] Час на афіші концерту
- [x] Момент, коли сервер отримав платіж від користувача з іншої країни
- [ ] Нагадування «щовечора о 21:00 за моїм годинником»
! `LocalDateTime` не знає, у якому поясі він записаний, тож не вказує на конкретну мить: 19:00 у Києві й у Токіо — різні моменти. Для платежу потрібна точка на осі часу, тобто `Instant`. Решта прикладів справді про місцевий годинник.
:::

:::exercise Графік платежів
Кредит сплачують щомісяця того числа, коли його взяли. Якщо такого числа в місяці немає, платять останнього дня місяця. Якщо дата випала на суботу чи неділю, платіж переносять на найближчий понеділок **після** неї.

Напишіть метод `schedule(LocalDate start, int count)`, який друкує `count` платежів, починаючи з місяця *після* `start`. Формат рядка: номер, крапка, пробіл, дата, пробіл, день тижня, як його друкує `getDayOfWeek()`. Наприклад, `1. 2026-03-02 MONDAY`.

@hint Кожну дату рахуйте від `start`: `start.plusMonths(i)`. Останній день місяця бібліотека підставить сама.
@hint `date.with(TemporalAdjusters.next(DayOfWeek.MONDAY))` дає найближчий понеділок після дати.
@hint Перенесена дата не повинна впливати на наступний місяць.

```java starter
import java.time.*;
import java.time.temporal.TemporalAdjusters;

public class Main {
    static void schedule(LocalDate start, int count) {
        for (int i = 1; i <= count; i++) {
            LocalDate date = start;   // TODO
            System.out.println(i + ". " + date
                    + " " + date.getDayOfWeek());
        }
    }

    public static void main(String[] args) {
        schedule(LocalDate.of(2026, 1, 31), 5);
    }
}
```
```java solution
import java.time.*;
import java.time.temporal.TemporalAdjusters;

public class Main {
    static void schedule(LocalDate start, int count) {
        for (int i = 1; i <= count; i++) {
            LocalDate date = start.plusMonths(i);
            DayOfWeek day = date.getDayOfWeek();
            if (day == DayOfWeek.SATURDAY || day == DayOfWeek.SUNDAY) {
                date = date.with(
                        TemporalAdjusters.next(DayOfWeek.MONDAY));
            }
            System.out.println(i + ". " + date
                    + " " + date.getDayOfWeek());
        }
    }

    public static void main(String[] args) {
        schedule(LocalDate.of(2026, 1, 31), 5);
    }
}
```
```output
1. 2026-03-02 MONDAY
2. 2026-03-31 TUESDAY
3. 2026-04-30 THURSDAY
4. 2026-06-01 MONDAY
5. 2026-06-30 TUESDAY
```
:::

## Підсумок

- Старі `Date` і `Calendar` змінні й нумерують місяці з нуля. Беріть `java.time`.
- `LocalDate`, `LocalTime` та `LocalDateTime` описують покази годинника на стіні, без указівки, де та стіна.
- Усі ці об'єкти незмінні: `plusDays` повертає новий, і результат треба зберегти.
- `plusMonths` притискає неіснуючий день до кінця місяця, тому серію дат рахуйте від початкової.
- Складні правила («перший понеділок») виражає `with` з `TemporalAdjusters`, а вік — `ChronoUnit.YEARS.between`.

Досі ми вдавали, що годинник на планеті один. Настав час додати решту: з'ясуємо, чому раз на рік о третій ночі зникає ціла година і чому в базу даних не можна писати «19:00».
