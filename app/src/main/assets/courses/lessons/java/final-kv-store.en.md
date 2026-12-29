# Project: a key-value store with a log

Let us save an application's settings: a map "key → value" and a file. The first thing that comes to mind is to rewrite the whole file after every change:

```java
void put(String key, String value) throws IOException {
    map.put(key, value);
    Files.writeString(file, toText(map));
}
```

It works flawlessly until somebody pulls out the battery. `Files.writeString` first truncates the file to zero and then fills it. If the power went between those two actions, an empty file is left on the disk. You were changing one setting and lost *all* of them. And a smaller matter: for the sake of ten bytes the whole database is rewritten, be it a hundred megabytes.

We will write a store that is not afraid of vanishing at any moment. It will be a miniature of a real one: **Bitcask**, an engine of the distributed database Riak, is built to the same scheme, and related ideas are at work in Kafka, in Cassandra and in the logs of almost every database.

## The idea: never edit, only append

The whole trick is one rule: what has been written is never changed. A new value for a key is simply appended at the end. A deletion is appended too, as a special mark. The file becomes a **log** of everything that has happened:

```text
 start                                               end
┌───────────┬───────────┬───────────┬───────────┬─────────▶
│ café = 45 │ tea = 30  │ café = 50 │ tea ✗     │  more…
└───────────┴───────────┴───────────┴───────────┴─────────▶
   outdated    outdated     current    deleted
```

If a write was cut short, only the *last* piece can suffer. Nobody touched anything that came earlier. Besides, appending is the fastest thing a disk can do: no jumps, one continuous stream.

Reading such a file from the start for the sake of one key would be slow. So an **index** lives in memory: a map "key → where in the file its current value lies". Keys in memory, values on disk. Finding anything costs one lookup in a `HashMap` and one read.

## Step 1. A record that can prove it is intact

After a crash, how do you tell an intact record from one that was cut short? The length will tell you that bytes are missing. But the disk may have written some of the pages and left the others with old rubbish, and then the length is right while the contents are not. So every record carries a checksum, **CRC32**:

```text
┌────────┬──────────┬──────────┬─────────┬───────────┐
│ CRC32  │ key      │ value    │   key   │   value   │
│ 4 bytes│ length, 4│ length, 4│  UTF-8  │   UTF-8   │
└────────┴──────────┴──────────┴─────────┴───────────┘
          ╰───── all of this is under the sum ──────╯
```

A value length of −1 will mean "the key has been deleted". Such a mark is called a tombstone.

```java run
import java.nio.ByteBuffer;
import java.util.zip.CRC32;
import static java.nio.charset.StandardCharsets.UTF_8;

public class Main {
    static final int HEADER = 12;

    static byte[] encode(String key, String value) {
        byte[] k = key.getBytes(UTF_8);
        byte[] v = value == null ? new byte[0] : value.getBytes(UTF_8);
        ByteBuffer b = ByteBuffer.allocate(HEADER + k.length + v.length);
        b.putInt(0);                        // room for the checksum
        b.putInt(k.length).putInt(value == null ? -1 : v.length);
        b.put(k).put(v);
        b.putInt(0, crc(b.array()));
        return b.array();
    }

    /** The checksum of everything but the first four bytes. */
    static int crc(byte[] record) {
        CRC32 crc = new CRC32();
        crc.update(record, 4, record.length - 4);
        return (int) crc.getValue();
    }

    static boolean valid(byte[] record) {
        return ByteBuffer.wrap(record).getInt() == crc(record);
    }

    public static void main(String[] args) {
        byte[] record = encode("café", "50");
        System.out.println("bytes: " + record.length);
        System.out.println("intact: " + valid(record));
        record[HEADER + 5] = '9';           // was 50, now 90
        System.out.println("after tampering: " + valid(record));
        System.out.println("tombstone: "
                + encode("café", null).length + " bytes");
    }
}
```
```output
bytes: 19
intact: true
after tampering: false
tombstone: 17 bytes
```

The four letters of "café" take 5 bytes, because `é` needs two in UTF-8; "50" is another 2, and there are 12 for the header. The last `putInt(0, …)` writes the checksum at the start, into the room left for it in advance: with two arguments the method writes at the given address and does not move the position.

> [!NOTE]
> CRC32 catches *accidental* damage and is worth nothing against the deliberate kind: finding another text with the same checksum is not hard. Against an attacker you need HMAC, but for failures of the medium a CRC is enough, and it is computed almost for free.

:::quiz
What happens if the checksum covers only the key and the value, and the lengths are left unprotected?
- [ ] Nothing, a damaged length does not affect the contents
- [x] A corrupted length will make us read the wrong bytes, and we will be lucky if the checksum does not match by accident
- [ ] CRC32 works only with data longer than the header
- [ ] The record becomes shorter while the protection stays the same
! The length determines *what exactly* we are going to read and where the next record begins. Say the bytes of the key and the value stayed the same, but the border between them moved: "café" + "50" and "caf" + "é50" have the same checksum of contents. So everything that the interpretation depends on has to be protected.
:::

## Step 2. The log, the index and recovery

When it opens the file, the store reads it from the start and rebuilds the index: a value replaces the previous one, a tombstone removes the key. As soon as a record turns up that cannot be trusted, reading stops and the tail is cut off. Here is the heart of this step:

```java
long position = 0;
while (true) {
    Entry e = readEntry(position);          // null if corrupted
    if (e == null) break;
    if (e.deleted()) index.remove(e.key());
    else index.put(e.key(), new Slot(e.valuePosition(), e.valueLength()));
    position += e.size();
}
channel.truncate(position);
end = position;
```

Why does the tail have to be *cut off* rather than simply ignored? Because the next record will land after it. Then, on the next opening, reading will stop at the same rubbish, and everything appended later will become invisible, even though it is intact.

> [!WARNING]
> The rule "stop at the first corrupted one" is right for a *tail* that was cut short. But if a record in the middle is damaged and intact ones follow it, that is no longer the result of a power cut but a sick disk. Silently cutting off half the database is then not acceptable. Real stores in such a case refuse to open and call for a human. Ours, for simplicity, does not make the distinction.

## Step 3. Is it really on the disk

The method `write` has returned. Is the data saved? No. The operating system has put it into its cache in memory and will write it to disk when convenient, perhaps a few seconds later. If your *program* crashes, no harm is done: the cache belongs to the system and is not going anywhere. If the *power* goes, the cache vanishes.

```text
 program ──write──▶ system cache ──some day──▶ disk
                         │
                         └──force()── right now ─────▶ disk
```

You can make the system write everything at once by calling `channel.force(false)`; in the Unix world this is `fsync`. It costs from fractions of a millisecond to tens of them, that is, thousands of times more than the write itself. Hence the eternal bargaining, and an honest store leaves the choice to the user: safety after *every* write, or speed with the risk of losing the last few seconds. Databases know a third way too, *group commit*: gather the writes of several clients and call `force` once for all of them.

## Step 4. Cleaning up

A log grows forever. If a visit counter has been changed a million times, the file holds a million records of which one is needed. So from time to time **compaction** is done: only the current values are copied into a new file, which then takes the place of the old one.

The swap is the most dangerous moment, and the order of actions here is strict:

1. write the new file *next to* the old one, under a different name;
2. call `force` on it so that it really is on the disk;
3. rename it over the old one with `ATOMIC_MOVE`.

Renaming within one folder is indivisible: after a crash there will be either the old file or the new one in place, but never a half. Swap steps 2 and 3 and you may get the new name with empty contents. The same technique, by the way, also rescues the naive `put` we started with.

> [!DEEP]
> The name of a file is stored not in the file but in its folder, and the folder is cached too. The most careful programs call `fsync` for the folder as well after renaming: on Linux you can open a folder with `FileChannel.open(dir, READ)` and call `force(true)`. On Windows this does not work, so portable code has to survive a refusal.

:::quiz
During compaction the power went after step 2 but before step 3. What will the program see when it starts again?
- [ ] An empty store
- [ ] The new file, because it is already intact and on the disk
- [ ] A mixture of old and new records
- [x] The old file with all the data and an extra temporary one next to it
! Until the renaming took place, nobody touched the old file. The new one is intact but lies under a temporary name, and nobody asks for it. It is simply deleted during the next compaction. That is the whole point: at any moment something complete lies under the real name.
:::

## Step 5. Many threads

Reads do not get in each other's way: `FileChannel.read(buffer, position)` reads from the given place without moving a shared cursor. But there may be only one write at a time: it changes the end of the file and the index. This is a textbook case for a `ReadWriteLock`: `get` takes the read lock; `put`, `delete` and `compact` take the write lock.

During compaction even readers have to wait, because the file is being swapped underneath them. Bitcask solves this by splitting the log into many files: nobody changes the old ones, so they can be compacted in the background. For our miniature a short pause will do.

## All together, and a trial by crash

One question remains: how do we check that the store survives a cut *at any point*? Not by guessing, but by going through all the points. After a few operations the file takes up less than a hundred bytes. We will cut it at every possible length, open it and see whether the state is the one that existed after the last operation whose record survived in full. To do that, we remember both the state and the length of the file after every operation. If anything else comes out even once, we have lost integrity.

```java run jvm
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.locks.*;
import java.util.zip.CRC32;
import static java.nio.charset.StandardCharsets.UTF_8;
import static java.nio.file.StandardOpenOption.*;

public class Main {
    static class KvStore implements AutoCloseable {
        private record Slot(long position, int length) { }
        private static final int HEADER = 12;
        private static final int MAX = 1 << 20;     // 1 MB per field

        private final Path file;
        private final boolean sync;
        private final ReadWriteLock lock = new ReentrantReadWriteLock();
        private final Map<String, Slot> index = new HashMap<>();
        private FileChannel channel;
        private long end;

        KvStore(Path file, boolean sync) throws IOException {
            this.file = file;
            this.sync = sync;
            open();
        }

        private void open() throws IOException {
            channel = FileChannel.open(file, CREATE, READ, WRITE);
            index.clear();
            end = 0;
            while (recoverOne()) { }
            if (channel.size() > end) channel.truncate(end);
        }

        /** Reads the record at end; false if no intact ones are left. */
        private boolean recoverOne() throws IOException {
            ByteBuffer head = read(end, HEADER);
            if (head == null) return false;
            int crc = head.getInt();
            int k = head.getInt();
            int v = head.getInt();
            if (k < 0 || k > MAX || v < -1 || v > MAX) return false;
            int size = HEADER + k + Math.max(v, 0);
            ByteBuffer all = read(end, size);
            if (all == null || crc(all.array()) != crc) return false;

            String key = new String(all.array(), HEADER, k, UTF_8);
            if (v < 0) index.remove(key);
            else index.put(key, new Slot(end + HEADER + k, v));
            end += size;
            return true;
        }

        /** Exactly length bytes from position, or null. */
        private ByteBuffer read(long position, int length)
                throws IOException {
            if (position + length > channel.size()) return null;
            ByteBuffer b = ByteBuffer.allocate(length);
            while (b.hasRemaining()) {
                int n = channel.read(b, position + b.position());
                if (n < 0) return null;
            }
            return b.flip();
        }

        private static int crc(byte[] record) {
            CRC32 crc = new CRC32();
            crc.update(record, 4, record.length - 4);
            return (int) crc.getValue();
        }

        private static byte[] check(String what, String text) {
            byte[] bytes = text.getBytes(UTF_8);
            if (bytes.length > MAX) {
                throw new IllegalArgumentException(what + " is too large");
            }
            return bytes;
        }

        /** Appends a record; value == null means deletion. */
        private void append(String key, String value)
                throws IOException {
            byte[] k = check("key", key);
            byte[] v = value == null ? new byte[0]
                    : check("value", value);
            var b = ByteBuffer.allocate(HEADER + k.length + v.length);
            b.position(4);
            b.putInt(k.length).putInt(value == null ? -1 : v.length);
            b.put(k).put(v);
            b.putInt(0, crc(b.array()));
            b.flip();
            int size = b.remaining();
            while (b.hasRemaining()) {
                channel.write(b, end + b.position());
            }
            if (sync) channel.force(false);
            if (value == null) index.remove(key);
            else index.put(key, new Slot(end + HEADER + k.length,
                    v.length));
            end += size;                    // only now is the record valid
        }

        void put(String key, String value) throws IOException {
            Objects.requireNonNull(value);
            lock.writeLock().lock();
            try {
                append(key, value);
            } finally {
                lock.writeLock().unlock();
            }
        }

        void delete(String key) throws IOException {
            lock.writeLock().lock();
            try {
                if (index.containsKey(key)) append(key, null);
            } finally {
                lock.writeLock().unlock();
            }
        }

        String get(String key) throws IOException {
            lock.readLock().lock();
            try {
                Slot slot = index.get(key);
                if (slot == null) return null;
                ByteBuffer b = read(slot.position(), slot.length());
                if (b == null) throw new EOFException(key);
                return new String(b.array(), UTF_8);
            } finally {
                lock.readLock().unlock();
            }
        }

        Map<String, String> all() throws IOException {
            lock.readLock().lock();
            try {
                Map<String, String> result = new TreeMap<>();
                for (String key : index.keySet()) {
                    result.put(key, get(key));
                }
                return result;
            } finally {
                lock.readLock().unlock();
            }
        }

        long size() {
            lock.readLock().lock();
            try {
                return end;
            } finally {
                lock.readLock().unlock();
            }
        }

        void compact() throws IOException {
            lock.writeLock().lock();
            try {
                Path temp = file.resolveSibling(
                        file.getFileName() + ".compact");
                Files.deleteIfExists(temp);
                try (var fresh = new KvStore(temp, false)) {
                    for (String key : index.keySet()) {
                        fresh.put(key, get(key));
                    }
                    fresh.channel.force(true);      // to disk first
                }
                channel.close();
                try {
                    Files.move(temp, file,          // then the swap
                            StandardCopyOption.ATOMIC_MOVE);
                } finally {
                    open();     // the new file or, after a failure, the old
                }
            } finally {
                lock.writeLock().unlock();
            }
        }

        @Override
        public void close() throws IOException {
            lock.writeLock().lock();
            try {
                channel.close();
            } finally {
                lock.writeLock().unlock();
            }
        }
    }

    // ---------- tests ----------
    public static void main(String[] args) throws Exception {
        Path dir = Files.createTempDirectory("kv");
        try {
            basics(dir.resolve("a.log"));
            crashAnywhere(dir.resolve("b.log"));
            manyThreads(dir.resolve("c.log"));
        } finally {
            try (var files = Files.list(dir)) {
                for (Path p : files.toList()) Files.delete(p);
            }
            Files.delete(dir);
        }
    }

    static void basics(Path file) throws IOException {
        try (var store = new KvStore(file, true)) {
            store.put("café", "45");
            store.put("tea", "30");
            store.put("café", "50");
            store.delete("tea");
            System.out.println(store.all() + ", bytes "
                    + store.size());
        }
        try (var store = new KvStore(file, false)) {
            System.out.println("after reopening: " + store.all());
            store.compact();
            System.out.println("compacted: " + store.all()
                    + ", bytes " + store.size());
            store.put("juice", "60");
        }
        try (var store = new KvStore(file, false)) {
            System.out.println("once more: " + store.all());
        }
    }

    static void crashAnywhere(Path file) throws IOException {
        // states after 0, 1, 2… operations
        List<Map<String, String>> states = new ArrayList<>();
        List<Long> ends = new ArrayList<>();
        try (var store = new KvStore(file, false)) {
            states.add(store.all());
            String[][] script = { {"a", "1"}, {"b", "two"},
                    {"a", "3"}, {"b", null}, {"c", ""} };
            for (String[] step : script) {
                if (step[1] == null) store.delete(step[0]);
                else store.put(step[0], step[1]);
                states.add(store.all());
                ends.add(store.size());
            }
        }
        byte[] full = Files.readAllBytes(file);
        int good = 0;
        for (int cut = 0; cut <= full.length; cut++) {
            Files.write(file, Arrays.copyOf(full, cut));
            int whole = 0;      // how many records survived
            while (whole < ends.size() && ends.get(whole) <= cut) {
                whole++;
            }
            try (var store = new KvStore(file, false)) {
                boolean same = states.get(whole).equals(store.all());
                store.put("after", "crash");
                if (same && "crash".equals(store.get("after"))) {
                    good++;
                }
            }
        }
        System.out.println("cuts: " + (full.length + 1)
                + ", survived: " + good);
    }

    static void manyThreads(Path file) throws Exception {
        try (var store = new KvStore(file, false)) {
            var pool = Executors.newFixedThreadPool(5);
            List<Future<?>> jobs = new ArrayList<>();
            for (int t = 0; t < 4; t++) {
                String key = "counter" + t;
                jobs.add(pool.submit(() -> {
                    for (int i = 1; i <= 500; i++) {
                        store.put(key, "" + i);
                        if (!("" + i).equals(store.get(key))) {
                            throw new IllegalStateException(key);
                        }
                    }
                    return null;
                }));
            }
            jobs.add(pool.submit(() -> {
                for (int i = 0; i < 3; i++) {
                    store.compact();
                    Thread.sleep(5);
                }
                return null;
            }));
            for (Future<?> job : jobs) job.get();
            pool.shutdown();
            System.out.println(store.all());
        }
    }
}
```
```output
{café=50}, bytes 70
after reopening: {café=50}
compacted: {café=50}, bytes 19
once more: {café=50, juice=60}
cuts: 71, survived: 71
{counter0=500, counter1=500, counter2=500, counter3=500}
```

Let us read the report. The file had 70 bytes, so there are 71 places to cut it, counting the empty and the whole file. After every cut exactly those operations survived whose records had made it into the file completely: there was never "half a value" or a key that nobody had put. And every time it was possible to go on writing after recovery. The last line shows that four threads were writing while a fifth swapped the file underneath them three times, and nobody felt a thing.

Now a few places that deserve a second look.

**`end += size` comes last.** If `write` or `force` throws in the middle of the work, the index and the end stay as they were, and the next record will land on top of the unfinished one. The same principle as in the bank: first everything that may fail, and the change of state at the very end.

**`write` in a loop.** A channel has the right to write less than it was asked to. With ordinary files this almost never happens until the disk runs out of space.

**`all` calls `get` while already holding the read lock.** The lock is reentrant, so the second acquisition goes through. `compact`, meanwhile, holds the write lock and also calls `get`: taking the read lock under the write lock is allowed, while the other way round it would be an eternal wait.

**The check `k > MAX` before allocating the buffer.** If rubbish sits where the length should be, without this check we would try to allocate two gigabytes. A familiar rule from networking: do not trust a stranger's number, even when the "stranger" is your own disk.

> [!WARNING]
> A `FileChannel` closes if the thread working with it is interrupted with `interrupt()`: the read or write throws a `ClosedByInterruptException`, and the channel becomes unusable for *all* threads. So calling `shutdownNow()` on a pool that uses the store will "break" it until it is next opened. The data will not suffer. If interrupts are common in your program, reopen the channel or read through a `RandomAccessFile`, which takes no notice of them.

:::quiz
The store runs without `sync`. The program put 100 records and died of an `OutOfMemoryError`. The phone was not switched off. How many records will the next run find?
- [ ] None, because `close()` was not called
- [x] All 100
- [ ] Unknown, it depends on what the system had time to write
- [ ] Only those that made it in before the last `compact`
! `write` handed the data to the operating system, and that outlived the death of the process: the cache belongs to it. `force` protects against a loss of power or a crash of the system itself, and neither happened here. The method `close` does not "save" anything either, it only releases the file. It would be another matter if the records had been piling up in the program's own buffer: they would have vanished along with the heap.
:::

## Where to grow

- **The index is always in memory**, so there can be only as many keys as fit there. LSM trees (LevelDB, RocksDB, Cassandra) keep *sorted* files on disk, so a sparse index is enough, and range lookups come along with it.
- **Startup is long**, because it reads the whole log. During compaction Bitcask writes a hint file alongside, with a ready-made index.
- **One operation, one key.** To change two keys indivisibly you need marks for the beginning and end of a transaction. Try them in the exercise.

:::exercise All or nothing
Let us add transactions to the log. It consists of lines:

- `begin`: a group of changes has started;
- `set key value` and `del key`: changes;
- `commit`: the group is complete.

Write `replay(List<String> log)`, which returns the state after recovery as a `TreeMap`. The changes of a group take effect only when its `commit` has been reached. If the log broke off without a `commit`, or a new `begin` turned up, the unfinished group is discarded. There are no changes outside groups in the log.

@hint Keep two things: the current state and the list of lines of the current group.
@hint `begin` clears the list, `set` and `del` add to it, `commit` applies everything to the state.
@hint `line.split(" ", 3)` gives you the command, the key and the value, which may contain spaces.

```java starter
import java.util.*;

public class Main {
    static Map<String, String> replay(List<String> log) {
        Map<String, String> state = new TreeMap<>();
        // TODO
        return state;
    }

    public static void main(String[] args) {
        List<String> log = List.of(
                "begin", "set olia 100", "set ivan 50", "commit",
                "begin", "set olia 70", "set ivan 80", "commit",
                "begin", "set olia 0",               // cut off
                "begin", "del ivan", "set mariia half a hundred", "commit",
                "begin", "set olia 1000000");        // cut off
        System.out.println(replay(log.subList(0, 4)));
        System.out.println(replay(log.subList(0, 7)));
        System.out.println(replay(log.subList(0, 8)));
        System.out.println(replay(log));
    }
}
```
```java solution
import java.util.*;

public class Main {
    static Map<String, String> replay(List<String> log) {
        Map<String, String> state = new TreeMap<>();
        List<String[]> group = new ArrayList<>();
        for (String line : log) {
            String[] p = line.split(" ", 3);
            switch (p[0]) {
                case "begin" -> group.clear();
                case "commit" -> {
                    for (String[] change : group) {
                        if (change[0].equals("del")) {
                            state.remove(change[1]);
                        } else {
                            state.put(change[1], change[2]);
                        }
                    }
                    group.clear();
                }
                default -> group.add(p);
            }
        }
        return state;
    }

    public static void main(String[] args) {
        List<String> log = List.of(
                "begin", "set olia 100", "set ivan 50", "commit",
                "begin", "set olia 70", "set ivan 80", "commit",
                "begin", "set olia 0",               // cut off
                "begin", "del ivan", "set mariia half a hundred", "commit",
                "begin", "set olia 1000000");        // cut off
        System.out.println(replay(log.subList(0, 4)));
        System.out.println(replay(log.subList(0, 7)));
        System.out.println(replay(log.subList(0, 8)));
        System.out.println(replay(log));
    }
}
```
```output
{ivan=50, olia=100}
{ivan=50, olia=100}
{ivan=80, olia=70}
{mariia=half a hundred, olia=70}
```
:::

## Summary

- Appending is safer than editing: a cut can spoil only the last record, and the old data is untouched.
- CRC32 tells an intact record from a damaged one. After a crash you read up to the first corrupted record and cut off the tail.
- `write` hands data to the system, but it is `force` that is guaranteed to put it on the disk. Its price is the price of safety.
- Replace a file like this: a new one alongside, `force`, an atomic rename.
- Crashes can be tested exhaustively, and that is the kind of test that lets you sleep.

Three projects are behind us, and nearly everything from the course came up in them. What remains is the exam. It is long but fair, and it asks about understanding, not memory.
