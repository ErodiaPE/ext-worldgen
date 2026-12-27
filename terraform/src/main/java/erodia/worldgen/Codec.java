package erodia.worldgen;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.HashMap;

/** EWG1 wire format. Every array holds 4096 values indexed by (x << 8) | (z << 4) | y. */
final class Codec {
    private static final int[] WIDTHS = {1, 2, 3, 4, 5, 6, 8, 16};

    private final ByteArrayOutputStream out = new ByteArrayOutputStream(1 << 16);

    Codec() {
        out.writeBytes(new byte[]{'E', 'W', 'G', '1'});
    }

    /** water is null when the section has a single block layer. */
    void section(int[] blocks, int[] water, int[] biomes) {
        out.write(water == null ? 1 : 2);
        palette(blocks);
        if (water != null) {
            palette(water);
        }
        palette(biomes);
    }

    byte[] bytes() {
        return out.toByteArray();
    }

    private void palette(int[] values) {
        var index = new HashMap<Integer, Integer>();
        var entries = new ArrayList<Integer>();
        var indices = new int[values.length];
        for (int i = 0; i < values.length; i++) {
            Integer known = index.get(values[i]);
            if (known == null) {
                known = entries.size();
                index.put(values[i], known);
                entries.add(values[i]);
            }
            indices[i] = known;
        }

        int bits = 0;
        if (entries.size() > 1) {
            for (int width : WIDTHS) {
                if (1 << width >= entries.size()) {
                    bits = width;
                    break;
                }
            }
        }

        out.write(bits);
        out.write(entries.size());
        out.write(entries.size() >>> 8);
        entries.forEach(this::int32);
        if (bits == 0) {
            return;
        }
        int perWord = 32 / bits;
        for (int start = 0; start < indices.length; start += perWord) {
            int word = 0;
            for (int i = 0; i < perWord && start + i < indices.length; i++) {
                word |= indices[start + i] << (i * bits);
            }
            int32(word);
        }
    }

    private void int32(int value) {
        for (int shift = 0; shift < 32; shift += 8) {
            out.write(value >>> shift);
        }
    }
}
