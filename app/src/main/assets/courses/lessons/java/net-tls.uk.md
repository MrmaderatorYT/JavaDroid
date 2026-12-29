# TLS, сертифікати та безпека з'єднання

Уявіть кав'ярню з безкоштовним Wi-Fi. Точку доступу поставив не власник, а чемний молодик із ноутбуком за сусіднім столиком, просто назвав її так само. Усі ваші пакети йдуть крізь його комп'ютер. Якщо програма говорить звичайним HTTP, він:

- **прочитає** пароль, бо це звичайний текст;
- **змінить** відповідь, дописавши до сторінки щось своє;
- **прикинеться** сервером і відповість сам, а справжній сервер навіть не дізнається, що ви приходили.

Це три різні напади, і потрібні проти них три різні захисти: **конфіденційність**, **цілісність** та **автентичність**. TLS (Transport Layer Security) дає всі три, а HTTPS — це той самий знайомий HTTP, загорнутий у TLS. У цьому уроці ми складемо TLS із цеглинок, щоб потім розуміти, що саме ламається, коли хтось радить «просто вимкнути перевірку».

## Цеглинка перша: відбиток

**Криптографічний хеш** перетворює будь-які дані на рядок сталої довжини. Для SHA-256 це 32 байти. Змініть один біт, і відбиток стане зовсім інший, а підібрати інші дані з тим самим відбитком практично неможливо:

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
        System.out.println(sha256("переказати 100").substring(0, 32));
        System.out.println(sha256("переказати 900").substring(0, 32));
        System.out.println(sha256("abc").substring(0, 32));
    }
}
```
```output
897b801846bbe4d29f855f83e788d9c7
5152fefe13308db9cdcea5d8e04beb5c
ba7816bf8f01cfea414140de5dae2223
```

Чи захистить такий відбиток від зміни в дорозі, якщо надіслати його разом із повідомленням? Від випадкової помилки так. Від молодика за сусіднім столиком ні: він змінить повідомлення й порахує новий хеш, адже формула відома всім.

Потрібен секрет. **HMAC** змішує дані з ключем, який знають лише двоє. Перерахувати його без ключа не вийде:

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
        byte[] shared = "спільна таємниця".getBytes("UTF-8");
        byte[] tag = hmac(shared, "переказати 100");

        System.out.println("цілий:     " + MessageDigest.isEqual(
                tag, hmac(shared, "переказати 100")));
        System.out.println("змінений:  " + MessageDigest.isEqual(
                tag, hmac(shared, "переказати 900")));
        byte[] guess = "вгадую ключ".getBytes("UTF-8");
        System.out.println("чужий ключ: " + MessageDigest.isEqual(
                tag, hmac(guess, "переказати 100")));
    }
}
```
```output
цілий:     true
змінений:  false
чужий ключ: false
```

> [!NOTE]
> Чому `MessageDigest.isEqual`, а не `Arrays.equals`? Звичайне порівняння зупиняється на першому хибному байті, тож за часом відповіді можна вгадувати підпис байт за байтом. `isEqual` витрачає однаковий час, хоч би де була розбіжність.

## Цеглинка друга: спільний ключ на очах у всіх

Шифрування з одним спільним ключем (**симетричне**, наприклад AES) швидке й надійне. Лишається дрібниця: як передати ключ, коли сусід усе чує?

Відповідь 1976 року виглядає як фокус. Обидві сторони вигадують по секретному числу, обмінюються *перетвореними* числами й отримують однаковий результат. Перетворити легко, а повернути назад за розумний час, коли числа великі, звичайні комп'ютери не вміють. Це **обмін Діффі — Геллмана**. Ось він на іграшкових числах:

```java run
BigInteger p = BigInteger.valueOf(2147483647);   // відоме всім
BigInteger g = BigInteger.valueOf(7);            // відоме всім

BigInteger ira = BigInteger.valueOf(918273);     // таємниця Іри
BigInteger max = BigInteger.valueOf(564738);     // таємниця Макса

BigInteger fromIra = g.modPow(ira, p);           // летить відкрито
BigInteger fromMax = g.modPow(max, p);           // летить відкрито

BigInteger keyIra = fromMax.modPow(ira, p);
BigInteger keyMax = fromIra.modPow(max, p);
System.out.println("ключі однакові: " + keyIra.equals(keyMax));
System.out.println("сусід бачив:    "
        + (fromIra.equals(keyIra) || fromMax.equals(keyIra)));
```
```output
ключі однакові: true
сусід бачив:    false
```

Іра порахувала (gᵐ)ⁱ, Макс (gⁱ)ᵐ, а це одне й те саме число. Сусід чув gⁱ та gᵐ, але щоб скористатися ними, треба знайти степінь. Для нашого маленького `p` комп'ютер упорається за секунди, для справжніх розмірів не впорається зовсім. (TLS тепер використовує той самий принцип на еліптичних кривих.)

Ключі нові для кожного з'єднання й не зберігаються ніде. Тому навіть якщо хтось роками записував ваш трафік, а потім украв сервер, старі розмови він не прочитає. Цю властивість називають прямою секретністю (forward secrecy).

## Цеглинка третя: а з ким я домовився?

Діффі — Геллман захищає від того, хто *слухає*. Але наш молодик стоїть **посередині** й може змінювати пакети. Він домовиться про ключ з Ірою від імені Макса, а з Максом від імені Іри, і буде перешифровувати все, читаючи кожне слово:

```text
Іра ◄══ ключ A ══► сусід ◄══ ключ B ══► Макс
             (читає й переписує)
```

Це атака **«людина посередині»** (man in the middle, MITM). Шифрування в ній бездоганне, просто зашифровано не для того. Бракує підтвердження особи.

Для цього існують ключі, що ходять парами. **Приватним** підписують, **відкритим** перевіряють підпис. Відкритий можна роздати всім, підробити підпис за ним не вийде:

```java run
import java.security.*;

public class Main {
    public static void main(String[] args) throws Exception {
        KeyPairGenerator gen = KeyPairGenerator.getInstance("EC");
        gen.initialize(256);
        KeyPair server = gen.generateKeyPair();

        byte[] message = "мій ключ: 7F03".getBytes("UTF-8");
        Signature signer = Signature.getInstance("SHA256withECDSA");
        signer.initSign(server.getPrivate());
        signer.update(message);
        byte[] signature = signer.sign();

        Signature check = Signature.getInstance("SHA256withECDSA");
        check.initVerify(server.getPublic());
        check.update(message);
        System.out.println("справжній: " + check.verify(signature));

        check.initVerify(server.getPublic());
        check.update("мій ключ: 6666".getBytes("UTF-8"));
        System.out.println("підмінений: " + check.verify(signature));
    }
}
```
```output
справжній: true
підмінений: false
```

Проблема перемістилася, але не зникла: звідки знати, що *відкритий ключ* справді належить банку? Його ж теж надіслали мережею.

### Сертифікат і ланцюг довіри

**Сертифікат** — це документ «відкритий ключ такий-то належить домену bank.example, дійсний до такого-то числа», підписаний третьою стороною, **центром сертифікації** (certificate authority, CA). Центр перевіряє, що домен справді контролює той, хто просить сертифікат.

А хто підтвердить ключ центру? Інший сертифікат, а того ще інший, і так до **кореневого**, підписаного власним ключем. Кореневим довіряють без доказів: їх сотня-півтори, і вони вже лежать у вашому Android, у браузері та в JDK (файл `cacerts`).

```text
кореневий CA          ← вже є у вашому пристрої
   │ підписав
проміжний CA          ← надсилає сервер
   │ підписав
bank.example          ← надсилає сервер
```

Клієнт іде цим ланцюжком знизу вгору. Кожен підпис має бути правильний, кожен строк чинний, а **ім'я в сертифікаті має збігатися з тим, до кого зверталися**. Останнє легко забути, а воно найважливіше: молодик за столиком теж може мати цілком законний сертифікат, але на свій власний домен.

:::quiz
Ви зайшли на `bank.example`, а сервер показав чинний сертифікат, підписаний відомим центром, але виданий для `evil.example`. Що має зробити клієнт?
- [ ] Прийняти: підпис центру справжній
- [ ] Прийняти, але показати, що сертифікат на інше ім'я
- [x] Розірвати з'єднання
- [ ] Звернутися до центру сертифікації за дозволом
! Підпис доводить лише, що ключ належить власникові `evil.example`. Саме з ним ви й розмовляєте, а не з банком. Без перевірки імені будь-хто з доменом за кілька доларів міг би видавати себе за кого завгодно.
:::

## Рукостискання TLS 1.3

Складімо все разом. Після звичайного рукостискання TCP клієнт і сервер роблять ще один обмін:

```text
клієнт                                сервер
  │ ── ClientHello ──────────────────► │
  │    половинка ключа, шифри, ім'я    │
  │                                    │
  │ ◄───────────────── ServerHello ─── │
  │                    половинка ключа │
  │ ═══ далі все зашифровано ════════  │
  │ ◄─ сертифікат, підпис розмови ──── │
  │                                    │
  │ (перевірка: ланцюг, ім'я, підпис)  │
  │ ── Finished + перший запит ──────► │
```

Сервер підписує своїм приватним ключем *увесь перебіг* рукостискання, разом із половинками ключа. Тому підмінити їх посередині вже не можна, підпис не зійдеться. Далі розмова йде симетричним шифром, зазвичай AES-GCM або ChaCha20-Poly1305, який заразом перевіряє цілісність кожного шматка.

Коштує це один додатковий RTT. TLS 1.2 потребував двох, а версії до 1.2 мають відомі слабкості, їх офіційно визнано застарілими, й сучасна Java їх вимкнула.

## TLS у Java

У коді все це ховається за сокетом. `SSLSocket` є підкласом `Socket`, потоки в нього ті самі, а про довіру дбає `SSLContext`. Для сервера потрібні сертифікат і приватний ключ. У прикладі їх вкладено просто в текст: це навчальний сертифікат на ім'я `localhost`, підписаний власним ключем, тому жоден пристрій йому не довіряє. Клієнт під'єднається тричі: з типовою довірою, з довірою саме до цього сертифіката й нарешті з довірою, але шукаючи інше ім'я.

```java run jvm
import java.io.*;
import java.net.*;
import java.security.KeyStore;
import java.util.*;
import javax.net.ssl.*;

public class Main {
    // сертифікат і ключ для localhost, лише для навчання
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

    /** Довіряє рівно одному сертифікату. */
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
                s.getOutputStream().write("таємниця\n".getBytes("UTF-8"));
            } catch (IOException e) {
                // клієнт не захотів із нами говорити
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
            p.setEndpointIdentificationAlgorithm("HTTPS");  // ім'я!
            s.setSSLParameters(p);
            s.startHandshake();         // тут перевіряють сертифікат
            var in = new BufferedReader(new InputStreamReader(
                    s.getInputStream(), "UTF-8"));
            System.out.println(s.getSession().getProtocol()
                    + ": " + in.readLine());
        } catch (SSLException e) {
            System.out.println("відмова: не довіряю");
        } catch (IOException e) {
            System.out.println("збій: " + e.getMessage());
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
відмова: не довіряю
TLSv1.3: таємниця
відмова: не довіряю
```

Обидві відмови трапилися до того, як клієнт прочитав бодай байт даних. Саме так і має бути.

> [!WARNING]
> Рядок `setEndpointIdentificationAlgorithm("HTTPS")` обов'язковий. Сам по собі `SSLSocket` перевіряє ланцюг, але **не порівнює ім'я**, і без цього рядка третє під'єднання вдалося б. `HttpClient` і `HttpsURLConnection` роблять це за вас, тож для HTTPS беріть їх, а не голі сокети.

Для звичайного сайту з `HttpClient` не треба нічого: пишете `https://` в адресі, і все описане відбувається саме. Якщо ж сервер має власний сертифікат, контекст передають клієнтові:

```java
HttpClient client = HttpClient.newBuilder()
        .sslContext(trusting())
        .build();
```

## Порада, яку не можна слухати

Помилка `PKIX path building failed: unable to find valid certification path to requested target` колись трапиться й вам. Пошук запропонує десятки готових відповідей: `TrustManager` із порожніми методами, `HostnameVerifier`, що завжди повертає `true`. Помилка справді зникає. Разом із нею зникає вся третя цеглинка.

Після такого «виправлення» трафік і далі зашифрований, замочок намальовано, але молодик у кав'ярні знову посередині, бо приймається *будь-який* сертифікат. Найгірше те, що все працює, і ніхто не помітить, доки не стане пізно. Код «тимчасово, для тестів» потрапляє в реліз із дивовижною сталістю.

Що робити насправді, залежить від причини:

- сервер розробника з власним сертифікатом — додайте *цей* сертифікат у довірені, як у `trusting()`. На Android для цього є Network Security Config, де сертифікат можна дозволити лише для налагоджувальної збірки;
- сервер не надсилає проміжного сертифіката — виправляйте налаштування сервера. Браузери часто вміють добути його самі, тому «в браузері ж працює»;
- строк минув — перевірте спершу годинник пристрою, потім сертифікат;
- дуже старий пристрій не знає нового кореневого CA — додайте його до застосунку.

:::quiz
Застосунок приймає будь-які сертифікати, але «ж усе зашифровано TLS 1.3». Від кого це захищає?
- [ ] Від усіх, крім власника центру сертифікації
- [x] Лише від того, хто пасивно слухає й не втручається
- [ ] Ні від кого, без сертифіката шифрування не вмикається
- [ ] Від нападника посередині, якщо ключі довгі
! Ключі узгоджено, і сторонній слухач їх не знає. Але той, хто може змінювати пакети, просто покаже власний сертифікат і стане однією зі сторін розмови. Довжина ключа тут ні до чого: він домовляється про нього чесно, лише з вами замість сервера.
:::

### Certificate pinning

Центрів сертифікації багато, і помилка будь-якого з них дозволяє видати сертифікат на чужий домен. Застосунок банку може бути суворішим: **закріпити** (pin) у собі SHA-256 відкритого ключа свого сервера й відмовлятися від решти, хоч би хто їх підписав. Порівняння виглядає так (ключі тут щойно створені, у житті відбиток обчислюють заздалегідь):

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

        // ці рядки зашито в застосунок
        List<String> pins = List.of(pin(current), pin(backup));

        System.out.println("чинний:   " + pins.contains(pin(current)));
        System.out.println("запасний: " + pins.contains(pin(backup)));
        System.out.println("чужий:    " + pins.contains(pin(stranger)));
    }
}
```
```output
чинний:   true
запасний: true
чужий:    false
```

Ключ сервера беруть із `s.getSession().getPeerCertificates()[0].getPublicKey()` після рукостискання. Закріплення *доповнює* звичайну перевірку, а не замінює її: ланцюг, строк та ім'я перевіряють і далі.

Ціна висока. Поміняли ключ на сервері, а в людей на телефонах стара версія, і застосунок перестає працювати в усіх водночас. Тому закріплюють щонайменше два ключі, чинний і запасний, та наперед планують заміну. Для більшості програм звичайної перевірки досить.

## Чого TLS не приховує

TLS захищає вміст, а не сам факт розмови. Спостерігач і далі бачить IP-адресу сервера, його ім'я (воно йде в ClientHello відкрито, якщо не ввімкнено нове розширення ECH), обсяг і час передавання. А ще TLS захищає лише *дорогу*. Якщо сервер зберігає паролі відкритим текстом, замочок у браузері їм не допоможе.

:::exercise Підпис повідомлення
Платіжна система повідомляє ваш сервер про оплату й додає підпис, щоб ви знали, що це справді вона. Підпис — це HMAC-SHA256 від рядка `час.тіло` (час у секундах, крапка, тіло), записаний малими шістнадцятковими цифрами. Допишіть два методи:

- `sign(key, text)` повертає HMAC-SHA256 у шістнадцятковому вигляді;
- `verify(key, time, body, signature, now)` повертає `підроблено`, якщо підпис не збігається; `застаріло`, якщо підпис правильний, але від `time` минуло понад 300 секунд; інакше `прийнято`.

Перевірка часу потрібна, щоб перехоплене колись повідомлення не можна було надіслати ще раз.

@hint `Mac.getInstance("HmacSHA256")`, `init(new SecretKeySpec(...))`, `doFinal(...)`.
@hint Спершу перевіряйте підпис і лише потім час: непідписаному часові вірити не можна.
@hint Рядки порівнюйте через `MessageDigest.isEqual(a.getBytes(), b.getBytes())`.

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
        return "прийнято";   // TODO
    }

    public static void main(String[] args) throws Exception {
        System.out.println(sign("Jefe",
                "what do ya want for nothing?"));
        String body = "{\"paid\":100}";
        String s = sign("ключ", "1000." + body);
        System.out.println(verify("ключ", 1000, body, s, 1060));
        System.out.println(verify("ключ", 1000,
                "{\"paid\":900}", s, 1060));
        System.out.println(verify("ключ", 1000, body, s, 9000));
        System.out.println(verify("ключ", 8990, body, s, 9000));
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
                signature.getBytes())) return "підроблено";
        return now - time > 300 ? "застаріло" : "прийнято";
    }

    public static void main(String[] args) throws Exception {
        System.out.println(sign("Jefe",
                "what do ya want for nothing?"));
        String body = "{\"paid\":100}";
        String s = sign("ключ", "1000." + body);
        System.out.println(verify("ключ", 1000, body, s, 1060));
        System.out.println(verify("ключ", 1000,
                "{\"paid\":900}", s, 1060));
        System.out.println(verify("ключ", 1000, body, s, 9000));
        System.out.println(verify("ключ", 8990, body, s, 9000));
    }
}
```
```output
5bdcc146bf60754e6a042426089575c75a003f089d2739839dec58b964ec3843
прийнято
підроблено
застаріло
підроблено
```
:::

## Підсумок

- TLS дає конфіденційність, цілісність і автентичність; без будь-якої з трьох решта мало чого варта.
- Спільний ключ узгоджують на очах у всіх, а від людини посередині захищає підпис сервера.
- Сертифікат зв'язує ключ з іменем, ланцюг веде до кореневого CA у вашому пристрої. Перевіряють і ланцюг, і строк, і ім'я.
- Вимкнена перевірка лишає шифрування без сенсу. Довіряйте конкретному сертифікату, а не всім.
- HMAC підтверджує, що повідомлення склав власник спільного ключа. Порівнюйте підписи методом зі сталим часом.

З'єднання тепер надійне. Лишилося питання масштабу: що робити, коли таких з'єднань десять тисяч одночасно?
