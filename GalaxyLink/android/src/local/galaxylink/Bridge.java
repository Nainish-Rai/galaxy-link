package local.galaxylink;

import android.app.*;
import android.content.*;
import android.os.*;
import android.provider.Settings;
import android.util.Base64;
import org.json.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

final class Bridge {
    static int received, acknowledged;
    static boolean listening, detecting;
    static String result = "";
    static String pairingAddress = "";
    static volatile boolean continuity, v2;
    static SharedPreferences prefs(Context c) { return c.getSharedPreferences("options", 0); }
    static boolean enabled(Context c, String key) { return prefs(c).getBoolean(key, true); }
    static boolean unlocked(Context c) {
        return !c.getSystemService(KeyguardManager.class).isDeviceLocked() &&
                c.getSystemService(PowerManager.class).isInteractive();
    }
    static void start(Context c) {
        if (enabled(c, "sync")) Link.start(c.getApplicationContext());
    }
    static JSONObject message(String kind, Object... fields) {
        try {
            JSONObject o = new JSONObject().put("kind", kind);
            for (int i = 0; i < fields.length; i+=2) o.put((String)fields[i],fields[i+1]);
            return o;
        } catch (JSONException e) { throw new IllegalArgumentException(e); }
    }
    static void stateChanged(Context c) {
        pairingAddress = Link.pairingAddress();
        continuity = Link.supportsContinuity();
        v2 = Link.supportsV2();
        Handoff.stateChanged(c, continuity);
        UniversalDrop.stateChanged(c);
        if (Link.connected()) Link.send(message("status",
            "battery", c.getSystemService(BatteryManager.class).getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY),
            "alerts", listening && enabled(c,"alerts"), "auto", detecting && enabled(c,"clip"),
            "previews", enabled(c,"preview"), "clipboard", enabled(c,"clip"),
            "continuity", continuity, "replies", continuity && PhoneReplies.enabled(c),
            "drop", continuity && enabled(c,"drop"), "handoff", continuity && enabled(c,"handoff"),
            "v2",v2,"dismiss",v2 && PhoneDismiss.enabled(c),"photos",v2 && PhonePhotos.enabled(c),
            "hotspot",PhoneHotspot.enabled(c),"webcam",v2 && PhoneWebcam.enabled(c)));
        PhoneReplies.stateChanged(c);
        PhoneDismiss.stateChanged(c);
        PhonePhotos.stateChanged(c);
        PhoneWebcam.stateChanged(c);
        PhoneHotspot.stateChanged(c);
        PhoneMedia.publish(c);
        PhoneFinder.publish(c);
        PhoneCalls.publish(c);
    }
    static String digest(String value) {
        try {
            return Base64.encodeToString(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)),Base64.NO_WRAP);
        } catch (Exception e) { throw new IllegalStateException(e); }
    }
    static boolean allowed(String text) {
        if (text == null || text.trim().isEmpty() || text.getBytes(StandardCharsets.UTF_8).length > 16384) return false;
        return !java.util.regex.Pattern.compile("(?i)(-----BEGIN [^\\n]*PRIVATE KEY|\\b(bearer|basic)\\s+\\S{8,}|(token|secret|passwd|password|api[_-]?key|authorization)\\s*[:=]|passcode|verification code|one.time (code|password)|\\b(sk-|gh[pousr]_|github_pat_|xox[baprs]-|AKIA|ASIA|eyJ)[A-Za-z0-9_.-]{8,}|\\b\\d{4,8}\\b|^[\\d -]{4,24}$|[a-z0-9_-]{32,}|^[a-z0-9+/_=.-]{28,}$|://[^/\\s]+:[^/\\s]+@)").matcher(text.trim()).find();
    }
    static void receive(Context c, JSONObject msg) {
        if (!enabled(c,"sync")) return;
        switch (msg.optString("kind")) {
            case "photoRequest":
                if (v2 && Link.supportsV2()) PhonePhotos.receive(c,msg);
                break;
            case "webcam":
                if (v2 && Link.supportsV2()) PhoneWebcam.receive(c,msg);
                break;
            case "hotspot":
                if (v2 && Link.supportsV2()) PhoneHotspot.receive(c,msg);
                break;
            case "dismiss":
                if (v2 && Link.supportsV2()) PhoneDismiss.receive(c,msg);
                break;
            case "dropStart": case "dropChunk": case "dropEnd": case "dropAck": case "dropCancel":
                if (continuity) UniversalDrop.receive(c,msg);
                break;
            case "handoff": case "handoffResult":
                if (continuity) Handoff.receive(c,msg);
                break;
            case "reply":
                if (continuity) PhoneReplies.receive(c,msg);
                break;
            case "control":
                PhoneCommands.receive(c,msg);
                break;
            case "probe":
                Link.send(message("test"));
                stateChanged(c);
                if (msg.optBoolean("imageTest") && enabled(c,"clip")) ImageTransfer.test(c);
                break;
            case "ack":
                if (msg.has("image") || msg.has("imageTest") || msg.has("imageProgress"))
                    ImageTransfer.ack(msg);
                else { acknowledged++; result="Mac received the text"; }
                break;
            case "clip":
                String text = msg.optString("text","");
                if (!enabled(c,"clip") || !allowed(text)) return;
                ImageTransfer.cancel();
                try {
                    c.getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText("Galaxy Link from Mac", text));
                    received++;
                    Link.send(message("ack"));
                } catch (SecurityException ignored) { result="Android blocked clipboard access"; }
                break;
        }
    }
    static final String WAITING = "Waiting for the new copy";
    private static long lastAutoCopy;
    static String sendClipboard(Context c, boolean automatic, boolean imageOnly, long since) {
        if (!enabled(c,"sync") || !enabled(c,"clip") || !Link.connected()) return "Connect to your Mac first";
        if (!unlocked(c)) return "Unlock your phone first";
        ClipData data;
        try { data = c.getSystemService(ClipboardManager.class).getPrimaryClip(); }
        catch (SecurityException e) { return "Android blocked clipboard access"; }
        if (data == null || data.getItemCount()==0) return automatic ? WAITING : "Copy text or an image first";
        ClipDescription desc = data.getDescription();
        long time = desc.getTimestamp();
        if (automatic && (time < since || time == lastAutoCopy || System.currentTimeMillis()-time > 3000 ||
                "Galaxy Link from Mac".contentEquals(String.valueOf(desc.getLabel())))) return WAITING;
        if (desc.getExtras()!=null && desc.getExtras().getBoolean(ClipDescription.EXTRA_IS_SENSITIVE)) {
            ImageTransfer.cancel();
            return "Sensitive items stay on your phone";
        }
        ClipData.Item item = data.getItemAt(0);
        boolean image = desc.hasMimeType("image/*");
        android.net.Uri uri = ImageCodec.contentUri(data, image || imageOnly);
        if (imageOnly && uri == null) return WAITING;
        if (automatic) lastAutoCopy = time;
        ImageTransfer.cancel();
        if (image || uri != null) return ImageTransfer.start(c, uri, image || imageOnly);
        CharSequence t = item.getText();
        if (t==null || !allowed(t.toString())) return "Skipped sensitive, large or unsupported content";
        return Link.send(message("clip","text",t.toString())) ? "Sending to Mac" : "Mac unavailable";
    }
}
