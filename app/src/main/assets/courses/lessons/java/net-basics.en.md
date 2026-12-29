# How the network works: IP, ports, TCP and UDP

You tap a link, and a quarter of a second later you are looking at a page from a computer thousands of kilometres away. On its way your request went through air, copper and glass, through a dozen and a half other people's devices, not one of which knows what a "page" is. Nobody reserved a wire for you. Nobody even promised that the request would arrive.

The surprising thing is not that the internet is sometimes slow. The surprising thing is that it works. There will be less code than usual in this lesson, but later on, when a program says `Connection refused` or simply falls silent, you will understand *where exactly* something went wrong.

## Packets instead of a wire

The old telephone network connected two people with one continuous circuit. While they were silent, the wire was busy all the same. The internet is built differently: data is cut into pieces, each piece gets an address and is dropped into a shared network. The piece is called a **packet**. The device at a crossroads, a router, looks at the address and passes the packet on in the direction it currently considers best.

Everything that will seem strange later follows from this:

- a packet can **get lost** (a router was overloaded and simply dropped it);
- packets can arrive **out of order** (they took different roads);
- a packet can arrive **twice** (somebody repeated it just in case).

The network promises only to do its best. All the reliability is built at the ends, on your side and on the other side.

## Layers, like Russian dolls

The job was divided into layers, each of which solves one problem and stays out of the others' business:

| Layer | Which question it answers | Examples |
|---|---|---|
| Application | What are we saying to each other? | HTTP, DNS, your own protocol |
| Transport | To which program? Did everything arrive? | TCP, UDP |
| Network | To which computer? | IP |
| Link | How do we pass it to the neighbour? | Wi-Fi, Ethernet, LTE |

Each layer wraps the data of the one above in an envelope of its own:

```text
                         [   GET /index.html   ]   HTTP
              [ TCP:80  |   GET /index.html   ]    TCP
[ IP:93.1.2.3 | TCP:80  |   GET /index.html   ]    IP
```

A router needs only the outer envelope. Your Java program works with the transport layer, and the lower ones are taken care of by the system kernel and the network card.

## An IP address: 32 bits in human form

`192.168.1.10` is a number. Four bytes, written in decimal with dots between them:

```java run
import java.net.InetAddress;

public class Main {
    public static void main(String[] args) throws Exception {
        InetAddress ip = InetAddress.getByName("192.168.1.10");
        int number = 0;
        for (byte b : ip.getAddress()) {
            number = number << 8 | (b & 0xFF);
        }
        System.out.println(Integer.toHexString(number));
        System.out.println(Integer.toUnsignedString(number));
        System.out.println("private:  " + ip.isSiteLocalAddress());

        InetAddress self = InetAddress.getByName("127.0.0.1");
        System.out.println("loopback: " + self.isLoopbackAddress());
    }
}
```
```output
c0a8010a
3232235786
private:  true
loopback: true
```

Four billion addresses turned out to be too few for the world, so two solutions were devised. The first is **private** ranges (`10.x.x.x`, `172.16–31.x.x`, `192.168.x.x`), which can be repeated in every home. The home router replaces them with its own single public address (this is NAT), which is why nobody can simply knock on your phone from outside. The second is **IPv6** with 128-bit addresses such as `2001:db8::1`. Java works with both through the same class, `InetAddress`.

The address `127.0.0.1`, also known as `localhost`, is special: it always means **this very device**. A packet sent to it never goes out into the network, the kernel turns it straight back. Thanks to this loopback, every example in the chapter runs both the server and the client right on your phone, even in aeroplane mode.

> [!WARNING]
> A typical trap: the server runs on a laptop, the app on a phone connects to `localhost` and finds nobody. For the phone, `localhost` is the phone. What it needs is the address of the laptop in the local network.

## A port: to which program

The address has brought the packet to a device, but dozens of programs are running there. Which one was waiting for it? That is what a **port** is for, a number from 0 to 65,535. If the address is like the address of a building, the port is the number of the flat.

A server takes a well-known port and waits: 80 for HTTP, 443 for HTTPS, 53 for DNS. On most Unix systems only a privileged program may take ports below 1024, so practice servers use something like 8080. For the client, the system picks a random free port by itself.

A connection is identified by **four values**: the client's address and port and the server's address and port. That is why thousands of clients can happily talk to one port 443 without their data getting mixed up.

You are bound to meet the two "no" answers a program can get, and we can provoke both right now. Port 0 in the constructor means "give me any free one":

```java run jvm
import java.io.IOException;
import java.net.*;

public class Main {
    public static void main(String[] args) throws IOException {
        InetAddress local = InetAddress.getLoopbackAddress();
        ServerSocket first = new ServerSocket(0, 50, local);
        int port = first.getLocalPort();
        System.out.println("port assigned: " + (port > 0));

        try (var second = new ServerSocket(port, 50, local)) {
            System.out.println("impossible");
        } catch (BindException e) {
            System.out.println("BindException: the port is taken");
        }

        first.close();
        try (Socket s = new Socket(local, port)) {
            System.out.println("impossible");
        } catch (ConnectException e) {
            System.out.println("ConnectException: nobody is listening");
        }
    }
}
```
```output
port assigned: true
BindException: the port is taken
ConnectException: nobody is listening
```

`Connection refused` is actually good news. It means that the device is alive, the network works, and the device *answered* that there is nobody on this port. It is much worse when there is no answer at all.

:::quiz
A program got `ConnectException: Connection refused`. Which explanation does NOT fit?
- [ ] The server has not been started yet
- [ ] The client got the port number wrong
- [x] The cable to the server is unplugged
- [ ] The server crashed, but the computer is running
! A refusal is an answer, somebody sent it. There will be no answer from a disconnected computer, and the client will wait until a timeout or a router's message that the host is unreachable. The other options describe a live computer with a port nobody has taken.
:::

## TCP: a conversation in order

**TCP** takes a network that loses and shuffles things and turns it into a reliable *stream of bytes*. It has only a few techniques, and all of them are simple:

- every byte has a **sequence number**, so the receiver puts everything together correctly and throws away repeats;
- the receiver sends an **acknowledgement** (ACK): "I have everything up to number 5000";
- if no acknowledgement comes, the sender **repeats**;
- the receiver reports how much more will fit in its buffer, and the sender watches for losses and slows down when the network is congested.

To agree on the initial numbers, the two sides exchange three packets. This is the **three-way handshake**:

```text
client                          server
   │ ── SYN, my number is 100 ────► │
   │ ◄─ SYN+ACK, mine is 700,       │
   │    expecting 101 ───────────── │
   │ ── ACK, expecting 701 ───────► │
   │ ══ data in both directions ══  │
```

Let us see how sequence numbers save us from chaos. Here is a model, without a real network: the packets arrived shuffled, one of them twice.

```java run
import java.util.*;

public class Main {
    record Packet(int seq, String data) { }

    public static void main(String[] args) {
        List<Packet> arrived = List.of(
                new Packet(0, "Hel"), new Packet(8, "orld!"),
                new Packet(3, "lo,"), new Packet(3, "lo,"),
                new Packet(6, " w"));

        int expected = 0;
        StringBuilder text = new StringBuilder();
        TreeMap<Integer, String> waiting = new TreeMap<>();
        for (Packet p : arrived) {
            if (p.seq() < expected) {
                System.out.println(p.seq() + ": duplicate, have up to " + expected);
                continue;
            }
            waiting.put(p.seq(), p.data());
            while (waiting.containsKey(expected)) {
                String part = waiting.remove(expected);
                text.append(part);
                expected += part.length();
            }
            System.out.println(p.seq() + ": ACK " + expected);
        }
        System.out.println(text);
    }
}
```
```output
0: ACK 3
8: ACK 3
3: ACK 6
3: duplicate, have up to 6
6: ACK 13
Hello, world!
```

Packet 8 came too early, so the receiver put it aside and repeated that it was still waiting for 3. (Real TCP is smarter about overlaps, but the idea is the same.)

Notice a hidden consequence: if one packet is lost, everything after it *waits* in the buffer, even if it has already arrived. Order has its price.

## UDP: a postcard

Sometimes that price is too high. In a voice call nobody needs a piece of sound that is a second late. It is better to skip it and keep talking. **UDP** adds only ports, a length and a checksum to IP, and that is all. There is no handshake, there are no acknowledgements, there is no order. You drop a postcard in the box and walk away.

| | TCP | UDP |
|---|---|---|
| Connection | needs a handshake | none |
| Losses | repeats by itself | your problem |
| Order | guaranteed | no |
| Unit | a byte stream without boundaries | a separate message |
| Where | HTTP/1.1 and HTTP/2, mail, SSH | DNS, calls, games, QUIC |

:::quiz
You are writing a game in which the server sends out the players' coordinates 30 times a second. Why is UDP often better than TCP here?
- [ ] UDP encrypts the data and TCP does not
- [ ] UDP packets do not get lost, because they are smaller
- [x] The lost coordinates are already out of date, and TCP would hold up fresh ones because of them
- [ ] TCP cannot carry data from a server to a client
! TCP would repeat the old packet, and all the newer ones would wait in the queue, although they are the ones you need. Packets of both protocols get lost equally often, neither has any encryption, and TCP works in both directions.
:::

## DNS: who is example.com

People remember names, packets need numbers. The translator is **DNS**, a directory spread across the whole world. Your device asks the nearest DNS server, and if that one does not know, it follows a chain: the root servers know who is responsible for `.com`, and those know who is responsible for `example.com`. The answer is remembered for the time stated in the answer itself, so as not to ask every time.

In Java this is done by `InetAddress.getByName(name)`, and it is a *network operation*, innocent though it looks. It may take seconds or end in an `UnknownHostException`. One name often corresponds to several addresses; `getAllByName` returns them all.

> [!NOTE]
> Android forbids touching the network from the main thread, the one that draws the interface: you get a `NetworkOnMainThreadException`. Unpredictable seconds like these are exactly the reason. The app also needs the `INTERNET` permission in its manifest.

Which networks your device belongs to is something `NetworkInterface` can tell you:

```java run jvm
import java.net.*;

public class Main {
    public static void main(String[] args) {
        try {
            for (NetworkInterface nif :
                    NetworkInterface.networkInterfaces().toList()) {
                nif.inetAddresses().forEach(a -> System.out.println(
                        nif.getName() + "  " + a.getHostAddress()));
            }
        } catch (SocketException e) {
            System.out.println("the system does not allow it: " + e.getMessage());
        }
    }
}
```
```output any
lo  127.0.0.1
wlan0  192.168.1.10
```

## Two different speeds

"100 megabit internet" tells only half the truth. Speed has two dimensions:

- **latency** is how long one byte *flies* to the other side. The journey there and back is called the RTT;
- **bandwidth** is how many bytes per second *fit* into the channel.

A lorry full of memory sticks has enormous bandwidth and terrible latency. No money can buy you better latency: light in optical fibre covers about 200,000 km per second, so a signal from Kyiv to New York (roughly 7500 km in a straight line) flies for at least 37 ms one way. Let us work out what matters for a small page and what matters for a film:

```java run
double rttMs = 80;
double mbit = 100;
long[] sizes = {10_000, 1_000_000, 2_000_000_000L};
for (long bytes : sizes) {
    double transfer = bytes * 8 / (mbit * 1_000_000) * 1000;
    double total = 2 * rttMs + transfer;      // handshake + request
    System.out.println(String.format(Locale.ROOT,
            "%,d bytes: waiting %.0f ms, loading %.1f ms, %.0f%% waiting",
            bytes, 2 * rttMs, transfer, 2 * rttMs / total * 100));
}
```
```output
10,000 bytes: waiting 160 ms, loading 0.8 ms, 100% waiting
1,000,000 bytes: waiting 160 ms, loading 80.0 ms, 67% waiting
2,000,000,000 bytes: waiting 160 ms, loading 160000.0 ms, 0% waiting
```

For small requests a channel twice as wide changes nothing, because all the time is eaten by the journeys there and back. Hence a practical rule of network programming: **reduce the number of round trips**. One request for a hundred items is dozens of times faster than a hundred requests for one item each. You have already met this idea in the lesson on buffering, only there a "trip" cost microseconds, and here it costs tens of milliseconds.

> [!DEEP]
> This model is simplified. TCP does not know how wide the channel is and starts out cautiously: first it sends about ten segments, and then it picks up the pace with every RTT (slow start). So short transfers never get up to speed, and a new connection is slower than one that has already warmed up. That is one more reason not to break the connection after every request.

:::exercise The same network?
A network is written as `192.168.1.0/24`: an address and the number of leading bits shared by all its devices. A device belongs to the network if those bits of its address match. Complete `contains(cidr, ip)`, which returns `true` or `false`.

@hint Split the string at `/`. The method `toInt` turns an address into a number.
@hint A mask of `n` leading ones: `-1 << (32 - n)`. To compare: `(a & mask) == (b & mask)`.
@hint The case `/0` is special: shifting an `int` by 32 in Java shifts nothing, so the mask has to be 0.

```java starter
public class Main {
    static int toInt(String ip) {
        int result = 0;
        for (String part : ip.split("\\.")) {
            result = result << 8 | Integer.parseInt(part);
        }
        return result;
    }

    static boolean contains(String cidr, String ip) {
        return false;   // TODO
    }

    public static void main(String[] args) {
        System.out.println(contains("192.168.1.0/24", "192.168.1.77"));
        System.out.println(contains("192.168.1.0/24", "192.168.2.77"));
        System.out.println(contains("10.0.0.0/8", "10.200.3.4"));
        System.out.println(contains("172.16.0.0/12", "172.32.0.1"));
        System.out.println(contains("0.0.0.0/0", "8.8.8.8"));
    }
}
```
```java solution
public class Main {
    static int toInt(String ip) {
        int result = 0;
        for (String part : ip.split("\\.")) {
            result = result << 8 | Integer.parseInt(part);
        }
        return result;
    }

    static boolean contains(String cidr, String ip) {
        String[] parts = cidr.split("/");
        int bits = Integer.parseInt(parts[1]);
        int mask = bits == 0 ? 0 : -1 << (32 - bits);
        return (toInt(parts[0]) & mask) == (toInt(ip) & mask);
    }

    public static void main(String[] args) {
        System.out.println(contains("192.168.1.0/24", "192.168.1.77"));
        System.out.println(contains("192.168.1.0/24", "192.168.2.77"));
        System.out.println(contains("10.0.0.0/8", "10.200.3.4"));
        System.out.println(contains("172.16.0.0/12", "172.32.0.1"));
        System.out.println(contains("0.0.0.0/0", "8.8.8.8"));
    }
}
```
```output
true
false
true
false
true
```
:::

## Summary

- The network carries packets and guarantees nothing: they get lost, reordered and duplicated.
- IP leads to a device, a port leads to a program. `localhost` always means "me myself".
- On top of this TCP builds a reliable stream of bytes; UDP leaves separate messages without guarantees.
- `Connection refused` means the computer answered; silence can mean anything.
- You cannot buy lower latency, so there should be as few small round trips as possible.

Enough theory. In the next lesson a server and a client will exchange their first bytes.
