// Instance variables that hold a borrowed object, which Blood cannot turn from a word into a handle.
#include <objc/runtime.h>
id gl_lime_object_in(id o, const char *name) { void *v = NULL; object_getInstanceVariable(o, name, &v); return (id)v; }
void gl_lime_keep_object(id o, const char *name, id v) { object_setInstanceVariable(o, name, (void *)v); }
