# Processes, environment and system properties

So far we have written programs as if they existed all by themselves. In fact somebody started them, somebody is waiting to see how they end, and all that time they sit inside an operating system next to hundreds of others. Let us ask a program what it knows about itself:

```java run jvm
public class Main {
    public static void main(String[] args) {
        ProcessHandle me = ProcessHandle.current();
        System.out.println("my number:    " + me.pid());
        System.out.println("my parent:    " + me.parent()
                .map(p -> "" + p.pid()).orElse("unknown"));
        System.out.println("all visible:  "
                + ProcessHandle.allProcesses().count());
        Runtime rt = Runtime.getRuntime();
        System.out.println("processors:   " + rt.availableProcessors());
        System.out.println("heap limit:   "
                + rt.maxMemory() / (1 << 20) + " MB");
    }
}
```
```output any
my number:    18342
my parent:    877
all visible:  3
processors:   8
heap limit:   247 MB
```

Every **process** has a number (its PID), a parent that created it, and its own memory where others cannot look. You remember from the chapter on threads that threads share one memory; processes do not. So they talk by other means: through launch parameters, environment variables, input and output streams and an exit code. Let us go through them in order, from the birth of a process to its death.

## What was passed on at birth

The same server listens on port 8080 on your desk and on port 80 on a real machine, where the database is different too. Rebuilding the program for that is pointless, so settings come from outside. There are three roads.

**Arguments** are that same `String[] args`. They suit what a person types every time: file names, a mode of operation.

**Environment variables** are a table of strings that every process inherits from its parent. `System.getenv("PATH")` reads them, and returns `null` if there is no such variable. You cannot change them for yourself, only for your children.

**System properties** are a table of the same kind, but inside the JVM. Some are filled in by the machine itself, and you add your own with the `-D` flag: `java -Dserver.port=9000 -jar app.jar`. The flag has to stand *before* `-jar`, or it becomes an ordinary argument of the program.

```java run jvm
for (String name : List.of("java.version", "java.vm.name",
        "os.name", "os.arch", "user.dir", "file.separator")) {
    System.out.println(name + " = " + System.getProperty(name));
}
System.out.println("PATH is set: " + (System.getenv("PATH") != null));
```
```output any
java.version = 21.0.1
java.vm.name = OpenJDK 64-Bit Server VM
os.name = Linux
os.arch = aarch64
user.dir = /data/user/0/com.ccs.javadroid/files/javase
file.separator = /
PATH is set: true
```

`user.dir` is the **working directory**. All relative paths are measured from it, and it depends on *where* the program was started from, not on where the JAR lies. That is why `new File("config.txt")` finds the file on your machine and not on a colleague's.

### Who outranks whom

The usual agreement is this: a property from the command line beats an environment variable, and that beats the value in the code. We will write it once and use it from then on:

```java run jvm
public class Main {
    static String setting(String name, String fallback) {
        String fromProperty = System.getProperty(name);
        if (fromProperty != null) return fromProperty;
        // clinic.db.url -> CLINIC_DB_URL
        String env = System.getenv(name.replace('.', '_')
                .toUpperCase(java.util.Locale.ROOT));
        return env != null ? env : fallback;
    }

    static int port() {
        String text = setting("clinic.port", "8080");
        try {
            int port = Integer.parseInt(text);
            if (port >= 0 && port <= 65_535) return port;
        } catch (NumberFormatException e) {
            // reported below, together with other bad values
        }
        throw new IllegalStateException("clinic.port must be"
                + " a number 0..65535, not '" + text + "'");
    }

    public static void main(String[] args) {
        System.out.println(port());
        System.setProperty("clinic.port", "9000");  // as if by -D
        System.out.println(port());
        System.setProperty("clinic.port", "nine");
        try {
            port();
        } catch (IllegalStateException e) {
            System.out.println(e.getMessage());
        }
    }
}
```
```output
8080
9000
clinic.port must be a number 0..65535, not 'nine'
```

The message names the setting, the allowed values and what actually came in. Check all settings *at startup*. A program that politely refused to start is better than one that crashes in the night when it first turns to the database.

> [!WARNING]
> The JDK has three methods with misleading names. `Integer.getInteger("8080")` does not convert a string to a number; it looks for a system *property* called `8080` and returns `null`. `Long.getLong` and `Boolean.getBoolean("true")` behave the same way: the latter will almost always say `false`. For conversion there are `parseInt`, `parseLong` and `parseBoolean`.

So where do you keep passwords? Not in the arguments: on most systems any user can see the command line of any process with `ps`. Environment variables are better protected, since only the same user can read them. But they are handed down to all children and easily end up in a log if somebody prints the whole of `System.getenv()`. The most reliable place is a separate secret store, or a file only your program can access.

:::quiz
A program was started as `java -jar app.jar -Dclinic.port=9000`. What does `System.getProperty("clinic.port")` return?
- [ ] `"9000"`
- [x] `null`, and `args[0]` holds `-Dclinic.port=9000`
- [ ] The number 9000
- [ ] The JVM will not start because of an unknown option
! Everything after `-jar app.jar` belongs to the program, not to the machine. For the JVM the flag should have come earlier: `java -Dclinic.port=9000 -jar app.jar`. The mistake is a quiet one: the server will simply open its default port. And properties are always strings, never numbers.
:::

## Starting another program

Sometimes someone else already knows how to do the job: `git`, `ffmpeg`, `tar`. To start another program there is `ProcessBuilder`. You give it the command, the directory, the environment and where to send the output:

```java run jvm
import java.io.*;
import java.nio.file.*;
import java.util.concurrent.TimeUnit;

public class Main {
    static String run(String... command)
            throws IOException, InterruptedException {
        Path out = Files.createTempFile("out", ".txt");
        try {
            var builder = new ProcessBuilder(command);
            builder.redirectErrorStream(true);      // errors go there too
            builder.redirectOutput(out.toFile());
            builder.environment().put("CLINIC", "Podil");

            Process process = builder.start();
            process.getOutputStream().close();      // there will be no input
            if (!process.waitFor(5, TimeUnit.SECONDS)) {
                process.destroyForcibly().waitFor();
                return "gave up waiting";
            }
            return "code " + process.exitValue() + ": "
                    + Files.readString(out).strip();
        } finally {
            Files.delete(out);
        }
    }

    public static void main(String[] args) throws Exception {
        try {
            System.out.println(run("echo", "hello", "* and $CLINIC"));
            System.out.println(run("sh", "-c", "echo $CLINIC; exit 3"));
            System.out.println(run("sh", "-c", "exit 300"));
            System.out.println(run("no-such-program"));
        } catch (IOException e) {
            System.out.println("did not start");
        }
    }
}
```
```output any
code 0: hello * and $CLINIC
code 3: Podil
code 44: 
did not start
```

The output is marked as approximate because another system may lack these commands; Windows, for one, has no `sh`. Let us go through what we saw.

In the first line the asterisk and `$CLINIC` stayed literal. `ProcessBuilder` passes the words to the program *as they are*. It is not the operating system that substitutes variables, expands `*` and understands `|` and `>`, but a **shell**, and in the second line it was the shell that we called.

### The trap: a pipe nobody reads

Why did the output go to a file instead of being read straight from `process.getInputStream()`? Between the processes lies a pipe with a small buffer, usually 64 KB on Linux. Here is code that works wonderfully on small outputs:

```java
Process process = builder.start();
process.waitFor();                       // wait first
byte[] all = process.getInputStream()    // and read afterwards
        .readAllBytes();
```

As soon as the child writes more than the buffer holds, it stops and waits for somebody to free some space. And the parent is waiting for the child to finish. A genuine deadlock, only between processes:

```text
 parent:  waitFor() ────── waiting for the child to finish ──▶ …
                                ▲
 child:   write() ─[ buffer full ]─ waiting to be read ──────▶ …
```

The same will happen if you read only the ordinary output while a buffer's worth of errors builds up. There are three cures: send the output to a file, as we did; merge both streams with `redirectErrorStream(true)` and read *before* `waitFor`; or say `builder.inheritIO()`, and the child will write straight to where you write.

And always set a time limit. The other program may be waiting for an answer from a user who is not there.

## The last word: the exit code

As it dies, a process leaves behind a single number. **Zero** means success, anything else means failure, and which failure exactly is up to the author. All scripts and build tools rely on this number: `gradle test && ./deploy.sh` will not roll anything out if the tests returned something other than zero.

On Unix systems only the low byte of the code survives, which is why `exit 300` turned into 300 − 256 = 44. Keep to numbers from 0 to 125. The larger ones have customary meanings: 137 = 128 + 9 means that the process was killed by signal 9 (on a server, often for lack of memory), and 143 = 128 + 15 that it was politely asked to finish.

The JVM returns 0 when `main` ended normally and 1 when an exception flew out of it. `System.exit(code)` sets a different number. It *does not return*, and so it behaves in a way you may not be used to:

```java run jvm
public class Main {
    public static void main(String[] args) {
        Runtime.getRuntime().addShutdownHook(new Thread(() ->
                System.out.println("hook: saving the draft")));
        try {
            System.out.println("working");
            System.exit(0);
        } finally {
            System.out.println("finally");
        }
    }
}
```
```output
working
hook: saving the draft
```

The `finally` block did not run! The stack was not unwound, the machine simply stopped. What did run was a **shutdown hook**, a thread you left with the JVM "for a rainy day". It starts all the hooks when the last non-daemon thread has finished, when `System.exit` has been called, or when a polite signal has arrived (Ctrl+C or `kill`).

In a hook people save small things and close connections, but there are three rules:

- **quickly**: the system will wait a few seconds and then kill the process without further talk;
- **carefully**: the other threads are still running, and hooks run in parallel and in no particular order;
- **no `System.exit` inside**: it would wait for the hooks to finish, that is, for itself.

And above all, you cannot *rely* on a hook. Signal 9, `Runtime.halt` or a power cut leave it no chance. A program has to survive vanishing at any moment, and a hook merely makes an ordinary ending tidier. How to achieve that we will see in the project with the store.

> [!NOTE]
> Calling `System.exit` from the depths of a library is bad manners: you kill not only yourself but all your neighbours in the JVM. Throw an exception and let `main` decide.

:::quiz
A server has a hook that writes the number of clients served to a file. In which case will the number be lost?
- [ ] An administrator pressed Ctrl+C
- [ ] `main` finished, and no other non-daemon threads were left
- [x] The system ran out of memory and killed the process with signal 9
- [ ] Somebody called `System.exit(1)`
! Signal 9 is handled by the kernel itself, and the process never even learns of it, so there is nobody left to run the hooks. Ctrl+C sends a polite signal that the JVM intercepts. A non-zero code in `System.exit` does not get in the way of hooks.
:::

## Command injection

An application has to check whether an address entered by a user is reachable. The shortest way is obvious and dreadful:

```java
String host = request.parameter("host");
new ProcessBuilder("sh", "-c", "ping -c 1 " + host).start();
```

Let us use a harmless command to see what happens when something other than an address is entered:

```java run jvm
import java.io.*;
import java.util.List;

public class Main {
    static void run(String title, List<String> command) {
        System.out.println(title);
        try {
            Process process = new ProcessBuilder(command)
                    .redirectErrorStream(true).start();
            try (var in = process.inputReader()) {
                in.lines().forEach(l -> System.out.println("  " + l));
            }
            process.waitFor();
        } catch (IOException | InterruptedException e) {
            System.out.println("  did not start");
        }
    }

    public static void main(String[] args) {
        String host = "example.com; echo THIS COULD HAVE BEEN rm -rf";
        run("through a shell", List.of("sh", "-c", "echo ping " + host));
        run("as a separate word", List.of("echo", "ping", host));
    }
}
```
```output any
through a shell
  ping example.com
  THIS COULD HAVE BEEN rm -rf
as a separate word
  ping example.com; echo THIS COULD HAVE BEEN rm -rf
```

To a shell a semicolon ends a command, and what follows is a *new* one, somebody else's. This is **command injection**, a sister of the log forgery from the lesson on logging. The same trouble with database queries is called SQL injection. The cause is always the same: data was glued together with code, and the reader at the other end cannot see the seam.

The cure is the same too: do not glue. Pass each argument as a separate element of the list, and without a shell it will stay a single word. Do not try to escape special characters by hand; there are more of them than it seems.

One gap remains even so. If `host` equals `-f`, `ping` will take it for an option. So other people's data is first checked by the rule "only this is allowed": for an address, letters, digits, a dot and a hyphen are enough, but the hyphen may not come first.

> [!DEEP]
> The best command is the one that was never run. Every external process means a copy of the environment, tens of milliseconds, a dependence on what is installed on the machine, and parsing text whose format nobody promised. Copying a file, unpacking a ZIP, looking up an address: Java can do all of that itself. By the way, the old `Runtime.exec("git log")` with a single string does not call a shell either: it simply cuts the string at spaces, taking no notice of quotes. A path with a space in it falls into two, which is exactly why this variant has been deprecated since Java 18.

## And on Android

Different rules apply here, and you need to know them before you bring server habits over.

- Every app lives in its own process under its own user. It does not see other processes, and ART has no class `ProcessHandle`.
- Formally you can start programs, `ProcessBuilder` exists. But there are only a few system utilities to hand, and the system forbids apps built for Android 10 and later to execute a file downloaded into their own folder.
- The system has no interest in your `System.exit`. It kills a process when it needs memory, and does so without warning and without hooks. So anything important is saved in `onPause` and `onStop`, not "before exit".
- Environment variables are not used for settings: there are resources, `SharedPreferences` and build parameters for that.

The `run jvm` examples in this course do run as a separate process, on the built-in HotSpot. That is precisely why they can exhaust memory or call `System.exit` while JavaDroid lives on. Isolation is the best thing about processes.

:::quiz
What is the right way to pass the program `convert` a file name that a user entered?
- [ ] `Runtime.getRuntime().exec("convert " + name + " out.png")`
- [ ] `new ProcessBuilder("sh", "-c", "convert '" + name + "' out.png")`
- [ ] `new ProcessBuilder("convert " + name + " out.png")`
- [x] `new ProcessBuilder("convert", "./" + name, "out.png")`
! A separate element of the list arrives whole, whatever is in it, and `./` stops a name like `-help` from posing as an option. The first variant cuts the name at spaces. The quotes in the second are closed by the first quote in the name itself. The third looks for a program whose name is the entire string, and will not find one.
:::

:::exercise How a shell splits a line
A shell turns a line into a list of words before starting anything. Write that part: the method `split(String line)` returns the list of arguments.

The rules: words are separated by one or more spaces. Inside double quotes spaces are ordinary characters, and the quotes themselves disappear. Quotes may also stand in the middle of a word: `a"b c"d` gives the single word `ab cd`. Empty quotes `""` give an empty word. An unclosed quote means an `IllegalArgumentException` with the message `unclosed quote`.

The program prints the number of words and then each of them in square brackets.

@hint Go character by character and remember two things: whether you are inside quotes and whether a word has started.
@hint The "word has started" flag is needed precisely for `""`: there are no letters, but there is a word.
@hint After the loop check the quote, and do not forget the last word.

```java starter
import java.util.*;

public class Main {
    static List<String> split(String line) {
        return List.of(line.split(" "));    // TODO
    }

    static void show(String line) {
        try {
            List<String> words = split(line);
            StringBuilder out = new StringBuilder();
            out.append(words.size());
            for (String word : words) {
                out.append(" [").append(word).append("]");
            }
            System.out.println(out);
        } catch (IllegalArgumentException e) {
            System.out.println(e.getMessage());
        }
    }

    public static void main(String[] args) {
        show("git commit -m \"first version\"");
        show("  cp   a.txt  b.txt ");
        show("echo a\"b c\"d");
        show("grep \"\" log.txt");
        show("");
        show("echo \"oops");
    }
}
```
```java solution
import java.util.*;

public class Main {
    static List<String> split(String line) {
        List<String> words = new ArrayList<>();
        StringBuilder word = new StringBuilder();
        boolean quoted = false;
        boolean started = false;
        for (char c : line.toCharArray()) {
            if (c == '"') {
                quoted = !quoted;
                started = true;
            } else if (c == ' ' && !quoted) {
                if (started) words.add(word.toString());
                word.setLength(0);
                started = false;
            } else {
                word.append(c);
                started = true;
            }
        }
        if (quoted) {
            throw new IllegalArgumentException("unclosed quote");
        }
        if (started) words.add(word.toString());
        return words;
    }

    static void show(String line) {
        try {
            List<String> words = split(line);
            StringBuilder out = new StringBuilder();
            out.append(words.size());
            for (String word : words) {
                out.append(" [").append(word).append("]");
            }
            System.out.println(out);
        } catch (IllegalArgumentException e) {
            System.out.println(e.getMessage());
        }
    }

    public static void main(String[] args) {
        show("git commit -m \"first version\"");
        show("  cp   a.txt  b.txt ");
        show("echo a\"b c\"d");
        show("grep \"\" log.txt");
        show("");
        show("echo \"oops");
    }
}
```
```output
4 [git] [commit] [-m] [first version]
3 [cp] [a.txt] [b.txt]
2 [echo] [ab cd]
3 [grep] [] [log.txt]
0
unclosed quote
```
:::

## Summary

- Settings come through arguments, environment variables and `-D` properties. Check them at startup and say what exactly is wrong.
- `ProcessBuilder` starts other programs. The output has to be read before `waitFor` or sent to a file, or a deadlock is possible.
- Code 0 is success. `System.exit` does not run `finally`, but it does run the shutdown hooks.
- Hooks will not run on signal 9 or a loss of power, so data has to be safe at all times.
- Arguments are passed as a list, without a shell: someone else's text must never become a command.

The tools have been gathered. What remains is the most enjoyable part: putting real programs together from everything we have learnt. We begin with a bank, where money moves in many threads and not a single kopeck has the right to get lost.
