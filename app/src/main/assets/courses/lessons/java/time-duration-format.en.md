# Duration, Period and formatting

How long is a month? A child's question, and one that cannot be answered: from 28 to 31 days, depending on the month. And an hour? Exactly 3600 seconds, always. So stretches of time come in two different sorts: some are measured with a **stopwatch**, others with a **calendar**. Mix them up, and sooner or later you will sell a 30-day subscription instead of a monthly one, and somebody will write to support.

`java.time` has a type for each sort. We will begin with them, and then learn to show dates to people and read what people have typed in.

## Duration: the stopwatch

A `Duration` is an exact number of seconds and nanoseconds. It knows nothing about days of the week or months:

```java run
Duration film = Duration.ofMinutes(135);
Duration credits = Duration.ofSeconds(260);

System.out.println(film);
System.out.println(film.plus(credits));
System.out.println(film.toHours() + " h " + film.toMinutesPart() + " min");
System.out.println(film.compareTo(Duration.ofHours(2)) > 0);

Duration lesson = Duration.between(
        LocalTime.of(8, 30), LocalTime.of(9, 15));
System.out.println(lesson.toMinutes());
System.out.println(Duration.ofDays(1));
```
```output
PT2H15M
PT2H19M20S
2 h 15 min
true
45
PT24H
```

The notation `PT2H15M` is ISO 8601 too: `P` stands for *period*, `T` begins the time part, then come hours and minutes. You do not show it to people, but it is convenient in configuration files, because `Duration.parse("PT2H15M")` will read it back.

Notice two similar methods. `toMinutes()` converts the **whole** duration to minutes (135), while `toMinutesPart()` gives only what is left after the hours (15). They are easy to mix up, and then the film will last "2 h 135 min".

The last line shows some character: `ofDays(1)` was printed as `PT24H`. To `Duration` a day is exactly 24 hours, and it does not care that there are Sundays of 23 hours.

## Period: the calendar

A `Period` stores years, months and days separately, **without** converting them into one another:

```java run
Period trial = Period.ofMonths(1);
System.out.println(LocalDate.of(2026, 2, 10).plus(trial));
System.out.println(LocalDate.of(2026, 3, 10).plus(trial));

LocalDate independence = LocalDate.of(1991, 8, 24);
Period age = Period.between(independence, LocalDate.of(2026, 12, 22));
System.out.println(age);
System.out.println(age.getYears() + " years " + age.getMonths()
        + " months " + age.getDays() + " days");
System.out.println(Period.ofDays(30).equals(Period.ofMonths(1)));
```
```output
2026-03-10
2026-04-10
P35Y3M28D
35 years 3 months 28 days
false
```

The first "month" lasted 28 days, the second 31, and the `Period` is the same. It describes not a length but an **intention**: "the same day of the next month". That is why `Period` does not implement `Comparable`: which is longer, a month or 30 days? It depends on the month.

| | `Duration` | `Period` |
|---|---|---|
| Stores | seconds and nanoseconds | years, months, days |
| Example | `PT24H` | `P1M` |
| Is added to | `Instant`, `LocalTime`, `LocalDateTime` | `LocalDate`, `LocalDateTime` |
| Comparison | yes | no |
| What for | timeouts, the length of a call | subscriptions, age, a warranty |

If you take the wrong type, Java will tell you, but only at run time:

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

A `LocalDate` has no seconds, so there is nothing to count with. How many days are there between the dates, then?

## ChronoUnit: a single number

Here `Period.between` will let you down as well. Look:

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

`getDays()` returned 21, because the whole period is "3 months and 21 days". This is one of the most common mistakes with `java.time`: over short stretches within a month everything adds up, the test is green, and a month later the answer suddenly gets smaller.

When you need **one number in one unit**, ask `ChronoUnit`. It counts only full units, discards an incomplete month, and gives a negative number if the end comes before the start.

:::quiz
A test checked `Period.between(a, b).getDays()` for 1 and 20 March and got 19. What will the result be for 1 March and 5 May?
- [ ] 65, the full number of days
- [x] 4, only what is left after two full months
- [ ] 0, because the method counts only within a month
- [ ] An exception: the stretch is longer than a month
! The period is `P2M4D`, and `getDays()` returns only its day part. For 65 you need `ChronoUnit.DAYS.between(a, b)`.
:::

## Showing it to a person

The ISO format is excellent for machines, but in an app people expect "22.12.2026" or "22 December". For this there is `DateTimeFormatter` with a pattern of your own:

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
        DateTimeFormatter.ofPattern("H 'h' m 'min'", Locale.ROOT)));
System.out.println(t.toLocalDate()
        .format(DateTimeFormatter.BASIC_ISO_DATE));
```
```output
05.12.2026 09:07
5 грудня 2026
5 December 2026
9 h 7 min
20261205
```

The number of letters matters: `d` is the day without a zero, `dd` with a zero; `MM` is the month in digits, `MMMM` in words. Ordinary text goes into single quotes. And there is a most treacherous pair: `MM` is the month, `mm` is the minutes. The pattern `HH:MM` compiles, and at seven minutes past nine in December it will honestly show `09:12`.

The second argument, the **locale**, is responsible for the language. Without it the formatter takes the language of the device, and on a phone with a Ukrainian interface "December" becomes "грудня". For a person that is usually just what you want, so in that case people write `Locale.getDefault()`. For files and protocols, however, always give the locale, otherwise one program will write a date in a way another cannot read.

> [!NOTE]
> In some languages the month changes its form. In Ukrainian it is "5 грудня" (the fifth *of December*) but "грудень 2026" (*December* 2026). The library takes this into account: `MMMM` gives the form that fits after a number, and `LLLL` the standalone one, for the heading of a calendar. The names come from the CLDR database, shared by many systems, and abbreviations may differ slightly between its versions. So do not compare such strings with constants.

### The end-of-year trap

How does `YYYY` differ from `yyyy`? For most of the year, not at all:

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

We have got 30 December **2025** instead of 2024. The capital `Y` means the *week-based year*: the year to which the week belongs. Monday, 30 December 2024 lies in the week that contains 1 January 2025, so the week was assigned to the new year. For accounting reports "for the first week" that makes sense. For an ordinary date it is a bomb that goes off once a year, in the last days of December, when everyone is on holiday. Large companies have been hit by it too.

`DD` suffers from the same illness: the capital `D` is the day *of the year*, from 1 to 366. In January all is well, and after that the surprises begin.

> [!TIP]
> Instead of `yyyy` the documentation lets you write `uuuu`. The difference is that `y` is the "year of era", and it will show the year 5 BC simply as 5, while `u` gives −4. For modern dates they are the same, but in the strict parsing mode, which we are about to discuss, it is `uuuu` that you need.

:::quiz
In December, at 15:42, a program with the pattern `"YYYY-MM-dd HH:MM"` shows a strange time. Which two mistakes are there in the pattern?
- [ ] Instead of `HH` it should be `hh`
- [x] Instead of `YYYY` it should be `yyyy` or `uuuu`
- [ ] Instead of `dd` it should be `DD`
- [x] Instead of the last `MM` it should be `mm`
! `YYYY` is the week-based year, and it will betray you at the end of December. `MM` after the colon is the month, so instead of 15:42 you get 15:12. `HH` is correct: hours from 0 to 23, whereas `hh` runs from 1 to 12.
:::

## Reading what was typed in

The same formatter works in the opposite direction too. Whatever a person has typed should be met with suspicion:

```java run
DateTimeFormatter f =
        DateTimeFormatter.ofPattern("dd.MM.yyyy", Locale.ROOT);

for (String text : List.of("22.12.2026", "5.1.2027",
        "tomorrow", "32.01.2026", "31.02.2026")) {
    try {
        System.out.println(text + " -> " + LocalDate.parse(text, f));
    } catch (DateTimeParseException e) {
        System.out.println(text + " -> error at position "
                + e.getErrorIndex());
    }
}
```
```output
22.12.2026 -> 2026-12-22
5.1.2027 -> error at position 0
tomorrow -> error at position 0
32.01.2026 -> error at position 0
31.02.2026 -> 2026-02-28
```

Let us go through it. `5.1.2027` was not accepted, because `dd` demands exactly two digits; for freer input use `d.M.yyyy`, which understands `05.01.2027` too. The word "tomorrow" and the 32nd were rejected, as they should be. `DateTimeParseException` is an unchecked exception, so the compiler will not remind you of it, and you have to remember to catch it yourself.

But the last line! 31 February was accepted and silently replaced with the 28th. By default a formatter with a pattern of its own works in the "smart" mode, SMART: the day is within 1–31, and the rest we will adjust. For a registration form that is unacceptable. The strict mode is switched on separately, and it is the one that needs `uuuu`:

```java run
DateTimeFormatter strict = DateTimeFormatter
        .ofPattern("dd.MM.uuuu", Locale.ROOT)
        .withResolverStyle(ResolverStyle.STRICT);

System.out.println(LocalDate.parse("28.02.2026", strict));
try {
    LocalDate.parse("31.02.2026", strict);
} catch (DateTimeParseException e) {
    System.out.println("there is no such date");
}
```
```output
2026-02-28
there is no such date
```

(Why does `yyyy` not work? A year of era without the era itself is ambiguous, and the strict mode demands that it be named.) The standard parsing, `LocalDate.parse(text)` without a formatter, is strict from the start, which is why 29 February 2023 did not get through in the lesson on `LocalDate`.

> [!DEEP]
> A `DateTimeFormatter` is immutable and thread-safe, so you create it once and keep it in a `static final` field. Its predecessor `SimpleDateFormat` stored the intermediate state of parsing in the object itself. A shared static field with one on a server produced other people's dates in other people's orders, and only under load at that.

## What to measure speed with

Finally, a word about a stopwatch for code. There are two candidates, and the choice matters more than it seems.

`System.currentTimeMillis()` (and `Instant.now()`) is a **wall clock**. It answers the question of what time it is now. But it gets adjusted: the phone checks the time against the network, the user changes it by hand. If the clock was put back two seconds in the middle of a measurement, it will turn out that your code ran in minus two seconds.

`System.nanoTime()` is a **stopwatch**. Its number means nothing by itself: the count starts from an arbitrary point, often from when the device was switched on. In return it never runs backwards, and the difference between two readings is honest.

```java run
long start = System.nanoTime();
long sum = 0;
for (int i = 0; i < 3_000_000; i++) sum += i % 7;
Duration spent = Duration.ofNanos(System.nanoTime() - start);

System.out.println("sum " + sum);
System.out.println("took " + spent.toMillis() + " ms ("
        + spent + ")");
```
```output any
sum 8999994
took 6 ms (PT0.006214S)
```

So: "*when* did it happen" is `Instant.now()`, "*how long* did it take" is `nanoTime()`. Comparing `nanoTime` readings from different devices or from different runs of a program is meaningless. On Android there is one more subtlety: while the phone is in deep sleep `nanoTime` stops, so for long intervals people there use the system's `SystemClock.elapsedRealtime()`.

:::exercise A training diary
Each entry has the form `date start end`, for example `05.12.2026 07:40 08:25`. A training session may cross midnight: if the end is earlier than the start, it finished the next day.

The program has to print:

1. for each entry, `2026-12-05: 45 min`;
2. for a corrupted entry (an impossible date or time), `skipped: ` and the line itself;
3. at the end, `total: H h M min`, with the numbers in place of `H` and `M`.

Parse the date **strictly**: 31 November has to end up among the skipped ones.

@hint The date formatter: the pattern `dd.MM.uuuu` and `ResolverStyle.STRICT`. The time `07:40` is parsed by the ordinary `LocalTime.parse`.
@hint `Duration.between(from, to)` is negative for times across midnight: in that case add `plusDays(1)`.
@hint Keep the grand total in `Duration total = Duration.ZERO`, and do not forget to assign the result of `plus`.

```java starter
import java.time.*;
import java.time.format.*;
import java.util.*;

public class Main {
    static final DateTimeFormatter DATE = DateTimeFormatter
            .ofPattern("dd.MM.yyyy", Locale.ROOT);   // TODO: strictly

    public static void main(String[] args) {
        List<String> log = List.of(
                "05.12.2026 07:40 08:25",
                "31.11.2026 10:00 11:00",
                "12.12.2026 23:30 00:50");
        Duration total = Duration.ZERO;
        for (String line : log) {
            String[] parts = line.split(" ");
            // TODO: parse, calculate, print
        }
        System.out.println("total: " + total.toHours() + " h "
                + total.toMinutesPart() + " min");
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
                        + time.toMinutes() + " min");
            } catch (DateTimeParseException e) {
                System.out.println("skipped: " + line);
            }
        }
        System.out.println("total: " + total.toHours() + " h "
                + total.toMinutesPart() + " min");
    }
}
```
```output
2026-12-05: 45 min
skipped: 31.11.2026 10:00 11:00
2026-12-12: 80 min
total: 2 h 5 min
```
:::

## Summary

- `Duration` measures with a stopwatch, `Period` with a calendar. Timeouts are the former, subscriptions and age the latter.
- One number in one unit comes from `ChronoUnit.X.between`. `Period.getDays()` is only what is left after the months.
- `DateTimeFormatter` formats and parses. Give the locale explicitly, and keep the formatter in a constant.
- Watch the letters: `yyyy`, not `YYYY`; `mm` for minutes, `MM` for months.
- For dates typed in by people switch on `ResolverStyle.STRICT` with `uuuu`, otherwise 31 February becomes the 28th.
- Measure how long code takes with `nanoTime()`, and leave the wall clock for the question "when".

The chapter is finished, and with it our acquaintance with data that lives in memory. Next the program will go out into the world: we will open our first file and see that inside any file, picture or network connection flows the same thing: bytes.
