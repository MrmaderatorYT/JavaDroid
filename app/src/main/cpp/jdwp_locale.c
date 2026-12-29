#include <dlfcn.h>
#include <stddef.h>
#include <string.h>

/*
 * Stands in front of libc's setlocale for the debugger's agent.
 *
 * libjdwp.so of the OpenJDK Mobile build converts every string between UTF-8
 * and the platform's encoding with an iconv of its own, and that iconv writes
 * through a null pointer as soon as it is opened. The agent only opens it when
 * setlocale succeeds; told that there is no locale, it copies the bytes as they
 * are, which on Android, where everything is UTF-8, is what is wanted.
 *
 * Loaded before the agent, into the global group, and only for a debugged run.
 */
__attribute__((visibility("default")))
char *setlocale(int category, const char *locale) {
    Dl_info caller;
    if (dladdr(__builtin_return_address(0), &caller) != 0 && caller.dli_fname != NULL
            && strstr(caller.dli_fname, "libjdwp.so") != NULL) {
        return NULL;
    }
    static char *(*real)(int, const char *);
    if (real == NULL) {
        void *libc = dlopen("libc.so", RTLD_NOW);
        if (libc != NULL) real = (char *(*)(int, const char *)) dlsym(libc, "setlocale");
    }
    return real != NULL ? real(category, locale) : NULL;
}
