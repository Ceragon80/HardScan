package dev.hardscan.radio;

/**
 * Drawing operations the graphic screen needs, in pixels. RadioGraphView implements them on an Android Canvas;
 * the offline preview (tools/offline/GraphPreview.java) implements them with Java2D to check the layout as PNG.
 */
interface GraphPainter {
    int LEFT = 0, CENTER = 1, RIGHT = 2;

    /** Filled rectangle, corners rounded by radius (0 = square). */
    void rect(float l, float t, float r, float b, float radius, int argb);

    /** The same filled from one colour to another, from above down or from the left to the right. */
    default void shade(float l, float t, float r, float b, float radius, int from, int to, boolean down) { rect(l, t, r, b, radius, from); }

    /** The line of a chart; on the screen with a glow under it that is lost towards the bottom of the chart. */
    default void curve(float[] xy, int n, float width, int argb, float bottom) { polyline(xy, n, width, argb); }

    /** A filled part of a chart between top and bottom, lighter above. */
    default void body(float[] xy, int n, float top, float bottom, int argb) { polygon(xy, n, argb); }

    void line(float x1, float y1, float x2, float y2, float width, int argb);

    /** Open polyline through n points (xy pairs). */
    void polyline(float[] xy, int n, float width, int argb);

    /** Filled polygon through n points (xy pairs). */
    void polygon(float[] xy, int n, int argb);

    /** Text with its baseline at y; returns the width drawn. */
    float text(String s, float x, float y, float size, boolean bold, int argb, int align);

    /** A text wider than its place between left and right: it runs on the screen, elsewhere it is cut. */
    default void running(String s, float left, float right, float y, float size, int argb) {
        int n = s.length();
        while (n > 1 && measure(s.substring(0, n).trim() + "…", size, false) > right - left) n--;
        text(s.substring(0, n).trim() + "…", left, y, size, false, argb, LEFT);
    }

    /** The line of a neighbour's address between top and bottom, in full. */
    default void neighbour(float top, float bottom, java.util.List<String> shown) {}

    /** A row of the page begins at y: a painter that keeps the places of the rows returns where it is to stand. */
    default float place(String kind, String label, float y) { return y; }

    /** Whose readings the page shows: a cell by its role. When another one takes the role, what was kept of the last readings goes. */
    default void owner(String role, String cell) {}

    /** Is a column or a field of a row to be shown: yes when it is there now, and with a keeping painter when it was. */
    default boolean keep(String key, boolean there) { return there; }

    /** Only what has a reading is shown: no lines that say there is none. */
    default boolean compact() { return false; }

    /** Observation after formatting a radio measurement; no effect on the painter itself. */
    default void observation(String key, String shown, float baseline) {}

    /** The full-width row between top and bottom opens the details of the item. */
    default void touch(Object item, float top, float bottom) {}

    /** A chart with the present at its right edge, for the finger. */
    default void chart(ChartHand.Area area) {}
    /** A name in the legend: a tap switches its line off and on. */
    default void legend(String key, float left, float top, float right, float bottom) {}

    /** Pixels the chart of this page gives up for the lines below it. */
    default float give() { return 0; }

    float measure(String s, float size, boolean bold);
}
