package dev.hardscan.radio;

import java.nio.ByteBuffer;
import android.telephony.CellInfo;
import android.telephony.CellInfoLte;
import android.telephony.CellIdentityLte;
import android.telephony.CellSignalStrengthLte;

public final class TimingAdvanceTest {
    private static void send(L1CellScan cells, ByteBuffer record, long at) {
        cells.icd.record(record.array(), record.capacity(), at);
    }

    private static ByteBuffer cc(int slot, int pci) {
        return CaCardTest.frame(0x415f, slot).putShort(76, (short)pci)
            .putInt(80, 1724).putShort(244, (short)-97);
    }

    private static ByteBuffer mac(int slot) {
        return CaCardTest.frame(IcdScan.TA_EVENT, slot).put(56, (byte)1).putInt(57, 32 << 14);
    }

    private static void expect(boolean ok, String label) {
        if (!ok) throw new AssertionError(label);
    }

    private static CellInfoLte androidLte(int connection, int eci, String mnc, int ta, long stampMs) {
        CellInfoLte row = new CellInfoLte();
        row.setRegistered(true);
        row.setCellConnectionStatus(connection);
        row.setTimeStamp(stampMs * 1_000_000L);
        row.setCellIdentity(new CellIdentityLte(eci, 202, 27, 1724, new int[] {3}, 15_000,
            "250", mnc, null, null, java.util.Collections.emptyList(), null));
        row.setCellSignalStrength(new CellSignalStrengthLte(-80, -95, -10, 7, 11, ta));
        return row;
    }

    private static void androidCallback() {
        RadioState.Sim m = new RadioState.Sim();
        m.tech = "LTE";
        m.eci = 321; m.tac = 27; m.earfcn = 1724; m.pci = 202; m.networkCode = "250 01";
        CellInfoLte none = androidLte(CellInfo.CONNECTION_NONE, 321, "01", 0, 1000);
        CellInfoLte foreign = androidLte(CellInfo.CONNECTION_PRIMARY_SERVING, 322, "01", 7, 1100);
        CellInfoLte otherNetwork = androidLte(CellInfo.CONNECTION_NONE, 321, "02", 7, 1100);
        CellInfoLte secondary = androidLte(CellInfo.CONNECTION_SECONDARY_SERVING, 321, "01", 7, 1100);
        CellInfoLte future = androidLte(CellInfo.CONNECTION_NONE, 321, "01", 7, 2000);
        CellInfoLte invalid = androidLte(CellInfo.CONNECTION_NONE, 321, "01", Integer.MAX_VALUE, 1100);
        CellInfoLte unregistered = androidLte(CellInfo.CONNECTION_NONE, 321, "01", 7, 1100);
        unregistered.setRegistered(false);
        AndroidRadio.takeCellInfoTa(m,java.util.List.of(foreign,otherNetwork,secondary,unregistered),1500);
        expect(m.ta == null, "never take another ECI/PLMN, secondary or unregistered TA");
        AndroidRadio.takeCellInfoTa(m,java.util.List.of(future),1500);
        expect(m.ta == null, "no TA from a future timestamp");
        AndroidRadio.takeCellInfoTa(m,java.util.List.of(invalid),1500);
        expect(m.ta == null, "no TA from UNAVAILABLE");
        AndroidRadio.takeCellInfoTa(m,java.util.List.of(none,none),1500);
        expect(m.ta == null, "do not choose between duplicate matching records");
        AndroidRadio.takeCellInfoTa(m,java.util.List.of(foreign,none),1500);
        expect(m.ta != null && m.ta.startsWith("0 ") && m.taAt == 1000 && m.pcellMs == 0,
            "registered zero from per-sub callback even with CONNECTION_NONE; no metadata bridge");
        m.ta = "12"; m.taAt = 1200;
        AndroidRadio.takeCellInfoTa(m,java.util.List.of(none),1500);
        expect("12".equals(m.ta) && m.taAt == 1200, "don't overwrite a newer subscribed TA");
    }

    public static void main(String[] args) throws java.io.IOException {
        androidCallback();
        for (int boundary = 0; boundary < 8; boundary++) {
            L1CellScan cells = new L1CellScan();
            send(cells, CaCardTest.frame(IcdScan.RRC_STATE, 0).put(57, (byte)3), 100);
            // RAR MSG2 valid + TA valid; absolute value 0 is a real observation.
            send(cells, CaCardTest.frame(IcdScan.RACH_INFO, 0).putInt(20, 40).put(56, (byte)1)
                .putInt(68, 1 | (1 << 19)), 110);
            send(cells, CaCardTest.frame(IcdScan.RRC_STATE, 0).put(57, (byte)4).put(58, (byte)0x20), 120);
            send(cells, cc(0, 202), 125);
            send(cells, cc(1, 21), 125);
            send(cells, mac(1), 129);
            RadioState.Snap zero = RadioState.update(cells, null, 0, 130);
            expect("≈ 0 (≈ 0 м)".equals(zero.sims[0].ta) && zero.sims[0].taAt == 110, "RAR zero");
            expect(zero.sims[1].ta == null, "relative MAC without anchor on other SIM");
            send(cells, mac(0), 140);
            if (boundary == 1) send(cells, CaCardTest.frame(IcdScan.HANDOVER, 0), 150);
            if (boundary == 2) send(cells, CaCardTest.frame(IcdScan.CELL, 0)
                .putInt(60, -1).putShort(88, (short)-1), 150);
            if (boundary == 3) send(cells, cc(0, 203), 150);
            if (boundary == 4) cells.icd.screenSince = 150;
            if (boundary == 5) send(cells, CaCardTest.frame(IcdScan.RRC_STATE, 0)
                .put(57, (byte)4).put(58, (byte)0x16), 150);
            if (boundary == 6) {
                send(cells, CaCardTest.frame(IcdScan.CELL, 0)
                    .putInt(60, 1724).putShort(88, (short)202).putInt(84, 555), 145);
                send(cells, CaCardTest.frame(IcdScan.CELL, 0)
                    .putInt(60, 1724).putShort(88, (short)202).putInt(84, 666), 150);
            }
            if (boundary == 7) send(cells, CaCardTest.frame(IcdScan.RRC_STATE, 0).put(57, (byte)2), 150);
            java.io.StringWriter before = new java.io.StringWriter();
            cells.icd.flush(before, "mtk.live");
            expect(before.toString().contains("\"taEstimate\":1"), "valid estimate in capture");
            if (boundary != 0) {
                send(cells, mac(0), 155);
                java.io.StringWriter after = new java.io.StringWriter();
                cells.icd.flush(after, "mtk.live");
                expect(after.toString().contains("\"taCommand\":32") && !after.toString().contains("\"taEstimate\""),
                       "relative command remains, old absolute estimate not exported");
                expect(cells.icd.timingAdvance(0, 156) == null, "developer display must not reuse expired anchor");
            }
            for (int at = 1000; at <= 20000; at += 1000) send(cells, cc(0, boundary == 3 ? 203 : 202), at);
            RadioState.Snap snap = RadioState.update(cells, null, 0, 20000);
            RadioState.Sim s = snap.sims[0];
            expect(s.ta == null, "stale TA must not masquerade as fresh from old anchor");
            expect(boundary == 0 ? "≈ 1 (≈ 78 м)".equals(s.lastTa) && s.lastTaAt == 140
                : s.lastTa == null, "TA context boundary " + boundary);
        }
        L1CellScan invalid = new L1CellScan();
        send(invalid, CaCardTest.frame(IcdScan.RACH_INFO, 0).putInt(20, 40).put(56, (byte)1)
            .putInt(68, 1 | (1 << 19) | (2047 << 20)), 110);
        send(invalid, cc(0, 202), 120);
        send(invalid, mac(0), 125);
        java.io.StringWriter after = new java.io.StringWriter();
        invalid.icd.flush(after, "mtk.live");
        expect(invalid.icd.timingAdvance(0, 126) == null && !after.toString().contains("\"taEstimate\"")
                && !after.toString().contains("\"ta\":"), "reject out-of-range RAR TA");
        RadioState.Sim a = new RadioState.Sim(), b = new RadioState.Sim();
        a.tech = b.tech = "LTE";
        a.eci = b.eci = 321; a.tac = b.tac = 27; a.earfcn = b.earfcn = 1724;
        a.pci = b.pci = 202; a.networkCode = b.networkCode = "250 01";
        expect(AndroidRadio.sameTaCell(a, b), "Android confirmed cell");
        b.slot = 1; expect(!AndroidRadio.sameTaCell(a, b), "Android other SIM");
        b.slot = 0; b.eci++; expect(!AndroidRadio.sameTaCell(a, b), "Android reused PCI");
        System.out.println("PASS Timing Advance zero, age, Android identity, SIM and connection boundaries");
    }
}
