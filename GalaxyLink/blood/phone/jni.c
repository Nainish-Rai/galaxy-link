// Byte arrays only. Blood refuses std.Unsafe to downloaded packages, so pkg/jni cannot be used here.
#include <stddef.h>
#include <stdint.h>
#if __has_include(<jni.h>)
#include <jni.h>

int32_t gl_jni_len(uint64_t env, uint64_t array) {
    JNIEnv *e = (JNIEnv *)env;
    return array ? (*e)->GetArrayLength(e, (jbyteArray)array) : 0;
}

int32_t gl_jni_read(uint64_t env, uint64_t array, int32_t at, uint8_t *out, size_t len) {
    JNIEnv *e = (JNIEnv *)env;
    (*e)->GetByteArrayRegion(e, (jbyteArray)array, at, (jsize)len, (jbyte *)out);
    return !(*e)->ExceptionCheck(e);
}

uint64_t gl_jni_new(uint64_t env, const uint8_t *data, size_t len) {
    JNIEnv *e = (JNIEnv *)env;
    jbyteArray out = (*e)->NewByteArray(e, (jsize)len);
    if (out) (*e)->SetByteArrayRegion(e, out, 0, (jsize)len, (const jbyte *)data);
    return (uint64_t)out;
}
#else
// Unit tests on a Mac have no JVM and never reach these.
int32_t gl_jni_len(uint64_t env, uint64_t array) { return 0; }
int32_t gl_jni_read(uint64_t env, uint64_t array, int32_t at, uint8_t *out, size_t len) { return 0; }
uint64_t gl_jni_new(uint64_t env, const uint8_t *data, size_t len) { return 0; }
#endif
