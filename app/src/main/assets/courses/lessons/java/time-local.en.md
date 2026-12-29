# LocalDate, LocalTime, LocalDateTime

Try to predict what date this line describes:

```java
new Date(124, 1, 29)
```

The 29th of January in the year 124? No, it is the **29th of February 2024**. The year here is counted from 1900, months are numbered from zero, and days, for some reason, from one. The class `java.util.Date` appeared in the very first version of Java, in 1996, and it inherited this trio of rules from the C language.

Soon afterwards `Calendar` was added, which was supposed to fix everything. Its months also start from zero, the object is mutable, and a method you gave a date to read could move it without your noticing. And the formatting class, `SimpleDateFormat`, corrupted data if two threads used it at the same time. For years programmers were rescued by a third-party library, Joda-Time. In the end its author, Stephen Colebourne, helped to design a replacement in Java itself. That is how the package `java.time` appeared in Java 8, and it is what we will use. You will meet the old classes only in other people's code.

## First, a question: which time do we mean

The main idea of `java.time` is that "time" is not one notion but several, and each has a type of its own.

- A birthday is a **date** without a time of day. `LocalDate`.
- An alarm at 7:30 is a **time** without a date. `LocalTime`.
- "Concert on 5 May at 19:00" is a date **and** a time on a poster. `LocalDateTime`.
- "The moment the message was sent" is a point on the time axis, the same for the whole planet. That is `Instant`, and it is the subject of the next lesson.

The word *Local* means "as on the wall clock of some place, but we do not know where exactly the clock is hanging". The poster says "19:00", and that is enough for everyone who comes to that hall. But you cannot tell *how many seconds* are left until the concert from the poster alone: first you have to know the city.

## Creating them

The constructors are closed off; in their place there are `of` methods. The months are at last human:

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

The notation `2026-12-22` is the international standard ISO 8601: from the largest to the smallest, year, month, day. `toString` prints it and `parse` understands it. The letter `T` separates the date from the time. This format has a pleasant property: you can sort the strings alphabetically and get them in order of time.

`LocalDate.now()` gives the current date. It is almost absent from the examples in this lesson, because it would print something different every day. In your own programs too it is worth calling `now()` in one place and passing the date on as a parameter. A method "how many days until the holiday" that asks for today's date itself is impossible to test.

The library does not accept impossible dates:

```java run
String[] candidates = {"2024-02-29", "2023-02-29", "2024-04-31"};
for (String text : candidates) {
    try {
        System.out.println(LocalDate.parse(text) + " exists");
    } catch (DateTimeException e) {
        System.out.println(text + " does not exist");
    }
}
```
```output
2024-02-29 exists
2023-02-29 does not exist
2024-04-31 does not exist
```

In such a case the old `Calendar` would silently have turned 29 February 2023 into 1 March. The data is spoiled, and nobody ever finds out.

## Arithmetic

Dates can be added to and subtracted from, and here the first trap lies not in the library but in our habits:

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

The first `plusDays` changed nothing! All the classes of `java.time` are **immutable**, exactly like `String`: a method returns a new object, and the old one stays as it was. Forget to assign the result, and you have lost it. In return you can safely hand a date to any method or thread: nobody will move it.

The year rolled over by itself, which is convenient. `LocalTime` simply went round in a circle past midnight: it knows nothing of dates, so it cannot tell you "that is already tomorrow" either.

### Months come in different sizes

Adding 10 days is easy. But what is "plus a month"?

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

There is no 31 February, so the library takes the last valid day of the month. Sensible. But look at the second and third lines: "plus a month, plus a month" gave 28 March, while "plus two months" gave the 31st. The adjustment along the way swallowed three days, and you cannot get them back.

```text
31 Jan ──+1──► 28 Feb ──+1──► 28 Mar     days lost
31 Jan ─────────+2──────────► 31 Mar     all is well
```

Hence a practical rule for monthly payments: calculate each date **from the initial one**, not from the previous one. `start.plusMonths(i)`, not `date = date.plusMonths(1)`. Otherwise a customer who was charged on the 31st will move to the 28th for ever after February.

:::quiz
What will `LocalDate d = LocalDate.of(2026, 3, 31); d.minusMonths(1); System.out.println(d);` print?
- [ ] `2026-02-28`
- [ ] `2026-03-01`
- [x] `2026-03-31`
- [ ] An exception, because 31 February does not exist
! Nobody saved the result of `minusMonths`, and `d` itself is immutable. Had it been assigned, you would get `2026-02-28`: the library replaces an impossible day with the last day of the month, not with an exception.
:::

## Leap years

"Every fourth one" is not the whole truth. The Earth goes round the Sun in approximately 365.2422 days. If every fourth year were a leap year, the average one would last 365.25, and the calendar would drift from the seasons by a day every 128 years. So in 1582 the Gregorian reform added exceptions: years divisible by 100 are **not** leap years, except those divisible by 400.

```java run
for (int year : new int[] {1900, 2000, 2024, 2026, 2100}) {
    System.out.println(year + ": " + Year.isLeap(year)
            + ", days " + Year.of(year).length());
}
System.out.println(LocalDate.of(2024, 12, 31).getDayOfYear());
System.out.println(YearMonth.of(2024, 2).lengthOfMonth());
System.out.println(YearMonth.of(2026, 2).atEndOfMonth());
```
```output
1900: false, days 365
2000: true, days 366
2024: true, days 366
2026: false, days 365
2100: false, days 365
366
29
2026-02-28
```

We have seen two more useful types: `Year` and `YearMonth`. The latter is ideal for the expiry date of a bank card, where no day is given at all.

> [!DEEP]
> Inside, a `LocalDate` is a year, a month and a day. For arithmetic it converts them to an *epoch day*: how many days have passed since 1 January 1970 (`toEpochDay()`). Adding 10 days means adding 10 to an integer and converting back. The Gregorian rules apply to the whole of history here, even before 1582, when there was no such calendar yet. For the dates of ancient events `java.time` may disagree with historical sources.

## Comparison

Dates are compared with words, and that reads better than any operators:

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

The operator `<` does not work for objects, and `==` compares references, as it does for strings. For equality use `equals` or `isEqual`. For "no later than" a negation is handy: `!today.isAfter(deadline)`.

## The first Monday of the month

"A meeting every month, on the first Monday." "Salary on the last working day." You cannot express such rules by simple addition. There is a method `with`, which returns an *adjusted* date, and a set of ready-made adjusters, `TemporalAdjusters`:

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

`next` searches strictly *after* the date, while its sibling `nextOrSame` will settle for today as well. `TemporalAdjuster` is a functional interface, so you can write a rule of your own as a lambda and pass it to the same `with`. And `DayOfWeek` is an ordinary enum, so in a `switch` its values are written briefly, without the type name.

## How old are you

It looks like the simplest of problems: subtract year from year. But 2026 − 1991 = 35 is true only if this year's birthday has already passed. Naive programmers write unwieldy `if`s about months and days, and even more naive ones divide the number of days by 365. For someone aged 80 that gives an error of almost 20 days, because there have been about twenty leap years in their life.

There is a ready-made question: how many *full* years are there between two dates?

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

People born on 29 February are an interesting case. As far as Java is concerned, on 28 February of a non-leap year they have *not yet* turned eighteen; they come of age on the first of March. Whether the law thinks so too depends on the country. The library gives a definition, but the responsibility for it remains yours.

We will look at `ChronoUnit` and its companion `Period` in more detail in the lesson after next.

> [!TIP]
> The method `age` takes `today` as a parameter. That is precisely why we were able to test it on two neighbouring days. Had there been a `LocalDate.now()` inside, the boundary could be tested only once a year.

:::quiz
For which of these is `LocalDateTime` the wrong choice?
- [ ] A school timetable
- [ ] The time on a concert poster
- [x] The moment when a server received a payment from a user in another country
- [ ] A reminder "every evening at 21:00 by my clock"
! A `LocalDateTime` does not know which zone it was written down in, so it does not point to a particular moment: 19:00 in Kyiv and in Tokyo are different moments. A payment needs a point on the time axis, that is, an `Instant`. The other examples really are about the local clock.
:::

:::exercise A payment schedule
A loan is repaid every month on the day of the month on which it was taken out. If the month has no such day, the payment is made on the last day of the month. If the date falls on a Saturday or a Sunday, the payment is moved to the nearest Monday **after** it.

Write a method `schedule(LocalDate start, int count)` that prints `count` payments, beginning with the month *after* `start`. The format of a line: number, full stop, space, date, space, day of the week as printed by `getDayOfWeek()`. For example, `1. 2026-03-02 MONDAY`.

@hint Calculate each date from `start`: `start.plusMonths(i)`. The library will put in the last day of the month by itself.
@hint `date.with(TemporalAdjusters.next(DayOfWeek.MONDAY))` gives the nearest Monday after a date.
@hint A date that has been moved must not affect the following month.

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

## Summary

- The old `Date` and `Calendar` are mutable and number months from zero. Use `java.time`.
- `LocalDate`, `LocalTime` and `LocalDateTime` describe what a clock on a wall shows, without saying where that wall is.
- All these objects are immutable: `plusDays` returns a new one, and the result has to be saved.
- `plusMonths` pushes a non-existent day back to the end of the month, so calculate a series of dates from the initial one.
- Complex rules ("the first Monday") are expressed by `with` and `TemporalAdjusters`, and age by `ChronoUnit.YEARS.between`.

So far we have pretended that there is only one clock on the planet. It is time to add the rest: we will find out why once a year a whole hour disappears at three in the morning, and why you cannot write "19:00" into a database.
