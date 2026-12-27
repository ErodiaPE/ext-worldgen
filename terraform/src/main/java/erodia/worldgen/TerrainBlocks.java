package erodia.worldgen;

import org.bukkit.Material;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.Directional;
import org.bukkit.block.data.type.PointedDripstone;
import org.bukkit.block.data.type.SeaPickle;
import org.mockbukkit.mockbukkit.block.data.BlockDataMock;
import org.mockbukkit.mockbukkit.block.data.WallDataMock;
import org.mockbukkit.mockbukkit.block.data.WaterloggedDataMock;

import java.util.EnumMap;
import java.util.Locale;
import java.util.Set;

/** Block data needed by Terraform's decorators but missing from MockBukkit. */
final class TerrainBlocks {
    static final class GroundCover extends BlockDataMock implements Directional {
        private BlockFace facing = BlockFace.NORTH;
        private String amount;

        GroundCover(Material material, String properties) {
            super(material);
            for (String pair : properties.split(",")) {
                if (pair.startsWith("facing=")) facing = BlockFace.valueOf(pair.substring(7).toUpperCase(Locale.ROOT));
                else amount = pair;
            }
        }

        private GroundCover(GroundCover other) {
            super(other);
            facing = other.facing;
            amount = other.amount;
        }

        @Override public BlockFace getFacing() { return facing; }
        @Override public void setFacing(BlockFace face) { facing = face; }
        @Override public Set<BlockFace> getFaces() {
            return Set.of(BlockFace.NORTH, BlockFace.SOUTH, BlockFace.WEST, BlockFace.EAST);
        }
        @Override public GroundCover clone() { return new GroundCover(this); }
        @Override public String getAsString() {
            return getMaterial().getKey() + "[facing=" + facing.name().toLowerCase(Locale.ROOT) + "," + amount + "]";
        }
    }

    static final class Wall extends WallDataMock {
        private final EnumMap<BlockFace, Height> heights = new EnumMap<>(BlockFace.class);

        Wall(Material material) {
            super(material);
        }

        Wall(Material material, String properties) {
            this(material);
            for (String pair : properties.split(",")) {
                if (pair.isEmpty()) continue;
                String[] parts = pair.split("=", 2);
                switch (parts[0]) {
                    case "up" -> setUp(Boolean.parseBoolean(parts[1]));
                    case "waterlogged" -> setWaterlogged(Boolean.parseBoolean(parts[1]));
                    default -> setHeight(BlockFace.valueOf(parts[0].toUpperCase(Locale.ROOT)),
                        Height.valueOf(parts[1].toUpperCase(Locale.ROOT)));
                }
            }
        }

        private Wall(Wall other) {
            super(other);
            heights.putAll(other.heights);
        }

        @Override public Height getHeight(BlockFace face) { return heights.getOrDefault(face, Height.NONE); }
        @Override public void setHeight(BlockFace face, Height height) { heights.put(face, height); }
        @Override public Wall clone() { return new Wall(this); }
        @Override public String getAsString() {
            return (getMaterial().getKey() + "[east=" + getHeight(BlockFace.EAST) + ",north=" + getHeight(BlockFace.NORTH)
                + ",south=" + getHeight(BlockFace.SOUTH) + ",up=" + isUp() + ",waterlogged=" + isWaterlogged()
                + ",west=" + getHeight(BlockFace.WEST) + "]").toLowerCase(Locale.ROOT);
        }
    }

    static final class Dripstone extends WaterloggedDataMock implements PointedDripstone {
        private BlockFace direction = BlockFace.UP;
        private Thickness thickness = Thickness.TIP;

        Dripstone() {
            super(Material.POINTED_DRIPSTONE);
        }

        private Dripstone(Dripstone other) {
            super(other);
            direction = other.direction;
            thickness = other.thickness;
        }

        @Override public BlockFace getVerticalDirection() { return direction; }
        @Override public void setVerticalDirection(BlockFace face) { direction = face; }
        @Override public Set<BlockFace> getVerticalDirections() { return Set.of(BlockFace.UP, BlockFace.DOWN); }
        @Override public Thickness getThickness() { return thickness; }
        @Override public void setThickness(Thickness value) { thickness = value; }
        @Override public Dripstone clone() { return new Dripstone(this); }
        @Override public String getAsString() {
            return "minecraft:pointed_dripstone[thickness=" + thickness.name().toLowerCase(Locale.ROOT)
                + ",vertical_direction=" + direction.name().toLowerCase(Locale.ROOT) + ",waterlogged=" + isWaterlogged() + "]";
        }
    }

    static final class Pickle extends WaterloggedDataMock implements SeaPickle {
        private int count = 1;

        Pickle() {
            super(Material.SEA_PICKLE);
        }

        private Pickle(Pickle other) {
            super(other);
            count = other.count;
        }

        @Override public int getPickles() { return count; }
        @Override public void setPickles(int value) { count = value; }
        @Override public int getMinimumPickles() { return 1; }
        @Override public int getMaximumPickles() { return 4; }
        @Override public Pickle clone() { return new Pickle(this); }
        @Override public String getAsString() {
            return "minecraft:sea_pickle[pickles=" + count + ",waterlogged=" + isWaterlogged() + "]";
        }
    }
}
