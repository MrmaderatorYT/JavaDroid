package com.ccs.javadroid.completion;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** Where a new {@code #include} goes, and whether one is needed at all. */
public class CppIncludeInserterTest {

    private static String apply(String source, String header) {
        ImportInserter.Edit e = CppIncludeInserter.edit(source, header);
        return source.substring(0, e.offset) + e.text + source.substring(e.offset + e.remove);
    }

    @Test
    public void neededWhenMissing() {
        assertTrue(CppIncludeInserter.needed("int main() {}\n", "<vector>"));
        assertEquals(ImportInserter.Plan.ADD, CppIncludeInserter.plan("int main() {}\n", "<vector>"));
    }

    @Test
    public void notNeededWhenIncluded() {
        String src = "#include <vector>\n#include \"util.h\"\n";
        assertFalse(CppIncludeInserter.needed(src, "<vector>"));
        assertFalse(CppIncludeInserter.needed(src, "\"util.h\""));
        assertFalse(CppIncludeInserter.needed("#include \"./util.h\"\n", "\"util.h\""));
        assertEquals(ImportInserter.Plan.NOT_NEEDED, CppIncludeInserter.plan(src, "<vector>"));
    }

    @Test
    public void twinAndImpliedHeadersCount() {
        assertFalse(CppIncludeInserter.needed("#include <cstdio>\n", "<stdio.h>"));
        assertFalse(CppIncludeInserter.needed("#include <stdio.h>\n", "<cstdio>"));
        assertFalse(CppIncludeInserter.needed("#include <iostream>\n", "<ostream>"));
        assertFalse(CppIncludeInserter.needed("#include <bits/stdc++.h>\n", "<map>"));
    }

    @Test
    public void commentedIncludeDoesNotCount() {
        assertTrue(CppIncludeInserter.needed("// #include <vector>\n", "<vector>"));
    }

    @Test
    public void afterLastIncludeOfItsKind() {
        String src = "#include <stdio.h>\n#include <stdlib.h>\n#include \"app.h\"\n\nint main(void) {}\n";
        assertEquals("#include <stdio.h>\n#include <stdlib.h>\n#include <string.h>\n#include \"app.h\"\n\n"
                + "int main(void) {}\n", apply(src, "<string.h>"));
        assertEquals("#include <stdio.h>\n#include <stdlib.h>\n#include \"app.h\"\n#include \"util.h\"\n\n"
                + "int main(void) {}\n", apply(src, "\"util.h\""));
    }

    @Test
    public void sortedBlockKeepsItsOrder() {
        String src = "#include <map>\n#include <vector>\n\nint x;\n";
        assertEquals("#include <map>\n#include <string>\n#include <vector>\n\nint x;\n", apply(src, "<string>"));
        assertEquals("#include <algorithm>\n#include <map>\n#include <vector>\n\nint x;\n",
                apply(src, "<algorithm>"));
    }

    @Test
    public void unsortedBlockGetsItAtTheEnd() {
        String src = "#include <vector>\n#include <map>\n";
        assertEquals("#include <vector>\n#include <map>\n#include <string>\n", apply(src, "<string>"));
    }

    @Test
    public void systemHeaderAboveProjectOnes() {
        String src = "#include \"app.h\"\nint x;\n";
        assertEquals("#include <vector>\n#include \"app.h\"\nint x;\n", apply(src, "<vector>"));
    }

    @Test
    public void lastLineWithoutNewline() {
        assertEquals("#include <map>\n#include <set>", apply("#include <map>", "<set>"));
    }

    @Test
    public void emptyFile() {
        assertEquals("#include <stdio.h>\n", apply("", "<stdio.h>"));
    }

    @Test
    public void fileWithoutIncludesGetsABlankLine() {
        assertEquals("#include <stdio.h>\n\nint main(void) {}\n", apply("int main(void) {}\n", "<stdio.h>"));
    }

    @Test
    public void belowIncludeGuard() {
        String src = "#ifndef UTIL_H\n#define UTIL_H\n\nint f(void);\n\n#endif\n";
        assertEquals("#ifndef UTIL_H\n#define UTIL_H\n\n#include <stddef.h>\n\nint f(void);\n\n#endif\n",
                apply(src, "<stddef.h>"));
    }

    @Test
    public void belowPragmaOnce() {
        String src = "#pragma once\nint f();\n";
        assertEquals("#pragma once\n\n#include <string>\n\nint f();\n", apply(src, "<string>"));
    }

    @Test
    public void belowLeadingComment() {
        String src = "/*\n * Licence.\n */\nint f();\n";
        assertEquals("/*\n * Licence.\n */\n\n#include <string>\n\nint f();\n", apply(src, "<string>"));
        src = "// main.c\n\nint f();\n";
        assertEquals("// main.c\n\n#include <string>\n\nint f();\n", apply(src, "<string>"));
    }

    @Test
    public void bareNameGetsBrackets() {
        assertEquals("#include <vector>\n", apply("", "vector"));
    }
}
