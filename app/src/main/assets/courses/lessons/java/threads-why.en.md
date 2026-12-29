# Processes, threads and the scheduler

Look at your phone. Music is playing, a file is downloading in the background, the clock is ticking, you are scrolling through this lesson, and the screen responds to your finger without delay. The phone has, say, eight cores, while the programs and services running on it number several hundred. Each behaves as if the processor belonged to it alone. How do eight workers manage to serve hundreds of customers?

Until now almost all our programs did one thing at a time: line by line, from the beginning of `main` to the end. That is easy on the mind but wasteful for the machine. True, threads have already turned up in parallel streams and network servers, but we took them on trust. With this lesson a different world begins. Here several things happen at once, nobody promises you the order of events, and a program that worked a thousand times gives a different answer on the thousand and first. Before we create any threads, let us find out who runs them and how.

## Waiting or working

Let us start in the kitchen. You are cooking borscht, roasting meat and making a salad. While the water comes to the boil, you chop vegetables. There is one cook with two hands, yet the three dishes move forward *together*. This is **concurrency**: several jobs have been started and not yet finished, and you switch between them.

Now a friend arrives and takes the chopping board next to yours. You are slicing beetroot, your friend is slicing carrots, and it happens at literally the same instant. This is **parallelism**: several jobs are physically carried out at the same time, because there are several workers.

The difference is fundamental:

- concurrency is about the *structure* of a program: it is split into independent jobs;
- parallelism is about *execution*: the jobs are done simultaneously on different cores.

On a single core there is no parallelism, but there is concurrency, and it is very useful. The reverse holds too: if a program is one long chain of steps, no number of cores will help.

:::quiz
An app runs on a device with one core. It downloads a file from a slow network and draws an animation at the same time. What do we have here?
- [ ] Parallelism, because two things are happening at the same time
- [x] Concurrency without parallelism
- [ ] Neither: on one core the second job starts only after the first has finished
- [ ] Both concurrency and parallelism
! Both jobs have been started and not finished, so they are concurrent. But there is only one core, so the instructions run in turns. The animation does not have to wait for the download to finish: while the network is silent, the processor is free.
:::

## Process and thread

The operating system separates programs into **processes**. A process is a running program together with everything it owns: its own address space, open files, connections. Processes are divided by a wall. Address 1000 in one process and address 1000 in another are different places in physical memory, and you cannot simply peek at your neighbour. If one process crashes, the others will not notice.

A **thread** is a single line of execution inside a process. It has its own program counter ("which instruction am I on"), its own stack and its own registers. The heap, static fields and open files, on the other hand, are shared by all threads of the process:

```text
┌─────────────────── process (JVM) ────────────────────┐
│                                                      │
│   SHARED:  heap, static fields, classes, files       │
│                                                      │
│  ┌─ thread main ─┐ ┌─ thread 2 ────┐ ┌─ thread 3 ──┐ │
│  │ stack         │ │ stack         │ │ stack       │ │
│  │ program       │ │ program       │ │ program     │ │
│  │ counter       │ │ counter       │ │ counter     │ │
│  └───────────────┘ └───────────────┘ └─────────────┘ │
└──────────────────────────────────────────────────────┘
```

Remember the lesson on the stack and the heap. Local variables live in a frame, the frame lives on a stack, and every thread has a stack of its own. So you cannot see another thread's local variable. An object on the heap you can see, as long as you have a reference to it. Let us check. The second thread will write into an array that `main` created:

```java run jvm
public class Main {
    public static void main(String[] args) throws InterruptedException {
        int[] shared = {0};                       // an array on the heap

        Thread helper = new Thread(() -> {
            int local = 40;                       // the helper's stack
            shared[0] = local + 2;                // the shared heap
        });
        helper.start();
        helper.join();                            // wait until it finishes

        System.out.println("main sees " + shared[0]);
    }
}
```
```output
main sees 42
```

How exactly `start` and `join` work is the subject of the next lesson. What matters now is something else: the threads exchanged data without files, a network or copying. Both simply look at the same memory.

This is the greatest advantage of threads and at the same time the source of all their troubles. Shared memory is cheap and fast, but two people writing on the same whiteboard at once will sooner or later garble the text. The whole of the next chapter is devoted to that.

> [!NOTE]
> Modern browsers put tabs into separate processes precisely for the sake of the walls: a compromised page cannot bring down its neighbour or read its passwords. Android runs every app in its own process under a separate system user. The examples with threads in this course also run in a separate process, on the embedded HotSpot, so when they crash, the editor is not affected.

## The scheduler and the time slice

Back to the hundreds of programs on eight cores. Cores are handed out by a part of the operating system called the **scheduler**. It keeps a list of threads that are *ready* to work and seats them on cores in turn. Each gets a stretch of time, a **time slice** or quantum, usually a few milliseconds. The slice is over but the work is not? The thread is taken off and another one gets the core. To a human being, who cannot tell even twenty milliseconds apart, it all blends into simultaneity.

It matters that the scheduler is *preemptive*. It does not wait for a thread to give up its place, it interrupts it on a timer, anywhere, even in the middle of evaluating an expression. Your code never learns that it was paused.

To get a feel for the mechanics, let us model a single core with an ordinary queue. There are no real threads here, only a toy scheduler that hands out slices round-robin:

```java run
public class Main {
    record Task(String name, int left) {}

    public static void main(String[] args) {
        int quantum = 3;
        var ready = new java.util.ArrayDeque<Task>();
        ready.add(new Task("music", 4));
        ready.add(new Task("mail", 2));
        ready.add(new Task("video", 7));

        int clock = 0;
        while (!ready.isEmpty()) {
            Task task = ready.poll();
            int slice = Math.min(quantum, task.left());
            System.out.println(clock + ".." + (clock + slice)
                    + " ms  " + task.name());
            clock += slice;
            if (task.left() > slice) {            // not done: to the back
                ready.add(new Task(task.name(), task.left() - slice));
            }
        }
    }
}
```
```output
0..3 ms  music
3..5 ms  mail
5..8 ms  video
8..9 ms  music
9..12 ms  video
12..13 ms  video
```

Mail needed 2 ms and gave the core back before its slice ran out. Video worked in three pieces. Real schedulers are cleverer (they take into account priorities, efficiency and performance cores, how much a thread has already run), but this is the foundation.

And what does a thread do while it waits for an answer from the network? Nothing. It *leaves* the list of ready threads, and the scheduler forgets about it until the data arrives. A waiting thread uses no processor time. That is why hundreds of programs do not get in each other's way: almost all of them are asleep right now.

:::quiz
A process has 200 threads. 198 of them are waiting for data from the network, two are computing. The device has four cores. How many cores does this process occupy?
- [ ] All four, because there are more threads than cores
- [ ] One: a single process runs on a single core
- [x] Two
- [ ] It depends on the time slice: 200 threads share four cores equally
! The scheduler does not seat waiting threads on cores. Only two are working, each on its own core. Cores are handed out to threads, not to processes, so one process can well occupy several cores.
:::

## What a switch costs

Taking one thread off and seating another is called a **context switch**. The registers and the program counter have to be saved, someone else's loaded, and the kernel's bookkeeping updated. The direct cost is somewhere around a few microseconds.

The indirect cost can be higher. A processor core keeps recent data in fast cache memory. A new thread brings its own data and pushes out what was there. When the first thread comes back, its cache is "cold", and its first thousands of memory accesses will be slow. It is the same with you: answering a message takes half a minute, while remembering where you left off takes far longer.

Hence a practical rule. If the jobs *compute*, there is no point in running more threads than there are cores: they will only jostle each other. If the jobs *wait* (for the network, the disk, the user), there can be many more threads. The JVM will tell you how many cores your program has at its disposal:

```java run
int cores = Runtime.getRuntime().availableProcessors();
System.out.println("Cores available: " + cores);
```
```output any
Cores available: 8
```

Now let us look at what we gain on waiting. We do three "downloads" of 100 ms each, first one after another, then all at once:

```java run jvm
public class Main {
    static void download() {
        try {
            Thread.sleep(100);                    // as if waiting for a reply
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    public static void main(String[] args) throws InterruptedException {
        long start = System.nanoTime();
        for (int i = 0; i < 3; i++) download();
        System.out.println("in turn: " + millisSince(start) + " ms");

        start = System.nanoTime();
        Thread[] threads = new Thread[3];
        for (int i = 0; i < 3; i++) {
            threads[i] = new Thread(Main::download);
            threads[i].start();
        }
        for (Thread thread : threads) thread.join();
        System.out.println("at once: " + millisSince(start) + " ms");
    }

    static long millisSince(long start) {
        return (System.nanoTime() - start) / 1_000_000;
    }
}
```
```output any
in turn: 312 ms
at once: 104 ms
```

Three times faster, and the trick would have worked even on a single core. We did not compute any faster, we stopped waiting in turn.

## Why an app with a screen needs threads

There is one more reason, the most important one for Android. The whole interface is drawn by a single **main thread**, also called the UI thread. It spins in a loop: take an event (a touch, a timer, a request to draw), handle it, take the next one. At 60 frames per second there are about 16 ms for each frame.

What happens if a button handler downloads a file right there on the spot? The next event will wait. So will drawing. The screen freezes and the finger scrolls through emptiness. If an app fails to respond to a touch for about five seconds, Android shows an "Application Not Responding" (ANR) dialog. So the rule is short: *long jobs get off the main thread*. JavaDroid does this too, by the way: your code is compiled in the background, and the editor stays alive.

## Amdahl's law: why eight cores do not make it eight times faster

Two chopping boards in the kitchen speed up the chopping, but a second cook will not make the borscht boil any sooner. Part of the work always remains sequential. In 1967 Gene Amdahl showed that this part is exactly what sets the limit. Suppose a fraction `p` of the work can be divided among `n` cores and the remaining `1 - p` cannot. If the whole job took 1 on a single core, now we have:

```text
time     = (1 - p) + p / n

speedup  = 1 / ((1 - p) + p / n)
```

Let us work it out by hand for p = 0.9 and eight cores. The sequential 10% still takes 0.1. The remaining 0.9 is divided by 8 and becomes 0.1125. Together that is 0.2125, a speedup of 1 / 0.2125 ≈ 4.7. Ninety per cent of the work is parallel, there are eight cores, and the gain is less than five! Let us look at the wider picture:

```java run
double[] parts = {0.50, 0.90, 0.99};
int[] cores = {2, 8, 64, 1_000_000};

System.out.println("cores       50%    90%    99%");
for (int n : cores) {
    StringBuilder row = new StringBuilder(
            String.format(Locale.ROOT, "%-8d", n));
    for (double p : parts) {
        double speedup = 1 / ((1 - p) + p / n);
        row.append(String.format(Locale.ROOT, "%7.2f", speedup));
    }
    System.out.println(row);
}
```
```output
cores       50%    90%    99%
2          1.33   1.82   1.98
8          1.78   4.71   7.48
64         1.97   8.77  39.26
1000000    2.00  10.00  99.99
```

The last row shows the ceiling: `1 / (1 - p)`. A program in which half the work is sequential will not get more than twice as fast even on a million cores. So optimisation should begin with the question "what cannot be divided here?" rather than "how many threads shall I create?".

> [!DEEP]
> Amdahl's law assumes that the size of the problem is fixed. In 1988 John Gustafson observed that with a more powerful machine people usually take on a *larger* problem: a more accurate weather forecast, an image of higher resolution. The sequential part hardly grows, while the parallel part grows with the data, and the gain turns out far more optimistic. The laws do not contradict each other, they answer different questions: "how much faster will I get this job done?" and "how much more will I do in the same time?".

One more thing: the formula ignores the cost of creating threads, switching between them and coordinating them. In reality, past a certain number of threads the curve does not merely flatten, it begins to fall.

:::quiz
A report takes 100 seconds to prepare: 20 seconds go on reading one file (this cannot be divided) and 80 seconds on calculations that divide perfectly. How long will it take on four cores?
- [ ] 25 seconds
- [x] 40 seconds
- [ ] 20 seconds
- [ ] 45 seconds
! Reading still takes 20 seconds, and the calculations shrink to 80 / 4 = 20. Together that is 40, a speedup of 2.5 times. You would get 25 seconds if everything could be divided, and 20 is the unreachable limit for an infinite number of cores.
:::

:::exercise How many cores to buy?
A customer wants a program to run `target` times faster. We know what fraction of the work, `p`, can be divided among cores. Complete the method `coresNeeded`, which returns the smallest number of cores that gives a speedup of *at least* `target`. If that is impossible even with 1000 cores, the method returns `-1`.

`main` already prints the answers for four customers; you do not need to change it.

@hint The speedup is given by Amdahl's formula: `1 / ((1 - p) + p / n)`.
@hint Go through `n` from 1 to 1000 and return the first one that fits.

```java starter
public class Main {
    static int coresNeeded(double p, double target) {
        return 0;   // TODO
    }

    public static void main(String[] args) {
        System.out.println(coresNeeded(0.90, 3));
        System.out.println(coresNeeded(0.95, 9));
        System.out.println(coresNeeded(0.50, 3));
        System.out.println(coresNeeded(0.99, 30));
    }
}
```
```java solution
public class Main {
    static int coresNeeded(double p, double target) {
        for (int n = 1; n <= 1000; n++) {
            double speedup = 1 / ((1 - p) + p / n);
            if (speedup >= target) return n;
        }
        return -1;
    }

    public static void main(String[] args) {
        System.out.println(coresNeeded(0.90, 3));
        System.out.println(coresNeeded(0.95, 9));
        System.out.println(coresNeeded(0.50, 3));
        System.out.println(coresNeeded(0.99, 30));
    }
}
```
```output
4
16
-1
43
```
:::

## Summary

- Concurrency means several jobs in progress; parallelism means they are physically carried out at the same time.
- Processes are walled off from each other, while the threads of one process share a heap and have their own stacks.
- The scheduler hands out cores in time slices and can interrupt a thread anywhere. A waiting thread does not occupy a core.
- A context switch costs time and cache, so for computation you take about as many threads as there are cores, while for waiting you can have more.
- Amdahl's law: a sequential fraction of `1 - p` keeps the speedup below `1 / (1 - p)` times.

That is the theory; time to get to work. In the next lesson we create threads in three ways and walk into the best-known beginner's trap, where a "parallel" program obediently runs in a single thread.
