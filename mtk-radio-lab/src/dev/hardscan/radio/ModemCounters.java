package dev.hardscan.radio;

import java.io.IOException;
import java.io.Writer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Counters the modem keeps itself and prints in named blocks: "[PS 1] Receive m_...", then one field a line.
 * The block head tells the SIM; the ps_id line that follows a block may already belong to the next one.
 */
final class ModemCounters {
    static final int HO_OK=0, HO_FAIL=1, ATTACH=2, ATTACH_OK=3, TAU=4, TAU_OK=5, AUTH=6, AUTH_OK=7, LTE_LOST=8,
        CSFB_FAIL=9, CSFB_OK=10, CALL_MS=11, MO_LOSS=12, MT_LOSS=13, MO_SILENCE=14, MT_SILENCE=15;
    private static final String[] BLOCKS={"m_errc_intrarat_handover_info","m_emm_ota_event",
        "m_xiaomi_user_protrait_network_info","m_em_cc_call_info_ind","m_ims_rtp_call_state_event_info"};
    private static final String[] FIELDS={"handover_success","handover_failure","lte_attach_total_counter","lte_attach_success",
        "lte_tau_total_counter","lte_tau_success","lte_authentication_total_counter","lte_authentication_success","lte_oos_counter",
        "csfb_call_fail_counter","csfb_call_success_counter","call_duration","mo_call_rtp_loss","mt_call_rtp_loss",
        "mo_call_silence_counter","mt_call_silence_counter"};
    /** Block of every field: a name met in another block is another value. */
    private static final int[] BLOCK={0,0,1,1,1,1,1,1,2,3,3,4,4,4,4,4};
    private static final Pattern HEAD=Pattern.compile("^\\[(?:PS|SLOT) (\\d{1,3})\\] Receive (\\w+)");
    private static final Pattern FIELD=Pattern.compile("^ ?(?:lte )?([a-z_]+) = (\\d{1,9})$");

    /** RadioState.NONE until the modem tells the value. */
    static final class Sim {
        final int[] value=new int[FIELDS.length];
        /** When the block with the results of the last call came. */
        long callAt;
        Sim() { java.util.Arrays.fill(value,RadioState.NONE); }
        Sim copy() { Sim s=new Sim();System.arraycopy(value,0,s.value,0,value.length);s.callAt=callAt;return s; }
    }
    private final Sim[] sims={new Sim(),new Sim()};
    private int sim=-1,block=-1;

    Sim sim(int slot) { return sims[slot]; }

    /** One text line without the [CODE DMF] mark; out may be null. Returns the SIM a counter belongs to, -1 for any other line. */
    int line(String text,long now,Writer out,String source) throws IOException {
        if(text.startsWith("[")) {
            Matcher m=HEAD.matcher(text);
            if(!m.find())return -1;
            sim=Integer.parseInt(m.group(1));block=-1;
            for(int i=0;i<BLOCKS.length&&sim<2;i++)if(BLOCKS[i].equals(m.group(2)))block=i;
            return -1;
        }
        if(block<0)return -1;
        if(text.trim().startsWith("ps_id")) { block=-1;return -1; }
        Matcher m=FIELD.matcher(text);
        if(!m.matches())return -1;
        for(int i=0;i<FIELDS.length;i++) {
            if(BLOCK[i]!=block||!FIELDS[i].equals(m.group(1)))continue;
            int v=Integer.parseInt(m.group(2));
            Sim s=sims[sim];
            if(i==CALL_MS)s.callAt=now;
            if(s.value[i]!=v||i==CALL_MS) {
                s.value[i]=v;
                if(out!=null)out.write("{\"source\":\""+source+".counter\",\"sim\":"+(sim+1)+",\"field\":\""+FIELDS[i]+"\",\"value\":"+v+",\"elapsedMs\":"+now+"}\n");
            }
            return sim;
        }
        return -1;
    }
}
