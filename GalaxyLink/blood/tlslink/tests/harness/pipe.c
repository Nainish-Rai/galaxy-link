// Newline frames from stdin, delivered on the main queue. End of input stops the program.
#include <CoreFoundation/CoreFoundation.h>
#include <dispatch/dispatch.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <sys/types.h>
extern void gl_harness_line(const uint8_t *line, size_t n);
extern void gl_harness_end(void);
void gl_harness_run(void) {
    dispatch_async(dispatch_get_global_queue(0, 0), ^{
        char *line = NULL;
        size_t cap = 0;
        ssize_t n;
        while ((n = getline(&line, &cap, stdin)) > 0) {
            dispatch_sync(dispatch_get_main_queue(), ^{ gl_harness_line((const uint8_t *)line, (size_t)n); });
        }
        dispatch_async(dispatch_get_main_queue(), ^{ gl_harness_end(); exit(0); });
    });
    CFRunLoopRun(); // dispatch_main would leave the main thread, which owns the state
}
void gl_harness_write(const uint8_t *data, size_t n) { fwrite(data, 1, n, stdout); }
void gl_harness_flush(void) { fflush(stdout); }
void gl_harness_fail(void) { exit(1); }
