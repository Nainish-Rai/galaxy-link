// The Core Media, Core Video and code-signing calls whose structs and in/out pointers Blood cannot
// express. Decisions stay in camera.blood. The sink functions run on one serial queue only.
#include <CoreFoundation/CoreFoundation.h>
#include <CoreMediaIO/CMIOHardware.h>
#include <CoreMedia/CoreMedia.h>
#include <CoreVideo/CoreVideo.h>
#include <Security/Security.h>
#include <stdbool.h>
#include <stdint.h>
#include <string.h>
#include <time.h>

enum { W = 640, H = 480 };

CVPixelBufferRef gl_photos_buffer(uint32_t w, uint32_t h) {
	CFDictionaryRef none = CFDictionaryCreate(NULL, NULL, NULL, 0, &kCFTypeDictionaryKeyCallBacks,
	                                          &kCFTypeDictionaryValueCallBacks);
	const void *key = kCVPixelBufferIOSurfacePropertiesKey, *value = none;
	CFDictionaryRef options = CFDictionaryCreate(NULL, &key, &value, 1, &kCFTypeDictionaryKeyCallBacks,
	                                             &kCFTypeDictionaryValueCallBacks);
	CVPixelBufferRef buffer = NULL;
	CVReturn failed = CVPixelBufferCreate(NULL, w, h, kCVPixelFormatType_32BGRA, options, &buffer);
	CFRelease(options);
	CFRelease(none);
	return failed ? NULL : buffer;
}

bool gl_photos_valid(CVPixelBufferRef b) {
	return CVPixelBufferGetPixelFormatType(b) == kCVPixelFormatType_32BGRA && CVPixelBufferGetWidth(b) == W &&
	       CVPixelBufferGetHeight(b) == H && CVPixelBufferGetBytesPerRow(b) >= W * 4 && !CVPixelBufferIsPlanar(b);
}

// Draws a decoded picture letterboxed on black, upright and unstretched.
bool gl_photos_letterbox(CVPixelBufferRef buffer, CGImageRef image) {
	if (!gl_photos_valid(buffer) || CVPixelBufferLockBaseAddress(buffer, 0))
		return false;
	CGColorSpaceRef space = CGColorSpaceCreateDeviceRGB();
	CGContextRef canvas = CGBitmapContextCreate(CVPixelBufferGetBaseAddress(buffer), W, H, 8,
	                                            CVPixelBufferGetBytesPerRow(buffer), space,
	                                            kCGBitmapByteOrder32Little | (uint32_t)kCGImageAlphaPremultipliedFirst);
	CGColorSpaceRelease(space);
	if (canvas) {
		CGFloat w = CGImageGetWidth(image), h = CGImageGetHeight(image);
		CGFloat factor = fmin(W / w, H / h);
		CGContextSetGrayFillColor(canvas, 0, 1);
		CGContextFillRect(canvas, CGRectMake(0, 0, W, H));
		CGContextDrawImage(canvas, CGRectMake((W - w * factor) / 2, (H - h * factor) / 2, w * factor, h * factor), image);
		CGContextRelease(canvas);
	}
	CVPixelBufferUnlockBaseAddress(buffer, 0);
	return canvas != NULL;
}

// One BGRA pixel as 0xAARRGGBB, for tests.
uint32_t gl_photos_pixel(CVPixelBufferRef b, uint32_t x, uint32_t y) {
	uint32_t out = 0;
	if (x >= CVPixelBufferGetWidth(b) || y >= CVPixelBufferGetHeight(b) ||
	    CVPixelBufferLockBaseAddress(b, kCVPixelBufferLock_ReadOnly))
		return 0;
	memcpy(&out, (uint8_t *)CVPixelBufferGetBaseAddress(b) + y * CVPixelBufferGetBytesPerRow(b) + 4 * x, 4);
	CVPixelBufferUnlockBaseAddress(b, kCVPixelBufferLock_ReadOnly);
	return out;
}

static CMSampleBufferRef sample_at(CVPixelBufferRef buffer, CMTime now) {
	CMVideoFormatDescriptionRef format = NULL;
	CMSampleBufferRef out = NULL;
	if (!gl_photos_valid(buffer) || CMVideoFormatDescriptionCreateForImageBuffer(NULL, buffer, &format))
		return NULL;
	CMSampleTimingInfo timing = {CMTimeMake(1, 15), now, kCMTimeInvalid};
	if (CMSampleBufferCreateReadyWithImageBuffer(NULL, buffer, format, &timing, &out))
		out = NULL;
	CFRelease(format);
	return out;
}

// Whether a sample stamped 0 keeps its time and the 1/15 s duration, for tests.
bool gl_photos_sample_ok(CVPixelBufferRef buffer) {
	CMSampleBufferRef s = sample_at(buffer, kCMTimeZero);
	bool ok = s && CMTimeCompare(CMSampleBufferGetPresentationTimeStamp(s), kCMTimeZero) == 0 &&
	          CMTimeCompare(CMSampleBufferGetDuration(s), CMTimeMake(1, 15)) == 0;
	if (s)
		CFRelease(s);
	return ok;
}

// --- The extension's input stream

static struct {
	CMIODeviceID device;
	CMIOStreamID stream;
	CMSimpleQueueRef queue;
	uint64_t wrote;
} sink;
static uint64_t retry_at;

static uint64_t now_ns(void) { return clock_gettime_nsec_np(CLOCK_UPTIME_RAW); }

static uint32_t ids(CMIOObjectID object, uint32_t selector, uint32_t *out, uint32_t max) {
	CMIOObjectPropertyAddress at = {selector, kCMIOObjectPropertyScopeGlobal, 0};
	UInt32 size = 0, actual = 0;
	if (CMIOObjectGetPropertyDataSize(object, &at, 0, NULL, &size) || !size || size > max * 4 || size % 4 ||
	    CMIOObjectGetPropertyData(object, &at, 0, NULL, size, &actual, out) || actual != size)
		return 0;
	return size / 4;
}

static bool named(CMIOObjectID object, uint32_t selector, CFStringRef want) {
	CMIOObjectPropertyAddress at = {selector, kCMIOObjectPropertyScopeGlobal, 0};
	CFStringRef value = NULL;
	UInt32 actual = 0;
	if (CMIOObjectGetPropertyData(object, &at, 0, NULL, sizeof value, &actual, &value) || !value)
		return false;
	bool same = CFStringCompare(value, want, selector == kCMIODevicePropertyDeviceUID ? kCFCompareCaseInsensitive : 0) == 0;
	CFRelease(value);
	return same;
}

static void altered(CMIOStreamID stream, void *token, void *context) { (void)stream, (void)token, (void)context; }

// Finds the one device with our UID and its one stream called "Galaxy Link Input". Hardware stream
// directions are relative to the client, so neither order nor direction says which is the sink.
// Tries at most once a second, and answers true at once while the stream is open.
bool gl_photos_sink_open(void) {
	if (sink.queue)
		return true;
	if (now_ns() < retry_at)
		return false;
	retry_at = now_ns() + 1000000000;
	uint32_t found[1024], streams[1024];
	uint32_t n = ids(kCMIOObjectSystemObject, kCMIOHardwarePropertyDevices, found, 1024), hits = 0, inputs = 0;
	CMIODeviceID device = 0;
	CMIOStreamID stream = 0;
	for (uint32_t i = 0; i < n; i++)
		if (named(found[i], kCMIODevicePropertyDeviceUID, CFSTR("EA15E457-B65C-4DC2-A027-FBA2BE14D782")))
			device = found[i], hits++;
	if (hits != 1)
		return false;
	n = ids(device, kCMIODevicePropertyStreams, streams, 1024);
	for (uint32_t i = 0; i < n; i++)
		if (named(streams[i], kCMIOObjectPropertyName, CFSTR("Galaxy Link Input")))
			stream = streams[i], inputs++;
	CMSimpleQueueRef queue = NULL;
	if (inputs != 1 || CMIOStreamCopyBufferQueue(stream, altered, NULL, &queue) || !queue)
		return false;
	if (CMIODeviceStartStream(device, stream)) {
		CFRelease(queue);
		return false;
	}
	sink.device = device, sink.stream = stream, sink.queue = queue, sink.wrote = now_ns();
	return true;
}

// `fresh` also lets the next open run at once.
void gl_photos_sink_close(bool fresh) {
	if (fresh)
		retry_at = 0;
	if (!sink.queue)
		return;
	CMIODeviceStopStream(sink.device, sink.stream);
	CFRelease(sink.queue);
	memset(&sink, 0, sizeof sink);
}

// 0: room for a frame. 1: full, drop this one. 2: stalled for a second, or closed.
uint32_t gl_photos_sink_state(void) {
	if (!sink.queue)
		return 2;
	if (CMSimpleQueueGetCount(sink.queue) < CMSimpleQueueGetCapacity(sink.queue))
		return 0;
	return now_ns() - sink.wrote < 1000000000 ? 1 : 2;
}

bool gl_photos_sink_put(CVPixelBufferRef buffer) {
	CMSampleBufferRef s = sample_at(buffer, CMClockGetTime(CMClockGetHostTimeClock()));
	if (!s)
		return true;
	if (!sink.queue || CMSimpleQueueEnqueue(sink.queue, s)) {
		CFRelease(s);
		return false;
	}
	sink.wrote = now_ns(); // the reader releases the sample
	return true;
}

// --- Signing

CFTypeRef gl_photos_entitlement(CFStringRef name) {
	SecTaskRef task = SecTaskCreateFromSelf(NULL);
	CFTypeRef value = task ? SecTaskCopyValueForEntitlement(task, name, NULL) : NULL;
	if (task)
		CFRelease(task);
	return value;
}

SecRequirementRef gl_photos_requirement(CFStringRef text) {
	SecRequirementRef rule = NULL;
	return SecRequirementCreateWithString(text, kSecCSDefaultFlags, &rule) ? NULL : rule;
}

bool gl_photos_signed(CFURLRef url, SecRequirementRef rule) {
	SecStaticCodeRef code = NULL;
	bool ok = !SecStaticCodeCreateWithPath(url, kSecCSDefaultFlags, &code) && code &&
	          !SecStaticCodeCheckValidity(code, kSecCSDefaultFlags, rule);
	if (code)
		CFRelease(code);
	return ok;
}
