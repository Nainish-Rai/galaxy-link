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

public final class Main extends Activity {
    private final int blue=0xff1858cb, ink=0xff101c32, muted=0xff53637b;
    private TextView connection, detail, proximity, mobile, transfers;
    private Button permission, copy, test, allow, stopRing, allowStop, pair;
    private Button sendFile, sendDocument, cancelDrop, received, reviewPage;
    private Button reviewPhoto, reviewWebcam, reviewHotspot;
    private Switch callActions, replies;
    private LinearLayout panel;
    private ScrollView scroll;
    private int dp(int v){return Math.round(v*getResources().getDisplayMetrics().density);}
    private void add(View v,int top) {
        LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-1,-2);
        p.topMargin=dp(top); panel.addView(v,p);
    }
    private TextView text(String label,int size,int color,int top, boolean bold) {
        TextView v=new TextView(this);
        v.setText(label); v.setTextSize(size); v.setTextColor(color);
        if (bold) v.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
        add(v,top); return v;
    }
    private Button button(String label,boolean primary,View.OnClickListener action){
        Button b=new Button(this); b.setText(label); b.setAllCaps(false);
        b.setTextSize(15); b.setTextColor(primary?Color.WHITE:blue);
        b.setBackgroundTintList(ColorStateList.valueOf(primary?blue:0xffe1eaff));
        b.setOnClickListener(action); add(b,6); return b;
    }
    private Switch option(String key, String name){
        Switch s=new Switch(this); s.setText(name); s.setTextColor(ink); s.setTextSize(16);
        s.setMinHeight(dp(48)); s.setChecked(Bridge.enabled(this,key));
        s.setOnCheckedChangeListener((v,on)->{
            Bridge.prefs(this).edit().putBoolean(key,on).apply();
            if (!on && ("clip".equals(key) || "sync".equals(key))) ImageTransfer.cancel();
            if (!on && ("find".equals(key) || "sync".equals(key))) PhoneFinder.stop(this);
            if ("sync".equals(key)) {if(on) Bridge.start(this); else Link.stop();}
            if ("mobile".equals(key)) Link.retry();
            if ("bluetooth".equals(key)) {
                if (on && !Link.bluetoothAllowed(this)) askBluetooth();
                Link.retry();
            }
            Bridge.stateChanged(this); render();
        });
        add(s,0);
        return s;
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
        if (request == 9) render();
    }
    public void onCreate(Bundle b) {
        super.onCreate(b);
        scroll=new ScrollView(this);
        panel=new LinearLayout(this); panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(24),dp(20),dp(24),dp(32)); scroll.addView(panel);
        setContentView(scroll);
        TextView heading=text("Galaxy Link",32,ink,0,true);
        android.graphics.drawable.Drawable logo=getDrawable(R.drawable.galaxy_logo);
        logo.setBounds(0,0,dp(46),dp(46));
        heading.setCompoundDrawables(logo,null,null,null);
        heading.setCompoundDrawablePadding(dp(12));
        heading.setGravity(Gravity.CENTER_VERTICAL);
        stopRing=button("Stop ringing",true,v->{ PhoneFinder.stop(this); render(); });
        stopRing.setVisibility(View.GONE);
        connection=text("",16,blue,14,true);
        connection.setPadding(dp(16),dp(16),dp(16),dp(16));
        GradientDrawable box=new GradientDrawable(); box.setColor(Color.WHITE); box.setCornerRadius(dp(16)); connection.setBackground(box);
        proximity=text("",15,muted,12,true);
        proximity.setVisibility(Build.VERSION.SDK_INT >= 31 ? View.VISIBLE : View.GONE);
        reviewPage=button("Review webpage from Mac",true,v->Handoff.review(this));
        reviewPhoto=button("Review photo request",true,v->PhonePhotos.review(this));
        reviewWebcam=button("Review webcam request",true,v->PhoneWebcam.review(this));
        reviewHotspot=button("Open Mobile Hotspot settings",true,v->PhoneHotspot.review(this));
        transfers=text("",14,muted,8,false);
        cancelDrop=button("Cancel transfers",false,v->{ UniversalDrop.cancel(); render(); });
        received=button("View received file",false,v->UniversalDrop.reveal(this,(String)v.getTag()));
        sendFile=button("Send a file to Mac",true,v->UniversalDrop.pick(this,false));
        sendDocument=button("Continue a document on Mac",false,v->UniversalDrop.pick(this,true));
        text("Connection",20,ink,22,true);
        text("Wi-Fi first, then Bluetooth. When both are unavailable, Galaxy Link tries a direct mobile connection.",14,muted,6,false);
        option("sync","Connect automatically");
        if (Build.VERSION.SDK_INT >= 31) {
            option("bluetooth","Bluetooth fallback");
            allow=button("Allow Nearby devices",false,v->{
                if (!shouldShowRequestPermissionRationale(android.Manifest.permission.BLUETOOTH_SCAN)
                        && Bridge.prefs(this).getBoolean("askedBluetooth",false)) {
                    startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        android.net.Uri.parse("package:"+getPackageName())));
                } else askBluetooth();
            });
        }
        if (Build.VERSION.SDK_INT>=31) {
            option("mobile","Mobile data fallback");
            mobile=text("",14,muted,0,false);
            text("PeerJS and Google STUN help find your Mac. Clipboard items and alerts travel directly between devices. Carrier data rates may apply.",13,muted,5,false);
        }
        option("hotspot","Hotspot requests from Mac");
        text("Tap a request to open Mobile Hotspot settings. Only you can turn it on. Carrier charges may apply.",14,muted,4,false);
        allowStop=button("Allow Galaxy Link notifications",false,v->{
            if (Build.VERSION.SDK_INT>=33 && (!Bridge.prefs(this).getBoolean("askedStop",false)
                    || shouldShowRequestPermissionRationale(android.Manifest.permission.POST_NOTIFICATIONS))) {
                Bridge.prefs(this).edit().putBoolean("askedStop",true).apply();
                requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS},9);
            } else startActivity(new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE,getPackageName()));
        });
        text("Sharing",20,ink,22,true);
        option("drop","Universal Drop");
        text("Share a file with Drop to Mac. Files from your Mac go to Downloads/Galaxy Link.",14,muted,4,false);
        option("handoff","Handoff");
        text("In your browser, choose Share → Continue on Mac. Documents use Universal Drop to send a copy.",14,muted,4,false);
        option("photos","Camera and recent photos");
        text("Approve each request on this phone. Photos use Universal Drop. Enable notifications to review requests without opening Galaxy Link.",14,muted,4,false);
        option("webcam","Galaxy Webcam");
        text("Start a preview on your Mac and approve it here. The camera runs only while the webcam screen is open on shared Wi-Fi.",14,muted,4,false);
        option("clip","Clipboard sync");
        text("Sync text both ways. In Gallery, use Share → Send to Mac to paste a photo on your Mac.",14,muted,4,false);
        text("Notifications",20,ink,22,true);
        option("alerts","Phone alerts on Mac");
        option("preview","Show alert previews");
        replies=option("replies","Reply from Mac");
        text("Replies need alerts and previews. Only supported conversations show a Reply action.",14,muted,4,false);
        option("dismiss","Dismiss alerts from Mac");
        text("Dismissing a supported alert on your Mac also clears it here.",14,muted,4,false);
        permission=button("Allow notification access",true,v->settings(
            new Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
            .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME,new ComponentName(this,Alerts.class).flattenToString()),
            Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS));
        text("Notification access keeps the link running in the background. Turn off previews to share app names only.",14,muted,4,false);
        text("Control from Mac",20,ink,22,true);
        option("media","Media controls");
        text("Control the current player. Turn off previews to hide the track and artist.",14,muted,4,false);
        option("find","Find My Phone");
        text("Ring for up to 30 seconds at your current alarm volume. Stop here or from the Mac.",14,muted,4,false);
        option("calls","Call status on Mac");
        callActions=option("callActions","Allow call controls");
        text("The data link shares call status without names or numbers. Bluetooth Calls works separately. Disconnect it in the Mac menu to stop hands-free controls.",14,muted,4,false);
        pair=button("Pair Mac for Bluetooth calls",false,v->pairForCalls());
        text("Copy to Mac",20,ink,22,true);
        text("For automatic sharing, enable Galaxy Link copy detection under Installed apps in Accessibility. It detects common Copy actions and briefly opens a send window. You can also add the Copy to Mac tile to Quick Settings.",14,muted,6,false);
        copy=button("Set up copy detection",false,v->startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)));
        button("Send copied text or image now",false,v->{ Bridge.result=Bridge.sendClipboard(this,false,false,0); render(); });
        test=button("Send a test alert",false,v->{
            Bridge.result=Link.send(Bridge.message("notice","id","galaxy-test","title","Galaxy Link","body",Link.status()+". "))?"Test alert sent":"Waiting for your Mac";
            render();
        });
        detail=text("",14,muted,8,false);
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
            if (DropProtocol.validID(id)) received.post(()->{
                if (!isFinishing() && !isDestroyed()) UniversalDrop.reveal(this,id);
            });
        }
    }
    private static void label(TextView view,String value) {
        if (!value.contentEquals(view.getText())) view.setText(value);
    }
    private void render() {
        label(connection,Link.status());
        boolean ring=PhoneFinder.isRinging();
        if (ring && stopRing.getVisibility()!=View.VISIBLE) {
            scroll.post(()->scroll.scrollTo(0,0));
        }
        stopRing.setVisibility(ring?View.VISIBLE:View.GONE);
        boolean drop=Bridge.enabled(this,"drop"), handoff=Bridge.enabled(this,"handoff");
        boolean ready=Link.connected() && Bridge.continuity && Bridge.enabled(this,"sync");
        boolean busy=UniversalDrop.busy();
        String status=UniversalDrop.status();
        if (!ready && (drop || handoff)) status=Link.connected()
                ? "Waiting for Galaxy Link 1.7 or later on Mac" : "Connect to your Mac to share files or webpages.";
        label(transfers,status);
        transfers.setVisibility(status.isEmpty()?View.GONE:View.VISIBLE);
        reviewPage.setVisibility(Handoff.pending() && handoff?View.VISIBLE:View.GONE);
        reviewPhoto.setVisibility(PhonePhotos.pending()?View.VISIBLE:View.GONE);
        reviewWebcam.setVisibility(PhoneWebcam.pending()?View.VISIBLE:View.GONE);
        reviewHotspot.setVisibility(PhoneHotspot.pending(this)?View.VISIBLE:View.GONE);
        cancelDrop.setVisibility(busy?View.VISIBLE:View.GONE);
        received.setVisibility(UniversalDrop.hasReceived()?View.VISIBLE:View.GONE);
        received.setTag(UniversalDrop.receivedID());
        label(received,UniversalDrop.receivedDocument()?"Review document from Mac":"View received file");
        sendFile.setVisibility(drop?View.VISIBLE:View.GONE);
        sendFile.setEnabled(ready && !busy);
        sendDocument.setVisibility(drop && handoff?View.VISIBLE:View.GONE);
        sendDocument.setEnabled(ready && !busy);
        replies.setEnabled(Bridge.listening && Bridge.enabled(this,"alerts") && Bridge.enabled(this,"preview"));
        allowStop.setVisibility((drop || handoff || Bridge.enabled(this,"find") || Bridge.enabled(this,"webcam")
                || Bridge.enabled(this,"hotspot")) && !getSystemService(NotificationManager.class)
                .areNotificationsEnabled()?View.VISIBLE:View.GONE);
        callActions.setEnabled(Bridge.enabled(this,"calls"));
        boolean showPair=false;
        try {
            BluetoothDevice device=mac();
            if (device!=null && Bridge.enabled(this,"calls")) {
                int state=device.getBondState();
                showPair=true;
                pair.setEnabled(state==BluetoothDevice.BOND_NONE);
                label(pair,state==BluetoothDevice.BOND_BONDED?"Mac paired for Bluetooth":
                        state==BluetoothDevice.BOND_BONDING?"Check the pairing code":"Pair Mac for Bluetooth calls");
            }
        } catch (RuntimeException ignored) { /* Bluetooth permission or adapter state changed. */ }
        pair.setVisibility(showPair?View.VISIBLE:View.GONE);
        label(proximity,Link.radioStatus());
        if (mobile!=null) label(mobile,Link.mobileStatus());
        if (allow!=null) allow.setVisibility(Bridge.enabled(this,"bluetooth") && !Link.bluetoothAllowed(this) ? View.VISIBLE : View.GONE);
        int color=Link.connected()?0xff087451:blue;
        if (connection.getCurrentTextColor()!=color) connection.setTextColor(color);
        label(permission,Bridge.listening?"Manage notification access":"Allow notification access");
        label(copy,Bridge.detecting?"Manage copy detection":"Set up copy detection");
        test.setEnabled(Link.connected() && Bridge.listening && Bridge.enabled(this,"alerts"));
        label(detail,Bridge.result+"\nText received  "+Bridge.received+"   ·   Delivered to Mac  "+Bridge.acknowledged);
    }
    private final Runnable update=new Runnable(){public void run(){render(); connection.postDelayed(this,1000);}};
    public void onResume(){super.onResume(); Link.retry(); update.run();}
    public void onPause(){connection.removeCallbacks(update); super.onPause();}
}
