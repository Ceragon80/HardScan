package dev.hardscan.radio;

import java.io.Serializable;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * What the network and the phone say once per attach or connection: APN-AMBR of the data bearer and the LTE bands of
 * UE Capability Information. A recording rarely catches them, so the last ones are kept per subscription (the Android
 * number of the SIM card on this phone, not an identity) and shown with their date. Another card has another number.
 */
final class UeProfile implements Serializable {
    private static final long serialVersionUID=1L;
    static final Map<Integer,UeProfile> SAVED=new ConcurrentHashMap<>();
    /** Subscription in each slot, -1 while unknown: nothing is saved or restored then. */
    static final java.util.concurrent.atomic.AtomicIntegerArray SUBSCRIPTION=
        new java.util.concurrent.atomic.AtomicIntegerArray(new int[]{-1,-1});
    String ambr,bands;
    long ambrMs,bandsMs;
    /** Since 2.29, see RrcTree.ulPorts; 0 in older files. */
    int ulPorts;
    /** Since 3.28, UeCapability.pack(); null in older files. */
    String caps;
    long capsMs;

    /** Of the phone, so any card tells it; two differing messages leave the larger one. */
    static int ulPorts() {
        int n=0;
        for(UeProfile p:SAVED.values())n=Math.max(n,p.ulPorts);
        return n;
    }

    static synchronized boolean keepUl(int slot,int ports) {
        int sub=SUBSCRIPTION.get(slot);
        if(sub<0||ports<=0)return false;
        UeProfile old=SAVED.get(sub);
        if(old!=null&&old.ulPorts==ports)return false;
        UeProfile p=copy(old);
        p.ulPorts=ports;SAVED.put(sub,p);
        return true;
    }

    private static UeProfile copy(UeProfile old) {
        UeProfile p=new UeProfile();
        if(old!=null) { p.ambr=old.ambr;p.ambrMs=old.ambrMs;p.bands=old.bands;p.bandsMs=old.bandsMs;p.ulPorts=old.ulPorts;p.caps=old.caps;p.capsMs=old.capsMs; }
        return p;
    }

    static synchronized boolean keepCaps(int slot,String caps,long ms) {
        int sub=SUBSCRIPTION.get(slot);
        if(sub<0||caps==null)return false;
        UeProfile p=copy(SAVED.get(sub));
        if(caps.equals(p.caps)&&ms-p.capsMs<86400000L)return false;
        p.caps=caps;p.capsMs=ms;SAVED.put(sub,p);
        return true;
    }

    static UeProfile saved(int slot) {
        int sub=SUBSCRIPTION.get(slot);
        return sub<0?null:SAVED.get(sub);
    }

    /** null keeps the earlier value. true when something new was stored. */
    static synchronized boolean keep(int slot,String ambr,long ambrMs,String bands,long bandsMs) {
        int sub=SUBSCRIPTION.get(slot);
        if(sub<0||ambr==null&&bands==null)return false;
        UeProfile p=copy(SAVED.get(sub));
        boolean changed=false;
        if(ambr!=null&&ambrMs>p.ambrMs) { p.ambr=ambr;p.ambrMs=ambrMs;changed=true; }
        if(bands!=null&&bandsMs>p.bandsMs) { p.bands=bands;p.bandsMs=bandsMs;changed=true; }
        if(changed)SAVED.put(sub,p);
        return changed;
    }
}
