package dev.hardscan.radio;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.net.TrafficStats;
import android.os.Build;
import android.telephony.*;
import java.util.List;

/**
 * The graphic screen's values from Android alone (no root): per SIM the registered cell and its signal, LTE carriers
 * from the cell bandwidths, timing advance, and the mobile throughput of the data SIM from the traffic counters.
 * The SIM's own cell comes from its registration (ServiceState), its signal from its SignalStrength; neighbours only
 * while one SIM is active, because getAllCellInfo of one SIM can list the cells of both. Read on the UI thread once a second.
 */
final class AndroidRadio {
    private final Context context;
    private final TelephonyManager telephony;
    private final SubscriptionManager subscriptions;
    private long prevMs = -1, prevRx, prevTx;
    private double dl = -1, ul = -1;
    int dataSlot = -1;
    /** TelephonyDisplayInfo override per subscription (the "4G+" / "5G" icon): 1 LTE CA, 2 LTE Advanced Pro, 3 NR NSA, 5 NR Advanced. */
    private final java.util.Map<Integer, Integer> override = new java.util.concurrent.ConcurrentHashMap<>();
    private final java.util.Map<Integer, Object> listeners = new java.util.HashMap<>();
    /** Fresh CellInfo per subscription from requestCellInfoUpdate: getAllCellInfo alone returns a cache that can stay old. */
    private static final java.util.Map<Integer, List<CellInfo>> fresh = new java.util.concurrent.ConcurrentHashMap<>();
    private final RadioState.Sim[] lastTa = new RadioState.Sim[2];
    private final int[] taSub = {-1, -1};
    private final java.util.Map<Integer, Long> asked = new java.util.HashMap<>();

    AndroidRadio(Context c) {
        context = c;
        telephony = c.getSystemService(TelephonyManager.class);
        subscriptions = c.getSystemService(SubscriptionManager.class);
    }

    RadioState.Sim[] read(long nowMs) {
        startGps();
        RadioState.Sim[] out = {new RadioState.Sim(), new RadioState.Sim()};
        out[0].slot = 0;
        out[1].slot = 1;
        traffic(nowMs);
        if (telephony == null || subscriptions == null) return out;
        if (context.checkSelfPermission(Manifest.permission.READ_PHONE_STATE) != PackageManager.PERMISSION_GRANTED
            || context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) return out;
        List<SubscriptionInfo> subs;
        try { subs = subscriptions.getActiveSubscriptionInfoList(); } catch (RuntimeException e) { return out; }
        if (subs == null) return out;
        int dataSub = SubscriptionManager.getDefaultDataSubscriptionId();
        dataSlot = -1;
        int[] cards = {-1, -1};
        for (SubscriptionInfo info : subs) if (info.getSimSlotIndex() >= 0 && info.getSimSlotIndex() < 2) cards[info.getSimSlotIndex()] = info.getSubscriptionId();
        for (int i = 0; i < 2; i++) UeProfile.SUBSCRIPTION.set(i, cards[i]);
        for (SubscriptionInfo info : subs) {
            int slot = info.getSimSlotIndex();
            if (slot < 0 || slot > 1) continue;
            RadioState.Sim m = out[slot];
            m.android = true;
            if (info.getSubscriptionId() == dataSub) { m.data = true; dataSlot = slot; }
            try {
                TelephonyManager tm = telephony.createForSubscriptionId(info.getSubscriptionId());
                listen(info.getSubscriptionId(), tm);
                refresh(info.getSubscriptionId(), tm, nowMs);
                fill(m, tm, subs.size() == 1, fresh.get(info.getSubscriptionId()), nowMs);
                if (!m.empty()) m.rrc = connection(tm, m.data, onWifi());
                if (!m.empty()) service(m, tm);
                Integer o = override.get(info.getSubscriptionId());
                if (o != null && !m.empty()) m.icon = o == 1 ? "4G+" : o == 2 ? "4G+ Pro" : o == 3 ? "5G NSA" : o == 4 ? "5G+" : o == 5 ? "5G A" : null;
            } catch (RuntimeException e) {
                // a SIM going away or a permission change: leave this SIM empty
            }
            holdTa(m, info.getSubscriptionId(), nowMs);
            if (m.data && !m.empty()) { m.dlMbps = dl; m.ulMbps = ul; }
            if (!m.lte() && m.plmn == null && info.getCarrierName() != null && !m.empty()) m.plmn = info.getCarrierName().toString();
        }
        dataAddresses(out, cards);
        for (int slot = 0; slot < out.length; slot++)
            if (!out[slot].lte()) { lastTa[slot] = null; taSub[slot] = -1; }
        // A neighbour that is the other SIM's serving cell is not this SIM's neighbour.
        for (int s = 0; s < 2; s++) {
            RadioState.Sim o = out[1 - s];
            if (o.earfcn == RadioState.NONE) continue;
            String own = o.earfcn + "/" + o.pci;
            java.util.Iterator<RadioState.Neighbour> it = out[s].neighbours.iterator();
            while (it.hasNext()) if (own.equals(it.next().label)) it.remove();
        }
        return out;
    }

    /** Follows the display info of a subscription (needs READ_PHONE_STATE); the first value arrives at once. */
    private void listen(int sub, TelephonyManager tm) {
        if (listeners.containsKey(sub)) return;
        try {
            if (Build.VERSION.SDK_INT >= 31) {
                Object cb = new DisplayCallback(sub);
                tm.registerTelephonyCallback(context.getMainExecutor(), (TelephonyCallback) cb);
                listeners.put(sub, new Object[]{tm, cb});
            } else {
                PhoneStateListener l = new PhoneStateListener(context.getMainExecutor()) {
                    @Override public void onDisplayInfoChanged(TelephonyDisplayInfo d) { override.put(sub, d.getOverrideNetworkType()); }
                };
                tm.listen(l, PhoneStateListener.LISTEN_DISPLAY_INFO_CHANGED);
                listeners.put(sub, new Object[]{tm, l});
            }
        } catch (RuntimeException e) {
            listeners.put(sub, null);
        }
    }

    private final class DisplayCallback extends TelephonyCallback implements TelephonyCallback.DisplayInfoListener {
        private final int sub;
        DisplayCallback(int sub) { this.sub = sub; }
        @Override public void onDisplayInfoChanged(TelephonyDisplayInfo d) { override.put(sub, d.getOverrideNetworkType()); }
    }

    void release() {
        if (gpsOn) {
            try { context.getSystemService(android.location.LocationManager.class).removeUpdates(gps); } catch (RuntimeException e) { /* gone */ }
            gpsOn = false;
        }
        for (Object o : listeners.values()) {
            if (!(o instanceof Object[])) continue;
            Object[] p = (Object[]) o;
            try {
                if (Build.VERSION.SDK_INT >= 31 && p[1] instanceof TelephonyCallback) ((TelephonyManager) p[0]).unregisterTelephonyCallback((TelephonyCallback) p[1]);
                else if (p[1] instanceof PhoneStateListener) ((TelephonyManager) p[0]).listen((PhoneStateListener) p[1], PhoneStateListener.LISTEN_NONE);
            } catch (RuntimeException e) {
                // already gone
            }
        }
        listeners.clear();
    }

    private void traffic(long nowMs) {
        long rx = TrafficStats.getMobileRxBytes(), tx = TrafficStats.getMobileTxBytes();
        if (rx < 0 || tx < 0) { dl = ul = -1; return; }
        if (prevMs >= 0 && nowMs - prevMs < 500) return;   // too short an interval for a rate: keep the last one
        if (prevMs >= 0 && rx >= prevRx && tx >= prevTx) {
            double s = (nowMs - prevMs) / 1000.0;
            dl = (rx - prevRx) * 8 / 1e6 / s;
            ul = (tx - prevTx) * 8 / 1e6 / s;
            // counter jumps (VPN or interface changes) give impossible rates: drop them
            if (dl > 500 || ul > 500) dl = ul = -1;   // 1.63: a 900 Mbit/s spike on Wi-Fi (video); LTE here peaks far lower
        }
        prevMs = nowMs;
        prevRx = rx;
        prevTx = tx;
    }

    /** Asks the modem for new cell measurements every 2 s (API 29+); the answer replaces the cached list. */
    private void refresh(int sub, TelephonyManager tm, long nowMs) {
        if (Build.VERSION.SDK_INT < 29) return;
        Long t = asked.get(sub);
        if (t != null && nowMs - t < 2000 && nowMs >= t) return;
        asked.put(sub, nowMs);
        try {
            tm.requestCellInfoUpdate(context.getMainExecutor(), new TelephonyManager.CellInfoCallback() {
                @Override public void onCellInfo(List<CellInfo> l) { if (l != null) fresh.put(sub, l); }
            });
        } catch (RuntimeException e) {
            // no permission or the SIM went away: keep the cached list
        }
    }

    private void holdTa(RadioState.Sim s, int sub, long now) {
        RadioState.Sim old = lastTa[s.slot];
        if (taSub[s.slot] != sub || !sameTaCell(s, old)) lastTa[s.slot] = old = null;
        if (s.ta != null && s.taAt > 0 && s.taAt <= now && now - s.taAt <= 10000) {
            lastTa[s.slot] = s;
            taSub[s.slot] = sub;
        } else if (old != null) {
            s.ta = null;
            s.lastTa = old.ta;
            s.lastTaAt = old.taAt;
        } else if (s.ta != null && s.taAt > 0 && s.taAt <= now) {
            s.lastTa = s.ta;
            s.lastTaAt = s.taAt;
            s.ta = null;
        }
    }

    static boolean sameTaCell(RadioState.Sim a, RadioState.Sim b) {
        return b != null && a.slot == b.slot && a.lte() && b.lte() && a.eci > 0 && a.eci == b.eci
            && a.tac > 0 && a.tac == b.tac && a.earfcn != RadioState.NONE && a.earfcn == b.earfcn
            && a.pci >= 0 && a.pci == b.pci && a.networkCode != null && a.networkCode.equals(b.networkCode);
    }

    private static String lteTa(int ta) {
        return ta >= 0 && ta < 1282 ? String.format(java.util.Locale.ROOT, "%d ≈ %.0f м", ta, ta * AndroidLteTa.METERS_PER_UNIT) : null;
    }

    /** This callback belongs to one subscription. A unique full registration match is required for TA;
        a non-primary marker never authorizes identity to cross into the modem view. */
    static void takeCellInfoTa(RadioState.Sim m, List<CellInfo> latest, long now) {
        if (latest == null || m.networkCode == null || m.eci <= 0 || m.tac <= 0
                || m.earfcn < 0 || m.pci < 0 || m.pci > 503) return;
        CellInfoLte match = null;
        for (CellInfo item : latest) {
            if (!(item instanceof CellInfoLte) || !item.isRegistered()) continue;
            int status = item.getCellConnectionStatus();
            if (status != CellInfo.CONNECTION_PRIMARY_SERVING && status != CellInfo.CONNECTION_NONE) continue;
            CellInfoLte row = (CellInfoLte)item;
            CellIdentityLte x = row.getCellIdentity();
            if (x.getCi() != m.eci || x.getTac() != m.tac || x.getPci() != m.pci || x.getEarfcn() != m.earfcn
                    || !m.networkCode.equals(x.getMccString() + " " + x.getMncString())) continue;
            if (match != null) return;
            match = row;
        }
        if (match == null) return;
        long at = match.getTimestampMillis();
        if (at <= 0 || at > now) return;
        String ta = lteTa(match.getCellSignalStrength().getTimingAdvance());
        if (ta != null && (m.ta == null || m.taAt > now || at > m.taAt)) {
            m.ta = ta;
            m.taAt = at;
        }
    }

    private static void fill(RadioState.Sim m, TelephonyManager tm, boolean single, List<CellInfo> latest, long now) {
        ServiceState ss = Build.VERSION.SDK_INT >= 33 ? tm.getServiceState(2) : tm.getServiceState();
        CellIdentity ps = null, cs = null;
        if (ss != null) for (NetworkRegistrationInfo n : ss.getNetworkRegistrationInfoList()) {
            if (n.getTransportType() != AccessNetworkConstants.TRANSPORT_TYPE_WWAN || n.getCellIdentity() == null) continue;
            if (n.getCellIdentity() instanceof CellIdentityLte && !n.isRegistered()) continue;
            if (n.getDomain() == NetworkRegistrationInfo.DOMAIN_PS || n.getDomain() == 3) { if (ps == null) ps = n.getCellIdentity(); }
            else if (n.getDomain() == NetworkRegistrationInfo.DOMAIN_CS && cs == null) cs = n.getCellIdentity();
        }
        // In a CSFB call the SIM is on GSM for voice while PS may still name the LTE cell.
        CellIdentity id = cs instanceof CellIdentityGsm && (ps == null || tm.getCallState() != TelephonyManager.CALL_STATE_IDLE) ? cs : ps != null ? ps : cs;
        if (id == null) return;
        List<CellInfo> all = latest != null ? latest : tm.getAllCellInfo();
        CellInfo own = match(all, id);
        SignalStrength sig = tm.getSignalStrength();
        if (id instanceof CellIdentityLte) {
            CellIdentityLte c = (CellIdentityLte) id;
            m.tech = "LTE";
            int[] bands = c.getBands();
            if (bands != null && bands.length > 0) m.band = bands[0];
            if (ok(c.getEarfcn())) m.earfcn = c.getEarfcn();
            if (ok(c.getPci())) m.pci = c.getPci();
            if (ok(c.getBandwidth()) && c.getBandwidth() > 0) m.bwMHz = c.getBandwidth() / 1000.0;
            if ((c.getMccString() + c.getMncString()).equals(tm.getNetworkOperator()))
                RadioState.network(m, c.getMccString(), c.getMncString());
            if (c.getCi() > 0 && c.getCi() < 0x10000000) m.eci = c.getCi();
            if (c.getTac() > 0 && c.getTac() < 65535) m.tac = c.getTac();
            // A primary cell of the list that is the one of this subscription's own WWAN registration in every number.
            if (latest != null && id == ps && m.networkCode != null && m.eci > 0 && m.tac > 0) {
                for (CellInfo item : latest) {
                    if (!(item instanceof CellInfoLte) || !item.isRegistered()
                            || item.getCellConnectionStatus() != CellInfo.CONNECTION_PRIMARY_SERVING) continue;
                    CellIdentityLte x = ((CellInfoLte)item).getCellIdentity();
                    if (x.getCi() != m.eci || x.getTac() != m.tac || x.getPci() != m.pci || x.getEarfcn() != m.earfcn
                            || !m.networkCode.equals(x.getMccString() + " " + x.getMncString())) continue; // PCell of the other SIM
                    m.pcellMs = Math.max(m.pcellMs, item.getTimestampMillis());
                }
            }
            // Shared CellInfo can match both subscriptions on the same sector.
            CellSignalStrengthLte s = single && own instanceof CellInfoLte
                    && Math.abs(android.os.SystemClock.elapsedRealtime() - own.getTimestampMillis()) <= 10000 ? ((CellInfoLte) own).getCellSignalStrength() : first(sig, CellSignalStrengthLte.class);
            if (s != null) {
                if (ok(s.getRsrp())) m.rsrp = s.getRsrp();
                if (ok(s.getRsrq())) m.rsrq = s.getRsrq();
                if (ok(s.getRssnr())) m.sinr = s.getRssnr();
                if (ok(s.getRssi())) m.rssi = s.getRssi();
                if (ok(s.getCqi())) m.cqi = s.getCqi();
                m.ta = lteTa(s.getTimingAdvance());
                if (m.ta != null) m.taAt = single && own instanceof CellInfoLte
                    && s == ((CellInfoLte) own).getCellSignalStrength() ? own.getTimestampMillis()
                    : sig == null ? 0 : sig.getTimestampMillis();
            }
            if (id == ps) takeCellInfoTa(m, latest, now);
            CellSignalStrengthNr nr = first(sig, CellSignalStrengthNr.class);
            leg(m, all, single, nr);
            if (nr != null && ok(nr.getSsRsrp())) m.extra = "5G NR SS-RSRP " + nr.getSsRsrp() + (ok(nr.getSsSinr()) ? " · SINR " + nr.getSsSinr() : "");
            carriers(m, ss);
            neighboursLte(m, all, single, c);
        } else if (id instanceof CellIdentityNr) {
            CellIdentityNr c = (CellIdentityNr) id;
            m.tech = "NR";
            int[] bands = c.getBands();
            if (bands != null && bands.length > 0) m.band = bands[0];
            if (ok(c.getNrarfcn())) m.earfcn = c.getNrarfcn();
            if (ok(c.getPci())) m.pci = c.getPci();
            m.plmn = plmn(c.getMccString(), c.getMncString());
            if (c.getNci() != Long.MAX_VALUE && ok(c.getTac())) m.cell = "NCI " + c.getNci() + " · TAC " + c.getTac();
            m.nr = nrCell(c, own instanceof CellInfoNr ? (CellSignalStrengthNr) ((CellInfoNr) own).getCellSignalStrength() : first(sig, CellSignalStrengthNr.class));
            m.nr.sa = true;
            if (single) neighboursNr(m.nr, all);
            CellSignalStrengthNr s = own instanceof CellInfoNr ? (CellSignalStrengthNr) ((CellInfoNr) own).getCellSignalStrength() : first(sig, CellSignalStrengthNr.class);
            if (s != null) {
                if (ok(s.getSsRsrp())) m.rsrp = s.getSsRsrp();
                if (ok(s.getSsRsrq())) m.rsrq = s.getSsRsrq();
                if (ok(s.getSsSinr())) m.sinr = s.getSsSinr();
            }
        } else if (id instanceof CellIdentityWcdma) {
            CellIdentityWcdma c = (CellIdentityWcdma) id;
            m.tech = "3G";
            if (ok(c.getUarfcn())) m.earfcn = c.getUarfcn();
            if (ok(c.getPsc())) m.pci = c.getPsc();
            m.plmn = plmn(c.getMccString(), c.getMncString());
            if (ok(c.getLac()) && ok(c.getCid())) m.cell = "LAC " + c.getLac() + " · CID " + c.getCid();
            CellSignalStrengthWcdma s = own instanceof CellInfoWcdma ? ((CellInfoWcdma) own).getCellSignalStrength() : first(sig, CellSignalStrengthWcdma.class);
            if (s != null) {
                if (ok(s.getDbm()) && s.getDbm() < 0) m.rsrp = s.getDbm();
                if (ok(s.getEcNo())) m.rsrq = s.getEcNo();
            }
        } else if (id instanceof CellIdentityGsm) {
            CellIdentityGsm c = (CellIdentityGsm) id;
            m.tech = "2G";
            if (ok(c.getArfcn())) m.earfcn = c.getArfcn();
            if (ok(c.getBsic())) m.pci = c.getBsic();
            m.plmn = plmn(c.getMccString(), c.getMncString());
            if (ok(c.getLac()) && ok(c.getCid())) m.cell = "LAC " + c.getLac() + " · CID " + c.getCid();
            CellSignalStrengthGsm s = own instanceof CellInfoGsm ? ((CellInfoGsm) own).getCellSignalStrength() : first(sig, CellSignalStrengthGsm.class);
            if (s != null) {
                if (ok(s.getDbm()) && s.getDbm() < 0) m.rxlev = s.getDbm();
                if (ok(s.getBitErrorRate()) && s.getBitErrorRate() >= 0 && s.getBitErrorRate() <= 7) m.rxqual = s.getBitErrorRate();
                if (ok(s.getTimingAdvance()) && s.getTimingAdvance() >= 0 && s.getTimingAdvance() < 64) m.ta = String.valueOf(s.getTimingAdvance());
            }
            neighboursGsm(m, all, single, c);
        }
    }

    /** The 5G leg next to an LTE anchor. Its cell is named only when the list can be of one SIM alone. */
    private static void leg(RadioState.Sim m, List<CellInfo> all, boolean single, CellSignalStrengthNr level) {
        CellInfoNr own = null;
        if (all != null && single) for (CellInfo i : all)
            if (i instanceof CellInfoNr && (i.isRegistered() || i.getCellConnectionStatus() == CellInfo.CONNECTION_SECONDARY_SERVING)) {
                if (own != null) { own = null; break; }
                own = (CellInfoNr) i;
            }
        if (own == null && (level == null || !ok(level.getSsRsrp()))) return;
        m.nr = nrCell(own == null ? null : (CellIdentityNr) own.getCellIdentity(), level != null && ok(level.getSsRsrp()) || own == null ? level : (CellSignalStrengthNr) own.getCellSignalStrength());
        if (single) neighboursNr(m.nr, all);
    }

    private static RadioState.NrCell nrCell(CellIdentityNr c, CellSignalStrengthNr s) {
        RadioState.NrCell x = new RadioState.NrCell();
        if (c != null) {
            int[] bands = Build.VERSION.SDK_INT >= 30 ? c.getBands() : null;
            if (bands != null && bands.length > 0) x.band = bands[0];
            if (ok(c.getNrarfcn())) x.arfcn = c.getNrarfcn();
            if (ok(c.getPci())) x.pci = c.getPci();
            if (ok(c.getTac())) x.tac = c.getTac();
            if (c.getNci() != Long.MAX_VALUE && c.getNci() >= 0) x.nci = c.getNci();
            if (c.getMccString() != null && c.getMncString() != null) x.networkCode = c.getMccString() + " " + c.getMncString();
        }
        if (s != null) {
            int[] ss = {s.getSsRsrp(), s.getSsRsrq(), s.getSsSinr()}, csi = {s.getCsiRsrp(), s.getCsiRsrq(), s.getCsiSinr()};
            for (int i = 0; i < 3; i++) { if (ok(ss[i])) x.ss[i] = ss[i]; if (ok(csi[i])) x.csi[i] = csi[i]; }
        }
        return x;
    }

    private static void neighboursNr(RadioState.NrCell own, List<CellInfo> all) {
        if (all == null) return;
        for (CellInfo i : all) {
            if (!(i instanceof CellInfoNr) || i.isRegistered()) continue;
            RadioState.NrCell x = nrCell((CellIdentityNr) ((CellInfoNr) i).getCellIdentity(), (CellSignalStrengthNr) ((CellInfoNr) i).getCellSignalStrength());
            if (x.pci == RadioState.NONE || x.pci == own.pci && x.arfcn == own.arfcn) continue;
            NrScan.Measured n = new NrScan.Measured();
            n.pci = x.pci; n.arfcn = x.arfcn;
            if (x.ss[0] != RadioState.NONE) n.rsrp = x.ss[0];
            if (x.ss[1] != RadioState.NONE) n.rsrq = x.ss[1];
            if (x.ss[2] != RadioState.NONE) n.sinr = x.ss[2];
            own.neighbours.add(n);
        }
        own.neighbours.sort((a, b) -> Double.compare(Double.isNaN(b.rsrp) ? -999 : b.rsrp, Double.isNaN(a.rsrp) ? -999 : a.rsrp));
    }

    /** LTE carriers from the cell bandwidths of the registration: PCell first (levels are not given by Android). */
    private static void carriers(RadioState.Sim m, ServiceState ss) {
        if (ss == null) return;
        int[] bw = ss.getCellBandwidths();
        if (bw == null || bw.length < 2) return;
        for (int width : bw) if (width <= 0 || width > 20000) return;
        for (int i = 0; i < bw.length; i++) {
            RadioState.Carrier k = new RadioState.Carrier();
            k.label = (i == 0 ? "PCell" : "SCell" + i) + " · " + (bw[i] % 1000 == 0 ? String.valueOf(bw[i] / 1000) : String.valueOf(bw[i] / 1000.0)) + " МГц";
            k.active = true;
            k.androidOnly = true;
            k.bwMHz = bw[i] / 1000.0;
            m.carriers.add(k);
        }
    }

    /**
     * Connection state of the SIM from Android: a call (CS), else for the data SIM the data connection and its activity
     * (dormant ≈ RRC idle, in/out ≈ connected with traffic).
     */
    /** Service state other than in service, roaming and distinct home/registered codes. */
    private static void service(RadioState.Sim m, TelephonyManager tm) {
        ServiceState ss = Build.VERSION.SDK_INT >= 33 ? tm.getServiceState(2) : tm.getServiceState();
        if (ss == null) return;
        int st = ss.getState();
        if (st == ServiceState.STATE_OUT_OF_SERVICE) m.service = "нет сети";
        else if (st == ServiceState.STATE_EMERGENCY_ONLY) m.service = "только экстренные";
        else if (st == ServiceState.STATE_POWER_OFF) m.service = "радио выкл.";
        if (ss.getRoaming()) m.roam = "роуминг";
        if (st == ServiceState.STATE_IN_SERVICE)
            m.homeNetwork = differentNetwork(tm.getSimOperator(), tm.getNetworkOperator());
    }

    static String differentNetwork(String home, String network) {
        if (home == null || network == null || home.equals(network)
                || !home.matches("[0-9]{5,6}") || !network.matches("[0-9]{5,6}")
                || home.startsWith("000") || network.startsWith("000")) return null;
        return "SIM " + home.substring(0,3) + " " + home.substring(3)
            + " · сеть " + network.substring(0,3) + " " + network.substring(3);
    }

    /** GPS line for the screen while a fix is fresh (Android location, shown only, not logged here). */
    String gpsLine(long nowMs) {
        android.location.Location l = fix;
        if (l == null) return gpsOn ? "GPS: ждём координаты" : null;
        long age = (android.os.SystemClock.elapsedRealtimeNanos() - l.getElapsedRealtimeNanos()) / 1000000;
        if (age > 15000) return "GPS: нет свежих координат";
        return String.format(java.util.Locale.ROOT, "GPS %.5f°, %.5f° · ±%.0f м · %.0f км/ч", l.getLatitude(), l.getLongitude(),
            l.getAccuracy(), l.hasSpeed() ? l.getSpeed() * 3.6 : 0.0);
    }

    /** The last place for the map; may be old. */
    android.location.Location place() { return fix; }

    private volatile android.location.Location fix;
    private boolean gpsOn;
    private final android.location.LocationListener gps = l -> {
        // a network fix only while GPS is silent
        android.location.Location f = fix;
        if (!android.location.LocationManager.GPS_PROVIDER.equals(l.getProvider()) && f != null
            && android.location.LocationManager.GPS_PROVIDER.equals(f.getProvider())
            && l.getElapsedRealtimeNanos() - f.getElapsedRealtimeNanos() < 5_000_000_000L) return;
        fix = l;
    };

    private void startGps() {
        if (gpsOn || context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) return;
        try {
            android.location.LocationManager lm = context.getSystemService(android.location.LocationManager.class);
            if (lm == null) return;
            for (String p : new String[]{android.location.LocationManager.GPS_PROVIDER, android.location.LocationManager.NETWORK_PROVIDER})
                if (lm.getAllProviders().contains(p)) { lm.requestLocationUpdates(p, 1000, 0, gps, android.os.Looper.getMainLooper()); gpsOn = true; }
        } catch (RuntimeException e) {
            // no location service: no GPS line
        }
    }

    /** Addresses of the mobile internet connection per SIM, also under a VPN. */
    private void dataAddresses(RadioState.Sim[] out, int[] cards) {
        try {
            android.net.ConnectivityManager cm = context.getSystemService(android.net.ConnectivityManager.class);
            if (cm == null) return;
            for (android.net.Network n : cm.getAllNetworks()) {
                android.net.NetworkCapabilities c = cm.getNetworkCapabilities(n);
                if (c == null || !c.hasTransport(android.net.NetworkCapabilities.TRANSPORT_CELLULAR) || c.hasTransport(android.net.NetworkCapabilities.TRANSPORT_VPN)
                        || !c.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)) continue;
                int slot = -1;
                if (c.getNetworkSpecifier() instanceof android.net.TelephonyNetworkSpecifier) {
                    int sub = ((android.net.TelephonyNetworkSpecifier) c.getNetworkSpecifier()).getSubscriptionId();
                    for (int i = 0; i < 2; i++) if (cards[i] == sub) slot = i;
                }
                android.net.LinkProperties l = cm.getLinkProperties(n);
                if (slot < 0 || l == null) continue;
                StringBuilder s = new StringBuilder();
                for (android.net.LinkAddress a : l.getLinkAddresses())
                    if (!a.getAddress().isLinkLocalAddress()) s.append(s.length() == 0 ? "" : " · ").append(a.getAddress().getHostAddress());
                if (s.length() > 0) out[slot].dataIp = s.toString();
            }
        } catch (RuntimeException e) {
            // no address then
        }
    }

    /** True when Android sends data over Wi-Fi (the mobile data connection is then down and the modem idle). */
    private boolean onWifi() {
        try {
            android.net.ConnectivityManager cm = context.getSystemService(android.net.ConnectivityManager.class);
            android.net.NetworkCapabilities c = cm == null ? null : cm.getNetworkCapabilities(cm.getActiveNetwork());
            return c != null && c.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI);
        } catch (RuntimeException e) {
            return false;
        }
    }

    private static String connection(TelephonyManager tm, boolean data, boolean wifi) {
        int call;
        try { call = tm.getCallStateForSubscription(); } catch (RuntimeException | NoSuchMethodError e) { call = tm.getCallState(); }
        if (call == TelephonyManager.CALL_STATE_OFFHOOK) return "звонок";
        if (call == TelephonyManager.CALL_STATE_RINGING) return "входящий вызов";
        if (!data) return "ожидание";
        if (tm.getDataState() != TelephonyManager.DATA_CONNECTED && wifi) return "ожидание · данные через Wi-Fi";
        if (tm.getDataState() != TelephonyManager.DATA_CONNECTED) return tm.getDataState() == TelephonyManager.DATA_CONNECTING ? "подключение данных" : "данные выкл.";
        int a = tm.getDataActivity();
        return a == TelephonyManager.DATA_ACTIVITY_DORMANT ? "ожидание" : a == TelephonyManager.DATA_ACTIVITY_NONE ? "данные" : "передача данных";
    }

    /** True when a neighbour belongs to this SIM: getAllCellInfo of one SIM may list both SIMs' cells. */
    private static boolean mine(CellIdentity n, String mcc, String mnc, boolean sameChannel, boolean single) {
        if (single) return true;
        String a = n instanceof CellIdentityLte ? ((CellIdentityLte) n).getMccString() : n instanceof CellIdentityGsm ? ((CellIdentityGsm) n).getMccString() : null;
        String b = n instanceof CellIdentityLte ? ((CellIdentityLte) n).getMncString() : n instanceof CellIdentityGsm ? ((CellIdentityGsm) n).getMncString() : null;
        if (a != null && b != null && mcc != null && mnc != null) return a.equals(mcc) && b.equals(mnc);
        // Neighbours rarely carry a network code (video 1.60: G-MoN lists 9 of them, LAC 65535, no PLMN). On this phone the
        // per-SIM list holds that SIM's cells, so keep them; the other SIM's own cell is dropped in read().
        return true;
    }

    private static void neighboursGsm(RadioState.Sim m, List<CellInfo> all, boolean single, CellIdentityGsm own) {
        if (all == null) return;
        java.util.List<CellInfoGsm> l = new java.util.ArrayList<>();
        for (CellInfo c : all) {
            if (!(c instanceof CellInfoGsm) || c.isRegistered()) continue;
            CellInfoGsm g = (CellInfoGsm) c;
            int dbm = g.getCellSignalStrength().getDbm();
            if (!ok(dbm) || dbm >= 0) continue;
            if (!mine(g.getCellIdentity(), own.getMccString(), own.getMncString(), false, single)) continue;
            l.add(g);
        }
        java.util.Collections.sort(l, (a, b) -> b.getCellSignalStrength().getDbm() - a.getCellSignalStrength().getDbm());
        for (int i = 0; i < Math.min(8, l.size()); i++) {
            CellIdentityGsm c = l.get(i).getCellIdentity();
            RadioState.Neighbour n = new RadioState.Neighbour();
            n.label = (ok(c.getArfcn()) ? String.valueOf(c.getArfcn()) : "?") + "/" + (ok(c.getBsic()) ? String.valueOf(c.getBsic()) : "?");
            n.level = l.get(i).getCellSignalStrength().getDbm();
            m.neighbours.add(n);
        }
    }

    private static void neighboursLte(RadioState.Sim m, List<CellInfo> all, boolean single, CellIdentityLte own) {
        if (all == null) return;
        java.util.List<CellInfoLte> l = new java.util.ArrayList<>();
        for (CellInfo c : all) {
            if (!(c instanceof CellInfoLte) || c.isRegistered() || !ok(((CellInfoLte) c).getCellSignalStrength().getRsrp())) continue;
            CellIdentityLte x = ((CellInfoLte) c).getCellIdentity();
            if (!mine(x, own.getMccString(), own.getMncString(), ok(x.getEarfcn()) && x.getEarfcn() == own.getEarfcn(), single)) continue;
            l.add((CellInfoLte) c);
        }
        java.util.Collections.sort(l, (a, b) -> b.getCellSignalStrength().getRsrp() - a.getCellSignalStrength().getRsrp());
        for (int i = 0; i < Math.min(10, l.size()); i++) {
            CellInfoLte c = l.get(i);
            RadioState.Neighbour n = new RadioState.Neighbour();
            n.label = (ok(c.getCellIdentity().getEarfcn()) ? c.getCellIdentity().getEarfcn() + "/" : "") + c.getCellIdentity().getPci();
            n.level = c.getCellSignalStrength().getRsrp();
            if (ok(c.getCellSignalStrength().getRsrq())) n.quality = c.getCellSignalStrength().getRsrq();
            m.neighbours.add(n);
        }
    }

    /** The registered CellInfo with the same identity as the SIM's registration, or null. */
    private static CellInfo match(List<CellInfo> all, CellIdentity id) {
        if (all == null) return null;
        for (CellInfo c : all) {
            if (!c.isRegistered()) continue;
            CellIdentity x = c.getCellIdentity();
            if (x instanceof CellIdentityLte && id instanceof CellIdentityLte) {
                CellIdentityLte a = (CellIdentityLte) x, b = (CellIdentityLte) id;
                if (a.getEarfcn() == b.getEarfcn() && a.getPci() == b.getPci()) return c;
            } else if (x instanceof CellIdentityGsm && id instanceof CellIdentityGsm) {
                CellIdentityGsm a = (CellIdentityGsm) x, b = (CellIdentityGsm) id;
                if (a.getArfcn() == b.getArfcn() && a.getBsic() == b.getBsic()) return c;
            } else if (x instanceof CellIdentityWcdma && id instanceof CellIdentityWcdma) {
                CellIdentityWcdma a = (CellIdentityWcdma) x, b = (CellIdentityWcdma) id;
                if (a.getUarfcn() == b.getUarfcn() && a.getPsc() == b.getPsc()) return c;
            } else if (x instanceof CellIdentityNr && id instanceof CellIdentityNr) {
                CellIdentityNr a = (CellIdentityNr) x, b = (CellIdentityNr) id;
                if (a.getNrarfcn() == b.getNrarfcn() && a.getPci() == b.getPci()) return c;
            }
        }
        return null;
    }

    private static <T extends CellSignalStrength> T first(SignalStrength s, Class<T> type) {
        if (s == null) return null;
        List<T> l = s.getCellSignalStrengths(type);
        return l == null || l.isEmpty() ? null : l.get(0);
    }

    private static String plmn(String mcc, String mnc) {
        if (mcc == null || mnc == null) return null;
        try { return RadioState.operator(Integer.parseInt(mcc), Integer.parseInt(mnc)); } catch (NumberFormatException e) { return null; }
    }

    private static boolean ok(int v) { return v != CellInfo.UNAVAILABLE && v != Integer.MAX_VALUE; }
}
