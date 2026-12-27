package dev.hardscan.radio;

import java.io.BufferedInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.function.LongSupplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

final class DmfTrace {
   private static final Pattern BLER_COUNTERS = Pattern.compile(
      "\\[PS (\\d{1,3})\\] bler_mean_test\\s*=\\s*(\\d+),\\s*fail_count_test\\s*=\\s*(\\d+),\\s*total_count_test\\s*=\\s*(\\d+)"
   );
   private static final String INDEXED_LTE_KEY = "lte_(?:power|pathloss)\\[0\\]";
   private static final Pattern PARAM = Pattern.compile("(?:^|,\\s*)(lte_(?:power|pathloss)\\[0\\]|[a-zA-Z0-9_]+)\\s*=\\s*(-?\\d+)(?=,|$)");
   private static final long POWER_WINDOW_FRESHNESS_NS = 10000000000L;
   private static final byte[] PREFIX = "[CODE DMF]".getBytes(StandardCharsets.US_ASCII);
   private static final long UL_FRESHNESS_NS = 5000000000L;
   private static final Pattern WANTED = Pattern.compile(
      "serv_earfcn|physical_cell_id|cell_id|servindex|serv_rsrp|serv_rsrq|serv_rssnr|(?:rsrp|rsrq|rssi|sinr)(?:_rx[0-3])?|lte_dl_mcs|dl_bler0|dl_bler|ul_bler|freq_band_indicator|dl_bandwidth|ul_bandwidth|cell_measurement_bw|sdap_throughput_dl|sdap_throughput_ul|is_rrc_idle_mode|rach_reason_temp_lte|rach_result|rach_attempt_counter|mcc|mnc|tracking_area_code|dl_frequency|ul_frequency|l1_dl_tput|l1_ul_tput|ip_sdap_dl_tput|ip_sdap_ul_tput|ul_grant|rank_indicator|cqi_codeword_0|pwr_lte|path_loss|power|lte_pathloss|lte_power|lte_(?:power|pathloss)\\[0\\]"
         + "|temp_rrc_state|camped_status|cause|freq|qci|eps_bearer_id|num_of_intra_cell|temp_rsrp_gap|earfcn|pci|tx_antenna|ant_mask_[01]|priority_cell|n1_capability_status|n1_disable_reason|s1_capability_status|s1_disable_reason|rplmn_mcc|rplmn_mnc|hplmn_mcc|hplmn_mnc|roaming_status|rach_result_last|rach_counter_last|rx_complete_nack_cnt_reest|rx_seg_nack_cnt_reest|miss_sdu_from_ll_reest|uplink_data_volume_bytes|total_ul_grant_lte|lte_oos_counter|nr_oos_counter|ratio_tfdd_440|emm_state|emm_state_type|emm_substate_type|lte_attach_total_counter|lte_attach_success|lte_authentication_total_counter|lte_authentication_success|lte_tau_total_counter|lte_tau_success"
   );
   long bandwidthCandidates;
   long blerCounterReports;
   final LteCarrierMcsContext carrierMcs;
   private final LteCarrierMcsDisplay carrierMcsDisplay;
   long carrierMeasurements;
   private final LteCellConfiguration cellConfiguration;
   private final LteCrcInterval crcInterval;
   private final RecentDlMcs dlMcs;
   final LteDlMcsWindow dlMcsWindow;
   final LtePowerMcs powerMcs = new LtePowerMcs();
   private LongSupplier elapsedClock;
   // Protocol stack of the data SIM (MTK ps_id); -1 keeps the whole stream, as in NSG import.
   volatile int dataPs = -1;
   private int currentPs = -1;
   final FieldCatalog catalog = new FieldCatalog();
   final L1CellScan cells = new L1CellScan();
   private long cellClockMs;
   private long cellOffset;
   private final L1CellScan.Sink cellSink = this::writeCell;

   private void writeCell(L1CellScan.Cell cell) throws IOException {
      L1CellScan.write(output, cell, live ? "mtk.live.l1_cell" : "nsg.l1_cell", live ? cellClockMs : -1L, cellOffset);
   }
   private long psOffset;
   // Field logs tied cells to the preceding ps_id record within 2 KiB; farther records stay unassigned.
   private static final long PS_WINDOW_BYTES = 2048L;
   // Serving-cell identity and level fields: these follow the ps_id record, while MCS and CRC
   // reports of the data SIM were also seen after the other stack's ps_id record.
   private static final Pattern CELL_FIELDS = Pattern.compile(
      "servindex|serv_earfcn|physical_cell_id|serv_rsrp|serv_rsrq|serv_rssnr|cell_id|mcc|mnc|tracking_area_code"
         + "|freq_band_indicator|dl_frequency|ul_frequency|dl_bandwidth|ul_bandwidth|cell_measurement_bw"
         + "|is_rrc_idle_mode|(?:rsrp|rsrq|rssi|sinr)(?:_rx[0-3])?"
         + "|temp_rrc_state|camped_status|cause|freq|qci|eps_bearer_id|num_of_intra_cell|temp_rsrp_gap|earfcn|pci|tx_antenna|ant_mask_[01]|priority_cell|n1_capability_status|n1_disable_reason|s1_capability_status|s1_disable_reason|rplmn_mcc|rplmn_mnc|hplmn_mcc|hplmn_mnc|roaming_status|rach_result_last|rach_counter_last|rx_complete_nack_cnt_reest|rx_seg_nack_cnt_reest|miss_sdu_from_ll_reest|uplink_data_volume_bytes|total_ul_grant_lte|lte_oos_counter|nr_oos_counter|ratio_tfdd_440|emm_state|emm_state_type|emm_substate_type|lte_attach_total_counter|lte_attach_success|lte_authentication_total_counter|lte_authentication_success|lte_tau_total_counter|lte_tau_success");
   long psHeaders;
   long foreignPsFields;
   long events;
   private ServingCellHistory history;
   int incompleteGzipParts;
   private long indexedPathLossSeen;
   private long indexedPowerSeen;
   private LteUplinkReport.Sample lastUlReport;
   final Map<String, Integer> latest = new LinkedHashMap<>();
   private boolean live;
   private int measurementWidthCode;
   private long measurementWidthOffset;
   private final Writer output;
   int parts;
   private final DmfTrace.PowerSamples pathLossSamples;
   private DmfTrace.L1Record pendingL1;
   private final PeriodicLteIdentity periodicIdentity;
   private final DmfTrace.PowerSamples powerSamples;
   private long powerWindowSeen;
   private String previousField;
   private long previousOffset;
   private int previousValue;
   private DmfTrace.Progress progress;
   static long importLimit = 1024L * 1024 * 1024;
   long scanned;
   final LteSchedulingContext scheduling;
   private final boolean showPdschSimLabels;
   private long ulBlerSeen;
   private long ulGrantSeen;
   private long ulIpRateSeen;
   private long ulRateSeen;
   private long ulReportSeen;
   private final LteUplinkReport uplink;

   DmfTrace(Writer var1) {
      this(var1, false);
   }

   DmfTrace(Writer var1, boolean var2) {
      this.history = new ServingCellHistory();
      this.dlMcs = new RecentDlMcs();
      this.carrierMcsDisplay = new LteCarrierMcsDisplay();
      this.cellConfiguration = new LteCellConfiguration();
      this.periodicIdentity = new PeriodicLteIdentity();
      this.previousField = "";
      this.measurementWidthOffset = -1L;
      this.powerSamples = new DmfTrace.PowerSamples();
      this.pathLossSamples = new DmfTrace.PowerSamples();
      this.output = var1;
      this.showPdschSimLabels = var2;
      this.scheduling = new LteSchedulingContext(var1);
      this.carrierMcs = new LteCarrierMcsContext(var1);
      this.dlMcsWindow = new LteDlMcsWindow(var1);
      this.crcInterval = new LteCrcInterval(var1);
      this.uplink = new LteUplinkReport(var1);
   }

   private void emit(byte[] var1, int var2, long var3, LtePdschProbe var5) throws IOException {
      long var9 = var3;
      if (var2 != 0) {
         int counterSim = this.cells.counters.line(new String(var1, 0, var2, StandardCharsets.US_ASCII),
            this.live && this.elapsedClock != null ? this.elapsedClock.getAsLong() : 0L, this.output, this.live ? "mtk.live" : "nsg");
         if (var1[0] == 91) {
            String counterText = new String(var1, 0, var2, StandardCharsets.US_ASCII);
            this.emitBlerCounters(counterText, var3);
            this.catalog.accept(counterText, var3, this.psAt(var3));
         } else {
            Pattern var19 = PARAM;
            int var6 = 1;
            String recordText = new String(var1, 1, var2 - 1, StandardCharsets.US_ASCII);
            Matcher var25 = var19.matcher(recordText);
            boolean var17 = var25.find();
            String var36 = "";
            byte var26 = (byte)var6;
            if (!var17) {
               this.history.accept("", 0, 0L);
               this.finishPendingL1("");
               this.previousField = "";
               this.scheduling.boundary();
               this.carrierMcs.boundary();
               this.carrierMcsDisplay.interruptPrefix();
               this.dlMcsWindow.reset();
               this.uplink.reset();
            } else {
               do {
                  String var21 = var25.group(var26);

                  int var7;
                  try {
                     var7 = Integer.parseInt(var25.group(2));
                  } catch (NumberFormatException var24) {
                     ServingCellHistory var20 = this.history;
                     var20.accept(var36, 0, 0L);
                     this.finishPendingL1(var36);
                     this.previousField = var36;
                     this.scheduling.boundary();
                     this.carrierMcs.boundary();
                     this.carrierMcsDisplay.interruptPrefix();
                     this.dlMcsWindow.reset();
                     this.uplink.reset();
                     continue;
                  }

                  long var11;
                  if (this.live) {
                     var11 = System.currentTimeMillis();
                  } else {
                     var11 = 0L;
                  }

                  if (var21.equals("ps_id")) {
                     this.currentPs = var7;
                     this.psOffset = var3;
                     this.psHeaders++;
                  } else if (this.currentPs >= 0 && var3 - this.psOffset > PS_WINDOW_BYTES) {
                     this.currentPs = -1;
                  }
                  if (this.live && (var21.equals("qci") || var21.equals("eps_bearer_id"))) {
                     this.cells.icd.dmfBearer(var21, var7, this.currentPs, var3 + var25.start(), this.elapsedClock.getAsLong());
                  }
                  int dataPs = this.dataPs;
                  // The block head names the SIM of a counter; the last ps_id line may be of the other one.
                  int owner = counterSim >= 0 ? counterSim : this.currentPs;
                  if (dataPs >= 0 && owner >= 0 && owner != dataPs
                     && (counterSim >= 0 || CELL_FIELDS.matcher(var21).matches())) {
                     // A cell record of the other SIM's protocol stack: journal it, keep data-SIM cell state intact.
                     this.foreignPsFields++;
                     if (WANTED.matcher(var21).matches()) {
                        this.events++;
                        this.output.write("{\"timeMs\":" + var11 + ",\"source\":\"mtk.live\",\"part\":" + this.parts +
                           ",\"byteOffset\":" + var3 + ",\"field\":\"" + var21 + "\",\"value\":" + var7 +
                           ",\"ps\":" + owner + ",\"foreignPs\":true}\n");
                     }
                     continue;
                  }
                  this.scheduling.accept(var21, var7, var3, var11, this.parts, this.live);
                  this.powerMcs.accept(var21, var7, var11);
                  if (this.live && (var21.startsWith("rank_indicator") || var21.equals("lte_dl_frequency_band"))) {
                     this.cells.icd.dmfRank(var21, var7, this.elapsedClock.getAsLong());
                  }
                  if (this.live && var21.startsWith("rach_")) {
                     this.cells.icd.dmfRach(var21, var7, this.currentPs, this.elapsedClock.getAsLong());
                  }
                  long var13 = this.history.primaryObservations();
                  var17 = this.history.accept(var21, var7, var11);
                  if (this.history.primaryObservations() != var13) {
                     ServingCellHistory.Identity var37 = this.history.primaryIdentity(var11);
                     this.cellConfiguration.observePrimary(var37, var3, var11, this.parts, this.live, this.output);
                     this.periodicIdentity.observePrimary(var37, var3, var11, this.parts, this.live, this.output);
                  }

                  LteCellConfiguration var38 = this.cellConfiguration;
                  var38.accept(var21, var7, var3, var11);
                  if (!var21.equals("lte_dl_mcs") && !var21.equals("l1_ul_tput") && !var21.equals("fail_cnt")) {
                     var6 = (byte)0;
                  } else {
                     var6 = var26;
                  }

                  if (this.live && var6 != 0) {
                     var13 = this.elapsedClock.getAsLong();
                  } else {
                     var13 = 0L;
                  }

                  if (var21.equals("crc_result")) {
                     if (this.previousField.equals("j") && this.previousOffset == var9) {
                        var6 = this.previousValue;
                     } else {
                        var6 = -1;
                     }

                     this.crcInterval.observeCrc(var7, var6);
                  } else if (var21.equals("carrier_index")) {
                     this.crcInterval.observeCarrier(var7);
                  } else if (var21.equals("fail_cnt")) {
                     if (this.live) {
                        this.carrierMcsDisplay.finish(this.crcInterval.singleCarrierIndex(), this.history, var11);
                     }

                     this.crcInterval.observeCounter(var7, var3, var11, var13, this.parts, this.live);
                  }

                  boolean var18 = this.dlMcsWindow.accept(var21, var7, var3, var11, var13, this.parts, this.live);
                  if (this.live) {
                     this.carrierMcsDisplay.accept(var21, var7, var3, var11, var13, var18, this.history);
                  }

                  this.carrierMcs.accept(var21, var7, var3, var11, var13, this.parts, this.live, this.history);
                  if (var17) {
                     this.resetPowerSamples();
                     this.measurementWidthOffset = -1L;
                     this.uplink.reset();
                     this.lastUlReport = null;
                     if (this.live) {
                        this.latest.clear();
                        this.dlMcs.clear();
                     }
                  }

                  LteUplinkReport.Sample var39 = this.uplink.accept(var21, var7, var3, var11, var13, this.parts, this.live);
                  if (this.live && var39 != null) {
                     this.lastUlReport = var39;
                     this.ulReportSeen = System.nanoTime();
                  }

                  byte var29;
                  if (this.pendingL1 != null && var21.equals("l1_ul_tput")) {
                     var29 = var26;
                  } else {
                     var29 = 0;
                  }

                  this.finishPendingL1(var21);
                  if (var29 != 0) {
                     this.latest.put("l1_ul_ip_sdap_summary", var7);
                     this.ulRateSeen = System.nanoTime();
                     Writer var22 = this.output;
                     StringBuilder var23 = new StringBuilder();
                     String var40;
                     if (this.live) {
                        var40 = "{\"timeMs\":" + var11 + ",\"source\":\"mtk.live.l1_ul";
                     } else {
                        var40 = "{\"source\":\"nsg.dmf.l1_ul";
                     }

                     var22.write(
                        var23.append(var40)
                           .append("\",\"part\":")
                           .append(this.parts)
                           .append(",\"byteOffset\":")
                           .append(var3)
                           .append(",\"context\":\"ip_sdap_summary\",\"rawValue\":")
                           .append(var7)
                           .append("}\n")
                           .toString()
                     );
                  }

                  if (var21.equals("ul_bler")) {
                     this.ulBlerSeen = System.nanoTime();
                  }

                  if (var21.equals("ul_grant")) {
                     this.ulGrantSeen = System.nanoTime();
                  }

                  if (var21.equals("ip_sdap_ul_tput")) {
                     this.ulIpRateSeen = System.nanoTime();
                  }

                  label207: {
                     switch (var21.hashCode()) {
                        case 641168931:
                           if (var21.equals("lte_power")) {
                              var29 = (byte)2;
                              break label207;
                           }
                           break;
                        case 1344147141:
                           if (var21.equals("lte_power[0]")) {
                              var29 = (byte)0;
                              break label207;
                           }
                           break;
                        case 1629607070:
                           if (var21.equals("lte_pathloss[0]")) {
                              var29 = var26;
                              break label207;
                           }
                           break;
                        case 1720723178:
                           if (var21.equals("lte_pathloss")) {
                              var29 = (byte)3;
                              break label207;
                           }
                     }

                     var29 = (byte)-1;
                  }

                  switch (var29) {
                     case 0:
                        this.indexedPowerSeen = System.nanoTime();
                        this.powerSamples.add(var7);
                        break;
                     case 1:
                        this.indexedPathLossSeen = System.nanoTime();
                        this.pathLossSamples.add(var7);
                        break;
                     case 2:
                        this.powerSamples.reportedTotal = var7;
                        break;
                     case 3:
                        this.pathLossSamples.reportedTotal = var7;
                  }

                  if (var21.equals("dl_bler0")) {
                     var5.clearPending();
                  }

                  if (var21.equals("l1_dl_tput")) {
                     DmfTrace.L1Record var41 = new DmfTrace.L1Record(var7, var3, var11);
                     if (this.previousField.equals("dl_bler0")) {
                        this.writeL1(var41, "bler_report");
                        int previousBler = this.previousValue;
                        long var15 = this.previousOffset;
                        if (this.live) {
                           var9 = this.elapsedClock.getAsLong();
                        } else {
                           var9 = 0L;
                        }

                        ServingCellHistory var42 = this.history;
                        var5.observeText(previousBler, var7, var15, var3, var11, var9, var42);
                     } else if (this.previousField.equals("ip_sdap_ul_tput")) {
                        this.pendingL1 = var41;
                     } else {
                        this.writeL1(var41, "unclassified");
                     }
                  }

                  var9 = var3;
                  if (var21.equals("power") && this.previousField.equals("path_loss")) {
                     this.writePowerWindow(this.previousValue, var7, var3, var11);
                  }

                  if (var21.equals("cell_measurement_bw")) {
                     this.measurementWidthOffset = var3;
                     this.measurementWidthCode = var7;
                  } else if (var21.equals("bw_lte")) {
                     this.writeBandwidthCandidate(var7, var3, var11);
                  }

                  byte var32;
                  if (var21.equals("cqi_codeword_0") && this.previousField.equals("rank_indicator")) {
                     var32 = var26;
                  } else {
                     var32 = 0;
                  }

                  int var8 = this.previousValue;
                  this.previousField = var21;
                  this.previousValue = var7;
                  this.previousOffset = var3;
                  if (WANTED.matcher(var21).matches()) {
                     this.periodicIdentity.accept(var21, var7, var3, var11);
                     if (this.live && var21.equals("lte_dl_mcs")) {
                        this.dlMcs.add(var7, System.nanoTime() / 1000000L);
                     }

                     if (!this.live
                        || !var21.equals("servindex")
                           && !var21.equals("physical_cell_id")
                           && !var21.equals("serv_earfcn")
                           && !var21.equals("rank_indicator")
                           && !var21.equals("cqi_codeword_0")) {
                        this.latest.put(var21, var7);
                     }

                     if (this.live && var32 != 0) {
                        this.latest.put("rank_indicator", var8);
                        this.latest.put("cqi_codeword_0", var7);
                     }

                     this.events++;
                     Writer var46 = this.output;
                     StringBuilder var47 = new StringBuilder();
                     String var43;
                     if (this.live) {
                        var43 = "{\"timeMs\":" + var11 + ",\"source\":\"mtk.live";
                     } else {
                        var43 = "{\"source\":\"nsg.dmf";
                     }

                     StringBuilder var44 = var47.append(var43).append("\",\"part\":").append(this.parts).append(",\"byteOffset\":");
                     var9 = var3;
                     var46.write(var44.append(var3).append(",\"field\":\"").append(var21).append("\",\"value\":").append(var7)
                        .append(this.live && this.currentPs >= 0 ? ",\"ps\":" + this.currentPs : "").append("}\n").toString());
                     ServingCellHistory.Measurement var45 = this.history.takeMeasurement();
                     if (var45 != null) {
                        this.writeMeasurement(var45, var3);
                     }
                  }
               } while (var25.find());
            }
            this.catalog.accept(recordText, var3, this.psAt(var3));
         }
      }
   }

   private void emitBlerCounters(String var1, long var2) throws IOException {
      Matcher var13 = BLER_COUNTERS.matcher(var1);
      if (var13.matches()) {
         boolean var8 = true;

         int var4;
         int var5;
         int var6;
         int var7;
         try {
            var5 = Integer.parseInt(var13.group(1));
            var7 = Integer.parseInt(var13.group(2));
            var6 = Integer.parseInt(var13.group(3));
            var4 = Integer.parseInt(var13.group(4));
         } catch (NumberFormatException var12) {
            return;
         }

         Long var14;
         if (var4 > 0) {
            var14 = var6 * 100L / var4;
         } else {
            var14 = null;
         }

         Writer var10 = this.output;
         StringBuilder var11 = new StringBuilder();
         String var9;
         if (this.live) {
            var9 = "{\"source\":\"mtk.live.lte_bler_counter\",\"timeMs\":"
               + System.currentTimeMillis()
               + ",\"receivedElapsedMs\":"
               + this.elapsedClock.getAsLong();
         } else {
            var9 = "{\"source\":\"nsg.dmf.lte_bler_counter\"";
         }

         StringBuilder var15 = var11.append(var9)
            .append(",\"part\":")
            .append(this.parts)
            .append(",\"byteOffset\":")
            .append(var2)
            .append(",\"psRaw\":")
            .append(var5)
            .append(",\"blerMeanRaw\":")
            .append(var7)
            .append(",\"failedCount\":")
            .append(var6)
            .append(",\"totalCount\":")
            .append(var4)
            .append(",\"calculatedPercentFloor\":")
            .append(var14)
            .append(",\"formulaMatches\":");
         if (var14 == null || var6 > var4 || var14 != var7) {
            var8 = false;
         }

         var10.write(var15.append(var8).append("}\n").toString());
         this.blerCounterReports++;
      }
   }

   private void finishPendingL1(String var1) throws IOException {
      if (this.pendingL1 != null) {
         DmfTrace.L1Record var2 = this.pendingL1;
         if (var1.equals("l1_ul_tput")) {
            var1 = "ip_sdap_summary";
         } else {
            var1 = "unclassified";
         }

         this.writeL1(var2, var1);
         this.pendingL1 = null;
      }
   }

   private void part(InputStream var1, boolean var2) throws IOException {
      InputStream var5 = var1;
      if (var2) {
         var5 = new GZIPInputStream(var1);
      }

      byte[] signature = new byte[4];
      int got = 0;
      while (got < 4) {
         int r = var5.read(signature, got, 4 - got);
         if (r < 0) break;
         got += r;
      }
      boolean rawMtk = got == 4 && (signature[0] & 255) == 0xac && (signature[1] & 255) == 0xca
         && (signature[2] & 255) == 0xef && (signature[3] & 255) == 0x10;
      if (rawMtk) {
         // Radio Lab raw-*.bin.gz: the modem stream as captured, block marker included.
         var5 = new java.io.SequenceInputStream(new java.io.ByteArrayInputStream(signature), var5);
      } else if (got != 4 || signature[0] != 33 || signature[1] != 78 || signature[2] != 83 || signature[3] != 71) {
         throw new IOException("Нет сигнатуры !NSG");
      }

      this.parts++;
      cells.icd.imported.tick(-1);
      this.history = new ServingCellHistory();
      this.previousField = "";
      this.resetPowerSamples();
      this.uplink.reset();
      this.cellConfiguration.reset();
      this.periodicIdentity.reset();
      this.measurementWidthOffset = -1L;
      this.scan((InputStream)var5, rawMtk ? 0L : 4L, var2);
   }

   private void publish(LtePdschProbe var1) throws IOException {
      long var4 = System.currentTimeMillis();
      long var8 = System.nanoTime();
      LinkedHashMap var13 = new LinkedHashMap<>(this.latest);
      if (var8 - this.ulRateSeen > 5000000000L) {
         var13.remove("l1_ul_ip_sdap_summary");
      }

      if (var8 - this.ulBlerSeen > 5000000000L) {
         var13.remove("ul_bler");
      }

      if (var8 - this.ulGrantSeen > 5000000000L) {
         var13.remove("ul_grant");
      }

      if (var8 - this.ulIpRateSeen > 5000000000L) {
         var13.remove("ip_sdap_ul_tput");
      }

      if (var8 - this.powerWindowSeen > 10000000000L) {
         var13.remove("lte_window_power_code");
         var13.remove("lte_window_path_loss_code");
      }

      if (var8 - this.indexedPowerSeen > 10000000000L) {
         var13.remove("lte_power[0]");
      }

      if (var8 - this.indexedPathLossSeen > 10000000000L) {
         var13.remove("lte_pathloss[0]");
      }

      ServingCellHistory.Identity var14 = this.history.primaryIdentity(var4);
      PeriodicLteIdentity.Sample var15 = this.periodicIdentity.forPrimary(var14);
      LteCellConfiguration.Sample var12 = this.cellConfiguration.forPrimary(var14);
      if (var12 != null && var12.network != null && var15 != null && !var12.network.sameCell(var15.network)) {
         var12 = null;
      }

      long var2 = this.elapsedClock.getAsLong();
      DmfTrace.Progress var18 = this.progress;
      long var10 = this.scanned;
      long var6 = this.events;
      String var17 = this.history.display();
      String var16 = this.history.carrierSummary(var4) + this.carrierMcsDisplay.display(this.history, var4, var2);
      String var19 = this.dlMcs.display(var8 / 1000000L);
      String var20 = var1.display(this.history, var4, var2, this.showPdschSimLabels);
      LteUplinkReport.Sample var21;
      if (var8 - this.ulReportSeen <= 5000000000L) {
         var21 = this.lastUlReport;
      } else {
         var21 = null;
      }

      var18.update(var10, var6, var13, var17, var16, var19, var20, var21, var14, var12, var15, this.history.secondaryIdentities(var4));
   }

   private void resetPowerSamples() {
      this.powerSamples.reset();
      this.pathLossSamples.reset();
   }

   private void scan(InputStream src, long offset, boolean recoverGzip) throws IOException {
      crcInterval.reset();
      long eventsAtStart = events, blerAtStart = blerCounterReports;
      long nextUpdate = 0;
      ShortEnvelopeProbe probe = new ShortEnvelopeProbe();
      LtePdschProbe pdsch = new LtePdschProbe(output, parts, live);
      byte[] buf = new byte[65536], line = new byte[385];
      long start = 0;
      int matched = 0, length = -1, n;
      while (true) {
         cells.mipc.flush(output, live ? "mtk.live" : "nsg");
         cells.meas.flush(output, live ? "mtk.live" : "nsg");
         cells.icd.flush(output, live ? "mtk.live" : "nsg");
         cells.icdNative.flush(output, live ? "mtk.live" : "nsg");
         cells.nrCheck.flush(output, live ? "mtk.live" : "nsg");
         cells.caCheck.flush(output, live ? "mtk.live" : "nsg");
         cells.ota.move.flush(output, live ? "mtk.live" : "nsg");
         cells.linkCheck.flush(output, live ? "mtk.live" : "nsg");
         cells.em.flush(output, live ? "mtk.live" : "nsg");
         cells.em.voice.flush(output, live ? "mtk.live" : "nsg");
         cells.emGsm.flush(output, live ? "mtk.live" : "nsg");
         cells.emUmts.flush(output, live ? "mtk.live" : "nsg");
         cells.emAsked.flush(output, live ? "mtk.live" : "nsg");
         cells.emNet.flush(output, live ? "mtk.live" : "nsg");
         cells.emVolte.flush(output, live ? "mtk.live" : "nsg");
         cells.gsm.flush(output, live ? "mtk.live" : "nsg");
         cells.gsmIdle.flush(output, live ? "mtk.live" : "nsg");
         cells.rat.flush(output, live ? "mtk.live" : "nsg");
         cells.ota.flush(output, live ? "mtk.live" : "nsg");
         cells.host.flush(output, live ? "mtk.live" : "nsg");
         cells.sip.flush(output, live ? "mtk.live" : "nsg");
         cells.dsp.flushTx(output, live);
         try {
            n = src.read(buf);
         } catch (EOFException truncated) {
            if (!recoverGzip || events + blerCounterReports == eventsAtStart + blerAtStart) throw truncated;
            incompleteGzipParts++;
            output.write("{\"source\":\"nsg.import_warning\",\"part\":" + parts +
               ",\"byteOffset\":" + offset + ",\"reason\":\"incomplete_gzip\"}\n");
            break;
         }
         if (n == -1) break;
         if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
         scanned += n;
         // A file could be a decompression bomb; the live stream is as long as the capture (1 GiB went by in 225 s).
         if (!live && scanned > importLimit) throw new IOException("Лимит распаковки 1 ГиБ");
         cellClockMs = live && elapsedClock != null ? elapsedClock.getAsLong() : offset;
         cells.dsp.maybeWrite(output, live ? "mtk.live.l1_lte" : "nsg.l1_lte", cellClockMs, live ? 1000L : 4000000L, live);
         for (int i = 0; i < n; i++, offset++) {
            int c = buf[i] & 255;
            cellOffset = offset;
            cells.accept(c, cellClockMs, cellSink);
            probe.accept(c);
            pdsch.acceptByte(c, offset);
            if (length >= 0) {
               if (c == 0) {
                  emit(line, length, start, pdsch);
                  length = -1;
               } else if (length == 0 && c != ' ' && c != '[') {
                  length = -1;
               } else if (c >= 32 && c <= 126 && length != line.length) {
                  line[length++] = (byte) c;
               } else {
                  if (line[0] == ' ') {
                     finishPendingL1("");
                     previousField = "";
                     scheduling.boundary();
                     carrierMcs.boundary();
                     carrierMcsDisplay.interruptPrefix();
                     dlMcsWindow.reset();
                     uplink.reset();
                  }
                  length = -1;
               }
            } else if (c == PREFIX[matched]) {
               if (++matched == PREFIX.length) {
                  matched = 0;
                  length = 0;
                  start = offset - PREFIX.length + 1;
               }
            } else {
               matched = c == PREFIX[0] ? 1 : 0;
            }
         }
         if (live && System.nanoTime() >= nextUpdate) {
            probe.writeLiveInterval(output);
            publish(pdsch);
            nextUpdate = System.nanoTime() + 500000000L;
         }
      }
      finishPendingL1("");
      scheduling.boundary();
      carrierMcs.boundary();
      dlMcsWindow.reset();
      if (live) probe.writeLiveInterval(output);
      probe.writeSummary(output, live, parts);
      pdsch.writeSummary();
      if (live) publish(pdsch);
   }

   private void writeBandwidthCandidate(int var1, long var2, long var4) throws IOException {
      boolean var8 = this.previousField.equals("lte_dl_frequency_band");
      boolean var7 = true;
      boolean var6;
      if (var8 && var2 - this.previousOffset <= 256L) {
         var6 = true;
      } else {
         var6 = false;
      }

      if (this.measurementWidthOffset < 0L || var2 - this.measurementWidthOffset > 4096L) {
         var7 = false;
      }

      ServingCellHistory.Identity var12 = this.history.primaryIdentity(var4);
      Writer var11 = this.output;
      StringBuilder var10 = new StringBuilder();
      String var9;
      if (this.live) {
         var9 = "{\"source\":\"mtk.live.lte_bandwidth_candidate\",\"timeMs\":" + var4;
      } else {
         var9 = "{\"source\":\"nsg.dmf.lte_bandwidth_candidate\"";
      }

      StringBuilder var13 = var10.append(var9)
         .append(",\"part\":")
         .append(this.parts)
         .append(",\"byteOffset\":")
         .append(var2)
         .append(",\"bwLteCode\":")
         .append(var1)
         .append(",\"reportBandCode\":");
      String var19 = "null";
      if (var6) {
         var9 = Integer.toString(this.previousValue);
      } else {
         var9 = "null";
      }

      var13 = var13.append(var9).append(",\"nearbyMeasurementBandwidthCode\":");
      if (var7) {
         var9 = Integer.toString(this.measurementWidthCode);
      } else {
         var9 = "null";
      }

      var13 = var13.append(var9).append(",\"nearbyMeasurementByteOffset\":");
      if (var7) {
         var9 = Long.toString(this.measurementWidthOffset);
      } else {
         var9 = "null";
      }

      var13 = var13.append(var9).append(",\"observedPrimaryEarfcn\":");
      if (var12 == null) {
         var9 = "null";
      } else {
         var9 = Integer.toString(var12.earfcn);
      }

      var13 = var13.append(var9).append(",\"observedPrimaryPci\":");
      if (var12 == null) {
         var9 = var19;
      } else {
         var9 = Integer.toString(var12.pci);
      }

      var11.write(var13.append(var9).append("}\n").toString());
      this.bandwidthCandidates++;
   }

   private void writeL1(DmfTrace.L1Record var1, String var2) throws IOException {
      this.latest.put("l1_dl_" + var2, var1.value);
      Writer var5 = this.output;
      StringBuilder var4 = new StringBuilder();
      String var3;
      if (this.live) {
         var3 = "{\"timeMs\":" + var1.receivedMs + ",\"source\":\"mtk.live.l1_dl";
      } else {
         var3 = "{\"source\":\"nsg.dmf.l1_dl";
      }

      var5.write(
         var4.append(var3)
            .append("\",\"part\":")
            .append(this.parts)
            .append(",\"byteOffset\":")
            .append(var1.offset)
            .append(",\"context\":\"")
            .append(var2)
            .append("\",\"rawValue\":")
            .append(var1.value)
            .append("}\n")
            .toString()
      );
   }

   private void writeMeasurement(ServingCellHistory.Measurement var1, long var2) throws IOException {
      if (var1.index == 0) cells.meas.dataServing(this.dataPs, var1.earfcn, var1.pci);
      Writer var5 = this.output;
      StringBuilder var6 = new StringBuilder();
      String var4;
      if (this.live) {
         var4 = "{\"timeMs\":" + var1.receivedMs + ",\"source\":\"mtk.live.carrier";
      } else {
         var4 = "{\"source\":\"nsg.dmf.carrier";
      }

      var5.write(
         var6.append(var4)
            .append("\",\"part\":")
            .append(this.parts)
            .append(",\"byteOffset\":")
            .append(var2)
            .append(",\"servindex\":")
            .append(var1.index)
            .append(",\"pci\":")
            .append(var1.pci)
            .append(",\"earfcn\":")
            .append(var1.earfcn)
            .append(",\"serv_rsrp\":")
            .append(var1.rsrp)
            .append(",\"serv_rsrq\":")
            .append(var1.rsrq)
            .append(",\"serv_rssnr\":")
            .append(var1.sinr)
            .append(",\"rsrp_dbm_estimate\":")
            .append(var1.rsrpEstimateDbm())
            .append(",\"rsrp_quality\":\"")
            .append(var1.rsrpQuality())
            .append("\"}\n")
            .toString()
      );
      this.carrierMeasurements++;
   }

   private void writePowerWindow(int var1, int var2, long var3, long var5) throws IOException {
      this.latest.put("lte_window_path_loss_code", var1);
      this.latest.put("lte_window_power_code", var2);
      this.powerWindowSeen = System.nanoTime();
      Writer var9 = this.output;
      StringBuilder var10 = new StringBuilder();
      String var8;
      if (this.live) {
         var8 = "{\"timeMs\":" + var5 + ",\"source\":\"mtk.live.lte_power_window";
      } else {
         var8 = "{\"source\":\"nsg.dmf.lte_power_window";
      }

      StringBuilder var11 = var10.append(var8)
         .append("\",\"part\":")
         .append(this.parts)
         .append(",\"byteOffset\":")
         .append(var3)
         .append(",\"pathLossCode\":")
         .append(var1)
         .append(",\"powerCode\":")
         .append(var2)
         .append(",\"powerSamples\":")
         .append(this.powerSamples.json())
         .append(",\"pathLossSamples\":")
         .append(this.pathLossSamples.json())
         .append(",\"sampleMeansMatch\":");
      boolean var7;
      if (this.powerSamples.count == this.pathLossSamples.count && this.powerSamples.matches(var2) && this.pathLossSamples.matches(var1)) {
         var7 = true;
      } else {
         var7 = false;
      }

      var9.write(var11.append(var7).append("}\n").toString());
      this.resetPowerSamples();
   }

   void live(InputStream var1, LongSupplier var2, DmfTrace.Progress var3) throws IOException {
      this.live = true;
      this.elapsedClock = var2;
      this.progress = var3;
      this.scan(var1, 0L, false);
      this.catalog.write(this.output, true);
      this.output.flush();
   }

   private int psAt(long offset) {
      return this.currentPs >= 0 && offset - this.psOffset <= PS_WINDOW_BYTES ? this.currentPs : -1;
   }

   String importSummary() {
      return "Частей: " + parts + " · LTE ICD: " + cells.icd.lteRows + " · DMF: " + events + " · BLER: " + blerCounterReports;
   }

   String importDetails() {
      return cells.icd.imported.summary() + (latest.isEmpty() ? "" : "\n\nПоследнее значение поля в порядке чтения файла\n");
   }

   void read(InputStream var1) throws IOException {
      cells.icd.imported = new IcdScan.ImportDl();
      BufferedInputStream var8 = new BufferedInputStream(var1);
      var8.mark(4);
      int var3 = var8.read();
      int var4 = var8.read();
      var8.reset();
      boolean var5 = true;
      int var2 = 0;
      if (var3 == 80 && var4 == 75) {
         ZipInputStream var9 = new ZipInputStream(var8);

         while (true) {
            ZipEntry var6 = var9.getNextEntry();
            if (var6 == null) {
               break;
            }

            if (++var2 > 32) {
               throw new IOException("Слишком много частей в архиве");
            }

            String var7 = var6.getName().toLowerCase(Locale.ROOT);
            if (var6.isDirectory() || !var7.endsWith(".log") && !var7.endsWith(".log.gz")) {
               throw new IOException("В архиве ожидаются только файлы .log или .log.gz");
            }

            this.part(var9, var7.endsWith(".gz"));
            var9.closeEntry();
         }
      } else {
         if (var3 != 31 || var4 != 139) {
            var5 = false;
         }

         this.part(var8, var5);
      }

      this.catalog.write(this.output, false);
      if (this.events == 0L && this.blerCounterReports == 0L && cells.icd.lteRows == 0) {
         throw new IOException("Не найдены поддерживаемые данные LTE ICD, DMF или BLER");
      } else {
         this.output.flush();
      }
   }

   private static final class L1Record {
      final long offset;
      final long receivedMs;
      final int value;

      L1Record(int var1, long var2, long var4) {
         this.value = var1;
         this.offset = var2;
         this.receivedMs = var4;
      }
   }

   private static final class PowerSamples {
      long count;
      int max;
      int min;
      Integer reportedTotal;
      long sum;

      private PowerSamples() {
      }

      void add(int var1) {
         long var2 = this.count++;
         if (var2 == 0L) {
            this.min = var1;
            this.max = var1;
         } else {
            this.min = Math.min(this.min, var1);
            this.max = Math.max(this.max, var1);
         }

         this.sum += var1;
      }

      String json() {
         StringBuilder var2 = new StringBuilder().append("{\"count\":").append(this.count);
         String var1;
         if (this.count == 0L) {
            var1 = "";
         } else {
            var1 = ",\"minCode\":" + this.min + ",\"maxCode\":" + this.max + ",\"sumCode\":" + this.sum;
         }

         return var2.append(var1).append(",\"reportedTotalCode\":").append(this.reportedTotal).append("}").toString();
      }

      boolean matches(int var1) {
         boolean var2;
         if (this.count > 0L && this.reportedTotal != null && this.sum == this.reportedTotal.intValue() && this.sum / this.count == var1) {
            var2 = true;
         } else {
            var2 = false;
         }

         return var2;
      }

      void reset() {
         this.count = 0L;
         this.sum = 0L;
         this.reportedTotal = null;
      }
   }

   interface Progress {
      void update(
         long var1,
         long var3,
         Map<String, Integer> var5,
         String var6,
         String var7,
         String var8,
         String var9,
         LteUplinkReport.Sample var10,
         ServingCellHistory.Identity var11,
         LteCellConfiguration.Sample var12,
         PeriodicLteIdentity.Sample var13,
         Map<Integer, ServingCellHistory.Identity> var14
      ) throws IOException;
   }
}
