# TLS, certificates and connection security

Imagine a café with free Wi-Fi. The access point was set up not by the owner but by a polite person with a laptop at the next table, who simply gave it the same name. All your packets go through that laptop. If your program speaks plain HTTP, your neighbour can:

- **read** the password, because it is ordinary text;
- **change** the response, adding something to the page;
- **pretend** to be the server and answer in its place, and the real server will never even learn that you called.

These are three different attacks, and they need three different protections: **confidentiality**, **integrity** and **authenticity**. TLS (Transport Layer Security) provides all three, and HTTPS is the same familiar HTTP wrapped in TLS. In this lesson we will put TLS together brick by brick, so that later you understand what exactly breaks when somebody advises you to "just turn the check off".

## The first brick: a fingerprint

A **cryptographic hash** turns any data into a sequence of fixed length. For SHA-256 that is 32 bytes. Change a single bit, and the fingerprint becomes completely different, while finding other data with the same fingerprint is practically impossible:

```java run
import java.security.MessageDigest;

public class Main {
    static String sha256(String text) throws Exception {
        byte[] hash = MessageDigest.getInstance("SHA-256")
                .digest(text.getBytes("UTF-8"));
        StringBuilder hex = new StringBuilder();
        for (byte b : hash) hex.append(String.format("%02x", b));
        return hex.toString();
    }

    public static void main(String[] args) throws Exception {
        System.out.println(sha256("transfer 100").substring(0, 32));
        System.out.println(sha256("transfer 900").substring(0, 32));
        System.out.println(sha256("abc").substring(0, 32));
    }
}
```
```output
f19cb87894332cc489b4b83c53c5ad6b
32820cf2e21c645430ae1517c80ad9e2
ba7816bf8f01cfea414140de5dae2223
```

Will such a fingerprint protect against changes on the way if we send it along with the message? Against an accidental error, yes. Against the neighbour at the next table, no: the neighbour changes the message and computes a new hash, because everyone knows the formula.

We need a secret. **HMAC** mixes the data with a key that only two parties know. Without the key it cannot be recomputed:

```java run
import java.security.MessageDigest;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

public class Main {
    static byte[] hmac(byte[] key, String text) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(key, "HmacSHA256"));
        return mac.doFinal(text.getBytes("UTF-8"));
    }

    public static void main(String[] args) throws Exception {
        byte[] shared = "a shared secret".getBytes("UTF-8");
        byte[] tag = hmac(shared, "transfer 100");

        System.out.println("intact:      " + MessageDigest.isEqual(
                tag, hmac(shared, "transfer 100")));
        System.out.println("changed:     " + MessageDigest.isEqual(
                tag, hmac(shared, "transfer 900")));
        byte[] guess = "guessing the key".getBytes("UTF-8");
        System.out.println("foreign key: " + MessageDigest.isEqual(
                tag, hmac(guess, "transfer 100")));
    }
}
```
```output
intact:      true
changed:     false
foreign key: false
```

> [!NOTE]
> Why `MessageDigest.isEqual` and not `Arrays.equals`? An ordinary comparison stops at the first wrong byte, so the response time can be used to guess the signature byte by byte. `isEqual` takes the same time wherever the difference is.

## The second brick: a shared key in full view of everyone

Encryption with one shared key (**symmetric** encryption, AES for example) is fast and reliable. One small matter remains: how do you hand over the key when the neighbour hears everything?

The answer, from 1976, looks like a conjuring trick. Each side thinks up a secret number, they exchange *transformed* numbers and arrive at the same result. Transforming is easy, but ordinary computers cannot go back in reasonable time when the numbers are large. This is the **Diffie–Hellman exchange**. Here it is with toy numbers:

```java run
BigInteger p = BigInteger.valueOf(2147483647);   // known to all
BigInteger g = BigInteger.valueOf(7);            // known to all

BigInteger ira = BigInteger.valueOf(918273);     // Ira's secret
BigInteger max = BigInteger.valueOf(564738);     // Max's secret

BigInteger fromIra = g.modPow(ira, p);           // sent openly
BigInteger fromMax = g.modPow(max, p);           // sent openly

BigInteger keyIra = fromMax.modPow(ira, p);
BigInteger keyMax = fromIra.modPow(max, p);
System.out.println("keys are equal:    " + keyIra.equals(keyMax));
System.out.println("neighbour saw it:  "
        + (fromIra.equals(keyIra) || fromMax.equals(keyIra)));
```
```output
keys are equal:    true
neighbour saw it:  false
```

Ira calculated (gᵐ)ⁱ, Max calculated (gⁱ)ᵐ, and those are one and the same number. The neighbour heard gⁱ and gᵐ, but to make use of them you have to find the exponent. For our small `p` a computer will manage that in seconds, for real sizes it will not manage at all. (TLS now uses the same principle on elliptic curves.)

The keys are new for every connection and are not stored anywhere. So even if somebody has been recording your traffic for years and then steals the server, they will not be able to read the old conversations. This property is called forward secrecy.

## The third brick: who did I agree with?

Diffie–Hellman protects against someone who *listens*. But our neighbour stands **in the middle** and can change packets. The neighbour will agree on a key with Ira on behalf of Max and with Max on behalf of Ira, and will re-encrypt everything while reading every word:

```text
Ira ◄══ key A ══► neighbour ◄══ key B ══► Max
             (reads and rewrites)
```

This is a **man-in-the-middle** attack (MITM). The encryption in it is flawless, the data is just encrypted for the wrong party. What is missing is proof of identity.

For that there are keys that come in pairs. The **private** one signs, the **public** one verifies the signature. The public key can be given to everyone, it does not help to forge a signature:

```java run
import java.security.*;

public class Main {
    public static void main(String[] args) throws Exception {
        KeyPairGenerator gen = KeyPairGenerator.getInstance("EC");
        gen.initialize(256);
        KeyPair server = gen.generateKeyPair();

        byte[] message = "my key: 7F03".getBytes("UTF-8");
        Signature signer = Signature.getInstance("SHA256withECDSA");
        signer.initSign(server.getPrivate());
        signer.update(message);
        byte[] signature = signer.sign();

        Signature check = Signature.getInstance("SHA256withECDSA");
        check.initVerify(server.getPublic());
        check.update(message);
        System.out.println("genuine:     " + check.verify(signature));

        check.initVerify(server.getPublic());
        check.update("my key: 6666".getBytes("UTF-8"));
        System.out.println("substituted: " + check.verify(signature));
    }
}
```
```output
genuine:     true
substituted: false
```

The problem has moved but not disappeared: how do we know that the *public key* really belongs to the bank? It too was sent over the network, after all.

### A certificate and the chain of trust

A **certificate** is a document saying "such and such a public key belongs to the domain bank.example and is valid until such and such a date", signed by a third party, a **certificate authority** (CA). The authority checks that the domain is really controlled by whoever is asking for the certificate.

And who vouches for the authority's key? Another certificate, and for that one yet another, and so on up to the **root**, which is signed with its own key. Roots are trusted without proof: there are a hundred or a hundred and fifty of them, and they are already in your Android, in your browser and in the JDK (the file `cacerts`).

```text
root CA               ← already on your device
   │ signed
intermediate CA       ← sent by the server
   │ signed
bank.example          ← sent by the server
```

The client walks this chain from the bottom up. Every signature has to be correct, every validity period current, and the **name in the certificate has to match the one you were calling**. The last point is easy to forget, and it is the most important: the neighbour at the next table may also have a perfectly legitimate certificate, but for a domain of their own.

:::quiz
You went to `bank.example`, and the server showed a valid certificate signed by a well-known authority but issued for `evil.example`. What should the client do?
- [ ] Accept it: the authority's signature is genuine
- [ ] Accept it but show that the certificate is for another name
- [x] Break off the connection
- [ ] Ask the certificate authority for permission
! The signature proves only that the key belongs to the owner of `evil.example`. That is who you are talking to, not the bank. Without checking the name, anyone with a domain costing a few dollars could pass themselves off as whoever they like.
:::

## The TLS 1.3 handshake

Let us put it all together. After the ordinary TCP handshake the client and the server make one more exchange:

```text
client                                server
  │ ── ClientHello ──────────────────► │
  │    key share, ciphers, name        │
  │                                    │
  │ ◄───────────────── ServerHello ─── │
  │                          key share │
  │ ═══ from here on encrypted ══════  │
  │ ◄─ certificate, signature ──────── │
  │                                    │
  │ (check: chain, name, signature)    │
  │ ── Finished + first request ─────► │
```

With its private key the server signs the *entire course* of the handshake, including both key shares. That is why they can no longer be swapped in the middle, the signature would not match. From then on the conversation uses a symmetric cipher, usually AES-GCM or ChaCha20-Poly1305, which also checks the integrity of every piece.

The cost is one additional RTT. TLS 1.2 needed two, and versions before 1.2 have known weaknesses, are officially deprecated and have been switched off in modern Java.

## TLS in Java

In code all this is hidden behind a socket. `SSLSocket` is a subclass of `Socket`, its streams are the same, and trust is taken care of by `SSLContext`. A server needs a certificate and a private key. In the example they are embedded right in the text: this is a practice certificate for the name `localhost`, signed with its own key, so no device trusts it. The client connects three times: with the default trust, with trust in this particular certificate, and finally with that trust but looking for a different name.

```java run jvm
import java.io.*;
import java.net.*;
import java.security.KeyStore;
import java.util.*;
import javax.net.ssl.*;

public class Main {
    // certificate and key for localhost, for learning only
    static final String STORE = """
            MIID9gIBAzCCA6AGCSqGSIb3DQEHAaCCA5EEggONMIIDiTCCASAGCSqGSIb3DQEH
            AaCCAREEggENMIIBCTCCAQUGCyqGSIb3DQEMCgECoIG9MIG6MGYGCSqGSIb3DQEF
            DTBZMDgGCSqGSIb3DQEFDDArBBTTrGc3oLqwJocmg8vJ8hjpTcEQUwICJxACASAw
            DAYIKoZIhvcNAgkFADAdBglghkgBZQMEASoEED31olH7B05fW2S/d+lzgYYEUEpJ
            Ff7+oB6Y/2ebb8QjglWeQGz3flwt6v0q+jolSdDdKazJJiQ9bX28vrBHME7hLKbK
            yFiw82zbUqnFM9d1YS/0NXyeYhVI5cEEOeMiurCxMTYwEQYJKoZIhvcNAQkUMQQe
            AgBkMCEGCSqGSIb3DQEJFTEUBBJUaW1lIDE3OTc5MDgwNDM3NTMwggJhBgkqhkiG
            9w0BBwagggJSMIICTgIBADCCAkcGCSqGSIb3DQEHATBmBgkqhkiG9w0BBQ0wWTA4
            BgkqhkiG9w0BBQwwKwQUUdUfLVmGJp9snSnLDcz9254O5LoCAicQAgEgMAwGCCqG
            SIb3DQIJBQAwHQYJYIZIAWUDBAEqBBAzNrvqP8GdIqhbWqPrZmU1gIIB0DXIHl7U
            ojrWYLCG09J1MgTcJXMTzQ7+/iXlNCO4I8aJaaTQp0Hz3S1i1edIddiquMp0xypc
            fTkmpAPhM4lPsGu1qzUitd9lr58cgVywwtuEmDMIof4i7TTi/ga/W9xUM3KSYoNf
            Myffefji1XcjMSXwu69tl2Kic9DpSIvZ7C5QQ+Gc4h9KO8lexIbiULipO5uYlevs
            aJdAg4I+RVDll8zr6j0hy3hfBPDOy6Erm5TPXPokpbsRnZGqal5yzGrDbHa5OIRW
            8cuBd1W85i3Q6snlZzHfVDZVuLHoPdW+GHp1nc1A9ubXhYmK/PGJJDd2t0t8YwXk
            uI6ZCqhadsbQLWImLI5egeM+4KWBb2Zvb5aECwrc4tvpHR80lutRpNBXP/dmMz8o
            ziKRbWSvhlyP6RfsNzwMGJ1gcEAPhshvbRkEEulcWo7oZcjbdua0vuAMiAX2072B
            8coSlmU6YebtZkYce+0Hh6Lkao1ZGJmekH8mADld2H691cxrjPm0TvWYVe0FPSnC
            qP4BWhxAQ9jG9sJkO0fDqcDmU7aOsV0CbjOms6fuSXU/k6cwgute2JikqC0W0A7h
            HqluYJ7FX7c9OMeG15D8tGxqtpLQ0klJSZOJME0wMTANBglghkgBZQMEAgEFAAQg
            bUSLTSP56d3R5ELN5kiFmnNya9tkwouCzvlImo7TwnQEFKInrcazR+r+xlWJGfo1
            qONyBJcwAgInEA==
            """;
    static final char[] PASSWORD = "lesson".toCharArray();

    static KeyStore full() throws Exception {
        KeyStore ks = KeyStore.getInstance("PKCS12");
        ks.load(new ByteArrayInputStream(
                Base64.getMimeDecoder().decode(STORE)), PASSWORD);
        return ks;
    }

    static SSLContext serverContext() throws Exception {
        var keys = KeyManagerFactory.getInstance(
                KeyManagerFactory.getDefaultAlgorithm());
        keys.init(full(), PASSWORD);
        SSLContext ctx = SSLContext.getInstance("TLS");
        ctx.init(keys.getKeyManagers(), null, null);
        return ctx;
    }

    /** Trusts exactly one certificate. */
    static SSLContext trusting() throws Exception {
        KeyStore only = KeyStore.getInstance("PKCS12");
        only.load(null, null);
        only.setCertificateEntry("lesson", full().getCertificate("d"));
        var trust = TrustManagerFactory.getInstance(
                TrustManagerFactory.getDefaultAlgorithm());
        trust.init(only);
        SSLContext ctx = SSLContext.getInstance("TLS");
        ctx.init(null, trust.getTrustManagers(), null);
        return ctx;
    }

    static void serve(ServerSocket server) {
        while (!server.isClosed()) {
            try (Socket s = server.accept()) {
                s.getOutputStream().write("a secret\n".getBytes("UTF-8"));
            } catch (IOException e) {
                // the client did not want to talk to us
            }
        }
    }

    static void connect(SSLContext ctx, String name, int port) {
        try (Socket tcp = new Socket(
                InetAddress.getLoopbackAddress(), port);
             SSLSocket s = (SSLSocket) ctx.getSocketFactory()
                     .createSocket(tcp, name, port, true)) {
            s.setSoTimeout(5000);
            SSLParameters p = s.getSSLParameters();
            p.setEndpointIdentificationAlgorithm("HTTPS");  // the name!
            s.setSSLParameters(p);
            s.startHandshake();         // the certificate is checked here
            var in = new BufferedReader(new InputStreamReader(
                    s.getInputStream(), "UTF-8"));
            System.out.println(s.getSession().getProtocol()
                    + ": " + in.readLine());
        } catch (SSLException e) {
            System.out.println("refused: not trusted");
        } catch (IOException e) {
            System.out.println("failure: " + e.getMessage());
        }
    }

    public static void main(String[] args) throws Exception {
        try (ServerSocket server = serverContext()
                .getServerSocketFactory().createServerSocket(0, 50,
                        InetAddress.getLoopbackAddress())) {
            Thread thread = new Thread(() -> serve(server));
            thread.setDaemon(true);
            thread.start();
            int port = server.getLocalPort();
            connect(SSLContext.getDefault(), "localhost", port);
            connect(trusting(), "localhost", port);
            connect(trusting(), "bank.example", port);
        }
    }
}
```
```output
refused: not trusted
TLSv1.3: a secret
refused: not trusted
```

Both refusals happened before the client had read a single byte of data. That is exactly how it should be.

> [!WARNING]
> The line `setEndpointIdentificationAlgorithm("HTTPS")` is mandatory. On its own `SSLSocket` checks the chain but **does not compare the name**, and without this line the third connection would have succeeded. `HttpClient` and `HttpsURLConnection` do it for you, so for HTTPS use them rather than bare sockets.

For an ordinary site, `HttpClient` needs nothing at all: you write `https://` in the address, and everything described here happens by itself. If the server has a certificate of its own making, the context is passed to the client:

```java
HttpClient client = HttpClient.newBuilder()
        .sslContext(trusting())
        .build();
```

## Advice you must not follow

The error `PKIX path building failed: unable to find valid certification path to requested target` will happen to you one day too. A search will offer dozens of ready-made answers: a `TrustManager` with empty methods, a `HostnameVerifier` that always returns `true`. The error does indeed disappear. The whole third brick disappears with it.

After such a "fix" the traffic is still encrypted and the padlock is drawn, but the neighbour in the café is in the middle again, because *any* certificate is accepted. The worst part is that everything works, and nobody will notice until it is too late. Code that is "temporary, just for tests" makes it into releases with astonishing regularity.

What to do really depends on the cause:

- a development server with its own certificate: add *that* certificate to the trusted ones, as in `trusting()`. Android has Network Security Config for this, where a certificate can be allowed for the debug build only;
- the server does not send the intermediate certificate: fix the server's configuration. Browsers can often obtain it themselves, hence "but it works in the browser";
- the certificate has expired: check the clock of the device first, then the certificate;
- a very old device does not know a new root CA: add it to the app.

:::quiz
An app accepts any certificate, but "everything is encrypted with TLS 1.3, after all". Whom does that protect against?
- [ ] Everyone except the owner of the certificate authority
- [x] Only someone who listens passively and does not interfere
- [ ] Nobody, without a certificate encryption is not switched on
- [ ] An attacker in the middle, provided the keys are long
! The keys have been agreed on, and an outside listener does not know them. But someone who can change packets will simply show a certificate of their own and become one of the parties to the conversation. The length of the key has nothing to do with it: the attacker negotiates it honestly, only with you in place of the server.
:::

### Certificate pinning

There are many certificate authorities, and a mistake by any one of them makes it possible to issue a certificate for somebody else's domain. A bank's app can be stricter: it can **pin** the SHA-256 of its server's public key inside itself and refuse all others, no matter who signed them. The comparison looks like this (the keys here have just been created; in real life the fingerprint is computed in advance):

```java run
import java.security.*;
import java.util.*;

public class Main {
    static String pin(PublicKey key) throws Exception {
        byte[] hash = MessageDigest.getInstance("SHA-256")
                .digest(key.getEncoded());
        return Base64.getEncoder().encodeToString(hash);
    }

    public static void main(String[] args) throws Exception {
        KeyPairGenerator gen = KeyPairGenerator.getInstance("EC");
        gen.initialize(256);
        PublicKey current = gen.generateKeyPair().getPublic();
        PublicKey backup = gen.generateKeyPair().getPublic();
        PublicKey stranger = gen.generateKeyPair().getPublic();

        // these strings are baked into the app
        List<String> pins = List.of(pin(current), pin(backup));

        System.out.println("current:  " + pins.contains(pin(current)));
        System.out.println("backup:   " + pins.contains(pin(backup)));
        System.out.println("stranger: " + pins.contains(pin(stranger)));
    }
}
```
```output
current:  true
backup:   true
stranger: false
```

The server's key is taken from `s.getSession().getPeerCertificates()[0].getPublicKey()` after the handshake. Pinning *complements* the ordinary check and does not replace it: the chain, the validity period and the name are still verified.

The price is high. Change the key on the server while people have the old version on their phones, and the app stops working for all of them at once. So at least two keys are pinned, the current one and a backup, and replacement is planned ahead. For most programs the ordinary check is enough.

## What TLS does not hide

TLS protects the contents, not the very fact of the conversation. An observer still sees the IP address of the server, its name (it travels openly in ClientHello unless the new ECH extension is on), and the amount and time of the transfer. Moreover, TLS protects only the *road*. If the server stores passwords as plain text, the padlock in the browser will not help them.

:::exercise Signing a message
A payment system notifies your server of a payment and attaches a signature, so that you know it really is the payment system. The signature is the HMAC-SHA256 of the string `time.body` (the time in seconds, a dot, the body), written in lower-case hexadecimal digits. Complete two methods:

- `sign(key, text)` returns the HMAC-SHA256 in hexadecimal;
- `verify(key, time, body, signature, now)` returns `forged` if the signature does not match; `stale` if the signature is right but more than 300 seconds have passed since `time`; otherwise `accepted`.

The time check is needed so that a message intercepted some time ago cannot be sent again.

@hint `Mac.getInstance("HmacSHA256")`, `init(new SecretKeySpec(...))`, `doFinal(...)`.
@hint Check the signature first and only then the time: an unsigned time cannot be trusted.
@hint Compare strings with `MessageDigest.isEqual(a.getBytes(), b.getBytes())`.

```java starter
import java.security.MessageDigest;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

public class Main {
    static String sign(String key, String text) throws Exception {
        return "";   // TODO
    }

    static String verify(String key, long time, String body,
            String signature, long now) throws Exception {
        return "accepted";   // TODO
    }

    public static void main(String[] args) throws Exception {
        System.out.println(sign("Jefe",
                "what do ya want for nothing?"));
        String body = "{\"paid\":100}";
        String s = sign("key", "1000." + body);
        System.out.println(verify("key", 1000, body, s, 1060));
        System.out.println(verify("key", 1000,
                "{\"paid\":900}", s, 1060));
        System.out.println(verify("key", 1000, body, s, 9000));
        System.out.println(verify("key", 8990, body, s, 9000));
    }
}
```
```java solution
import java.security.MessageDigest;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

public class Main {
    static String sign(String key, String text) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(key.getBytes("UTF-8"), "HmacSHA256"));
        StringBuilder hex = new StringBuilder();
        for (byte b : mac.doFinal(text.getBytes("UTF-8")))
            hex.append(String.format("%02x", b));
        return hex.toString();
    }

    static String verify(String key, long time, String body,
            String signature, long now) throws Exception {
        String expected = sign(key, time + "." + body);
        if (!MessageDigest.isEqual(expected.getBytes(),
                signature.getBytes())) return "forged";
        return now - time > 300 ? "stale" : "accepted";
    }

    public static void main(String[] args) throws Exception {
        System.out.println(sign("Jefe",
                "what do ya want for nothing?"));
        String body = "{\"paid\":100}";
        String s = sign("key", "1000." + body);
        System.out.println(verify("key", 1000, body, s, 1060));
        System.out.println(verify("key", 1000,
                "{\"paid\":900}", s, 1060));
        System.out.println(verify("key", 1000, body, s, 9000));
        System.out.println(verify("key", 8990, body, s, 9000));
    }
}
```
```output
5bdcc146bf60754e6a042426089575c75a003f089d2739839dec58b964ec3843
accepted
forged
stale
forged
```
:::

## Summary

- TLS provides confidentiality, integrity and authenticity; without any one of the three the others are worth little.
- The shared key is agreed on in full view of everyone, and the server's signature protects against a man in the middle.
- A certificate ties a key to a name, and a chain leads to a root CA on your device. The chain, the validity period and the name are all checked.
- With the check turned off, encryption loses its point. Trust one specific certificate, not all of them.
- HMAC confirms that a message was composed by the owner of the shared key. Compare signatures with a constant-time method.

The connection is now secure. What remains is a question of scale: what do you do when there are ten thousand such connections at the same time?
