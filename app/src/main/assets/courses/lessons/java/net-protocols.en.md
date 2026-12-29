# Protocols, framing and timeouts

The server from the last lesson has three weak spots, and each of them lets a single client bring it down. A client can send a line without an end, and `readLine()` will keep collecting it until the memory runs out. It can connect and go quiet, and the server will wait until next year. It can vanish in the middle of a word because somebody stepped into a lift.

None of this takes ill will, ordinary mobile internet is enough. In this lesson we learn to agree on the boundaries of messages, not to trust other people's numbers and not to wait for ever.

## Where a message ends

TCP hands over a continuous flow of bytes. The rule by which it is divided into messages is called **framing**, and a single message is a **frame**. There are essentially two ways.

**A delimiter.** A frame lasts until an agreed sign, `\n` for example. HTTP headers, SMTP and IRC work like this. You can read such a protocol with your eyes and type it by hand. The problem appears when the delimiter turns up *inside* the data. It has to be forbidden or escaped, and for a picture, where any byte is legal, that is inconvenient.

**A length up front.** First comes a number of a fixed size, followed by exactly that many bytes. The contents can be anything, and the receiver knows in advance how much memory to prepare. On the other hand, a person cannot read such a protocol without tools, and once you lose count, there is no recovering.

| | Delimiter | Length |
|---|---|---|
| Binary data | must be escaped | anything goes |
| Readable by a person | easily | a dump is needed |
| Size known in advance | no | yes |
| A one-byte error | spoils one message | spoils everything after it |

Let us write the second variant. A frame consists of an `int` and the contents:

```java run
import java.io.*;

public class Main {
    static final int MAX = 1024;

    static void writeFrame(DataOutputStream out, byte[] body)
            throws IOException {
        out.writeInt(body.length);
        out.write(body);
        out.flush();
    }

    static byte[] readFrame(DataInputStream in) throws IOException {
        int length = in.readInt();
        if (length < 0 || length > MAX) {
            throw new IOException("invalid length " + length);
        }
        byte[] body = new byte[length];
        in.readFully(body);
        return body;
    }

    public static void main(String[] args) throws IOException {
        var wire = new ByteArrayOutputStream();
        var out = new DataOutputStream(wire);
        writeFrame(out, "first\nof two lines".getBytes("UTF-8"));
        writeFrame(out, new byte[0]);
        writeFrame(out, "third".getBytes("UTF-8"));

        var in = new DataInputStream(
                new ByteArrayInputStream(wire.toByteArray()));
        for (int i = 0; i < 3; i++) {
            byte[] body = readFrame(in);
            System.out.println(body.length + ": "
                    + new String(body, "UTF-8").replace('\n', '/'));
        }
    }
}
```
```output
18: first/of two lines
0: 
5: third
```

An empty frame is a frame too, and a newline character inside bothers nobody.

Two details in `readFrame` deserve attention.

### readFully instead of read

`in.read(body)` may return less than you asked for. `readFully` reads until the array is full, and if the connection broke off earlier, it throws an `EOFException`. This is exactly where it differs from `readNBytes`: at the end of the stream that one silently returns a shorter array, whereas for a protocol an "unfinished frame" is an error, and one must not keep quiet about it.

### A limit before allocating memory

The length was sent by the other side, and the other side is not to be trusted. Remove the check, and four bytes, `7f ff ff ff`, are enough to make your server try to allocate 2 GB. A negative number gives a `NegativeArraySizeException`. What is more, such "lengths" arrive without any ill intent at all: somebody opened your port in a browser. Look at what the server will see then:

```java run
byte[] http = "GET / HTTP/1.1\r\n".getBytes(StandardCharsets.US_ASCII);
var in = new DataInputStream(new ByteArrayInputStream(http));
int length = in.readInt();
System.out.println("frame length: " + length);
System.out.println("in hex: " + Integer.toHexString(length));
```
```output
frame length: 1195725856
in hex: 47455420
```

More than a billion! And `47 45 54 20` is just the letters "GET " in ASCII. If you ever see the strange length 1195725856 in a log, you now know who came to visit.

:::quiz
Why does the check `length > MAX` have to stand *before* `new byte[length]` and not after reading?
- [ ] After reading, the array can no longer be freed
- [x] The mere attempt to allocate memory for a foreign number can already stop the server with an `OutOfMemoryError`
- [ ] `readFully` does not work with arrays larger than `MAX`
- [ ] The TCP specification requires it
! An attacker does not need to send two gigabytes, four bytes with a large number will do. The memory is allocated before the first byte of the contents arrives. The same goes for any size named by the other side: the number of elements, the width of a picture, the size after decompression.
:::

Lines have the same problem: `BufferedReader.readLine()` has no limit. For the network, people write a read of their own that counts the characters and refuses in time:

```java
static String readLine(InputStream in, int max) throws IOException {
    var line = new ByteArrayOutputStream();
    int b;
    while ((b = in.read()) != '\n') {
        if (b == -1) throw new EOFException("line cut off");
        if (line.size() == max) throw new IOException("line too long");
        if (b != '\r') line.write(b);
    }
    return line.toString(StandardCharsets.UTF_8);
}
```

The stream `in` should be buffered here, otherwise every byte will cost a system call.

## Not waiting for ever

`read()` waits until data arrives. If the server at the other end has hung or the Wi-Fi has gone, it will wait endlessly: by default there is **no** timeout. You need two of them, and they are different.

```java
Socket s = new Socket();                       // not connected yet
s.connect(new InetSocketAddress(host, port), 3000);   // 3 s
s.setSoTimeout(5000);                          // 5 s for each read
```

The first limits the handshake. The constructor `new Socket(host, port)` has no such parameter, so in real code it is best avoided: the system will wait as long as it is configured to, and that can be a full two minutes. The second limits each separate read.

```java run jvm
import java.io.*;
import java.net.*;

public class Main {
    public static void main(String[] args) throws IOException {
        InetAddress local = InetAddress.getLoopbackAddress();
        try (ServerSocket server = new ServerSocket(0, 50, local);
             Socket client = new Socket()) {
            client.connect(new InetSocketAddress(local,
                    server.getLocalPort()), 1000);
            client.setSoTimeout(150);
            Socket peer = server.accept();
            try {
                client.getInputStream().read();
            } catch (SocketTimeoutException e) {
                System.out.println("silence, " + e.getMessage());
            }
            peer.getOutputStream().write(7);    // it replied, but late
            System.out.println("yet the connection lives: "
                    + client.getInputStream().read());
            peer.close();
        }
    }
}
```
```output
silence, Read timed out
yet the connection lives: 7
```

After a timeout the socket is not broken, and formally you can go on reading. But be careful at the level of the protocol: if the timeout struck in the middle of a frame, some of the bytes have already been taken, and you no longer know where the next one begins. Usually the only sensible decision is to close the connection and connect again.

> [!WARNING]
> `setSoTimeout` limits *one* `read`, not the whole request. A client that sends one byte every four seconds will never violate a five-second timeout, though it may keep you busy for a whole day. There is even an attack like this, Slowloris. For important requests check the total time as well: remember `System.nanoTime()` at the start, and before each read set the timeout to whatever is left.

## A dictionary of network misfortunes

Every exception says something of its own, and what to do next depends on it:

| Exception | What happened | Is it worth retrying |
|---|---|---|
| `UnknownHostException` | the name did not turn into an address | later; is there a network? |
| `ConnectException` | the computer is there, nobody listens on the port | yes, the server may have been restarting |
| `SocketTimeoutException` | silence longer than allowed | yes, if the request is safe to repeat |
| `EOFException` | the other side left in the middle of a frame | yes, with a new connection |
| `SocketException: Connection reset` | the connection was broken off by force | yes, with a new connection |
| `SocketException: Broken pipe` | you are writing to a connection already closed | yes, with a new connection |

"Retry" in the last column comes with a caveat: if the request changes something, the server may have carried it out before the break. When repeating is safe and when it is not we will work out in the lesson on `HttpClient`.

The difference between a polite close and a break is interesting. An ordinary `close()` sends a FIN, and you read −1. But if an RST packet arrives ("I know of no such connection"), reading throws `Connection reset`. This happens when the computer at the other end has rebooted and forgotten the conversation, when a firewall on the way has dropped it from its table, or when the socket was closed without reading everything that had been sent. (If the program was simply killed, the kernel closes its sockets, and you will usually see an ordinary FIN.) Let us cause a break on purpose: `setSoLinger(true, 0)` orders an RST to be sent instead of a FIN.

```java run jvm
import java.io.*;
import java.net.*;

public class Main {
    static void ending(boolean rude) throws IOException {
        InetAddress local = InetAddress.getLoopbackAddress();
        try (ServerSocket server = new ServerSocket(0, 50, local);
             Socket client = new Socket(local, server.getLocalPort())) {
            client.setSoTimeout(1000);
            Socket peer = server.accept();
            if (rude) peer.setSoLinger(true, 0);
            peer.close();
            System.out.println("read = " + client.getInputStream().read());
        } catch (SocketException e) {
            System.out.println("break: " + e.getMessage());
        }
    }

    public static void main(String[] args) throws IOException {
        ending(false);
        ending(true);
    }
}
```
```output
read = -1
break: Connection reset
```

In real code you do not need `setSoLinger(true, 0)`; here it merely helped us show a break without switching off a computer.

## Heartbeat

That leaves the most treacherous case. The client's phone has run out of battery. Nobody sent a FIN, because there was nobody to send it. A server that only *listens* will **never find out**: as far as TCP is concerned, silence is perfectly legal, a connection may be silent for weeks. Such a connection is called half-open.

That is why long-lived protocols have a **heartbeat**: when it has been quiet for a long time, one side sends a short "are you there?" and waits for "here". A few misses in a row, and the connection is considered dead. Here is a client checking a silent server:

```java run jvm
import java.io.*;
import java.net.*;

public class Main {
    static final int PONG = 2, PING = 1;

    static void listen(Socket s) throws IOException {
        s.setSoTimeout(100);
        int missed = 0;
        while (true) {
            try {
                int b = s.getInputStream().read();
                if (b == -1) return;
                System.out.println(b == PONG ? "alive" : "data " + b);
                missed = 0;
            } catch (SocketTimeoutException e) {
                if (missed == 2) {
                    System.out.println("presumed dead");
                    return;
                }
                missed++;
                System.out.println("ping " + missed);
                s.getOutputStream().write(PING);
            }
        }
    }

    public static void main(String[] args) throws IOException {
        InetAddress local = InetAddress.getLoopbackAddress();
        try (ServerSocket server = new ServerSocket(0, 50, local);
             Socket s = new Socket(local, server.getLocalPort());
             Socket peer = server.accept()) {
            peer.getOutputStream().write(42);
            listen(s);          // peer will say nothing more
        }
    }
}
```
```output
data 42
ping 1
ping 2
presumed dead
```

There is also a ready-made `setKeepAlive(true)` at the TCP level, but by default it checks only after two hours of silence and is no substitute for a heartbeat in the protocol. On a mobile device choose the frequency with moderation: every ping wakes up the radio module and drains the battery.

:::quiz
A chat server holds 500 connections, although about a hundred people are online. There are no errors in the log. What is the most likely reason?
- [ ] Clients open five connections each for the sake of speed
- [x] 400 clients vanished without a FIN, and the server just waits on `read()` with no timeout and no heartbeat
- [ ] The backlog queue does not empty fast enough
- [ ] The garbage collector has not cleared away the closed sockets yet
! Had a client closed the connection, `read()` would have returned −1. Mobile clients often vanish without a word, and TCP will not notice on its own until the server tries to send something. The backlog concerns only connections that have not been accepted yet.
:::

## Small packets and Nagle's algorithm

Look at `writeFrame` once more: two writes, four bytes of length and the body. If the socket is not buffered, those are two separate transmissions, and here you can get into an interesting mess. **Nagle's algorithm** in TCP is in no hurry to send a small piece until the previous one has been acknowledged. And the receiver, for its part, *delays* the acknowledgement by tens of milliseconds in the hope of attaching it to a reply. Each of them is economising, and together they can add up to 40 or even 200 ms of delay out of nowhere.

There are two cures:

- gather the frame in a buffer and send it in one write: `new DataOutputStream(new BufferedOutputStream(...))` and one `flush()` per frame. This is right nearly always;
- turn Nagle off: `socket.setTcpNoDelay(true)`. Games, terminals, databases and almost all HTTP libraries do this.

The second without the first means that the four bytes of length will travel in a packet of their own, in which the IP and TCP headers alone take at least 40 bytes.

:::exercise Frames from pieces
Data arrives in arbitrary parts. Write a decoder that accumulates them and hands over finished frames. A frame is one byte of length (0–127) followed by that many bytes of ASCII text. The method `feed(byte[] part)` returns a list of the frames *completed* by this part; an unfinished tail waits for the next call.

@hint Keep a field with the unprocessed bytes, a `ByteArrayOutputStream` or a `byte[] rest`.
@hint In a loop: if at least 1 byte has accumulated and there are no fewer than `1 + length` of them, cut out a frame with `new String(all, pos + 1, length)` and move `pos`.
@hint At the end save the remainder: `rest = Arrays.copyOfRange(all, pos, all.length)`.

```java starter
import java.util.*;

public class Main {
    static class Decoder {
        private byte[] rest = new byte[0];

        List<String> feed(byte[] part) {
            List<String> frames = new ArrayList<>();
            // TODO
            return frames;
        }
    }

    static byte[] bytes(int... values) {
        byte[] result = new byte[values.length];
        for (int i = 0; i < result.length; i++)
            result[i] = (byte) values[i];
        return result;
    }

    public static void main(String[] args) {
        Decoder d = new Decoder();
        System.out.println(d.feed(bytes(2, 'h')));
        System.out.println(d.feed(bytes('i', 3, 'y', 'o', 'u', 1)));
        System.out.println(d.feed(bytes()));
        System.out.println(d.feed(bytes('!', 0, 2, 'o')));
        System.out.println(d.feed(bytes('k')));
    }
}
```
```java solution
import java.util.*;

public class Main {
    static class Decoder {
        private byte[] rest = new byte[0];

        List<String> feed(byte[] part) {
            List<String> frames = new ArrayList<>();
            byte[] all = Arrays.copyOf(rest, rest.length + part.length);
            System.arraycopy(part, 0, all, rest.length, part.length);
            int pos = 0;
            while (pos < all.length && all.length - pos > all[pos]) {
                int length = all[pos];
                frames.add(new String(all, pos + 1, length));
                pos += 1 + length;
            }
            rest = Arrays.copyOfRange(all, pos, all.length);
            return frames;
        }
    }

    static byte[] bytes(int... values) {
        byte[] result = new byte[values.length];
        for (int i = 0; i < result.length; i++)
            result[i] = (byte) values[i];
        return result;
    }

    public static void main(String[] args) {
        Decoder d = new Decoder();
        System.out.println(d.feed(bytes(2, 'h')));
        System.out.println(d.feed(bytes('i', 3, 'y', 'o', 'u', 1)));
        System.out.println(d.feed(bytes()));
        System.out.println(d.feed(bytes('!', 0, 2, 'o')));
        System.out.println(d.feed(bytes('k')));
    }
}
```
```output
[]
[hi, you]
[]
[!, ]
[ok]
```
:::

## Summary

- The boundaries of messages are set by the protocol: with a delimiter or a length up front.
- A frame is read with `readFully`, and its length is checked before memory is allocated. Other people's numbers are not to be trusted.
- There are at least two timeouts, for connecting and for reading; by default neither is set. Only an overall time limit will stop a slow peer.
- −1 means a polite close, `Connection reset` means a break, and silence means nothing at all. To tell silence from death you need a heartbeat.
- Send a frame in one write, and for dialogues turn on `setTcpNoDelay(true)`.

TCP gave us order and reliability. Now let us see what life is like without them, and why some choose it deliberately.
