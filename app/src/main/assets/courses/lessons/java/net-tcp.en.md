# TCP client and server with sockets

Let us write a program that talks to itself over the network. The server, the client and their entire dialogue fit into one thread and two dozen lines:

```java run jvm
import java.io.*;
import java.net.*;

public class Main {
    public static void main(String[] args) throws IOException {
        InetAddress local = InetAddress.getLoopbackAddress();
        try (ServerSocket server = new ServerSocket(0, 50, local);
             Socket client = new Socket(local, server.getLocalPort());
             Socket peer = server.accept()) {

            client.getOutputStream().write("ahoy".getBytes("UTF-8"));

            byte[] buf = new byte[100];
            int n = peer.getInputStream().read(buf);
            String heard = new String(buf, 0, n, "UTF-8");
            System.out.println("server heard: " + heard);

            peer.getOutputStream().write(n);
            System.out.println("client heard: "
                    + client.getInputStream().read());
        }
    }
}
```
```output
server heard: ahoy
client heard: 4
```

The bytes really did go through the network stack of your system, with a handshake, sequence numbers and acknowledgements. And now a question worth asking straight away: why did this work at all? The client connected *before* the server called `accept()`. The answer will tell us how a server is really built.

## Two kinds of sockets

A **socket** is the end of a connection, the outlet into which a program plugs its byte streams. Java has two classes for it, and they are easy to confuse:

- `ServerSocket` does not talk to anyone. It takes a port and gives out new connections, the way a head waiter meets guests and shows them to a table;
- `Socket` is the connection itself, one table. It has `getInputStream()` and `getOutputStream()`, the same byte streams you already handle with ease.

```text
         ServerSocket :8080
               │ accept()
      ┌────────┼─────────┐
      ▼        ▼         ▼
   Socket   Socket    Socket       on the server
      ║        ║         ║         TCP connections
   Socket   Socket    Socket       at the clients
```

The handshake is performed by the **kernel**, not by your program. As soon as a `ServerSocket` has been created, the kernel accepts connections itself and puts them in a queue. The `accept()` method merely takes a finished one from the queue, or waits if the queue is empty. That is why the client managed to connect without `accept`: it was waiting in the queue.

The length of the queue is set by the second constructor argument, the **backlog** (50 in the example). When the server cannot keep up with calling `accept` and the queue overflows, new clients either hang for a long time or are refused, depending on the system. The third argument says which address to listen on. We gave the loopback address, so nobody outside can reach the server. Without this argument it would listen on all interfaces, that is, it would be visible to your entire Wi-Fi network.

## A stream has no boundaries

A TCP connection carries a *stream of bytes*. Not lines, not messages, not "what I passed to `write`". Let us check: the client does three separate writes and closes the connection.

```java run jvm
import java.io.*;
import java.net.*;

public class Main {
    public static void main(String[] args) throws IOException {
        InetAddress local = InetAddress.getLoopbackAddress();
        try (ServerSocket server = new ServerSocket(0, 50, local)) {
            try (Socket client = new Socket(local,
                    server.getLocalPort())) {
                OutputStream out = client.getOutputStream();
                out.write("buy bread".getBytes("UTF-8"));
                out.write("don't ".getBytes("UTF-8"));
                out.write("forget".getBytes("UTF-8"));
            }
            try (Socket peer = server.accept()) {
                byte[] all = peer.getInputStream().readAllBytes();
                System.out.println(new String(all, "UTF-8"));
            }
        }
    }
}
```
```output
buy breaddon't forget
```

Where does the first message end? For the receiver there is no such question. One `read` may give you everything at once, half a message or one and a half. How exactly the bytes are split depends on the speed of the network, the size of the packets and the phase of the moon.

> [!WARNING]
> "One `write` equals one `read`" is the most common mistake in network code. On the loopback with short messages it nearly always coincides with the truth, so the tests are green. Our very first example relied on it too: its four bytes arrived in one `read` because the piece is tiny, not because anyone promised it. Things break later, on your users' devices. You have to agree on the boundaries of messages yourself, and that is the topic of the next lesson.

A second observation from this example: the client closed before the server accepted it, and the data still arrived. It was waiting in the kernel's buffer.

:::quiz
A client called `out.write(new byte[5000])` once. The server called `in.read(new byte[8192])`. How many bytes will it get?
- [ ] Exactly 5000
- [ ] 8192, with the rest filled with zeros
- [x] From 1 to 5000
- [ ] 1460, because that is what one packet holds
! TCP does not preserve the boundaries of writes, and `read` hands over what has already arrived. 1460 really is the typical payload size of a segment on Ethernet, but several segments, or part of one, may be in the buffer at the moment of the call.
:::

## A server with a life of its own

In our first example the order of the steps was carefully chosen. Rearrange the lines so that the client waits for the answer first, and the program will hang for ever: the server ought to answer, but its line will never get a turn, because the same program is stuck on `read()`. Blocking I/O and a single thread do not get along.

So a server is started in a separate **thread**. Four big chapters on threads lie ahead, and for now two things are enough: `new Thread(() -> action).start()` starts performing the action in parallel with the rest of the program, and `join()` waits until it finishes.

Here is an echo server that talks in lines:

```java run jvm
import java.io.*;
import java.net.*;
import static java.nio.charset.StandardCharsets.UTF_8;

public class Main {
    static BufferedReader reader(Socket s) throws IOException {
        return new BufferedReader(
                new InputStreamReader(s.getInputStream(), UTF_8));
    }
    static PrintWriter writer(Socket s) throws IOException {
        return new PrintWriter(new OutputStreamWriter(
                s.getOutputStream(), UTF_8), true);
    }

    static void serve(ServerSocket server) {
        try (Socket peer = server.accept()) {
            BufferedReader in = reader(peer);
            PrintWriter out = writer(peer);
            String line;
            while ((line = in.readLine()) != null) {
                out.println("echo: " + line);
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public static void main(String[] args) throws Exception {
        InetAddress local = InetAddress.getLoopbackAddress();
        try (ServerSocket server = new ServerSocket(0, 50, local)) {
            Thread thread = new Thread(() -> serve(server));
            thread.start();
            try (Socket s = new Socket(local, server.getLocalPort())) {
                BufferedReader in = reader(s);
                PrintWriter out = writer(s);
                for (String word : new String[] {"hills", "sea"}) {
                    out.println(word);
                    System.out.println(in.readLine());
                }
            }
            thread.join();
            System.out.println("the server has finished talking");
        }
    }
}
```
```output
echo: hills
echo: sea
the server has finished talking
```

Here a message is a line, and the end of a message is `\n`. That is a real protocol already, if a tiny one.

Note the `true` in the constructor of `PrintWriter`. It turns on automatic flushing on `println`. Remove it, and the program will hang: the word will lie in the client's buffer, the server will wait for the word, and the client for the answer. Both are impeccably polite, and both will wait for ever. If a network program has silently frozen, the first thing to check is whether `flush()` was called.

> [!NOTE]
> `println` ends a line the way the system does: `\n` on Linux and Android, `\r\n` on Windows. `readLine()` understands both, but somebody else's program may not. In real protocols the end of a line is written explicitly: `out.print(line + "\r\n")`.

## How to end a conversation

How did the server find out that the client had left? Its `readLine()` returned `null`. When one side closes its socket, the kernel sends a FIN packet: "there will be no more data". On the other side this looks like the ordinary end of a stream, −1.

But what if the client has to say "I have sent everything" and still wants to hear the answer? It cannot close the socket, because then the answer will not arrive either. A TCP connection consists of two independent directions, and you can close just one of them. This is a **half-close**, the method `shutdownOutput()`:

```java run jvm
import java.io.*;
import java.net.*;

public class Main {
    static void sum(ServerSocket server) {
        try (Socket peer = server.accept()) {
            long total = 0;
            int b;
            InputStream in = new BufferedInputStream(
                    peer.getInputStream());
            while ((b = in.read()) != -1) total += b;
            new DataOutputStream(peer.getOutputStream())
                    .writeLong(total);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public static void main(String[] args) throws Exception {
        InetAddress local = InetAddress.getLoopbackAddress();
        try (ServerSocket server = new ServerSocket(0, 50, local);
             Socket s = new Socket(local, server.getLocalPort())) {
            Thread thread = new Thread(() -> sum(server));
            thread.start();
            s.getOutputStream().write(new byte[] {10, 20, 30, 40});
            s.shutdownOutput();          // "I have said it all"
            long answer = new DataInputStream(
                    s.getInputStream()).readLong();
            System.out.println("sum " + answer);
            thread.join();
        }
    }
}
```
```output
sum 100
```

Remove `shutdownOutput()`, and you get one more mutual wait: the server keeps adding up until the end of a stream that will never end.

Do not confuse `shutdownOutput()` with `s.getOutputStream().close()`. The latter closes the *whole* socket, not just the output stream, and that has come as a surprise more than once.

:::quiz
A client sent data through a `BufferedOutputStream`, called `s.shutdownOutput()` and is waiting for an answer. The server reported receiving 0 bytes. What was forgotten?
- [ ] Calling `s.close()` before reading the answer
- [x] Calling `flush()` on the buffered stream before `shutdownOutput()`
- [ ] Calling `accept()` on the client
- [ ] Increasing the server's backlog
! The bytes stayed in the array of the `BufferedOutputStream`, and `shutdownOutput` knows nothing about that array: it acts at the level of the socket. The direction was closed before the data got to it.
:::

## Many clients

A server that serves one person and exits is of little use to anyone. The natural step is a loop around `accept`. But if you handle the client right inside the loop, the second one will wait until the first has finished talking. So each connection is given a thread of its own:

```java run jvm
import java.io.*;
import java.net.*;

public class Main {
    static void talk(Socket socket) {
        try (socket) {
            int x = socket.getInputStream().read();
            socket.getOutputStream().write(x * x);
        } catch (IOException e) {
            System.out.println("client vanished: " + e.getMessage());
        }
    }

    static void acceptLoop(ServerSocket server) {
        while (true) {
            try {
                Socket socket = server.accept();
                Thread.startVirtualThread(() -> talk(socket));
            } catch (SocketException e) {
                System.out.println("server stopped");
                return;
            } catch (IOException e) {
                System.out.println("accept failed: " + e.getMessage());
            }
        }
    }

    public static void main(String[] args) throws Exception {
        InetAddress local = InetAddress.getLoopbackAddress();
        ServerSocket server = new ServerSocket(0, 50, local);
        Thread main = new Thread(() -> acceptLoop(server));
        main.start();

        Socket slow = new Socket(local, server.getLocalPort());
        for (int i = 2; i <= 4; i++) {
            try (Socket s = new Socket(local, server.getLocalPort())) {
                s.getOutputStream().write(i);
                System.out.println(i + "² = " + s.getInputStream().read());
            }
        }
        slow.getOutputStream().write(9);     // made up its mind at last
        System.out.println("9² = " + slow.getInputStream().read());
        slow.close();

        server.close();
        main.join();
    }
}
```
```output
2² = 4
3² = 9
4² = 16
9² = 81
server stopped
```

The `slow` client connected first and was silent for a long time, yet it got in nobody's way. `Thread.startVirtualThread` starts a *virtual* thread, a very light one, so there can be thousands of them. In the past every connection used up a real thread of the system, which was expensive; what that led to is a story for the lesson on `Selector`.

The way the server stops is worth remembering too. The `accept()` method can wait for hours. The usual way to ask it to stop is to close the `ServerSocket` from another thread. Then `accept()` throws a `SocketException`, and for us that is not a failure but the signal to leave.

> [!DEEP]
> After a connection is closed, the side that closed it first keeps the four address values in the TIME_WAIT state for a while longer, so that late packets do not end up in a new connection. Because of this a restarted server sometimes gets `BindException: Address already in use`, although the old program is long dead. `setReuseAddress(true)` *before* `bind` helps; on Linux Java turns it on for `ServerSocket` by itself.

:::exercise A calculator server
The client sends a line such as `6 * 7`, and the server replies with a line containing the result. The operations are `+`, `-`, `*`. For an unfamiliar operation the reply is `?`. The conversation goes on until the client closes the connection. Complete the method `talk`, the rest is ready.

@hint The loop is `while ((line = in.readLine()) != null)`, followed by `line.split(" ")`.
@hint A `switch` on the operation is a convenient way to get the result. Send the reply with `out.println`, it flushes the buffer by itself.

```java starter jvm
import java.io.*;
import java.net.*;

public class Main {
    static BufferedReader reader(Socket s) throws IOException {
        return new BufferedReader(
                new InputStreamReader(s.getInputStream()));
    }

    static void talk(Socket socket) {
        try (socket) {
            BufferedReader in = reader(socket);
            var out = new PrintWriter(socket.getOutputStream(), true);
            // TODO: reply to every line
        } catch (IOException e) {
            System.out.println("failure: " + e.getMessage());
        }
    }

    public static void main(String[] args) throws Exception {
        InetAddress local = InetAddress.getLoopbackAddress();
        try (ServerSocket server = new ServerSocket(0, 50, local);
             Socket s = new Socket(local, server.getLocalPort())) {
            Socket peer = server.accept();
            Thread thread = new Thread(() -> talk(peer));
            thread.start();
            var out = new PrintWriter(s.getOutputStream(), true);
            BufferedReader in = reader(s);
            for (String task : new String[] {
                    "6 * 7", "10 - 25", "2 + 2", "8 / 2"}) {
                out.println(task);
                System.out.println(task + " = " + in.readLine());
            }
            s.close();
            thread.join();
        }
    }
}
```
```java solution jvm
import java.io.*;
import java.net.*;

public class Main {
    static BufferedReader reader(Socket s) throws IOException {
        return new BufferedReader(
                new InputStreamReader(s.getInputStream()));
    }

    static void talk(Socket socket) {
        try (socket) {
            BufferedReader in = reader(socket);
            var out = new PrintWriter(socket.getOutputStream(), true);
            String line;
            while ((line = in.readLine()) != null) {
                String[] p = line.split(" ");
                int a = Integer.parseInt(p[0]);
                int b = Integer.parseInt(p[2]);
                out.println(switch (p[1]) {
                    case "+" -> String.valueOf(a + b);
                    case "-" -> String.valueOf(a - b);
                    case "*" -> String.valueOf(a * b);
                    default -> "?";
                });
            }
        } catch (IOException e) {
            System.out.println("failure: " + e.getMessage());
        }
    }

    public static void main(String[] args) throws Exception {
        InetAddress local = InetAddress.getLoopbackAddress();
        try (ServerSocket server = new ServerSocket(0, 50, local);
             Socket s = new Socket(local, server.getLocalPort())) {
            Socket peer = server.accept();
            Thread thread = new Thread(() -> talk(peer));
            thread.start();
            var out = new PrintWriter(s.getOutputStream(), true);
            BufferedReader in = reader(s);
            for (String task : new String[] {
                    "6 * 7", "10 - 25", "2 + 2", "8 / 2"}) {
                out.println(task);
                System.out.println(task + " = " + in.readLine());
            }
            s.close();
            thread.join();
        }
    }
}
```
```output
6 * 7 = 42
10 - 25 = -15
2 + 2 = 4
8 / 2 = ?
```
:::

## Summary

- `ServerSocket` accepts connections, a `Socket` is one. The kernel does the handshake, `accept()` takes a finished connection from the queue.
- TCP carries bytes without message boundaries: one `write` does not equal one `read`.
- A buffer that was not flushed stops both sides in a perfect mutual wait.
- The other side sees a close as the end of the stream; `shutdownOutput()` closes only your own direction.
- Each client is given a thread of its own, and the server is stopped by closing the `ServerSocket`.

Our calculator trusts everything it hears: a line without an end will eat up the memory, and a client that has gone quiet will hold a thread for ever. Next we learn to agree on boundaries and not to wait longer than is worthwhile.
