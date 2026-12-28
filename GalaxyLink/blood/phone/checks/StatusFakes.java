package local.galaxylink;

/** Counts what the hub publishes, standing in for the features and the link. */
class Link {
    static Object route=new Object();
    static JSONObject status;
    static int frames;
    static boolean blocked;
    static void start(Context c){}
    static String pairingAddress(){return "";}
    static Object sessionKey(){return route;}
    static boolean connected(){return route!=null;}
    static boolean supportsContinuity(){return connected();}
    static boolean supportsV2(){return connected();}
    static boolean supportsPresence(){return false;}
    static boolean supportsDeliveries(){return false;}
    static boolean supportsExtras(){return false;}
    static boolean send(byte[] frame,String kind){
        assert connected() && frame.length>0;
        if(blocked){Bridge.retrySnapshot(Context.APP,kind);return false;}
        frames++; status=JSONObject.parse(frame);
        return true;
    }
}
class AlertActions extends Feature {
    static int runs;
    static void stateChanged(Context c){runs++;}
    static boolean replies(Context c){return true;}
    static boolean dismissals(Context c){return true;}
}
class PhoneDeliveries { static void publish(Context c) {} static void start(Alerts a) {} static void stop() {} static void posted(Alerts a, Object s) {} static void removed(Alerts a, Object s) {} }
class PhoneToggles { static void publish(Context c) {} static void stateChanged(Context c) {} static void receive(Context c, byte[] line) {} }
class PhoneCodes { static void posted(Alerts a, Object s) {} }
