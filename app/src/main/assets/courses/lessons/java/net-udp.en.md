# UDP and datagrams

Let us send a message to a place where there is nobody:

```java run jvm
import java.net.*;

public class Main {
    public static void main(String[] args) throws Exception {
        InetAddress local = InetAddress.getLoopbackAddress();
        int deadPort;
        try (DatagramSocket temp = new DatagramSocket(0, local)) {
            deadPort = temp.getLocalPort();
        }
        try (DatagramSocket socket = new DatagramSocket(0, local)) {
            byte[] data = "anyone home?".getBytes("UTF-8");
            socket.send(new DatagramPacket(data, data.length,
                    local, deadPort));
            System.out.println("sent, no errors");
        }
    }
}
```
```output
sent, no errors
```

In this situation TCP would have answered `Connection refused`. UDP considers its job done: the postcard is in the box, and whether anyone lives at the address is not its concern. This is not a flaw but a deliberate bargain. UDP promises almost nothing, and in return it imposes almost nothing. In this lesson we learn to use it, and then build reliability on top ourselves and see what it costs.

## A datagram

The unit of UDP is called a **datagram**. It is a single separate packet with an address, a port and data. There is no connection, so there is neither `accept` nor `ServerSocket`. Both sides have the same kind of `DatagramSocket` and throw a `DatagramPacket` into it:

```java run jvm
import java.net.*;

public class Main {
    public static void main(String[] args) throws Exception {
        InetAddress local = InetAddress.getLoopbackAddress();
        try (DatagramSocket server = new DatagramSocket(0, local);
             DatagramSocket client = new DatagramSocket(0, local)) {
            server.setSoTimeout(1000);
            client.setSoTimeout(1000);

            for (String s : new String[] {"one", "two"}) {
                byte[] data = s.getBytes("UTF-8");
                client.send(new DatagramPacket(data, data.length,
                        local, server.getLocalPort()));
            }

            DatagramPacket packet = new DatagramPacket(
                    new byte[1500], 1500);
            for (int i = 0; i < 2; i++) {
                server.receive(packet);
                System.out.println(packet.getLength() + " bytes: "
                        + new String(packet.getData(), 0,
                                packet.getLength(), "UTF-8"));
            }

            byte[] answer = {2};
            server.send(new DatagramPacket(answer, 1,
                    packet.getSocketAddress()));     // where it came from
            client.receive(packet);
            System.out.println("reply: " + packet.getData()[0]);
        }
    }
}
```
```output
3 bytes: one
3 bytes: two
reply: 2
```

Compare this with TCP. There "buy bread" and "don't forget" were glued together, while here each `send` corresponds to exactly one `receive`. **Message boundaries are preserved**, and no framing is needed: a datagram arrives either whole or not at all.

Every packet carries the sender's address with it, so you can reply using the method `getSocketAddress()`. One server socket serves all the clients at once, without a separate thread for each.

Three rules that will save you an evening of debugging:

- The array in the packet may be larger than the data. Read not the whole of `getData()` but the first `getLength()` bytes. It is the same rule as with `read(byte[])`.
- If the buffer is **smaller** than the datagram, the excess is silently discarded. You cannot read the rest with the next call.
- The same `DatagramPacket` can be used to receive in a loop again and again, as in the example: the socket remembers the capacity of the array. But each `receive` writes *over* the previous data. If you want to keep it or give it to another thread, copy it first.

:::quiz
A datagram of 800 bytes arrived, and the `DatagramPacket` was given an array of 512. What will happen?
- [ ] `receive` returns 512 bytes, and the next `receive` the remaining 288
- [x] 512 bytes land in the array, the rest are lost without an exception
- [ ] An `IOException` because the buffer is too small
- [ ] The datagram stays in the queue until it is given a larger array
! The first option describes a TCP stream. A datagram is taken from the queue as a whole, and whatever did not fit disappears. `getLength()` will show 512 as well, so everything looks normal from the outside. That is why the buffer is chosen with room to spare.
:::

## How big a postcard can be

In theory, up to 65,507 bytes. In practice there is the **MTU**, the largest packet size a stretch of network lets through. On Ethernet and Wi-Fi it is usually 1500 bytes. Subtract 20 for the IPv4 header and 8 for the UDP header, and 1472 are left. Mobile networks and VPNs bite off a little more.

IP will cut a larger datagram into fragments, and that is where unpleasant arithmetic begins: if *one* fragment is lost, the whole datagram is gone. Let us calculate this for a network that loses 2% of its packets:

```java run
double loss = 0.02;
for (int size : new int[] {1200, 8000, 60_000}) {
    int fragments = (size + 8 + 1479) / 1480;
    double ok = Math.pow(1 - loss, fragments);
    System.out.println(String.format(Locale.ROOT,
            "%d bytes: fragments %d, arrives %.0f%%",
            size, fragments, ok * 100));
}
```
```output
1200 bytes: fragments 1, arrives 98%
8000 bytes: fragments 6, arrives 89%
60000 bytes: fragments 41, arrives 44%
```

On top of that, some network equipment simply throws fragments away. Hence the practical rule: **up to 1200 bytes** per datagram. This is the number QUIC starts from, and it gets through nearly everywhere.

## Building reliability ourselves

Suppose we have to deliver three messages so that all of them arrive, exactly once each and in the right order. We need the same ideas as in TCP:

1. every message has a **number**;
2. the receiver replies with an **acknowledgement** carrying that number;
3. the sender waits for the acknowledgement and, if it does not come, **repeats**.

This is the simplest scheme, stop-and-wait. Packets hardly ever get lost on the loopback, so we will arrange the losses ourselves: the first attempt at message 1 will "disappear" on the way there, and the first acknowledgement for 2 on the way back. An empty message at the end means "that is all".

```java run jvm
import java.io.*;
import java.net.*;
import java.util.*;

public class Main {
    static final InetAddress LOCAL = InetAddress.getLoopbackAddress();

    static void receiver(DatagramSocket socket, List<String> got) {
        try {
            socket.setSoTimeout(5000);
            byte[] buf = new byte[1500];
            int expected = 0;
            boolean ackLost = false;
            while (true) {
                DatagramPacket p = new DatagramPacket(buf, buf.length);
                socket.receive(p);
                int seq = buf[0];
                String text = new String(buf, 1, p.getLength() - 1,
                        "UTF-8");
                if (seq == expected) {
                    expected++;
                    if (text.isEmpty()) socket.setSoTimeout(800);
                    else got.add(text);
                } else {
                    got.add("(duplicate " + seq + " discarded)");
                }
                if (seq == 2 && !ackLost) {
                    ackLost = true;         // the ACK "disappeared"
                    continue;
                }
                socket.send(new DatagramPacket(new byte[] {(byte) seq},
                        1, p.getSocketAddress()));
            }
        } catch (SocketTimeoutException e) {
            got.add("(silence, finishing)");
        } catch (IOException e) {
            got.add("failure " + e);
        }
    }

    static void sendReliably(DatagramSocket socket, int port,
            int seq, String text) throws IOException {
        byte[] body = text.getBytes("UTF-8");
        byte[] data = new byte[body.length + 1];
        data[0] = (byte) seq;
        System.arraycopy(body, 0, data, 1, body.length);
        for (int attempt = 1; attempt <= 5; attempt++) {
            boolean lost = seq == 1 && attempt == 1;
            if (!lost) socket.send(new DatagramPacket(
                    data, data.length, LOCAL, port));
            try {
                DatagramPacket ack = new DatagramPacket(new byte[1], 1);
                do socket.receive(ack);
                while (ack.getData()[0] != seq);
                System.out.println(seq + ": delivered, attempts " + attempt);
                return;
            } catch (SocketTimeoutException e) {
                System.out.println(seq + ": no ACK, repeating");
            }
        }
        throw new IOException("the other side does not answer");
    }

    public static void main(String[] args) throws Exception {
        List<String> got = new ArrayList<>();
        try (DatagramSocket in = new DatagramSocket(0, LOCAL);
             DatagramSocket out = new DatagramSocket(0, LOCAL)) {
            Thread thread = new Thread(() -> receiver(in, got));
            thread.start();
            out.setSoTimeout(500);
            String[] words = {"table", "chair", "lamp", ""};
            for (int i = 0; i < words.length; i++)
                sendReliably(out, in.getLocalPort(), i, words[i]);
            thread.join();
        }
        got.forEach(System.out::println);
    }
}
```
```output
0: delivered, attempts 1
1: no ACK, repeating
1: delivered, attempts 2
2: no ACK, repeating
2: delivered, attempts 2
3: delivered, attempts 1
table
chair
lamp
(duplicate 2 discarded)
(silence, finishing)
```

The most interesting thing happened to message 2, "lamp". For the *sender* there is no difference at all between "the message was lost" and "the acknowledgement was lost": both are just silence. All it can do is repeat. That is why the receiver **is obliged** to be able to recognise a duplicate. Without the number it would have added two lamps to the list.

This is a law that holds far beyond UDP. Any system that repeats requests after a timeout produces duplicates, and somebody has to discard them. We will meet it again in HTTP under the name of "idempotence".

Look also at how the receiver finishes. It received "that is all" and acknowledged it, but does not leave: it waits in silence for another 800 ms, longer than the sender's pause between attempts. Why? The last acknowledgement can be lost too, in which case the sender will repeat, and somebody has to answer. And if the second one is lost as well? There is no certainty, only a reasonable limit. On an unreliable network two sides can never, as a matter of principle, be *completely* certain that they have reached an agreement. Theory calls this the two generals' problem. TCP ends a connection in the same way: the side that closed it first waits for a while longer in the TIME_WAIT state.

:::quiz
The sender did not get an ACK in time and sent the message a second time. What does it know for certain?
- [ ] The message was lost on the way
- [ ] The message arrived, and the acknowledgement was lost
- [ ] The receiver is switched off
- [x] Only that the acknowledgement did not come within the allotted time
! All three other options give the same picture: silence. There may even be a fourth: the ACK is simply slow and will arrive in a moment. That is exactly why the receiver has to take duplicates calmly, and the sender late acknowledgements (that is what the `do … while` loop in the code is for).
:::

### What simplicity costs

Stop-and-wait sends one message per RTT. If the RTT is 80 ms and a message is 1200 bytes, that makes 15 KB per second, even if the channel is a gigabit one. TCP does not wait for each ACK but keeps a whole **window** of unacknowledged data on the road. Together with choosing the window size, measuring the RTT and reacting to congestion, that comes to thousands of lines of code polished over decades.

> [!TIP]
> If you notice that on top of UDP you are writing numbers, acknowledgements, repeats and a window for *all* of your data, stop. You are writing TCP, and yours will be worse. UDP is worth the effort when not everything needs reliability, or when you need a different kind of it.

## Where UDP is truly in its place

- **DNS.** The request and the reply take one packet each. TCP would have to spend an RTT on the handshake alone. If the reply does not come, we ask again: the request changes nothing, so repeating it is safe.
- **Voice, video, games.** Fresh is worth more than complete. The program at the other end will mask 20 lost milliseconds of sound, while waiting for them would mean falling further and further behind.
- **Sending to many.** A datagram can be sent to a whole local network at once (broadcast) or to a group of subscribers (multicast). TCP connects exactly two. This is how devices look for one another: how a phone finds a printer or a television.
- **QUIC**, the foundation of HTTP/3. Here reliability is in fact built on top of UDP, but with a gain: it has many independent streams, so the loss of one packet does not stop the rest, and the handshake is combined with encryption from the start. Why not a new protocol in place of UDP? Because the world's routers and firewalls let TCP and UDP through and throw away anything unknown.

> [!WARNING]
> UDP has no handshake, so it is not hard to forge the sender's address in a packet. If your server replies to a 50-byte request with 5000 bytes, it will be used as an amplifier: an attacker sends requests "on behalf of" the victim, and the whole avalanche of replies falls on the victim. Do not answer strangers with packets larger than the ones you received.

> [!DEEP]
> `DatagramSocket` has a method `connect(address, port)`. It sends nothing to the network, but from then on the socket accepts packets only from that address, and the system can report a closed port with a `PortUnreachableException` on a later operation. For a client that talks to a single server it is a cheap protection against foreign packets.

:::exercise A call quality report
A voice app numbers its packets from 0. The method `report(int sent, int[] arrived)` receives how many packets were sent and the numbers in order of arrival. Return the string `lost L, duplicates D, late Z, played P`:

- **duplicates**: numbers that have already arrived before;
- **late**: not a duplicate, but smaller than the largest number that has already arrived;
- **played**: all the others, which arrived in time;
- **lost**: numbers that never arrived at all.

@hint A set `Set<Integer> seen` and a variable `max`, −1 to begin with.
@hint `seen.add(n)` returns `false` if that number has been there already.
@hint Lost: `sent - seen.size()`.

```java starter
import java.util.*;

public class Main {
    static String report(int sent, int[] arrived) {
        int lost = 0, duplicates = 0, late = 0, played = 0;
        // TODO
        return "lost " + lost + ", duplicates " + duplicates
                + ", late " + late + ", played " + played;
    }

    public static void main(String[] args) {
        System.out.println(report(5, new int[] {0, 1, 2, 3, 4}));
        System.out.println(report(8, new int[] {0, 2, 1, 2, 5, 7, 7, 4}));
        System.out.println(report(3, new int[] {}));
    }
}
```
```java solution
import java.util.*;

public class Main {
    static String report(int sent, int[] arrived) {
        int duplicates = 0, late = 0, played = 0;
        Set<Integer> seen = new HashSet<>();
        int max = -1;
        for (int n : arrived) {
            if (!seen.add(n)) duplicates++;
            else if (n < max) late++;
            else {
                played++;
                max = n;
            }
        }
        int lost = sent - seen.size();
        return "lost " + lost + ", duplicates " + duplicates
                + ", late " + late + ", played " + played;
    }

    public static void main(String[] args) {
        System.out.println(report(5, new int[] {0, 1, 2, 3, 4}));
        System.out.println(report(8, new int[] {0, 2, 1, 2, 5, 7, 7, 4}));
        System.out.println(report(3, new int[] {}));
    }
}
```
```output
lost 0, duplicates 0, late 0, played 5
lost 2, duplicates 2, late 2, played 4
lost 3, duplicates 0, late 0, played 0
```
:::

## Summary

- UDP sends separate datagrams: message boundaries are preserved, but delivery, order and uniqueness are not guaranteed.
- A buffer smaller than the datagram silently loses the tail. Keep messages within 1200 bytes.
- Reliability consists of a number, an acknowledgement, a repeat and discarding duplicates.
- After a timeout the sender does not know what exactly was lost, so a repeat can always produce a duplicate.
- Take UDP when freshness matters more than completeness, when the exchange fits into a couple of packets, or when there are many addressees.

Now let us return to TCP and go one level up: we will take apart the protocol the whole web speaks, and write a server for it.
