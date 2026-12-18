package local.galaxylink;

import java.util.HashMap;

// JVM-only substitutes. The device run uses the corresponding Android classes.
class Bundle extends HashMap<String,CharSequence> {
    CharSequence getCharSequence(String k){return get(k);}
    void putCharSequence(String k,CharSequence v){put(k,v);}
}
class Intent {int source;Bundle data;}
class RemoteInput {
    static class Builder {
        RemoteInput input=new RemoteInput();
        Builder(String key){if(!"input-key".equals(key))throw new AssertionError();}
        Builder setAllowFreeFormInput(boolean allowed){input.free=allowed;return this;}
        Builder setChoices(CharSequence[] options){return this;}
        RemoteInput build(){return input;}
    }
    static final int SOURCE_FREE_FORM_INPUT=9;
    boolean free=true;
    boolean getAllowFreeFormInput(){return free;}
    String getResultKey(){return "input-key";}
    static void addResultsToIntent(RemoteInput[] inputs, Intent dest, Bundle b){
        if(inputs.length!=1 || !b.containsKey(inputs[0].getResultKey())) throw new AssertionError();
        dest.data=b;
    }
    static void setResultsSource(Intent dest,int value){dest.source=value;}
    static int getResultsSource(Intent dest){return dest.source;}
    static Bundle getResultsFromIntent(Intent dest){return dest.data;}
}
