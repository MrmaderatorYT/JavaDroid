# Instant, ZonedDateTime і часові пояси

Друг із Токіо пише: «Зідзвонімося завтра о 10:00». О котрій вам прокидатися? Без уточнення не скажеш: чия десята, його чи ваша? І чиє «завтра», якщо в Токіо воно починається на шість чи сім годин раніше?

`LocalDateTime` з минулого уроку на таке запитання не відповість: він зберігає лише покази годинника, без адреси. Цей урок про те, як поєднати покази з місцем і отримати точну мить. А ще про дві ночі на рік, коли годинники самі перестають бути надійними.

## Instant: точка на осі часу

Почнемо не з годинників, а з події. Блискавка вдарила. У Києві в цю мить показувало одне, у Токіо інше, але подія одна. Щоб назвати її без жодного поясу, домовилися рахувати секунди від спільної точки, **епохи**: 1 січня 1970 року, 00:00:00 за UTC. Цей тип називається `Instant`:

```java run
Instant epoch = Instant.EPOCH;
Instant billion = Instant.ofEpochSecond(1_000_000_000);
Instant parsed = Instant.parse("2026-12-22T10:00:00Z");

System.out.println(epoch);
System.out.println(billion);
System.out.println(parsed.getEpochSecond());
System.out.println(epoch.minusSeconds(1));
System.out.println(billion.isBefore(parsed));
```
```output
1970-01-01T00:00:00Z
2001-09-09T01:46:40Z
1797933600
1969-12-31T23:59:59Z
true
```

**UTC** — це всесвітній координований час, нульова позначка, від якої відлічують решту. Літера `Z` наприкінці означає саме «зсув нуль». `Instant` завжди друкує себе в UTC, бо власного поясу не має: він лише число секунд і наносекунд.

Тому `Instant` ідеальний для «коли це сталося»: журнали, платежі, повідомлення. Два сервери на різних континентах порівняють свої `Instant` без жодних домовленостей. Але запитати в нього «котра година?» чи «який день?» не можна: таких методів у нього немає, і це чесно. День залежить від місця.

> [!NOTE]
> Багато старих систем тримали секунди епохи в 32-бітному цілому. Воно переповниться 19 січня 2038 року о 03:14:07 за UTC, і лічильник стрибне в 1901 рік. `Instant` тримає секунди в `long`, тож тут журитися нема чого. Інша річ — чужий файл або протокол із 32-бітним полем.

## Зсув і зона — не те саме

Щоб перетворити мить на покази годинника, треба знати, на скільки місцевий час відрізняється від UTC. Цю різницю називають **зсувом** (offset): `+02:00`, `-05:00`, а в Непалі навіть `+05:45`. У Java це `ZoneOffset`.

Здавалося б, досить запам'ятати, що Київ — це `+02:00`. Але влітку там `+03:00`. А в 1980-х, коли жили за московським часом, було ще інакше. **Часова зона** (`ZoneId`) — це не число, а *місце з історією*: правила, які кажуть, який зсув діяв там у кожну мить. Записують її як «Регіон/Місто»: `Europe/Kyiv`, `Asia/Tokyo`, `America/New_York`.

```java run jvm
import java.time.*;

public class Main {
    public static void main(String[] args) {
        ZoneId kyiv = ZoneId.of("Europe/Kyiv");
        Instant winter = Instant.parse("2025-01-15T12:00:00Z");
        Instant summer = Instant.parse("2025-07-15T12:00:00Z");

        System.out.println(winter.atZone(kyiv));
        System.out.println(summer.atZone(kyiv));
        System.out.println(summer.atZone(ZoneId.of("Asia/Tokyo")));
        System.out.println(summer.atZone(ZoneId.of("Asia/Kathmandu")));
    }
}
```
```output
2025-01-15T14:00+02:00[Europe/Kyiv]
2025-07-15T15:00+03:00[Europe/Kyiv]
2025-07-15T21:00+09:00[Asia/Tokyo]
2025-07-15T17:45+05:45[Asia/Kathmandu]
```

`atZone` поєднує мить із місцем і дає `ZonedDateTime`: повні дату, час, зсув і зону. Останні три рядки — це **одна й та сама мить**, показана на трьох стінах. Отак усе складається разом:

```text
               «як ця мить виглядає там»
   Instant     ─── atZone(зона) ───►┐
   (мить)      ◄── toInstant() ─────┤
                                    │ ZonedDateTime
LocalDateTime  ─── atZone(зона) ───►┤
  (покази)     ◄ toLocalDateTime() ─┘
               «ці покази саме там»
```

> [!WARNING]
> Правила зон змінюють уряди, інколи за кілька тижнів, тож зони живуть у базі даних, яку треба оновлювати: tzdata. HotSpot має власну копію всередині JDK, а Android бере системну. Назву `Europe/Kyiv` додали до бази в серпні 2022 року, замість `Europe/Kiev`. Стара назва лишилася псевдонімом і працює всюди, а нова на телефоні, який давно не оновлювали, може кинути `ZoneRulesException`. Тому приклади з нею тут виконуються на HotSpot.

:::quiz
Чому для зустрічі в Києві, призначеної на липень, не варто брати `ZoneOffset.ofHours(2)`?
- [ ] `ZoneOffset` не можна поєднати з `LocalDateTime`
- [x] Улітку в Києві діє `+03:00`, і мить вийде на годину пізніша, ніж треба
- [ ] Зсуви дозволено лише для UTC
- [ ] `ZoneOffset` зберігає тільки години, а зустріч може бути о пів на десяту
! Зсув — це фіксоване число, він не знає про літній час. 10:00 при `+02:00` — це 08:00 UTC, тоді як справжня київська десята влітку — 07:00 UTC. `ZoneId.of("Europe/Kyiv")` сам обере правильний зсув для дати.
:::

## Котра година в друга

Розв'яжімо задачу про дзвінок. Маємо покази в Токіо, потрібні покази в Києві:

```java run jvm
import java.time.*;

public class Main {
    public static void main(String[] args) {
        ZoneId tokyo = ZoneId.of("Asia/Tokyo");
        ZoneId kyiv = ZoneId.of("Europe/Kyiv");

        ZonedDateTime call = LocalDateTime.of(2025, 11, 20, 10, 0)
                .atZone(tokyo);
        ZonedDateTime mine = call.withZoneSameInstant(kyiv);
        ZonedDateTime wrong = call.withZoneSameLocal(kyiv);

        System.out.println(mine.toLocalDateTime());
        System.out.println(call.toInstant().equals(mine.toInstant()));
        System.out.println(call.equals(mine));
        System.out.println(call.toInstant().equals(wrong.toInstant()));
    }
}
```
```output
2025-11-20T03:00
true
false
false
```

Третя ночі. Доведеться попросити перенести.

`withZoneSameInstant` лишає мить, міняє покази. `withZoneSameLocal` лишає покази, міняє мить. Назви довгі, зате перепутати важко. І ще одна тонкість: `equals` порівнює *все*, зокрема й зону, тому `call.equals(mine)` дало `false`, хоча мить одна. Щоб запитати «це той самий момент?», порівнюйте `toInstant()` або викликайте `call.isEqual(mine)`.

## Година, якої не було

Тепер обіцяні дві ночі. У неділю 30 березня 2025 року київський годинник дійшов до 02:59:59, а наступної секунди показав 04:00:00. Третьої години тієї ночі не існувало. Що зробить Java, якщо попросити 03:30?

```java run jvm
import java.time.*;

public class Main {
    public static void main(String[] args) {
        ZoneId kyiv = ZoneId.of("Europe/Kyiv");

        LocalDateTime alarm = LocalDateTime.of(2025, 3, 30, 3, 30);
        System.out.println(alarm.atZone(kyiv));

        ZonedDateTime before =
                LocalDateTime.of(2025, 3, 30, 2, 59).atZone(kyiv);
        System.out.println(before.plusMinutes(1));

        ZonedDateTime saturday =
                LocalDateTime.of(2025, 3, 29, 20, 0).atZone(kyiv);
        System.out.println(saturday.plusDays(1));
        System.out.println(saturday.plusHours(24));
    }
}
```
```output
2025-03-30T04:30+03:00[Europe/Kyiv]
2025-03-30T04:00+03:00[Europe/Kyiv]
2025-03-30T20:00+03:00[Europe/Kyiv]
2025-03-30T21:00+03:00[Europe/Kyiv]
```

```text
UTC     23:00   00:00   01:00   02:00   03:00
          │       │       │       │       │
Київ    01:00   02:00   04:00   05:00   06:00
                      ▲
                      └ 03:xx пропущено
```

Неіснуючий час Java пересуває вперед на довжину розриву: 03:30 стає 04:30. Винятку немає, тож програма нічого не помітить, доки ви самі не порівняєте результат з тим, що просили.

Останні два рядки показують іншу важливу річ. «Завтра о тій самій годині» і «через 24 години» — **різні** запити! Та неділя тривала 23 години. `plusDays` працює з календарем: зберігає покази й шукає правильний зсув. `plusHours` працює з віссю часу: відраховує справжні години. Для будильника потрібне перше, для «ліки кожні 24 години» — друге.

## Година, що була двічі

Восени навпаки. 26 жовтня 2025 року о 04:00 стрілки повернули на 03:00, і проміжок від третьої до четвертої прожили двічі. «03:30» тієї ночі — це дві різні миті:

```java run jvm
import java.time.*;

public class Main {
    public static void main(String[] args) {
        ZoneId kyiv = ZoneId.of("Europe/Kyiv");
        ZonedDateTime first =
                LocalDateTime.of(2025, 10, 26, 3, 30).atZone(kyiv);
        ZonedDateTime second = first.withLaterOffsetAtOverlap();

        System.out.println(first + " = " + first.toInstant());
        System.out.println(second + " = " + second.toInstant());
        System.out.println(first.plusHours(1).equals(second));
    }
}
```
```output
2025-10-26T03:30+03:00[Europe/Kyiv] = 2025-10-26T00:30:00Z
2025-10-26T03:30+02:00[Europe/Kyiv] = 2025-10-26T01:30:00Z
true
```

За замовчуванням Java бере **першу** з двох, ще за літнім часом. Друга доступна через `withLaterOffsetAtOverlap()`. Розрізняє їх лише зсув. Якщо ваш сервер пише в журнал місцевий час без зсуву, то записи тієї години перемішаються, і встановити, що було раніше, уже не вдасться ніколи.

Чи буде так завжди? Невідомо. У липні 2024 року Верховна Рада проголосувала за скасування переходів, але президент закону не підписав, і у 2025-му, і у 2026-му стрілки переводили, як і раніше. Саме тому в прикладах узято дати, що вже минули: минуле уряди не змінюють.

:::quiz
О котрій годині спрацює «щоденне резервне копіювання о 03:30», заплановане за місцевим київським часом, у ніч весняного переходу?
- [ ] Не спрацює ніколи, `atZone` кине виняток
- [ ] О 03:30, перехід на `LocalDateTime` не впливає
- [x] О 04:30, якщо планувальник користується `atZone`; кожен інструмент вирішує це по-своєму
- [ ] О 02:30, бо Java відступає назад
! `atZone` пересуває неіснуючий час уперед на довжину розриву. Інші планувальники можуть і пропустити запуск, а восени виконати його двічі. Тому технічні завдання планують за UTC або уникають годин від другої до четвертої.
:::

## Що зберігати

Правило, яке ви почуєте найчастіше: «зберігай усе в UTC». Воно правильне для **минулого**. Платіж відбувся — це мить, записуйте `Instant`, а на місцевий час перекладайте лише на екрані, у зоні того, хто дивиться.

Для **майбутнього** це правило підводить. Лікар призначив візит на 5 липня наступного року о 10:00 у Києві. Ви чемно перевели в UTC: 07:00Z. А навесні літній час скасували. Програма перекладе 07:00Z назад і покаже 09:00, і пацієнт приїде на годину раніше. Домовленість була не про мить, а про *покази годинника в Києві*. Її й треба записати: `LocalDateTime` та назву зони.

| Що записуємо | Чим |
|---|---|
| подія, що вже сталася | `Instant` |
| зустріч у майбутньому | `LocalDateTime` + `ZoneId` |
| день народження, свято | `LocalDate` |
| щоденне нагадування | `LocalTime` + зона користувача |
| обмін з іншими системами | `OffsetDateTime`: `2025-07-15T15:00+03:00` |

> [!TIP]
> Зону пристрою дає `ZoneId.systemDefault()`, і методи на кшталт `LocalDate.now()` непомітно користуються саме нею. На сервері це часта пастка: на вашому комп'ютері Київ, а в хмарі UTC, і звіт «за сьогодні» дає інший день. Пишіть зону явно: `LocalDate.now(ZoneId.of("Europe/Kyiv"))`.

## Clock: годинник, який можна зупинити

Код, що залежить від поточного часу, важко перевіряти. Як переконатися, що купон не діє після півночі? Чекати півночі? Для цього є клас `Clock`: джерело поточного часу, яке передають як звичайний об'єкт. У справжній програмі це `Clock.systemUTC()`, а в тесті — годинник, що стоїть:

```java run
import java.time.*;

public class Main {
    static class Coupon {
        private final Instant expires;
        private final Clock clock;

        Coupon(Instant expires, Clock clock) {
            this.expires = expires;
            this.clock = clock;
        }

        boolean isActive() {
            return Instant.now(clock).isBefore(expires);
        }
    }

    public static void main(String[] args) {
        Instant midnight = Instant.parse("2027-01-01T00:00:00Z");
        Clock before = Clock.fixed(midnight.minusSeconds(1), ZoneOffset.UTC);
        Clock after = Clock.offset(before, Duration.ofSeconds(1));

        System.out.println(new Coupon(midnight, before).isActive());
        System.out.println(new Coupon(midnight, after).isActive());
        System.out.println(LocalDate.now(before));
        System.out.println(LocalDate.now(after));
    }
}
```
```output
true
false
2026-12-31
2027-01-01
```

Кожен метод `now` у `java.time` має версію з `Clock`. Прийом той самий, що й із `Supplier`: замість того щоб *узяти* час, клас отримує того, хто його *дає*.

> [!DEEP]
> Земля обертається не зовсім рівномірно, тож від 1972 року в UTC подекуди вставляли **високосну секунду**: після 23:59:59 ішло 23:59:60. Так зробили 27 разів, востаннє наприкінці 2016 року. Програмам це завдавало стільки клопоту, що метрологи вирішили відмовитися від вставок до 2035 року. Java їх не показує: за її шкалою доба завжди має рівно 86 400 секунд, а зайву секунду потроху розподіляють по останніх хвилинах дня. Тому `Instant` не годиться для вимірювання інтервалів між подіями з астрономічною точністю, але для решти справ це найкраще рішення.

:::exercise Табло аеропорту
Рейс вилітає за місцевим часом одного міста й прилітає в інше. Напишіть метод `arrival(LocalDateTime departure, String from, String to, int minutes)`, який повертає рядок із місцевим часом прильоту та, за потреби, позначкою зміни дати:

- прилетіли того самого календарного дня: `2025-06-10T14:20`;
- дата прильоту пізніша за дату вильоту: `2025-06-11T05:00 (+1)`;
- раніша (таке буває!): `2025-06-10T20:05 (-1)`.

Число в дужках — різниця між місцевими датами в днях, завжди зі знаком.

@hint Порядок дій: `departure.atZone(…)`, потім `plusMinutes`, потім `withZoneSameInstant`.
@hint Різниця дат: `ChronoUnit.DAYS.between(departure.toLocalDate(), landing.toLocalDate())`.
@hint Знак плюс допишіть самі: `(days > 0 ? "+" : "") + days`.

```java starter
import java.time.*;
import java.time.temporal.ChronoUnit;

public class Main {
    static String arrival(LocalDateTime departure, String from,
                          String to, int minutes) {
        return departure.toString();   // TODO
    }

    public static void main(String[] args) {
        System.out.println(arrival(
                LocalDateTime.of(2025, 6, 10, 9, 0),
                "Europe/Warsaw", "Europe/London", 150));
        System.out.println(arrival(
                LocalDateTime.of(2025, 6, 10, 18, 0),
                "America/New_York", "Europe/Paris", 440));
        System.out.println(arrival(
                LocalDateTime.of(2025, 6, 11, 1, 0),
                "Asia/Tokyo", "America/Los_Angeles", 600));
    }
}
```
```java solution
import java.time.*;
import java.time.temporal.ChronoUnit;

public class Main {
    static String arrival(LocalDateTime departure, String from,
                          String to, int minutes) {
        LocalDateTime landing = departure.atZone(ZoneId.of(from))
                .plusMinutes(minutes)
                .withZoneSameInstant(ZoneId.of(to))
                .toLocalDateTime();
        long days = ChronoUnit.DAYS.between(
                departure.toLocalDate(), landing.toLocalDate());
        if (days == 0) return landing.toString();
        return landing + " (" + (days > 0 ? "+" : "") + days + ")";
    }

    public static void main(String[] args) {
        System.out.println(arrival(
                LocalDateTime.of(2025, 6, 10, 9, 0),
                "Europe/Warsaw", "Europe/London", 150));
        System.out.println(arrival(
                LocalDateTime.of(2025, 6, 10, 18, 0),
                "America/New_York", "Europe/Paris", 440));
        System.out.println(arrival(
                LocalDateTime.of(2025, 6, 11, 1, 0),
                "Asia/Tokyo", "America/Los_Angeles", 600));
    }
}
```
```output
2025-06-10T10:30
2025-06-11T07:20 (+1)
2025-06-10T19:00 (-1)
```
:::

## Підсумок

- `Instant` — це мить, однакова для всієї планети: секунди від епохи 1970 року.
- `ZoneOffset` — просте число, а `ZoneId` — місце з історією правил. Для справжніх міст беріть `ZoneId`.
- Навесні частина місцевого часу не існує, восени частина трапляється двічі. Java вирішує мовчки: зсуває вперед або бере першу з двох.
- `plusDays` зберігає покази годинника, `plusHours` відраховує справжні години.
- Минуле зберігайте як `Instant`, майбутні домовленості — як місцевий час разом із зоною.
- Поточний час беріть через `Clock`, і код можна буде перевірити.

Ми навчилися називати моменти. Лишилося навчитися вимірювати проміжки між ними, показувати їх людям і читати дати, які люди написали.
