import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/** Apply Bukkit API renames normally handled by the Paper plugin loader. */
public final class PreparePlugin {
    public static void main(String[] args) throws IOException {
        var path = Path.of(args[1]);
        Files.createDirectories(path.getParent());
        try (var in = new ZipInputStream(Files.newInputStream(Path.of(args[0])));
             var out = new ZipOutputStream(Files.newOutputStream(path))) {
            for (ZipEntry entry; (entry = in.getNextEntry()) != null;) {
                String name = entry.getName();
                var result = new ZipEntry(name);
                result.setTime(entry.getTime());
                out.putNextEntry(result);
                if (name.startsWith("org/terraform/") && name.endsWith(".class")) {
                    out.write(convert(in.readAllBytes()));
                } else {
                    in.transferTo(out);
                }
                out.closeEntry();
            }
        }
    }

    private static byte[] convert(byte[] bytes) {
        ClassReader reader = new ClassReader(bytes);
        ClassWriter writer = new ClassWriter(reader, ClassWriter.COMPUTE_MAXS);
        reader.accept(new ClassVisitor(Opcodes.ASM9, writer) {
            @Override
            public MethodVisitor visitMethod(int access, String name, String descriptor, String signature, String[] errors) {
                var out = super.visitMethod(access, name, descriptor, signature, errors);
                // RockyMountainsHandler already wrote the water. Only a live Bukkit
                // server can schedule the subsequent physics updates. Do not retain
                // a queue that would later flush through a missing scheduler.
                if (reader.getClassName().equals("org/terraform/coregen/bukkit/PhysicsUpdaterPopulator")
                    && name.equals("pushChange") && descriptor.equals("(Ljava/lang/String;Lorg/terraform/data/SimpleLocation;)V")) {
                    out.visitCode();
                    out.visitInsn(Opcodes.RETURN);
                    out.visitMaxs(0, 0);
                    out.visitEnd();
                    return null;
                }
                boolean population = reader.getClassName().equals("org/terraform/coregen/TerraformPopulator")
                    && name.equals("populate")
                    && descriptor.equals("(Lorg/terraform/data/TerraformWorld;Lorg/terraform/coregen/populatordata/PopulatorDataAbstract;)V");
                boolean groundLookup = reader.getClassName().equals("org/terraform/utils/GenUtils") && name.equals("getHighestGround");
                // Wells and dungeon walls consume a seeded random stream in map iteration order.
                // Preserve insertion order on initial load and when cloning cached schematics.
                boolean orderedLayout = reader.getClassName().equals("org/terraform/schematic/TerraSchematic")
                    || (reader.getClassName().equals("org/terraform/structure/room/CubeRoom") && name.equals("getFourWalls"));
                boolean preciseHeight = reader.getClassName().equals("org/terraform/coregen/HeightMap")
                    && name.equals("getPreciseHeight") && descriptor.equals("(Lorg/terraform/data/TerraformWorld;II)D");
                return new MethodVisitor(Opcodes.ASM9, out) {
                    private boolean locked;

                    @Override
                    public void visitEnd() {
                        if (population && !locked) throw new IllegalStateException("Missing decoration boundary");
                        super.visitEnd();
                    }

                    @Override
                    public void visitInsn(int opcode) {
                        // ChunkCache stores floats. A fresh double just below an integer can
                        // otherwise truncate one block lower than a later cache hit.
                        if (preciseHeight && opcode == Opcodes.DRETURN) {
                            super.visitInsn(Opcodes.D2F);
                            super.visitInsn(Opcodes.F2D);
                        }
                        super.visitInsn(opcode);
                    }

                    @Override
                    public void visitTypeInsn(int opcode, String type) {
                        if (orderedLayout && opcode == Opcodes.NEW && type.equals("java/util/HashMap")) {
                            type = "java/util/LinkedHashMap";
                        }
                        // Use the same height lookup as the live LimitedRegion path. Its
                        // post-generation cache refers to a different copy of the terrain.
                        if (groundLookup && opcode == Opcodes.INSTANCEOF
                            && type.equals("org/terraform/coregen/populatordata/PopulatorDataSpigotAPI")) {
                            type = "erodia/worldgen/TerrainRegion";
                        }
                        super.visitTypeInsn(opcode, type);
                    }

                    @Override
                    public void visitFieldInsn(int opcode, String owner, String name, String desc) {
                        // FractalLeaves.clone() shares the template's Random between trees.
                        // Draw from the origin's stream instead of advancing shared state.
                        if (opcode == Opcodes.GETFIELD && owner.equals("org/terraform/tree/FractalLeaves")
                            && name.equals("rand") && desc.equals("Ljava/util/Random;")) {
                            super.visitInsn(Opcodes.POP);
                            super.visitMethodInsn(Opcodes.INVOKESTATIC, "erodia/worldgen/TerrainRandom", "current", "()Ljava/util/Random;", false);
                            return;
                        }
                        if (opcode == Opcodes.GETSTATIC && owner.equals("org/terraform/utils/GenUtils")
                            && name.equals("RANDOMIZER") && desc.equals("Ljava/util/Random;")) {
                            super.visitMethodInsn(Opcodes.INVOKESTATIC, "erodia/worldgen/TerrainRandom", "current", "()Ljava/util/Random;", false);
                            return;
                        }
                        if (owner.equals("org/bukkit/Material") && name.equals("GRASS")) {
                            name = "SHORT_GRASS";
                        } else if (owner.equals("org/bukkit/entity/EntityType") && name.equals("MUSHROOM_COW")) {
                            name = "MOOSHROOM";
                        }
                        super.visitFieldInsn(opcode, owner, name, desc);
                    }

                    @Override
                    public void visitMethodInsn(int opcode, String owner, String name, String desc, boolean isInterface) {
                        if (orderedLayout && opcode == Opcodes.INVOKESPECIAL && name.equals("<init>")
                            && owner.equals("java/util/HashMap")) {
                            owner = "java/util/LinkedHashMap";
                        }
                        // The pinned plugin places ores before querying the decoration buffer.
                        if (population && owner.equals("org/terraform/structure/StructureBufferDistanceHandler")
                            && name.equals("canDecorateChunk") && desc.equals("(Lorg/terraform/data/TerraformWorld;II)[Z")) {
                            if (locked) throw new IllegalStateException("Duplicate decoration boundary");
                            locked = true;
                            super.visitMethodInsn(Opcodes.INVOKESTATIC, "erodia/worldgen/TerraformEngine",
                                "beginDecoration", "()V", false);
                        }
                        if (owner.equals("org/terraform/utils/noise/NoiseCacheHandler")
                            && (name.equals("getNoise") || name.equals("flushNoiseCaches"))) {
                            owner = "erodia/worldgen/TerrainNoise";
                        }
                        // Bukkit supplies a shared process-wide RNG. Give each decoration origin
                        // its own deterministic stream, including unseeded constructor calls.
                        if (owner.equals("java/util/Random") && name.equals("<init>") && desc.equals("()V")) {
                            super.visitMethodInsn(Opcodes.INVOKESTATIC, "erodia/worldgen/TerrainRandom", "current", "()Ljava/util/Random;", false);
                            super.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/util/Random", "nextLong", "()J", false);
                            desc = "(J)V";
                        } else if (owner.equals("java/lang/Math") && name.equals("random") && desc.equals("()D")) {
                            super.visitMethodInsn(Opcodes.INVOKESTATIC, "erodia/worldgen/TerrainRandom", "current", "()Ljava/util/Random;", false);
                            super.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/util/Random", "nextDouble", desc, false);
                            return;
                        } else if (owner.equals("java/util/Collections") && name.equals("shuffle") && desc.equals("(Ljava/util/List;)V")) {
                            super.visitMethodInsn(Opcodes.INVOKESTATIC, "erodia/worldgen/TerrainRandom", "current", "()Ljava/util/Random;", false);
                            desc = "(Ljava/util/List;Ljava/util/Random;)V";
                        }
                        // Schematics normally look up the plugin instance for its data folder and JAR.
                        if (reader.getClassName().equals("org/terraform/schematic/TerraSchematic")) {
                            if (owner.equals("org/terraform/main/TerraformGeneratorPlugin")
                                && name.equals("getDataFolder") && desc.equals("()Ljava/io/File;")) {
                                super.visitInsn(Opcodes.POP);
                                super.visitMethodInsn(Opcodes.INVOKESTATIC, "erodia/worldgen/TerraformEngine",
                                    "engineDirectory", desc, false);
                                return;
                            }
                            if (owner.equals("java/lang/Object") && name.equals("getClass") && desc.equals("()Ljava/lang/Class;")) {
                                super.visitInsn(Opcodes.POP);
                                super.visitLdcInsn(org.objectweb.asm.Type.getObjectType("org/terraform/main/TerraformGeneratorPlugin"));
                                return;
                            }
                        }
                        // These two listeners only flush writes to live Bukkit worlds.
                        // In-memory regions have no Bukkit world lifecycle.
                        if ((reader.getClassName().equals("org/terraform/coregen/bukkit/PhysicsUpdaterPopulator")
                            || reader.getClassName().equals("org/terraform/coregen/bukkit/NativeGeneratorPatcherPopulator"))
                            && owner.equals("org/bukkit/plugin/PluginManager") && name.equals("registerEvents")
                            && desc.equals("(Lorg/bukkit/event/Listener;Lorg/bukkit/plugin/Plugin;)V")) {
                            super.visitInsn(Opcodes.POP2);
                            super.visitInsn(Opcodes.POP);
                            return;
                        }
                        if (owner.equals("org/bukkit/block/Biome") || owner.equals("org/bukkit/Sound")
                            || owner.equals("org/bukkit/block/banner/PatternType")) {
                            isInterface = true;
                            if (opcode == Opcodes.INVOKEVIRTUAL) opcode = Opcodes.INVOKEINTERFACE;
                        }
                        super.visitMethodInsn(opcode, owner, name, desc, isInterface);
                        // Both tree builders use FRACTALTREES_BASE_NOISE. The legacy builder
                        // changes the frequency and the new one sets it only on a cache miss.
                        if (reader.getClassName().equals("org/terraform/tree/NewFractalTreeBuilder")
                            && owner.equals("erodia/worldgen/TerrainNoise") && name.equals("getNoise")
                            && desc.endsWith(")Lorg/terraform/utils/noise/FastNoise;")) {
                            super.visitInsn(Opcodes.DUP);
                            super.visitLdcInsn(0.05f);
                            super.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "org/terraform/utils/noise/FastNoise",
                                "SetFrequency", "(F)V", false);
                        }
                    }
                };
            }
        }, 0);
        return writer.toByteArray();
    }
}
