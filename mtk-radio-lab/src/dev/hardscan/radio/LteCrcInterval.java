package dev.hardscan.radio;

import java.io.IOException;
import java.io.Writer;
import java.util.SortedSet;
import java.util.TreeSet;

final class LteCrcInterval {
    private int crcOne;
    private int crcOther;
    private int crcZero;
    private boolean invalidCarrierIndex;
    private int oneJ0;
    private int oneJ1;
    private final Writer output;
    private int previousCounter;
    private long previousElapsedMs;
    private int zeroJ0;
    private int zeroJ1;
    private final SortedSet<Integer> carrierIndices = new TreeSet();
    private long previousOffset = -1;

    LteCrcInterval(Writer writer) {
        this.output = writer;
    }

    void reset() {
        this.previousOffset = -1L;
        clearObservations();
    }

    void observeCarrier(int i) {
        if (this.previousOffset < 0) {
            return;
        }
        if (i < 0 || i >= 32) {
            this.invalidCarrierIndex = true;
        } else {
            this.carrierIndices.add(Integer.valueOf(i));
        }
    }

    int singleCarrierIndex() {
        if (this.invalidCarrierIndex || this.carrierIndices.size() != 1) {
            return -1;
        }
        return this.carrierIndices.first().intValue();
    }

    void observeCrc(int i, int i2) {
        if (this.previousOffset < 0) {
        }
        switch (i) {
            case 0:
                this.crcZero++;
                if (i2 == 0) {
                    this.zeroJ0++;
                }
                if (i2 == 1) {
                    this.zeroJ1++;
                    break;
                }
                break;
            case 1:
                this.crcOne++;
                if (i2 == 0) {
                    this.oneJ0++;
                }
                if (i2 == 1) {
                    this.oneJ1++;
                    break;
                }
                break;
            default:
                this.crcOther++;
                break;
        }
    }

    void observeCounter(int i, long j, long j2, long j3, int i2, boolean z) throws IOException {
        String str;
        String str2;
        if (this.previousOffset >= 0) {
            long j4 = i - this.previousCounter;
            if (j4 < 0) {
                str = "counter_decreased";
            } else if (this.crcOther > 0) {
                str = "unknown_crc_code";
            } else {
                str = j4 == ((long) this.crcZero) ? "matched" : "mismatch";
            }
            Writer writer = this.output;
            StringBuilder sb = new StringBuilder();
            if (z) {
                str2 = "{\"source\":\"mtk.live.lte_crc_interval\",\"timeMs\":" + j2 + ",\"receivedElapsedMs\":" + j3 + ",\"firstReceivedElapsedMs\":" + this.previousElapsedMs;
            } else {
                str2 = "{\"source\":\"nsg.dmf.lte_crc_interval\"";
            }
            writer.write(sb.append(str2).append(",\"part\":").append(i2).append(",\"firstByteOffset\":").append(this.previousOffset).append(",\"byteOffset\":").append(j).append(",\"previousFailCnt\":").append(this.previousCounter).append(",\"failCnt\":").append(i).append(",\"delta\":").append(j4).append(",\"crcZero\":").append(this.crcZero).append(",\"crcOne\":").append(this.crcOne).append(",\"crcOther\":").append(this.crcOther).append(",\"crcZeroJ0\":").append(this.zeroJ0).append(",\"crcZeroJ1\":").append(this.zeroJ1).append(",\"crcOneJ0\":").append(this.oneJ0).append(",\"crcOneJ1\":").append(this.oneJ1).append(",\"observedCarrierIndices\":").append(this.carrierIndices).append(",\"status\":\"").append(str).append("\"}\n").toString());
        }
        this.previousOffset = j;
        this.previousElapsedMs = j3;
        this.previousCounter = i;
        clearObservations();
    }

    private void clearObservations() {
        this.carrierIndices.clear();
        this.invalidCarrierIndex = false;
        this.crcOther = 0;
        this.crcOne = 0;
        this.crcZero = 0;
        this.oneJ1 = 0;
        this.oneJ0 = 0;
        this.zeroJ1 = 0;
        this.zeroJ0 = 0;
    }
}
