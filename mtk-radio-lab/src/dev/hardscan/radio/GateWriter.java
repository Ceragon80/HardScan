package dev.hardscan.radio;

import java.io.BufferedWriter;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;

/**
 * The session journal behind the «Запись» button: while connected without recording the lines are dropped;
 * a recording opens a file and starts with the session header (app version, SIB cache, modem filter),
 * which is kept until {@link #endHeader()}.
 */
final class GateWriter extends Writer {
    private final StringBuilder header = new StringBuilder();
    private boolean headerOpen = true;
    private Writer target;
    /** The storage refused the journal: the recording is over, the capture is not. */
    private String failure;

    synchronized String failure() { return failure; }

    private void failed(IOException e) { if (failure == null) failure = String.valueOf(e.getMessage()); }

    synchronized void endHeader() { headerOpen = false; }

    /** Diagnostic metadata may finish after capture starts, but is also kept for future recordings. */
    synchronized void appendHeader(String line) throws IOException {
        header.append(line);
        if (target != null && failure == null) try { target.write(line); } catch (IOException e) { failed(e); }
    }

    synchronized void open(File f) throws IOException {
        closeTarget();
        failure = null;
        target = new BufferedWriter(new OutputStreamWriter(new FileOutputStream(f), StandardCharsets.UTF_8));
        target.write(header.toString());
    }

    synchronized void closeTarget() throws IOException {
        if (target == null) return;
        Writer t = target;
        target = null;
        try { t.close(); } catch (IOException e) { if (failure == null) { failed(e); throw e; } }
    }

    synchronized boolean recording() { return target != null; }

    @Override public synchronized void write(char[] c, int off, int n) throws IOException {
        if (headerOpen) header.append(c, off, n);
        if (target != null && failure == null) try { target.write(c, off, n); } catch (IOException e) { failed(e); }
    }

    @Override public synchronized void write(String s, int off, int n) throws IOException {
        if (headerOpen) header.append(s, off, off + n);
        if (target != null && failure == null) try { target.write(s, off, n); } catch (IOException e) { failed(e); }
    }

    @Override public synchronized void flush() throws IOException {
        if (target != null && failure == null) try { target.flush(); } catch (IOException e) { failed(e); }
    }

    @Override public synchronized void close() throws IOException { closeTarget(); }
}
