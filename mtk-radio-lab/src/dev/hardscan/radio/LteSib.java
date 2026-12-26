package dev.hardscan.radio;

import java.util.Locale;

/**
 * LTE SystemInformation (BCCH-DL-SCH, not SIB1): SIB2–SIB7 in the 36.331 r8 root layout, unaligned PER.
 * Extension additions are skipped by their lengths, except SIB3 r9 (s-IntraSearchP/Q, q-QualMin, threshServingLowQ).
 * Decoding stops at the first SIB it cannot walk (sib8+, release extensions), keeping what came before.
 * Every value is converted to its unit per 36.331 (dB = IE × 2 for thresholds, q-RxLevMin = IE × 2 dBm).
 */
final class LteSib {
    private LteSib() {}

    /** Per SIB: text for the overview (index 0 = sib2 … 5 = sib7) and JSON fields for the log row. */
    static final class Result {
        final String[] text = new String[6];
        final StringBuilder json = new StringBuilder();
        /** SIB3: serving priority and threshServingLow (dB); SIB7: GERAN priorities and threshX-Low (dB). */
        int servingPriority = -1, threshServingLowDb = -1, sNonIntraSearchDb = -1;
        /** SIB2 uplink power control: referenceSignalPower, p0-NominalPUSCH (dBm), alpha; MIN_VALUE when absent. */
        int rsPowerDbm = Integer.MIN_VALUE, p0PuschDbm = Integer.MIN_VALUE; double alpha = -1;
        /** SIB2 ul-Bandwidth: 0 not read, 1 absent, which means the width of the downlink, otherwise resource blocks. */
        int ulRb;
        final StringBuilder geran = new StringBuilder();
        int[] rachConfig;
    }

    private static final int[] Q_HYST = {0, 1, 2, 3, 4, 5, 6, 8, 10, 12, 14, 16, 18, 20, 22, 24};
    private static final int[] Q_OFFSET = {-24, -22, -20, -18, -16, -14, -12, -10, -8, -6, -5, -4, -3, -2, -1, 0, 1, 2, 3, 4, 5, 6, 8, 10, 12, 14, 16, 18, 20, 22, 24};
    private static final int[] BW_RB = {6, 15, 25, 50, 75, 100};

    static Result decode(byte[] r, int d, int n) {
        Result out = new Result();
        try {
            OtaScan.Bits b = new OtaScan.Bits(r, d, n);
            if (b.read(1) != 0 || b.read(1) != 0 || b.read(1) != 0) return out;   // c1, systemInformation, r8
            b.read(1);
            int count = b.read(5) + 1;
            for (int i = 0; i < count; i++) {
                if (b.flag()) break;                     // sib12 and later
                int sib = b.read(4);
                switch (sib) {
                    case 0: sib2(b, out); break;
                    case 1: sib3(b, out); break;
                    case 2: sib4(b, out); break;
                    case 3: sib5(b, out); break;
                    case 4: sib6(b, out); break;
                    case 5: sib7(b, out); break;
                    default: return out;
                }
            }
        } catch (IndexOutOfBoundsException e) {
            // keep the SIBs decoded so far
        }
        return out;
    }

    private static void skipExt(OtaScan.Bits b, boolean ext) { if (ext) b.extensions(); }

    private static void sib2(OtaScan.Bits b, Result out) {
        boolean ext = b.flag(), barring = b.flag(), mbsfn = b.flag();
        StringBuilder j = new StringBuilder(",\"sib2\":{");
        StringBuilder t = new StringBuilder("SIB2");
        if (barring) {
            boolean sig = b.flag(), data = b.flag();
            boolean emergency = b.flag();
            j.append("\"acBarringEmergency\":").append(emergency).append(',');
            if (sig) { String c = acBarring(b); j.append("\"acBarringMoSignalling\":\"").append(c).append("\","); t.append(" · запрет сигн. ").append(c); }
            if (data) { String c = acBarring(b); j.append("\"acBarringMoData\":\"").append(c).append("\","); t.append(" · запрет данных ").append(c); }
        }
        // RadioResourceConfigCommonSIB
        boolean rrcExt = b.flag();
        boolean rachExt = b.flag();
        boolean groupA = b.flag();
        int preambles = 4 * (b.read(4) + 1);
        int groupASize = -1;
        if (groupA) { b.flag(); groupASize = 4 * (b.read(4) + 1); b.read(2); b.read(3); }
        int step = 2 * b.read(2), target = -120 + 2 * b.read(4);
        int transMax = new int[]{3, 4, 5, 6, 7, 8, 10, 20, 50, 100, 200, -1, -1, -1, -1, -1}[b.read(4)];
        int window = new int[]{2, 3, 4, 5, 6, 7, 8, 10}[b.read(3)];
        int crTimer = 8 * (b.read(3) + 1);
        int msg3 = b.read(3) + 1;
        skipExt(b, rachExt);
        int modCoeff = 2 << b.read(2);
        int pagingCycle = 32 << b.read(2);
        String nB = new String[]{"4T", "2T", "T", "T/2", "T/4", "T/8", "T/16", "T/32"}[b.read(3)];
        int rootSeq = b.read(10), prachIndex = b.read(6);
        boolean highSpeed = b.flag();
        int zcz = b.read(4), prachOffset = b.read(7);
        int rsPower = b.read(7) - 60, pB = b.read(2);
        int nSb = b.read(2) + 1;
        String hopping = b.flag() ? "intraAndInterSubFrame" : "interSubFrame";
        int hopOffset = b.read(7);
        boolean qam64 = b.flag();
        boolean groupHopping = b.flag();
        int groupAssign = b.read(5);
        boolean seqHopping = b.flag();
        int cyclicShift = b.read(3);
        int deltaShift = b.read(2) + 1, nRbCqi = b.read(7), nCsAn = b.read(3), n1Pucch = b.read(11);
        String srs = "выкл";
        if (b.flag()) {
            boolean upPts = b.flag();
            srs = "BW cfg " + b.read(3) + ", SF cfg " + b.read(4) + (b.flag() ? ", ACK/NACK+SRS" : "");
            if (upPts) srs += ", maxUpPts";
        }
        int p0Pusch = b.read(8) - 126;
        String alpha = new String[]{"0", "0.4", "0.5", "0.6", "0.7", "0.8", "0.9", "1"}[b.read(3)];
        out.rsPowerDbm = rsPower; out.p0PuschDbm = p0Pusch; out.alpha = Double.parseDouble(alpha);
        int p0Pucch = b.read(5) - 127;
        b.read(2); b.read(2); b.read(2); b.read(2); b.read(2);   // deltaFList-PUCCH
        int deltaMsg3 = 2 * (b.read(3) - 1);
        boolean extendedCp = b.flag();
        skipExt(b, rrcExt);
        // UE-TimersAndConstants
        boolean timersExt = b.flag();
        int t300 = new int[]{100, 200, 300, 400, 600, 1000, 1500, 2000}[b.read(3)];
        int t301 = new int[]{100, 200, 300, 400, 600, 1000, 1500, 2000}[b.read(3)];
        int t310 = new int[]{0, 50, 100, 200, 500, 1000, 2000, -1}[b.read(3)];
        int n310 = new int[]{1, 2, 3, 4, 6, 8, 10, 20}[b.read(3)];
        int t311 = new int[]{1000, 3000, 5000, 10000, 15000, 20000, 30000, -1}[b.read(3)];
        int n311 = new int[]{1, 2, 3, 4, 5, 6, 8, 10}[b.read(3)];
        skipExt(b, timersExt);
        // FreqInfo
        boolean ulFreq = b.flag(), ulBw = b.flag();
        int ulEarfcn = ulFreq ? b.read(16) : -1;
        int ulRb = ulBw ? BW_RB[b.read(3)] : -1;
        out.ulRb = ulBw ? ulRb : 1;
        int ase = b.read(5) + 1;
        if (mbsfn) {
            int k = b.read(3) + 1;
            for (int i = 0; i < k; i++) { b.read(3); b.read(3); b.skip(b.flag() ? 24 : 6); }
        }
        int tat = new int[]{500, 750, 1280, 1920, 2560, 5120, 10240, -1}[b.read(3)];
        skipExt(b, ext);
        j.append("\"preambles\":").append(preambles);
        if (groupASize >= 0) j.append(",\"preamblesGroupA\":").append(groupASize);
        j.append(",\"powerRampingStepDb\":").append(step).append(",\"preambleInitialTargetDbm\":").append(target)
            .append(",\"preambleTransMax\":").append(transMax).append(",\"raResponseWindowSf\":").append(window)
            .append(",\"macContentionResolutionSf\":").append(crTimer).append(",\"maxHarqMsg3Tx\":").append(msg3)
            .append(",\"modificationPeriodCoeff\":").append(modCoeff).append(",\"defaultPagingCycleRf\":").append(pagingCycle)
            .append(",\"nB\":\"").append(nB).append("\",\"rootSequenceIndex\":").append(rootSeq).append(",\"prachConfigIndex\":").append(prachIndex)
            .append(",\"highSpeedFlag\":").append(highSpeed).append(",\"zeroCorrelationZone\":").append(zcz).append(",\"prachFreqOffset\":").append(prachOffset)
            .append(",\"referenceSignalPowerDbm\":").append(rsPower).append(",\"pB\":").append(pB)
            .append(",\"nSB\":").append(nSb).append(",\"hoppingMode\":\"").append(hopping).append("\",\"puschHoppingOffset\":").append(hopOffset)
            .append(",\"enable64QAM\":").append(qam64).append(",\"groupHopping\":").append(groupHopping).append(",\"groupAssignmentPusch\":").append(groupAssign)
            .append(",\"sequenceHopping\":").append(seqHopping).append(",\"cyclicShift\":").append(cyclicShift)
            .append(",\"deltaPucchShift\":").append(deltaShift).append(",\"nRbCqi\":").append(nRbCqi).append(",\"nCsAn\":").append(nCsAn).append(",\"n1PucchAn\":").append(n1Pucch)
            .append(",\"srs\":\"").append(srs).append("\",\"p0NominalPuschDbm\":").append(p0Pusch).append(",\"alpha\":\"").append(alpha)
            .append("\",\"p0NominalPucchDbm\":").append(p0Pucch).append(",\"deltaPreambleMsg3Db\":").append(deltaMsg3)
            .append(",\"extendedCp\":").append(extendedCp)
            .append(",\"t300\":").append(t300).append(",\"t301\":").append(t301).append(",\"t310\":").append(t310).append(",\"n310\":").append(n310)
            .append(",\"t311\":").append(t311).append(",\"n311\":").append(n311);
        if (ulEarfcn >= 0) j.append(",\"ulEarfcn\":").append(ulEarfcn);
        if (ulRb >= 0) j.append(",\"ulBandwidthRb\":").append(ulRb);
        j.append(",\"additionalSpectrumEmission\":").append(ase).append(",\"timeAlignmentTimerSf\":").append(tat).append('}');
        t.append(String.format(Locale.ROOT, " · RACH: преамбул %d, старт %d дБм, шаг %d дБ, попыток %d, окно %d мс, конфиг PRACH %d, root %d",
            preambles, target, step, transMax, window, prachIndex, rootSeq));
        t.append(String.format(Locale.ROOT, "\n      RS %d дБм, P-B %d · P0 PUSCH %d, α %s, P0 PUCCH %d · пейджинг %d кадров, nB %s · 64QAM UL %s",
            rsPower, pB, p0Pusch, alpha, p0Pucch, pagingCycle, nB, qam64 ? "да" : "нет"));
        t.append(String.format(Locale.ROOT, "\n      T300 %d, T301 %d, T310 %d, N310 %d, T311 %d, N311 %d мс/раз", t300, t301, t310, n310, t311, n311));
        if (ulEarfcn >= 0 || ulRb >= 0) t.append(" · UL ").append(ulEarfcn >= 0 ? ulEarfcn + " " : "").append(ulRb >= 0 ? ulRb + " RB" : "");
        out.rachConfig = new int[]{transMax, step, crTimer, window, extendedCp?1:0, prachIndex};
        out.text[0] = t.toString();
        out.json.append(j);
    }

    /**
     * RA-RNTI = 1 + subframe of the preamble (TS 36.321 5.1.4), the subframes by prach-ConfigIndex (TS 36.211
     * table 5.7.1-2, FDD): one value when the cell has one subframe, all possible ones when it has two or three.
     */
    static String raRnti(int index,int earfcn) {
        if(index<0||index>63||earfcn<0||earfcn>=36000&&earfcn<65536)return null;     // TDD counts otherwise
        String[] table={"1","4","7","1","4","7","16","27","38","147","258","369"};
        int k=index&15;
        String subframes=k<12?table[k]:k==15?"9":null;
        // 48..63: the same up to 59, 60..62 are not used.
        if(subframes==null)return null;
        StringBuilder t=new StringBuilder();
        for(char c:subframes.toCharArray())t.append(t.length()==0?"":" / ").append(c-'0'+1);
        return t.toString();
    }

    private static String acBarring(OtaScan.Bits b) {
        int[] factor = {0, 5, 10, 15, 20, 25, 30, 40, 50, 60, 70, 75, 80, 85, 90, 95};
        int f = factor[b.read(4)], time = 4 << b.read(3), special = b.read(5);
        return "p" + f + "% " + time + " с" + (special != 0 ? " AC11-15 " + Integer.toBinaryString(special) : "");
    }

    private static void sib3(OtaScan.Bits b, Result out) {
        boolean ext = b.flag();
        boolean speed = b.flag();
        int qHyst = Q_HYST[b.read(4)];
        String speedText = "";
        if (speed) {
            int[] eval = {30, 60, 120, 180, 240, -1, -1, -1};
            int tEval = eval[b.read(3)], tHyst = eval[b.read(3)];
            int nMed = b.read(4) + 1, nHigh = b.read(4) + 1;
            int[] sf = {-6, -4, -2, 0};
            int sfMed = sf[b.read(2)], sfHigh = sf[b.read(2)];
            speedText = String.format(Locale.ROOT, " · скорость: %d/%d смен за %d с, Qhyst %+d/%+d", nMed, nHigh, tEval, sfMed, sfHigh);
        }
        boolean nonIntra = b.flag();
        int sNonIntra = nonIntra ? 2 * b.read(5) : -1;
        int threshLow = 2 * b.read(5), prio = b.read(3);
        boolean pMaxP = b.flag(), sIntraP = b.flag(), bwP = b.flag(), sfP = b.flag();
        int qRxLevMin = 2 * (b.read(6) - 70);
        int pMax = pMaxP ? b.read(6) - 30 : Integer.MIN_VALUE;
        int sIntra = sIntraP ? 2 * b.read(5) : -1;
        int measBw = bwP ? BW_RB[b.read(3)] : -1;
        b.flag();                                       // presenceAntennaPort1
        b.read(2);                                      // neighCellConfig
        int tResel = b.read(3);
        if (sfP) b.read(4);
        int sIntraQ = -1, sNonIntraQ = -1, qQualMin = Integer.MIN_VALUE, threshLowQ = -1;
        if (ext) {
            OtaScan.Bits[] add = b.extensions();
            if (add.length > 1 && add[1] != null) {
                OtaScan.Bits g = add[1];
                boolean a = g.flag(), c = g.flag(), q = g.flag(), l = g.flag();
                if (a) { sIntra = 2 * g.read(5); sIntraQ = g.read(5); }
                if (c) { sNonIntra = 2 * g.read(5); sNonIntraQ = g.read(5); }
                if (q) qQualMin = g.read(5) - 34;
                if (l) threshLowQ = g.read(5);
            }
        }
        out.servingPriority = prio;
        out.threshServingLowDb = threshLow;
        out.sNonIntraSearchDb = sNonIntra;
        StringBuilder j = new StringBuilder(",\"sib3\":{\"qHystDb\":").append(qHyst).append(",\"threshServingLowDb\":").append(threshLow)
            .append(",\"cellReselectionPriority\":").append(prio).append(",\"qRxLevMinDbm\":").append(qRxLevMin).append(",\"tReselectionEutraS\":").append(tResel);
        if (sNonIntra >= 0) j.append(",\"sNonIntraSearchDb\":").append(sNonIntra);
        if (sIntra >= 0) j.append(",\"sIntraSearchDb\":").append(sIntra);
        if (sIntraQ >= 0) j.append(",\"sIntraSearchQDb\":").append(sIntraQ);
        if (sNonIntraQ >= 0) j.append(",\"sNonIntraSearchQDb\":").append(sNonIntraQ);
        if (qQualMin != Integer.MIN_VALUE) j.append(",\"qQualMinDb\":").append(qQualMin);
        if (threshLowQ >= 0) j.append(",\"threshServingLowQDb\":").append(threshLowQ);
        if (pMax != Integer.MIN_VALUE) j.append(",\"pMaxDbm\":").append(pMax);
        if (measBw >= 0) j.append(",\"allowedMeasBandwidthRb\":").append(measBw);
        out.json.append(j).append('}');
        StringBuilder t = new StringBuilder("SIB3 · приоритет ").append(prio).append(" · Qhyst ").append(qHyst).append(" дБ · ThreshServingLow ").append(threshLow)
            .append(" дБ · Sintra ").append(sIntra >= 0 ? sIntra + " дБ" : "—").append(" · Snonintra ").append(sNonIntra >= 0 ? sNonIntra + " дБ" : "—")
            .append(" · Tresel ").append(tResel).append(" с");
        if (qQualMin != Integer.MIN_VALUE) t.append(" · q-QualMin ").append(qQualMin);
        out.text[1] = t.append(speedText).toString();
    }

    private static void sib4(OtaScan.Bits b, Result out) {
        boolean ext = b.flag(), neigh = b.flag(), black = b.flag(), csg = b.flag();
        StringBuilder t = new StringBuilder("SIB4 соседи на своей частоте:");
        StringBuilder j = new StringBuilder(",\"sib4\":{\"neighbours\":[");
        if (neigh) {
            int k = b.read(4) + 1;
            for (int i = 0; i < k; i++) {
                boolean e = b.flag();
                int pci = b.read(9), off = Q_OFFSET[b.read(5)];
                skipExt(b, e);
                j.append(i == 0 ? "" : ",").append("{\"pci\":").append(pci).append(",\"qOffsetCellDb\":").append(off).append('}');
                t.append(' ').append(pci).append(off != 0 ? String.format(Locale.ROOT, "(%+d)", off) : "");
            }
        } else t.append(" —");
        j.append(']');
        if (black) { j.append(",\"blackList\":\"").append(pciRanges(b)).append('"'); }
        if (csg) pciRange(b);
        skipExt(b, ext);
        out.json.append(j).append('}');
        out.text[2] = t.toString();
    }

    private static String pciRanges(OtaScan.Bits b) {
        int k = b.read(4) + 1;
        StringBuilder s = new StringBuilder();
        for (int i = 0; i < k; i++) s.append(i == 0 ? "" : " ").append(pciRange(b));
        return s.toString();
    }

    private static String pciRange(OtaScan.Bits b) {
        boolean range = b.flag();
        int start = b.read(9);
        if (!range) return "" + start;
        int[] n = {4, 8, 12, 16, 24, 32, 48, 64, 84, 96, 128, 168, 252, 504, -1, -1};
        return start + "+" + n[b.read(4)];
    }

    private static void sib5(OtaScan.Bits b, Result out) {
        boolean ext = b.flag();
        int k = b.read(3) + 1;
        StringBuilder t = new StringBuilder("SIB5 другие частоты LTE:");
        StringBuilder j = new StringBuilder(",\"sib5\":[");
        for (int i = 0; i < k; i++) {
            boolean e = b.flag(), pMaxP = b.flag(), sfP = b.flag(), prioP = b.flag(), offP = b.flag(), neighP = b.flag(), blackP = b.flag();
            int earfcn = b.read(16), qRxLevMin = 2 * (b.read(6) - 70);
            int pMax = pMaxP ? b.read(6) - 30 : Integer.MIN_VALUE;
            int tResel = b.read(3);
            if (sfP) b.read(4);
            int high = 2 * b.read(5), low = 2 * b.read(5);
            int bw = BW_RB[b.read(3)];
            b.flag();
            int prio = prioP ? b.read(3) : -1;
            b.read(2);
            int off = offP ? Q_OFFSET[b.read(5)] : 0;
            StringBuilder cells = new StringBuilder();
            if (neighP) {
                int m = b.read(4) + 1;
                for (int c = 0; c < m; c++) {
                    int pci = b.read(9), o = Q_OFFSET[b.read(5)];
                    cells.append(c == 0 ? "" : " ").append(pci).append(o != 0 ? String.format(Locale.ROOT, "(%+d)", o) : "");
                }
            }
            String blackList = blackP ? pciRanges(b) : "";
            skipExt(b, e);
            j.append(i == 0 ? "" : ",").append("{\"earfcn\":").append(earfcn).append(",\"priority\":").append(prio)
                .append(",\"threshXHighDb\":").append(high).append(",\"threshXLowDb\":").append(low).append(",\"qRxLevMinDbm\":").append(qRxLevMin)
                .append(",\"tReselectionS\":").append(tResel).append(",\"measBandwidthRb\":").append(bw).append(",\"qOffsetFreqDb\":").append(off);
            if (pMax != Integer.MIN_VALUE) j.append(",\"pMaxDbm\":").append(pMax);
            if (cells.length() > 0) j.append(",\"cells\":\"").append(cells).append('"');
            if (!blackList.isEmpty()) j.append(",\"blackList\":\"").append(blackList).append('"');
            j.append('}');
            t.append(String.format(Locale.ROOT, "\n      %d P%s · ThreshX high %d / low %d дБ · q-RxLevMin %d%s",
                earfcn, prio >= 0 ? "" + prio : "?", high, low, qRxLevMin, off != 0 ? String.format(Locale.ROOT, " · Qoffset %+d", off) : ""));
            if (cells.length() > 0) t.append(" · соты ").append(cells);
        }
        out.json.append(j).append(']');
        out.text[3] = t.toString();
        if (ext) b.extensions();
    }

    private static void sib6(OtaScan.Bits b, Result out) {
        boolean ext = b.flag(), fdd = b.flag(), tdd = b.flag(), sfP = b.flag();
        StringBuilder t = new StringBuilder("SIB6 3G (UTRA):");
        StringBuilder j = new StringBuilder(",\"sib6\":{\"carriers\":[");
        int count = 0;
        for (int mode = 0; mode < 2; mode++) {
            if (mode == 0 ? !fdd : !tdd) continue;
            int k = b.read(4) + 1;
            for (int i = 0; i < k; i++) {
                boolean e = b.flag(), prioP = b.flag();
                int uarfcn = b.read(14), prio = prioP ? b.read(3) : -1;
                int high = 2 * b.read(5), low = 2 * b.read(5);
                int qRxLevMin = 2 * (b.read(6) - 60) + 1, pMax = b.read(7) - 50;
                int qQualMin = mode == 0 ? b.read(5) - 24 : Integer.MIN_VALUE;
                if (e) {
                    OtaScan.Bits[] add = b.extensions();
                    // r9: threshX-Q (FDD only)
                    if (add.length > 0 && add[0] != null && mode == 0) { /* threshX-Q-r9 not shown */ }
                }
                j.append(count++ == 0 ? "" : ",").append("{\"mode\":\"").append(mode == 0 ? "FDD" : "TDD").append("\",\"uarfcn\":").append(uarfcn)
                    .append(",\"priority\":").append(prio).append(",\"threshXHighDb\":").append(high).append(",\"threshXLowDb\":").append(low)
                    .append(",\"qRxLevMinDbm\":").append(qRxLevMin).append(",\"pMaxDbm\":").append(pMax);
                if (qQualMin != Integer.MIN_VALUE) j.append(",\"qQualMinDb\":").append(qQualMin);
                j.append('}');
                t.append(String.format(Locale.ROOT, "\n      %s %d P%s · ThreshX high %d / low %d дБ · q-RxLevMin %d%s",
                    mode == 0 ? "FDD" : "TDD", uarfcn, prio >= 0 ? "" + prio : "?", high, low, qRxLevMin,
                    qQualMin != Integer.MIN_VALUE ? " · q-QualMin " + qQualMin : ""));
            }
        }
        int tResel = b.read(3);
        if (sfP) b.read(4);
        skipExt(b, ext);
        out.json.append(j).append("],\"tReselectionUtraS\":").append(tResel).append('}');
        out.text[4] = t.append(" · Tresel ").append(tResel).append(" с").toString();
    }

    /** CarrierFreqsGERAN: comma-separated ARFCNs; pcs[0] = PCS1900 band indicator. */
    static String carrierFreqsGeran(OtaScan.Bits b, boolean[] pcs) {
        int start = b.read(10);
        pcs[0] = b.flag();
        StringBuilder arfcns = new StringBuilder().append(start);
        int choice = b.read(2);
        if (choice == 0) {
            int m = b.read(5);
            for (int a = 0; a < m; a++) arfcns.append(',').append(b.read(10));
        } else if (choice == 1) {
            int spacing = b.read(3) + 1, m = b.read(5);
            for (int a = 1; a <= m; a++) arfcns.append(',').append(start + a * spacing);
        } else if (choice == 2) {
            int bytes = b.read(4) + 1;
            for (int a = 0; a < 8 * bytes; a++) if (b.flag()) arfcns.append(',').append(start + 1 + a);
        } else throw new IndexOutOfBoundsException();
        return arfcns.toString();
    }

    private static void sib7(OtaScan.Bits b, Result out) {
        boolean ext = b.flag(), sfP = b.flag(), listP = b.flag();
        int tResel = b.read(3);
        if (sfP) b.read(4);
        StringBuilder t = new StringBuilder("SIB7 2G (GERAN) · Tresel ").append(tResel).append(" с");
        StringBuilder j = new StringBuilder(",\"sib7\":{\"tReselectionGeranS\":").append(tResel).append(",\"groups\":[");
        if (listP) {
            int k = b.read(4) + 1;
            for (int i = 0; i < k; i++) {
                boolean e = b.flag();
                boolean[] pcsOut = new boolean[1];
                String arfcns = carrierFreqsGeran(b, pcsOut);
                boolean pcs = pcsOut[0];
                boolean prioP = b.flag(), pMaxP = b.flag();
                int prio = prioP ? b.read(3) : -1;
                int ncc = b.read(8);
                int qRxLevMin = 2 * b.read(6) - 115;
                int pMax = pMaxP ? b.read(6) : -1;
                int high = 2 * b.read(5), low = 2 * b.read(5);
                skipExt(b, e);
                j.append(i == 0 ? "" : ",").append("{\"arfcns\":\"").append(arfcns).append("\",\"band\":\"").append(pcs ? "PCS1900" : "DCS1800/GSM900")
                    .append("\",\"priority\":").append(prio).append(",\"nccPermitted\":\"").append(Integer.toBinaryString(ncc | 256).substring(1))
                    .append("\",\"qRxLevMinDbm\":").append(qRxLevMin).append(",\"threshXHighDb\":").append(high).append(",\"threshXLowDb\":").append(low);
                if (pMax >= 0) j.append(",\"pMaxGeranDbm\":").append(pMax);
                j.append('}');
                t.append(String.format(Locale.ROOT, "\n      ARFCN %s P%s · ThreshX high %d / low %d дБ · RxLevMin %d дБм", arfcns, prio >= 0 ? "" + prio : "?", high, low, qRxLevMin));
                if (out.geran.length() > 0) out.geran.append(';');
                out.geran.append(prio).append(':').append(low).append(':').append(qRxLevMin);
            }
        }
        skipExt(b, ext);
        out.json.append(j).append("]}");
        out.text[5] = t.toString();
    }
}
