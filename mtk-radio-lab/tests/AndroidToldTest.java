package dev.hardscan.radio;

import java.util.List;

public final class AndroidToldTest {
    private static void check(boolean ok, String what) { if (!ok) throw new AssertionError(what); }
    private static String text(List<String[]> l) { StringBuilder b = new StringBuilder(); for (String[] r : l) b.append(r[0]).append(" = ").append(r[1]).append('\n'); return b.toString(); }
    private static String quality(int level, int ms, int in) {
        return "mCallQuality=CallQuality: {downlinkCallQualityLevel=" + level + " uplinkCallQualityLevel=5 callDuration=" + ms + " numRtpPacketsTransmitted=" + in + " numRtpPacketsReceived=" + in
            + " numRtpPacketsTransmittedLost=0 numRtpPacketsNotReceived=3 averageRelativeJitter=4 maxRelativeJitter=21 averageRoundTripTime=0 codecType=2 minPlayoutDelayMillis=40 maxPlayoutDelayMillis=80 numRtpSidPacketsReceived=9}";
    }
    public static void main(String[] a) {
        String none = "BarringServiceInfo {mBarringType=NONE, mIsConditionallyBarred=false, mConditionalBarringFactor=0, mConditionalBarringTimeSeconds=0}";
        String dump = "    Phone Id=0\n      mBarringInfo=BarringInfo {mCellIdentity=CellIdentityLte:{ mCi=1}, mBarringServiceInfos={0=" + none + ", 3=" + none + "}}\n"
            + "      mLinkCapacityEstimateList=[{mType=0, mDownlinkCapacityKbps=45600, mUplinkCapacityKbps=8250}, {mType=1, mDownlinkCapacityKbps=-1, mUplinkCapacityKbps=-1}]\n"
            + "      " + quality(0, 0, 0) + "\n"
            + "      mPreciseDataConnectionStates={Pair{1 ApnSetting}= state: CONNECTED, transport: WWAN, id: 1, netId: 101, network type: LTE, APN Setting: [ApnSetting] secret.apn, default | mms | ims, link properties: {LinkAddresses: [ 10.1.2.3/8 ]}, default QoS: EpsQos { qosClassId=9 downlink=Bandwidth { maxBitrateKbps=150000 guaranteedBitrateKbps=0} uplink=Bandwidth { maxBitrateKbps=50000 guaranteedBitrateKbps=0}}, fail cause: NONE(0x0), network validation status: success,"
            + " Pair{1 ApnSetting}= state: DISCONNECTED, transport: WWAN, id: 2, APN Setting: [ApnSetting] ims, ims, link properties: null, default QoS: null, fail cause: UNKNOWN_PDP_CONTEXT(0x2b), network validation status: unsupported}\n"
            + "    Phone Id=1\n      mBarringInfo=BarringInfo {mCellIdentity=null, mBarringServiceInfos={3=" + none + ", 4=BarringServiceInfo {mBarringType=CONDITIONAL, mIsConditionallyBarred=true, mConditionalBarringFactor=50, mConditionalBarringTimeSeconds=64}, 6=BarringServiceInfo {mBarringType=UNCONDITIONAL, mIsConditionallyBarred=false, mConditionalBarringFactor=0, mConditionalBarringTimeSeconds=0}}}\n"
            + "      mLinkCapacityEstimateList=[]\n      " + quality(1, 12000, 600) + "\n      mPreciseDataConnectionStates={}\n";
        AndroidTold.Told[] t = AndroidTold.parse(dump);
        check(text(t[0].network).equals("Запрет доступа = нет\nОценка канала DL/UL = 46 / 8.3 Мбит/с\nQoS · данные = QCI 9 · макс. 150/50 Мбит/с\nОтказ в подключении · IMS = UNKNOWN_PDP_CONTEXT (43)\n")
            || text(t[0].network).contains("46 / 8.2 "), text(t[0].network));
        check(!text(AndroidTold.parse(dump.replace("Kbps=45600", "Kbps=14").replace("Kbps=8250", "Kbps=15"))[0].network).contains("Оценка"), "an empty estimate");
        check(t[0].call.isEmpty(), "zeros are not an excellent call");
        check(text(t[1].network).equals("Запрет доступа = данные: отказ в 50 % попыток, пауза 64 с, сейчас действует; VoLTE: закрыт\n"), text(t[1].network));
        check(text(t[1].call).equals("Оценка DL / UL = хорошо / –\nRTP принято / потеряно = 600 / 3\nRTP передано / потеряно = 600 / 0\nДжиттер средний / макс. = 4 / 21 мс\nБуфер речи мин. / макс. = 40 / 80 мс\n"), text(t[1].call));
        check(AndroidTold.barring("BarringInfo {mCellIdentity=null, mBarringServiceInfos={}}") == null, "nothing told is not 'no barring'");
        check(AndroidTold.parse("")[0] == null, "empty");
        String raw = String.join("\n", AndroidTold.raw(dump, 0));
        check(raw.contains("qosClassId=9") && raw.contains("UNKNOWN_PDP_CONTEXT") && raw.contains("mDownlinkCapacityKbps=45600") && !raw.contains("secret") && !raw.contains("10.1.2.3") && !raw.contains("mCi") && !raw.contains("CONDITIONAL,"), raw);
        System.out.println("AndroidToldTest OK");
    }
}
