// Answers UNUserNotificationCenter's presentation block. Blood cannot call a block it was handed.
#include <stdint.h>
void gl_app_present(void (^handler)(uint64_t)) { handler((1 << 4) | (1 << 3)); }  // banner, list
