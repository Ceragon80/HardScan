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

    static UeProfile saved(int slot) {
        int sub=SUBSCRIPTION.get(slot);
        return sub<0?null:SAVED.get(sub);
    }

    /** null keeps the earlier value. true when something new was stored. */
    static synchronized boolean keep(int slot,String ambr,long ambrMs,String bands,long bandsMs) {
        int sub=SUBSCRIPTION.get(slot);
        if(sub<0||ambr==null&&bands==null)return false;
        UeProfile old=SAVED.get(sub),p=new UeProfile();
        if(old!=null) { p.ambr=old.ambr;p.ambrMs=old.ambrMs;p.bands=old.bands;p.bandsMs=old.bandsMs; }
        boolean changed=false;
        if(ambr!=null&&ambrMs>p.ambrMs) { p.ambr=ambr;p.ambrMs=ambrMs;changed=true; }
        if(bands!=null&&bandsMs>p.bandsMs) { p.bands=bands;p.bandsMs=bandsMs;changed=true; }
        if(changed)SAVED.put(sub,p);
        return changed;
    }
}
