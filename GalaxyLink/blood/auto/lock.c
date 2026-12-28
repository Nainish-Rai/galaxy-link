// Locks the screen the way the Apple menu does. The function has no public header, so it is looked
// up when needed, and the keyboard shortcut remains for a macOS without it.
#include <dlfcn.h>
int gl_auto_direct_lock(int now) {
    static void (*lock)(void);
    if (!lock) {
        void *login = dlopen("/System/Library/PrivateFrameworks/login.framework/Versions/Current/login", RTLD_LAZY | RTLD_LOCAL);
        if (login) lock = (void (*)(void))dlsym(login, "SACLockScreenImmediate");
    }
    if (lock && now) lock();
    return lock != 0;
}
