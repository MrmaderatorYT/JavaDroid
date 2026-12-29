# Атомарні класи та CAS

Лічильник відвідувань, `visits++`, ми рятували вже тричі: `synchronized`, `ReentrantLock` і навіть власним замком на AQS. Щоразу заради однієї-єдиної додачі одиниці потік мав зайти, замкнути двері, зробити крок і відімкнути. Якщо всередині хтось є, його присипляли, а потім будили. Це схоже на те, щоб викликати охорону, коли хочете поставити галочку на аркуші.

Є інший шлях. Не забороняти іншим втручатися, а *помітити* втручання й спробувати ще раз. Один раз ми вже бачили таку думку в оптимістичному читанні. Тут вона стає повноцінною заміною замкам.

## Лічильник без замка

```java run jvm
import java.util.concurrent.atomic.AtomicInteger;

public class Main {
    static int plain = 0;
    static final AtomicInteger atomic = new AtomicInteger();

    public static void main(String[] args) throws InterruptedException {
        Thread[] threads = new Thread[4];
        for (int t = 0; t < threads.length; t++) {
            threads[t] = new Thread(() -> {
                for (int i = 0; i < 25_000; i++) {
                    plain++;
                    atomic.incrementAndGet();
                }
            });
            threads[t].start();
        }
        for (Thread thread : threads) thread.join();
        System.out.println("звичайний: " + plain);
        System.out.println("атомарний: " + atomic.get());
    }
}
```
```output any
звичайний: 71508
атомарний: 100000
```

Перший рядок щоразу інший, другий завжди точний. **Атомарний** означає «неподільний»: ніхто не побачить операцію зробленою наполовину. У пакеті `java.util.concurrent.atomic` чотири основні класи: `AtomicInteger`, `AtomicLong`, `AtomicBoolean` і `AtomicReference<V>`. Усередині кожного одне `volatile`-поле, тож видимість теж гарантована.

Методи названо послідовно, і порядок слів тут має значення:

| Метод | Повертає | Аналог |
|---|---|---|
| `incrementAndGet()` | нове значення | `++i` |
| `getAndIncrement()` | старе значення | `i++` |
| `addAndGet(5)` | нове | `i += 5` |
| `getAndSet(0)` | старе, а лишає 0 | обмін |

Але як це може працювати без замка? Прочитати, додати й записати — однаково три дії.

## Одна інструкція, на якій тримається все

Відповідь дає процесор. Він має інструкцію, що виконує неподільно цілу умову: «якщо за цією адресою лежить *саме те*, що я очікую, поклади нове; і скажи, чи вийшло». Це **compare-and-set** (або compare-and-swap), скорочено **CAS**. У Java вона виглядає як метод:

```java run
AtomicInteger seats = new AtomicInteger(10);

System.out.println(seats.compareAndSet(10, 9) + " → " + seats.get());
System.out.println(seats.compareAndSet(10, 9) + " → " + seats.get());
System.out.println(seats.compareAndSet(9, 8) + " → " + seats.get());
```
```output
true → 9
false → 9
true → 8
```

Другий виклик виходив із застарілих відомостей («місць десять») і чесно отримав відмову. Нічого не зіпсовано, досить прочитати свіже значення й повторити. Звідси взірець, на якому стоїть увесь безблоковий світ, — **CAS-цикл**:

```java run
AtomicInteger price = new AtomicInteger(200);

int old, next;
do {
    old = price.get();                  // 1. прочитали
    next = old - old / 10;              // 2. порахували осторонь
} while (!price.compareAndSet(old, next));  // 3. вклали або повторили

System.out.println(price.get());
```
```output
180
```

Прочитай, порахуй, спробуй укласти. Не вдалося — хтось випередив, починай спочатку зі свіжих даних. На часовій шкалі двох потоків це виглядає так:

```text
потік A: get=5 ─ рахує 6 ─ CAS(5,6) ✓
потік B: get=5 ─ рахує 6 ───────── CAS(5,6) ✗
         get=6 ─ рахує 7 ─ CAS(6,7) ✓            разом 7
```

Порівняйте з гонитвою у `counter++`: там потік B мовчки записав би 6 і загубив роботу A. Тут він *дізнався*, що запізнився.

Цей підхід називають **безблоковим** (lock-free). Його головна властивість така: якщо чийсь CAS не вдався, то тільки тому, що чийсь інший вдався. Хтось завжди просувається вперед. А потік, який операційна система приспала посеред обчислень, нікого не тримає: замка ж у нього немає. Дедлок у такому коді неможливий.

> [!DEEP]
> На x86 це одна інструкція `cmpxchg` із префіксом `lock`. Процесори ARM, зокрема у вашому телефоні, історично діяли інакше: пара `ldxr`/`stxr` (load-linked / store-conditional) читає комірку з позначкою, а запис проходить, тільки якщо позначка вціліла. Починаючи з ARMv8.1 з'явилося розширення LSE з готовими інструкціями `cas` і `ldadd`. JVM дивиться, на чому її запустили, і вибирає найкраще. Тому для `incrementAndGet()` на багатьох процесорах циклу взагалі немає: одна інструкція атомарного додавання.

## Довільна функція замість циклу

Писати цикл щоразу не треба. `updateAndGet` прийме функцію й повторить її стільки разів, скільки знадобиться:

```java run
AtomicInteger price = new AtomicInteger(200);
System.out.println(price.updateAndGet(p -> p - p / 10));
System.out.println(price.getAndUpdate(p -> p + 5));
System.out.println(price.get());

AtomicInteger record = new AtomicInteger(120);
record.accumulateAndGet(95, Math::max);
System.out.println("рекорд: " + record.get());
record.accumulateAndGet(140, Math::max);
System.out.println("рекорд: " + record.get());
```
```output
180
180
185
рекорд: 120
рекорд: 140
```

> [!WARNING]
> Функція в `updateAndGet` може виконатися кілька разів для однієї зміни. Не друкуйте в ній, не надсилайте листів і не змінюйте інших об'єктів: повтор зробить це вдруге. Лише чиста залежність результату від аргументу.

:::quiz
У касі `AtomicInteger seats`. Код продажу: `if (seats.get() > 0) seats.decrementAndGet();`. Чи можна продати більше місць, ніж є?
- [ ] Ні, обидві операції атомарні
- [ ] Ні, бо поле всередині `volatile`
- [x] Так: між перевіркою і зменшенням інший потік може забрати останнє місце
- [ ] Так, бо `decrementAndGet` не атомарний
! Дві атомарні операції поспіль не утворюють однієї атомарної. Це знайома нам помилка check-then-act. Перевірку й зміну треба звести в один CAS, наприклад `seats.getAndUpdate(s -> s > 0 ? s - 1 : 0) > 0`.
:::

## AtomicReference: безблоковий стек

Одне число — це добре, але справжні структури складніші. Хитрість у тому, щоб увесь стан ховався за **одним посиланням**, і тоді його можна поміняти одним CAS. Найкрасивіший приклад запропонував 1986 року Кент Трайбер: стек як однозв'язний список, у якого рухається тільки вершина.

```java run jvm
import java.util.concurrent.atomic.AtomicReference;

public class Main {
    static class TreiberStack<T> {
        private record Node<T>(T value, Node<T> next) {}

        private final AtomicReference<Node<T>> top = new AtomicReference<>();

        void push(T value) {
            Node<T> old;
            Node<T> fresh;
            do {
                old = top.get();
                fresh = new Node<>(value, old);
            } while (!top.compareAndSet(old, fresh));
        }

        T pop() {
            Node<T> old;
            do {
                old = top.get();
                if (old == null) return null;
            } while (!top.compareAndSet(old, old.next()));
            return old.value();
        }
    }

    public static void main(String[] args) throws InterruptedException {
        TreiberStack<Integer> stack = new TreiberStack<>();
        Thread[] writers = new Thread[4];
        for (int t = 0; t < writers.length; t++) {
            writers[t] = new Thread(() -> {
                for (int i = 1; i <= 1000; i++) stack.push(i);
            });
            writers[t].start();
        }
        for (Thread writer : writers) writer.join();

        int count = 0;
        long sum = 0;
        for (Integer v = stack.pop(); v != null; v = stack.pop()) {
            count++;
            sum += v;
        }
        System.out.println("елементів: " + count + ", сума: " + sum);
    }
}
```
```output
елементів: 4000, сума: 2002000
```

Чотири потоки, жодного замка, нічого не загублено. Новий вузол готують осторонь, де його ніхто не бачить, а потім одним рухом переставляють вершину. Вузли незмінні (це записи), тому читач ніколи не застане напівготовий.

```text
 до CAS:     top ──→ [B] ──→ [A] ──→ null
                       ↑
             нове:    [C]        лише ми його бачимо

 після CAS:  top ──→ [C] ──→ [B] ──→ [A] ──→ null
```

Тим самим способом атомарно змінюють *кілька* полів одразу: складіть їх у незмінний запис, а запис покладіть в `AtomicReference`.

```java run
record Range(int low, int high) {}

AtomicReference<Range> range = new AtomicReference<>(new Range(0, 10));
range.updateAndGet(r -> new Range(r.low() + 5, r.high() + 5));
System.out.println(range.get());

Range mine = new Range(5, 15);
System.out.println(mine.equals(range.get()));
System.out.println(range.compareAndSet(mine, new Range(0, 0)));
```
```output
Range[low=5, high=15]
true
false
```

Останній рядок — пастка, на яку варто наступити тут, а не в роботі. `compareAndSet` порівнює посилання через `==`, а не через `equals`. Рівний за вмістом запис, створений окремо, йому чужий. З тієї ж причини `AtomicReference<Integer>` поводиться дивно, щойно числа виходять за межі кешу обгорток (−128…127). Для чисел є `AtomicInteger`.

:::quiz
Скільки разів CAS у методі `push` може не вдатися одному потокові?
- [ ] Не більше одного: на другій спробі він має пріоритет
- [x] Скільки завгодно, але кожна невдача означає, що інший потік просунувся
- [ ] Стільки, скільки в системі ядер
- [ ] Жодного, якщо поле `top` — `volatile`
! Безблоковість обіцяє поступ системі загалом, а не кожному потокові. Невдаха теоретично може повторювати довго, на практиці ж суперництво швидко розсмоктується. Черги чи пріоритету в CAS немає, а `volatile` дає видимість, не виграш у перегонах.
:::

## Проблема ABA

CAS питає: «чи там досі те саме значення?» Але «те саме» і «ніхто не чіпав» — різні речі. Значення могло бути A, стати B і повернутися до A. CAS цього не помітить.

Приклад із життя: ви залишили на столі повну склянку, відвернулися, хтось її випив і налив знову. Склянка така сама, а історія інша. Для лічильника байдуже, 5 є 5. Для структури з вузлами може бути смертельно: у мовах із ручним керуванням пам'яттю вузол звільняють, за тією самою адресою виникає новий, і CAS радо приймає чужинця за старого знайомого.

У Java стек Трайбера від цього здебільшого захищений збирачем сміття: поки ми тримаємо посилання `old`, об'єкт живий, і на його місці не з'явиться інший. Проблема повертається, якщо вузли **використовують повторно**. Тоді до посилання додають номер версії, який лише росте:

```java run
String a = "A";
String b = "B";
var cell = new AtomicStampedReference<>(a, 0);

int[] holder = new int[1];
String seen = cell.get(holder);         // посилання і версія разом
int version = holder[0];

cell.compareAndSet(a, b, 0, 1);         // хтось змінив A → B
cell.compareAndSet(b, a, 1, 2);         // і повернув B → A

System.out.println("те саме посилання: " + (cell.getReference() == seen));
System.out.println("версія: була " + version + ", стала " + cell.getStamp());
System.out.println("CAS: " + cell.compareAndSet(seen, b, version, 3));
```
```output
те саме посилання: true
версія: була 0, стала 2
CAS: false
```

`AtomicStampedReference` порівнює пару «посилання + число», і підміна виявлена. Його молодший брат `AtomicMarkableReference` зберігає замість числа один прапорець, наприклад «вузол логічно видалено».

## Масиви лічильників

Оголосити `volatile int[]` — це зробити `volatile` *посилання* на масив, а не його комірки. Коли потрібні атомарні елементи, беріть `AtomicIntegerArray`, `AtomicLongArray` або `AtomicReferenceArray`:

```java run jvm
import java.util.concurrent.atomic.AtomicIntegerArray;

public class Main {
    public static void main(String[] args) throws InterruptedException {
        String text = "мама мила раму";
        String letters = "амилру";
        AtomicIntegerArray counts = new AtomicIntegerArray(letters.length());

        Thread[] threads = new Thread[3];
        for (int t = 0; t < threads.length; t++) {
            threads[t] = new Thread(() -> {
                for (char c : text.toCharArray()) {
                    int index = letters.indexOf(c);
                    if (index >= 0) counts.incrementAndGet(index);
                }
            });
            threads[t].start();
        }
        for (Thread thread : threads) thread.join();
        System.out.println(letters + " " + counts);
    }
}
```
```output
амилру [12, 12, 3, 3, 3, 3]
```

Це легше, ніж масив з окремих `AtomicInteger`: немає мільйона дрібних об'єктів із заголовками, лише один суцільний масив чисел.

## Коли замок усе ж кращий

Атоми не роблять замки застарілими. CAS охоплює **одну** комірку. Щоб узгоджено змінити дві незалежні, доведеться або ховати їх за одним посиланням, або брати замок. Щоб *дочекатися* події, потрібне присипляння, а CAS-цикл уміє хіба що крутитися, гріючи процесор. І ще одне: якщо обчислення всередині циклу довге, а охочих багато, більшість роботи викидатиметься на повтори. Тоді стояти в черзі дешевше, ніж бігати по колу.

Практичне правило: лічильник, прапорець «уже запущено», посилання на поточний незмінний стан — атом. Складніше за це — замок або готова колекція. Власні безблокові структури лишіть ученим: довести їхню правильність напрочуд важко, і навіть у наукових статтях помилки знаходили через роки.

:::exercise Каса з обмеженням
Є каса на певну кількість місць. Допишіть `sell(int count)`: якщо вільних місць **не менше** за `count`, атомарно відняти їх і повернути `true`; якщо менше, нічого не змінити й повернути `false`. Замками не користуйтеся, а `seats` ніколи не має ставати від'ємним, навіть на мить.

@hint Прочитайте значення в локальну змінну. Замало місць — одразу `return false`.
@hint Далі `compareAndSet(old, old - count)`. Вийшло — `return true`, ні — новий оберт циклу.
@hint Зручна форма — `while (true) { … }` із двома `return` усередині.

```java starter jvm
import java.util.concurrent.atomic.AtomicInteger;

public class Main {
    static final AtomicInteger seats = new AtomicInteger(100);
    static final AtomicInteger sold = new AtomicInteger();

    static boolean sell(int count) {
        // TODO: CAS-цикл
        return false;
    }

    public static void main(String[] args) throws InterruptedException {
        Thread[] cashiers = new Thread[4];
        for (int t = 0; t < cashiers.length; t++) {
            cashiers[t] = new Thread(() -> {
                for (int i = 0; i < 20; i++) {
                    if (sell(3)) sold.addAndGet(3);
                }
            });
            cashiers[t].start();
        }
        for (Thread cashier : cashiers) cashier.join();
        System.out.println("продано " + sold + ", лишилося " + seats);
        System.out.println("одне місце: " + sell(1) + ", ще одне: " + sell(1));
    }
}
```
```java solution jvm
import java.util.concurrent.atomic.AtomicInteger;

public class Main {
    static final AtomicInteger seats = new AtomicInteger(100);
    static final AtomicInteger sold = new AtomicInteger();

    static boolean sell(int count) {
        while (true) {
            int old = seats.get();
            if (old < count) return false;
            if (seats.compareAndSet(old, old - count)) return true;
        }
    }

    public static void main(String[] args) throws InterruptedException {
        Thread[] cashiers = new Thread[4];
        for (int t = 0; t < cashiers.length; t++) {
            cashiers[t] = new Thread(() -> {
                for (int i = 0; i < 20; i++) {
                    if (sell(3)) sold.addAndGet(3);
                }
            });
            cashiers[t].start();
        }
        for (Thread cashier : cashiers) cashier.join();
        System.out.println("продано " + sold + ", лишилося " + seats);
        System.out.println("одне місце: " + sell(1) + ", ще одне: " + sell(1));
    }
}
```
```output
продано 99, лишилося 1
одне місце: true, ще одне: false
```
:::

## Підсумок

- CAS — неподільне «якщо досі так, як я думав, заміни». Це інструкція процесора, а не хитрість бібліотеки.
- CAS-цикл читає, рахує осторонь і вкладає результат; невдача означає повтор зі свіжими даними.
- `updateAndGet` і `accumulateAndGet` пишуть цикл за вас, але функція має бути чистою.
- `AtomicReference` плюс незмінний об'єкт дають атомарну зміну кількох полів. Порівняння там за `==`.
- «Те саме значення» не означає «нічого не сталося»: від ABA рятує номер версії.

Атом — чудовий лічильник, доки в нього не вцілять десятки потоків водночас. Що стається тоді й до чого тут рядок кешу, розберемо в наступному уроці.
