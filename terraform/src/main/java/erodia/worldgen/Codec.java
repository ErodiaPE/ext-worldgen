package erodia.worldgen;

import java.io.ByteArrayOutputStream;
import java.util.Arrays;

/** EWG1 wire format. Every array holds 4096 values indexed by (x << 8) | (z << 4) | y. */
final class Codec {
    private static final int[] WIDTHS = {1, 2, 3, 4, 5, 6, 8, 16};
    private static final int SECTION_SIZE = 4096;
    private static final int INDEX_MASK = SECTION_SIZE - 1;
    private static final int TABLE_BITS = 13;

    private final ByteArrayOutputStream out = new ByteArrayOutputStream(1 << 16);
    // The high bits identify the current palette. The low bits index entries.
    private final int[] table = new int[1 << TABLE_BITS];
    private final int[] entries = new int[SECTION_SIZE];
    private final int[] indices = new int[SECTION_SIZE];
    private int stamp;
    private byte[] biomePalette;

    Codec() {
        out.writeBytes(new byte[]{'E', 'W', 'G', '1'});
    }

    /** water is null when the section has a single block layer. */
    void section(int[] blocks, int[] water, int[] biomes) {
        layers(blocks, water);
        palette(out, biomes);
    }

    void biomes(int[] values) {
        var buffer = new ByteArrayOutputStream();
        palette(buffer, values);
        biomePalette = buffer.toByteArray();
    }

    void section(int[] blocks, int[] water) {
        if (biomePalette == null) {
            throw new IllegalStateException("Prepare the biome palette first");
        }
        layers(blocks, water);
        out.writeBytes(biomePalette);
    }

    private void layers(int[] blocks, int[] water) {
        out.write(water == null ? 1 : 2);
        palette(out, blocks);
        if (water != null) {
            palette(out, water);
        }
    }

    byte[] bytes() {
        return out.toByteArray();
    }

    private void palette(ByteArrayOutputStream buffer, int[] values) {
        int first = values[0];
        int i = 1;
        while (i < values.length && values[i] == first) {
            i++;
        }
        if (i == values.length) {
            buffer.write(0);
            buffer.write(1);
            buffer.write(0);
            int32(buffer, first);
            return;
        }

        stamp += SECTION_SIZE;
        if (stamp == 0) {
            Arrays.fill(table, 0);
            stamp = SECTION_SIZE;
        }
        int tableMask = table.length - 1;
        int count = 1;
        entries[0] = first;
        table[slot(first)] = stamp;
        Arrays.fill(indices, 0, i, 0);
        int previous = first;
        int index = 0;
        for (; i < values.length; i++) {
            int value = values[i];
            if (value != previous) {
                int slot = slot(value);
                while ((table[slot] & ~INDEX_MASK) == stamp && entries[table[slot] & INDEX_MASK] != value) {
                    slot = (slot + 1) & tableMask;
                }
                if ((table[slot] & ~INDEX_MASK) != stamp) {
                    table[slot] = stamp | count;
                    entries[count++] = value;
                }
                index = table[slot] & INDEX_MASK;
                previous = value;
            }
            indices[i] = index;
        }

        int bits = 16;
        for (int width : WIDTHS) {
            if (1 << width >= count) {
                bits = width;
                break;
            }
        }

        buffer.write(bits);
        buffer.write(count);
        buffer.write(count >>> 8);
        for (int j = 0; j < count; j++) {
            int32(buffer, entries[j]);
        }
        int perWord = 32 / bits;
        for (int start = 0; start < values.length; start += perWord) {
            int word = 0;
            for (int j = 0; j < perWord && start + j < values.length; j++) {
                word |= indices[start + j] << (j * bits);
            }
            int32(buffer, word);
        }
    }

    private static int slot(int value) {
        return (value * 0x9E3779B9) >>> (Integer.SIZE - TABLE_BITS);
    }

    private static void int32(ByteArrayOutputStream buffer, int value) {
        for (int shift = 0; shift < 32; shift += 8) {
            buffer.write(value >>> shift);
        }
    }
}
