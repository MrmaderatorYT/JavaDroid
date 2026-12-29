# Project: a chat server

A chat looks simple: somebody writes, everybody reads. In fact it is an excellent exam on the whole chapter. There are many clients, each talks whenever they feel like it, somebody types slowly, somebody vanishes into a tunnel in the middle of a word, two people want the same name. And all of that has to be survived without dropping everyone else's conversation.

We will build in stages, like a real project: first we agree on a language, then we write the rules of the room with no network at all, after that we connect the sockets, and finally we learn to stop gracefully. Every stage can be run.

## Step 1. The protocol

Let us start not with code but with an agreement. The chat is textual, so we take framing by lines: one line of UTF-8, one frame. The first word says what it is.

| From the client | Meaning |
|---|---|
| `NICK Ira` | I want to be called this |
| `MSG hi everyone` | a message for everyone |
| `WHO` | who is in the room |
| `QUIT` | goodbye |

| From the server | Meaning |
|---|---|
| `OK Ira` | the name is accepted |
| `ERR reason` | it did not work, the connection lives on |
| `JOIN Max`, `LEFT Max` | somebody came, somebody left |
| `FROM Max hi` | a message |
| `NAMES Ira Max` | the reply to WHO |
| `BYE` | the server is closing |

Why not send ready-made phrases such as "Max has joined"? Because the client at the other end may be a program with buttons and translations into various languages. The protocol carries *events*, and showing them is up to the client.

The commands map neatly onto a sealed interface and records. The parser knows nothing about the network, so it is easy to test:

```java run
public class Main {
    sealed interface Command { }
    record Nick(String name) implements Command { }
    record Msg(String text) implements Command { }
    record Who() implements Command { }
    record Quit() implements Command { }
    record Bad(String reason) implements Command { }

    static Command parse(String line) {
        String[] p = line.strip().split(" ", 2);
        String arg = p.length > 1 ? p[1].strip() : "";
        return switch (p[0]) {
            case "NICK" -> arg.matches("[\\p{L}\\d_]{1,12}")
                    ? new Nick(arg) : new Bad("bad name");
            case "MSG" -> arg.isEmpty()
                    ? new Bad("empty message") : new Msg(arg);
            case "WHO" -> new Who();
            case "QUIT" -> new Quit();
            default -> new Bad("unknown command");
        };
    }

    public static void main(String[] args) {
        for (String line : new String[] {"NICK Ira",
                "NICK Ira FROM Admin", "MSG  hi everyone ", "MSG",
                "WHO", "GET / HTTP/1.1"}) {
            System.out.println(line + " -> " + parse(line));
        }
    }
}
```
```output
NICK Ira -> Nick[name=Ira]
NICK Ira FROM Admin -> Bad[reason=bad name]
MSG  hi everyone  -> Msg[text=hi everyone]
MSG -> Bad[reason=empty message]
WHO -> Who[]
GET / HTTP/1.1 -> Bad[reason=unknown command]
```

Checking the name is not a whim here. A name with a space would break the line `FROM name text`, and a name half a megabyte long would be sent out to everybody. The class `\p{L}` lets through letters of any language, so both Zoë and Їжак get in. Malformed input gives a `Bad`, not an exception: for a server, a client's mistake is a routine event.

## Step 2. A room without a network

Now for the heart of the chat: who is here and what to send to whom. Once again without a single socket. The room does not care how exactly a message gets to a person, an interface with one method, `send`, is enough for it:

```java run
import java.util.*;

public class Main {
    interface Member { void send(String line); }

    static class Room {
        private final Map<String, Member> members = new TreeMap<>();

        synchronized boolean join(String name, Member m) {
            if (members.putIfAbsent(name, m) != null) return false;
            m.send("OK " + name);
            members.forEach((other, x) -> {
                if (x != m) x.send("JOIN " + name);
            });
            return true;
        }
        synchronized void leave(String name) {
            if (members.remove(name) != null) all("LEFT " + name);
        }
        synchronized void say(String from, String text) {
            all("FROM " + from + " " + text);
        }
        synchronized String names() {
            return "NAMES " + String.join(" ", members.keySet());
        }
        private void all(String line) {
            members.values().forEach(m -> m.send(line));
        }
    }

    public static void main(String[] args) {
        Room room = new Room();
        room.join("Ira", s -> System.out.println("  to Ira: " + s));
        room.join("Max", s -> System.out.println("  to Max: " + s));
        System.out.println("another Ira: "
                + room.join("Ira", s -> { }));
        room.say("Max", "hi");
        room.leave("Ira");
        System.out.println(room.names());
    }
}
```
```output
  to Ira: OK Ira
  to Max: OK Max
  to Ira: JOIN Max
another Ira: false
  to Ira: FROM Max hi
  to Max: FROM Max hi
  to Max: LEFT Ira
NAMES Max
```

Note the word `synchronized`. Soon dozens of threads will be calling the room at once, and a `TreeMap` is not prepared for that. `synchronized` lets only one thread at a time into the methods of the object, the rest wait at the door. The details come two chapters from now, and for the moment notice a useful consequence: the check "the name is free" and the addition to the map happen as one action, so two people who want to become Ira at the same moment will not both slip through.

The sender receives their own message just like everyone else. That is deliberate: the order of messages is determined by the server, and all participants see them in the same order.

:::quiz
Why write `Room` in terms of the interface `Member` rather than `Socket`?
- [ ] Interfaces work faster than sockets
- [ ] The word `synchronized` requires it
- [x] The rules of the chat can be tested without a network, and the means of delivery changed without touching the room
- [ ] A lambda cannot access a socket
! We have just tested joining, refusal, broadcasting and leaving in a dozen lines without ports or timeouts. In the next step the means of delivery really will change, and `Room` will stay as it is.
:::

## Step 3. A session: a person on the wire

We will give each connection a `Session` object. The first thought is that `send` simply writes to the socket. And that thought is dangerous.

Imagine that Yana's train has gone into a tunnel. The TCP buffer has filled up, and writing to Yana *blocks*. But `send` is called from inside `Room.say`, under the room's lock. So one stuck client stops the chat **for everybody**. This is the most important trap of the project, and it will not show itself as long as everyone is testing at the same desk.

The solution: `send` does not touch the network. It puts the line into this client's **queue**, and a separate thread calmly writes from the queue to the socket:

```text
           Room.say()
        ┌──────┼──────┐           offer(): instant
        ▼      ▼      ▼
     [queue][queue][queue ▓▓▓]
        │      │      │           a separate thread per client
        ▼      ▼      ▼
      Ira    Max     Yana (tunnel)
```

Yana, stuck, now holds up nothing but one writer thread. Meanwhile the queue is growing, and memory is not made of rubber, so the queue has a limit. If it overflows, the client has fallen hopelessly behind, and we break the connection. Better to lose one client than the server.

```java
void send(String line) {
    if (!out.offer(line)) close();     // queue full: farewell
}

void writeLoop() {
    try (var writer = new BufferedWriter(new OutputStreamWriter(
            socket.getOutputStream(), UTF_8))) {
        String line;
        while ((line = out.take()) != END) {
            writer.write(line + "\n");
            if (out.isEmpty()) writer.flush();
        }
    } catch (IOException | InterruptedException e) {
        close();
    }
}
```

`ArrayBlockingQueue` was created precisely for handing things from thread to thread: `offer` returns `false` if there is no room, and `take` waits until something appears. The string `END` is an agreed sign for "there will be no more". It is compared with `!=`, by reference, so it cannot be confused with a user's text. And `flush` is called only when the queue has emptied: if there are many messages, they will travel in one packet.

So there are two threads per client, a reader and a writer. With system threads that would be wasteful, but virtual ones we need not spare.

## Step 4. Everything together

Now the complete program. To let you see it at work without five phones, there is a `TestClient` at the bottom: it sends a line and waits for a reply. The scenario goes step by step, so the output is always the same, although eight threads are working inside.

```java run jvm
import java.io.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.*;
import static java.nio.charset.StandardCharsets.UTF_8;

public class Main {
    // ── the room ──────────────────────────────────────────
    static class Room {
        private final Map<String, Session> members = new TreeMap<>();

        synchronized boolean join(String name, Session s) {
            if (members.putIfAbsent(name, s) != null) return false;
            s.send("OK " + name);
            for (Session x : members.values())
                if (x != s) x.send("JOIN " + name);
            return true;
        }
        synchronized void leave(String name) {
            if (members.remove(name) != null) all("LEFT " + name);
        }
        synchronized void say(String from, String text) {
            all("FROM " + from + " " + text);
        }
        synchronized String names() {
            return "NAMES " + String.join(" ", members.keySet());
        }
        /** Farewell: in one go, so that nobody cuts in. */
        synchronized void farewell() {
            all("BYE");
            all(Session.END);
            members.clear();
        }
        private void all(String line) {
            for (Session s : members.values()) s.send(line);
        }
    }

    // ── one connection ────────────────────────────────────
    static class Session {
        static final String END = new String("END");
        final Socket socket;
        final Room room;
        final BlockingQueue<String> out = new ArrayBlockingQueue<>(100);
        String name;

        Session(Socket socket, Room room) {
            this.socket = socket;
            this.room = room;
        }

        void send(String line) {
            if (!out.offer(line)) close();
        }
        void close() {
            try { socket.close(); } catch (IOException ignored) { }
        }

        void writeLoop() {
            try (var writer = new BufferedWriter(new OutputStreamWriter(
                    socket.getOutputStream(), UTF_8))) {
                String line;
                while ((line = out.take()) != END) {
                    writer.write(line + "\n");
                    if (out.isEmpty()) writer.flush();
                }
            } catch (IOException | InterruptedException e) {
                close();
            }
        }

        void readLoop() {
            try {
                socket.setSoTimeout(60_000);
                var in = new BufferedInputStream(socket.getInputStream());
                String line;
                while ((line = readLine(in)) != null && handle(line)) { }
            } catch (IOException e) {
                // break, timeout, line too long: we part the same way
            } finally {
                if (name != null) room.leave(name);
                send(END);
            }
        }

        static String readLine(InputStream in) throws IOException {
            var line = new ByteArrayOutputStream();
            int b;
            while ((b = in.read()) != '\n') {
                if (b == -1) return null;
                if (line.size() == 500) throw new IOException("too long");
                line.write(b);
            }
            return line.toString(UTF_8);
        }

        /** Returns false when the conversation is over. */
        boolean handle(String line) {
            String[] p = line.strip().split(" ", 2);
            String arg = p.length > 1 ? p[1].strip() : "";
            if (name == null && !p[0].equals("NICK")
                    && !p[0].equals("QUIT")) {
                send("ERR NICK first");
                return true;
            }
            switch (p[0]) {
                case "NICK" -> {
                    if (name != null) send("ERR you already have a name");
                    else if (!arg.matches("[\\p{L}\\d_]{1,12}"))
                        send("ERR bad name");
                    else if (room.join(arg, this)) name = arg;
                    else send("ERR name taken");
                }
                case "MSG" -> {
                    if (arg.isEmpty()) send("ERR empty message");
                    else room.say(name, arg);
                }
                case "WHO" -> send(room.names());
                case "QUIT" -> { return false; }
                default -> send("ERR unknown command");
            }
            return true;
        }
    }

    // ── the server ────────────────────────────────────────
    static class ChatServer {
        final ServerSocket server;
        final Room room = new Room();
        final Set<Session> sessions = ConcurrentHashMap.newKeySet();
        final ExecutorService pool =
                Executors.newVirtualThreadPerTaskExecutor();

        ChatServer() throws IOException {
            server = new ServerSocket(0, 50,
                    InetAddress.getLoopbackAddress());
            pool.submit(this::acceptLoop);
        }

        void acceptLoop() {
            while (true) {
                try {
                    Session s = new Session(server.accept(), room);
                    sessions.add(s);
                    pool.submit(s::writeLoop);
                    pool.submit(() -> {
                        s.readLoop();
                        sessions.remove(s);
                    });
                } catch (IOException | RejectedExecutionException e) {
                    if (server.isClosed()) return;
                }
            }
        }

        void stop() throws Exception {
            server.close();                      // no new clients
            room.farewell();                     // finish writing and close
            for (Session s : sessions)
                s.send(Session.END);             // those still without a name
            pool.shutdown();
            boolean clean = pool.awaitTermination(3, TimeUnit.SECONDS);
            for (Session s : sessions) s.close();
            System.out.println("all threads finished: " + clean);
        }
    }

    // ── a client for testing ──────────────────────────────
    static class TestClient {
        final String label;
        final Socket socket;
        final BufferedReader in;
        TestClient(String label, int port) throws IOException {
            this.label = label;
            socket = new Socket(InetAddress.getLoopbackAddress(), port);
            socket.setSoTimeout(5000);
            in = new BufferedReader(new InputStreamReader(
                    socket.getInputStream(), UTF_8));
        }
        void send(String line) throws IOException {
            socket.getOutputStream().write((line + "\n").getBytes(UTF_8));
        }
        void hear() throws IOException {
            System.out.println(label + " < " + in.readLine());
        }
    }

    public static void main(String[] args) throws Exception {
        ChatServer chat = new ChatServer();
        int port = chat.server.getLocalPort();

        TestClient ira = new TestClient("Ira ", port);
        ira.send("MSG too early");
        ira.hear();
        ira.send("NICK Ira");
        ira.hear();

        TestClient max = new TestClient("Max ", port);
        max.send("NICK Ira");
        max.hear();
        max.send("NICK Max");
        max.hear();
        ira.hear();

        max.send("MSG hi everyone!");
        max.hear();
        ira.hear();

        TestClient yana = new TestClient("Yana", port);
        yana.send("NICK Yana");
        yana.hear();
        ira.hear();
        max.hear();
        yana.socket.close();                     // the tunnel
        ira.hear();
        max.hear();

        ira.send("WHO");
        ira.hear();
        chat.stop();
        ira.hear();
        max.hear();
        max.hear();
    }
}
```
```output
Ira  < ERR NICK first
Ira  < OK Ira
Max  < ERR name taken
Max  < OK Max
Ira  < JOIN Max
Max  < FROM Max hi everyone!
Ira  < FROM Max hi everyone!
Yana < OK Yana
Ira  < JOIN Yana
Max  < JOIN Yana
Ira  < LEFT Yana
Max  < LEFT Yana
Ira  < NAMES Ira Max
all threads finished: true
Ira  < BYE
Max  < BYE
Max  < null
```

Reread the output as a story. Yana did not say goodbye, but the others found out about the departure. The `LEFT` line appears thanks to the `finally` in `readLoop`: however the conversation ended, with a `QUIT` command, a break or a timeout, the clean-up happens in exactly one place.

The last line is telling too: after `BYE` the client sees the ordinary end of the stream, not `Connection reset`. The server said a polite goodbye.

## Step 5. How to stop properly

The simplest thing is to call `System.exit` and not bother. Then the clients will see a break and will not know whether to come back, and the messages in the queues will be lost. Look at what `stop()` does, and why in exactly this order:

1. **Stop accepting new clients.** Closing the `ServerSocket` throws `acceptLoop` out of `accept()` with an exception, and the loop, on seeing `isClosed()`, exits.
2. **Say goodbye.** `BYE` and `END` join the queue *after* everything that is already in it. The writer finishes writing and closes the socket, and that wakes up the reader of the same client. The whole farewell takes place under the room's lock, in the single method `farewell`. If `BYE` were sent out in an ordinary loop, the first client could manage to leave before the turn came to the last one, which would then hear a `LEFT` after the `BYE`. That is exactly how the first version of this code behaved, roughly once every few runs.
3. **Wait, but not for ever.** `awaitTermination` allows three seconds. There is always somebody in a tunnel.
4. **Close the rest by force.** Closing a socket unblocks any thread stuck on reading or writing.

This order (stop accepting, finish the work, wait with a limit, cut off) suits almost any server, and you will meet it more than once.

:::quiz
What will happen if `Room.say` writes straight to each participant's socket instead of a queue?
- [ ] Messages will arrive in different orders
- [ ] Nothing, virtual threads do not block
- [x] One client that has stopped reading will eventually stop the broadcast for everybody, because the write goes on under the room's lock
- [ ] The server will immediately throw a `SocketException`
! When the TCP buffers fill up, `write` will wait. A virtual thread waits cheaply, but it holds the room's lock all the while, so the others stand at the door. There is no exception, formally the connection is alive. The order, as it happens, would stay correct.
:::

## Where to grow from here

The server fits into two hundred lines and survives in conditions where practice examples usually fall over. What to add if it were to go out into the world:

- **A heartbeat.** At present the server disconnects a silent client after 60 seconds, even one that is merely reading. It needs a pair of commands, `PING` and `PONG`.
- **A rate limit.** A token bucket for each session will stop anyone who sends a thousand messages a second.
- **TLS.** Replace the `ServerSocket` with one that an `SSLContext` provides, and the rest of the code will not change: the streams are the same.
- **History.** A newcomer will be glad to see the last twenty messages. An `ArrayDeque` in `Room` is enough for that.
- **A real client.** It needs two threads: one reads the server, the other the keyboard.

:::exercise Private messages
Add a command `TO name text` to the room. Write a method `whisper(from, arg)`, where `arg` is everything after the word `TO`, for example `Max let's have lunch`:

- if the addressee is there, they receive `WHISPER sender text`, and the sender receives `SENT addressee`;
- if there is no such person, the sender receives `ERR unknown name`, where the given name stands in place of `name`;
- if there is no text or it is blank, the sender receives `ERR empty message`, whether or not the addressee is there.

@hint `arg.split(" ", 2)` splits it into the name and the rest. The array may have just one element.
@hint The method has to be `synchronized` like all the others: it reads `members`.

```java starter
import java.util.*;

public class Main {
    interface Member { void send(String line); }

    static class Room {
        private final Map<String, Member> members = new TreeMap<>();

        synchronized void join(String name) {
            members.put(name, line ->
                    System.out.println(name + " < " + line));
        }

        synchronized void whisper(String from, String arg) {
            // TODO
        }
    }

    public static void main(String[] args) {
        Room room = new Room();
        room.join("Ira");
        room.join("Max");
        room.join("Yana");
        room.whisper("Ira", "Max let's have lunch");
        room.whisper("Yana", "Petro where are you?");
        room.whisper("Max", "Ira");
        room.whisper("Max", "Yana   ");
    }
}
```
```java solution
import java.util.*;

public class Main {
    interface Member { void send(String line); }

    static class Room {
        private final Map<String, Member> members = new TreeMap<>();

        synchronized void join(String name) {
            members.put(name, line ->
                    System.out.println(name + " < " + line));
        }

        synchronized void whisper(String from, String arg) {
            Member sender = members.get(from);
            String[] p = arg.split(" ", 2);
            if (p.length < 2 || p[1].isBlank()) {
                sender.send("ERR empty message");
                return;
            }
            Member target = members.get(p[0]);
            if (target == null) {
                sender.send("ERR unknown " + p[0]);
                return;
            }
            target.send("WHISPER " + from + " " + p[1].strip());
            sender.send("SENT " + p[0]);
        }
    }

    public static void main(String[] args) {
        Room room = new Room();
        room.join("Ira");
        room.join("Max");
        room.join("Yana");
        room.whisper("Ira", "Max let's have lunch");
        room.whisper("Yana", "Petro where are you?");
        room.whisper("Max", "Ira");
        room.whisper("Max", "Yana   ");
    }
}
```
```output
Max < WHISPER Ira let's have lunch
Ira < SENT Max
Yana < ERR unknown Petro
Max < ERR empty message
Max < ERR empty message
```
:::

## Summary

- A project starts with a protocol: which frames there are, who sends what, what counts as an error.
- The rules of the room are separated from the network, so they can be tested without a single socket.
- Never write to the network while holding a lock. Between the broadcast and the socket stands a bounded queue, and a hopelessly slow client is disconnected.
- The clean-up lives in `finally`, so every kind of goodbye ends the same way.
- Stopping has an order: accept no new clients, finish the work, wait with a limit, cut off.

Several times we have taken things on trust: that `synchronized` lets threads in one at a time, that a queue passes lines between threads, that virtual threads need not be spared. The next chapters will tell you what stands behind all this, and they begin with the question of why a program needs more than one thread at all.
