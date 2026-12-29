# Випадковість, хеші та основи криптографії

Ви робите застосунок із розіграшами. Програма тягне числа, люди виграють призи. Одного дня якийсь користувач починає вигравати щоразу. Сервер не зламано, у базу ніхто не лазив. Він просто подивився на два ваші попередні числа й порахував третє:

```java run
import java.util.*;

public class Main {
    static final long MASK = (1L << 48) - 1;

    static long step(long state) {
        return (state * 0x5DEECE66DL + 0xB) & MASK;
    }

    public static void main(String[] args) {
        Random lottery = new Random();      // зерна ніхто не знає
        int first = lottery.nextInt();      // ці два числа побачили всі
        int second = lottery.nextInt();

        // видно 32 старші біти стану, 16 молодших переберемо
        List<Integer> guesses = new ArrayList<>();
        for (int low = 0; low < 1 << 16; low++) {
            long state = ((long) first << 16 | low) & MASK;
            state = step(state);
            if ((int) (state >>> 16) == second) {
                guesses.add((int) (step(state) >>> 16));
            }
        }
        int third = lottery.nextInt();
        System.out.println("вгадали третє число: "
                + guesses.contains(third));
    }
}
```
```output
вгадали третє число: true
```

Запускайте скільки завгодно: відповідь завжди `true`, і рахується вона за мить. У цьому уроці розберемося, чому так сталося, де випадковість справжня, а потім із неї та з хешів складемо речі, на яких тримається безпека: паролі, токени, шифрування.

## Випадковість, якої немає

Процесор виконує інструкції, і на однакових даних дає однаковий результат. Кинути монету йому нічим. Тому `Random` чесно називають генератором **псевдовипадкових** чисел: він бере число-**стан**, перемелює його за формулою й віддає частину. Формула в `Random` записана просто в Javadoc, і ви її щойно бачили:

```text
новий стан = (стан × 0x5DEECE66D + 0xB) mod 2⁴⁸
nextInt()  = старші 32 біти нового стану
```

Це **лінійний конгруентний генератор** (LCG), ідея середини минулого століття. Швидкий, рівномірний і зовсім не таємничий. Якщо видно 32 біти стану з 48, то невідомих лишається 16, тобто 65 536 варіантів. Саме їх і перебирає цикл.

Початковий стан звуть **зерном** (seed). Однакове зерно дає однакову послідовність на будь-якому пристрої, і це гарантовано специфікацією:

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

Для тестів і для ігор це дар: зерно 42 завжди побудує той самий рівень, і впійману помилку можна відтворити. Для лотереї — вирок.

> [!WARNING]
> Не робіть випадкового індексу через `Math.abs(random.nextInt()) % n`. По-перше, `Math.abs(Integer.MIN_VALUE)` від'ємний, і в середньому раз на чотири мільярди викликів індекс може вийти від'ємним. По-друге, кількість можливих чисел не ділиться націло на більшість `n`, тож деякі залишки випадатимуть трохи частіше. `random.nextInt(n)` враховує обидві речі.

### Кого запросити

У Java кілька генераторів, і вони для різного:

| Клас | Для чого |
|---|---|
| `Random` | ігри, моделі, тести із зерном |
| `ThreadLocalRandom` | те саме з багатьох потоків, без боротьби за спільний стан |
| `RandomGenerator` | спільний інтерфейс із Java 17, сучасні алгоритми |
| `SecureRandom` | усе, що хтось може захотіти вгадати |

`Random` ділить один атомарний стан між потоками, тож під навантаженням вони штовхаються за нього. `ThreadLocalRandom.current()` дає кожному потоку власний. А через `RandomGenerator` можна взяти інший алгоритм за назвою, наприклад `SplittableRandom`: він швидший за `Random` і проходить тести, на яких той провалюється. Повний JDK 21 має ще й ціле сімейство L64X128, L128X256 та інших із довшим періодом, але в JDK 21 воно живе в окремому модулі `jdk.random`, якого у вбудованій JVM цього застосунку немає.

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

Якісніший не означає непередбачуваний. Для секретів є тільки `SecureRandom`. Він бере зерно з операційної системи, а та збирає справжній безлад: час між перериваннями, шум апаратного генератора. І його формулу побудовано так, що за вже виданими числами неможливо обчислити наступні. Токен для відновлення пароля роблять ось так:

```java run
import java.security.SecureRandom;
import java.util.Base64;

public class Main {
    private static final SecureRandom RANDOM = new SecureRandom();

    static String token() {
        byte[] bytes = new byte[32];        // 256 бітів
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

Не сійте `SecureRandom` власним зерном і не бійтеся за швидкість: на токени її вистачить із надлишком.

:::quiz
Сайт генерує код відновлення пароля через `new Random(System.currentTimeMillis()).nextInt(1_000_000)`. Що тут найгірше?
- [ ] Коди можуть повторюватися в різних людей
- [ ] `nextInt` інколи поверне від'ємне число
- [x] Нападник знає приблизний час запиту й перебере зерна за секунди
- [ ] `Random` не можна створювати щоразу заново, це повільно
! Зерно тут — мілісекунда, коли натиснули кнопку. Хто сам замовив код для чужої адреси, знає цю мить із точністю до секунди-двох, тобто має кілька тисяч варіантів. Повтори можливі, проте вони не дають доступу до потрібного облікового запису. `nextInt(n)` від'ємним не буває.
:::

## Хеш: відбиток пальця

`hashCode` ви знаєте: 32 біти для пошуку в таблиці. Збіги трапляються, і підібрати їх навмисно нескладно. **Криптографічний хеш** розв'язує іншу задачу. Він робить із будь-яких даних короткий відбиток, для якого виконуються три обіцянки:

- за відбитком неможливо відновити дані;
- до готового відбитка неможливо підібрати інші дані;
- неможливо знайти навіть двоє довільних даних з однаковим відбитком.

«Неможливо» тут означає «не вистачить часу існування Всесвіту». Робоча конячка — SHA-256, відбиток на 256 бітів:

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
        System.out.println("різних бітів: " + different + " з 256");
    }
}
```
```output
c1ba60ce13586503a21a05e9ef0bb959f1ba74a1d37bcfcbf5fc6bfb548f684d
38a0963a6364b09ad867aa9a66c6d009673c21e182015461da236ec361877f77
різних бітів: 131 з 256
```

(Метод `hex` ми написали, щоб побачити роботу зсувів. У JDK 17 для цього є готовий `HexFormat.of().formatHex(bytes)`.)

Одна літера змінила регістр, а інакшою стала приблизно половина бітів. Це **лавинний ефект**: схожі дані дають зовсім не схожі відбитки, і за відбитком не зрозуміти, чи близько ви до мети.

Навіщо він потрібен? Перевірити, що файл завантажився неушкодженим. Упізнати однакові файли, не порівнюючи їх. Git називає так свої коміти, а системи збирання визначають, чи змінився вхід. Старі MD5 і SHA-1 для безпеки вже не годяться: збіги для них навчилися будувати навмисно.

## Паролі

Зберігати паролі відкритим текстом не можна: базу колись украдуть, і люди постраждають не лише у вас, бо пароль у них скрізь той самий. Перше, що спадає на думку, — зберігати SHA-256. Назад же не відновити!

Відновлювати й не треба. Нападник візьме список із мільйона популярних паролів, порахує хеш кожного і порівняє. SHA-256 створювали *швидким*, відеокарта рахує мільярди таких за секунду. Гірше: однакові паролі мають однакові хеші, тож зламавши один, він відкриває всіх, хто обрав `qwerty`.

Проти цього є два прийоми, і потрібні обидва.

**Сіль** (salt) — випадкові байти, свої для кожного користувача. Їх домішують до пароля й зберігають поруч, не ховаючи. Тепер однакові паролі дають різні хеші, і список доведеться перебирати для кожної людини окремо.

**Повільність.** Замість однієї ітерації роблять сотні тисяч. Ви при вході чекаєте чверть секунди й не помітите, а нападникові кожна спроба коштуватиме стільки ж. Алгоритм, який це робить, називають функцією виведення ключа, і в JDK є **PBKDF2**:

```java run
import java.security.*;
import java.util.*;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;

public class Main {
    static final int ROUNDS = 20_000;   // у житті значно більше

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
        String olia = store("вишня-7");
        String ivan = store("вишня-7");
        System.out.println("однакові записи? " + olia.equals(ivan));
        System.out.println(verify("вишня-7", olia));
        System.out.println(verify("вишня-8", olia));
    }
}
```
```output
однакові записи? false
true
false
```

Кілька деталей, які тут не випадкові. Кількість ітерацій лежить у самому записі: через два роки ви її піднімете, а старі паролі все одно перевірятимуться. Рекомендація OWASP для PBKDF2 із SHA-256 — 600 000 ітерацій; ми взяли менше, щоб урок не гальмував. А порівнює `MessageDigest.isEqual`, бо `Arrays.equals` може зупинитися на першій відмінності, і тоді час відповіді підказує, скільки байтів уже вгадано.

> [!TIP]
> Якщо можна взяти бібліотеку, беріть Argon2 або bcrypt. PBKDF2 потребує лише обчислень, а їх у відеокарти море. Argon2 вимагає ще й багато пам'яті на кожну спробу, і масовий перебір дорожчає по-справжньому.

:::quiz
Базу вкрали разом із солями. Чи втратила сіль сенс?
- [ ] Так, її треба було зберігати окремо і тримати в таємниці
- [x] Ні: перебирати все одно доведеться окремо для кожного користувача
- [ ] Ні, бо без пароля адміністратора сіль не прочитати
- [ ] Так, тепер хеші можна розгорнути назад
! Сіль від початку вважається відомою. Її робота в тому, щоб однакові паролі мали різні хеші, а заздалегідь пораховані таблиці стали непридатними. Назад хеш не розгортається ні з сіллю, ні без неї, його можна тільки вгадати перебором.
:::

## Base64 — це не шифр

Рядок `cXdlcnR5` має таємничий вигляд, і час від часу хтось «захищає» ним пароль у налаштуваннях. Подивимося, скільки триматиметься оборона:

```java run
String secret = "0L/QsNGA0L7Qu9GMOiDQstC40YjQvdGP";
byte[] bytes = Base64.getDecoder().decode(secret);
System.out.println(new String(bytes, StandardCharsets.UTF_8));
```
```output
пароль: вишня
```

**Base64** — це *кодування*: кожні три байти записують чотирма безпечними символами, щоб двійкові дані пережили подорож через текст. Ключа немає, отже й таємниці немає. Розрізняйте три слова:

- **кодування** змінює форму, повернути може будь-хто;
- **шифрування** повертає лише той, хто має ключ;
- **хешування** не повертає ніхто.

## Шифрування: AES-GCM

Коли дані треба сховати, а потім прочитати, беруть шифр. Стандарт — **AES** із ключем на 256 бітів. Він шифрує блоками по 16 байтів, а як з'єднувати блоки, визначає *режим*, і саме на режимах усі й обпікаються. `Cipher.getInstance("AES")` без уточнень дає режим ECB, у якому однакові блоки шифруються однаково, тож у зашифрованому рисунку видно контури.

Правильний вибір сьогодні — **GCM**. Він не тільки ховає дані, а й додає мітку, за якою помітно найменшу підробку:

```java run
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.Arrays;
import javax.crypto.*;
import javax.crypto.spec.GCMParameterSpec;

public class Main {
    static final int NONCE = 12;            // байтів
    static final int TAG = 128;             // бітів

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
        return all;                         // nonce | шифр | мітка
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

        byte[] box = encrypt(key, "зустріч о сьомій");
        System.out.println("довжина: " + box.length);
        System.out.println(decrypt(key, box));

        box[20] ^= 1;                       // один біт дорогою
        try {
            System.out.println(decrypt(key, box));
        } catch (AEADBadTagException e) {
            System.out.println("підробка, не читаю");
        }
    }
}
```
```output
довжина: 58
зустріч о сьомій
підробка, не читаю
```

Порахуймо довжину: 12 байтів **nonce**, 30 байтів тексту в UTF-8 і 16 байтів мітки. Nonce — це число, яке для одного ключа використовують *рівно один раз*; назву так і запам'ятовують: *number used once*. Воно не секретне, їде разом із повідомленням, але повторитися не має права.

> [!DEEP]
> Чому повтор такий небезпечний? GCM усередині виробляє з ключа й nonce довгу псевдовипадкову стрічку і накладає її на текст операцією XOR. Два повідомлення з тим самим nonce накладено на ту саму стрічку. Зловмисник робить XOR двох шифрів, стрічка скорочується, і він отримує XOR двох *відкритих текстів*, а з нього слова вже дістають здогадками. До того ж повтор дає змогу підробляти мітки. Звідси правило: новий `SecureRandom`-nonce на кожен виклик `encrypt`.

А де тримати ключ? Точно не в коді: `javap` або будь-який декомпілятор дістане його за хвилину. На сервері — у змінних середовища чи спеціальному сховищі секретів, на Android — у системі Android Keystore, яка вміє шифрувати, не показуючи ключа навіть вашій програмі.

:::quiz
Застосунок шифрує нотатки AES-GCM і щоразу бере nonce з дванадцяти нулів: «ключ же секретний, а nonce однаково не ховають». Що не так?
- [ ] Нічого: nonce справді не таємниця
- [ ] Розшифрувати нотатки не зможе навіть власник
- [ ] AES відмовиться працювати з нульовим nonce
- [x] Повторений nonce дозволяє зіставити шифри нотаток між собою й розкрити тексти
! «Не секретний» не означає «може бути будь-яким». Умова одна: не повторюватися з тим самим ключем. Технічно все працюватиме: JDK помітить повтор лише в межах одного об'єкта `Cipher`, а ми щоразу створюємо новий. Подарунок дістанеться нападникові.
:::

## UUID: ім'я без реєстратора

Часом потрібен не секрет, а просто унікальний номер, про який ні з ким не треба домовлятися. `UUID.randomUUID()` бере 122 випадкові біти (ще 6 зайнято службовими позначками). Щоб імовірність хоч одного збігу сягнула половини, треба створити приблизно 2,7 · 10¹⁸ таких номерів.

```java run
UUID id = UUID.randomUUID();
System.out.println(id.toString().length());
System.out.println("версія " + id.version());

byte[] name = "clinic".getBytes(StandardCharsets.UTF_8);
System.out.println(UUID.nameUUIDFromBytes(name)
        .equals(UUID.nameUUIDFromBytes(name)));
```
```output
36
версія 4
true
```

Версія 4 випадкова, версія 3 (`nameUUIDFromBytes`) виводиться з даних через MD5 і для тих самих даних завжди та сама. UUID — це *ідентифікатор*. Він потрапляє в адреси, журнали, листи, тож перепусткою служити не повинен.

## Не вигадуйте своєї криптографії

Кожен програміст хоч раз придумував власний шифр, який не зміг зламати. Це нічого не доводить: важливо, чи не зможуть його зламати *інші*. Наш приклад із лотереєю теж мав вигляд надійного, доки хтось не прочитав Javadoc. Стандартні алгоритми пройшли десятиліття публічних атак, а більшість сучасних зламів узагалі не чіпає математики: винні повторений nonce, ключ у коді, `Random` замість `SecureRandom`, забута перевірка сертифіката.

Тож беріть готове й на якомога вищому рівні: для мережі — TLS, для паролів — Argon2 чи PBKDF2, для даних — AES-GCM. А власні винаходи залиште для вихідних.

:::exercise Квиток із підписом
Сервер видає клієнтові квиток на зразок `olia;admin=false`. Коли клієнт поверне його з наступним запитом, сервер хоче бути певним, що там нічого не змінили. Ховати вміст не треба, треба помітити підробку. Для цього є **HMAC**, хеш із ключем: порахувати його може лише той, хто має ключ.

Напишіть два методи. `sign(text)` повертає `text`, крапку й HMAC-SHA256 від тексту в Base64 (кодувальник `Base64.getUrlEncoder().withoutPadding()`). `open(ticket)` повертає текст, якщо підпис правильний, і рядок `підробка`, якщо ні або якщо крапки немає. Порівнюйте підписи сталим за часом способом.

@hint Метод `mac` уже готовий, він повертає байти підпису для тексту.
@hint Крапка може трапитися і в тексті, тож шукайте останню: `ticket.lastIndexOf('.')`.
@hint Не розбирайте чужий Base64, він може бути зіпсований. Простіше підписати текст заново й порівняти байти рядків через `MessageDigest.isEqual`.

```java starter
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.Base64;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

public class Main {
    static final byte[] KEY = "лише для уроку"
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
        System.out.println(open(sign("версія 2.5")));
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
    static final byte[] KEY = "лише для уроку"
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
        if (dot < 0) return "підробка";
        String text = ticket.substring(0, dot);
        boolean same = MessageDigest.isEqual(
                sign(text).getBytes(StandardCharsets.UTF_8),
                ticket.getBytes(StandardCharsets.UTF_8));
        return same ? text : "підробка";
    }

    public static void main(String[] args) throws Exception {
        String ticket = sign("olia;admin=false");
        System.out.println(ticket.length());
        System.out.println(open(ticket));
        System.out.println(open(ticket.replace("false", "true")));
        System.out.println(open(ticket + "x"));
        System.out.println(open("olia"));
        System.out.println(open(sign("версія 2.5")));
    }
}
```
```output
60
olia;admin=false
підробка
підробка
підробка
версія 2.5
```
:::

## Підсумок

- `Random` передбачуваний: за двома виданими числами можна обчислити всі наступні. Для секретів є `SecureRandom`.
- Криптографічний хеш дає відбиток, з якого не відновити даних. SHA-256 годиться для цілісності, але не для паролів.
- Паролі зберігають як повільний хеш із випадковою сіллю: Argon2, bcrypt або PBKDF2.
- Base64 нічого не ховає. Ховає AES-GCM, якщо nonce ніколи не повторюється з тим самим ключем.
- HMAC і мітка GCM захищають від підробки, TLS захищає дорогу. Власних алгоритмів не вигадуємо.

Ключі радять тримати не в коді, а в змінних середовища. Що це таке й що ще програма може дізнатися про світ навколо себе, з'ясуємо далі.
