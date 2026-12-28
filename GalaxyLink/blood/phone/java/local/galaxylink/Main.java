package local.galaxylink;

import android.app.*;
import android.bluetooth.*;
import android.content.*;
import android.os.*;
import android.provider.Settings;
import android.widget.Toast;
import android.window.OnBackInvokedCallback;
import android.window.OnBackInvokedDispatcher;

public final class Main extends Activity implements GalaxyHome.Actions {
    private static final int NEARBY = 5320;
    private GalaxyHome home;
    private OnBackInvokedCallback back;
    private boolean notificationsAllowed;

    @Override public boolean enabled(String key) { return Bridge.enabled(this,key); }

    @Override public void changed(String key,boolean on) {
        Bridge.prefs(this).edit().putBoolean(key,on).apply();
        if (!on && ("clip".equals(key) || "sync".equals(key))) ImageTransfer.cancel();
        if (!on && ("find".equals(key) || "sync".equals(key))) PhoneFinder.stop(this);
        if ("sync".equals(key)) {if(on) Bridge.start(this); else Link.stop();}
        if ("deliveries".equals(key)) PhoneDeliveries.changed(on);
        if ("mobile".equals(key)) Link.retry();
        if ("bluetooth".equals(key)) {
            if (on && !Link.bluetoothAllowed(this)) askBluetooth();
            Link.retry();
        }
        Bridge.stateChanged(this); render();
    }

    @Override public void perform(GalaxyHome.Action action,String id) {
        switch (action) {
            case FILE: UniversalDrop.pick(this,false); return;
            case NEARBY:
                try { startActivityForResult(QuickShare.picker(),NEARBY); }
                catch (ActivityNotFoundException | SecurityException unavailable) {
                    Toast.makeText(this,"Share the file from My Files instead.",Toast.LENGTH_LONG).show();
                }
                return;
            case DOCUMENT: UniversalDrop.pick(this,true); return;
            case PHOTO:
                startActivity(new Intent(this,ShortcutAction.class).setAction("local.galaxylink.PICK_PHOTO"));
                return;
            case RECEIVED: UniversalDrop.reveal(this,id); return;
            case CANCEL: UniversalDrop.cancel(); break;
            case CAMERA: PhonePhotos.review(this); return;
            case WEBCAM: PhoneWebcam.review(this); return;
            case HOTSPOT: PhoneHotspot.review(this); return;
            case LOCK: PhoneLock.lock(this); break;
            case STOP: PhoneFinder.stop(this); break;
            case RETRY: Bridge.start(this); Link.retry(); break;
            case CLIPBOARD:
                Bridge.result=Bridge.sendClipboard(this,false,false,0);
                break;
            case PAIR: pairForCalls(); return;
            case PAIR_MAC: startActivity(new Intent(this,PairActivity.class)); return;
            case COPY_DETECTION:
                startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
                return;
            case TEST:
                Bridge.result=Link.send(Core.call(Core.TEST_NOTICE,Link.status()).bytes())?"Test alert sent":"Waiting for your Mac";
                Toast.makeText(this,Bridge.result,Toast.LENGTH_SHORT).show();
                break;
            case POLICY: startActivity(new Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)); return;
            case OVERLAY:
                settings(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        android.net.Uri.parse("package:"+getPackageName())),Settings.ACTION_MANAGE_OVERLAY_PERMISSION);
                return;
            case LISTENER:
                settings(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
                        .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME,new ComponentName(this,Alerts.class).flattenToString()),
                        Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS);
                return;
            case BLUETOOTH:
                if (!shouldShowRequestPermissionRationale(android.Manifest.permission.BLUETOOTH_SCAN)
                        && Bridge.prefs(this).getBoolean("askedBluetooth",false)) {
                    startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            android.net.Uri.parse("package:"+getPackageName())));
                } else askBluetooth();
                return;
            case REQUEST_NOTICES:
                if (Build.VERSION.SDK_INT>=33 && (!Bridge.prefs(this).getBoolean("askedStop",false)
                        || shouldShowRequestPermissionRationale(android.Manifest.permission.POST_NOTIFICATIONS))) {
                    Bridge.prefs(this).edit().putBoolean("askedStop",true).apply();
                    requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS},9);
                } else startActivity(new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                        .putExtra(Settings.EXTRA_APP_PACKAGE,getPackageName()));
                return;
        }
        render();
    }

    private void settings(Intent preferred,String fallback) {
        try {startActivity(preferred);} catch(ActivityNotFoundException e){startActivity(new Intent(fallback));}
    }
    private void askBluetooth() {
        if (Build.VERSION.SDK_INT >= 31 && !Link.bluetoothAllowed(this)) {
            Bridge.prefs(this).edit().putBoolean("askedBluetooth",true).apply();
            requestPermissions(new String[]{android.Manifest.permission.BLUETOOTH_SCAN,
                    android.Manifest.permission.BLUETOOTH_CONNECT},8);
        }
    }
    private BluetoothDevice mac() {
        if (Build.VERSION.SDK_INT < 31 || !Link.connected() || !Link.bluetoothAllowed(this)
                || !BluetoothAdapter.checkBluetoothAddress(Bridge.pairingAddress)
                || "00:00:00:00:00:00".equals(Bridge.pairingAddress)
                || "02:00:00:00:00:00".equals(Bridge.pairingAddress)) return null;
        BluetoothAdapter adapter=getSystemService(BluetoothManager.class).getAdapter();
        return adapter!=null && adapter.isEnabled()?adapter.getRemoteDevice(Bridge.pairingAddress):null;
    }
    private void pairForCalls() {
        String message="Open Bluetooth settings on your Mac and try again.";
        try {
            BluetoothDevice device=mac();
            if (device!=null && device.getBondState()==BluetoothDevice.BOND_NONE && device.createBond())
                message="Approve pairing only if both devices show the same code.";
        } catch (RuntimeException unavailable) { /* Pairing can be restricted by device policy. */ }
        Toast.makeText(this,message,Toast.LENGTH_LONG).show();
        render();
    }
    public void onRequestPermissionsResult(int request, String[] names, int[] results) {
        super.onRequestPermissionsResult(request,names,results);
        if (request == 8) { Link.retry(); render(); }
        if (request == 9) {
            notificationsAllowed=getSystemService(NotificationManager.class).areNotificationsEnabled();
            render();
        }
    }
    @Override protected void onActivityResult(int request,int result,Intent data) {
        super.onActivityResult(request,result,data);
        if (request==NEARBY && result==RESULT_OK) QuickShare.sendOrSay(this,QuickShare.picked(data));
    }
    @Override public void onCreate(Bundle b) {
        super.onCreate(b);
        home=new GalaxyHome(this,this);
        setContentView(home);
        if (b!=null) home.restore(b.getBoolean("settings"),b.getInt("scroll"));
        Bridge.start(this);
        if (Bridge.enabled(this,"sync") && Bridge.enabled(this,"bluetooth")
            && !Bridge.prefs(this).getBoolean("askedBluetooth",false)) askBluetooth();
        if (b==null) reviewTransfer(getIntent());
    }
    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        reviewTransfer(intent);
    }
    private void reviewTransfer(Intent intent) {
        String action=intent.getAction(), prefix="local.galaxylink.FILE.";
        if (action!=null && action.startsWith(prefix)) {
            String id=action.substring(prefix.length());
            if (Core.call(CoreShare.ID_OK,id).flag()) home.post(()->{
                if (!isFinishing() && !isDestroyed()) UniversalDrop.reveal(this,id);
            });
        }
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putBoolean("settings",home.inSettings());
        out.putInt("scroll",home.position());
    }

    @Override public void navigating(boolean settings) {
        if (Build.VERSION.SDK_INT>=33) {
            if (settings && back==null) {
                back=home::closeSettings;
                getOnBackInvokedDispatcher().registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT,back);
            } else if (!settings && back!=null) {
                getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback(back);
                back=null;
            }
        }
        render();
    }

    @Override @SuppressWarnings("deprecation") public void onBackPressed() {
        if (home.inSettings()) home.closeSettings();
        else super.onBackPressed();
    }

    private void render() {
        GalaxyHome.State state=new GalaxyHome.State();
        state.route=Link.transportName();
        state.offline=Link.status();
        state.nearby=Link.nearby();
        state.paired=Pairing.paired(this);
        state.continuity=Bridge.continuity;
        state.ringing=PhoneFinder.isRinging();
        state.busy=UniversalDrop.busy();
        state.transfer=UniversalDrop.status();
        state.photo=PhonePhotos.pending();
        state.webcam=PhoneWebcam.pending();
        state.hotspot=PhoneHotspot.pending(this);
        state.lockable=Bridge.presence;
        state.seesCodes=PhoneCodes.allowed(this);
        state.policy=PhoneToggles.policy(this);
        state.canOpen=Handoff.canOpen(this);
        state.receivedID=UniversalDrop.hasReceived()?UniversalDrop.receivedID():null;
        state.document=UniversalDrop.receivedDocument();
        state.listening=Bridge.listening;
        state.detecting=Bridge.detecting;
        state.result=Bridge.result;
        state.received=Bridge.received;
        state.delivered=Bridge.acknowledged;
        if (home.inSettings()) {
            state.missingNotices=!notificationsAllowed;
            state.radio=Link.radioStatus();
            state.cellular=Link.mobileStatus();
            state.missingBluetooth=!Link.bluetoothAllowed(this);
            try {
                BluetoothDevice device=mac();
                if (device!=null) {
                    int bond=device.getBondState();
                    state.bond=bond==BluetoothDevice.BOND_BONDED?3:bond==BluetoothDevice.BOND_BONDING?2:1;
                }
            } catch (RuntimeException ignored) { /* Bluetooth permission or adapter state changed. */ }
        }
        home.render(state);
    }

    private final Runnable update=new Runnable() {
        @Override public void run() {
            render();
            home.postDelayed(this,1000);
        }
    };

    @Override public void onResume() {
        super.onResume();
        notificationsAllowed=getSystemService(NotificationManager.class).areNotificationsEnabled();
        Link.retry();
        Handoff.resume(this);
        update.run();
    }
    @Override public void onPause() {
        home.removeCallbacks(update);
        super.onPause();
    }
}
