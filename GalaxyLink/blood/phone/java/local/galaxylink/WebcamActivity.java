package local.galaxylink;

import android.app.Activity;
import android.content.pm.PackageManager;
import android.graphics.*;
import android.hardware.camera2.*;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.media.Image;
import android.media.ImageReader;
import android.os.*;
import android.util.Size;
import android.view.*;
import android.widget.*;
import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.util.Collections;

/** Private activity. No foreground service, files, audio, or automatic camera restart. */
public final class WebcamActivity extends Activity {
    private final Handler main = new Handler(Looper.getMainLooper());
    private HandlerThread cameraThread;
    private Handler encoding;
    private Capture capture;
    private ImageView preview;
    private TextView description;
    private View consent, stream;
    private Button switchCamera;
    private boolean live, asking, closing;

    boolean hasPermission() { return checkSelfPermission(android.Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED; }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        // A recreated screen must never inherit a previous camera approval.
        if (!PhoneWebcam.attach(this,getIntent().getStringExtra("id"))) { finish(); return; }
        Lime ui = new Lime(this);
        getWindow().setStatusBarColor(ui.page);
        getWindow().setNavigationBarColor(ui.page);

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(ui.page);
        consent = cameraConsent(ui);
        stream = livePreview(ui);
        stream.setVisibility(View.GONE);
        root.addView(consent,-1,-1);
        root.addView(stream,-1,-1);
        setContentView(root);
        int lightBars = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS |
                WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
        WindowInsetsController bars = getWindow().getInsetsController();
        if (bars != null) bars.setSystemBarsAppearance(ui.dark ? 0 : lightBars,lightBars);
    }

    private View cameraConsent(Lime ui) {
        LinearLayout body = ui.panel("Galaxy Webcam");
        body.setGravity(Gravity.CENTER_VERTICAL);
        ui.append(body,ui.text("Choose a camera to share live video with your paired Mac and its camera apps over Wi-Fi.",
                16,ui.fg2,400),16);
        ui.append(body,ui.text("No audio is sent. Leaving this screen or locking your Galaxy stops the stream.",
                16,ui.fg2,400),12);
        ui.append(body,ui.button("Use front camera",true,v -> start(true)),24);
        ui.append(body,ui.button("Use rear camera",false,v -> start(false)),8);
        ui.append(body,ui.button("Cancel",false,v -> end("denied")),8);
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.addView(body,-1,-2);
        return scroll;
    }

    private View livePreview(Lime ui) {
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        int inset = ui.dp(16);
        panel.setPadding(inset,inset,inset,inset);
        description = ui.append(panel,ui.text("",16,ui.fg,500),0);
        description.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        preview = new ImageView(this);
        preview.setScaleType(ImageView.ScaleType.FIT_CENTER);
        preview.setClipToOutline(true);
        preview.setBackground(ui.round(ui.surface,24));
        preview.setContentDescription("Live camera preview");
        LinearLayout.LayoutParams image = new LinearLayout.LayoutParams(-1,0,1f);
        image.topMargin = inset;
        panel.addView(preview,image);

        LinearLayout actions = ui.append(panel,new LinearLayout(this),16);
        switchCamera = ui.button("Switch camera",false,v -> {
            if (live && capture != null) start(!capture.frontFacing);
        });
        actions.addView(switchCamera,new LinearLayout.LayoutParams(0,-2,1f));
        LinearLayout.LayoutParams trailing = new LinearLayout.LayoutParams(0,-2,1f);
        trailing.setMarginStart(ui.dp(8));
        actions.addView(ui.button("Stop sharing",true,v -> end("stopped")),trailing);
        return panel;
    }

    private void start(boolean frontFacing) {
        if (asking || closing || !hasWindowFocus() || !Bridge.unlocked(this)) return;
        if (!hasPermission()) {
            if (live) { end("denied"); return; }
            asking = true;
            requestPermissions(new String[]{android.Manifest.permission.CAMERA}, 1);
            return;
        }
        if (!live) {
            if (!PhoneWebcam.approve(this)) { end("expired"); return; }
            live = true;
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            cameraThread = new HandlerThread("GalaxyLink-Webcam");
            cameraThread.start();
            encoding = new Handler(cameraThread.getLooper());
            consent.setVisibility(View.GONE);
            stream.setVisibility(View.VISIBLE);
        }
        if (capture != null) capture.close();
        preview.setImageDrawable(null);
        preview.setScaleX(frontFacing ? -1 : 1);
        switchCamera.setText(frontFacing ? "Use rear camera" : "Use front camera");
        description.setText("Starting camera…");
        capture = new Capture(frontFacing);
        try { capture.open(); }
        catch (CameraAccessException | RuntimeException unavailable) { failed(capture); }
    }

    @Override public void onRequestPermissionsResult(int request, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(request,permissions,results);
        if (request != 1 || closing) return;
        asking = false;
        // Approval still requires a fresh tap on the unlocked, visible screen.
        if (!hasPermission()) {
            Toast.makeText(this,"Allow camera access in Settings to use Galaxy Webcam.",Toast.LENGTH_LONG).show();
            end("denied");
        }
    }

    @Override public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        if (live && !focused) end("stopped");
    }

    @Override protected void onPause() {
        if (live) end("stopped");
        super.onPause();
    }

    @Override protected void onStop() {
        if (!asking && !closing) end(live ? "stopped" : "denied");
        super.onStop();
    }

    @Override protected void onDestroy() {
        if (!closing) end(live ? "stopped" : "denied");
        super.onDestroy();
    }

    private void failed(Capture source) {
        if (closing || source != capture) return;
        Toast.makeText(this,"Camera unavailable. Close other camera apps and try again.",Toast.LENGTH_LONG).show();
        end("failed");
    }

    private void end(String state) {
        PhoneWebcam.stop(this,state);
        closePreview();
    }

    void closePreview() {
        if (closing) return;
        closing = true;
        live = false;
        if (capture != null) capture.close();
        capture = null;
        if (cameraThread != null) cameraThread.quitSafely();
        if (preview != null) preview.setImageDrawable(null);
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (!isFinishing() && !isDestroyed()) finish();
    }

    private final class Capture extends CameraDevice.StateCallback {
        final boolean frontFacing;
        CameraDevice device;
        CameraCaptureSession session;
        ImageReader reader;
        int sensor;
        long nextFrame;
        volatile boolean released, queued;
        boolean showing;

        Capture(boolean frontFacing) { this.frontFacing = frontFacing; }

        void open() throws CameraAccessException {
            CameraManager manager = getSystemService(CameraManager.class);
            int facing = frontFacing ? CameraCharacteristics.LENS_FACING_FRONT : CameraCharacteristics.LENS_FACING_BACK;
            for (String id : manager.getCameraIdList()) {
                CameraCharacteristics info = manager.getCameraCharacteristics(id);
                Integer lens = info.get(CameraCharacteristics.LENS_FACING);
                Integer rotation = info.get(CameraCharacteristics.SENSOR_ORIENTATION);
                StreamConfigurationMap map = info.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
                if (lens == null || lens != facing || rotation == null || map == null) continue;
                Size[] sizes = map.getOutputSizes(ImageFormat.YUV_420_888);
                if (sizes == null) continue;
                int area = 0;
                Size best = null;
                for (Size s : sizes) {
                    int w = s.getWidth(), h = s.getHeight();
                    if (w <= 640 && h <= 480 && w*h > area && (w|h)%2 == 0) { best = s; area = w*h; }
                }
                if (best == null) continue;
                sensor = rotation;
                reader = ImageReader.newInstance(best.getWidth(),best.getHeight(),ImageFormat.YUV_420_888,3);
                reader.setOnImageAvailableListener(this::encode,encoding);
                manager.openCamera(id,this,main);
                return;
            }
            failed(this);
        }

        @SuppressWarnings("deprecation")
        @Override public void onOpened(CameraDevice camera) {
            if (released || !live) { camera.close(); return; }
            device = camera;
            try {
                camera.createCaptureSession(Collections.singletonList(reader.getSurface()),new CameraCaptureSession.StateCallback() {
                    @Override public void onConfigured(CameraCaptureSession s) {
                        if (released || !live) { s.close(); return; }
                        session = s;
                        try {
                            CaptureRequest.Builder request = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
                            request.addTarget(reader.getSurface());
                            s.setRepeatingRequest(request.build(),null,main);
                        } catch (CameraAccessException | RuntimeException unavailable) { failed(Capture.this); }
                    }
                    @Override public void onConfigureFailed(CameraCaptureSession s) {
                        s.close();
                        failed(Capture.this);
                    }
                },main);
            } catch (CameraAccessException | RuntimeException unavailable) { failed(this); }
        }
        @Override public void onDisconnected(CameraDevice camera) { camera.close(); failed(this); }
        @Override public void onError(CameraDevice camera,int error) { camera.close(); failed(this); }

        void close() {
            released = true;
            // A camera service disconnect can invalidate a session before its device.
            try { if (session != null) session.close(); } catch (RuntimeException ignored) {}
            try { if (device != null) device.close(); } catch (RuntimeException ignored) {}
            if (reader != null) {
                reader.setOnImageAvailableListener(null,null);
                if (!encoding.post(reader::close)) reader.close();
            }
        }

        // Keep the newest image, never a backlog. Encoding and plane conversion
        // run off the UI thread. Only the local preview is mirrored.
        void encode(ImageReader input) {
            try (Image image = input.acquireLatestImage()) {
                long now = SystemClock.elapsedRealtime();
                if (released || queued || image == null || now < nextFrame || !PhoneWebcam.ready(WebcamActivity.this)) return;
                nextFrame = now + 80;
                int w = image.getWidth(), h = image.getHeight();
                int degrees = getDisplay().getRotation() * 90;
                int rotation = (sensor + (frontFacing ? degrees : -degrees) + 360) % 360;
                byte[] nv21 = new byte[w*h*3/2];
                Image.Plane[] planes = image.getPlanes();
                for (int i=0; i<3; i++) {
                    Image.Plane p = planes[i];
                    WebcamPixels.pack(nv21,w,h,rotation,i,p.getBuffer(),p.getRowStride(),p.getPixelStride());
                }
                int width = rotation%180 == 0 ? w : h, height = rotation%180 == 0 ? h : w;
                YuvImage yuv = new YuvImage(nv21,ImageFormat.NV21,width,height,null);
                ByteArrayOutputStream bytes = new ByteArrayOutputStream(48000);
                Rect rect = new Rect(0,0,width,height);
                for (int quality : new int[]{78,58,38,22}) {
                    bytes.reset();
                    if (!yuv.compressToJpeg(rect,quality,bytes)) throw new IllegalStateException();
                    // Even if Android escapes every base64 slash, the JSON fits in 128 KiB.
                    if (bytes.size() <= 48000) break;
                }
                if (released || bytes.size() > 48000) return;
                byte[] jpeg = bytes.toByteArray();
                Bitmap bitmap = BitmapFactory.decodeByteArray(jpeg,0,jpeg.length);
                if (bitmap == null) throw new IllegalStateException();
                queued = true;
                main.post(() -> {
                    if (released || !live || capture != this) return;
                    if (!showing) {
                        showing = true;
                        description.setText("Live on your Mac · Wi-Fi · Video only");
                    }
                    preview.setImageBitmap(bitmap);
                    PhoneWebcam.publish(WebcamActivity.this,jpeg,encoding);
                    queued = false;
                });
            } catch (RuntimeException invalid) {
                if (!released) main.post(() -> failed(this));
            }
        }
    }
}

// Camera2 YUV_420_888 has separate Y/U/V planes with device-specific row and
// pixel strides. Write the rotated planes directly into packed NV21 (Y, VU).
final class WebcamPixels {
    static void pack(byte[] out,int w,int h,int rotation,int plane,ByteBuffer raw,int stride,int pixel) {
        int start = plane == 0 ? 0 : w*h + (plane == 1 ? 1 : 0);
        int step = plane == 0 ? 1 : 2;
        int width = w/step, height = h/step;
        int dx, dy;
        switch (rotation) {
            case 0: dx = 1; dy = width; break;
            case 90: start += (height-1)*step; dx = height; dy = -1; break;
            case 180: start += (width*height-1)*step; dx = -1; dy = -width; break;
            case 270: start += (width-1)*height*step; dx = -height; dy = 1; break;
            default: throw new IllegalArgumentException();
        }
        for (int y=0; y<height; y++) {
            int from = raw.position()+y*stride, index = start + y*dy*step;
            for (int x=0; x<width; x++,index+=dx*step) out[index] = raw.get(from+x*pixel);
        }
    }
}
