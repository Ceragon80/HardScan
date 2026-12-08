package dev.hardscan.radio;

import java.io.IOException;
import java.io.Writer;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.json.JSONObject;

/** Inventory of every [CODE DMF] text record: which fields and record shapes the modem emits. */
final class FieldCatalog {
    private static final int MAX_FIELDS = 4000;
    private static final int MAX_SHAPES = 3000;
    private static final int EXAMPLE_CHARS = 240;
    private static final Pattern FIELD = Pattern.compile("(?:^|,)\\s*([A-Za-z_][A-Za-z0-9_]*(?:\\[\\d+\\])*)\\s*=\\s*([^,]*)");
    private static final Pattern INTEGER = Pattern.compile("-?\\d+");

    private static final class Field {
        long count, numeric, firstOffset;
        long min = Long.MAX_VALUE, max = Long.MIN_VALUE;
        String last = "";
        final long[] ps = new long[3];
        int distinct;
        final Map<String, Boolean> values = new HashMap<>();
    }

    private static final class Shape {
        long count, firstOffset;
        final String example;
        Shape(long offset, String example) { firstOffset = offset; this.example = example; }
    }

    private final Map<String, Field> fields = new LinkedHashMap<>();
    private final Map<String, Shape> shapes = new LinkedHashMap<>();
    long records, droppedFields, droppedShapes;

    /** psKnown: -1 when no fresh ps_id record precedes this one. */
    void accept(String record, long offset, int ps) {
        records++;
        Matcher m = FIELD.matcher(record);
        StringBuilder shape = new StringBuilder();
        while (m.find()) {
            String key = m.group(1).replaceAll("\\[\\d+\\]", "[]");
            String value = m.group(2).trim();
            if (shape.length() > 0) shape.append(',');
            shape.append(key);
            Field field = fields.get(key);
            if (field == null) {
                if (fields.size() >= MAX_FIELDS) { droppedFields++; continue; }
                field = new Field();
                field.firstOffset = offset;
                fields.put(key, field);
            }
            field.count++;
            field.ps[ps == 0 ? 0 : ps == 1 ? 1 : 2]++;
            field.last = value.length() > 64 ? value.substring(0, 64) : value;
            if (INTEGER.matcher(value).matches() && value.length() < 19) {
                long number = Long.parseLong(value);
                field.numeric++;
                if (number < field.min) field.min = number;
                if (number > field.max) field.max = number;
            }
            if (field.distinct < 64 && field.values.put(field.last, Boolean.TRUE) == null) field.distinct++;
        }
        String key = shape.length() == 0 ? "<no fields>" : shape.toString();
        Shape known = shapes.get(key);
        if (known == null) {
            if (shapes.size() >= MAX_SHAPES) { droppedShapes++; return; }
            known = new Shape(offset, record.length() > EXAMPLE_CHARS ? record.substring(0, EXAMPLE_CHARS) : record);
            shapes.put(key, known);
        }
        known.count++;
    }

    void write(Writer output, boolean live) throws IOException {
        String prefix = live ? "mtk.live." : "nsg.dmf.";
        try {
            for (Map.Entry<String, Field> entry : fields.entrySet()) {
                Field f = entry.getValue();
                JSONObject row = new JSONObject().put("source", prefix + "field_catalog")
                    .put("field", entry.getKey()).put("count", f.count).put("numericCount", f.numeric)
                    .put("ps0", f.ps[0]).put("ps1", f.ps[1]).put("psUnknown", f.ps[2])
                    .put("distinctValues", f.distinct >= 64 ? "64+" : String.valueOf(f.distinct))
                    .put("last", f.last).put("firstByteOffset", f.firstOffset);
                if (f.numeric > 0) row.put("min", f.min).put("max", f.max);
                output.write(row.toString() + "\n");
            }
            for (Map.Entry<String, Shape> entry : shapes.entrySet()) {
                Shape s = entry.getValue();
                output.write(new JSONObject().put("source", prefix + "record_shape")
                    .put("fields", entry.getKey()).put("count", s.count)
                    .put("firstByteOffset", s.firstOffset).put("example", s.example).toString() + "\n");
            }
            output.write(new JSONObject().put("source", prefix + "catalog_summary")
                .put("records", records).put("fields", fields.size()).put("shapes", shapes.size())
                .put("droppedFields", droppedFields).put("droppedShapes", droppedShapes).toString() + "\n");
        } catch (org.json.JSONException e) {
            throw new IOException("Ошибка записи каталога полей", e);
        }
    }
}
