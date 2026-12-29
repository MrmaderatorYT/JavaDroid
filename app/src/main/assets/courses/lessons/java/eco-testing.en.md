# Unit testing

Three friends had dinner for 100 hryvnias and want to split the bill. A one-line method, nowhere to go wrong:

```java run
public class Main {
    static int share(int kopecks, int people) {
        return kopecks / people;
    }

    public static void main(String[] args) {
        System.out.println(share(12_000, 3));
        System.out.println(share(10_000, 3));
    }
}
```
```output
4000
3333
```

You glanced at the output, nodded and moved on. Now multiply: 3333 · 3 = 9999. One kopeck has vanished. The program *printed* the bug right in front of you and you did not notice, because the computer did not know that you expected something else, and you did not check.

That is what is wrong with checking by "I'll run it and have a look". You have to keep the right answer in your head every time, look carefully, and do it after *every* change. People cannot do that. A machine can, if the expectation is written down as code. An exam written down as code like this is a **unit test**.

## Your first test, by hand

A test compares what came out with what should have come out, and makes a fuss if they differ. We know how to make a fuss: with an exception. A few lines, and we have a framework:

```java run
import java.util.*;

public class Main {
    static void test(String name, Runnable body) {
        try {
            body.run();
            System.out.println("[ok]   " + name);
        } catch (Throwable e) {
            System.out.println("[FAIL] " + name + ": "
                    + e.getMessage());
        }
    }

    static void assertEquals(Object expected, Object actual) {
        if (!Objects.equals(expected, actual)) {
            throw new AssertionError("expected " + expected
                    + ", got " + actual);
        }
    }

    // --- what we are testing ---
    static List<Integer> split(int kopecks, int people) {
        return Collections.nCopies(people, kopecks / people);
    }

    static int sum(List<Integer> parts) {
        return parts.stream().mapToInt(Integer::intValue).sum();
    }

    public static void main(String[] args) {
        test("divides evenly", () ->
                assertEquals(List.of(50, 50), split(100, 2)));
        test("no kopeck disappears", () ->
                assertEquals(10_000, sum(split(10_000, 3))));
    }
}
```
```output
[ok]   divides evenly
[FAIL] no kopeck disappears: expected 10000, got 9999
```

Now the machine makes the fuss. Let us fix the method: the spare kopecks go one each to the first people.

```java
static List<Integer> split(int kopecks, int people) {
    List<Integer> parts = new ArrayList<>();
    int extra = kopecks % people;
    for (int i = 0; i < people; i++) {
        parts.add(kopecks / people + (i < extra ? 1 : 0));
    }
    return parts;
}
```

Both tests turn green. More importantly, they stay with us. When somebody "simplifies" this method in half a year's time, the test will tell them something they could not have known. Tests are written less for today's code than for tomorrow's changes: they let you edit it without fear.

## JUnit: the same thing, only grown up

In real projects this part is played by **JUnit**. Here is our test in its language. The fragment does not run inside the lesson, because it needs the library, but in a Maven or Gradle project in JavaDroid it works: add the library to the dependencies and put the file into `src/test/java`.

```java
import org.junit.jupiter.api.*;
import static org.junit.jupiter.api.Assertions.*;

class BillTest {
    private Bill bill;

    @BeforeEach
    void setUp() {
        bill = new Bill(10_000);
    }

    @Test
    void sharesAddUpToTotal() {
        List<Integer> parts = bill.split(3);

        assertEquals(10_000, sum(parts));
    }

    @Test
    void rejectsZeroPeople() {
        assertThrows(IllegalArgumentException.class,
                () -> bill.split(0));
    }
}
```

Every method with `@Test` is a separate exam. The method with `@BeforeEach` runs before each of them. JUnit finds them by reflection, as in our project from the chapter on annotations, and for *every* method it creates a new `BillTest` object. That last part is deliberate: the fields of one test do not live on into another, and tests cannot come to depend on each other unnoticed.

> [!TIP]
> In `assertEquals` the **expected** value comes first and the actual one second. Mix them up and the test will still work, but its failure message will lie the wrong way round. For `double` there is a third argument, the tolerance: `assertEquals(0.3, 0.1 + 0.2, 1e-9)`. You know from the lessons on IEEE 754 why you cannot do without it.

### Three steps

A good test reads like a short story in three parts, often separated by blank lines. They are known as **AAA**:

1. *Arrange*: get the object and the data ready.
2. *Act*: do exactly one thing, the thing being tested.
3. *Assert*: compare the outcome with the expectation.

And the name of a test says *what* has to be true, not which method was called. Compare `testSplit2` and `sharesAddUpToTotal`. When one of them fails at five o'clock on a Friday evening, the second will explain the trouble without your having to open the file.

## Where bugs live

You cannot check every input: `split` has more than a billion billion of them. So which ones do you take? Bugs are not scattered evenly, they gather at the **boundaries**, where behaviour changes. For numbers these are 0, 1, −1, the largest and the smallest value. For collections: empty, with one element, with equal elements. For strings: empty, nothing but spaces, with emoji. For the condition `x > 18` they are the numbers 18 and 19, not 5 and 40.

When there are many cases and the check is the same, the test is made **parameterised**: the table in one place, the action in another.

```java
@ParameterizedTest
@CsvSource({
        "2023, false",
        "2024, true",
        "1900, false",
        "2000, true"
})
void knowsLeapYears(int year, boolean expected) {
    assertEquals(expected, Calendars.isLeap(year));
}
```

Each row runs as a separate test, and the report shows which one failed. This needs the artifact `junit-jupiter-params`, which `junit-jupiter` already includes.

:::quiz
The method `isAdult(int age)` should return `true` from the age of 18. Which set of checks is the most useful?
- [ ] 5, 10, 30, 50, 70
- [ ] 18, 19, 20, 21, 22
- [x] 17, 18, −1
- [ ] Every number from 0 to 120
! The most likely mistake is `>` instead of `>=`, and only the number 18 will catch it, while 17 checks the other side of the boundary. The case −1 forces you to decide what to do with a meaningless input. The first set would miss a mistake at the boundary, the second does not check a single `false`, and in the last one most checks add nothing, and it says nothing about negative numbers either.
:::

## Test first: TDD by example

There is an approach where the test is written *before* the code. It is called **TDD** (test-driven development), and its whole rhythm fits into three words: *red* (the test fails, because there is no code yet), *green* (the simplest code that makes it pass), *refactor* (tidy up while it stays green). Let us try it on a task that trips up quite a few apps: English ordinals, "1st, 2nd, 3rd, 4th".

Step one. The test: `1 → 1st`, `2 → 2nd`, `3 → 3rd`, `4 → 4th`. The simplest solution:

```java
static String ordinal(int n) {
    if (n == 1) return n + "st";
    if (n == 2) return n + "nd";
    if (n == 3) return n + "rd";
    return n + "th";
}
```

Green. We write the next test, one that ought to break it: `21 → 21st`. Red, because we get "21th". So what matters is not the number itself but its last digit. In the conditions we compare `n % 10` instead of `n`, and it is green. The next test: `11 → 11th`. Red: the last digit is 1, so we now get "11st". The numbers from 11 to 13 are an exception, and we add a line for them at the top. One more test: `111 → 111th`. Red again: "111st". So the exception concerns the last *two* digits, `n % 100`. And `121`? And `0`? Every question becomes a row in the table, and here is where they have brought us:

```java run
import java.util.*;

public class Main {
    static String ordinal(int n) {
        int tens = n % 100;
        int ones = n % 10;
        if (tens >= 11 && tens <= 13) return n + "th";
        if (ones == 1) return n + "st";
        if (ones == 2) return n + "nd";
        if (ones == 3) return n + "rd";
        return n + "th";
    }

    public static void main(String[] args) {
        List<String> expected = List.of(
                "1st", "2nd", "3rd", "4th",           // step 1
                "21st", "22nd",                       // step 2
                "11th", "12th",                       // step 3
                "111th", "121st", "0th");             // step 4
        int failed = 0;
        for (String line : expected) {
            int n = Integer.parseInt(line.replaceAll("\\D", ""));
            String actual = ordinal(n);
            if (!actual.equals(line)) {
                failed++;
                System.out.println(line + " <> " + actual);
            }
        }
        System.out.println("checks: " + expected.size()
                + ", failures: " + failed);
    }
}
```
```output
checks: 11, failures: 0
```

How is this better than writing it correctly straight away? Every time you saw the test *red*, so you know that it really checks something. A test that has never failed may turn out to be empty. And you stopped exactly when the questions ran out, no sooner and no later.

You do not have to write like this all your life. But in one case TDD always pays off: when a bug report has come in. First a test that reproduces the bug, then the fix. That bug will not come back.

## When the world gets in the way

A pure function is easy to test: give it the input, compare the output. But how do you test this?

```java
class Reminder {
    void check(Visit visit) {
        if (LocalDate.now().plusDays(1).equals(visit.date())) {
            new SmsGateway("sms.example").send(visit.phone(),
                    "See you tomorrow");
        }
    }
}
```

The test will work only on a certain day, and every time it will send a real message for real money. The reason is that the class *fetches* the time and the connection *itself*. The cure is simple: let them be *given* to it. For time, Java has a special type for this, `Clock`, and for the connection we will make an interface.

```java run
import java.time.*;
import java.util.*;

public class Main {
    record Visit(String phone, LocalDate date) { }

    interface Sms { void send(String phone, String text); }

    static class Reminder {
        private final Clock clock;
        private final Sms sms;
        Reminder(Clock clock, Sms sms) {
            this.clock = clock;
            this.sms = sms;
        }
        void check(Visit visit) {
            var tomorrow = LocalDate.now(clock).plusDays(1);
            if (tomorrow.equals(visit.date())) {
                sms.send(visit.phone(), "See you tomorrow");
            }
        }
    }

    public static void main(String[] args) {
        Clock clock = Clock.fixed(
                Instant.parse("2026-02-27T10:00:00Z"), ZoneOffset.UTC);
        List<String> sent = new ArrayList<>();
        var reminder = new Reminder(clock,
                (phone, text) -> sent.add(phone));

        reminder.check(new Visit("050-1", LocalDate.of(2026, 2, 27)));
        reminder.check(new Visit("050-2", LocalDate.of(2026, 2, 28)));
        reminder.check(new Visit("050-3", LocalDate.of(2026, 3, 1)));

        System.out.println("sent: " + sent);
        System.out.println(sent.equals(List.of("050-2")));
    }
}
```
```output
sent: [050-2]
true
```

The clock stands at 27 February forever, and the "connection" is a lambda that puts the numbers into a list. The test is lightning fast, free, and will give the same answer tomorrow.

Such stand-in objects are called **test doubles**, because they play the part of the real ones, like stunt doubles in a film:

- *stub*: answers with something preset, "the dollar rate is always 40";
- *fake*: a real but simplified implementation, a store in a `HashMap` instead of a database;
- *spy*: remembers what was done to it, like our list `sent`;
- *mock*: an object that was told in advance which calls to expect.

For the last kind there is the Mockito library: `Sms sms = mock(Sms.class)`, and then `verify(sms).send(eq("050-2"), any())`. It creates the implementation on the fly, much as dynamic proxies do. Do not get carried away. A test with five doubles no longer checks behaviour; it checks that you have rewritten the body of the method in other words.

### Flaky tests

A test that passes nine times out of ten is worse than none: the team gets used to rerunning it, and a real failure will also be put down to "it does that sometimes". Where does flakiness come from?

- **Time.** Cured with a `Clock`.
- **Randomness.** Pass a `Random` in from outside, and in the test create it with a fixed seed: `new Random(42)` always gives the same sequence.
- **Order.** `HashMap` and `HashSet` do not promise any, so compare sets or sort.
- **Threads.** A `Thread.sleep(100)` in the hope that it will be enough will one day not be enough. Wait for an event: `CountDownLatch`, or `Future.get` with a timeout.
- **Shared state.** A static field, a file or a port that two tests fight over.

:::quiz
A test checks that a shop applies its weekend discount. It passes on Saturday and fails on Monday. Which fix is right?
- [ ] Run the tests only at weekends
- [ ] Check in the test what day it is today and change the expectation
- [x] Pass a `Clock` to the shop and stop it on a Saturday in one test and on a Monday in another
- [ ] Rerun the test until it turns green
! A test must itself control everything the answer depends on. The second option will also give you green, but it repeats the shop's logic in the test and on any given day checks only one of the two behaviours. With two stopped clocks both are always checked.
:::

## What not to test

Every test is also code that has to be read and changed. So it is not worth:

- testing getters and other people's libraries: `ArrayList` has been tested without you;
- breaking `private` open to reach an internal method. Test it through a public one. If you cannot, it is probably a separate class asking to be let out;
- repeating the same formula in the expectation. `assertEquals(a * b / 100, percent(a, b))` will be wrong together with the code. Write a ready number, worked out on paper.

A separate word on **coverage**, the percentage of lines that were executed during the tests. Low coverage tells you where tests are certainly missing. High coverage tells you almost nothing, because executing a line and checking it are different things. A test with no `assert` at all gives coverage too.

> [!DEEP]
> There is a more honest measure of the quality of tests: break the code on purpose and see whether anyone notices. A tool changes `<` to `<=`, `+` to `-`, throws out a line, and runs the tests on each such **mutant**. A mutant that nobody caught shows you a specific hole. In Java this is what PIT does. In the exercise below you will do it by hand.

And one more thing: unit tests do not prove that the program works as a whole. Every screw may be flawless and the car still not move. So above them stands a smaller number of *integration* tests, where real parts are connected together, and very few end-to-end ones, where the program's buttons are pressed the way a user would press them. The higher the level, the slower and more fragile it gets, so unit tests make up the base.

:::exercise Mutant hunt
You are given a correct method for leap years and three broken versions. A year is a leap year if it is divisible by 4, except for those divisible by 100, but it is a leap year after all if it is divisible by 400.

Fill in the table `CASES` (year → expected answer) so that the correct version passes and every mutant is caught by at least one check. Do not change the rest of the code. Four rows in the table are enough.

@hint Look at what each mutant gets wrong and find a year on which it shows.
@hint The first mutant forgot about centuries, the second about the exception to the exception.
@hint The third considers only multiples of 400 to be leap years. The most ordinary leap year will give it away.

```java starter
import java.util.*;
import java.util.function.IntPredicate;

public class Main {
    static final Map<Integer, Boolean> CASES = Map.of(
            2023, false
            // TODO
    );

    static boolean passes(IntPredicate version) {
        return CASES.entrySet().stream().allMatch(c ->
                version.test(c.getKey()) == c.getValue());
    }

    public static void main(String[] args) {
        IntPredicate correct = y ->
                y % 4 == 0 && y % 100 != 0 || y % 400 == 0;
        List<IntPredicate> mutants = List.of(
                y -> y % 4 == 0,
                y -> y % 4 == 0 && y % 100 != 0,
                y -> y % 400 == 0);

        System.out.println("correct version: "
                + (passes(correct) ? "passed" : "ERROR IN THE TEST"));
        for (int i = 0; i < mutants.size(); i++) {
            System.out.println("mutant " + (i + 1) + ": "
                    + (passes(mutants.get(i)) ? "escaped" : "caught"));
        }
    }
}
```
```java solution
import java.util.*;
import java.util.function.IntPredicate;

public class Main {
    static final Map<Integer, Boolean> CASES = Map.of(
            2023, false,
            2024, true,
            1900, false,
            2000, true
    );

    static boolean passes(IntPredicate version) {
        return CASES.entrySet().stream().allMatch(c ->
                version.test(c.getKey()) == c.getValue());
    }

    public static void main(String[] args) {
        IntPredicate correct = y ->
                y % 4 == 0 && y % 100 != 0 || y % 400 == 0;
        List<IntPredicate> mutants = List.of(
                y -> y % 4 == 0,
                y -> y % 4 == 0 && y % 100 != 0,
                y -> y % 400 == 0);

        System.out.println("correct version: "
                + (passes(correct) ? "passed" : "ERROR IN THE TEST"));
        for (int i = 0; i < mutants.size(); i++) {
            System.out.println("mutant " + (i + 1) + ": "
                    + (passes(mutants.get(i)) ? "escaped" : "caught"));
        }
    }
}
```
```output
correct version: passed
mutant 1: caught
mutant 2: caught
mutant 3: caught
```
:::

## Summary

- A test is an expectation written down as code. Its value is that it checks itself after every change.
- Build a test from three parts: arrange, act, assert. The name says which rule has been broken.
- Bugs live at the boundaries, so aim there. Gather identical checks into a table.
- Pass time, randomness and external services into a class from outside, and they will be easy to replace in a test.
- High coverage does not mean good tests. Ask instead whether they would notice broken code.

Tests catch bugs before release. The ones that slip through anyway will have to be investigated by the traces they leave, and how to leave useful traces is the subject of the next lesson.
