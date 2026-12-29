# Instant, ZonedDateTime and time zones

A friend in Tokyo writes: "Let us talk tomorrow at 10:00." When should you wake up? You cannot say without asking: whose ten o'clock, your friend's or yours? And whose "tomorrow", if in Tokyo it begins six or seven hours earlier?

`LocalDateTime` from the previous lesson will not answer such a question: it stores only what a clock shows, without an address. This lesson is about combining a clock reading with a place to get an exact moment. And also about two nights a year when the clocks themselves stop being reliable.

## Instant: a point on the time axis

Let us start not with clocks but with an event. Lightning has struck. At that moment the clocks showed one thing in Kyiv and another in Tokyo, but the event is one. To name it without any zone, people agreed to count seconds from a common point, the **epoch**: 1 January 1970, 00:00:00 UTC. This type is called `Instant`:

```java run
Instant epoch = Instant.EPOCH;
Instant billion = Instant.ofEpochSecond(1_000_000_000);
Instant parsed = Instant.parse("2026-12-22T10:00:00Z");

System.out.println(epoch);
System.out.println(billion);
System.out.println(parsed.getEpochSecond());
System.out.println(epoch.minusSeconds(1));
System.out.println(billion.isBefore(parsed));
```
```output
1970-01-01T00:00:00Z
2001-09-09T01:46:40Z
1797933600
1969-12-31T23:59:59Z
true
```

**UTC** is Coordinated Universal Time, the zero mark from which the others are counted. The letter `Z` at the end means precisely "offset zero". `Instant` always prints itself in UTC, because it has no zone of its own: it is just a number of seconds and nanoseconds.

That makes `Instant` ideal for "when did this happen": logs, payments, messages. Two servers on different continents can compare their `Instant`s without any arrangements. But you cannot ask it "what time is it?" or "what day is it?": it has no such methods, and that is honest. The day depends on the place.

> [!NOTE]
> Many old systems kept the epoch seconds in a 32-bit integer. It will overflow on 19 January 2038 at 03:14:07 UTC, and the counter will jump to the year 1901. `Instant` keeps its seconds in a `long`, so there is nothing to worry about here. Somebody else's file or protocol with a 32-bit field is another matter.

## An offset and a zone are not the same

To turn a moment into a clock reading you have to know by how much the local time differs from UTC. That difference is called an **offset**: `+02:00`, `-05:00`, and in Nepal even `+05:45`. In Java it is `ZoneOffset`.

It might seem enough to remember that Kyiv is `+02:00`. But in summer it is `+03:00` there. And in the 1980s, when the city lived by Moscow time, it was different again. A **time zone** (`ZoneId`) is not a number but *a place with a history*: rules that say which offset was in force there at every moment. It is written as "Region/City": `Europe/Kyiv`, `Asia/Tokyo`, `America/New_York`.

```java run jvm
import java.time.*;

public class Main {
    public static void main(String[] args) {
        ZoneId kyiv = ZoneId.of("Europe/Kyiv");
        Instant winter = Instant.parse("2025-01-15T12:00:00Z");
        Instant summer = Instant.parse("2025-07-15T12:00:00Z");

        System.out.println(winter.atZone(kyiv));
        System.out.println(summer.atZone(kyiv));
        System.out.println(summer.atZone(ZoneId.of("Asia/Tokyo")));
        System.out.println(summer.atZone(ZoneId.of("Asia/Kathmandu")));
    }
}
```
```output
2025-01-15T14:00+02:00[Europe/Kyiv]
2025-07-15T15:00+03:00[Europe/Kyiv]
2025-07-15T21:00+09:00[Asia/Tokyo]
2025-07-15T17:45+05:45[Asia/Kathmandu]
```

`atZone` combines a moment with a place and gives a `ZonedDateTime`: a full date, time, offset and zone. The last three lines are **one and the same moment** shown on three walls. This is how everything fits together:

```text
               "what this moment looks like there"
   Instant     ─── atZone(zone) ───►┐
   (moment)    ◄── toInstant() ─────┤
                                    │ ZonedDateTime
LocalDateTime  ─── atZone(zone) ───►┤
  (reading)    ◄ toLocalDateTime() ─┘
               "this reading, in that very place"
```

> [!WARNING]
> Zone rules are changed by governments, sometimes at a few weeks' notice, so zones live in a database that has to be updated: tzdata. HotSpot has a copy of its own inside the JDK, and Android uses the system one. The name `Europe/Kyiv` was added to the database in August 2022, replacing `Europe/Kiev`. The old name remains as an alias and works everywhere, while the new one may throw a `ZoneRulesException` on a phone that has not been updated for a long time. That is why the examples that use it run on HotSpot here.

:::quiz
Why is it unwise to use `ZoneOffset.ofHours(2)` for a meeting in Kyiv scheduled for July?
- [ ] A `ZoneOffset` cannot be combined with a `LocalDateTime`
- [x] In summer `+03:00` is in force in Kyiv, and the moment will come out an hour later than it should
- [ ] Offsets are allowed only for UTC
- [ ] A `ZoneOffset` stores only hours, and the meeting may be at half past nine
! An offset is a fixed number, it knows nothing about summer time. 10:00 at `+02:00` is 08:00 UTC, while the real ten o'clock in Kyiv in summer is 07:00 UTC. `ZoneId.of("Europe/Kyiv")` will choose the right offset for the date by itself.
:::

## What time is it for a friend

Let us solve the problem of the call. We have a clock reading in Tokyo and need the reading in Kyiv:

```java run jvm
import java.time.*;

public class Main {
    public static void main(String[] args) {
        ZoneId tokyo = ZoneId.of("Asia/Tokyo");
        ZoneId kyiv = ZoneId.of("Europe/Kyiv");

        ZonedDateTime call = LocalDateTime.of(2025, 11, 20, 10, 0)
                .atZone(tokyo);
        ZonedDateTime mine = call.withZoneSameInstant(kyiv);
        ZonedDateTime wrong = call.withZoneSameLocal(kyiv);

        System.out.println(mine.toLocalDateTime());
        System.out.println(call.toInstant().equals(mine.toInstant()));
        System.out.println(call.equals(mine));
        System.out.println(call.toInstant().equals(wrong.toInstant()));
    }
}
```
```output
2025-11-20T03:00
true
false
false
```

Three in the morning. You will have to ask for another time.

`withZoneSameInstant` keeps the moment and changes the reading. `withZoneSameLocal` keeps the reading and changes the moment. The names are long, but hard to mix up. And one more subtlety: `equals` compares *everything*, including the zone, so `call.equals(mine)` gave `false` even though the moment is the same. To ask "is this the same moment?", compare `toInstant()` or call `call.isEqual(mine)`.

## The hour that never was

Now for the two nights promised. On Sunday, 30 March 2025, the Kyiv clock reached 02:59:59, and a second later it showed 04:00:00. The hour from three to four did not exist that night. What will Java do if you ask for 03:30?

```java run jvm
import java.time.*;

public class Main {
    public static void main(String[] args) {
        ZoneId kyiv = ZoneId.of("Europe/Kyiv");

        LocalDateTime alarm = LocalDateTime.of(2025, 3, 30, 3, 30);
        System.out.println(alarm.atZone(kyiv));

        ZonedDateTime before =
                LocalDateTime.of(2025, 3, 30, 2, 59).atZone(kyiv);
        System.out.println(before.plusMinutes(1));

        ZonedDateTime saturday =
                LocalDateTime.of(2025, 3, 29, 20, 0).atZone(kyiv);
        System.out.println(saturday.plusDays(1));
        System.out.println(saturday.plusHours(24));
    }
}
```
```output
2025-03-30T04:30+03:00[Europe/Kyiv]
2025-03-30T04:00+03:00[Europe/Kyiv]
2025-03-30T20:00+03:00[Europe/Kyiv]
2025-03-30T21:00+03:00[Europe/Kyiv]
```

```text
UTC     23:00   00:00   01:00   02:00   03:00
          │       │       │       │       │
Kyiv    01:00   02:00   04:00   05:00   06:00
                      ▲
                      └ 03:xx is skipped
```

Java moves a non-existent time forward by the length of the gap: 03:30 becomes 04:30. There is no exception, so the program will notice nothing until you compare the result with what was asked for yourself.

The last two lines show another important thing. "Tomorrow at the same hour" and "in 24 hours" are **different** requests! That Sunday lasted 23 hours. `plusDays` works with the calendar: it keeps the clock reading and looks for the right offset. `plusHours` works with the time axis: it counts real hours. An alarm clock needs the former, "medicine every 24 hours" the latter.

## The hour that happened twice

In autumn it is the other way round. On 26 October 2025 at 04:00 the clocks were put back to 03:00, and the stretch from three to four was lived through twice. "03:30" that night means two different moments:

```java run jvm
import java.time.*;

public class Main {
    public static void main(String[] args) {
        ZoneId kyiv = ZoneId.of("Europe/Kyiv");
        ZonedDateTime first =
                LocalDateTime.of(2025, 10, 26, 3, 30).atZone(kyiv);
        ZonedDateTime second = first.withLaterOffsetAtOverlap();

        System.out.println(first + " = " + first.toInstant());
        System.out.println(second + " = " + second.toInstant());
        System.out.println(first.plusHours(1).equals(second));
    }
}
```
```output
2025-10-26T03:30+03:00[Europe/Kyiv] = 2025-10-26T00:30:00Z
2025-10-26T03:30+02:00[Europe/Kyiv] = 2025-10-26T01:30:00Z
true
```

By default Java takes the **first** of the two, still on summer time. The second is available through `withLaterOffsetAtOverlap()`. Only the offset tells them apart. If your server logs local time without an offset, the entries from that hour will be jumbled together, and you will never be able to establish what came first.

Will it always be like this? Nobody knows. In July 2024 the Ukrainian parliament voted to abolish the changes, but the president did not sign the law, and in both 2025 and 2026 the clocks were changed as before. That is why the examples use dates that have already passed: governments do not change the past.

:::quiz
At what time will a "daily backup at 03:30", scheduled in local Kyiv time, run on the night of the spring change?
- [ ] It will never run, `atZone` will throw an exception
- [ ] At 03:30, the change does not affect a `LocalDateTime`
- [x] At 04:30 if the scheduler uses `atZone`; every tool decides this in its own way
- [ ] At 02:30, because Java steps back
! `atZone` moves a non-existent time forward by the length of the gap. Other schedulers may skip the run, and in autumn perform it twice. That is why technical jobs are scheduled in UTC, or the hours between two and four are avoided.
:::

## What to store

The rule you will hear most often is "store everything in UTC". It is right for the **past**. A payment has happened: that is a moment, so record an `Instant`, and convert it to local time only on the screen, in the zone of whoever is looking.

For the **future** this rule lets you down. A doctor has booked an appointment for 5 July next year at 10:00 in Kyiv. You dutifully converted it to UTC: 07:00Z. And in spring summer time was abolished. The program converts 07:00Z back and shows 09:00, and the patient arrives an hour early. The agreement was not about a moment but about *what the clock in Kyiv shows*. So that is what you should write down: a `LocalDateTime` and the name of the zone.

| What we record | With what |
|---|---|
| an event that has already happened | `Instant` |
| a meeting in the future | `LocalDateTime` + `ZoneId` |
| a birthday, a holiday | `LocalDate` |
| a daily reminder | `LocalTime` + the user's zone |
| exchange with other systems | `OffsetDateTime`: `2025-07-15T15:00+03:00` |

> [!TIP]
> The device's zone is given by `ZoneId.systemDefault()`, and methods like `LocalDate.now()` quietly use exactly that one. On a server this is a common trap: your computer is in Kyiv, the cloud is in UTC, and the report "for today" gives a different day. Write the zone explicitly: `LocalDate.now(ZoneId.of("Europe/Kyiv"))`.

## Clock: a clock you can stop

Code that depends on the current time is hard to test. How do you make sure that a coupon is no longer valid after midnight? Wait for midnight? For this there is the class `Clock`: a source of the current time that you pass around as an ordinary object. In the real program it is `Clock.systemUTC()`, and in a test it is a clock that stands still:

```java run
import java.time.*;

public class Main {
    static class Coupon {
        private final Instant expires;
        private final Clock clock;

        Coupon(Instant expires, Clock clock) {
            this.expires = expires;
            this.clock = clock;
        }

        boolean isActive() {
            return Instant.now(clock).isBefore(expires);
        }
    }

    public static void main(String[] args) {
        Instant midnight = Instant.parse("2027-01-01T00:00:00Z");
        Clock before = Clock.fixed(midnight.minusSeconds(1), ZoneOffset.UTC);
        Clock after = Clock.offset(before, Duration.ofSeconds(1));

        System.out.println(new Coupon(midnight, before).isActive());
        System.out.println(new Coupon(midnight, after).isActive());
        System.out.println(LocalDate.now(before));
        System.out.println(LocalDate.now(after));
    }
}
```
```output
true
false
2026-12-31
2027-01-01
```

Every `now` method in `java.time` has a version that takes a `Clock`. The technique is the same as with `Supplier`: instead of *taking* the time, the class receives something that *gives* it.

> [!DEEP]
> The Earth does not rotate quite evenly, so since 1972 a **leap second** has been inserted into UTC now and then: after 23:59:59 came 23:59:60. This was done 27 times, most recently at the end of 2016. It caused programs so much trouble that metrologists decided to give up the insertions by 2035. Java does not show them: on its scale a day always has exactly 86,400 seconds, and the extra second is spread little by little over the last minutes of the day. So `Instant` is not suitable for measuring intervals between events with astronomical precision, but for everything else it is the best solution.

:::exercise An airport board
A flight takes off at the local time of one city and lands in another. Write a method `arrival(LocalDateTime departure, String from, String to, int minutes)` that returns a string with the local time of arrival and, if necessary, a mark showing the change of date:

- landed on the same calendar day: `2025-06-10T14:20`;
- the arrival date is later than the departure date: `2025-06-11T05:00 (+1)`;
- earlier (it happens!): `2025-06-10T20:05 (-1)`.

The number in parentheses is the difference between the local dates in days, always with a sign.

@hint The order of steps: `departure.atZone(…)`, then `plusMinutes`, then `withZoneSameInstant`.
@hint The difference between the dates: `ChronoUnit.DAYS.between(departure.toLocalDate(), landing.toLocalDate())`.
@hint Add the plus sign yourself: `(days > 0 ? "+" : "") + days`.

```java starter
import java.time.*;
import java.time.temporal.ChronoUnit;

public class Main {
    static String arrival(LocalDateTime departure, String from,
                          String to, int minutes) {
        return departure.toString();   // TODO
    }

    public static void main(String[] args) {
        System.out.println(arrival(
                LocalDateTime.of(2025, 6, 10, 9, 0),
                "Europe/Warsaw", "Europe/London", 150));
        System.out.println(arrival(
                LocalDateTime.of(2025, 6, 10, 18, 0),
                "America/New_York", "Europe/Paris", 440));
        System.out.println(arrival(
                LocalDateTime.of(2025, 6, 11, 1, 0),
                "Asia/Tokyo", "America/Los_Angeles", 600));
    }
}
```
```java solution
import java.time.*;
import java.time.temporal.ChronoUnit;

public class Main {
    static String arrival(LocalDateTime departure, String from,
                          String to, int minutes) {
        LocalDateTime landing = departure.atZone(ZoneId.of(from))
                .plusMinutes(minutes)
                .withZoneSameInstant(ZoneId.of(to))
                .toLocalDateTime();
        long days = ChronoUnit.DAYS.between(
                departure.toLocalDate(), landing.toLocalDate());
        if (days == 0) return landing.toString();
        return landing + " (" + (days > 0 ? "+" : "") + days + ")";
    }

    public static void main(String[] args) {
        System.out.println(arrival(
                LocalDateTime.of(2025, 6, 10, 9, 0),
                "Europe/Warsaw", "Europe/London", 150));
        System.out.println(arrival(
                LocalDateTime.of(2025, 6, 10, 18, 0),
                "America/New_York", "Europe/Paris", 440));
        System.out.println(arrival(
                LocalDateTime.of(2025, 6, 11, 1, 0),
                "Asia/Tokyo", "America/Los_Angeles", 600));
    }
}
```
```output
2025-06-10T10:30
2025-06-11T07:20 (+1)
2025-06-10T19:00 (-1)
```
:::

## Summary

- An `Instant` is a moment, the same for the whole planet: seconds from the epoch of 1970.
- `ZoneOffset` is a plain number, while `ZoneId` is a place with a history of rules. For real cities use `ZoneId`.
- In spring part of the local time does not exist, in autumn part of it happens twice. Java decides silently: it shifts forward, or takes the first of the two.
- `plusDays` keeps the clock reading, `plusHours` counts real hours.
- Store the past as an `Instant`, and future arrangements as local time together with the zone.
- Get the current time through a `Clock`, and the code can be tested.

We have learned to name moments. What remains is to learn to measure the intervals between them, show them to people and read the dates people have written.
