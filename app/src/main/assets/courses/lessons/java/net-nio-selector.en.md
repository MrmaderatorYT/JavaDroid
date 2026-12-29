# Non-blocking I/O: Selector

In 1999 the engineer Dan Kegel asked a question that became known as **C10k**: can one server hold ten thousand connections at the same time? The hardware was already up to it. What was missing was a way to write the programs.

Remember our server with sockets: one connection, one thread. Most of the time each thread does nothing, it stands at `read()` and waits for a person to write something. But even an idle operating system thread costs something: it is allotted a stack (usually up to a megabyte of addresses), the kernel keeps records of it, and switching between thousands of them eats up the processor. Ten thousand waiters, each standing by their own table and silently watching whether the guest has finished their drink.

One waiter who walks around the room and goes to wherever a hand has been raised would do better. This lesson is about that waiter.

## Reading that does not wait

The channels from the lesson on NIO have a mode that `Socket` lacks: **non-blocking**. In it `read` never waits. If there is no data, it returns zero:

```java run jvm
import java.net.*;
import java.nio.ByteBuffer;
import java.nio.channels.*;

public class Main {
    public static void main(String[] args) throws Exception {
        var address = new InetSocketAddress(
                InetAddress.getLoopbackAddress(), 0);
        try (ServerSocketChannel server =
                     ServerSocketChannel.open().bind(address);
             SocketChannel client =
                     SocketChannel.open(server.getLocalAddress());
             SocketChannel peer = server.accept()) {

            peer.configureBlocking(false);
            ByteBuffer buf = ByteBuffer.allocate(16);
            System.out.println("read = " + peer.read(buf));

            client.write(ByteBuffer.wrap(new byte[] {1, 2, 3}));
            int n;
            while ((n = peer.read(buf)) == 0) Thread.onSpinWait();
            System.out.println("read = " + n);

            client.shutdownOutput();
            while ((n = peer.read(buf)) == 0) Thread.onSpinWait();
            System.out.println("read = " + n);
        }
    }
}
```
```output
read = 0
read = 3
read = -1
```

Three answers with three different meanings: 0 is "nothing so far", a positive number is "here is some data", −1 is "there will be no more". In blocking mode we hardly ever met a zero, and now it will become a regular sight.

We could go round all ten thousand channels in a loop and ask each one. But the `while` loop in the example shows exactly why that is bad: it spins idly and burns 100% of the processor even when nobody is writing anything. We need somebody who will *tell us themselves* where a hand has been raised.

## Selector

The kernel knows which connections have received data, since it is the one receiving it. The system calls `epoll` (Linux, Android) and `kqueue` (macOS) let you ask: "here are a thousand connections, wake me up when at least one is ready, and tell me which". In Java this mechanism is called `Selector`:

```text
channel A ─┐
channel B ─┤   ┌──────────┐   select()   ┌─────────────┐
channel C ─┼──►│ Selector │ ───────────► │ ready: B, D │
channel D ─┤   └──────────┘  one thread  └─────────────┘
   ...    ─┘               waits for all
```

A channel is **registered** with a selector, and you say which event interests you:

- `OP_ACCEPT`: a new client has come (for a server channel);
- `OP_READ`: there is something to read, or the other side has closed;
- `OP_WRITE`: there is room in the socket buffer, you can write;
- `OP_CONNECT`: an outgoing connection has been completed.

Registration returns a `SelectionKey`, the link between the channel and the selector. You can attach any object to the key, an **attachment**. Usually it is the state of a particular conversation: a half-read buffer, the user's name.

## An echo on a single thread

Here is a complete server. It serves any number of clients with one thread. Read `loop` first, and then the rest:

```java run jvm
import java.io.IOException;
import java.net.*;
import java.nio.ByteBuffer;
import java.nio.channels.*;
import java.util.Iterator;

public class Main {
    static volatile boolean stopping;

    static void loop(Selector selector) throws IOException {
        while (!stopping) {
            selector.select();                  // sleep while it is quiet
            Iterator<SelectionKey> it =
                    selector.selectedKeys().iterator();
            while (it.hasNext()) {
                SelectionKey key = it.next();
                it.remove();                    // mandatory!
                if (!key.isValid()) continue;
                if (key.isAcceptable()) accept(key);
                else serve(key);
            }
        }
    }

    static void accept(SelectionKey key) throws IOException {
        SocketChannel client =
                ((ServerSocketChannel) key.channel()).accept();
        if (client == null) return;
        client.configureBlocking(false);
        client.register(key.selector(), SelectionKey.OP_READ,
                ByteBuffer.allocate(256));
    }

    static void serve(SelectionKey key) {
        SocketChannel channel = (SocketChannel) key.channel();
        ByteBuffer buf = (ByteBuffer) key.attachment();
        try {
            if (key.isReadable() && channel.read(buf) == -1) {
                channel.close();
                return;
            }
            buf.flip();
            channel.write(buf);                 // as much as fits
            boolean left = buf.hasRemaining();
            buf.compact();
            key.interestOps(left ? SelectionKey.OP_WRITE
                                 : SelectionKey.OP_READ);
        } catch (IOException e) {
            try { channel.close(); } catch (IOException ignored) { }
        }
    }

    public static void main(String[] args) throws Exception {
        Selector selector = Selector.open();
        ServerSocketChannel server = ServerSocketChannel.open()
                .bind(new InetSocketAddress(
                        InetAddress.getLoopbackAddress(), 0), 200);
        server.configureBlocking(false);
        server.register(selector, SelectionKey.OP_ACCEPT);
        Thread thread = new Thread(() -> {
            try {
                loop(selector);
            } catch (IOException e) {
                System.out.println("loop failure: " + e.getMessage());
            }
        });
        thread.start();

        Socket[] clients = new Socket[100];
        for (int i = 0; i < clients.length; i++) {
            clients[i] = new Socket(InetAddress.getLoopbackAddress(),
                    server.socket().getLocalPort());
            clients[i].setSoTimeout(5000);
        }
        for (int i = 0; i < clients.length; i++)
            clients[i].getOutputStream().write(i);
        int right = 0;
        for (int i = 0; i < clients.length; i++) {
            if (clients[i].getInputStream().read() == i) right++;
            clients[i].close();
        }
        System.out.println("clients " + clients.length
                + ", right answers " + right);

        stopping = true;
        selector.wakeup();                      // wake up and leave
        thread.join();
        selector.close();
        server.close();
    }
}
```
```output
clients 100, right answers 100
```

A hundred connections are open *at the same time*, and one thread looks after them all. The difference from the earlier servers is that reading and writing no longer dictate the order of actions. The program has become **event-driven**: not "read, then write" but "if this has happened, do that". Let us go through the places where mistakes are most common.

### it.remove()

The selector *adds* ready keys to the `selectedKeys` set but never removes them itself. Forget to delete a key, and on the next round you will see the old one again, although the event is long gone.

### Stopping

Closing the selector from another thread right in the middle of its work is tempting, but then the set of keys vanishes from under the loop's feet, and now and again it will crash with a `ConcurrentModificationException` or a `CancelledKeyException`. So we ask politely: raise the `stopping` flag, wake the sleeping `select()` with the method `wakeup()`, wait for the thread to leave by itself, and only then close. The word `volatile` guarantees that the other thread will see the change of the flag; why this is not guaranteed without it is explained in the chapter on synchronisation.

### The unwritten remainder

In non-blocking mode `channel.write(buf)` writes as much as fits into the socket buffer in the kernel. If the client reads slowly, that may be a part, or zero. Let us check what happens when the client does not read at all:

```java run jvm
import java.net.*;
import java.nio.ByteBuffer;
import java.nio.channels.*;

public class Main {
    public static void main(String[] args) throws Exception {
        try (ServerSocketChannel server = ServerSocketChannel.open()
                .bind(new InetSocketAddress(
                        InetAddress.getLoopbackAddress(), 0));
             SocketChannel lazy =
                     SocketChannel.open(server.getLocalAddress());
             SocketChannel peer = server.accept()) {
            peer.configureBlocking(false);
            ByteBuffer big = ByteBuffer.allocate(20_000_000);
            int n = peer.write(big);
            System.out.println("all written: " + (n == 20_000_000));
            System.out.println("some left:   " + big.hasRemaining());
        }
    }
}
```
```output
all written: false
some left:   true
```

The rest has to be kept and written once room becomes available. That is exactly what `OP_WRITE` reports. But this event must not be left on permanently: there is *nearly always* room in the buffer, so `select()` would return immediately, and we would be spinning idly again. That is why our server turns `OP_WRITE` on only when a tail is left, and goes back to `OP_READ` once it has been written.

Notice a pleasant side effect: until the tail has been written, the server reads nothing new from this client. Its buffer fills up, TCP slows the client down, and the server's memory does not grow. This is **backpressure**.

:::quiz
A server registered all its channels for `OP_READ | OP_WRITE` at once. It works correctly, but even without any client activity the processor is 100% busy. Why?
- [ ] `select()` checks every channel in a loop
- [x] A channel is nearly always ready for writing, so `select()` never falls asleep
- [ ] Two events on one channel contradict each other
- [ ] Somebody forgot to call `it.remove()`
! `OP_WRITE` means "there is room in the socket buffer", and there is room all the time as long as we are not sending anything. The event is turned on only when there is an unwritten remainder. Without `it.remove()` you get strange repeats too, but here the cause is more obvious and built into the registration itself.
:::

### No lingering

One thread for everybody means that a delay in one conversation stops **everybody**. No database queries, no reading of large files, no `Thread.sleep` and no heavy calculations inside the loop. Such work is given to a thread pool, and when the result is ready, it is returned to the loop and the selector is woken with the same `wakeup()`, which interrupts `select()` even if there are no events.

### State instead of a stack

Think about how to read a "length plus contents" frame here. In blocking code that is two lines: `readInt`, `readFully`. But here two of the four length bytes have arrived, and the thread has to go off to other clients. Where it was has to be *written down*: how much has been read, what we are waiting for. In blocking code the thread's stack kept all of this for free. Now it is your job, and this is precisely where NIO gets its reputation for being difficult.

For frames you already have a building block: the decoder from the lesson on protocols, which can be "fed" parts of any size. All you need to do is attach it to the key.

## And what about virtual threads

Java 21 brought a third answer to C10k. Remember `Thread.startVirtualThread` from the server with sockets? Such a thread is not tied to a system thread. When it stops at `read()`, the JVM takes it off the processor and registers the channel… with a selector of its own, on the same `epoll`. When the data arrives, the thread carries on from the same place. In other words, the event loop you have just written by hand is now run for you by the JVM, while the code stays simple and sequential.

| | A system thread per connection | Selector | Virtual threads |
|---|---|---|---|
| Code | simple | complex, state by hand | simple |
| Thousands of connections | expensive | yes | yes |
| Blocking calls | allowed | forbidden | allowed |
| Stack on an error | the full story | only the current event | the full story |
| Where available | everywhere | everywhere | JDK 21 and newer |

So for a new server on Java 21, take virtual threads. `Selector` remains inside libraries that squeeze out the maximum, and in places where there has to be exactly one thread.

> [!NOTE]
> Even if you never write a `Selector` yourself, you use one every day. This model underlies **Netty** (and on top of it a good many servers, databases and network libraries of the Java world), nginx, Redis and Node.js. When the Node documentation says "don't block the event loop", you now know exactly which loop it means and why.

:::quiz
A team is rewriting a server from `Selector` to virtual threads. What will really become simpler?
- [ ] There will be no more need for timeouts and handling of broken connections
- [x] The state of a conversation will live in local variables again, not in attached objects
- [ ] TCP messages will acquire boundaries, so no decoder is needed
- [ ] Each client will run on a processor core of its own
! A virtual thread keeps its stack while it waits, so "where I stopped" is remembered by the JVM itself again. The network has not changed, though: timeouts, breaks and framing remain. And there are as many cores as there were before.
:::

> [!DEEP]
> A channel reports *readiness*, not completion: "you can read", and the reading is done by you. There is another model as well: "here is a buffer, put the data there and call me when it is ready". In Java it is embodied by `AsynchronousSocketChannel` (NIO.2, since Java 7), and in the Linux kernel by the newer `io_uring`. It has not become widespread in Java application code: the code turns out even more tangled.

:::exercise Lines from fragments
Each connection sends lines ending in `\n`, but the selector hands them over in fragments and interleaved. Complete the method `onRead`: it adds a fragment to the unfinished line of *this* connection, and for every line that has been completed it prints `name: line`. Keep the state of each connection in its `Connection` object, as you would in an attachment. When `part` is `null`, the connection has been closed: if an unfinished tail is left, print `name: cut off [tail]`.

@hint A field `StringBuilder tail` in `Connection` will come in handy.
@hint A loop: look for `\n` with `tail.indexOf("\n")`, print everything before it and delete it with `tail.delete(0, i + 1)`.

```java starter jvm
import java.util.*;

public class Main {
    static class Connection {
        final String name;
        // TODO: the state of the conversation
        Connection(String name) { this.name = name; }
    }

    static void onRead(Connection c, String part) {
        System.out.println(c.name + ": " + part);   // TODO
    }

    public static void main(String[] args) {
        Connection a = new Connection("Anna");
        Connection b = new Connection("Bohdan");
        onRead(a, "hel");
        onRead(b, "good day\nhow are y");
        onRead(a, "lo\n");
        onRead(b, "ou?\n\nanyone here?\nby");
        onRead(a, null);
        onRead(b, null);
    }
}
```
```java solution jvm
import java.util.*;

public class Main {
    static class Connection {
        final String name;
        final StringBuilder tail = new StringBuilder();
        Connection(String name) { this.name = name; }
    }

    static void onRead(Connection c, String part) {
        if (part == null) {
            if (!c.tail.isEmpty())
                System.out.println(c.name + ": cut off [" + c.tail + "]");
            return;
        }
        c.tail.append(part);
        int end;
        while ((end = c.tail.indexOf("\n")) >= 0) {
            System.out.println(c.name + ": " + c.tail.substring(0, end));
            c.tail.delete(0, end + 1);
        }
    }

    public static void main(String[] args) {
        Connection a = new Connection("Anna");
        Connection b = new Connection("Bohdan");
        onRead(a, "hel");
        onRead(b, "good day\nhow are y");
        onRead(a, "lo\n");
        onRead(b, "ou?\n\nanyone here?\nby");
        onRead(a, null);
        onRead(b, null);
    }
}
```
```output
Bohdan: good day
Anna: hello
Bohdan: how are you?
Bohdan: 
Bohdan: anyone here?
Bohdan: cut off [by]
```
:::

## Summary

- A system thread for every connection is expensive when there are thousands of connections and most of them are silent.
- In non-blocking mode `read` returns 0 if there is no data yet, and `write` may write only a part.
- `Selector` waits for events on many channels at once. Keys are removed by hand, and `OP_WRITE` is turned on only for an unwritten remainder.
- The event loop must not be blocked, and the state of each conversation has to be stored explicitly.
- Virtual threads hide this very mechanism inside the JVM and give you back simple sequential code.

You have come all the way from a single byte to a thousand connections. What is left is to gather everything into one program: the next lesson is devoted entirely to a chat.
