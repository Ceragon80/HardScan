package dev.hardscan.radio;

import java.util.*;

/** Fields of the 2G messages on the screen. All messages are invented. */
public final class GsmTreeTest {
    private static void check(boolean ok,String what) { if(!ok)throw new AssertionError(what); }
    /** Bits as text, spaces between the fields; the rest of the block is the padding. */
    private static byte[] block(String bits,int octets) {
        byte[] b=new byte[octets];Arrays.fill(b,(byte)0x2b);bits=bits.replace(" ","");
        for(int i=0;i<bits.length();i++) { int m=0x80>>i%8;if(bits.charAt(i)=='1')b[i/8]|=m;else b[i/8]&=~m; }
        return b;
    }
    private static byte[] hex(String s) { s=s.replace(" ","");byte[] b=new byte[s.length()/2];for(int i=0;i<b.length;i++)b[i]=(byte)Integer.parseInt(s.substring(2*i,2*i+2),16);return b; }
    private static void has(int type,byte[] b,String... lines) {
        String t=GsmTree.text(type,b);check(t!=null,"no text");
        for(String l:lines)check(("\n"+t).contains("\n"+l+"\n"),l+" is not in\n"+t);
        check(!t.contains("не разобран"),"rest\n"+t);
    }

    public static void main(String[] args) {
        // Cell 4660, 001-01, LAC 100; the rest octets: no C2, SI2ter, classmark, GPRS with colour 5, SI2quater on BCCH Ext.
        has(0x1f5,hex("49 06 1b 1234 00f110 0064 48 03 0a 55 65 45 79 0000 1d 7b 2b 2b"),"Cell Identity: 4660","LAC: 100","T3212: 60 мин","BS-PA-MFRMS: 5",
            "Cell Reselect Hysteresis: 6 дБ","RXLEV-ACCESS-MIN: -105 дБм","Radio Link Timeout: 24 блоков SACCH","Max Retrans: 2","Barred Access Classes: нет","GPRS: да");
        // BA of bit map 0: 1 and 10.
        has(0x1f5,hex("59 06 1a 00000000000000000000000000000201 ff 790000"),"BA List: 2 · 1, 10","NCC Permitted: 0, 1, 2, 3, 4, 5, 6, 7");
        // Two neighbours, valid.
        byte[] r=block("00000110 00010101 0 0 100000 0 0 011110 0 011 001 010 101000 00011 010101 100000 00100 111000",18);
        has(0x1f4,r,"MEAS-VALID: да","RXLEV-FULL: -79 дБм","RXLEV-SUB: -81 дБм","NO-NCELL: 2","  BCCH 3: BSIC 25 · -71 дБм","  BCCH 4: BSIC 70 · -79 дБм");
        has(0x1f4,hex("06 2b 2a 14 0a 40 22 5b 03 d1 63 41"),"Target BCCH ARFCN: 20","Target BSIC: 52 (NCC 5, BCC 2)","Handover Reference: 91","Power Level: 3","Synchronization: синхронный","Channel Mode: речь AMR");
        has(0x1f4,hex("06 35 05"),"Cipher Algorithm: A5/3");
        check(!GsmTree.text(0x1f4,hex("06 32 17 09 83 12 34 56 78 90 12 34 f5")).contains("12"),"IMEISV");
        // RLC/MAC: whole to the padding.
        String ack="01000001 001001 00 00 00111 1 00 0101 0 1 0 0 0 0 0 0 0 0 1 00001100 0 1 1 00000101000 0 101";
        has(0xc8,block(ack.replace("00001100 0 1 1","00010010 0 1 1"),23),"UL TFI: 7","Channel Coding UL: MCS-6","SSN: 40","Карта блоков: принято 2 из 3");
        has(0xc8,block("01000100 000101 00 0 1 00101 0 0 1 0 1 000011 0 0 000",23),"DL TFI: 5","Timing Advance: 3 (≈1661 м)");
        has(0xc8,block("01000000 001000 00 0 0 00110 0 1 0010",23),"UL TFI: 6","DL Release: да","Release Cause: ненормальная");
        has(0xc9,block("01000000 001000 00100 0 1 0 1 11110 011 101101 0 0 0 0 0 0 0 1 1 00000001010 0 1111",23),"DL TFI: 4","C_VALUE: -65 дБм","SSN: 10");
        has(0x1f7,hex("0500"),"Establishment Cause: обновление местоположения");
        // A cut message keeps what was read, an unknown one stays in bytes.
        check(GsmTree.text(0x1f5,hex("49 06 1b 1234 00f110")).contains("Cell Identity: 4660")&&GsmTree.text(0x1f5,hex("49 06 1b 1234 00f110")).contains("дальше не разобрано"),"cut");
        check(GsmTree.text(0x1f4,hex("06 7f 00"))==null&&GsmTree.text(0x2bf,hex("0635 05"))==null,"unknown");
        for(int seed=0;seed<20000;seed++) { byte[] b=new byte[23];new Random(seed).nextBytes(b);int k=seed%5;b[0]=(byte)(k<2?0x40|b[0]&63:b[0]);if(k>=2)b[k==2?0:1]=6;GsmTree.text(new int[]{0xc8,0xc9,0x1f4,0x1f5,0x1f7}[k],b); }
        LteSignal m=new LteSignal("Physical Information","",false,0x1f4,-1,-1,null,hex("062d02"));
        check(m.details(null).contains("Timing Advance: 2")&&m.details(null).contains("06 2D 02"),"details "+m.details(null));
        System.out.println("GsmTreeTest OK");
    }
}
