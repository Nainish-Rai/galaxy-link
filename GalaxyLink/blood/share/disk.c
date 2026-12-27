// System calls with variadic arguments or C structs, and SHA-256. Nothing here chooses a path or a
// policy: that is disk.blood. Failures are negative errno values.
#include <CommonCrypto/CommonDigest.h>
#include <CoreServices/CoreServices.h>
#include <errno.h>
#include <fcntl.h>
#include <stdatomic.h>
#include <stdbool.h>
#include <stdint.h>
#include <stdlib.h>
#include <sys/stat.h>
#include <time.h>
#include <unistd.h>
#include <uuid/uuid.h>

struct facts { int64_t size, sec, nsec; uint64_t dev, ino; uint32_t regular, directory; };

static int fill(const struct stat *s, struct facts *f) {
    *f = (struct facts){s->st_size, s->st_mtimespec.tv_sec, s->st_mtimespec.tv_nsec, (uint64_t)s->st_dev,
                        s->st_ino, S_ISREG(s->st_mode), S_ISDIR(s->st_mode)};
    return 0;
}

static int answer(int r) { return r < 0 ? -errno : r; }

// O_NONBLOCK keeps a FIFO from hanging the worker before its type is known.
int gl_share_open_file(const char *path) { return answer(open(path, O_RDONLY | O_NOFOLLOW | O_NONBLOCK | O_CLOEXEC)); }
int gl_share_open_dir(const char *path) { return answer(open(path, O_RDONLY | O_DIRECTORY | O_CLOEXEC | O_NOFOLLOW)); }
int gl_share_subdir(int dir, const char *name) {
    if (mkdirat(dir, name, 0700) && errno != EEXIST) return -errno;
    return answer(openat(dir, name, O_RDONLY | O_DIRECTORY | O_CLOEXEC | O_NOFOLLOW));
}
int gl_share_create(int dir, const char *name) {
    return answer(openat(dir, name, O_CREAT | O_EXCL | O_WRONLY | O_CLOEXEC | O_NOFOLLOW, 0600));
}
int gl_share_dup(int fd) { return answer(fcntl(fd, F_DUPFD_CLOEXEC, 0)); }
int gl_share_facts(int fd, struct facts *out) { struct stat s; return fstat(fd, &s) ? -errno : fill(&s, out); }
int gl_share_facts_at(const char *path, struct facts *out) { struct stat s; return lstat(path, &s) ? -errno : fill(&s, out); }
int gl_share_publish(int dir, const char *from, const char *to) { return answer(renameatx_np(dir, from, dir, to, RENAME_EXCL)); }

// Reads exactly n bytes, or fewer at the end of the file.
int64_t gl_share_read(int fd, uint8_t *out, size_t n) {
    size_t done = 0;
    while (done < n) {
        ssize_t r = read(fd, out + done, n - done);
        if (r < 0 && errno == EINTR) continue;
        if (r < 0) return -errno;
        if (r == 0) break;
        done += (size_t)r;
    }
    return (int64_t)done;
}

int gl_share_write(int fd, const uint8_t *data, size_t n) {
    for (size_t done = 0; done < n;) {
        ssize_t r = write(fd, data + done, n - done);
        if (r < 0 && errno == EINTR) continue;
        if (r <= 0) return r < 0 ? -errno : -EIO;
        done += (size_t)r;
    }
    return 0;
}

CC_SHA256_CTX *gl_share_hash(void) {
    CC_SHA256_CTX *c = malloc(sizeof *c);
    if (!c) abort();
    CC_SHA256_Init(c);
    return c;
}
void gl_share_hash_add(CC_SHA256_CTX *c, const uint8_t *data, size_t n) { CC_SHA256_Update(c, data, (CC_LONG)n); }
void gl_share_hash_end(CC_SHA256_CTX *c, uint8_t *out, size_t n) {
    uint8_t digest[CC_SHA256_DIGEST_LENGTH];
    CC_SHA256_Final(digest, c);
    free(c);
    for (size_t i = 0; i < n && i < sizeof digest; i++) out[i] = digest[i];
}

// The download that may still publish. The main thread withdraws it to cancel.
static _Atomic uint64_t live;
void gl_share_live(uint64_t serial) { atomic_store(&live, serial); }
bool gl_share_is_live(uint64_t serial) { return atomic_load(&live) == serial; }

uint64_t gl_share_wall_ms(void) { return clock_gettime_nsec_np(CLOCK_REALTIME) / 1000000; }

void gl_share_uuid(uint8_t *out, size_t n) {
    uuid_t id;
    uuid_string_t text;
    uuid_generate_random(id);
    uuid_unparse_lower(id, text);
    for (size_t i = 0; i < n && i < 36; i++) out[i] = (uint8_t)text[i];
}

static CFURLRef url(const char *path) {
    return CFURLCreateFromFileSystemRepresentation(NULL, (const UInt8 *)path, (CFIndex)strlen(path), false);
}

// 1 for a Finder alias (or a package, for folders), 0 for neither, -1 when it cannot be told.
int gl_share_is_alias(const char *path, bool folder) {
    CFURLRef u = url(path);
    CFBooleanRef alias = NULL, package = NULL;
    int out = -1;
    if (u && CFURLCopyResourcePropertyForKey(u, kCFURLIsAliasFileKey, &alias, NULL) &&
        (!folder || CFURLCopyResourcePropertyForKey(u, kCFURLIsPackageKey, &package, NULL)))
        out = alias == kCFBooleanTrue || package == kCFBooleanTrue;
    if (alias) CFRelease(alias);
    if (package) CFRelease(package);
    if (u) CFRelease(u);
    return out;
}

// Marks a file as downloaded, so that macOS checks it before it first opens.
bool gl_share_quarantine(const char *path) {
    CFURLRef u = url(path);
    const void *key = kLSQuarantineTypeKey, *value = kLSQuarantineTypeOtherDownload;
    CFDictionaryRef d = CFDictionaryCreate(NULL, &key, &value, 1, &kCFTypeDictionaryKeyCallBacks, &kCFTypeDictionaryValueCallBacks);
    bool ok = u && CFURLSetResourcePropertyForKey(u, kCFURLQuarantinePropertiesKey, d, NULL);
    CFRelease(d);
    if (u) CFRelease(u);
    return ok;
}

void gl_share_call(void (*f)(uint64_t), uint64_t ctx) { f(ctx); }
void gl_share_put(void **where, void *object) { if (where) *where = object; }
