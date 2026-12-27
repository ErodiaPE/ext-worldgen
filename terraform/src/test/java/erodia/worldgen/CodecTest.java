package erodia.worldgen;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class CodecTest {
    @Test
    void uniformAndPackedPalettes() {
        var uniform = new int[4096];
        var mixed = new int[4096];
        for (int i = 0; i < mixed.length; i++) {
            mixed[i] = 0xF0000000 + i % 5; // 5 entries -> 3 bits, 10 per word, 410 words
        }
        var codec = new Codec();
        codec.section(mixed, null, uniform);
        var in = ByteBuffer.wrap(codec.bytes()).order(ByteOrder.LITTLE_ENDIAN);

        assertEquals(0x31475745, in.getInt()); // "EWG1"
        assertEquals(1, in.get());
        assertEquals(3, in.get());
        assertEquals(5, in.getShort());
        for (int i = 0; i < 5; i++) {
            assertEquals(0xF0000000 + i, in.getInt());
        }
        int first = in.getInt();
        for (int i = 0; i < 10; i++) {
            assertEquals(i % 5, first >>> (i * 3) & 7);
        }
        in.position(in.position() + 409 * 4);
        assertEquals(0, in.get());
        assertEquals(1, in.getShort());
        assertEquals(0, in.getInt());
        assertEquals(0, in.remaining());
    }

    @Test
    void matchesPreviousEncodingAtEveryWidth() {
        var codec = new Codec();
        var reference = new ByteArrayOutputStream();
        reference.writeBytes(new byte[]{'E', 'W', 'G', '1'});

        for (int count : new int[]{1, 2, 3, 5, 9, 17, 33, 65, 257, 4096}) {
            var blocks = new int[4096];
            var water = new int[4096];
            var biomes = new int[4096];
            for (int i = 0; i < blocks.length; i++) {
                int entry = count - 1 - (i % count);
                blocks[i] = switch (entry) {
                    case 0 -> Integer.MIN_VALUE;
                    case 1 -> -1;
                    case 2 -> 0;
                    case 3 -> Integer.MAX_VALUE;
                    default -> 0xF0000000 + entry;
                };
                water[i] = i % 11 < 3 ? 0xA0000000 : 0;
                biomes[i] = i / 16 % 5;
            }

            codec.biomes(biomes);
            codec.section(blocks, water);
            codec.section(water, null);
            codec.section(blocks, null, water);
            referenceSection(reference, blocks, water, biomes);
            referenceSection(reference, water, null, biomes);
            referenceSection(reference, blocks, null, water);
        }
        assertArrayEquals(reference.toByteArray(), codec.bytes());
    }

    private static void referenceSection(ByteArrayOutputStream out, int[] blocks, int[] water, int[] biomes) {
        out.write(water == null ? 1 : 2);
        referencePalette(out, blocks);
        if (water != null) {
            referencePalette(out, water);
        }
        referencePalette(out, biomes);
    }

    private static void referencePalette(ByteArrayOutputStream out, int[] values) {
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
            for (int width : new int[]{1, 2, 3, 4, 5, 6, 8, 16}) {
                if (1 << width >= entries.size()) {
                    bits = width;
                    break;
                }
            }
        }
        out.write(bits);
        out.write(entries.size());
        out.write(entries.size() >>> 8);
        entries.forEach(value -> referenceInt32(out, value));
        if (bits == 0) {
            return;
        }
        int perWord = 32 / bits;
        for (int start = 0; start < indices.length; start += perWord) {
            int word = 0;
            for (int i = 0; i < perWord && start + i < indices.length; i++) {
                word |= indices[start + i] << (i * bits);
            }
            referenceInt32(out, word);
        }
    }

    private static void referenceInt32(ByteArrayOutputStream out, int value) {
        for (int shift = 0; shift < 32; shift += 8) {
            out.write(value >>> shift);
        }
    }

    @Test
    void mappings() {
        var warnings = new ArrayList<String>();
        var mappings = new Mappings(List.of("B\tminecraft:air\t4294967295", "M\tminecraft:desert\t2",
            "M\tminecraft:cherry_grove\t192", "M\tminecraft:dripstone_caves\t188"), warnings::add);

        assertEquals(-1, mappings.block("minecraft:air"));
        assertEquals(2, mappings.biome("minecraft:desert"));
        assertEquals(192, mappings.biome("terraformgenerator:cherry_grove"));
        assertEquals(188, mappings.biome("terraformgenerator:crystalline_cluster"));
        assertEquals(1, mappings.biome("custom:a"));
        assertEquals(1, mappings.biome("custom:a"));
        assertEquals(1, warnings.size());
        assertThrows(IllegalStateException.class, () -> mappings.block("minecraft:stone"));
    }

    @Test
    void unsortedBlockProperties() {
        var mappings = new Mappings(List.of("B\tminecraft:oak_stairs[facing=north,half=top,waterlogged=false]\t7"),
            warning -> {
            });

        assertEquals(7, mappings.block("minecraft:oak_stairs[waterlogged=false,facing=north,half=top]"));
        assertThrows(IllegalStateException.class,
            () -> mappings.block("minecraft:oak_stairs[waterlogged=true,facing=north,half=top]"));
    }
}
