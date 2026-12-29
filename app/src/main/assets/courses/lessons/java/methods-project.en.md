# Project: an expression calculator

Let us write a program that receives the string `2 * (3 + 4) - 5` and answers 9. It sounds modest, but a real engineering problem is hidden here: the computer has to *understand* the text, not just read it. `javac` starts its work in the same way when it sees your code, and it uses the same technique.

We need almost no new language features. We already have strings, methods, recursion and records; all that is left is to put them together. We will move in small steps, and after each one the program will work.

## The plan

Turning text into an answer is best divided into two stages:

```text
"12 + 3*4"
     │
     ▼  tokenising: characters → words
[12] [+] [3] [*] [4]
     │
     ▼  parsing: words → structure → number
    24
```

Why the intermediate step? To solve one problem at a time. The first stage thinks about spaces and about `12` being one number rather than two digits. The second no longer sees characters, only finished "words", called **tokens**, and thinks only about the order of operations. Dividing a large problem into stages, each with a concern of its own, is perhaps a programmer's most important skill.

## Step 1: tokenising

We go through the string from left to right. Spaces are skipped. On seeing a digit, we take the whole number to its end. An operator or a parenthesis becomes a token by itself.

```java run
import java.util.ArrayList;
import java.util.List;

public class Main {
    static boolean isNumberPart(char c) {
        return c >= '0' && c <= '9' || c == '.';
    }

    static List<String> tokenize(String s) {
        List<String> tokens = new ArrayList<>();
        int i = 0;
        while (i < s.length()) {
            char c = s.charAt(i);
            if (Character.isWhitespace(c)) {
                i++;
            } else if (isNumberPart(c)) {
                int start = i;
                while (i < s.length() && isNumberPart(s.charAt(i))) i++;
                tokens.add(s.substring(start, i));
            } else {
                tokens.add(String.valueOf(c));
                i++;
            }
        }
        return tokens;
    }

    public static void main(String[] args) {
        System.out.println(tokenize("12 + 3*4"));
        System.out.println(tokenize("  2*(3.5 -1) "));
    }
}
```
```output
[12, +, 3, *, 4]
[2, *, (, 3.5, -, 1, )]
```

`List<String>` is a list of strings that grows by itself: `add` appends an element, `get(i)` returns one by its number, `size()` says how many there are. We do not know the number of tokens in advance, so an array would be awkward.

Why not `split(" ")`? Because people write `3*4` without spaces. We check the output too: the second string has extra spaces and parentheses on purpose.

## Step 2: naive calculation

The simplest idea: take the first number, then go on by pairs, "operator, number", and calculate at once. For now we separate the tokens with spaces to keep the example short:

```java run
public class Main {
    static double naive(String[] t) {
        double value = Double.parseDouble(t[0]);
        for (int i = 1; i < t.length; i += 2) {
            double next = Double.parseDouble(t[i + 1]);
            switch (t[i]) {
                case "+" -> value += next;
                case "-" -> value -= next;
                case "*" -> value *= next;
                case "/" -> value /= next;
            }
        }
        return value;
    }

    public static void main(String[] args) {
        System.out.println(naive("10 - 4 - 3".split(" ")));
        System.out.println(naive("2 + 3 * 4".split(" ")));
    }
}
```
```output
3.0
20.0
```

The first answer is right, the second is not: `2 + 3 * 4` is 14. The program was in a hurry to add and did not wait for the multiplication. We could try to patch it: make two passes, first multiplication, then addition. For precedence that would still work, but parentheses with their unlimited nesting would bury such a scheme. We need a description of **how expressions are built**.

## Step 3: a grammar

Let us look closely at `2 + 3 * 4 - 5 / 6`. At the top level it is a *sum* of several pieces: `2`, `3 * 4`, `5 / 6`. Each piece is a *product* of one or more numbers. We can write this as rules:

```text
expression  =  term    { ("+" | "-") term }
term        =  factor  { ("*" | "/") factor }
factor      =  number
```

Curly braces mean "zero or more times", the bar means "or". Such a set of rules is called a **grammar**. Read the first one as "an expression is a term, followed any number of times by a plus or a minus and one more term".

Operator precedence is not mentioned anywhere in words, but it is there in the structure itself: multiplication lies *deeper*, so it is done earlier. To start adding you must have a finished term, which means all the multiplications in it are already done.

And now the best part. Each rule turns into a method **almost word for word**: a mention of another rule becomes a method call, curly braces become a loop. This technique is called **recursive descent**.

```java run
public class Main {
    static String[] tokens;
    static int pos;                     // the token we are reading

    static boolean accept(String expected) {
        if (pos < tokens.length && tokens[pos].equals(expected)) {
            pos++;
            return true;
        }
        return false;
    }

    static double expression() {
        double value = term();
        while (true) {
            if (accept("+")) value += term();
            else if (accept("-")) value -= term();
            else return value;
        }
    }

    static double term() {
        double value = factor();
        while (true) {
            if (accept("*")) value *= factor();
            else if (accept("/")) value /= factor();
            else return value;
        }
    }

    static double factor() {
        return Double.parseDouble(tokens[pos++]);
    }

    static double calculate(String text) {
        tokens = text.split(" ");
        pos = 0;
        return expression();
    }

    public static void main(String[] args) {
        System.out.println(calculate("2 + 3 * 4"));
        System.out.println(calculate("10 - 4 - 3"));
        System.out.println(calculate("2 * 3 + 8 / 4 / 2"));
    }
}
```
```output
14.0
3.0
7.0
```

The whole mechanism rests on the method `accept`: "if this token is what stands here now, swallow it and say `true`; if not, touch nothing". The variables `tokens` and `pos` have been moved into static fields, because all the methods read the same tape. In a real program we would hide them in an object, and in the chapter on classes you will see why.

Let us trace `2 + 3 * 4`:

```text
expression
├─ term → factor → 2        next is "+": term returns 2
├─ accept("+")
└─ term
   ├─ factor → 3
   ├─ accept("*")
   └─ factor → 4            term returns 12
   2 + 12 = 14
```

The method `term` did not hand over the three until it had checked whether a multiplication follows. That is all there is to precedence.

:::quiz
Somebody rewrote the rule as `expression = term [ "-" expression ]`, so that to the right of the minus `expression()` is called again. What will `10 - 4 - 3` be equal to?
- [ ] 3, the result does not depend on how the rule is written
- [x] 9
- [ ] 17
- [ ] The recursion never ends
! Now the expression reads as 10 − (4 − 3) = 9: the right-hand part is calculated first. Subtraction has to be grouped from the left, and that is exactly what the loop in our `expression` does. The recursion does end, because each call consumes at least one token.
:::

> [!WARNING]
> There is a formally correct way to write it: "expression = expression "-" term". Turned into code word for word, it gives a method whose very first action is to call itself without having read a single token. That is recursion with no progress towards the base case, and it ends in a `StackOverflowError`. Such a grammar is called left-recursive, and it is replaced by a loop, as in our program.

## Step 4: parentheses and unary minus

What can stand in place of a number? An expression in parentheses. And also a minus in front of something: `-5`, `-(2 + 3)`, even `--5`. One rule changes:

```text
factor  =  number
        |  "(" expression ")"
        |  "-" factor
```

See what has happened: `expression` contains `term`, that contains `factor`, and `factor` contains `expression` again. The circle has closed, and that is exactly why parentheses can be nested as deeply as you like. In code it is three cases in the method `factor`. At the same time let us plug in the tokeniser from step one, so that spaces no longer matter. The methods `expression` and `term` stay as they were:

```java run
import java.util.ArrayList;
import java.util.List;

public class Main {
    static List<String> tokens;
    static int pos;

    static boolean isNumberPart(char c) {
        return c >= '0' && c <= '9' || c == '.';
    }

    static List<String> tokenize(String s) {
        List<String> result = new ArrayList<>();
        int i = 0;
        while (i < s.length()) {
            char c = s.charAt(i);
            if (Character.isWhitespace(c)) {
                i++;
            } else if (isNumberPart(c)) {
                int start = i;
                while (i < s.length() && isNumberPart(s.charAt(i))) i++;
                result.add(s.substring(start, i));
            } else {
                result.add(String.valueOf(c));
                i++;
            }
        }
        return result;
    }

    static boolean accept(String expected) {
        if (pos < tokens.size() && tokens.get(pos).equals(expected)) {
            pos++;
            return true;
        }
        return false;
    }

    static double expression() {
        double value = term();
        while (true) {
            if (accept("+")) value += term();
            else if (accept("-")) value -= term();
            else return value;
        }
    }

    static double term() {
        double value = factor();
        while (true) {
            if (accept("*")) value *= factor();
            else if (accept("/")) value /= factor();
            else return value;
        }
    }

    static double factor() {
        if (accept("-")) return -factor();
        if (accept("(")) {
            double value = expression();    // start over, inside the parentheses
            accept(")");
            return value;
        }
        return Double.parseDouble(tokens.get(pos++));
    }

    static double calculate(String text) {
        tokens = tokenize(text);
        pos = 0;
        return expression();
    }

    public static void main(String[] args) {
        System.out.println(calculate("2*(3 + 4) - 5"));
        System.out.println(calculate("-(1.5 + 2.5) / 2"));
        System.out.println(calculate("((3)) - -2"));
        System.out.println(calculate("2 * (3 + 4"));    // forgot a parenthesis
    }
}
```
```output
9.0
-2.0
5.0
14.0
```

How does the method tell a minus for subtraction from a minus for the sign? It does not, and it does not need to. Subtraction is checked by `expression` after a finished term, while the unary minus is checked by `factor` when it is waiting for the *beginning* of a new value. In the expression `3 - -2` the first minus is taken by one method and the second by another. The place in the grammar determines the meaning.

## Step 5: clear errors

The last line of the previous example is alarming: for `2 * (3 + 4` without a closing parenthesis the program calmly answered 14. And on `2 + + 3` it will crash with a complaint from somewhere deep inside `parseDouble`. Users make mistakes all the time, so what distinguishes a good parser from a bad one is above all what it says *when there is an error*. We need to know:

- what went wrong;
- **where exactly** in the text.

For the second, every token has to remember its position. A record will come in handy: `record Token(String text, int at) {}`. We will also add an empty token at the end of the list, a "sentinel". Then `tokens.get(pos)` never goes out of bounds, and separate checks for the end are unnecessary.

To report an error from the depths of recursion, we will use an **exception**: `throw` instantly interrupts all unfinished methods, and `catch` in `main` catches it and prints the message. There will be a whole chapter on this; here these two words are enough. This is the complete program:

```java run jvm
import java.util.ArrayList;
import java.util.List;

public class Main {
    record Token(String text, int at) {}

    static String source;
    static List<Token> tokens;
    static int pos;

    // ── Errors ───────────────────────────────────────────

    static IllegalArgumentException error(String what, int at) {
        return new IllegalArgumentException(
                source + "\n" + " ".repeat(at) + "^ " + what);
    }

    // ── Tokenising ───────────────────────────────────────

    static boolean isNumberPart(char c) {
        return c >= '0' && c <= '9' || c == '.';
    }

    static List<Token> tokenize(String s) {
        List<Token> result = new ArrayList<>();
        int i = 0;
        while (i < s.length()) {
            char c = s.charAt(i);
            if (Character.isWhitespace(c)) {
                i++;
            } else if (isNumberPart(c)) {
                int start = i;
                while (i < s.length() && isNumberPart(s.charAt(i))) i++;
                result.add(new Token(s.substring(start, i), start));
            } else if ("+-*/()".indexOf(c) >= 0) {
                result.add(new Token(String.valueOf(c), i));
                i++;
            } else {
                throw error("unknown character", i);
            }
        }
        result.add(new Token("", s.length()));      // the sentinel
        return result;
    }

    // ── Parsing ──────────────────────────────────────────

    static boolean accept(String expected) {
        if (!tokens.get(pos).text().equals(expected)) return false;
        pos++;
        return true;
    }

    static double expression() {
        double value = term();
        while (true) {
            if (accept("+")) value += term();
            else if (accept("-")) value -= term();
            else return value;
        }
    }

    static double term() {
        double value = factor();
        while (true) {
            int at = tokens.get(pos).at();
            if (accept("*")) {
                value *= factor();
            } else if (accept("/")) {
                double divisor = factor();
                if (divisor == 0) throw error("division by zero", at);
                value /= divisor;
            } else {
                return value;
            }
        }
    }

    static double factor() {
        if (accept("-")) return -factor();
        if (accept("(")) {
            double value = expression();
            if (!accept(")")) throw error("missing )", tokens.get(pos).at());
            return value;
        }
        return number();
    }

    static double number() {
        Token t = tokens.get(pos);
        if (!t.text().matches("\\d+(\\.\\d+)?")) {
            throw error("a number is expected here", t.at());
        }
        pos++;
        return Double.parseDouble(t.text());
    }

    static double calculate(String text) {
        source = text;
        tokens = tokenize(text);
        pos = 0;
        double value = expression();
        if (pos < tokens.size() - 1) {
            throw error("unexpected text after the expression", tokens.get(pos).at());
        }
        return value;
    }

    public static void main(String[] args) {
        String[] inputs = {
            "2 * (3 + 4) - 5", "-(1.5 + 2.5) / 2", "3 - -2",
            "2 * (3 + 4", "2 + * 3", "7 $ 2", "1 / (2 - 2)", "2 (3)",
        };
        for (String input : inputs) {
            try {
                System.out.println(input + " = " + calculate(input));
            } catch (IllegalArgumentException e) {
                System.out.println(e.getMessage());
            }
        }
    }
}
```
```output
2 * (3 + 4) - 5 = 9.0
-(1.5 + 2.5) / 2 = -2.0
3 - -2 = 5.0
2 * (3 + 4
          ^ missing )
2 + * 3
    ^ a number is expected here
7 $ 2
  ^ unknown character
1 / (2 - 2)
  ^ division by zero
2 (3)
  ^ unexpected text after the expression
```

A hundred-odd lines, and not one of them difficult. Note a few of the decisions.

**The check for the end.** Without it the string `2 (3)` would silently give 2: `expression` read all it could and stopped. Every parser has to ask at the end: has everything been read?

**The check of the number.** The tokeniser collects digits and dots together, so `1.2.3` becomes a token too. The regular expression in `number` lets through only a correct notation. It also rejects the empty sentinel token, so `2 +` gives a clear "a number is expected here" with a mark at the end of the line.

**Division by zero.** For `double` it is not an exception; the result would be `Infinity`. Formally such an answer is possible for a calculator, but it is better to tell a person plainly.

:::quiz
What happens if you remove the line `pos = 0;` from the method `calculate`?
- [ ] Nothing: `pos` is reset on every call to `accept`
- [ ] The program does not compile, because the variable was not given a value
- [x] The first expression is calculated correctly, and after that parsing does not start from the beginning
- [ ] Every expression gives a `StackOverflowError`
! A static field lives as long as the class is loaded, not as long as a method is running. At the start it is zero, so the first call succeeds, but afterwards the old position remains in `pos`. This is a typical misfortune of shared state, and it is why such variables are best hidden in an object created for a single calculation.
:::

> [!DEEP]
> How many frames are on the stack when we are inside parentheses? Each level of nesting accounts for three: `expression`, `term`, `factor`. A hundred parentheses make three hundred frames, a trifle. But a string of a hundred thousand `(` characters, sent on purpose, ends in a `StackOverflowError`. That is why parsers that accept data from outside limit the depth. Ours could do it with a counter in `factor`.

## Where to grow

Our calculator works out the answer right while parsing. Real compilers build a **tree** of the expression instead and only then walk it: they can evaluate it, simplify it, print it or turn it into bytecode. We will do that in the chapter on algebraic types and pattern matching. And if, instead of adding, `expression` appended `add` to a list, you would get a program for the stack machine from the previous lesson.

:::exercise Power
Add the operation `^` to the calculator. The requirements:

- it binds more tightly than multiplication: `2 * 3 ^ 2` is 18;
- it groups **from the right**: `2 ^ 3 ^ 2` is 2 ^ (3 ^ 2) = 512, not 64;
- it binds more tightly than a unary minus on its left: `-2 ^ 2` is −4, as is customary in mathematics;
- the exponent may have a minus: `2 ^ -1` is 0.5.

This grammar will help:

`factor = "-" factor | power`

`power = base [ "^" factor ]`

`base = number | "(" expression ")"`

The tokeniser already knows the character `^`. Complete the method `power`.

@hint Square brackets mean "zero times or once", so you need an ordinary `if` instead of a loop.
@hint To the right of `^` you call `factor()`, not `base()`. That is what gives you both the grouping from the right and the minus in the exponent.
@hint The power itself is computed by `Math.pow(value, exponent)`.

```java starter
import java.util.ArrayList;
import java.util.List;

public class Main {
    static List<String> tokens;
    static int pos;

    static List<String> tokenize(String s) {
        List<String> result = new ArrayList<>();
        int i = 0;
        while (i < s.length()) {
            int start = i;
            while (i < s.length() && "0123456789.".indexOf(s.charAt(i)) >= 0) i++;
            if (i > start) {
                result.add(s.substring(start, i));
            } else {
                if (s.charAt(i) != ' ') result.add(s.substring(i, i + 1));
                i++;
            }
        }
        result.add("");
        return result;
    }

    static boolean accept(String expected) {
        if (!tokens.get(pos).equals(expected)) return false;
        pos++;
        return true;
    }

    static double expression() {
        double value = term();
        while (true) {
            if (accept("+")) value += term();
            else if (accept("-")) value -= term();
            else return value;
        }
    }

    static double term() {
        double value = factor();
        while (true) {
            if (accept("*")) value *= factor();
            else if (accept("/")) value /= factor();
            else return value;
        }
    }

    static double factor() {
        if (accept("-")) return -factor();
        return power();
    }

    static double power() {
        return base();      // TODO: and what if ^ comes next?
    }

    static double base() {
        if (accept("(")) {
            double value = expression();
            accept(")");
            return value;
        }
        return Double.parseDouble(tokens.get(pos++));
    }

    public static void main(String[] args) {
        String[] inputs = {"2 * 3 ^ 2", "2 ^ 3 ^ 2", "-2 ^ 2",
                "2 ^ -1", "(1 + 2) ^ 2 - 1"};
        for (String input : inputs) {
            tokens = tokenize(input);
            pos = 0;
            System.out.println(input + " = " + expression());
        }
    }
}
```
```java solution
import java.util.ArrayList;
import java.util.List;

public class Main {
    static List<String> tokens;
    static int pos;

    static List<String> tokenize(String s) {
        List<String> result = new ArrayList<>();
        int i = 0;
        while (i < s.length()) {
            int start = i;
            while (i < s.length() && "0123456789.".indexOf(s.charAt(i)) >= 0) i++;
            if (i > start) {
                result.add(s.substring(start, i));
            } else {
                if (s.charAt(i) != ' ') result.add(s.substring(i, i + 1));
                i++;
            }
        }
        result.add("");
        return result;
    }

    static boolean accept(String expected) {
        if (!tokens.get(pos).equals(expected)) return false;
        pos++;
        return true;
    }

    static double expression() {
        double value = term();
        while (true) {
            if (accept("+")) value += term();
            else if (accept("-")) value -= term();
            else return value;
        }
    }

    static double term() {
        double value = factor();
        while (true) {
            if (accept("*")) value *= factor();
            else if (accept("/")) value /= factor();
            else return value;
        }
    }

    static double factor() {
        if (accept("-")) return -factor();
        return power();
    }

    static double power() {
        double value = base();
        if (accept("^")) {
            double exponent = factor();
            return Math.pow(value, exponent);
        }
        return value;
    }

    static double base() {
        if (accept("(")) {
            double value = expression();
            accept(")");
            return value;
        }
        return Double.parseDouble(tokens.get(pos++));
    }

    public static void main(String[] args) {
        String[] inputs = {"2 * 3 ^ 2", "2 ^ 3 ^ 2", "-2 ^ 2",
                "2 ^ -1", "(1 + 2) ^ 2 - 1"};
        for (String input : inputs) {
            tokens = tokenize(input);
            pos = 0;
            System.out.println(input + " = " + expression());
        }
    }
}
```
```output
2 * 3 ^ 2 = 18.0
2 ^ 3 ^ 2 = 512.0
-2 ^ 2 = -4.0
2 ^ -1 = 0.5
(1 + 2) ^ 2 - 1 = 8.0
```
:::

> [!TIP]
> Want more? Add the remainder `%` next to multiplication, a constant `pi` or a function `sqrt( … )`. Go about it the same way each time: first add the grammar rule on paper, and only then translate it into code.

## Summary

- Text is parsed in stages: characters become tokens, tokens become structure.
- A grammar describes an expression with rules. The higher the precedence of an operation, the deeper its rule.
- Recursive descent translates every rule into a method: repetition into a loop, nesting into recursion.
- A loop groups operations from the left, recursion on the right groups them from the right. For subtraction and powers this gives different but correct answers.
- A good error message says exactly what is wrong and where. Build positions into tokens from the very beginning.

The only thing that spoils the picture is the shared static fields `tokens` and `pos`, which you must not forget to reset. They clearly lack a home of their own, where data and methods would live together. Such a home is called an object, and the next chapter begins with it.
