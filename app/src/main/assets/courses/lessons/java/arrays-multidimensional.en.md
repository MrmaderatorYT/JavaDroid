# Multidimensional arrays and the CPU cache

Here are two methods. Both add up the same nine million numbers, perform the same number of additions and give the same answer. The only difference is the order of the two loops:

```java run jvm
public class Main {
    static long byRows(int[][] g) {
        long sum = 0;
        for (int r = 0; r < g.length; r++) {
            for (int c = 0; c < g[r].length; c++) sum += g[r][c];
        }
        return sum;
    }

    static long byColumns(int[][] g) {
        long sum = 0;
        for (int c = 0; c < g[0].length; c++) {
            for (int r = 0; r < g.length; r++) sum += g[r][c];
        }
        return sum;
    }

    public static void main(String[] args) {
        int n = 3000;
        int[][] grid = new int[n][n];
        for (int r = 0; r < n; r++) {
            for (int c = 0; c < n; c++) grid[r][c] = r ^ c;
        }
        for (int attempt = 1; attempt <= 4; attempt++) {
            long start = System.nanoTime();
            long a = byRows(grid);
            long middle = System.nanoTime();
            long b = byColumns(grid);
            long end = System.nanoTime();
            System.out.println("by rows: " + (middle - start) / 1000
                    + " µs, by columns: " + (end - middle) / 1000
                    + " µs, sums equal: " + (a == b));
        }
    }
}
```
```output any
by rows: 8496 µs, by columns: 15775 µs, sums equal: true
by rows: 5989 µs, by columns: 13485 µs, sums equal: true
by rows: 5806 µs, by columns: 13438 µs, sums equal: true
by rows: 5823 µs, by columns: 13363 µs, sums equal: true
```

These figures come from a laptop with a large, fast cache, and even there the second traversal is twice as slow. Your phone will have figures of its own, and the gap may be smaller or larger: it depends on the cache and on the speed of memory. (The first attempt is slower for both, because the JVM is still compiling the methods.) The algorithm is the same, the operations are the same. To see where the time goes, we have to look into two things: how Java stores tables and how the processor reads memory.

## An array of arrays

A lot of data has the shape of a table: a chessboard, a timetable, an image, a matrix. Java has no separate "table" type. But an element of an array can be anything, so why not another array? That is just how `int[][]` reads: an array in which every element is an `int[]`. Let us take a cinema, where 1 means a taken seat and 0 a free one:

```java run
int[][] seats = {
    {1, 1, 0, 1},
    {0, 1, 1, 0},
    {1, 0, 0, 0},
};

System.out.println("Rows: " + seats.length);
System.out.println("Seats per row: " + seats[0].length);
System.out.println("Row 1, seat 2: " + seats[1][2]);

for (int r = 0; r < seats.length; r++) {
    int free = 0;
    for (int c = 0; c < seats[r].length; c++) {
        if (seats[r][c] == 0) free++;
    }
    System.out.println("Row " + r + ": free " + free);
}
```
```output
Rows: 3
Seats per row: 4
Row 1, seat 2: 1
Row 0: free 1
Row 1: free 2
Row 2: free 3
```

The expression `seats[1][2]` is evaluated from left to right in two steps. First `seats[1]` gives a reference to the second row, then `[2]` takes the third element in it. By convention the first index is the row number and the second the column number, but it is only a convention: Java just sees an array of arrays.

In memory it looks like this:

```text
seats          array of refs        rows: separate arrays
┌───┐          ┌───┐
│ ●─┼─────────▶│ ●─┼───────────────▶ [ 1, 1, 0, 1 ]
└───┘          ├───┤
               │ ●─┼───────▶ [ 0, 1, 1, 0 ]
               ├───┤
               │ ●─┼───────────────────▶ [ 1, 0, 0, 0 ]
               └───┘
```

The rows are **independent objects**, and nothing obliges them to lie side by side. Each has its own header and its own length. This one fact brings both a convenience and a few traps.

## Jagged arrays

If the rows are independent, they can have different lengths. Such an array is called **jagged**. Pascal's triangle fits into one without a single wasted cell: each row has ones at the edges, and each number inside is the sum of the two above it.

```java run
int[][] pascal = new int[6][];          // only the array of references
System.out.println(pascal[0]);

for (int r = 0; r < pascal.length; r++) {
    pascal[r] = new int[r + 1];         // a row of the right length
    pascal[r][0] = 1;
    pascal[r][r] = 1;
    for (int c = 1; c < r; c++) {
        pascal[r][c] = pascal[r - 1][c - 1] + pascal[r - 1][c];
    }
}
for (int[] row : pascal) {
    System.out.println(Arrays.toString(row));
}
```
```output
null
[1]
[1, 1]
[1, 2, 1]
[1, 3, 3, 1]
[1, 4, 6, 4, 1]
[1, 5, 10, 10, 5, 1]
```

We left the second pair of brackets in `new int[6][]` empty, so Java created only the outer array, full of `null`. We added the rows ourselves. If you write `new int[6][4]`, Java creates all six rows of four zeros for you.

Hence a practical rule: in the inner loop write `grid[r].length`, not `grid[0].length`. For a rectangular table they are the same; on a jagged one the latter either goes out of bounds or skips data.

## Printing, comparing, copying: three traps

The standard tools for arrays see only the top level, that is, the array of references. For nested arrays there are "deep" versions:

```java run
int[][] a = {{1, 2}, {3, 4}};
int[][] b = {{1, 2}, {3, 4}};

System.out.println(Arrays.deepToString(a));
System.out.println("equals:     " + Arrays.equals(a, b));
System.out.println("deepEquals: " + Arrays.deepEquals(a, b));

int[][] shallow = a.clone();
shallow[0][0] = 99;
System.out.println("original after changing the copy: " + a[0][0]);

int[][] deep = new int[a.length][];
for (int r = 0; r < a.length; r++) deep[r] = a[r].clone();
deep[1][1] = -5;
System.out.println("after changing the deep copy: " + a[1][1]);
```
```output
[[1, 2], [3, 4]]
equals:     false
deepEquals: true
original after changing the copy: 99
after changing the deep copy: 4
```

`Arrays.equals` compared the rows with each other as references, and they are different objects, hence `false`. The `clone()` method made a **shallow copy**: a new outer array whose references lead to the same rows. To get an independent table, copy each row separately. And if you print a table with plain `Arrays.toString`, you will see something like `[[I@1b6d3586, …]`: not the contents but a marker for the type "array of `int`" and the object's hash.

> [!WARNING]
> The sneakiest trap is `Arrays.fill(grid, new int[4])`. The expression `new int[4]` is evaluated once, and all the rows of the table become references to **one** array. Write something into the first row, and the whole table changes.

:::quiz
After `int[][] m = new int[3][]; m[0] = new int[]{1, 2}; m[1] = m[0]; m[1][0] = 7;`, what is in the array?
- [ ] `m[0][0]` is 1, `m[2]` is an array of zeros
- [ ] `m[0][0]` is 7, `m[2]` is an array of zeros
- [ ] `m[0][0]` is 1, `m[2]` is `null`
- [x] `m[0][0]` is 7, `m[2]` is `null`
! The assignment `m[1] = m[0]` copies a reference, so both rows are one array, and the change is visible through either name. Nobody ever created the third row: `new int[3][]` gives just three `null` references.
:::

## Why going down the columns is slow

Back to the mystery. The processor computes very fast, and main memory answers slowly: in the time it takes to hand over a single number, the processor could have done a hundred or two additions. To avoid idling, a **cache** is placed between them: a small but fast memory holding copies of recently used data.

Two properties of the cache explain everything:

- Data travels not one item at a time but in blocks called **cache lines**. On most processors, including those in Android phones, a line is 64 bytes, that is, 16 `int` values.
- The processor notices that you are reading memory in sequence and loads the following lines ahead of time.

Going by rows benefits from both. The first access to a line waits for memory, but the next 15 numbers are already in the cache. Going by columns, we take one number from a line and jump to another row, to another line. By the time we come back for the neighbouring number, thousands of rows have gone by, and the line we need may already have been pushed out by others:

```text
By rows: one line gives 16 numbers
 row 0  [ 1→ 2→ 3→ 4→ ... 16→]  one load
 row 1  [17→18→ ...

By columns: one line gives 1 number
 row 0  [ 1  .  .  . ]   a load
 row 1  [ 2  .  .  . ]   another load
 row 2  [ 3  .  .  . ]   and another...
```

Besides, every step down follows a new reference to a new object with a new bounds check. Going by rows, Java can fetch the reference once for the whole row.

> [!DEEP]
> In the previous lesson we said that access by index costs O(1). That is true, but O(1) only means "the time does not depend on the size", not "the time is always the same". An element from the first-level cache arrives in about four or five clock cycles, one from main memory in hundreds. O() notation counts operations; the hardware counts cache misses.

:::quiz
You store an image as `int[height][width]`. Which traversal is the better choice, and why?
- [x] Outer loop over `y`, inner over `x`: neighbouring numbers of a row share a cache line
- [ ] Outer over `x`, inner over `y`: that way there are fewer bounds checks
- [ ] It makes no difference: both perform `height * width` reads
- [ ] It makes no difference: the JIT compiler always swaps the loops itself
! The inner loop should run along the last index, because those are the elements that lie one after another. The number of reads really is the same, but their cost is not. You cannot rely on the compiler to swap the loops: rows in Java are separate objects, and HotSpot does not guarantee such a transformation.
:::

## Matrices: transposing and multiplying

Let us put this knowledge to use. To **transpose** a matrix means to swap its rows and columns: element `[r][c]` moves to `[c][r]`. In a **product** of matrices, the element `[i][j]` of the result is the sum of the products of row `i` of the first matrix and column `j` of the second. So the first matrix must have as many columns as the second has rows.

```java run
int[][] a = {{1, 2, 3}, {4, 5, 6}};             // 2×3

int[][] t = new int[a[0].length][a.length];     // 3×2
for (int r = 0; r < a.length; r++) {
    for (int c = 0; c < a[r].length; c++) t[c][r] = a[r][c];
}
System.out.println(Arrays.deepToString(t));

int[][] p = new int[a.length][t[0].length];     // 2×2
for (int i = 0; i < a.length; i++) {
    for (int k = 0; k < t.length; k++) {
        for (int j = 0; j < t[0].length; j++) {
            p[i][j] += a[i][k] * t[k][j];
        }
    }
}
System.out.println(Arrays.deepToString(p));
```
```output
[[1, 4], [2, 5], [3, 6]]
[[14, 32], [32, 77]]
```

Let us check the first element on paper: the row `1 2 3` times the column `1 2 3` gives 1 + 4 + 9 = 14. It matches.

Now look at the order of the loops. The definition tempts you to write `i`, `j`, `k`: for each cell of the result, walk a row and a column. But then the inner loop would move *down a column* of the second matrix, and we already know how that ends. We put `k` in the middle, and now the inner loop runs along the rows `p[i]` and `t[k]`. The additions are the same, only in another order, yet large matrices multiply noticeably faster: on the same laptop, 800×800 matrices take two to three times less time. We can do this because the elements of a new array are zero from the start, so the cells can be accumulated bit by bit.

The amount of work is still *O(n³)*: a matrix twice as large means eight times the work. The cache reduces the factor, not the power.

### One table in one array

When a table is rectangular and large, it is often stored in a single ordinary array, with the index computed by hand:

```java run
int width = 4;
int height = 3;
int[] cells = new int[width * height];

for (int y = 0; y < height; y++) {
    for (int x = 0; x < width; x++) {
        cells[y * width + x] = y * 10 + x;
    }
}
System.out.println(Arrays.toString(cells));

int index = 6;
int row = index / width;
int column = index % width;
System.out.println("index 6 is row " + row + ", column " + column);
```
```output
[0, 1, 2, 3, 10, 11, 12, 13, 20, 21, 22, 23]
index 6 is row 1, column 2
```

This saves the row headers, and the whole table is guaranteed to lie in one piece. It is the very form in which Android hands over the pixels of an image in `Bitmap.getPixels`. The price is less readable code, so for an 8×8 board take a plain `int[8][8]` and keep things simple.

:::exercise Minesweeper
A Minesweeper field is given as rows in which `*` is a mine and `.` an empty cell. Complete the method `hint`, which returns a character for a cell: `*` if there is a mine there, otherwise a digit from `0` to `8`, the number of mines among its **eight** neighbours, diagonals included. `main` prints the field.

@hint Use two loops to go through the offsets `dr` and `dc` from -1 to 1. You need not skip the cell itself: if there were a mine there, we would already have left the method.
@hint Before accessing `field[r + dr][c + dc]`, check both indices: a cell on the edge has fewer neighbours.
@hint The expression `(char) ('0' + count)` gives the digit as a character.

```java starter
public class Main {
    static char hint(char[][] field, int r, int c) {
        if (field[r][c] == '*') return '*';
        int count = 0;
        // TODO: count the mines around
        return (char) ('0' + count);
    }

    public static void main(String[] args) {
        char[][] field = {
            {'*', '.', '.', '.'},
            {'.', '.', '*', '.'},
            {'.', '*', '*', '.'},
        };
        for (int r = 0; r < field.length; r++) {
            for (int c = 0; c < field[r].length; c++) {
                System.out.print(hint(field, r, c));
            }
            System.out.println();
        }
    }
}
```
```java solution
public class Main {
    static char hint(char[][] field, int r, int c) {
        if (field[r][c] == '*') return '*';
        int count = 0;
        for (int dr = -1; dr <= 1; dr++) {
            for (int dc = -1; dc <= 1; dc++) {
                int row = r + dr;
                int col = c + dc;
                boolean inside = row >= 0 && row < field.length
                        && col >= 0 && col < field[row].length;
                if (inside && field[row][col] == '*') count++;
            }
        }
        return (char) ('0' + count);
    }

    public static void main(String[] args) {
        char[][] field = {
            {'*', '.', '.', '.'},
            {'.', '.', '*', '.'},
            {'.', '*', '*', '.'},
        };
        for (int r = 0; r < field.length; r++) {
            for (int c = 0; c < field[r].length; c++) {
                System.out.print(hint(field, r, c));
            }
            System.out.println();
        }
    }
}
```
```output
*211
24*2
1**2
```
:::

## Summary

- An `int[][]` is an array of references to separate row arrays. Rows can have different lengths, be `null` or even be one and the same object.
- `Arrays.toString`, `equals` and `clone` see only the top level. For nested arrays there are `deepToString` and `deepEquals`, and a deep copy we make ourselves.
- Memory reaches the processor in lines of 64 bytes, so the inner loop should run along the last index.
- The order `i, k, j` in matrix multiplication gives the same answer with far fewer cache misses.
- A large rectangular table can live in a single array with the index `y * width + x`.

We have already used the `Arrays` class several times. It is time to get to know it properly, and along the way to write three sorts of our own and see why the library one is faster.
