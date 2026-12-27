package dev.hardscan.radio;

import java.io.IOException;
import java.io.Writer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Cell measurements of the LTE physical layer from the binary part of the MTK stream.
 *
 * Stream: blocks ACCA EF10 | u32 length | 0x10 | u8 stream | u16 seq | u32 time | payload.
 * Stream 0x00 carries protocol stack records 0x15 | u32 total length | u8 type | 0xF8 | u8 ~type |
 * ... | u32 trace id (bytes 8..11) | ... | payload from byte 16.
 * EL1 reports every measured LTE cell in a trace (id 4B 00 90 30 in MOLY.NR17.R1.TC8.PR1.SP.V3.P34)
 * with a 19-byte payload: u8 band, u16 DL frequency in 100 kHz, u16 0, u16 PCI,
 * s16 RSRP rx0/rx1 (dBm), s16 RSSI rx0/rx1 (dBm), s16 RSRQ rx0/rx1 (dB).
 * The layout is checked against the band's frequency range before a record is accepted,
 * so another firmware that reuses the id with other data is rejected.
 * Both SIMs share EL1: the table holds the cells of both, the serving cell of the data SIM is marked.
 */
final class L1CellScan {
    private static final int[] MAGIC = {0xac, 0xca, 0xef, 0x10};
    private static final int CELL_TRACE = 0x3090004b;
    private static final long FRESH_MS = 10000;

    // block demultiplexer
    private int magic, headerLeft, header0, stream;
    private long blockLeft;
    private boolean emBlock;
    private final byte[] head = new byte[12];
    // record assembler (stream 0x00 only)
    private int recState; // 0 wait 0x15, 1..4 length bytes, 5 body
    private long recLeft;
    private int recLength, recFill;
    private final byte[] rec = new byte[16384];

    long blocks, records, cellRecords, rejected;
    /** Trial mode of the developer, else null. */
    StreamCheck check;
    void check(StreamCheck c) { check = icdNative.check = c; }
    final EmLteScan em = new EmLteScan();
    final EmGsmScan emGsm = new EmGsmScan();
    final EmUmtsScan emUmts = new EmUmtsScan();
    final EmAsked emAsked = new EmAsked();
    final LteL1Stream dsp = new LteL1Stream();
    /** EARFCN and PCI the modulation counters of a SIM belong to. */
    final long[] modulationCell = {-1, -1};
    final RadioEvents events = new RadioEvents();
    final MipcScan mipc = new MipcScan(events);
    final NeighborScan meas = new NeighborScan(mipc);
    final IcdScan icd = new IcdScan(events);
    /** ICD records of their own type, present once the ICD+ commands are applied. */
    final IcdNative icdNative = new IcdNative(icd::nativeRecord);
    { icdNative.events = events.lte; icdNative.nr.events(events); }
    final GsmRrScan gsm = new GsmRrScan(events);
    final HostReply host = new HostReply();
    final GsmIdleScan gsmIdle = new GsmIdleScan(events);
    final FaultLog faults = new FaultLog();
    final DriveReport report = new DriveReport();
    final OtaScan ota = new OtaScan(events);
    { ota.gsmIdle = gsmIdle; gsm.calls = ota::gsmCall; gsmIdle.llc = ota.gsmAccess; }
    final NrCheck nrCheck = new NrCheck(events);
    final CaCheck caCheck = new CaCheck();
    final LinkCheck linkCheck = new LinkCheck(events);
    { ota.nrCheck = nrCheck; }
    /** Calls that left LTE. */
    final CallPath calls = new CallPath();
    { ota.calls = mipc.calls = calls; calls.leg = (slot, now) -> icdNative.nr.view(slot, now).active || mipc.registeredAct(slot) == 0x4000; icdNative.calls = calls; }
    final RatTransitions rat = new RatTransitions(events);
    final SipScan sip = new SipScan(events);
    final EmNetScan emNet = new EmNetScan(icdNative);
    { calls.allowed = emNet::voice; icdNative.ims.signals = ota::ims; icdNative.ims.events = events.lte; }
    final EmVolteScan emVolte = new EmVolteScan(events);
    final ModemCounters counters = new ModemCounters();
    private final Map<Long, Cell> cells = new HashMap<>();

    private final RxRsrq[] rxRsrq=new RxRsrq[2];

    static final class RxRsrq {
        final int rx0,rx1,earfcn,pci;
        final long at,epoch;
        RxRsrq(int rx0,int rx1,int earfcn,int pci,long at,long epoch) {
            this.rx0=rx0;this.rx1=rx1;this.earfcn=earfcn;this.pci=pci;this.at=at;this.epoch=epoch;
        }
    }

    private static int validRsrq(int power,int quality) {
        return power>-140&&power<0&&quality>=-35&&quality<=0?quality:RadioState.NONE;
    }

    RxRsrq pcellRsrq(RadioState.Sim sim,int slot,long now) {
        RxRsrq v=rxRsrq[slot];
        return v!=null && sim.lte() && v.earfcn==sim.earfcn && v.pci==sim.pci && v.epoch==icd.emTaEpoch(slot)
                && now>=v.at && icd.showAssignedPcell(slot,v.earfcn,v.pci,now)?v:null;
    }

    static final class Cell {
        final int band, freq100k, pci, earfcn;
        int rsrp0, rsrp1, rssi0, rssi1, rsrq0, rsrq1, count;
        long lastMs;

        Cell(int band, int freq100k, int pci) {
            this.band = band;
            this.freq100k = freq100k;
            this.pci = pci;
            this.earfcn = earfcn(band, freq100k);
        }
    }

    interface Sink {
        void cell(Cell cell) throws IOException;
    }

    /** Feed one byte of the raw stream. */
    void accept(int c, long nowMs, Sink sink) throws IOException {
        if (headerLeft > 0) {
            head[12 - headerLeft] = (byte) c;
            if (--headerLeft == 0) {
                blockLeft = (head[0] & 255L) | (head[1] & 255L) << 8 | (head[2] & 255L) << 16 | (head[3] & 255L) << 24;
                header0 = head[4] & 255;
                stream = head[5] & 255;
                if (header0 != 0x10 || blockLeft > (16 << 20)) blockLeft = 0;
                else { blocks++; if (check != null) check.block(stream, blockLeft); }
                emBlock = stream == 0 && header0 == 0x10 && blockLeft > 0
                    && head32(8) == ((int)blockLeft ^ head32(4) ^ 0x10efcaac);
                if (stream == 0 && !emBlock) { em.breakFrame(); emGsm.breakFrame(); emUmts.breakFrame(); emAsked.breakFrame(); emNet.breakFrame(); emVolte.breakFrame(); }
            }
            return;
        }
        if (blockLeft > 0) {
            blockLeft--;
            if (stream == 0) {
                if (check != null) check.accept(c);
                host.accept(c, nowMs);
                icdNative.accept(c, nowMs);
                if (emBlock) { em.accept(c, nowMs, icd); emGsm.accept(c, nowMs); emUmts.accept(c, nowMs); emAsked.accept(c, nowMs); emNet.accept(c, nowMs); emVolte.accept(c, nowMs, sip.slot); }
                record(c, nowMs, sink);
                sip.slot = mipc.volteCall(1) ? 1 : mipc.volteCall(0) ? 0 : mipc.callActive(1) != mipc.callActive(0) ? (mipc.callActive(1) ? 1 : 0) : sip.slot;
                sip.accept(c, nowMs);
                emVolte.text(c, nowMs, sip.slot);
            }
            else if (stream == 0x96) dsp.accept(c, nowMs);
            return;
        }
        if (c == MAGIC[magic]) {
            if (++magic == 4) {
                magic = 0;
                headerLeft = 12;
            }
        } else {
            magic = c == MAGIC[0] ? 1 : 0;
        }
    }

    private int head32(int at) {
        return (head[at]&255) | ((head[at+1]&255)<<8) | ((head[at+2]&255)<<16) | ((head[at+3]&255)<<24);
    }

    private void record(int c, long nowMs, Sink sink) throws IOException {
        if (recState == 0) {
            if (c != 0x15) return;
            rec[0] = (byte) c;
            recLength = 0;
            recState = 1;
            return;
        }
        if (recState <= 4) {
            rec[recState] = (byte) c;
            recLength |= c << (8 * (recState - 1));
            if (++recState == 5) {
                if (recLength < 8 || recLength > 200000) {
                    recState = 0;
                    return;
                }
                recLeft = recLength - 5;
                recFill = 5;
            }
            return;
        }
        if (recFill < rec.length) rec[recFill] = (byte) c;
        recFill++;
        if (recFill == 8 && ((rec[6] & 255) != 0xf8 || (rec[7] & 255) != (0xf8 | (rec[5] & 255)))) {
            // not a record header: resynchronise on the next 0x15
            recState = 0;
            if (c == 0x15) { rec[0] = (byte) c; recLength = 0; recState = 1; }
            return;
        }
        if (--recLeft == 0) {
            recState = 0;
            records++;
            if (recLength == 16 + 19 && (rec[5] & 255) == 1 && (rec[6] & 255) == 0xf8 && u32(8) == CELL_TRACE) cell(nowMs, sink);
            else if (recLength == 16 && (rec[5] & 255) == 5 && (rec[8] & 255) == 1 && (rec[9] & 255) == 1) { icd.tick(u32(10) & 0xffffffffL); mipc.tick(u32(10) & 0xffffffffL); ota.tick = u32(10) & 0xffffffffL; }
            else if ((rec[5] & 255) == 1 && recLength <= rec.length && recLength > 28) ota.record(rec, recLength, nowMs);
            else if ((rec[5] & 255) == 2 && recLength <= 16 + 74) gsmIdle.block(rec, recLength, nowMs);
            else if ((rec[5] & 255) == 0 && recLength <= rec.length) {
                mipc.record(rec, recLength, nowMs);
                meas.record(rec, recLength, nowMs);
                icd.record(rec, recLength, nowMs);
                icd.volteCall(0, mipc.volteCall(0));
                icd.volteCall(1, mipc.volteCall(1));
                mipc.pagingTick(0, icd.pagingTick(0));
                mipc.pagingTick(1, icd.pagingTick(1));
                int a0 = mipc.registeredAct(0), a1 = mipc.registeredAct(1);
                boolean g0 = MipcScan.gsm(a0), g1 = MipcScan.gsm(a1);
                // Dedicated-mode RR runs on one address (0x111) whichever SIM uses it. When MIPC does not single out
                // the SIM in GSM, take the SIM whose CCCH carried the last immediate assignment (all sessions in
                // five recordings; LU reject cause 11 on МТС 2G in 1796845121824 was SIM1, not SIM2).
                gsm.idle = gsmIdle;
                if (gsm.lockedSlot >= 0) gsm.slot = gsm.lockedSlot;
                else if (!gsm.dedicated)
                    gsm.slot = g0 != g1 ? (g1 ? 1 : 0) : gsmIdle.iaSlot >= 0 ? gsmIdle.iaSlot : 0;
                long before = gsm.decoded;
                gsm.record(rec, recLength, nowMs);
                ota.gsmSlot = gsm.lockedSlot;
                gsmIdle.dedicated = gsm.dedicated;
                gsmIdle.mrCount = gsm.mrCount;
                gsmIdle.record(rec, recLength, nowMs);
                rat.update(mipc, gsmIdle, icd, ota, nowMs);
                if (gsm.decoded != before) mipc.gsmSeen(gsm.slot);
                for (int i = 0; i < 2; i++) if (emUmts.cell[i] != null && nowMs - emUmts.cell[i].at <= 1500) mipc.umtsSeen(i);
            }
        }
    }

    private void cell(long nowMs, Sink sink) throws IOException {
        int band = rec[16] & 255, freq = u16(17), zero = u16(19), pci = u16(21);
        if (zero != 0 || pci > 503 || earfcn(band, freq) < 0) {
            rejected++;
            return;
        }
        long key = (long) band << 40 | (long) freq << 16 | pci;
        Cell cell = cells.get(key);
        if (cell == null) {
            if (cells.size() >= 256) return;
            cell = new Cell(band, freq, pci);
            cells.put(key, cell);
        }
        cell.rsrp0 = s16(23);
        cell.rsrp1 = s16(25);
        cell.rssi0 = s16(27);
        cell.rssi1 = s16(29);
        cell.rsrq0 = s16(31);
        cell.rsrq1 = s16(33);
        int slot=icd.emTaSlot(cell.earfcn,cell.pci,nowMs);
        if(slot>=0) {
            int q0=validRsrq(cell.rsrp0,cell.rsrq0),q1=validRsrq(cell.rsrp1,cell.rsrq1);
            if(q0!=RadioState.NONE||q1!=RadioState.NONE)
                rxRsrq[slot]=new RxRsrq(q0,q1,cell.earfcn,cell.pci,nowMs,icd.emTaEpoch(slot));
        }
        cell.count++;
        cell.lastMs = nowMs;
        cellRecords++;
        sink.cell(cell);
    }

    private int u16(int o) {
        return (rec[o] & 255) | (rec[o + 1] & 255) << 8;
    }

    private int s16(int o) {
        return (short) u16(o);
    }

    private int u32(int o) {
        return u16(o) | u16(o + 2) << 16;
    }

    /** DL EARFCN from band and frequency in 100 kHz (3GPP 36.101 table 5.7.3-1), -1 if outside the band. */
    static int earfcn(int band, int f) {
        int[] b = BANDS.get(band);
        if (b == null || f < b[0] || f > b[1]) return -1;
        return b[2] + f - b[0];
    }

    private static final Map<Integer, int[]> BANDS = new HashMap<>();

    private static void band(int n, int low, int high, int offset) {
        BANDS.put(n, new int[]{low, high, offset});
    }

    static {
        band(1, 21100, 21700, 0);
        band(2, 19300, 19900, 600);
        band(3, 18050, 18800, 1200);
        band(4, 21100, 21550, 1950);
        band(5, 8690, 8940, 2400);
        band(7, 26200, 26900, 2750);
        band(8, 9250, 9600, 3450);
        band(12, 7290, 7460, 5010);
        band(13, 7460, 7560, 5180);
        band(17, 7340, 7460, 5730);
        band(18, 8600, 8750, 5850);
        band(19, 8750, 8900, 6000);
        band(20, 7910, 8210, 6150);
        band(25, 19300, 19950, 8040);
        band(26, 8590, 8940, 8690);
        band(28, 7580, 8030, 9210);
        band(32, 14520, 14960, 9920);
        band(34, 20100, 20250, 36200);
        band(38, 25700, 26200, 37750);
        band(39, 18800, 19200, 38250);
        band(40, 23000, 24000, 38650);
        band(41, 24960, 26900, 39650);
        band(42, 34000, 36000, 41590);
        band(43, 36000, 38000, 43590);
        band(66, 21100, 22000, 66436);
        band(71, 6170, 6520, 68586);
    }

    /** Text table: cells seen in the last 10 s, strongest first, serving cell of the data SIM marked. */
    String summary(long nowMs, int servingEarfcn, int servingPci) {
        List<Cell> fresh = new ArrayList<>();
        for (Cell c : cells.values()) if (nowMs - c.lastMs <= FRESH_MS) fresh.add(c);
        if (fresh.isEmpty()) {
            return "\nСоты LTE · L1 MTK (обе SIM)\n" + (blocks == 0 ? "Нет двоичных блоков в потоке\n" : "Ожидание измерений EL1\n");
        }
        Collections.sort(fresh, (a, b) -> Integer.compare(Math.max(b.rsrp0, b.rsrp1), Math.max(a.rsrp0, a.rsrp1)));
        StringBuilder t = new StringBuilder("\nСоты LTE · L1 MTK (обе SIM, 10 с)\n");
        t.append("B  EARFCN  PCI   RSRP rx0/rx1   RSRQ   RSSI\n");
        int shown = 0;
        for (Cell c : fresh) {
            if (shown++ == 12) break;
            boolean serving = c.earfcn == servingEarfcn && c.pci == servingPci;
            t.append(String.format(Locale.ROOT, "%-2d %6d %4d   %4d / %-4d   %3d   %4d%s\n",
                c.band, c.earfcn, c.pci, c.rsrp0, c.rsrp1, Math.max(c.rsrq0, c.rsrq1), Math.max(c.rssi0, c.rssi1),
                serving ? "  ◀ SIM данных" : ""));
        }
        if (fresh.size() > 12) t.append("… ещё ").append(fresh.size() - 12).append('\n');
        return t.toString();
    }

    static void write(Writer out, Cell c, String source, long timeMs, long offset) throws IOException {
        out.write("{\"source\":\"" + source + "\",\"band\":" + c.band + ",\"earfcn\":" + c.earfcn + ",\"freq100kHz\":" + c.freq100k
            + ",\"pci\":" + c.pci + ",\"rsrp\":[" + c.rsrp0 + "," + c.rsrp1 + "],\"rssi\":[" + c.rssi0 + "," + c.rssi1
            + "],\"rsrq\":[" + c.rsrq0 + "," + c.rsrq1 + "]" + (timeMs >= 0 ? ",\"elapsedMs\":" + timeMs : "")
            + ",\"byteOffset\":" + offset + "}\n");
    }
}
