# CompletableFuture: chaining

A profile screen: load the user, use the user's number to load the orders, compute the total, show it. With `Future` it looks like this:

```java
Future<User> user = pool.submit(() -> loadUser(id));
User u = user.get();                        // the thread stands idle
Future<List<Order>> orders = pool.submit(() -> loadOrders(u));
show(total(orders.get()));                  // and stands idle again
```

Each `get()` is a thread that does nothing but take up room. A `Future` receipt is passive: you can come and collect on it, but you cannot say "when it is ready, do this".

The other well-known attempt is to pass a function to be called on completion (a callback). Threads no longer stand idle, but a hell of nesting appears instead:

```java
loadUser(id, user ->
    loadOrders(user, orders ->
        loadPrices(orders, prices ->
            show(total(orders, prices)),
            error -> showError(error)),
        error -> showError(error)),
    error -> showError(error));
```

The code creeps to the right, error handling is repeated at every level, and how to write "wait for both" is anyone's guess.

`CompletableFuture<T>` combines the best of both worlds. It is a receipt to which you can *attach a continuation*, and each attached continuation is itself a receipt. A chain reads from top to bottom, like an ordinary sequence of actions.

## The first chain

```java run jvm
import java.util.concurrent.CompletableFuture;

public class Main {
    static String download(String city) {
        pause(300);                         // pretend to be a network
        return city + ":-3";
    }

    static void pause(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    public static void main(String[] args) {
        CompletableFuture<Void> done = CompletableFuture
                .supplyAsync(() -> download("Lviv"))       // String
                .thenApply(text -> text.split(":")[1])      // String
                .thenApply(number -> Integer.parseInt(number))
                .thenApply(t -> t < 0 ? "frosty" : "warm")
                .thenAccept(word -> System.out.println("outside it is " + word));

        System.out.println("request sent, main is free");
        done.join();
    }
}
```
```output
request sent, main is free
outside it is frosty
```

`supplyAsync` starts a task in a pool and returns a `CompletableFuture` at once. Then come the transformations: each describes *what* to do with the result when it appears. Not a single line of the chain waits. Only the final `join()` does, and only because the program would otherwise end before the task.

There are three kinds of continuation, depending on whether they take a value and whether they return a new one:

| Method | Function | Result |
|---|---|---|
| `thenApply` | `T → U` | `CompletableFuture<U>` |
| `thenAccept` | `T → nothing` | `CompletableFuture<Void>` |
| `thenRun` | nothing → nothing | `CompletableFuture<Void>` |

If you remember `map` from streams and `Optional`, that is exactly what `thenApply` is, only the value is still on its way.

## When the next step is asynchronous too

The user has been loaded, and now we load that user's orders. The second step returns a `CompletableFuture` itself. With `thenApply` you get a nesting doll, a receipt for a receipt:

```java
CompletableFuture<CompletableFuture<List<String>>> nested =
        loadUser(7).thenApply(user -> loadOrders(user));
```

To unwrap it there is `thenCompose`, the sibling of `flatMap`:

```java run jvm
import java.util.List;
import java.util.concurrent.CompletableFuture;

public class Main {
    static CompletableFuture<String> loadUser(int id) {
        return CompletableFuture.supplyAsync(() -> "user-" + id);
    }

    static CompletableFuture<List<String>> loadOrders(String user) {
        return CompletableFuture.supplyAsync(
                () -> List.of(user + "/tea", user + "/coffee"));
    }

    public static void main(String[] args) {
        String report = loadUser(7)
                .thenCompose(user -> loadOrders(user))
                .thenApply(orders -> "orders: " + orders.size() + " " + orders)
                .join();
        System.out.println(report);
    }
}
```
```output
orders: 2 [user-7/tea, user-7/coffee]
```

> [!TIP]
> There is a single rule for choosing. If the function returns an ordinary value, use `thenApply`. If the function returns a `CompletableFuture`, use `thenCompose`. If a double `CompletableFuture<CompletableFuture<…>>` has appeared in a type, you picked the wrong method.

## Joining two branches

`thenCompose` links steps *in sequence*: the second depends on the first. When jobs are independent, they are started at the same time and merged through `thenCombine`:

```java run jvm
import java.util.concurrent.CompletableFuture;

public class Main {
    static CompletableFuture<Integer> ask(String shop, int price) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                Thread.sleep(150);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return price;
        });
    }

    public static void main(String[] args) {
        long start = System.nanoTime();
        CompletableFuture<Integer> tea = ask("tea", 80);
        CompletableFuture<Integer> cups = ask("cups", 240);
        int total = tea.thenCombine(cups, (a, b) -> a + b).join();
        long millis = (System.nanoTime() - start) / 1_000_000;

        System.out.println("total " + total + " hryvnias");
        System.out.println("about " + millis + " ms, not 300");
    }
}
```
```output any
total 320 hryvnias
about 156 ms, not 300
```

Both requests were already in flight by the time we reached `thenCombine`. Had we called `ask("cups", …)` inside a `thenCompose` of the first one, it would have come to three hundred.

```text
thenCompose:  ├── tea ──┤├── cups ──┤→ sum

thenCombine:  ├── tea ───┤
              ├── cups ──┤→ sum
```

:::quiz
You need to load an exchange rate and, independently of it, a list of goods, and then compute the prices in euros. Which combination is right?
- [ ] `loadRate().thenCompose(rate -> loadGoods())`
- [x] Start both and call `rate.thenCombine(goods, …)`
- [ ] `loadRate().thenApply(rate -> loadGoods())`
- [ ] `loadRate().thenRun(() -> loadGoods())`
! The jobs are independent, so they should run in parallel, and the result needs both values. In the `thenCompose` version the goods start loading only after the rate, and the rate itself gets lost. `thenApply` gives a nested receipt, and `thenRun` throws both results away.
:::

## Many at once: allOf and anyOf

For an arbitrary number there are the static methods `allOf` and `anyOf`. The first has an inconvenience that trips everybody up: it returns a `CompletableFuture<Void>`. It tells you *when* but not *what*. The results are taken from the receipts themselves, which by then are certainly ready:

```java run jvm
import java.util.List;
import java.util.concurrent.CompletableFuture;

public class Main {
    static CompletableFuture<Integer> length(String word) {
        return CompletableFuture.supplyAsync(() -> word.length());
    }

    static <T> CompletableFuture<List<T>> all(List<CompletableFuture<T>> parts) {
        return CompletableFuture
                .allOf(parts.toArray(new CompletableFuture[0]))
                .thenApply(nothing -> parts.stream()
                        .map(part -> part.join())   // ready, no waiting
                        .toList());
    }

    public static void main(String[] args) {
        List<CompletableFuture<Integer>> parts =
                List.of("queue", "latch", "thread").stream()
                        .map(word -> length(word))
                        .toList();
        System.out.println(all(parts).join());
    }
}
```
```output
[5, 5, 6]
```

The method `all` is worth keeping at hand: it turns a list of receipts into a receipt for a list, and it preserves the order.

> [!WARNING]
> The intermediate `toList()` is no accident here. Streams are lazy: if we wrote `.map(length).map(cf -> cf.join())` in a single pipeline, the first element would be started and waited for, and only then would the second be started. First start them all, that is, collect the list, and then wait.

`anyOf` completes together with the first of the ones it was given, successful or not. It returns a `CompletableFuture<Object>`, because the participants could have different types. The remaining tasks are not cancelled.

## Which thread runs it

A question to which not knowing the answer makes it easy to freeze the screen or bring down the common pool. The rules are these:

- `supplyAsync(f)` runs `f` in `ForkJoinPool.commonPool()` (on Java 21, if the machine has only one or two cores, in a new thread instead);
- `thenApply(f)` **without** `Async` runs `f` in the thread that *completed* the previous step. And if that is already complete, in the thread that is calling `thenApply` right now;
- `thenApplyAsync(f)` hands `f` to the common pool;
- `thenApplyAsync(f, executor)` hands it to your own pool.

The second rule is odd, so let us check it. We create an empty receipt and complete it by hand, with the method `complete`, from a separate thread:

```java run jvm
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class Main {
    static String me() {
        return Thread.currentThread().getName();
    }

    public static void main(String[] args) throws InterruptedException {
        CompletableFuture<String> parcel = new CompletableFuture<>();

        CompletableFuture<Void> before =
                parcel.thenAccept(x -> System.out.println("attached before: " + me()));

        Thread courier = new Thread(() -> parcel.complete("parcel"), "courier");
        courier.start();
        courier.join();
        before.join();

        parcel.thenAccept(x -> System.out.println("attached after:  " + me()));

        try (ExecutorService disk = Executors.newSingleThreadExecutor(
                task -> new Thread(task, "disk"))) {
            parcel.thenAcceptAsync(
                    x -> System.out.println("own pool:        " + me()), disk);
        }
    }
}
```
```output
attached before: courier
attached after:  main
own pool:        disk
```

The same line of code was run now by the courier, now by `main`, depending on who got there first. For small transformations it does not matter. For heavy ones it does: you may accidentally load the thread of a network library that was completing your receipt, or the UI thread.

> [!WARNING]
> The common pool has roughly as many threads as there are cores and is designed for computation. Network, disk and database work in a `supplyAsync(f)` without a second argument will quickly clog it. For blocking work always pass an executor of your own.

On Android the last step of a chain often has to touch the user interface. For that you pass the main thread's executor: `thenAcceptAsync(text -> view.setText(text), context.getMainExecutor())`.

> [!NOTE]
> The threads of the common pool are daemons. If `main` ends without waiting for the chain through `join()`, the program ends silently, and part of the work simply does not get done. If "nothing was printed", check this first.

:::quiz
The chain is `supplyAsync(download, ioPool).thenApply(parse)`. Where will `parse` run?
- [ ] Always in `ioPool`
- [ ] Always in the common pool
- [x] Usually in a thread of `ioPool`, but if the download has already finished, in the thread that builds the chain
- [ ] In a new separate thread
! A method without `Async` does not choose a new place. It is run by whoever completed the previous step, or, if the step is already complete, by whoever attaches the continuation. To make sure `parse` runs in a known place, write `thenApplyAsync(parse, cpuPool)`.
:::

## join or get

Both wait and return the result. `get()` is inherited from `Future`: it throws the checked `ExecutionException` and `InterruptedException`. `join()` throws the unchecked `CompletionException`, so it is convenient in lambdas, as in our method `all`. Another difference is that `join()` does not react to interruption.

But the most important rule concerns both: **do not call them inside a chain** on receipts that are not complete. To wait in a continuation is to block a pool thread, the very thing all this was started to avoid. The right place for `join()` is the outermost edge of the program: `main`, a test, a request handler.

> [!DEEP]
> Inside a `CompletableFuture` there are two fields: `result` and `stack`. The second is the top of a Treiber stack from the lesson on atomics, and it holds the attached continuations. Completion is one CAS that writes `result`, followed by a walk over the stack. As it is a stack, several continuations attached to *one* receipt may run in an order different from the one you wrote them in. If you need order, build a chain, not a "fan".

:::exercise A receipt from the shop
There are three ready-made asynchronous methods: `findUser(id)` returns a name, `discount(user)` a discount in per cent, `price(item)` the price of an item. Put together the method `receipt` without calling `join()` inside it on receipts that are not complete:

1. find the discount through the chain `findUser` → `discount`;
2. ask for the prices of all the items in parallel and add them up;
3. merge the two branches into the string `to pay N`, where N = sum minus sum × discount / 100 (integer division).

@hint The first branch: `findUser(id).thenCompose(user -> discount(user))`.
@hint The sum is easy to collect without `allOf`: start with `CompletableFuture.completedFuture(0)` and in a loop do `sum = sum.thenCombine(price(item), Integer::sum)`.
@hint At the end one more `thenCombine` merges the sum and the discount.

```java starter jvm
import java.util.List;
import java.util.concurrent.CompletableFuture;

public class Main {
    static CompletableFuture<String> findUser(int id) {
        return CompletableFuture.supplyAsync(() -> id == 1 ? "Olia" : "Guest");
    }

    static CompletableFuture<Integer> discount(String user) {
        return CompletableFuture.supplyAsync(() -> user.equals("Olia") ? 10 : 0);
    }

    static CompletableFuture<Integer> price(String item) {
        return CompletableFuture.supplyAsync(() -> item.length() * 100);
    }

    static CompletableFuture<String> receipt(int id, List<String> items) {
        // TODO
        return CompletableFuture.completedFuture("to pay ?");
    }

    public static void main(String[] args) {
        System.out.println(receipt(1, List.of("tea", "milk", "jam")).join());
        System.out.println(receipt(2, List.of("tea", "milk", "jam")).join());
        System.out.println(receipt(1, List.of()).join());
    }
}
```
```java solution jvm
import java.util.List;
import java.util.concurrent.CompletableFuture;

public class Main {
    static CompletableFuture<String> findUser(int id) {
        return CompletableFuture.supplyAsync(() -> id == 1 ? "Olia" : "Guest");
    }

    static CompletableFuture<Integer> discount(String user) {
        return CompletableFuture.supplyAsync(() -> user.equals("Olia") ? 10 : 0);
    }

    static CompletableFuture<Integer> price(String item) {
        return CompletableFuture.supplyAsync(() -> item.length() * 100);
    }

    static CompletableFuture<String> receipt(int id, List<String> items) {
        CompletableFuture<Integer> percent =
                findUser(id).thenCompose(user -> discount(user));

        CompletableFuture<Integer> sum = CompletableFuture.completedFuture(0);
        for (String item : items) {
            sum = sum.thenCombine(price(item), Integer::sum);
        }
        return sum.thenCombine(percent,
                (s, p) -> "to pay " + (s - s * p / 100));
    }

    public static void main(String[] args) {
        System.out.println(receipt(1, List.of("tea", "milk", "jam")).join());
        System.out.println(receipt(2, List.of("tea", "milk", "jam")).join());
        System.out.println(receipt(1, List.of()).join());
    }
}
```
```output
to pay 900
to pay 1000
to pay 0
```
:::

## Summary

- A `CompletableFuture` is a receipt to which continuations are attached. A chain blocks no thread.
- `thenApply` is for an ordinary function, `thenCompose` for a function that returns a receipt itself, `thenCombine` for two independent branches.
- `allOf` says only "all are ready"; we collect the results from the receipts themselves. First start them all, then wait.
- Without `Async` a continuation is run by whoever completed the previous step. For blocking work pass your own executor.
- `join()` belongs only at the edge of the program.

So far everything in our chains has succeeded. The network cannot manage that, so next we look at errors, timeouts and cancellation.
