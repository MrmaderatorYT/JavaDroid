# Project: an order state machine

An indignant customer writes to an online shop's support desk: "I cancelled my order, and it was delivered all the same." The developer looks into the database and sees an order that is cancelled, paid for and delivered *at the same time*. How is that possible? Easily, if you store the state like this:

```java
class Order {
    boolean paid;
    boolean shipped;
    boolean delivered;
    boolean cancelled;
}
```

Four flags give 2⁴ = 16 combinations. Five or six of them make sense. The rest are errors just waiting for their moment: delivered but not paid for; cancelled and shipped. Nothing in the program prevents them from arising.

In this project we will build an order that *cannot* end up in an impossible state. The tool we will use is older than Java: it is the **finite-state machine**.

## Warm-up: a traffic light

A finite-state machine consists of three things: a list of states, the current state and the transition rules. The simplest one, familiar to everybody, hangs above a crossroads:

```text
      ┌──────────┐  30 s   ┌──────────┐
 ────►│   RED    ├────────►│  GREEN   │
      └──────────┘         └────┬─────┘
           ▲                    │ 25 s
           │     3 s       ┌────▼─────┐
           └───────────────┤  YELLOW  │
                           └──────────┘
```

The states are an enum, there is nothing to think about here. The transition rule is a method that returns the next state for each state:

```java run
public class Main {
    enum Light {
        RED(30), GREEN(25), YELLOW(3);

        final int seconds;
        Light(int seconds) { this.seconds = seconds; }

        Light next() {
            return switch (this) {
                case RED -> GREEN;
                case GREEN -> YELLOW;
                case YELLOW -> RED;
            };
        }
    }

    public static void main(String[] args) {
        Light light = Light.RED;
        int time = 0;
        for (int i = 0; i < 5; i++) {
            System.out.println(time + " s: " + light);
            time += light.seconds;
            light = light.next();
        }
    }
}
```
```output
0 s: RED
30 s: GREEN
55 s: YELLOW
58 s: RED
88 s: GREEN
```

The traffic light cannot be red and green at once: the variable `light` holds exactly one constant. An impossible state cannot even be *written down*. That is the main idea, and the rest of the lesson develops it.

:::quiz
Why is the traffic light's transition written with a `switch` rather than as `values()[(ordinal() + 1) % 3]`?
- [ ] `ordinal()` cannot be called inside an enum
- [ ] The version with `ordinal()` would be noticeably slower
- [x] The declaration order would become a hidden rule: rearrange the constants and you break the crossroads
- [ ] The remainder operator does not work with enums
! Both versions give the same result until somebody changes the order. Suppose someone sorts the colours alphabetically: then red will be followed by yellow. In the `switch` the rule is written explicitly, and rearranging the constants does not affect it.
:::

## Step 1. Draw the transitions

An order is more complicated: it does not move by itself but reacts to *events*, and there may be several ways out of one state. Before writing any code, let us draw everything on paper. This is not a formality: most disputes with the client are settled over this very drawing.

```text
          PAY            SHIP            DELIVER
 ┌─────┐      ┌──────┐       ┌─────────┐       ┌───────────┐
 │ NEW ├─────►│ PAID ├──────►│ SHIPPED ├──────►│ DELIVERED │
 └──┬──┘      └──┬───┘       └─────────┘       └───────────┘
    │ CANCEL     │ CANCEL
    │            ▼
    │      ┌───────────┐
    └─────►│ CANCELLED │
           └───────────┘
```

The rectangles are states, the arrows are events. Two things are visible at once. You can cancel an order that is new or paid for, but not one already on its way: there is no `CANCEL` arrow from `SHIPPED`. And no arrows at all lead out of `DELIVERED` and `CANCELLED`. Such states are called **final**.

## Step 2. First attempt: neighbours in the constructor

We know how to pass parameters to constants. So let each state know where you can go from it:

```java compile-fail
enum Status {
    NEW(PAID, CANCELLED),
    PAID(SHIPPED, CANCELLED),
    SHIPPED(DELIVERED),
    DELIVERED,
    CANCELLED;

    private final Status[] next;
    Status(Status... next) { this.next = next; }
}
```

It looks wonderful, but the compiler replies `illegal forward reference`. The constants are created from top to bottom, and while `NEW` is being built, the object `PAID` does not exist yet. Rearranging them is useless: if the machine had a cycle, like the traffic light, no order would help.

So the rules have to be described *after* all the constants have been created. A method with a `switch` will do: it runs later, when all the states are already in place.

```java run
import java.util.EnumSet;
import java.util.Set;

public class Main {
    enum Status {
        NEW, PAID, SHIPPED, DELIVERED, CANCELLED;

        Set<Status> allowed() {
            return switch (this) {
                case NEW -> EnumSet.of(PAID, CANCELLED);
                case PAID -> EnumSet.of(SHIPPED, CANCELLED);
                case SHIPPED -> EnumSet.of(DELIVERED);
                case DELIVERED, CANCELLED -> EnumSet.noneOf(Status.class);
            };
        }

        boolean isFinal() { return allowed().isEmpty(); }
    }

    public static void main(String[] args) {
        for (Status status : Status.values()) {
            System.out.println(status + " -> " + status.allowed()
                    + (status.isFinal() ? " final" : ""));
        }
    }
}
```
```output
NEW -> [PAID, CANCELLED]
PAID -> [SHIPPED, CANCELLED]
SHIPPED -> [DELIVERED]
DELIVERED -> [] final
CANCELLED -> [] final
```

The drawing has turned into code almost word for word. And when a sixth state appears, the `switch` will not compile until you decide where to go from it.

## Step 3. Events

So far we know *where* we can go, but not *why*. The warehouse does not say "move to SHIPPED", it says "we have shipped it". The difference is not only in the words. If outside code assigns the new state itself, then it is that code that decides what happens, and the rules spread all over the program again. Let an event come from outside, and let the state make the decision.

Let us describe the events with a second enum, and the rules with a method `on`: "you are in this state, this has happened, who are you now?".

```java
enum Event { PAY, SHIP, DELIVER, CANCEL }

Status on(Event event) {
    return switch (this) {
        case NEW -> switch (event) {
            case PAY -> PAID;
            case CANCEL -> CANCELLED;
            default -> throw refuse(event);
        };
        case PAID -> switch (event) {
            case SHIP -> SHIPPED;
            case CANCEL -> CANCELLED;
            default -> throw refuse(event);
        };
        // ...
    };
}
```

Nested `switch`es work, but they are already hard to read. What we really have here is a *table*: a row is a state, a column is an event, and the cell holds the new state.

| | PAY | SHIP | DELIVER | CANCEL |
|---|---|---|---|---|
| NEW | PAID | — | — | CANCELLED |
| PAID | — | SHIPPED | — | CANCELLED |
| SHIPPED | — | — | DELIVERED | — |
| DELIVERED | — | — | — | — |
| CANCELLED | — | — | — | — |

So let us write it down as data. Each state holds an `EnumMap` from event to next state, and we fill the table in a static block, when all the constants already exist. We know the trick from the lesson on parameters.

```java run
import java.util.Collections;
import java.util.EnumMap;
import java.util.Map;
import java.util.Set;

public class Main {
    enum Event { PAY, SHIP, DELIVER, CANCEL }

    enum Status {
        NEW, PAID, SHIPPED, DELIVERED, CANCELLED;

        private final Map<Event, Status> moves = new EnumMap<>(Event.class);

        static {
            NEW.moves.put(Event.PAY, PAID);
            NEW.moves.put(Event.CANCEL, CANCELLED);
            PAID.moves.put(Event.SHIP, SHIPPED);
            PAID.moves.put(Event.CANCEL, CANCELLED);
            SHIPPED.moves.put(Event.DELIVER, DELIVERED);
        }

        Set<Event> events() {
            return Collections.unmodifiableSet(moves.keySet());
        }

        Status on(Event event) {
            Status next = moves.get(event);
            if (next == null) {
                throw new IllegalStateException("in state " + this
                        + " the event " + event + " is impossible, allowed: "
                        + events());
            }
            return next;
        }
    }

    public static void main(String[] args) {
        System.out.println(Status.NEW.on(Event.PAY));
        try {
            Status.SHIPPED.on(Event.CANCEL);
        } catch (IllegalStateException e) {
            System.out.println(e.getMessage());
        }
    }
}
```
```output
PAID
in state SHIPPED the event CANCEL is impossible, allowed: [DELIVER]
```

The `events` method hands out the set through an unmodifiable wrapper. `keySet()` is not a copy but a window onto the dictionary itself, and a `remove` through it would erase the rule for the whole program.

Now the complaint from the start of the lesson is impossible. An attempt to cancel a shipped order will end in a clear refusal, not in corrupted data. Look closely at the text: it says *where* we are, *what* happened and *what would be possible*. Whoever reads the log at night needs nothing more.

> [!NOTE]
> We chose the exception `IllegalStateException`: it means "the method was called at an inappropriate moment". If the event came from a user who pressed the wrong button, a plain `false` or a message would be a better answer. An exception is for errors in the program. There is more about this choice in the chapter on exceptions.

:::quiz
Why is the field `moves` filled in a static block and not in the `Status` constructor?
- [ ] You cannot create an `EnumMap` in an enum's constructor
- [ ] An enum's constructor runs every time a constant is accessed
- [ ] The static block runs before the constructors
- [x] While the constructor is running the other constants have not been created yet, so there is no way to refer to them
! The dictionary can be created anywhere, and it is indeed created along with the object. But the value `PAID` for the dictionary of `NEW` will only appear later. The static block comes after the constants and runs when all of them exist.
:::

## Step 4. An order with a memory

The state is responsible only for the rules. The order itself is an ordinary class with a number, a current state and a history. We keep the history as records: a line of history is pure data that never changes.

```java run
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

public class Main {
    enum Event { PAY, SHIP, DELIVER, CANCEL }

    enum Status {
        NEW, PAID, SHIPPED, DELIVERED, CANCELLED;

        private final Map<Event, Status> moves = new EnumMap<>(Event.class);

        static {
            NEW.moves.put(Event.PAY, PAID);
            NEW.moves.put(Event.CANCEL, CANCELLED);
            PAID.moves.put(Event.SHIP, SHIPPED);
            PAID.moves.put(Event.CANCEL, CANCELLED);
            SHIPPED.moves.put(Event.DELIVER, DELIVERED);
        }

        Status on(Event event) {
            Status next = moves.get(event);
            if (next == null) {
                throw new IllegalStateException(this + ": " + event
                        + " is impossible, allowed: " + moves.keySet());
            }
            return next;
        }
    }

    record Step(Status from, Event event, Status to) {
        @Override
        public String toString() {
            return from + " --" + event + "--> " + to;
        }
    }

    static class Order {
        private final int number;
        private final List<Step> history = new ArrayList<>();
        private Status status = Status.NEW;

        Order(int number) { this.number = number; }

        void handle(Event event) {
            Status next = status.on(event);      // may refuse
            history.add(new Step(status, event, next));
            status = next;
        }

        Status status() { return status; }
        List<Step> history() { return List.copyOf(history); }
    }

    public static void main(String[] args) {
        Order order = new Order(17);
        order.handle(Event.PAY);
        order.handle(Event.SHIP);
        try {
            order.handle(Event.CANCEL);
        } catch (IllegalStateException e) {
            System.out.println("refused: " + e.getMessage());
        }
        order.handle(Event.DELIVER);

        System.out.println("No. " + order.number + " " + order.status());
        for (Step step : order.history()) System.out.println(step);
    }
}
```
```output
refused: SHIPPED: CANCEL is impossible, allowed: [DELIVER]
No. 17 DELIVERED
NEW --PAY--> PAID
PAID --SHIP--> SHIPPED
SHIPPED --DELIVER--> DELIVERED
```

In the `handle` method the order of the lines matters. First we ask the machine for permission, and if it refuses with an exception, we never get as far as the history and the `status` field. The order stays as it was. If the entry in the history came first, then after a refusal it would contain a transition that never happened.

There is no `setStatus` setter at all. The only way to change the state is to report an event. That is where the guarantee comes from, not from the programmers' discipline.

## Step 5. Check the machine itself

When the rules are written down as data, the program can examine them. There are two useful questions to ask any state machine: are all the states reachable from the initial one, and can you get to an end from every state? A forgotten arrow is a typical mistake, and it is easy to find: we start from `NEW` and follow every permitted path, marking what we have visited.

```java run
import java.util.EnumSet;
import java.util.Set;

public class Main {
    enum Status {
        NEW, PAID, PACKED, SHIPPED, DELIVERED, CANCELLED;

        Set<Status> allowed() {
            return switch (this) {
                case NEW -> EnumSet.of(PAID, CANCELLED);
                case PAID -> EnumSet.of(SHIPPED, CANCELLED);
                case PACKED -> EnumSet.of(SHIPPED);
                case SHIPPED -> EnumSet.of(DELIVERED);
                case DELIVERED, CANCELLED -> EnumSet.noneOf(Status.class);
            };
        }
    }

    static void visit(Status status, Set<Status> seen) {
        if (!seen.add(status)) return;       // been here already
        for (Status next : status.allowed()) visit(next, seen);
    }

    public static void main(String[] args) {
        Set<Status> reachable = EnumSet.noneOf(Status.class);
        visit(Status.NEW, reachable);
        System.out.println("reachable:   " + reachable);
        System.out.println("unreachable: " + EnumSet.complementOf(
                EnumSet.copyOf(reachable)));
    }
}
```
```output
reachable:   [NEW, PAID, SHIPPED, DELIVERED, CANCELLED]
unreachable: [PACKED]
```

Somebody added the state "packed", described the way out of it, but forgot the way in. The compiler is powerless here, since the `switch` is exhaustive. But a short check, which can be run together with the tests, finds the problem in an instant. The method `add` returns `false` if the element was already there; thanks to that, the recursion does not loop forever even on a machine with a cycle.

The second question is checked with the same method: call `visit` separately for each state and see whether at least one final state made it into `seen`. If not, you have found a dead end from which an order will never escape.

> [!DEEP]
> Finite-state machines are everywhere. A TCP connection goes through states such as `SYN_SENT` and `ESTABLISHED`, a thread in Java has its own enum `Thread.State`, a screen of an Android app has the lifecycle `CREATED`, `STARTED`, `RESUMED`. Regular expressions, too, grow out of automata theory. Whenever several `boolean`s describe a "stage" of something, look closer: most likely there is a state machine hiding there.

:::exercise Returning goods
The shop has allowed delivered goods to be returned. Extend the machine:

- a new event `RETURN` leads from `DELIVERED` to a new state `RETURNED`;
- a new event `REFUND` leads from `RETURNED` to a new state `REFUNDED`;
- besides, `REFUND` is now possible from a cancelled order, but *only if the order had been paid for*. For an order cancelled before payment there is nothing to refund.

The last rule depends on the past. The most honest solution is to distinguish two states: `CANCELLED` (cancelled before payment, final) and `CANCELLED_PAID` (cancelled after payment, from which `REFUND` leads to `REFUNDED`). So `CANCEL` from `PAID` must lead to `CANCELLED_PAID`.

The `run` method and the output format are ready: it prints the last state, or the state and the event that was refused.

@hint Add the constants to both enums, and the new arrows to the static block.
@hint Do not forget to *change* the existing arrow `PAID` + `CANCEL`, not just add new ones.

```java starter
import java.util.EnumMap;
import java.util.Map;

public class Main {
    enum Event { PAY, SHIP, DELIVER, CANCEL, RETURN, REFUND }

    enum Status {
        NEW, PAID, SHIPPED, DELIVERED, CANCELLED;   // TODO

        private final Map<Event, Status> moves = new EnumMap<>(Event.class);

        static {
            NEW.moves.put(Event.PAY, PAID);
            NEW.moves.put(Event.CANCEL, CANCELLED);
            PAID.moves.put(Event.SHIP, SHIPPED);
            PAID.moves.put(Event.CANCEL, CANCELLED);
            SHIPPED.moves.put(Event.DELIVER, DELIVERED);
            // TODO: new arrows
        }

        Status on(Event event) { return moves.get(event); }
    }

    static String run(Event... events) {
        Status status = Status.NEW;
        for (Event event : events) {
            Status next = status.on(event);
            if (next == null) return status + " rejected " + event;
            status = next;
        }
        return status.toString();
    }

    public static void main(String[] args) {
        System.out.println(run(Event.PAY, Event.SHIP, Event.DELIVER,
                Event.RETURN, Event.REFUND));
        System.out.println(run(Event.PAY, Event.CANCEL, Event.REFUND));
        System.out.println(run(Event.CANCEL, Event.REFUND));
        System.out.println(run(Event.PAY, Event.CANCEL));
        System.out.println(run(Event.PAY, Event.SHIP, Event.RETURN));
    }
}
```
```java solution
import java.util.EnumMap;
import java.util.Map;

public class Main {
    enum Event { PAY, SHIP, DELIVER, CANCEL, RETURN, REFUND }

    enum Status {
        NEW, PAID, SHIPPED, DELIVERED, RETURNED,
        CANCELLED, CANCELLED_PAID, REFUNDED;

        private final Map<Event, Status> moves = new EnumMap<>(Event.class);

        static {
            NEW.moves.put(Event.PAY, PAID);
            NEW.moves.put(Event.CANCEL, CANCELLED);
            PAID.moves.put(Event.SHIP, SHIPPED);
            PAID.moves.put(Event.CANCEL, CANCELLED_PAID);
            SHIPPED.moves.put(Event.DELIVER, DELIVERED);
            DELIVERED.moves.put(Event.RETURN, RETURNED);
            RETURNED.moves.put(Event.REFUND, REFUNDED);
            CANCELLED_PAID.moves.put(Event.REFUND, REFUNDED);
        }

        Status on(Event event) { return moves.get(event); }
    }

    static String run(Event... events) {
        Status status = Status.NEW;
        for (Event event : events) {
            Status next = status.on(event);
            if (next == null) return status + " rejected " + event;
            status = next;
        }
        return status.toString();
    }

    public static void main(String[] args) {
        System.out.println(run(Event.PAY, Event.SHIP, Event.DELIVER,
                Event.RETURN, Event.REFUND));
        System.out.println(run(Event.PAY, Event.CANCEL, Event.REFUND));
        System.out.println(run(Event.CANCEL, Event.REFUND));
        System.out.println(run(Event.PAY, Event.CANCEL));
        System.out.println(run(Event.PAY, Event.SHIP, Event.RETURN));
    }
}
```
```output
REFUNDED
REFUNDED
CANCELLED rejected REFUND
CANCELLED_PAID
SHIPPED rejected RETURN
```
:::

## Summary

- Several `boolean`s describing a stage in an object's life give rise to impossible combinations. A single enum state rules them out.
- A state machine is states, events and a transition table. First the drawing, then the code.
- Constants cannot refer to one another in the constructor; describe the transitions in a method, or in a static block with an `EnumMap`.
- Outside code reports an event, it does not assign a state. First the check, then the change and the entry in the history.
- Rules written down as data can be checked by a program: it can find unreachable states or dead ends.

The solution to the last exercise hints at a limitation of enums. The state `SHIPPED` could do with a parcel number, and `CANCELLED` with a reason, but the constants share one set of fields among them all. When each option needs *data of its own*, `sealed` and `record` take the stage together with patterns, and that is where the next chapter begins.
