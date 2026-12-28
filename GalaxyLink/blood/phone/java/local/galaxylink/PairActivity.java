package local.galaxylink;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.*;
import android.hardware.camera2.*;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.media.*;
import android.net.*;
import android.os.*;
import android.provider.Settings;
import android.util.Size;
import android.view.*;
import android.widget.*;
import java.nio.ByteBuffer;
import java.util.Arrays;

/** Scans the Mac's code, then shows the digits to compare. Frames are read here and thrown away. */
public final class PairActivity extends Activity {
    private static final int CAMERA = 1;
    private final Handler main = new Handler(Looper.getMainLooper());
    private Lime ui;
    private LinearLayout panel;
    private FrameLayout stage;
    private TextView title, body, digits;
    private Button action;
    private TextureView finder;
    private HandlerThread thread;
    private Handler reading;
    private Scan scan;
    /** The meeting in progress. A late answer from an earlier one is ignored. */
    private PairClient meeting;
    private boolean scanning, asked;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        // The digits and the camera picture stay out of screenshots and shared screens.
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE | WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        ui = new Lime(this);
        getWindow().setStatusBarColor(ui.page);
        getWindow().setNavigationBarColor(ui.page);
        panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setBackgroundColor(ui.page);
        int edge = ui.dp(24);
        panel.setPadding(edge, edge, edge, edge);
        title = ui.append(panel, ui.text("", 28, ui.fg, 600), 0);
        title.setAccessibilityHeading(true);
        title.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        body = ui.append(panel, ui.text("", 16, ui.fg2, 400), 8);
        stage = new FrameLayout(this);
        stage.setBackground(ui.round(ui.surface, 24));
        stage.setClipToOutline(true);
        LinearLayout.LayoutParams middle = new LinearLayout.LayoutParams(-1, 0, 1f);
        middle.topMargin = edge;
        panel.addView(stage, middle);
        finder = new TextureView(this);
        finder.setContentDescription("Camera view for scanning the code");
        stage.addView(finder, -1, -1);
        digits = ui.text("", 56, ui.fg, 600);
        digits.setGravity(Gravity.CENTER);
        digits.setFontFeatureSettings("tnum");
        stage.addView(digits, -1, -1);
        action = ui.append(panel, ui.button("Cancel", false, v -> finish()), 24);
        setContentView(panel);
        // The window has these only once it has content.
        WindowInsetsController bars = getWindow().getInsetsController();
        int light = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
        if (bars != null) bars.setSystemBarsAppearance(ui.dark ? 0 : light, light);
        finder.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
            @Override public void onSurfaceTextureAvailable(SurfaceTexture s, int w, int h) { look(); }
            @Override public void onSurfaceTextureSizeChanged(SurfaceTexture s, int w, int h) { if (scan != null) scan.fit(); }
            @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture s) { stopLooking(); return true; }
            @Override public void onSurfaceTextureUpdated(SurfaceTexture s) {}
        });
        begin();
    }

    private void show(String heading, String text, String number, String button, boolean main, View.OnClickListener tap) {
        title.setText(heading);
        body.setText(text);
        digits.setText(number);
        digits.setVisibility(number.isEmpty() ? View.GONE : View.VISIBLE);
        // The view keeps its place, so its surface survives for the next try.
        finder.setAlpha(scanning ? 1 : 0);
        stage.setAlpha(scanning || !number.isEmpty() ? 1 : 0);
        action.setText(button);
        ui.styleButton(action, main);
        action.setOnClickListener(tap);
    }

    /** Back to the camera. */
    private void begin() {
        scanning = true;
        show("Pair with your Mac", "Open Galaxy Link on your Mac and point the camera at the code it shows. Keep both on the same Wi-Fi.",
                "", "Cancel", false, v -> finish());
        if (checkSelfPermission(android.Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) look();
        else if (!asked) {
            asked = true;
            requestPermissions(new String[]{android.Manifest.permission.CAMERA}, CAMERA);
        } else needCamera();
    }

    private void needCamera() {
        scanning = false;
        show("Allow the camera", "Galaxy Link reads the code on this phone and keeps no pictures.", "", "Open settings", true,
                v -> startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName()))));
    }

    @Override public void onRequestPermissionsResult(int request, String[] names, int[] results) {
        super.onRequestPermissionsResult(request, names, results);
        if (request == CAMERA) begin();
    }

    @Override protected void onResume() {
        super.onResume();
        boolean allowed = checkSelfPermission(android.Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED;
        if (allowed && meeting == null && !scanning && asked && digits.getText().length() == 0) begin();
        else look();
    }
    @Override protected void onPause() { stopLooking(); super.onPause(); }
    @Override protected void onDestroy() {
        if (meeting != null) meeting.cancel();
        super.onDestroy();
    }

    private void look() {
        if (!scanning || scan != null || !finder.isAvailable() || isFinishing()
                || checkSelfPermission(android.Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) return;
        thread = new HandlerThread("GalaxyLink-Scan");
        thread.start();
        reading = new Handler(thread.getLooper());
        scan = new Scan();
        try { scan.open(); } catch (CameraAccessException | RuntimeException busy) { noCamera(scan); }
    }
    private void stopLooking() {
        if (scan != null) scan.close();
        scan = null;
        if (thread != null) thread.quitSafely();
        thread = null;
    }
    private void noCamera(Scan from) {
        if (scan != from) return;
        stopLooking();
        fail("The camera is busy", "Close other apps that use the camera and try again.");
    }

    private void fail(String heading, String text) {
        meeting = null;
        scanning = false;
        show(heading, text, "", "Try again", true, v -> begin());
    }

    /** A code was read. Only a Galaxy Link Mac's code goes further. */
    private void found(String text) {
        if (!scanning || meeting != null) return;
        PairClient.Offer offer = PairClient.Offer.read(text);
        if (offer == null) {
            body.setText("That isn’t a Galaxy Link code. Point the camera at the code on your Mac.");
            return;
        }
        Network wifi = wifi();
        if (wifi == null) {
            stopLooking();
            fail("Connect to Wi-Fi", "Join the same Wi-Fi as your Mac, then scan the code again.");
            return;
        }
        PairClient.Me me;
        try { me = Pairing.me(this); }
        catch (Exception unavailable) {
            stopLooking();
            fail("Couldn’t prepare this phone", "Restart the phone and try again.");
            return;
        }
        stopLooking();
        scanning = false;
        PairClient client = meeting = new PairClient(offer, me);
        panel.performHapticFeedback(HapticFeedbackConstants.CONFIRM);
        show("Connecting", "Looking for your Mac.", "", "Cancel", false, v -> finish());
        new Thread(() -> {
            try {
                PairClient.Paired done = client.meet(wifi.getSocketFactory(), number -> main.post(() -> {
                    if (meeting == client) show("Check your Mac", "If your Mac shows the same number, click Pair there.", number, "Cancel", false, v -> finish());
                }));
                main.post(() -> { if (meeting == client) keep(done); });
            } catch (PairClient.Failure problem) {
                main.post(() -> { if (meeting == client) explain(problem.problem); });
            }
        }, "GalaxyLink-Pair").start();
    }

    private void keep(PairClient.Paired done) {
        try { Pairing.keep(this, done.certificate); }
        catch (java.io.IOException full) { fail("Couldn’t save the pairing", "Free up some storage and try again."); return; }
        meeting = null;
        show("Paired", "Your phone and Mac now connect by themselves. Allow notification access next to keep them connected.",
                "✓", "Done", true, v -> finish());
        setResult(RESULT_OK);
    }

    private void explain(PairClient.Problem problem) {
        switch (problem) {
            case UNREACHABLE: fail("Couldn’t reach your Mac", "Join the same Wi-Fi as your Mac. Guest networks and VPNs often keep devices apart."); break;
            case UNTRUSTED: fail("That wasn’t your Mac", "Something else answered. Make a new code on your Mac and scan it on a network you trust."); break;
            default: fail("Not paired", "The Mac didn’t accept this phone, or the code ran out. Make a new code and scan it again.");
        }
    }

    private Network wifi() {
        ConnectivityManager networks = getSystemService(ConnectivityManager.class);
        for (Network n : networks.getAllNetworks()) {
            NetworkCapabilities caps = networks.getNetworkCapabilities(n);
            if (caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)) return n;
        }
        return null;
    }

    private final class Scan extends CameraDevice.StateCallback {
        private final QrReader reader = new QrReader();
        private CameraDevice device;
        private CameraCaptureSession session;
        private ImageReader frames;
        private Size size;
        private int sensor;
        private volatile boolean released;
        private byte[] gray = {};
        private String last = "";

        void open() throws CameraAccessException {
            CameraManager manager = getSystemService(CameraManager.class);
            for (String id : manager.getCameraIdList()) {
                CameraCharacteristics info = manager.getCameraCharacteristics(id);
                Integer lens = info.get(CameraCharacteristics.LENS_FACING), turned = info.get(CameraCharacteristics.SENSOR_ORIENTATION);
                StreamConfigurationMap map = info.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
                if (lens == null || lens != CameraCharacteristics.LENS_FACING_BACK || turned == null || map == null) continue;
                Size[] sizes = map.getOutputSizes(ImageFormat.YUV_420_888);
                if (sizes == null) continue;
                for (Size s : sizes) {
                    // Sharp enough for a code across a desk, and quick to read.
                    boolean fits = s.getWidth() <= 1280 && s.getHeight() <= 960;
                    if (fits && (size == null || s.getWidth() * s.getHeight() > size.getWidth() * size.getHeight())) size = s;
                }
                if (size == null) continue;
                sensor = turned;
                frames = ImageReader.newInstance(size.getWidth(), size.getHeight(), ImageFormat.YUV_420_888, 2);
                frames.setOnImageAvailableListener(this::read, reading);
                manager.openCamera(id, this, main);
                return;
            }
            noCamera(this);
        }

        @SuppressWarnings("deprecation")
        @Override public void onOpened(CameraDevice camera) {
            SurfaceTexture texture = finder.getSurfaceTexture();
            if (released || texture == null) { camera.close(); return; }
            device = camera;
            texture.setDefaultBufferSize(size.getWidth(), size.getHeight());
            fit();
            Surface preview = new Surface(texture);
            try {
                camera.createCaptureSession(Arrays.asList(preview, frames.getSurface()), new CameraCaptureSession.StateCallback() {
                    @Override public void onConfigured(CameraCaptureSession s) {
                        if (released) { s.close(); return; }
                        session = s;
                        try {
                            CaptureRequest.Builder request = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
                            request.addTarget(preview);
                            request.addTarget(frames.getSurface());
                            request.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE);
                            s.setRepeatingRequest(request.build(), null, main);
                        } catch (CameraAccessException | RuntimeException unavailable) { noCamera(Scan.this); }
                    }
                    @Override public void onConfigureFailed(CameraCaptureSession s) { s.close(); noCamera(Scan.this); }
                }, main);
            } catch (CameraAccessException | RuntimeException unavailable) { noCamera(this); }
        }
        @Override public void onDisconnected(CameraDevice camera) { camera.close(); noCamera(this); }
        @Override public void onError(CameraDevice camera, int error) { camera.close(); noCamera(this); }

        /** Fills the view with the picture, upright and unstretched. */
        void fit() {
            float w = finder.getWidth(), h = finder.getHeight();
            if (size == null || w == 0 || h == 0) return;
            int screen = getDisplay().getRotation() * 90;
            // The texture arrives upright for the phone's natural position and stretched to the view.
            boolean tall = sensor % 180 != 0;
            float pictureW = tall ? size.getHeight() : size.getWidth(), pictureH = tall ? size.getWidth() : size.getHeight();
            boolean sideways = screen % 180 != 0;
            float shownW = sideways ? pictureH : pictureW, shownH = sideways ? pictureW : pictureH;
            float scale = Math.max(w / shownW, h / shownH);
            Matrix m = new Matrix();
            m.postTranslate(-w / 2, -h / 2);
            m.postScale(pictureW * scale / w, pictureH * scale / h);
            m.postRotate(-screen);
            m.postTranslate(w / 2, h / 2);
            finder.setTransform(m);
        }

        private void read(ImageReader input) {
            try (Image image = input.acquireLatestImage()) {
                if (released || image == null) return;
                Image.Plane y = image.getPlanes()[0];
                ByteBuffer raw = y.getBuffer();
                int need = y.getRowStride() * image.getHeight();
                if (gray.length < need) gray = new byte[need];
                // The last row may end before its padding.
                raw.get(gray, 0, Math.min(raw.remaining(), need));
                String text = reader.read(gray, image.getWidth(), image.getHeight(), y.getRowStride());
                if (text == null || text.equals(last)) return;
                last = text;
                main.post(() -> { if (!released) found(text); });
            } catch (RuntimeException closing) { /* The camera went away between frames. */ }
        }

        void close() {
            released = true;
            try { if (session != null) session.close(); } catch (RuntimeException ignored) {}
            try { if (device != null) device.close(); } catch (RuntimeException ignored) {}
            if (frames != null) {
                frames.setOnImageAvailableListener(null, null);
                if (!reading.post(frames::close)) frames.close();
            }
        }
    }
}
