# TCP-клієнт і сервер на сокетах

Напишімо програму, яка розмовляє сама з собою мережею. Сервер, клієнт і весь їхній діалог вміщуються в один потік виконання й два десятки рядків:

```java run jvm
import java.io.*;
import java.net.*;

public class Main {
    public static void main(String[] args) throws IOException {
        InetAddress local = InetAddress.getLoopbackAddress();
        try (ServerSocket server = new ServerSocket(0, 50, local);
             Socket client = new Socket(local, server.getLocalPort());
             Socket peer = server.accept()) {

            client.getOutputStream().write("агов".getBytes("UTF-8"));

            byte[] buf = new byte[100];
            int n = peer.getInputStream().read(buf);
            String heard = new String(buf, 0, n, "UTF-8");
            System.out.println("сервер почув: " + heard);

            peer.getOutputStream().write(n);
            System.out.println("клієнт почув: "
                    + client.getInputStream().read());
        }
    }
}
```
```output
сервер почув: агов
клієнт почув: 8
```

Байти справді пройшли крізь мережевий стек вашої системи, з рукостисканням, номерами й підтвердженнями. А тепер запитання, яке варто поставити собі одразу: чому це взагалі спрацювало? Клієнт під'єднався *до того*, як сервер викликав `accept()`. Відповідь розкаже, як насправді влаштовано сервер.

## Два види сокетів

**Сокет** (socket) — кінець з'єднання, розетка, у яку програма вмикає свої потоки байтів. У Java є два класи, і їх легко сплутати:

- `ServerSocket` ні з ким не розмовляє. Він займає порт і видає нові з'єднання, як адміністратор у ресторані зустрічає гостей і веде до столика;
- `Socket` — саме з'єднання, один столик. У нього є `getInputStream()` і `getOutputStream()`, ті самі потоки байтів, з якими ви вже вправні.

```text
         ServerSocket :8080
               │ accept()
      ┌────────┼─────────┐
      ▼        ▼         ▼
   Socket   Socket    Socket       на сервері
      ║        ║         ║         TCP-з'єднання
   Socket   Socket    Socket       у клієнтів
```

Рукостискання виконує **ядро**, а не ваша програма. Щойно `ServerSocket` створено, ядро приймає з'єднання саме й складає в чергу. Метод `accept()` лише забирає з черги готове, а якщо вона порожня, чекає. Ось чому клієнт під'єднався без `accept`: він чекав у черзі.

Довжину черги задає другий аргумент конструктора, **backlog** (у прикладі 50). Коли сервер не встигає викликати `accept` і черга переповнюється, нові клієнти або довго висять, або дістають відмову, залежно від системи. Третій аргумент каже, на якій адресі слухати. Ми вказали петлю, тож ззовні до сервера ніхто не дістанеться. Без цього аргументу він слухав би на всіх інтерфейсах, тобто був би видимим усій вашій мережі Wi-Fi.

## Потік не має меж

З'єднання TCP передає *потік байтів*. Не рядки, не повідомлення, не «те, що я передав у `write`». Перевіримо: клієнт робить три окремі записи й закриває з'єднання.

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
                out.write("купи хліб".getBytes("UTF-8"));
                out.write("не ".getBytes("UTF-8"));
                out.write("забудь".getBytes("UTF-8"));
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
купи хлібне забудь
```

Де закінчується перше повідомлення? Для одержувача такого запитання не існує. Один `read` може віддати все одразу, пів повідомлення або півтора. Як саме поділяться байти, залежить від швидкості мережі, розміру пакетів і фази місяця.

> [!WARNING]
> «Один `write` дорівнює одному `read`» — найпоширеніша помилка в мережевому коді. На петлі з короткими повідомленнями вона майже завжди збігається з правдою, тому тести зелені. На це поклався й наш перший приклад: вісім байтів одним `read` у ньому прийшли, бо шматок крихітний, а не тому, що так обіцяно. Ламається все вже в користувачів. Про межі повідомлень маєте домовлятися самі, і це тема наступного уроку.

Друге спостереження з цього прикладу: клієнт закрився раніше, ніж сервер його прийняв, а дані все одно дійшли. Вони чекали в буфері ядра.

:::quiz
Клієнт виконав `out.write(new byte[5000])` один раз. Сервер викликав `in.read(new byte[8192])`. Скільки байтів він отримає?
- [ ] Рівно 5000
- [ ] 8192, решту заповнять нулі
- [x] Від 1 до 5000
- [ ] 1460, бо стільки вміщує один пакет
! Межі запису в TCP не зберігаються, а `read` віддає те, що вже надійшло. 1460 справді типовий розмір корисного вмісту сегмента в Ethernet, але і кілька сегментів, і частина одного можуть опинитися в буфері на момент виклику.
:::

## Сервер, що живе окремо

У нашому першому прикладі порядок дій був ретельно підібраний. Переставте рядки, щоб клієнт спершу чекав на відповідь, і програма зависне назавжди: сервер мав би відповісти, але до його рядка черга не дійде, бо та сама програма стоїть на `read()`. Блокувальний ввід-вивід і один потік виконання погано уживаються.

Тому сервер запускають в окремому **потоці виконання** (thread). Про потоки попереду чотири великі розділи, а поки вистачить двох речей: `new Thread(() -> дія).start()` починає виконувати дію паралельно з рештою програми, а `join()` чекає, поки вона завершиться.

Ось відлуння-сервер, що спілкується рядками:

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
                out.println("луна: " + line);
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
                for (String word : new String[] {"гори", "море"}) {
                    out.println(word);
                    System.out.println(in.readLine());
                }
            }
            thread.join();
            System.out.println("сервер завершив розмову");
        }
    }
}
```
```output
луна: гори
луна: море
сервер завершив розмову
```

Тут повідомленням є рядок, а кінцем повідомлення `\n`. Це вже справжній протокол, хоч і крихітний.

Зверніть увагу на `true` в конструкторі `PrintWriter`. Це автоскидання на `println`. Приберіть його, і програма зависне: слово лежатиме в буфері клієнта, сервер чекатиме на слово, а клієнт на відповідь. Обидва бездоганно ввічливі, і обидва чекатимуть вічно. Якщо мережева програма мовчки застигла, перша перевірка — чи викликано `flush()`.

> [!NOTE]
> `println` закінчує рядок так, як прийнято в системі: `\n` на Linux і Android, `\r\n` на Windows. `readLine()` зрозуміє обидва, але чужа програма може й ні. У справжніх протоколах кінець рядка пишуть явно: `out.print(line + "\r\n")`.

## Як закінчити розмову

Звідки сервер дізнався, що клієнт пішов? Його `readLine()` повернув `null`. Коли одна сторона закриває сокет, ядро надсилає пакет FIN: «даних більше не буде». На іншому боці це виглядає як звичайний кінець потоку, −1.

А якщо клієнт має сказати «я все передав», але ще хоче почути відповідь? Закрити сокет не можна, тоді й відповідь не прийде. З'єднання TCP складається з двох незалежних напрямків, і закрити можна лише один. Це **напівзакриття** (half-close), метод `shutdownOutput()`:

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
            s.shutdownOutput();          // «я все сказав»
            long answer = new DataInputStream(
                    s.getInputStream()).readLong();
            System.out.println("сума " + answer);
            thread.join();
        }
    }
}
```
```output
сума 100
```

Приберіть `shutdownOutput()`, і дістанете ще одне взаємне чекання: сервер рахує до кінця потоку, якого ніколи не буде.

Не переплутайте `shutdownOutput()` із `s.getOutputStream().close()`. Останнє закриває *весь* сокет, а не лише потік запису, і це не раз ставало несподіванкою.

:::quiz
Клієнт надіслав дані через `BufferedOutputStream`, викликав `s.shutdownOutput()` і чекає на відповідь. Сервер повідомив, що отримав 0 байтів. Що забули?
- [ ] Викликати `s.close()` перед читанням відповіді
- [x] Викликати `flush()` буферизованого потоку перед `shutdownOutput()`
- [ ] Викликати `accept()` на клієнті
- [ ] Збільшити backlog сервера
! Байти лишилися в масиві `BufferedOutputStream`, а `shutdownOutput` нічого про цей масив не знає: він діє на рівні сокета. Напрямок закрили раніше, ніж дані до нього дійшли.
:::

## Багато клієнтів

Сервер, який обслуговує одну людину й виходить, мало кому потрібен. Природний крок — цикл навколо `accept`. Але якщо обробляти клієнта просто в циклі, другий чекатиме, поки перший наговориться. Тож кожному з'єднанню дають власний потік виконання:

```java run jvm
import java.io.*;
import java.net.*;

public class Main {
    static void talk(Socket socket) {
        try (socket) {
            int x = socket.getInputStream().read();
            socket.getOutputStream().write(x * x);
        } catch (IOException e) {
            System.out.println("клієнт зник: " + e.getMessage());
        }
    }

    static void acceptLoop(ServerSocket server) {
        while (true) {
            try {
                Socket socket = server.accept();
                Thread.startVirtualThread(() -> talk(socket));
            } catch (SocketException e) {
                System.out.println("сервер зупинено");
                return;
            } catch (IOException e) {
                System.out.println("збій accept: " + e.getMessage());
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
        slow.getOutputStream().write(9);     // нарешті надумав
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
сервер зупинено
```

Клієнт `slow` під'єднався першим і довго мовчав, але нікому не завадив. `Thread.startVirtualThread` запускає *віртуальний* потік, дуже легкий, тож їх може бути тисячі. Раніше на кожне з'єднання витрачали справжній потік системи, і це було дорого; до чого це призвело, розповість урок про `Selector`.

Зупинку сервера теж варто запам'ятати. Метод `accept()` може чекати годинами. Звичний спосіб попросити його припинити — закрити `ServerSocket` з іншого потоку. Тоді `accept()` кине `SocketException`, і для нас це не аварія, а сигнал виходу.

> [!DEEP]
> Після закриття з'єднання той бік, що закрив його першим, ще деякий час тримає четвірку адрес у стані TIME_WAIT, аби запізнілі пакети не потрапили в нове з'єднання. Через це перезапущений сервер інколи отримує `BindException: Address already in use`, хоча стара програма вже мертва. Допомагає `setReuseAddress(true)` *перед* `bind`; на Linux Java вмикає це для `ServerSocket` сама.

:::exercise Сервер-калькулятор
Клієнт надсилає рядок на зразок `6 * 7`, сервер відповідає рядком із результатом. Операції `+`, `-`, `*`. На незнайому операцію відповідь `?`. Розмова триває, поки клієнт не закриє з'єднання. Допишіть метод `talk`, решта готова.

@hint Цикл `while ((line = in.readLine()) != null)`, далі `line.split(" ")`.
@hint Результат зручно отримати через `switch` за операцією. Відповідь надсилайте через `out.println`, він сам скидає буфер.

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
            // TODO: відповідайте на кожен рядок
        } catch (IOException e) {
            System.out.println("збій: " + e.getMessage());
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
            System.out.println("збій: " + e.getMessage());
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

## Підсумок

- `ServerSocket` приймає з'єднання, `Socket` ним є. Рукостискання робить ядро, `accept()` забирає готове з черги.
- TCP передає байти без меж повідомлень: один `write` не дорівнює одному `read`.
- Незскинутий буфер зупиняє обидві сторони в ідеальному взаємному чеканні.
- Закриття видно співрозмовникові як кінець потоку; `shutdownOutput()` закриває лише свій напрямок.
- Кожному клієнтові дають свій потік виконання, а сервер зупиняють закриттям `ServerSocket`.

Наш калькулятор довіряє всьому, що почує: рядок без кінця з'їсть пам'ять, а клієнт, який замовк, триматиме потік вічно. Далі вчимося домовлятися про межі й не чекати довше, ніж варто.
