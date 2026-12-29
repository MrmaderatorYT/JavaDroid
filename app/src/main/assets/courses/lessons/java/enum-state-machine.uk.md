# Проєкт: скінченний автомат замовлення

У службу підтримки інтернет-магазину пише обурений клієнт: «Я скасував замовлення, а його все одно привезли». Розробник дивиться в базу й бачить: замовлення *одночасно* скасоване, оплачене й доставлене. Як таке можливо? Легко, якщо стан зберігати ось так:

```java
class Order {
    boolean paid;
    boolean shipped;
    boolean delivered;
    boolean cancelled;
}
```

Чотири прапорці дають 2⁴ = 16 комбінацій. Змістовних серед них п'ять чи шість. Решта — це помилки, які лише чекають свого часу: доставлене, але не оплачене; скасоване й відправлене. Нічого в програмі не заважає їм виникнути.

У цьому проєкті ми побудуємо замовлення, яке в неможливому стані опинитися *не може*. Інструмент, яким ми скористаємося, старший за Java: це **скінченний автомат** (finite-state machine).

## Розминка: світлофор

Скінченний автомат складається з трьох речей: перелік станів, поточний стан і правила переходу. Найпростіший знайомий усім автомат висить над перехрестям:

```text
      ┌──────────┐  30 с   ┌──────────┐
 ────►│ ЧЕРВОНИЙ ├────────►│ ЗЕЛЕНИЙ  │
      └──────────┘         └────┬─────┘
           ▲                    │ 25 с
           │     3 с       ┌────▼─────┐
           └───────────────┤  ЖОВТИЙ  │
                           └──────────┘
```

Стани — це enum, тут і думати нема про що. А правило переходу — метод, який для кожного стану повертає наступний:

```java run
public class Main {
    enum Light {
        RED(30), GREEN(25), YELLOW(3);

        final int seconds;
        Light(int seconds) { this.seconds = seconds; }

        Light next() {
            return switch (this) {
                case RED -> GREEN;
                case GREEN -> YELLOW;
                case YELLOW -> RED;
            };
        }
    }

    public static void main(String[] args) {
        Light light = Light.RED;
        int time = 0;
        for (int i = 0; i < 5; i++) {
            System.out.println(time + " с: " + light);
            time += light.seconds;
            light = light.next();
        }
    }
}
```
```output
0 с: RED
30 с: GREEN
55 с: YELLOW
58 с: RED
88 с: GREEN
```

Світлофор не може бути червоним і зеленим водночас: змінна `light` тримає рівно одну константу. Неможливий стан неможливо навіть *записати*. Це і є головна ідея, а решта уроку — її розвиток.

:::quiz
Чому перехід світлофора написано через `switch`, а не як `values()[(ordinal() + 1) % 3]`?
- [ ] `ordinal()` не можна викликати всередині enum
- [ ] Варіант з `ordinal()` працював би помітно повільніше
- [x] Порядок оголошення став би прихованим правилом: переставив константи — зламав перехрестя
- [ ] Остача від ділення не працює з enum
! Обидва варіанти дають той самий результат, доки ніхто не змінить порядку. Наприклад, хтось упорядкує кольори за абеткою, і після червоного запалиться жовтий. У `switch` правило записано явно, і перестановка констант його не зачіпає.
:::

## Крок 1. Намалювати переходи

Замовлення складніше: воно не рухається саме, а реагує на *події*, і з одного стану може бути кілька виходів. Перш ніж писати код, намалюймо все на папері. Це не формальність: більшість суперечок із замовником вирішується саме на цьому рисунку.

```text
          PAY            SHIP            DELIVER
 ┌─────┐      ┌──────┐       ┌─────────┐       ┌───────────┐
 │ NEW ├─────►│ PAID ├──────►│ SHIPPED ├──────►│ DELIVERED │
 └──┬──┘      └──┬───┘       └─────────┘       └───────────┘
    │ CANCEL     │ CANCEL
    │            ▼
    │      ┌───────────┐
    └─────►│ CANCELLED │
           └───────────┘
```

Прямокутники — стани, стрілки — події. Дві речі видно одразу. Скасувати можна нове й оплачене замовлення, але не те, що вже в дорозі: стрілки `CANCEL` від `SHIPPED` немає. А з `DELIVERED` і `CANCELLED` стрілок не виходить зовсім. Такі стани називають **кінцевими**.

## Крок 2. Перша спроба: сусіди в конструкторі

Ми вміємо передавати константам параметри. То хай кожен стан знає, куди з нього можна потрапити:

```java compile-fail
enum Status {
    NEW(PAID, CANCELLED),
    PAID(SHIPPED, CANCELLED),
    SHIPPED(DELIVERED),
    DELIVERED,
    CANCELLED;

    private final Status[] next;
    Status(Status... next) { this.next = next; }
}
```

Виглядає чудово, але компілятор відповідає `illegal forward reference`. Константи створюються згори вниз, і поки будується `NEW`, об'єкта `PAID` ще не існує. Переставляти їх марно: якби в автоматі було коло, як у світлофорі, жоден порядок не допоміг би.

Отже, правила треба описати *після* того, як усі константи створено. Підійде метод зі `switch`: він виконується пізніше, коли всі стани вже на місці.

```java run
import java.util.EnumSet;
import java.util.Set;

public class Main {
    enum Status {
        NEW, PAID, SHIPPED, DELIVERED, CANCELLED;

        Set<Status> allowed() {
            return switch (this) {
                case NEW -> EnumSet.of(PAID, CANCELLED);
                case PAID -> EnumSet.of(SHIPPED, CANCELLED);
                case SHIPPED -> EnumSet.of(DELIVERED);
                case DELIVERED, CANCELLED -> EnumSet.noneOf(Status.class);
            };
        }

        boolean isFinal() { return allowed().isEmpty(); }
    }

    public static void main(String[] args) {
        for (Status status : Status.values()) {
            System.out.println(status + " -> " + status.allowed()
                    + (status.isFinal() ? " кінець" : ""));
        }
    }
}
```
```output
NEW -> [PAID, CANCELLED]
PAID -> [SHIPPED, CANCELLED]
SHIPPED -> [DELIVERED]
DELIVERED -> [] кінець
CANCELLED -> [] кінець
```

Рисунок перетворився на код майже дослівно. І коли з'явиться шостий стан, `switch` не скомпілюється, доки ви не вирішите, куди з нього йти.

## Крок 3. Події

Поки що ми знаємо, *куди* можна перейти, але не *чому*. Склад не каже «перейди в SHIPPED», він каже «ми відправили». Різниця не лише в словах. Якщо зовнішній код сам призначає новий стан, то саме він вирішує, що відбувається, і правила знову розповзаються програмою. Хай ззовні приходить подія, а стан вирішує сам.

Опишімо події другим переліком, а правила — методом `on`: «ти в такому стані, сталося таке, хто ти тепер?».

```java
enum Event { PAY, SHIP, DELIVER, CANCEL }

Status on(Event event) {
    return switch (this) {
        case NEW -> switch (event) {
            case PAY -> PAID;
            case CANCEL -> CANCELLED;
            default -> throw refuse(event);
        };
        case PAID -> switch (event) {
            case SHIP -> SHIPPED;
            case CANCEL -> CANCELLED;
            default -> throw refuse(event);
        };
        // ...
    };
}
```

Вкладені `switch` працюють, проте читати їх уже важко. Насправді перед нами *таблиця*: рядок — стан, стовпець — подія, у клітинці — новий стан.

| | PAY | SHIP | DELIVER | CANCEL |
|---|---|---|---|---|
| NEW | PAID | — | — | CANCELLED |
| PAID | — | SHIPPED | — | CANCELLED |
| SHIPPED | — | — | DELIVERED | — |
| DELIVERED | — | — | — | — |
| CANCELLED | — | — | — | — |

То й запишімо її як дані. Кожен стан тримає `EnumMap` «подія → наступний стан», а заповнюємо таблицю в статичному блоці, коли всі константи вже існують. Прийом знайомий з уроку про параметри.

```java run
import java.util.Collections;
import java.util.EnumMap;
import java.util.Map;
import java.util.Set;

public class Main {
    enum Event { PAY, SHIP, DELIVER, CANCEL }

    enum Status {
        NEW, PAID, SHIPPED, DELIVERED, CANCELLED;

        private final Map<Event, Status> moves = new EnumMap<>(Event.class);

        static {
            NEW.moves.put(Event.PAY, PAID);
            NEW.moves.put(Event.CANCEL, CANCELLED);
            PAID.moves.put(Event.SHIP, SHIPPED);
            PAID.moves.put(Event.CANCEL, CANCELLED);
            SHIPPED.moves.put(Event.DELIVER, DELIVERED);
        }

        Set<Event> events() {
            return Collections.unmodifiableSet(moves.keySet());
        }

        Status on(Event event) {
            Status next = moves.get(event);
            if (next == null) {
                throw new IllegalStateException("у стані " + this
                        + " подія " + event + " неможлива, дозволено "
                        + events());
            }
            return next;
        }
    }

    public static void main(String[] args) {
        System.out.println(Status.NEW.on(Event.PAY));
        try {
            Status.SHIPPED.on(Event.CANCEL);
        } catch (IllegalStateException e) {
            System.out.println(e.getMessage());
        }
    }
}
```
```output
PAID
у стані SHIPPED подія CANCEL неможлива, дозволено [DELIVER]
```

Метод `events` віддає множину крізь незмінну обгортку. `keySet()` — це не копія, а вікно в сам словник, і `remove` через нього стер би правило для всієї програми.

Тепер скарга з початку уроку неможлива. Спроба скасувати відправлене замовлення завершиться зрозумілою відмовою, а не зіпсованими даними. Придивіться до тексту: він каже, *де* ми, *що* сталося і *що було б можна*. Тому, хто читатиме журнал уночі, більше нічого й не потрібно.

> [!NOTE]
> Ми обрали виняток `IllegalStateException`: він означає «метод викликано в невідповідний момент». Якби подія приходила від користувача, який натиснув не ту кнопку, доречнішою була б звичайна відповідь `false` або повідомлення. Виняток — для помилок у програмі. Детальніше про цей вибір — у розділі про винятки.

:::quiz
Чому поле `moves` заповнюється в статичному блоці, а не в конструкторі `Status`?
- [ ] У конструкторі enum не можна створювати `EnumMap`
- [ ] Конструктор enum виконується щоразу, коли звертаються до константи
- [ ] Статичний блок виконується раніше за конструктори
- [x] Під час роботи конструктора інші константи ще не створені, тож послатися на них неможливо
! Словник можна створити будь-де, і він справді створюється разом з об'єктом. А от значення `PAID` для словника `NEW` з'явиться лише згодом. Статичний блок стоїть після констант і виконується, коли вони всі вже є.
:::

## Крок 4. Замовлення з пам'яттю

Стан відповідає лише за правила. Саме замовлення — звичайний клас, що має номер, поточний стан та історію. Історію зберігаємо записами: рядок історії — це чисті дані, які ніколи не змінюються.

```java run
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

public class Main {
    enum Event { PAY, SHIP, DELIVER, CANCEL }

    enum Status {
        NEW, PAID, SHIPPED, DELIVERED, CANCELLED;

        private final Map<Event, Status> moves = new EnumMap<>(Event.class);

        static {
            NEW.moves.put(Event.PAY, PAID);
            NEW.moves.put(Event.CANCEL, CANCELLED);
            PAID.moves.put(Event.SHIP, SHIPPED);
            PAID.moves.put(Event.CANCEL, CANCELLED);
            SHIPPED.moves.put(Event.DELIVER, DELIVERED);
        }

        Status on(Event event) {
            Status next = moves.get(event);
            if (next == null) {
                throw new IllegalStateException(this + ": " + event
                        + " неможливо, дозволено " + moves.keySet());
            }
            return next;
        }
    }

    record Step(Status from, Event event, Status to) {
        @Override
        public String toString() {
            return from + " --" + event + "--> " + to;
        }
    }

    static class Order {
        private final int number;
        private final List<Step> history = new ArrayList<>();
        private Status status = Status.NEW;

        Order(int number) { this.number = number; }

        void handle(Event event) {
            Status next = status.on(event);      // може відмовити
            history.add(new Step(status, event, next));
            status = next;
        }

        Status status() { return status; }
        List<Step> history() { return List.copyOf(history); }
    }

    public static void main(String[] args) {
        Order order = new Order(17);
        order.handle(Event.PAY);
        order.handle(Event.SHIP);
        try {
            order.handle(Event.CANCEL);
        } catch (IllegalStateException e) {
            System.out.println("відмова: " + e.getMessage());
        }
        order.handle(Event.DELIVER);

        System.out.println("№" + order.number + " " + order.status());
        for (Step step : order.history()) System.out.println(step);
    }
}
```
```output
відмова: SHIPPED: CANCEL неможливо, дозволено [DELIVER]
№17 DELIVERED
NEW --PAY--> PAID
PAID --SHIP--> SHIPPED
SHIPPED --DELIVER--> DELIVERED
```

У методі `handle` важливий порядок рядків. Спершу питаємо в автомата дозволу, і якщо він відмовляє винятком, до історії й поля `status` черга не доходить. Замовлення лишається таким, яким було. Якби запис в історію стояв першим, після відмови там з'явився б перехід, якого не було.

Сетера `setStatus` немає взагалі. Єдиний спосіб змінити стан — повідомити про подію. Саме це й забезпечує гарантію, а не дисципліна програмістів.

## Крок 5. Перевірити сам автомат

Коли правила записано даними, програма може їх дослідити. Два корисні запитання до будь-якого автомата: чи всі стани досяжні з початкового і чи з кожного стану можна дійти до кінця? Забута стрілка — типова помилка, а знайти її легко: стартуємо з `NEW` і йдемо всіма дозволеними шляхами, позначаючи відвідане.

```java run
import java.util.EnumSet;
import java.util.Set;

public class Main {
    enum Status {
        NEW, PAID, PACKED, SHIPPED, DELIVERED, CANCELLED;

        Set<Status> allowed() {
            return switch (this) {
                case NEW -> EnumSet.of(PAID, CANCELLED);
                case PAID -> EnumSet.of(SHIPPED, CANCELLED);
                case PACKED -> EnumSet.of(SHIPPED);
                case SHIPPED -> EnumSet.of(DELIVERED);
                case DELIVERED, CANCELLED -> EnumSet.noneOf(Status.class);
            };
        }
    }

    static void visit(Status status, Set<Status> seen) {
        if (!seen.add(status)) return;       // тут уже були
        for (Status next : status.allowed()) visit(next, seen);
    }

    public static void main(String[] args) {
        Set<Status> reachable = EnumSet.noneOf(Status.class);
        visit(Status.NEW, reachable);
        System.out.println("досяжні:   " + reachable);
        System.out.println("недосяжні: " + EnumSet.complementOf(
                EnumSet.copyOf(reachable)));
    }
}
```
```output
досяжні:   [NEW, PAID, SHIPPED, DELIVERED, CANCELLED]
недосяжні: [PACKED]
```

Хтось додав стан «запаковано», описав вихід із нього, але забув про вхід. Компілятор тут безсилий, адже `switch` вичерпний. А коротка перевірка, яку можна запускати разом із тестами, знаходить проблему за мить. Метод `add` повертає `false`, якщо елемент уже був; завдяки цьому рекурсія не зациклюється навіть на автоматі з колом.

Друге запитання перевіряється тим самим методом: викличте `visit` окремо для кожного стану й подивіться, чи потрапив до `seen` бодай один кінцевий. Якщо ні, перед вами глухий кут, з якого замовлення ніколи не вибереться.

> [!DEEP]
> Скінченні автомати всюди. TCP-з'єднання проходить стани на зразок `SYN_SENT` і `ESTABLISHED`, потік у Java має свій enum `Thread.State`, екран Android-застосунку — життєвий цикл `CREATED`, `STARTED`, `RESUMED`. Регулярні вирази теж виростають з теорії автоматів. Щоразу, коли кілька `boolean` описують «етап» чогось, придивіться: найпевніше, там ховається автомат.

:::exercise Повернення товару
Магазин дозволив повертати доставлене. Розширте автомат:

- нова подія `RETURN`: з `DELIVERED` веде в новий стан `RETURNED`;
- нова подія `REFUND`: з `RETURNED` веде в новий стан `REFUNDED`;
- крім того, `REFUND` тепер можлива з `CANCELLED`, але *лише якщо замовлення було оплачене*. За скасоване до оплати повертати нічого.

Останнє правило залежить від минулого. Найчесніше рішення — розрізнити два стани: `CANCELLED` (скасовано до оплати, кінцевий) і `CANCELLED_PAID` (скасовано після оплати, звідти `REFUND` веде в `REFUNDED`). Отже, `CANCEL` з `PAID` має вести в `CANCELLED_PAID`.

Метод `run` і формат виводу готові: він друкує кінцевий стан або стан і подію, на якій сталася відмова.

@hint Додайте константи в обидва переліки, а нові стрілки — у статичний блок.
@hint Не забудьте *змінити* наявну стрілку `PAID` + `CANCEL`, а не лише додати нові.

```java starter
import java.util.EnumMap;
import java.util.Map;

public class Main {
    enum Event { PAY, SHIP, DELIVER, CANCEL, RETURN, REFUND }

    enum Status {
        NEW, PAID, SHIPPED, DELIVERED, CANCELLED;   // TODO

        private final Map<Event, Status> moves = new EnumMap<>(Event.class);

        static {
            NEW.moves.put(Event.PAY, PAID);
            NEW.moves.put(Event.CANCEL, CANCELLED);
            PAID.moves.put(Event.SHIP, SHIPPED);
            PAID.moves.put(Event.CANCEL, CANCELLED);
            SHIPPED.moves.put(Event.DELIVER, DELIVERED);
            // TODO: нові стрілки
        }

        Status on(Event event) { return moves.get(event); }
    }

    static String run(Event... events) {
        Status status = Status.NEW;
        for (Event event : events) {
            Status next = status.on(event);
            if (next == null) return status + " відхилив " + event;
            status = next;
        }
        return status.toString();
    }

    public static void main(String[] args) {
        System.out.println(run(Event.PAY, Event.SHIP, Event.DELIVER,
                Event.RETURN, Event.REFUND));
        System.out.println(run(Event.PAY, Event.CANCEL, Event.REFUND));
        System.out.println(run(Event.CANCEL, Event.REFUND));
        System.out.println(run(Event.PAY, Event.CANCEL));
        System.out.println(run(Event.PAY, Event.SHIP, Event.RETURN));
    }
}
```
```java solution
import java.util.EnumMap;
import java.util.Map;

public class Main {
    enum Event { PAY, SHIP, DELIVER, CANCEL, RETURN, REFUND }

    enum Status {
        NEW, PAID, SHIPPED, DELIVERED, RETURNED,
        CANCELLED, CANCELLED_PAID, REFUNDED;

        private final Map<Event, Status> moves = new EnumMap<>(Event.class);

        static {
            NEW.moves.put(Event.PAY, PAID);
            NEW.moves.put(Event.CANCEL, CANCELLED);
            PAID.moves.put(Event.SHIP, SHIPPED);
            PAID.moves.put(Event.CANCEL, CANCELLED_PAID);
            SHIPPED.moves.put(Event.DELIVER, DELIVERED);
            DELIVERED.moves.put(Event.RETURN, RETURNED);
            RETURNED.moves.put(Event.REFUND, REFUNDED);
            CANCELLED_PAID.moves.put(Event.REFUND, REFUNDED);
        }

        Status on(Event event) { return moves.get(event); }
    }

    static String run(Event... events) {
        Status status = Status.NEW;
        for (Event event : events) {
            Status next = status.on(event);
            if (next == null) return status + " відхилив " + event;
            status = next;
        }
        return status.toString();
    }

    public static void main(String[] args) {
        System.out.println(run(Event.PAY, Event.SHIP, Event.DELIVER,
                Event.RETURN, Event.REFUND));
        System.out.println(run(Event.PAY, Event.CANCEL, Event.REFUND));
        System.out.println(run(Event.CANCEL, Event.REFUND));
        System.out.println(run(Event.PAY, Event.CANCEL));
        System.out.println(run(Event.PAY, Event.SHIP, Event.RETURN));
    }
}
```
```output
REFUNDED
REFUNDED
CANCELLED відхилив REFUND
CANCELLED_PAID
SHIPPED відхилив RETURN
```
:::

## Підсумок

- Кілька `boolean`, що описують етап життя об'єкта, породжують неможливі комбінації. Один enum-стан їх виключає.
- Автомат — це стани, події та таблиця переходів. Спершу рисунок, потім код.
- Константи не можуть посилатися одна на одну в конструкторі; переходи описуйте в методі або в статичному блоці через `EnumMap`.
- Зовнішній код повідомляє про подію, а не призначає стан. Спершу перевірка, потім зміна й запис в історію.
- Правила, записані як дані, можна перевірити програмно: знайти недосяжні стани чи глухі кути.

Розв'язок останньої вправи натякає на обмеження enum. Стану `SHIPPED` пасував би номер посилки, а `CANCELLED` — причина, але в константи один набір полів на всіх. Коли кожному варіанту потрібні *власні дані*, на сцену виходять `sealed` і `record` разом зі зразками, з яких починається наступний розділ.
