// Draws a QR code with Core Image, which is Objective-C only, and scales it by whole pixels so
// that every module stays sharp.
#include <CoreGraphics/CoreGraphics.h>
#include <objc/message.h>
#include <objc/runtime.h>
#include <string.h>

#define SEND(type, ...) ((type (*)(id, SEL, ##__VA_ARGS__))objc_msgSend)

// An owned square image of `size` pixels with the standard four-module border, or NULL.
CGImageRef gl_app_qr(const uint8_t *text, size_t n, uint64_t size) {
    id filter = SEND(id, id)((id)objc_getClass("CIFilter"), sel_registerName("filterWithName:"), (id)CFSTR("CIQRCodeGenerator"));
    if (!filter) return NULL;
    CFDataRef data = CFDataCreate(NULL, text, (CFIndex)n);
    SEL set = sel_registerName("setValue:forKey:");
    SEND(void, id, id)(filter, set, (id)data, (id)CFSTR("inputMessage"));
    SEND(void, id, id)(filter, set, (id)CFSTR("M"), (id)CFSTR("inputCorrectionLevel"));
    CFRelease(data);
    id image = SEND(id)(filter, sel_registerName("outputImage"));
    if (!image) return NULL;
    CGRect bounds = SEND(CGRect)(image, sel_registerName("extent"));
    id context = SEND(id, id)((id)objc_getClass("CIContext"), sel_registerName("contextWithOptions:"), NULL);
    CGImageRef code = SEND(CGImageRef, id, CGRect)(context, sel_registerName("createCGImage:fromRect:"), image, bounds);
    if (!code) return NULL;
    // Core Image adds one module of border. The standard asks for four.
    size_t modules = CGImageGetWidth(code) + 6, scale = size / modules;
    CGImageRef out = NULL;
    CGColorSpaceRef gray = CGColorSpaceCreateDeviceGray();
    CGContextRef page = scale ? CGBitmapContextCreate(NULL, size, size, 8, 0, gray, (CGBitmapInfo)kCGImageAlphaNone) : NULL;
    if (page) {
        CGContextSetGrayFillColor(page, 1, 1);
        CGContextFillRect(page, CGRectMake(0, 0, size, size));
        CGContextSetInterpolationQuality(page, kCGInterpolationNone);
        size_t side = CGImageGetWidth(code) * scale, edge = (size - side) / 2;
        CGContextDrawImage(page, CGRectMake(edge, edge, side, side), code);
        out = CGBitmapContextCreateImage(page);
        CGContextRelease(page);
    }
    CGColorSpaceRelease(gray);
    CGImageRelease(code);
    return out;
}
