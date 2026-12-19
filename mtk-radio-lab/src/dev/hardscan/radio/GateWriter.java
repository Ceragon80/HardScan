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

    synchronized void endHeader() { headerOpen = false; }

    /** Diagnostic metadata may finish after capture starts, but is also kept for future recordings. */
    synchronized void appendHeader(String line) throws IOException {
        header.append(line);
        if (target != null) target.write(line);
    }

    synchronized void open(File f) throws IOException {
        closeTarget();
        target = new BufferedWriter(new OutputStreamWriter(new FileOutputStream(f), StandardCharsets.UTF_8));
        target.write(header.toString());
    }

    synchronized void closeTarget() throws IOException {
        if (target == null) return;
        Writer t = target;
        target = null;
        t.close();
    }

    synchronized boolean recording() { return target != null; }

    @Override public synchronized void write(char[] c, int off, int n) throws IOException {
        if (headerOpen) header.append(c, off, n);
        if (target != null) target.write(c, off, n);
    }

    @Override public synchronized void write(String s, int off, int n) throws IOException {
        if (headerOpen) header.append(s, off, off + n);
        if (target != null) target.write(s, off, n);
    }

    @Override public synchronized void flush() throws IOException { if (target != null) target.flush(); }

    @Override public synchronized void close() throws IOException { closeTarget(); }
}
