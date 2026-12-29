# Randomness, hashes and basic cryptography

You are making an app with prize draws. The program draws numbers, people win prizes. One day a certain user starts winning every time. The server has not been broken into, nobody has been in the database. That user simply looked at your two previous numbers and calculated the third:

```java run
import java.util.*;

public class Main {
    static final long MASK = (1L << 48) - 1;

    static long step(long state) {
        return (state * 0x5DEECE66DL + 0xB) & MASK;
    }

    public static void main(String[] args) {
        Random lottery = new Random();      // nobody knows the seed
        int first = lottery.nextInt();      // everyone saw these two numbers
        int second = lottery.nextInt();

        // 32 high bits of the state are visible, try all 16 low ones
        List<Integer> guesses = new ArrayList<>();
        for (int low = 0; low < 1 << 16; low++) {
            long state = ((long) first << 16 | low) & MASK;
            state = step(state);
            if ((int) (state >>> 16) == second) {
                guesses.add((int) (step(state) >>> 16));
            }
        }
        int third = lottery.nextInt();
        System.out.println("third number guessed: "
                + guesses.contains(third));
    }
}
```
```output
third number guessed: true
```

Run it as many times as you like: the answer is always `true`, and it is worked out in an instant. In this lesson we find out why that happened and where real randomness is, and then from randomness and hashes we build the things security rests on: passwords, tokens, encryption.

## Randomness that is not there

A processor executes instructions and gives the same result for the same data. It has nothing to toss a coin with. So `Random` is honestly called a generator of **pseudorandom** numbers: it takes a number, its **state**, grinds it through a formula and gives part of it away. The formula in `Random` is written right in the Javadoc, and you have just seen it:

```text
new state = (state × 0x5DEECE66D + 0xB) mod 2⁴⁸
nextInt() = the high 32 bits of the new state
```

This is a **linear congruential generator** (LCG), an idea from the middle of the last century. Fast, uniform and not mysterious at all. If 32 bits of a 48-bit state are visible, 16 remain unknown, that is, 65,536 possibilities. Those are what the loop goes through.

The initial state is called the **seed**. The same seed gives the same sequence on any device, and the specification guarantees it:

```java run
Random a = new Random(42);
Random b = new Random(42);
System.out.println(a.nextInt(100) + " " + a.nextInt(100));
System.out.println(b.nextInt(100) + " " + b.nextInt(100));
```
```output
30 63
30 63
```

For tests and games this is a gift: seed 42 will always build the same level, and a bug once caught can be reproduced. For a lottery it is a death sentence.

> [!WARNING]
> Do not make a random index with `Math.abs(random.nextInt()) % n`. First, `Math.abs(Integer.MIN_VALUE)` is negative, so on average once in four billion calls the index may come out negative. Second, the number of possible values does not divide evenly by most `n`, so some remainders will turn up slightly more often. `random.nextInt(n)` takes care of both.

### Whom to invite

Java has several generators, and they are for different things:

| Class | What it is for |
|---|---|
| `Random` | games, simulations, tests with a seed |
| `ThreadLocalRandom` | the same from many threads, without fighting over shared state |
| `RandomGenerator` | the common interface since Java 17, modern algorithms |
| `SecureRandom` | anything someone might want to guess |

`Random` shares one atomic state between threads, so under load they jostle for it. `ThreadLocalRandom.current()` gives each thread its own. And through `RandomGenerator` you can take another algorithm by name, `SplittableRandom` for one: it is faster than `Random` and passes tests that `Random` fails. A full JDK 21 also has a whole family of L64X128, L128X256 and others with longer periods, but in JDK 21 it lives in a separate module, `jdk.random`, which the JVM embedded in this app does not have.

```java run jvm
import java.util.random.*;

public class Main {
    static int sum(RandomGenerator dice) {
        return dice.nextInt(1, 7) + dice.nextInt(1, 7);
    }

    public static void main(String[] args) {
        RandomGenerator modern =
                RandomGenerator.of("SplittableRandom");
        int[] seen = new int[13];
        for (int i = 0; i < 36_000; i++) seen[sum(modern)]++;
        for (int s = 2; s <= 12; s++) {
            System.out.println(s + "\t" + "#".repeat(seen[s] / 200));
        }
    }
}
```
```output any
2	#####
3	##########
4	##############
5	####################
6	#########################
7	#############################
8	########################
9	####################
10	###############
11	##########
12	#####
```

Better does not mean unpredictable. For secrets there is only `SecureRandom`. It takes its seed from the operating system, which gathers real disorder: the time between interrupts, the noise of a hardware generator. And its formula is built so that the numbers already given out do not let anyone calculate the next ones. A password reset token is made like this:

```java run
import java.security.SecureRandom;
import java.util.Base64;

public class Main {
    private static final SecureRandom RANDOM = new SecureRandom();

    static String token() {
        byte[] bytes = new byte[32];        // 256 bits
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding()
                .encodeToString(bytes);
    }

    public static void main(String[] args) {
        System.out.println(token());
        System.out.println(token());
    }
}
```
```output any
rHe7E8TRxC-PYkaadliE3uxrv2tcbaFVvg-hdOy8YpE
aCWkRnSjX_CFSE21mPEkFZUcPdYFWsnCdYPW3i-1Ea8
```

Do not seed `SecureRandom` yourself, and do not worry about speed: for tokens it is more than enough.

:::quiz
A site generates a password reset code with `new Random(System.currentTimeMillis()).nextInt(1_000_000)`. What is the worst thing here?
- [ ] Different people may get the same code
- [ ] `nextInt` will sometimes return a negative number
- [x] An attacker knows the approximate time of the request and can try the seeds in seconds
- [ ] You cannot create a new `Random` every time, it is slow
! The seed here is the millisecond when the button was pressed. Whoever requested a code for someone else's address knows that moment to within a second or two, which leaves a few thousand possibilities. Repeats are possible, but they do not give access to the account in question. `nextInt(n)` is never negative.
:::

## A hash: a fingerprint

You know `hashCode`: 32 bits for looking things up in a table. Collisions happen, and making them on purpose is not hard. A **cryptographic hash** solves a different problem. It turns any data into a short fingerprint for which three promises hold:

- the data cannot be recovered from the fingerprint;
- other data cannot be found to match an existing fingerprint;
- it is impossible to find even two arbitrary pieces of data with the same fingerprint.

"Impossible" here means "the lifetime of the Universe is not long enough". The workhorse is SHA-256, a fingerprint of 256 bits:

```java run
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

public class Main {
    static byte[] sha256(String text) throws Exception {
        return MessageDigest.getInstance("SHA-256")
                .digest(text.getBytes(StandardCharsets.UTF_8));
    }

    static String hex(byte[] bytes) {
        StringBuilder out = new StringBuilder();
        for (byte b : bytes) {
            out.append(Character.forDigit(b >> 4 & 15, 16));
            out.append(Character.forDigit(b & 15, 16));
        }
        return out.toString();
    }

    public static void main(String[] args) throws Exception {
        byte[] a = sha256("Java");
        byte[] b = sha256("java");
        System.out.println(hex(a));
        System.out.println(hex(b));
        int different = 0;
        for (int i = 0; i < a.length; i++) {
            different += Integer.bitCount((a[i] ^ b[i]) & 0xFF);
        }
        System.out.println("different bits: " + different + " of 256");
    }
}
```
```output
c1ba60ce13586503a21a05e9ef0bb959f1ba74a1d37bcfcbf5fc6bfb548f684d
38a0963a6364b09ad867aa9a66c6d009673c21e182015461da236ec361877f77
different bits: 131 of 256
```

(We wrote the `hex` method to see shifts at work. JDK 17 has a ready-made `HexFormat.of().formatHex(bytes)` for this.)

One letter changed its case, and about half of the bits came out different. This is the **avalanche effect**: similar data gives completely dissimilar fingerprints, and a fingerprint does not tell you whether you are close to the target.

What is it for? To check that a file was downloaded undamaged. To recognise identical files without comparing them. Git names its commits this way, and build tools determine whether an input has changed. The old MD5 and SHA-1 are no longer fit for security: people have learnt to construct collisions for them on purpose.

## Passwords

You cannot store passwords in plain text: one day the database will be stolen, and people will suffer not only on your site, because they use the same password everywhere. The first thing that comes to mind is to store a SHA-256 hash. It cannot be reversed, after all!

And it does not have to be. The attacker takes a list of a million popular passwords, computes the hash of each and compares. SHA-256 was designed to be *fast*: a graphics card computes billions of them per second. Worse, identical passwords have identical hashes, so by cracking one the attacker opens the accounts of everyone who chose `qwerty`.

There are two techniques against this, and you need both.

**Salt** is random bytes, different for every user. They are mixed into the password and stored next to it, without being hidden. Now identical passwords give different hashes, and the list has to be gone through separately for each person.

**Slowness.** Instead of one iteration, hundreds of thousands are done. You wait a quarter of a second when you log in and do not notice, while every attempt costs the attacker just as much. An algorithm that does this is called a key derivation function, and the JDK has **PBKDF2**:

```java run
import java.security.*;
import java.util.*;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;

public class Main {
    static final int ROUNDS = 20_000;   // far more in real life

    static byte[] derive(char[] password, byte[] salt, int rounds)
            throws GeneralSecurityException {
        var spec = new PBEKeySpec(password, salt, rounds, 256);
        return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                .generateSecret(spec).getEncoded();
    }

    static String store(String password)
            throws GeneralSecurityException {
        byte[] salt = new byte[16];
        new SecureRandom().nextBytes(salt);
        var b64 = Base64.getEncoder();
        return ROUNDS + ":" + b64.encodeToString(salt) + ":"
                + b64.encodeToString(derive(
                        password.toCharArray(), salt, ROUNDS));
    }

    static boolean verify(String password, String stored)
            throws GeneralSecurityException {
        String[] p = stored.split(":");
        var b64 = Base64.getDecoder();
        byte[] actual = derive(password.toCharArray(),
                b64.decode(p[1]), Integer.parseInt(p[0]));
        return MessageDigest.isEqual(b64.decode(p[2]), actual);
    }

    public static void main(String[] args) throws Exception {
        String olia = store("cherry-7");
        String ivan = store("cherry-7");
        System.out.println("identical records? " + olia.equals(ivan));
        System.out.println(verify("cherry-7", olia));
        System.out.println(verify("cherry-8", olia));
    }
}
```
```output
identical records? false
true
false
```

Some details here are no accident. The number of iterations is stored in the record itself: in two years you will raise it, and the old passwords can still be checked. OWASP's recommendation for PBKDF2 with SHA-256 is 600,000 iterations; we took fewer so as not to slow the lesson down. And the comparison is done by `MessageDigest.isEqual`, because `Arrays.equals` may stop at the first difference, and the response time then hints at how many bytes have already been guessed.

> [!TIP]
> If you can use a library, use Argon2 or bcrypt. PBKDF2 needs only computation, and a graphics card has a sea of that. Argon2 also demands a lot of memory for every attempt, which makes mass guessing genuinely more expensive.

:::quiz
The database was stolen together with the salts. Has the salt lost its purpose?
- [ ] Yes, it should have been stored separately and kept secret
- [x] No: the guessing still has to be done separately for every user
- [ ] No, because the salt cannot be read without the administrator's password
- [ ] Yes, now the hashes can be unrolled back
! A salt is assumed to be known from the start. Its job is to give identical passwords different hashes and make tables computed in advance useless. A hash cannot be unrolled, with the salt or without it; it can only be guessed by trying.
:::

## Base64 is not a cipher

The string `cXdlcnR5` looks mysterious, and every now and then somebody "protects" a password in the settings with it. Let us see how long the defence holds:

```java run
String secret = "cGFzc3dvcmQ6IGNoZXJyeQ==";
byte[] bytes = Base64.getDecoder().decode(secret);
System.out.println(new String(bytes, StandardCharsets.UTF_8));
```
```output
password: cherry
```

**Base64** is an *encoding*: every three bytes are written as four safe characters, so that binary data survives a journey through text. There is no key, so there is no secret either. Tell three words apart:

- **encoding** changes the form, and anyone can change it back;
- **encryption** can be reversed only by whoever has the key;
- **hashing** can be reversed by nobody.

## Encryption: AES-GCM

When data has to be hidden and read later, you take a cipher. The standard is **AES** with a 256-bit key. It encrypts in blocks of 16 bytes, and how the blocks are joined is determined by the *mode*, which is where everyone gets burnt. `Cipher.getInstance("AES")` without further details gives you the ECB mode, in which identical blocks are encrypted identically, so outlines remain visible in an encrypted picture.

The right choice today is **GCM**. It not only hides the data but also adds a tag that reveals the slightest forgery:

```java run
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.Arrays;
import javax.crypto.*;
import javax.crypto.spec.GCMParameterSpec;

public class Main {
    static final int NONCE = 12;            // bytes
    static final int TAG = 128;             // bits

    static byte[] encrypt(SecretKey key, String text)
            throws GeneralSecurityException {
        byte[] nonce = new byte[NONCE];
        new SecureRandom().nextBytes(nonce);
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.ENCRYPT_MODE, key,
                new GCMParameterSpec(TAG, nonce));
        byte[] body = c.doFinal(text.getBytes(StandardCharsets.UTF_8));
        byte[] all = Arrays.copyOf(nonce, NONCE + body.length);
        System.arraycopy(body, 0, all, NONCE, body.length);
        return all;                         // nonce | ciphertext | tag
    }

    static String decrypt(SecretKey key, byte[] all)
            throws GeneralSecurityException {
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.DECRYPT_MODE, key,
                new GCMParameterSpec(TAG, all, 0, NONCE));
        byte[] body = c.doFinal(all, NONCE, all.length - NONCE);
        return new String(body, StandardCharsets.UTF_8);
    }

    public static void main(String[] args) throws Exception {
        KeyGenerator generator = KeyGenerator.getInstance("AES");
        generator.init(256);
        SecretKey key = generator.generateKey();

        byte[] box = encrypt(key, "meeting at seven");
        System.out.println("length: " + box.length);
        System.out.println(decrypt(key, box));

        box[20] ^= 1;                       // one bit on the way
        try {
            System.out.println(decrypt(key, box));
        } catch (AEADBadTagException e) {
            System.out.println("forgery, not reading it");
        }
    }
}
```
```output
length: 44
meeting at seven
forgery, not reading it
```

Let us add up the length: 12 bytes of **nonce**, 16 bytes of text in UTF-8 and 16 bytes of tag. A nonce is a number that is used *exactly once* for a given key; the usual way to remember the name is *number used once*. It is not secret and travels together with the message, but it has no right to repeat.

> [!DEEP]
> Why is a repeat so dangerous? Internally GCM produces a long pseudorandom ribbon from the key and the nonce and lays it over the text with XOR. Two messages with the same nonce are covered with the same ribbon. The attacker XORs the two ciphertexts, the ribbon cancels out, and what remains is the XOR of the two *plaintexts*, from which words can be teased out by guessing. On top of that, a repeat makes it possible to forge tags. Hence the rule: a new `SecureRandom` nonce for every call to `encrypt`.

And where do you keep the key? Certainly not in the code: `javap` or any decompiler will get it out in a minute. On a server, in environment variables or a dedicated secret store; on Android, in the Android Keystore system, which can encrypt without showing the key even to your own program.

:::quiz
An app encrypts notes with AES-GCM and takes a nonce of twelve zeros every time: "the key is secret, and the nonce isn't hidden anyway". What is wrong?
- [ ] Nothing: a nonce really is not a secret
- [ ] Even the owner will not be able to decrypt the notes
- [ ] AES will refuse to work with a zero nonce
- [x] A repeated nonce lets someone compare the ciphertexts of the notes and uncover the texts
! "Not secret" does not mean "can be anything". There is one condition: it must not repeat with the same key. Technically everything will work: the JDK notices a repeat only within one `Cipher` object, and we create a new one every time. The gift goes to the attacker.
:::

## UUID: a name without a registrar

Sometimes you need not a secret but simply a unique number that does not have to be agreed with anyone. `UUID.randomUUID()` takes 122 random bits (6 more are occupied by service marks). For the probability of even a single collision to reach one half, you would have to create roughly 2.7 · 10¹⁸ such numbers.

```java run
UUID id = UUID.randomUUID();
System.out.println(id.toString().length());
System.out.println("version " + id.version());

byte[] name = "clinic".getBytes(StandardCharsets.UTF_8);
System.out.println(UUID.nameUUIDFromBytes(name)
        .equals(UUID.nameUUIDFromBytes(name)));
```
```output
36
version 4
true
```

Version 4 is random; version 3 (`nameUUIDFromBytes`) is derived from data with MD5 and is always the same for the same data. A UUID is an *identifier*. It ends up in addresses, logs and emails, so it should not serve as a pass.

## Do not invent your own cryptography

Every programmer has at least once come up with a cipher of their own that they could not break. That proves nothing: what matters is whether *others* can break it. Our lottery example looked reliable too, until someone read the Javadoc. Standard algorithms have gone through decades of public attacks, and most modern break-ins do not touch the mathematics at all: the culprits are a repeated nonce, a key in the code, `Random` instead of `SecureRandom`, a forgotten certificate check.

So take what is ready, and at as high a level as possible: TLS for the network, Argon2 or PBKDF2 for passwords, AES-GCM for data. And leave inventions of your own for the weekend.

:::exercise A signed ticket
A server issues its clients a ticket like `olia;admin=false`. When a client returns it with the next request, the server wants to be sure that nothing in it has been changed. The contents need not be hidden, but a forgery must be noticed. For this there is **HMAC**, a hash with a key: only whoever has the key can compute it.

Write two methods. `sign(text)` returns `text`, a dot and the HMAC-SHA256 of the text in Base64 (the encoder `Base64.getUrlEncoder().withoutPadding()`). `open(ticket)` returns the text if the signature is correct, and the string `forgery` if it is not or if there is no dot. Compare the signatures in constant time.

@hint The method `mac` is ready; it returns the bytes of the signature for a text.
@hint A dot may occur in the text too, so look for the last one: `ticket.lastIndexOf('.')`.
@hint Do not decode someone else's Base64, it may be corrupted. It is simpler to sign the text again and compare the bytes of the strings with `MessageDigest.isEqual`.

```java starter
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.Base64;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

public class Main {
    static final byte[] KEY = "for this lesson only"
            .getBytes(StandardCharsets.UTF_8);

    static byte[] mac(String text) throws GeneralSecurityException {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(KEY, "HmacSHA256"));
        return mac.doFinal(text.getBytes(StandardCharsets.UTF_8));
    }

    static String sign(String text) throws GeneralSecurityException {
        return text;            // TODO
    }

    static String open(String ticket) throws GeneralSecurityException {
        return ticket;          // TODO
    }

    public static void main(String[] args) throws Exception {
        String ticket = sign("olia;admin=false");
        System.out.println(ticket.length());
        System.out.println(open(ticket));
        System.out.println(open(ticket.replace("false", "true")));
        System.out.println(open(ticket + "x"));
        System.out.println(open("olia"));
        System.out.println(open(sign("version 2.5")));
    }
}
```
```java solution
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.Base64;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

public class Main {
    static final byte[] KEY = "for this lesson only"
            .getBytes(StandardCharsets.UTF_8);

    static byte[] mac(String text) throws GeneralSecurityException {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(KEY, "HmacSHA256"));
        return mac.doFinal(text.getBytes(StandardCharsets.UTF_8));
    }

    static String sign(String text) throws GeneralSecurityException {
        return text + "." + Base64.getUrlEncoder().withoutPadding()
                .encodeToString(mac(text));
    }

    static String open(String ticket) throws GeneralSecurityException {
        int dot = ticket.lastIndexOf('.');
        if (dot < 0) return "forgery";
        String text = ticket.substring(0, dot);
        boolean same = MessageDigest.isEqual(
                sign(text).getBytes(StandardCharsets.UTF_8),
                ticket.getBytes(StandardCharsets.UTF_8));
        return same ? text : "forgery";
    }

    public static void main(String[] args) throws Exception {
        String ticket = sign("olia;admin=false");
        System.out.println(ticket.length());
        System.out.println(open(ticket));
        System.out.println(open(ticket.replace("false", "true")));
        System.out.println(open(ticket + "x"));
        System.out.println(open("olia"));
        System.out.println(open(sign("version 2.5")));
    }
}
```
```output
60
olia;admin=false
forgery
forgery
forgery
version 2.5
```
:::

## Summary

- `Random` is predictable: from two numbers it has given out, all the following ones can be calculated. For secrets there is `SecureRandom`.
- A cryptographic hash gives a fingerprint from which the data cannot be recovered. SHA-256 is good for integrity, but not for passwords.
- Passwords are stored as a slow hash with a random salt: Argon2, bcrypt or PBKDF2.
- Base64 hides nothing. AES-GCM does, provided the nonce never repeats with the same key.
- HMAC and the GCM tag protect against forgery, TLS protects the journey. We do not invent algorithms of our own.

Keys are best kept not in the code but in environment variables. What those are, and what else a program can find out about the world around it, we will see next.
