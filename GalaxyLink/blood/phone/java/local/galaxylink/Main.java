package local.galaxylink;

import android.app.*;
import android.bluetooth.*;
import android.content.*;
import android.content.res.ColorStateList;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.os.*;
import android.provider.Settings;
import android.view.*;
import android.widget.*;
import java.util.*;

/** Draws the rows `screen.blood` describes with native views, and carries out their actions. */
public final class Main extends Activity {
    private static final String[] OPTIONS = {"sync","bluetooth","mobile","clip","alerts","preview","media","find","calls","callActions"};
    private static final int CARD = 1, BUTTON = 2, PRIMARY = 3, SWITCH = 4;
    private final ArrayList<TextView> rows = new ArrayList<>();
    private byte[] drawn = {};
    private boolean drawing;
    private LinearLayout panel;
    private ScrollView scroll;
    private int dp(long v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    private TextView create(int look, String key, long size, long top, boolean medium) {
        TextView v = look == SWITCH ? new Switch(this) : look >= BUTTON ? new Button(this) : new TextView(this);
        v.setTextSize(size);
        if (medium) v.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        if (look == CARD) {
            v.setPadding(dp(16), dp(16), dp(16), dp(16));
            GradientDrawable box = new GradientDrawable();
            box.setColor(Color.WHITE);
            box.setCornerRadius(dp(16));
            v.setBackground(box);
        } else if (look == SWITCH) {
            v.setMinHeight(dp(48));
            ((Switch)v).setOnCheckedChangeListener((s, on) -> { if (!drawing) toggled(key, on); });
        } else if (look >= BUTTON) {
            v.setAllCaps(false);
            v.setBackgroundTintList(ColorStateList.valueOf(look == PRIMARY ? 0xff1858cb : 0xffe1eaff));
            v.setOnClickListener(b -> pressed(key));
        }
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
        p.topMargin = dp(top);
        panel.addView(v, p);
        return v;
    }

    private void render() {
        ArrayList<Object> facts = new ArrayList<>();
        facts.add(Build.VERSION.SDK_INT);
        for (String key : OPTIONS) facts.add(Bridge.enabled(this, key));
        Link.facts(this, facts);
        facts.add(PhoneFinder.isRinging());
        facts.add(getSystemService(NotificationManager.class).areNotificationsEnabled());
        facts.add(Bridge.listening);
        facts.add(Bridge.detecting);
        facts.add(pairing());
        facts.add(Bridge.result);
        facts.add(Bridge.received);
        facts.add(Bridge.acknowledged);
        Core.Reply r = Core.call(Core.SCREEN, facts.toArray());
        if (Arrays.equals(r.raw, drawn)) return;
        drawn = r.raw;
        drawing = true;
        long count = r.number();
        for (int i = 0; i < count; i++) {
            int look = (int)r.number();
            String key = r.text(), text = r.text();
            long size = r.number();
            int color = (int)r.number();
            long top = r.number();
            boolean medium = r.flag(), shown = r.flag(), enabled = r.flag(), on = r.flag();
            if (i == rows.size()) rows.add(create(look, key, size, top, medium));
            TextView v = rows.get(i);
            if (!text.contentEquals(v.getText())) v.setText(text);
            if (v.getCurrentTextColor() != color) v.setTextColor(color);
            if (v.isEnabled() != enabled) v.setEnabled(enabled);
            if (look == SWITCH && ((Switch)v).isChecked() != on) ((Switch)v).setChecked(on);
            int visible = shown ? View.VISIBLE : View.GONE;
            if (v.getVisibility() != visible) {
                v.setVisibility(visible);
                if (shown && "stopRing".equals(key)) scroll.post(() -> scroll.scrollTo(0, 0));
            }
        }
        drawing = false;
    }

    private void toggled(String key, boolean on) {
        Bridge.prefs(this).edit().putBoolean(key, on).apply();
        if (!on && ("clip".equals(key) || "sync".equals(key))) ImageTransfer.cancel();
        if (!on && ("find".equals(key) || "sync".equals(key))) PhoneFinder.stop(this);
        if ("sync".equals(key)) { if (on) Bridge.start(this); else Link.stop(); }
        if ("mobile".equals(key)) Link.retry();
        if ("bluetooth".equals(key)) {
            if (on && !Link.bluetoothAllowed(this)) askBluetooth();
            Link.retry();
        }
        Bridge.stateChanged(this);
        render();
    }

    private void pressed(String key) {
        switch (key) {
            case "stopRing": PhoneFinder.stop(this); break;
            case "nearby":
                if (!shouldShowRequestPermissionRationale(android.Manifest.permission.BLUETOOTH_SCAN)
                        && Bridge.prefs(this).getBoolean("askedBluetooth", false)) {
                    startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        android.net.Uri.parse("package:" + getPackageName())));
                } else askBluetooth();
                return;
            case "notifications":
                try {
                    startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
                        .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME,
                                new ComponentName(this, Alerts.class).flattenToString()));
                } catch (ActivityNotFoundException e) {
                    startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS));
                }
                return;
            case "allowStop":
                if (Build.VERSION.SDK_INT >= 33 && (!Bridge.prefs(this).getBoolean("askedStop", false)
                        || shouldShowRequestPermissionRationale(android.Manifest.permission.POST_NOTIFICATIONS))) {
                    Bridge.prefs(this).edit().putBoolean("askedStop", true).apply();
                    requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, 9);
                } else startActivity(new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                        .putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName()));
                return;
            case "pair": pairForCalls(); break;
            case "detection": startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)); return;
            case "send": Bridge.result = Bridge.sendClipboard(this, false, false, 0); break;
            case "test":
                Bridge.result = Link.send(Core.call(Core.TEST_NOTICE, Link.status()).bytes()) ? "Test alert sent" : "Waiting for your Mac";
                break;
        }
        render();
    }

    private void askBluetooth() {
        if (Build.VERSION.SDK_INT >= 31 && !Link.bluetoothAllowed(this)) {
            Bridge.prefs(this).edit().putBoolean("askedBluetooth", true).apply();
            requestPermissions(new String[]{android.Manifest.permission.BLUETOOTH_SCAN,
                    android.Manifest.permission.BLUETOOTH_CONNECT}, 8);
        }
    }
    private BluetoothDevice mac() {
        if (Build.VERSION.SDK_INT < 31 || !Link.connected() || !Link.bluetoothAllowed(this)
                || !BluetoothAdapter.checkBluetoothAddress(Bridge.pairingAddress)
                || "00:00:00:00:00:00".equals(Bridge.pairingAddress)
                || "02:00:00:00:00:00".equals(Bridge.pairingAddress)) return null;
        BluetoothAdapter adapter = getSystemService(BluetoothManager.class).getAdapter();
        return adapter != null && adapter.isEnabled() ? adapter.getRemoteDevice(Bridge.pairingAddress) : null;
    }
    /** 0 hidden, 1 not paired, 2 pairing, 3 paired. */
    private int pairing() {
        try {
            BluetoothDevice device = mac();
            if (device == null) return 0;
            int state = device.getBondState();
            return state == BluetoothDevice.BOND_BONDED ? 3 : state == BluetoothDevice.BOND_BONDING ? 2 : 1;
        } catch (RuntimeException changed) { return 0; /* Bluetooth permission or adapter state changed. */ }
    }
    private void pairForCalls() {
        String message = "Open Bluetooth settings on your Mac and try again.";
        try {
            BluetoothDevice device = mac();
            if (device != null && device.getBondState() == BluetoothDevice.BOND_NONE && device.createBond())
                message = "Approve pairing only if both devices show the same code.";
        } catch (RuntimeException unavailable) { /* Pairing can be restricted by device policy. */ }
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
    }
    public void onRequestPermissionsResult(int request, String[] names, int[] results) {
        super.onRequestPermissionsResult(request, names, results);
        if (request == 8) { Link.retry(); render(); }
        if (request == 9) render();
    }
    public void onCreate(Bundle b) {
        super.onCreate(b);
        scroll = new ScrollView(this);
        panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(24), dp(20), dp(24), dp(32));
        scroll.addView(panel);
        setContentView(scroll);
        render();
        Bridge.start(this);
        if (Bridge.enabled(this, "sync") && Bridge.enabled(this, "bluetooth")
            && !Bridge.prefs(this).getBoolean("askedBluetooth", false)) askBluetooth();
    }
    private final Runnable update = new Runnable() { public void run() { render(); scroll.postDelayed(this, 1000); } };
    public void onResume() { super.onResume(); Link.retry(); update.run(); }
    public void onPause() { scroll.removeCallbacks(update); super.onPause(); }
}
