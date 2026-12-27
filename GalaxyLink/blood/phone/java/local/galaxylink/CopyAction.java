package local.galaxylink;

import android.accessibilityservice.AccessibilityService;
import android.content.Intent;
import android.os.*;
import android.view.accessibility.AccessibilityEvent;

public final class CopyAction extends AccessibilityService {
    private long last;
    private final Handler handler = new Handler(Looper.getMainLooper());
    public void onServiceConnected() {
        Bridge.detecting=true;
        Bridge.start(this);
        Bridge.stateChanged(this);
    }
    public void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        Bridge.detecting=false;
        Bridge.stateChanged(this);
        super.onDestroy();
    }
    public void onInterrupt() { handler.removeCallbacksAndMessages(null); }
    /** Every match contains "copy" or "copied", so most screen events never cross into Blood. */
    private static int match(boolean clicked, CharSequence label) {
        if (label==null || label.length()<4 || label.length()>64) return 0;
        for (int i=0; i+2<label.length(); i++)
            if ((label.charAt(i)|32)=='c' && (label.charAt(i+1)|32)=='o' && (label.charAt(i+2)|32)=='p')
                return (int)Core.call(Core.COPY_EVENT, clicked, label.toString()).number();
        return 0;
    }
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (!Link.connected() || !Bridge.enabled(this,"clip") || !Bridge.enabled(this,"sync") ||
            !Bridge.unlocked(this) || event.isPassword() || getPackageName().equals(String.valueOf(event.getPackageName()))) return;
        long now=SystemClock.elapsedRealtime();

        boolean clicked=event.getEventType()==AccessibilityEvent.TYPE_VIEW_CLICKED;
        int match=match(clicked,event.getContentDescription());
        for (CharSequence text:event.getText()) match=Math.max(match, match(clicked,text));
        if (match==0 || now-last<1100) return;
        boolean image=match==2;
        long since=System.currentTimeMillis()-(clicked?300:3000);
        last=now;
        handler.postDelayed(()->{
            if (Bridge.unlocked(this) && Link.connected()) startActivity(new Intent(this,Send.class)
                .putExtra("auto",true).putExtra("image",image).putExtra("since",since)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK|Intent.FLAG_ACTIVITY_NO_ANIMATION));
        },220);
    }
}
