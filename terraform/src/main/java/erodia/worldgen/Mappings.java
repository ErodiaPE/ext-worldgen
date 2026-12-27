package erodia.worldgen;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/** Java state names and biome keys mapped to Bedrock network IDs. */
final class Mappings {
    private static final int PLAINS_ID = 1;

    private final Map<String, Integer> blocks = new HashMap<>();
    private final Map<String, Integer> biomes = new HashMap<>();
    private final Set<String> warned = ConcurrentHashMap.newKeySet();
    private final Consumer<String> warn;

    Mappings(List<String> lines, Consumer<String> warn) {
        this.warn = warn;
        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i);
            if (i == 0 && line.startsWith("\uFEFF")) {
                line = line.substring(1);
            }
            if (line.isBlank()) {
                continue;
            }
            String[] columns = line.split("\t", -1);
            if (columns.length == 3 && columns[0].equals("B")) {
                blocks.put(columns[1], Integer.parseUnsignedInt(columns[2]));
            } else if (columns.length == 3 && columns[0].equals("M")) {
                biomes.put(columns[1], Integer.parseInt(columns[2]));
            } else {
                throw new IllegalArgumentException("Invalid mappings.tsv line " + (i + 1));
            }
        }
    }

    int block(String state) {
        Integer hash = blocks.get(state);
        int open = state.indexOf('[');
        if (hash == null && open >= 0 && state.endsWith("]")) {
            // TSV keys have sorted properties, Java does not guarantee that order.
            String[] pairs = state.substring(open + 1, state.length() - 1).split(",");
            Arrays.sort(pairs);
            hash = blocks.get(state.substring(0, open + 1) + String.join(",", pairs) + "]");
        }
        if (hash == null) {
            throw new IllegalStateException("Unknown block state: " + state);
        }
        return hash;
    }

    int biome(String name) {
        // Use the nearest vanilla biome for TerraformGenerator's custom colour variants.
        String vanilla = switch (name) {
            case "terraformgenerator:cherry_grove" -> "minecraft:cherry_grove";
            case "terraformgenerator:muddy_bog" -> "minecraft:swamp";
            case "terraformgenerator:scarlet_forest" -> "minecraft:forest";
            case "terraformgenerator:crystalline_cluster" -> "minecraft:dripstone_caves";
            default -> name;
        };
        Integer id = biomes.get(vanilla);
        if (id != null) {
            return id;
        }
        if (warned.add(name)) {
            warn.accept("Unknown biome " + name + ", sending plains");
        }
        return PLAINS_ID;
    }
}
