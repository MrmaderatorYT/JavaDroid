# Project: a bank with concurrent transfers

A money transfer fits into two lines. Take away from one account, add to another. So why do banks keep whole departments to make sure those two lines work? Because anything can happen between them: another thread, an error, a lack of money, a power cut.

In this project we will write a small but honest bank. It will not let an account go below zero, will not lose a kopeck however many threads transfer money at once, and will be able to prove every figure with a journal. We will move in small steps. At two of them the program will break, and those are the most useful steps.

Let us agree on the rules, the **invariants**. They have to be true at all times:

1. a transfer neither creates nor destroys money: the total over all accounts does not change;
2. a balance is never negative;
3. a transfer either happened completely or did not happen at all;
4. the journal of operations explains every balance.

## Step 1. The words of our language

Before counting anything, let us name things. Money is not a `double`; we decided that back in the chapter on numbers, because 0.1 does not exist in it. We take whole kopecks. But a bare `long` is dangerous too: the compiler will let you mix up a sum with an account number, or hryvnias with kopecks. So we wrap it in a `record`.

An account can be active or frozen: that is an `enum`. There is a finite number of kinds of operation, each with its own data: that is a `sealed` interface with records. Refusals come in kinds as well, and the caller will want to tell them apart:

```java run
public class Main {
    record Money(long kopecks) implements Comparable<Money> {
        static Money uah(long hryvnias) {
            return new Money(Math.multiplyExact(hryvnias, 100L));
        }
        Money plus(Money other) {
            return new Money(Math.addExact(kopecks, other.kopecks));
        }
        Money minus(Money other) {
            return new Money(
                    Math.subtractExact(kopecks, other.kopecks));
        }
        boolean isPositive() { return kopecks > 0; }

        @Override
        public int compareTo(Money other) {
            return Long.compare(kopecks, other.kopecks);
        }
        @Override
        public String toString() {
            long k = Math.abs(kopecks % 100);
            return (kopecks < 0 ? "-" : "") + Math.abs(kopecks / 100)
                    + (k < 10 ? ".0" : ".") + k + " UAH";
        }
    }

    enum State { ACTIVE, FROZEN }

    sealed interface Entry {
        record Opened(int id, Money initial) implements Entry { }
        record Moved(int from, int to, Money sum) implements Entry { }
    }

    public static void main(String[] args) {
        Money salary = Money.uah(20_000);
        Money coffee = new Money(6_505);
        System.out.println(salary.minus(coffee));
        System.out.println(coffee.minus(salary));
        System.out.println(new Entry.Moved(1, 2, coffee));
        try {
            new Money(Long.MAX_VALUE).plus(new Money(1));
        } catch (ArithmeticException e) {
            System.out.println("too much money: " + e.getMessage());
        }
    }
}
```
```output
19934.95 UAH
-19934.95 UAH
Moved[from=1, to=2, sum=65.05 UAH]
too much money: long overflow
```

`addExact` is not decoration here. An ordinary `+` would, on overflow, turn a billionaire into a debtor, and silently at that.

`Money` allows a negative value, because the difference of two sums may well be negative. The ban on going below zero is a rule of the *account*, not of money, and that is where it should live.

## Step 2. A bank for one thread

Now accounts and transfers. We make the refusals our own exceptions with a common ancestor: whoever wants to can catch them all together, or each one separately.

```java
static class BankException extends RuntimeException {
    BankException(String message) { super(message); }
}
static class NoSuchAccount extends BankException {
    NoSuchAccount(int id) { super("no account " + id); }
}
static class NotEnoughMoney extends BankException {
    NotEnoughMoney(int id, Money has, Money needs) {
        super("account " + id + " has only " + has
                + ", needs " + needs);
    }
}
```

The message contains everything an investigation needs. And now the heart of the program. (To fit the example on a screen, money in it is a `long` in kopecks for now, and the exceptions are standard. `Money` and our own exceptions will return in the final version.)

```java run
import java.util.*;

public class Main {
    static class Account {
        final int id;
        long balance;
        Account(int id, long balance) {
            this.id = id;
            this.balance = balance;
        }
    }

    static class Bank {
        private final Map<Integer, Account> accounts = new HashMap<>();

        void open(int id, long balance) {
            if (accounts.putIfAbsent(id, new Account(id, balance))
                    != null) {
                throw new IllegalStateException("account " + id
                        + " already exists");
            }
        }
        private Account find(int id) {
            Account a = accounts.get(id);
            if (a == null) {
                throw new IllegalStateException("no account " + id);
            }
            return a;
        }
        void transfer(int fromId, int toId, long sum) {
            if (sum <= 0) {
                throw new IllegalArgumentException("sum of " + sum);
            }
            Account from = find(fromId);
            Account to = find(toId);
            if (from.balance < sum) {
                throw new IllegalStateException("not enough money");
            }
            from.balance -= sum;
            to.balance += sum;
        }
        long total() {
            return accounts.values().stream()
                    .mapToLong(a -> a.balance).sum();
        }
    }

    static void attempt(Bank bank, int from, int to, long sum) {
        try {
            bank.transfer(from, to, sum);
            System.out.println("transferred " + sum);
        } catch (RuntimeException e) {
            System.out.println("refused: " + e.getMessage());
        }
    }

    public static void main(String[] args) {
        Bank bank = new Bank();
        bank.open(1, 100_00);
        bank.open(2, 0);
        attempt(bank, 1, 2, 30_00);
        attempt(bank, 2, 1, 50_00);
        attempt(bank, 1, 7, 10_00);
        attempt(bank, 1, 2, -70_00);
        System.out.println("total " + bank.total());
    }
}
```
```output
transferred 3000
refused: not enough money
refused: no account 7
refused: sum of -7000
total 10000
```

Note the order in `transfer`. First *all* the checks, and only then the changes. If the search for account 7 stood after the subtraction, the money would vanish along with the exception. And the check for a negative sum closes an old swindler's hole: a transfer of minus seventy hryvnias is a theft from the recipient.

Four attempts, three refusals, the total has not changed. For a single-threaded world the bank is ready.

## Step 3. Opening the doors to a crowd

Now let four threads at once chase money around ten accounts. The bank's code is the same, only squeezed down to an array:

```java run jvm
import java.util.*;
import java.util.concurrent.*;

public class Main {
    static final long[] balance = new long[10];

    static void transfer(int from, int to, long sum) {
        if (balance[from] < sum) return;
        balance[from] -= sum;
        balance[to] += sum;
    }

    public static void main(String[] args) throws Exception {
        Arrays.fill(balance, 1_000_00);
        long before = Arrays.stream(balance).sum();

        var pool = Executors.newFixedThreadPool(4);
        for (int t = 0; t < 4; t++) {
            pool.submit(() -> {
                var random = ThreadLocalRandom.current();
                for (int i = 0; i < 500_000; i++) {
                    transfer(random.nextInt(10), random.nextInt(10),
                            random.nextLong(1, 100));
                }
            });
        }
        pool.shutdown();
        pool.awaitTermination(10, TimeUnit.SECONDS);

        long after = Arrays.stream(balance).sum();
        System.out.println("before     " + before);
        System.out.println("after      " + after);
        System.out.println("difference " + (after - before));
    }
}
```
```output any
before     1000000
after      1181907
difference 181907
```

The bank has printed money. Next time it might just as well lose some: `balance[to] += sum` means read, add and write, and two threads overwrite each other's work. It is the race condition we examined in detail. But here it reveals a second problem too. Even if every `+=` were atomic, somebody could take the same money between the check of the balance and the subtraction. What has to be protected is the *whole action*, from the check to the write.

:::quiz
A colleague suggests replacing `long balance` with an `AtomicLong` and leaving `transfer` as it is: check, `addAndGet(-sum)`, `addAndGet(sum)`. Which invariants are now at risk?
- [ ] None, `AtomicLong` solves both problems
- [ ] Only the total over all accounts after the threads have finished
- [x] A balance may go negative, and an outside observer will see an incomplete total
- [ ] Every invariant, because `addAndGet` is not atomic
! Individual additions no longer lose anything, so the total will add up at the end. But two threads can pass the "enough money" check together and withdraw twice. And whoever computes the total between the subtraction and the addition will come up short by the money in transit. Atomic actions do not add up to an atomic operation by themselves.
:::

## Step 4. A lock for every account, and a new misfortune

The simplest thing is one lock for the whole bank. That is correct, but a million customers will stand in one queue, although Olia is transferring to Ivan and Petro to Mariia, and they have no reason to get in each other's way. So we give each account a lock and take two: the sender's and the recipient's.

```java
from.lock.lock();
try {
    to.lock.lock();
    try { /* check and transfer */ }
    finally { to.lock.unlock(); }
} finally { from.lock.unlock(); }
```

No more money gets lost. But one day the bank will come to a standstill. Olia is transferring to Ivan at the very moment when Ivan is transferring to Olia:

```text
 thread A: 1 → 2         thread B: 2 → 1
 takes lock 1            takes lock 2
 waits for lock 2 ◀────▶ waits for lock 1
          both will wait forever
```

Let us reproduce this on purpose and ask the JVM for a diagnosis. A barrier will see to it that both threads have time to take their first lock, so the deadlock happens every time and not as luck would have it. We make the threads daemons, otherwise they would not let the program end:

```java run jvm
import java.lang.management.ManagementFactory;
import java.util.concurrent.*;
import java.util.concurrent.locks.*;

public class Main {
    static final Lock[] locks =
            { new ReentrantLock(), new ReentrantLock() };
    static final CyclicBarrier together = new CyclicBarrier(2);

    static void transfer(int from, int to) {
        locks[from].lock();
        try {
            together.await();           // both have taken one
            locks[to].lock();
            System.out.println("nobody gets here");
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    public static void main(String[] args) throws Exception {
        Thread.ofPlatform().daemon().start(() -> transfer(0, 1));
        Thread.ofPlatform().daemon().start(() -> transfer(1, 0));

        var threads = ManagementFactory.getThreadMXBean();
        for (int i = 0; i < 500; i++) {
            long[] stuck = threads.findDeadlockedThreads();
            if (stuck != null) {
                System.out.println("deadlock, threads: " + stuck.length);
                return;
            }
            Thread.sleep(20);
        }
        System.out.println("no deadlock found");
    }
}
```
```output
deadlock, threads: 2
```

One of the four conditions of a deadlock, the circular wait, is broken by a **single order**. Let every thread always take the lock of the account with the smaller number first, whichever way the money goes. Then a thread holding lock 2 never waits for lock 1, and there is nowhere for a circle to come from.

## Step 5. A journal that remembers everything

A balance of 5820 hryvnias explains nothing by itself. Real banks store *operations* first and foremost and treat the balance as their consequence. We too will add a record of every movement. The important word is *where*: inside the locks, together with the change. Record it after `unlock`, and somebody will see new balances without an explanation.

From the journal all balances can be computed anew, from zero. If the answer matches, the bank has proved its honesty:

```java
Map<Integer, Money> replay() {
    Map<Integer, Money> result = new TreeMap<>();
    for (Entry entry : journal) {
        switch (entry) {
            case Entry.Opened o -> result.put(o.id(), o.initial());
            case Entry.Moved m -> {
                result.merge(m.from(), m.sum(), Money::minus);
                result.merge(m.to(), m.sum(), Money::plus);
            }
        }
    }
    return result;
}
```

The `switch` here has no `default`, and that is deliberate. When a "commission" operation appears tomorrow, the compiler itself will bring you to this place.

The journal itself is a `ConcurrentLinkedQueue`: different pairs of accounts write to it at the same time, under different locks.

## Step 6. All together and under load

One last detail is `total()`. If you simply walk over the accounts while work is in progress, you may catch money in transit. A correct snapshot needs all the locks at once, and they must be taken in the same order, by number. In a `TreeMap` the accounts are already in order. And so that the map does not change while we walk over it, we set the list of accounts when the bank is created.

We will test it harshly. Four threads transfer at random, while an **auditor** keeps computing the total all this time and raises the alarm if it fails to add up even once.

```java run jvm
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.concurrent.locks.*;

public class Main {
    record Money(long kopecks) implements Comparable<Money> {
        static final Money ZERO = new Money(0);
        Money plus(Money o) {
            return new Money(Math.addExact(kopecks, o.kopecks));
        }
        Money minus(Money o) {
            return new Money(Math.subtractExact(kopecks, o.kopecks));
        }
        public int compareTo(Money o) {
            return Long.compare(kopecks, o.kopecks);
        }
        public String toString() { return kopecks + " kop."; }
    }

    enum State { ACTIVE, FROZEN }

    sealed interface Entry {
        record Opened(int id, Money initial) implements Entry { }
        record Moved(int from, int to, Money sum) implements Entry { }
    }

    static class BankException extends RuntimeException {
        BankException(String message) { super(message); }
    }
    static class NoSuchAccount extends BankException {
        NoSuchAccount(int id) { super("no account " + id); }
    }
    static class NotEnoughMoney extends BankException {
        NotEnoughMoney(int id, Money has, Money needs) {
            super("account " + id + " has only " + has
                    + ", needs " + needs);
        }
    }

    private static class Account {
        final int id;
        final Lock lock = new ReentrantLock();
        Money balance;                      // guarded by lock
        State state = State.ACTIVE;         // guarded by lock
        Account(int id, Money balance) {
            this.id = id;
            this.balance = balance;
        }
    }

    static class Bank {
        private final NavigableMap<Integer, Account> accounts;
        private final Queue<Entry> journal =
                new ConcurrentLinkedQueue<>();

        Bank(Map<Integer, Money> initial) {
            var map = new TreeMap<Integer, Account>();
            initial.forEach((id, money) -> {
                map.put(id, new Account(id, money));
                journal.add(new Entry.Opened(id, money));
            });
            accounts = Collections.unmodifiableNavigableMap(map);
        }

        private Account find(int id) {
            Account a = accounts.get(id);
            if (a == null) {
                throw new NoSuchAccount(id);
            }
            return a;
        }

        void transfer(int fromId, int toId, Money sum) {
            if (sum.compareTo(Money.ZERO) <= 0 || fromId == toId) {
                throw new BankException("pointless transfer");
            }
            Account from = find(fromId);
            Account to = find(toId);
            Account first = fromId < toId ? from : to;
            Account second = first == from ? to : from;

            first.lock.lock();
            try {
                second.lock.lock();
                try {
                    move(from, to, sum);
                } finally {
                    second.lock.unlock();
                }
            } finally {
                first.lock.unlock();
            }
        }

        /** Call only while holding both locks. */
        private void move(Account from, Account to, Money sum) {
            if (from.state == State.FROZEN
                    || to.state == State.FROZEN) {
                throw new BankException("account is frozen");
            }
            if (from.balance.compareTo(sum) < 0) {
                throw new NotEnoughMoney(from.id, from.balance, sum);
            }
            Money left = from.balance.minus(sum);
            Money right = to.balance.plus(sum);  // may throw
            from.balance = left;
            to.balance = right;
            journal.add(new Entry.Moved(from.id, to.id, sum));
        }

        void freeze(int id) {
            Account a = find(id);
            a.lock.lock();
            try {
                a.state = State.FROZEN;
            } finally {
                a.lock.unlock();
            }
        }

        /** A snapshot of all balances at one instant. */
        Map<Integer, Money> snapshot() {
            for (Account a : accounts.values()) a.lock.lock();
            try {
                Map<Integer, Money> result = new TreeMap<>();
                accounts.forEach((id, a) -> result.put(id, a.balance));
                return result;
            } finally {
                for (Account a : accounts.values()) a.lock.unlock();
            }
        }

        Money total() {
            return snapshot().values().stream()
                    .reduce(Money.ZERO, Money::plus);
        }

        Map<Integer, Money> replay() {
            Map<Integer, Money> result = new TreeMap<>();
            for (Entry entry : journal) {
                switch (entry) {
                    case Entry.Opened o ->
                            result.put(o.id(), o.initial());
                    case Entry.Moved m -> {
                        result.merge(m.from(), m.sum(), Money::minus);
                        result.merge(m.to(), m.sum(), Money::plus);
                    }
                }
            }
            return result;
        }
    }

    static void check(String what, boolean ok) {
        System.out.println((ok ? "[ok]   " : "[FAIL] ") + what);
    }

    public static void main(String[] args) throws Exception {
        Map<Integer, Money> initial = new TreeMap<>();
        for (int id = 1; id <= 10; id++) {
            initial.put(id, new Money(1_000_00));
        }
        Bank bank = new Bank(initial);
        Money before = bank.total();

        var pool = Executors.newFixedThreadPool(5);
        var running = new AtomicBoolean(true);
        Future<Integer> auditor = pool.submit(() -> {
            int wrong = 0;
            while (running.get()) {
                if (!bank.total().equals(before)) wrong++;
            }
            return wrong;
        });

        List<Future<Integer>> clerks = new ArrayList<>();
        for (int t = 0; t < 4; t++) {
            int seed = t;
            clerks.add(pool.submit(() -> {
                Random random = new Random(seed);
                int refused = 0;
                for (int i = 0; i < 10_000; i++) {
                    try {
                        bank.transfer(1 + random.nextInt(10),
                                1 + random.nextInt(10),
                                new Money(1 + random.nextInt(900_00)));
                    } catch (BankException e) {
                        refused++;
                    }
                }
                return refused;
            }));
        }
        int refused = 0;
        for (var clerk : clerks) refused += clerk.get();
        running.set(false);

        check("the auditor was never wrong", auditor.get() == 0);
        check("the total is the same", bank.total().equals(before));
        check("no negative balances", bank.snapshot().values()
                .stream().allMatch(m -> m.kopecks() >= 0));
        check("the journal explains the balances",
                bank.replay().equals(bank.snapshot()));
        check("there were both refusals and transfers",
                refused > 0 && refused < 40_000);

        bank.freeze(3);
        try {
            bank.transfer(1, 3, new Money(1));
        } catch (BankException e) {
            check("refused: " + e.getMessage(), true);
        }
        try {
            bank.transfer(1, 99, new Money(1));
        } catch (NoSuchAccount e) {
            check("refused: " + e.getMessage(), true);
        }
        pool.shutdown();
    }
}
```
```output
[ok]   the auditor was never wrong
[ok]   the total is the same
[ok]   no negative balances
[ok]   the journal explains the balances
[ok]   there were both refusals and transfers
[ok]   refused: account is frozen
[ok]   refused: no account 99
```

The program is long, but there is not a line in it that you would not understand. Let us walk through the places where it is easy to go wrong.

**`move` computes first and assigns afterwards.** If `to.balance.plus(sum)` threw an overflow exception after the money had already been withdrawn, invariant 3 would be broken. A calculation that may fail comes before the first change.

**The fields `balance` and `state` are not `volatile`.** They are read and written only under the account's lock, and a lock gives both mutual exclusion and visibility. The comment "guarded by lock" next to a field reminds the next reader of this agreement.

**Locks are taken before the `try`.** If `lock()` failed, there is nothing to release, and `unlock` in `finally` would throw an `IllegalMonitorStateException`.

> [!WARNING]
> There is a hidden assumption in `snapshot`: if something breaks off in the middle of the `lock()` loop, the locks already taken will stay locked. For `ReentrantLock.lock()` this is almost impossible, since it does not respond to interrupts. With `lockInterruptibly` or `tryLock` you would have to remember which locks have already been taken and release only those.

:::quiz
Why does `transfer` forbid `fromId == toId`, although a `ReentrantLock` lets you take the same lock twice?
- [ ] Otherwise the thread would block itself
- [x] `move` would compute `left` and `right` from the same balance, and the second write would create money out of thin air
- [ ] A `TreeMap` does not let you fetch the same account twice
- [ ] It is only needed to keep the journal pretty
! With a reentrant lock there would be no deadlock, but `from` and `to` are the same object. After `from.balance = left` the line `to.balance = right` would overwrite it with "initial plus sum". Transfer a hundred hryvnias to yourself and you are a hundred richer. Edge cases like this are what tests are there to catch.
:::

## What next

Our bank lives in memory and disappears together with the process. Here is what could be added.

- **Persistence.** The journal already contains the whole truth; all that remains is to write it to disk *before* the balances change. The project after the server will do exactly that.
- **Repeated requests.** A phone sent a transfer, the connection dropped, the phone sent it again. So that the money does not go twice, the client adds a unique key to the operation, and the bank remembers the keys it has carried out. We already built something like this in the chapter on error handling.
- **Databases.** In a real bank the row locks are taken by the database, and `BEGIN … COMMIT` gives "all or nothing". But the deadlocks there are the same, and ordering by account number saves you in the same way.

:::exercise Bank statement
A customer asks for a statement. Write `statement(int id, List<Entry> journal)`, which goes through the journal in order and for every operation that concerns the account `id` prints a line:

- opening: `opened: 10000`;
- money came in: `+3000 from 2, balance 13000`;
- money went out: `-500 to 3, balance 12500`.

Skip other people's operations. Print sums in kopecks, without formatting.

@hint Keep a variable `balance` and change it before printing the line.
@hint `when` conditions are handy in the `switch`: `case Moved m when m.from() == id -> …`.
@hint The compiler will demand a branch for the remaining `Moved`. An empty body `{ }` is a perfectly honest answer.

```java starter
import java.util.*;

public class Main {
    sealed interface Entry { }
    record Opened(int id, long initial) implements Entry { }
    record Moved(int from, int to, long sum) implements Entry { }

    static void statement(int id, List<Entry> journal) {
        // TODO
    }

    public static void main(String[] args) {
        List<Entry> journal = List.of(
                new Opened(1, 10_000), new Opened(2, 5_000),
                new Opened(3, 0), new Moved(2, 1, 3_000),
                new Moved(2, 3, 1_000), new Moved(1, 3, 500));
        for (int id = 1; id <= 3; id++) {
            System.out.println("account " + id);
            statement(id, journal);
        }
    }
}
```
```java solution
import java.util.*;

public class Main {
    sealed interface Entry { }
    record Opened(int id, long initial) implements Entry { }
    record Moved(int from, int to, long sum) implements Entry { }

    static void statement(int id, List<Entry> journal) {
        long balance = 0;
        for (Entry entry : journal) {
            switch (entry) {
                case Opened o when o.id() == id -> {
                    balance = o.initial();
                    System.out.println("opened: " + balance);
                }
                case Moved m when m.to() == id -> {
                    balance += m.sum();
                    System.out.println("+" + m.sum() + " from "
                            + m.from() + ", balance " + balance);
                }
                case Moved m when m.from() == id -> {
                    balance -= m.sum();
                    System.out.println("-" + m.sum() + " to "
                            + m.to() + ", balance " + balance);
                }
                case Opened o -> { }
                case Moved m -> { }
            }
        }
    }

    public static void main(String[] args) {
        List<Entry> journal = List.of(
                new Opened(1, 10_000), new Opened(2, 5_000),
                new Opened(3, 0), new Moved(2, 1, 3_000),
                new Moved(2, 3, 1_000), new Moved(1, 3, 500));
        for (int id = 1; id <= 3; id++) {
            System.out.println("account " + id);
            statement(id, journal);
        }
    }
}
```
```output
account 1
opened: 10000
+3000 from 2, balance 13000
-500 to 3, balance 12500
account 2
opened: 5000
-3000 to 1, balance 2000
-1000 to 3, balance 1000
account 3
opened: 0
+1000 from 2, balance 1000
+500 from 1, balance 1500
```
:::

:::exercise Payroll
A firm pays all its employees in one go: either everyone got their salary or nobody did. Complete `payAll(int from, Map<Integer, Long> salaries)`: if the account `from` has enough money for the whole sum, transfer each person their share and return `true`, otherwise change nothing and return `false`.

The method is called from many threads, and among other things two firms pay each other, so the locks of all participants have to be taken in order of number. The program checks the total and prints the results.

@hint Gather all the numbers, including `from`, into a `TreeSet<Integer>`: it will both sort them and remove duplicates.
@hint Take all the locks in a loop, and release them all in `finally`.
@hint The balance check has to come after the locks are taken, not before.

```java starter jvm
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.locks.*;

public class Main {
    static final int N = 6;
    static final long[] balance = new long[N];
    static final Lock[] locks = new Lock[N];

    static boolean payAll(int from, Map<Integer, Long> salaries) {
        return false;       // TODO
    }

    public static void main(String[] args) throws Exception {
        for (int i = 0; i < N; i++) locks[i] = new ReentrantLock();
        balance[0] = 1_000;
        balance[1] = 1_000;
        System.out.println(payAll(0, Map.of(2, 600L, 3, 500L)));
        System.out.println(Arrays.toString(balance));
        System.out.println(payAll(0, Map.of(2, 600L, 3, 400L)));
        System.out.println(Arrays.toString(balance));

        balance[0] = 1_000;
        var pool = Executors.newFixedThreadPool(2);
        for (int t = 0; t < 2; t++) {
            int me = t;
            pool.submit(() -> {
                for (int i = 0; i < 5_000; i++) {
                    payAll(me, Map.of(1 - me, 3L, 4, 1L));
                    payAll(4, Map.of(me, 1L));
                }
            });
        }
        pool.shutdown();
        System.out.println(pool.awaitTermination(
                10, TimeUnit.SECONDS));
        System.out.println(Arrays.stream(balance).sum());
    }
}
```
```java solution jvm
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.locks.*;

public class Main {
    static final int N = 6;
    static final long[] balance = new long[N];
    static final Lock[] locks = new Lock[N];

    static boolean payAll(int from, Map<Integer, Long> salaries) {
        var ids = new TreeSet<>(salaries.keySet());
        ids.add(from);
        for (int id : ids) locks[id].lock();
        try {
            long all = salaries.values().stream()
                    .mapToLong(Long::longValue).sum();
            if (balance[from] < all) return false;
            balance[from] -= all;
            salaries.forEach((id, sum) -> balance[id] += sum);
            return true;
        } finally {
            for (int id : ids) locks[id].unlock();
        }
    }

    public static void main(String[] args) throws Exception {
        for (int i = 0; i < N; i++) locks[i] = new ReentrantLock();
        balance[0] = 1_000;
        balance[1] = 1_000;
        System.out.println(payAll(0, Map.of(2, 600L, 3, 500L)));
        System.out.println(Arrays.toString(balance));
        System.out.println(payAll(0, Map.of(2, 600L, 3, 400L)));
        System.out.println(Arrays.toString(balance));

        balance[0] = 1_000;
        var pool = Executors.newFixedThreadPool(2);
        for (int t = 0; t < 2; t++) {
            int me = t;
            pool.submit(() -> {
                for (int i = 0; i < 5_000; i++) {
                    payAll(me, Map.of(1 - me, 3L, 4, 1L));
                    payAll(4, Map.of(me, 1L));
                }
            });
        }
        pool.shutdown();
        System.out.println(pool.awaitTermination(
                10, TimeUnit.SECONDS));
        System.out.println(Arrays.stream(balance).sum());
    }
}
```
```output
false
[1000, 1000, 0, 0, 0, 0]
true
[0, 1000, 600, 400, 0, 0]
true
3000
```
:::

## Summary

- The domain comes first: `record` for money and events, `enum` for states, `sealed` for a finite set of operations. Half the mistakes vanish at compile time.
- State the invariants in words before the first line of code. Later they will become tests.
- The action has to be protected as a whole: the check, the change and the journal entry under the same locks.
- Several locks are taken in one order, by everyone and always.
- A journal of operations lets you recompute the state from zero and prove that it is correct.

The bank exists, but customers cannot get through to it yet. The next project will open a door to the network: we will write an HTTP server.
