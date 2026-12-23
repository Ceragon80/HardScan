package dev.hardscan.radio;

import java.io.IOException;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * IMS SIP of VoLTE calls (stream 0, full modem filter): each SIP message comes in a short record (u8 kind 0x13 |
 * u16 length …) whose text is preceded by 28 bytes: u8 | u8 0 request / 1 response | u16 method (1 INVITE, 3 UPDATE,
 * 6 ACK, 7 BYE, 13 PRACK) | u32 status code | u32 | u32 | u32 1 | u16 text length | u16 2 | u32 0. Checked on the
 * VoLTE call 1797013741933: 15 messages from INVITE to BYE, every length and code matching the text.
 * The modem already masks numbers and addresses with '*'. Only the start line (method or status, no URI), CSeq,
 * Reason (Q.850 cause) and the SDP media lines (codec, rate, fmtp, ptime, bandwidth) are read; nothing else is kept.
 */
final class SipScan {
    private static final int KEEP = 24, MAX_TEXT = 16000;
    private final RadioEvents events;
    private final byte[] win = new byte[28];
    private long pos;
    private byte[] text;
    private int textFill;
    private final StringBuilder pending = new StringBuilder();
    private final ArrayDeque<String> flow = new ArrayDeque<>();
    private final Set<String> ourRequests = new HashSet<>();
    private long firstMs = -1;
    int messages;
    /** SIM of the VoLTE call, from MIPC; -1 unknown. */
    int slot = -1;
    String codec, offer;
    /** Of the last SDP: IP/UDP/RTP header without extensions, bytes; whether the agreed codec is octet aligned. */
    int header;
    boolean octets;
    /** Last request and response and the dialog, for the screen only; the call id is never journaled. */
    String request, response, callId;
    long at;

    SipScan(RadioEvents events) { this.events = events; }

    private final ArrayDeque<Object[]> waiting = new ArrayDeque<>();

    void accept(int c, long nowMs) {
        if (slot >= 0 && !waiting.isEmpty() && events != null)
            for (Object[] w; (w = waiting.pollFirst()) != null; ) { events.add((Long) w[0], slot, (String) w[1]); call((Long) w[0], (String) w[2]); }
        if (text != null) {
            text[textFill++] = (byte) c;
            if (textFill == text.length) { message(text, nowMs); text = null; }
            return;
        }
        win[(int) (pos++ % 28)] = (byte) c;
        if (pos < 28) return;
        // window in order: oldest byte first
        int base = (int) (pos % 28);
        if (b(base, 22) != 2 || b(base, 23) != 0 || b(base, 24) != 0 || b(base, 25) != 0 || b(base, 26) != 0 || b(base, 27) != 0) return;
        if (b(base, 16) != 1 || b(base, 17) != 0 || b(base, 18) != 0 || b(base, 19) != 0 || b(base, 1) > 1) return;
        int len = b(base, 20) | b(base, 21) << 8;
        if (len < 12 || len > MAX_TEXT) return;
        text = new byte[len];
        textFill = 0;
    }

    private int b(int base, int i) { return win[(base + i) % 28] & 255; }

    private void message(byte[] t, long nowMs) {
        String s = new String(t, StandardCharsets.ISO_8859_1);
        int eol = s.indexOf("\r\n");
        if (eol < 0) return;
        String start = s.substring(0, eol);
        boolean response = start.startsWith("SIP/2.0 ");
        String method = null, status = null;
        if (response) {
            status = start.substring(8).trim();
            if (status.length() < 3 || !Character.isDigit(status.charAt(0))) return;
        } else {
            int sp = start.indexOf(' ');
            if (sp < 3 || !start.endsWith(" SIP/2.0")) return;
            method = start.substring(0, sp);
            if (!method.matches("[A-Z]+")) return;
        }
        messages++;
        if (firstMs < 0) firstMs = nowMs;
        at = nowMs;
        callId = header(s, "Call-ID");
        if (response) this.response = status; else request = method;
        String cseq = header(s, "CSeq");
        String reason = header(s, "Reason");
        boolean ul;
        if (!response) {
            ul = header(s, "User-Agent") != null;
            if (ul && cseq != null) ourRequests.add(cseq);
        } else {
            ul = cseq != null && !ourRequests.contains(cseq);
        }
        Sdp sdp = sdp(s);
        String what = response ? status + (cseq != null ? " (" + cseq.replaceAll("^\\d+\\s*", "") + ")" : "") : method;
        StringBuilder row = new StringBuilder("{\"source\":\"%SRC%.ims_sip\",\"sim\":").append(slot + 1)
            .append(",\"dir\":\"").append(ul ? "ul" : "dl").append('"');
        if (response) row.append(",\"status\":").append(q(status)); else row.append(",\"method\":").append(q(method));
        if (cseq != null) row.append(",\"cseq\":").append(q(cseq));
        if (reason != null) row.append(",\"reason\":").append(q(reason));
        String line = String.format(Locale.ROOT, "%6.1f с %s SIP %s", (nowMs - firstMs) / 1000.0, ul ? "↑" : "↓", what);
        if (sdp != null) {
            if (s.contains("\r\nc=IN IP4 ")) header = 40; else if (s.contains("\r\nc=IN IP6 ")) header = 60;
            row.append(",\"sdp\":").append(q(sdp.text)).append(",\"codecs\":").append(q(sdp.codecs));
            line += " · SDP " + (sdp.offer(response) ? "предложение " : "ответ ") + sdp.codecs;
            if (sdp.offer(response)) offer = sdp.codecs;
            else { codec = sdp.first; octets = sdp.first.contains("octet-align=1"); row.append(",\"codec\":").append(q(sdp.first)); }
        }
        if (reason != null) line += " · " + reason.replaceAll(".*Q\\.850;cause=(\\d+).*", "Q.850 причина $1");
        synchronized (flow) {
            flow.addLast(line);
            while (flow.size() > KEEP) flow.removeFirst();
        }
        pending.append(row).append(",\"elapsedMs\":").append(nowMs).append("}\n");
        if (events != null && ("INVITE".equals(method) || "BYE".equals(method) || response && (status.startsWith("180")
            || status.startsWith("200") && cseq != null && cseq.endsWith("INVITE") || status.charAt(0) >= '4') || sdp != null && !sdp.offer(response)))
        {
            String e = "VoLTE SIP " + what + (sdp != null && !sdp.offer(response) ? " · кодек " + sdp.first : "");
            boolean invite = cseq != null && cseq.endsWith("INVITE");
            String name = "INVITE".equals(method) ? "VoLTE_Call_Attempt" : "BYE".equals(method) ? "VoLTE_Call_End" : !response || !invite ? null
                : status.startsWith("180") ? "VoLTE_Call_Ringing" : status.startsWith("200") ? "VoLTE_Call_Connected"
                : status.charAt(0) >= '4' ? "VoLTE_Call_Failure" : null;
            if (slot >= 0) { events.add(nowMs, slot, e); call(nowMs, name); }
            else if (waiting.size() < 8) waiting.addLast(new Object[]{nowMs, e, name});   // SIM known from MIPC a moment later
        }
    }

    private void call(long ms, String name) {
        if (name != null) events.lte.add(ms, slot, name, name.endsWith("Failure") ? response : null);
    }

    private static String q(String s) {
        return "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
    }

    private static String header(String s, String name) {
        int body = s.indexOf("\r\n\r\n");
        String head = body < 0 ? s : s.substring(0, body);
        for (String l : head.split("\r\n")) {
            int c = l.indexOf(':');
            if (c > 0 && l.substring(0, c).trim().equalsIgnoreCase(name)) return l.substring(c + 1).trim();
        }
        return null;
    }

    static final class Sdp {
        String text, codecs, first;
        boolean inAnswerToOffer;
        boolean offer(boolean response) { return !response && !inAnswerToOffer; }
    }

    /** SDP media of the message: m=audio payloads with rtpmap names, fmtp, ptime, b=AS. Null without SDP. */
    private Sdp sdp(String s) {
        int body = s.indexOf("\r\n\r\n");
        if (body < 0 || s.indexOf("\r\nm=audio", body) < 0 && !s.startsWith("m=audio", body + 4)) return null;
        Map<String, String> map = new LinkedHashMap<>(), fmtp = new LinkedHashMap<>();
        String[] payloads = {};
        String ptime = null, as = null;
        boolean media = false;
        for (String l : s.substring(body + 4).split("\r\n")) {
            if (l.startsWith("m=")) {
                media = l.startsWith("m=audio");
                if (media) {
                    String[] p = l.split(" ");
                    payloads = java.util.Arrays.copyOfRange(p, Math.min(3, p.length), p.length);
                }
            } else if (media && l.startsWith("a=rtpmap:")) {
                String[] p = l.substring(9).split(" ", 2);
                if (p.length == 2) map.put(p[0], p[1]);
            } else if (media && l.startsWith("a=fmtp:")) {
                String[] p = l.substring(7).split(" ", 2);
                if (p.length == 2) fmtp.put(p[0], p[1]);
            } else if (media && l.startsWith("a=ptime:")) ptime = l.substring(8);
            else if (media && l.startsWith("b=AS:")) as = l.substring(5);
        }
        StringBuilder codecs = new StringBuilder(), text = new StringBuilder();
        String first = null;
        for (String pt : payloads) {
            String name = map.get(pt);
            if (name == null || name.startsWith("telephone-event")) continue;
            String n = name.replaceAll("/1$", "").replace("/8000", " 8 кГц").replace("/16000", " 16 кГц").replace("/32000", " 32 кГц");
            String f = fmtp.get(pt);
            String extra = "";
            if (f != null) {
                java.util.regex.Matcher m = java.util.regex.Pattern.compile("(mode-set=[0-9,]+|br=[0-9.\\-]+|bw=[a-z\\-]+|octet-align=1)").matcher(f);
                while (m.find()) extra += " " + m.group(1);
            }
            String one = n + extra;
            if (first == null) first = one;
            if (!(", " + codecs + ",").contains(", " + n + ",")) codecs.append(codecs.length() == 0 ? "" : ", ").append(n);
            text.append(text.length() == 0 ? "" : "; ").append(pt).append(' ').append(one);
        }
        if (first == null) return null;
        Sdp r = new Sdp();
        r.first = first + (ptime != null ? " · ptime " + ptime : "") + (as != null ? " · b=AS " + as : "");
        r.codecs = codecs.toString();
        r.text = text.toString();
        // An SDP in a request is an answer when the request is the ACK/PRACK after an offer in a response
        r.inAnswerToOffer = false;
        return r;
    }

    /** VoLTE block of the «Сигнализация» page; false when no SIP was seen. */
    boolean page(StringBuilder t) {
        synchronized (flow) {
            if (flow.isEmpty()) return false;
            if (codec != null) t.append("Кодек: ").append(codec).append('\n');
            if (offer != null) t.append("Последнее предложение SDP: ").append(offer).append('\n');
            for (String l : flow) t.append(l).append('\n');
        }
        return true;
    }

    void flush(Writer out, String prefix) throws IOException {
        if (pending.length() == 0) return;
        out.write(pending.toString().replace("%SRC%", prefix));
        pending.setLength(0);
    }
}
