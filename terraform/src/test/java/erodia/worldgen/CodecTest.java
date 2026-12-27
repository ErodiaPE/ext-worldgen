package erodia.worldgen;

import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.List;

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
