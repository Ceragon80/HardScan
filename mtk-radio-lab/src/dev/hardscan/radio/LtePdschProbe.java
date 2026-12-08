package dev.hardscan.radio;

import java.io.IOException;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.StringJoiner;

final class LtePdschProbe {
   private static final int BLER_OFFSET = 83;
   private static final long DISPLAY_AGE_MS = 5000L;
   private static final byte[] HANDLER = "[Custom DMF][PS #] xiaomi_lte_pdsch_throughput_handler".getBytes(StandardCharsets.US_ASCII);
   private static final int L1_OFFSET = 79;
   private static final long MAX_DISTANCE = 1024L;
   private static final int PAYLOAD_END = 86;
   private static final long PDSCH_FORMAT = 376861L;
   private static final long PDSCH_PS2_FORMAT = 376862L;
   private static final int[] PREFIX = new int[]{0, 248, 248, 56, 0, 176, 3};
   private static final int TAG_OFFSET = 77;
   private static final long UNMATCHED_DISTANCE = 4096L;
   private long blerOffset;
   private final int[] candidate = new int[87];
   private long candidateOffset;
   private long elapsedMs;
   private long exported;
   private int handlerMatched;
   private long handlerOffset;
   private int handlerPs;
   private final LtePdschProbe.Sample[] latest = new LtePdschProbe.Sample[4];
   private final LtePdschProbe.Sample[] latestPs2 = new LtePdschProbe.Sample[4];
   private final boolean live;
   private long mismatches;
   private long nearText;
   private final ServingCellHistory.Identity[] observedCarriers = new ServingCellHistory.Identity[3];
   private long otherFormats;
   private final Writer output;
   private final int part;
   private int pendingHandlerPs;
   private int prefixMatched;
   private boolean seenPs2;
   private long signatures;
   private int textBler;
   private long textHandlerOffset;
   private int textHandlerPs;
   private int textL1;
   private long textOffset;
   private long textPairs;
   private long timeMs;
   private LtePdschProbe.Unmatched unmatched;

   LtePdschProbe(Writer var1, int var2, boolean var3) {
      this.candidateOffset = -1L;
      this.textOffset = -1L;
      this.handlerOffset = -1L;
      this.textHandlerOffset = -1L;
      this.output = var1;
      this.part = var2;
      this.live = var3;
   }

   private void appendSamples(
      StringJoiner var1, LtePdschProbe.Sample[] var2, ServingCellHistory var3, ServingCellHistory.Identity var4, long var5, long var7, boolean var9
   ) {
      for (int var10 = 0; var10 < var2.length; var10++) {
         LtePdschProbe.Sample var12 = var2[var10];
         if (var12 != null && var7 - var12.elapsedMs < 5000L && (var9 || this.seenPs2 || var12.primary == var4)) {
            ServingCellHistory.Identity var13 = var12.observed;
            String var11 = "Тег " + var10;
            if (!var9 || var12.ps != 1 && var12.ps != 2) {
               if ((var9 || this.seenPs2) && var12.ps >= 0) {
                  var11 = "PS " + var12.ps + " · тег " + var10;
               } else if (!var9 && !this.seenPs2 && var13 != null) {
                  if (var3.carrierIdentity(var10, var5) != var13) {
                     continue;
                  }

                  if (var10 == 0) {
                     var11 = "PCC";
                  } else {
                     var11 = "SCC " + var10;
                  }

                  var11 = var11 + " · EARFCN " + var13.earfcn + " · PCI " + var13.pci;
               }
            } else {
               var11 = "SIM " + var12.ps + " · PS " + var12.ps + " · тег " + var10;
            }

            var1.add(String.format(Locale.ROOT, "%s · BLER код %d · L1 ≈ %.3f Мбит/с", var11, var12.bler, var12.l1 / 1000000.0));
         }
      }
   }

   private void checkCandidate() throws IOException {
      if (this.unsignedInt(39) != 376861L || this.unsignedInt(51) != 376861L || this.unsignedInt(67) != 65548L || this.unsignedInt(71) != 0L) {
         this.otherFormats++;
      } else if (this.textHandlerOffset < 0L || this.textHandlerPs != 2) {
         long var2 = this.unsignedInt(79);
         int var1 = this.candidate[83] | this.candidate[84] << 8 | this.candidate[85] << 16;
         if (var2 == this.textL1 && (var1 & 127) == this.textBler) {
            this.writeCandidate(this.candidateOffset, 376861L, this.candidate[77] >> 6, var1, var2);
         } else {
            this.mismatches++;
         }
      }
   }

   private String handlerContext() {
      String var1;
      if (this.textHandlerOffset < 0L) {
         var1 = "";
      } else {
         var1 = ",\"handlerPsRaw\":" + this.textHandlerPs + ",\"handlerByteOffset\":" + this.textHandlerOffset;
      }

      return var1;
   }

   private void observeHandler(int var1, long var2) {
      byte var6 = HANDLER[this.handlerMatched];
      byte var5 = 1;
      byte var4 = 1;
      if (var6 == 35) {
         if (var1 < 48 || var1 > 57) {
            byte var7;
            if (var1 == HANDLER[0]) {
               var7 = var4;
            } else {
               var7 = 0;
            }

            this.handlerMatched = var7;
            return;
         }

         this.pendingHandlerPs = var1 - 48;
      } else if (var1 != var6) {
         byte var9;
         if (var1 == HANDLER[0]) {
            var9 = var5;
         } else {
            var9 = 0;
         }

         this.handlerMatched = var9;
         return;
      }

      var1 = this.handlerMatched + 1;
      this.handlerMatched = var1;
      if (var1 == HANDLER.length) {
         this.handlerMatched = 0;
         this.handlerPs = this.pendingHandlerPs;
         if (this.handlerPs == 2) {
            this.seenPs2 = true;
         }

         this.handlerOffset = var2 - HANDLER.length + 1L;
      }
   }

   private String source(String var1) {
      StringBuilder var3 = new StringBuilder().append("{\"source\":\"");
      String var2;
      if (this.live) {
         var2 = "mtk.live.";
      } else {
         var2 = "nsg.dmf.";
      }

      return var3.append(var2).append(var1).append("\",\"part\":").append(this.part).toString();
   }

   private long unsignedInt(int var1) {
      return this.candidate[var1] | (long)this.candidate[var1 + 1] << 8 | (long)this.candidate[var1 + 2] << 16 | (long)this.candidate[var1 + 3] << 24;
   }

   private void writeCandidate(long var1, long var3, int var5, int var6, long var7) throws IOException {
      int var10 = var6 & 127;
      int var9;
      if (this.textHandlerOffset < 0L) {
         var9 = -1;
      } else {
         var9 = this.textHandlerPs;
      }

      ServingCellHistory.Identity var12;
      if (!this.seenPs2 && var5 < this.observedCarriers.length) {
         var12 = this.observedCarriers[var5];
      } else {
         var12 = null;
      }

      Writer var15 = this.output;
      StringBuilder var16 = new StringBuilder().append(this.source("lte_pdsch_candidate"));
      boolean var11 = this.live;
      String var14 = "";
      String var13;
      if (var11) {
         var13 = ",\"timeMs\":" + this.timeMs + ",\"receivedElapsedMs\":" + this.elapsedMs;
      } else {
         var13 = "";
      }

      var16 = var16.append(var13)
         .append(",\"byteOffset\":")
         .append(var1)
         .append(",\"textBlerByteOffset\":")
         .append(this.blerOffset)
         .append(",\"textL1ByteOffset\":")
         .append(this.textOffset)
         .append(",\"tagRaw\":")
         .append(var5)
         .append(this.handlerContext())
         .append(",\"dlBlerCode\":")
         .append(var10)
         .append(",\"l1DlRaw\":")
         .append(var7)
         .append(",\"blerAuxRaw\":")
         .append(var6 >>> 7 & 127)
         .append(",\"blerCountCandidateRaw\":")
         .append(var6 >>> 14);
      if (var12 == null) {
         var13 = var14;
      } else {
         var13 = ",\"observedEarfcn\":" + var12.earfcn + ",\"observedPci\":" + var12.pci;
      }

      var15.write(var16.append(var13).append(",\"formatRaw\":").append(var3).append("}\n").toString());
      if (this.live && (this.seenPs2 || this.observedCarriers[0] != null)) {
         LtePdschProbe.Sample[] var18;
         if (var9 == 2) {
            var18 = this.latestPs2;
         } else {
            var18 = this.latest;
         }

         var18[var5] = new LtePdschProbe.Sample(var10, var7, this.elapsedMs, this.observedCarriers[0], var12, var9);
      }

      this.exported++;
      this.unmatched = null;
      this.textOffset = -1L;
   }

   private void writeUnmatched() throws IOException {
      if (this.unmatched != null) {
         if (this.live && this.textL1 != 0) {
            this.output
               .write(
                  this.source("lte_pdsch_unmatched")
                     + ",\"timeMs\":"
                     + this.timeMs
                     + ",\"receivedElapsedMs\":"
                     + this.elapsedMs
                     + ",\"textBlerByteOffset\":"
                     + this.blerOffset
                     + ",\"textL1ByteOffset\":"
                     + this.textOffset
                     + ",\"dlBlerCode\":"
                     + this.textBler
                     + ",\"l1DlRaw\":"
                     + this.textL1
                     + this.handlerContext()
                     + ",\"bytesScanned\":"
                     + this.unmatched.bytes
                     + ",\"framePrefixCount\":"
                     + this.unmatched.frames
                     + ",\"valueMatchCount\":"
                     + this.unmatched.matches
                     + ",\"valueWithBlerMatchCount\":"
                     + this.unmatched.sameBler
                     + ",\"hits\":["
                     + this.unmatched.hits
                     + "]}\n"
               );
            this.unmatched = null;
         } else {
            this.unmatched = null;
         }
      }
   }

   void acceptByte(int var1, long var2) throws IOException {
      this.observeHandler(var1, var2);
      if (this.unmatched != null) {
         if (var2 - this.textOffset > 4096L) {
            this.writeUnmatched();
         } else {
            this.unmatched.accept(var1, var2, this.textL1, this.textBler);
            if (this.textHandlerOffset >= 0L && this.textHandlerPs == 2 && this.unmatched.matchesPs2(var2, this.textOffset, this.textL1, this.textBler)) {
               this.writeCandidate(this.unmatched.lastPrefix, 376862L, this.unmatched.tagAt77, this.unmatched.packedBler(), this.textL1);
               this.candidateOffset = -1L;
            }
         }
      }

      if (this.candidateOffset >= 0L) {
         int var4 = (int)(var2 - this.candidateOffset);
         this.candidate[var4] = var1;
         if (var4 == 86) {
            this.checkCandidate();
            this.candidateOffset = -1L;
         }
      }

      int var5 = PREFIX[this.prefixMatched];
      byte var9 = 1;
      if (var1 != var5) {
         byte var7;
         if (var1 == PREFIX[0]) {
            var7 = var9;
         } else {
            var7 = 0;
         }

         this.prefixMatched = var7;
      } else {
         var1 = this.prefixMatched + 1;
         this.prefixMatched = var1;
         if (var1 == PREFIX.length) {
            this.prefixMatched = 0;
            this.signatures++;
            var2 = var2 - PREFIX.length + 1L;
            if (this.textOffset >= 0L && var2 > this.textOffset && var2 - this.textOffset <= 1024L) {
               this.candidateOffset = var2;
               this.nearText++;
            }
         }
      }
   }

   void clearPending() throws IOException {
      this.writeUnmatched();
      this.candidateOffset = -1L;
      this.textOffset = -1L;
   }

   String display(ServingCellHistory var1, long var2, long var4, boolean var6) {
      ServingCellHistory.Identity var8 = var1.primaryIdentity(var2);
      String var7;
      if (var6) {
         var7 = "\nPDSCH DL · по потокам модема\n";
      } else if (this.seenPs2) {
         var7 = "\nPDSCH DL · по метке PS\n";
      } else {
         var7 = "\nPDSCH DL · по наблюдаемому индексу\n";
      }

      StringJoiner var9 = new StringJoiner("\n", var7, "\n");
      var9.setEmptyValue("");
      this.appendSamples(var9, this.latest, var1, var8, var2, var4, var6);
      this.appendSamples(var9, this.latestPs2, var1, var8, var2, var4, var6);
      return var9.toString();
   }

   void observeText(int var1, int var2, long var3, long var5, long var7, long var9, ServingCellHistory var11) {
      this.textPairs++;
      this.candidateOffset = -1L;
      if (var1 < 0 || var1 > 127 || var2 < 0) {
         var5 = -1L;
      }

      this.textOffset = var5;
      this.textBler = var1;
      this.textL1 = var2;
      this.blerOffset = var3;
      this.timeMs = var7;
      this.elapsedMs = var9;
      if (this.handlerOffset >= 0L && this.handlerOffset < var3 && var3 - this.handlerOffset <= 512L) {
         var3 = this.handlerOffset;
      } else {
         var3 = -1L;
      }

      this.textHandlerOffset = var3;
      this.textHandlerPs = this.handlerPs;
      this.handlerOffset = -1L;
      var3 = this.textHandlerOffset;
      byte var12 = 0;
      boolean var15;
      if (var3 >= 0L && this.textHandlerPs == 2) {
         var15 = true;
      } else {
         var15 = false;
      }

      LtePdschProbe.Unmatched var13;
      var3 = this.textOffset;
      Object var14 = null;
      var13 = (LtePdschProbe.Unmatched)var14;
      label42:
      if (var3 >= 0L) {
         if (!this.live || var2 <= 0) {
            var13 = (LtePdschProbe.Unmatched)var14;
            if (!var15) {
               break label42;
            }
         }

         var13 = new LtePdschProbe.Unmatched();
      }

      this.unmatched = var13;
      if (this.live) {
         for (int var16 = var12; var16 < this.observedCarriers.length; var16++) {
            this.observedCarriers[var16] = var11.carrierIdentity(var16, var7);
         }
      }
   }

   void writeSummary() throws IOException {
      this.writeUnmatched();
      this.output
         .write(
            this.source("lte_pdsch_probe")
               + ",\"textPairs\":"
               + this.textPairs
               + ",\"signatures\":"
               + this.signatures
               + ",\"candidatesNearText\":"
               + this.nearText
               + ",\"otherFormats\":"
               + this.otherFormats
               + ",\"valueMismatches\":"
               + this.mismatches
               + ",\"matched\":"
               + this.exported
               + "}\n"
         );
   }

   private static final class Sample {
      final int bler;
      final long elapsedMs;
      final long l1;
      final ServingCellHistory.Identity observed;
      final ServingCellHistory.Identity primary;
      final int ps;

      Sample(int var1, long var2, long var4, ServingCellHistory.Identity var6, ServingCellHistory.Identity var7, int var8) {
         this.bler = var1;
         this.ps = var8;
         this.l1 = var2;
         this.elapsedMs = var4;
         this.primary = var6;
         this.observed = var7;
      }
   }

   private static final class Unmatched {
      private static final int MAX_HITS = 8;
      private int bytes;
      private long formatA;
      private long formatB;
      private int frames;
      private final StringJoiner hits = new StringJoiner(",");
      private long lastPrefix = -1L;
      private int matches;
      private int payloadLength;
      private int sameBler;
      private int saved;
      private int tagAt77;
      private long window;

      private Unmatched() {
         this.formatA = -1L;
         this.formatB = -1L;
         this.payloadLength = -1;
      }

      void accept(int var1, long var2, int var4, int var5) {
         this.window = this.window << 8 | var1;
         this.bytes++;
         if (this.bytes >= 3 && (this.window & 16777215L) == 63736L) {
            this.lastPrefix = var2 - 2L;
            this.frames++;
            this.formatB = -1L;
            this.formatA = -1L;
            this.payloadLength = -1;
         } else if (this.lastPrefix >= 0L) {
            long var6 = var2 - this.lastPrefix;
            if (var6 == 42L) {
               this.formatA = Integer.toUnsignedLong(Integer.reverseBytes((int)this.window));
            }

            if (var6 == 54L) {
               this.formatB = Integer.toUnsignedLong(Integer.reverseBytes((int)this.window));
            }

            if (var6 == 68L) {
               this.payloadLength = var1 << 8 | (int)(this.window >>> 8 & 255L);
            }

            if (var6 == 77L) {
               this.tagAt77 = var1 >> 6;
            }
         }

         if (var4 != 0 && this.bytes >= 5 && Integer.reverseBytes((int)(this.window >>> 8)) == var4) {
            this.matches++;
            var4 = var1 & 127;
            if (var4 == var5) {
               this.sameBler++;
            }

            if (this.saved != 8) {
               var2 -= 4L;
               boolean var12;
               if (this.lastPrefix >= 0L && var2 > this.lastPrefix && var2 - this.lastPrefix <= 256L) {
                  var12 = true;
               } else {
                  var12 = false;
               }

               StringJoiner var10 = this.hits;
               StringBuilder var11 = new StringBuilder().append("{\"wordByteOffset\":").append(var2).append(",\"followingBlerCode\":").append(var4);
               var4 = this.bytes;
               String var9 = "";
               String var8;
               if (var4 < 7) {
                  var8 = "";
               } else {
                  var8 = ",\"precedingTagBitsRaw\":" + (this.window >>> 54 & 3L);
               }

               var11 = var11.append(var8);
               if (var12) {
                  var8 = ",\"lastFramePrefixByteOffset\":" + this.lastPrefix;
               } else {
                  var8 = "";
               }

               var11 = var11.append(var8);
               if (var12 && this.formatA >= 0L) {
                  var8 = ",\"formatAt39Raw\":" + this.formatA;
               } else {
                  var8 = "";
               }

               var11 = var11.append(var8);
               if (var12 && this.formatB >= 0L) {
                  var8 = ",\"formatAt51Raw\":" + this.formatB;
               } else {
                  var8 = "";
               }

               var11 = var11.append(var8);
               var8 = var9;
               if (var12) {
                  var8 = var9;
                  if (this.payloadLength >= 0) {
                     var8 = ",\"payloadLengthAt67Raw\":" + this.payloadLength;
                  }
               }

               var10.add(var11.append(var8).append("}").toString());
               this.saved++;
            }
         }
      }

      boolean matchesPs2(long var1, long var3, int var5, int var6) {
         boolean var7;
         if (this.lastPrefix > var3
            && this.lastPrefix - var3 <= 1024L
            && var1 - this.lastPrefix == 86L
            && this.formatA == 376862L
            && this.formatB == 376862L
            && this.payloadLength == 12
            && Integer.reverseBytes((int)(this.window >>> 32)) == var5
            && (this.packedBler() & 127) == var6) {
            var7 = true;
         } else {
            var7 = false;
         }

         return var7;
      }

      int packedBler() {
         return Integer.reverseBytes((int)this.window) & 16777215;
      }
   }
}
