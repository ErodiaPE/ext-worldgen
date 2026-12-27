import erodia.worldgen.TerraformEngine;
import org.terraform.coregen.bukkit.PhysicsUpdaterPopulator;
import org.terraform.data.SimpleLocation;
import org.terraform.data.TerraformWorld;
import org.terraform.structure.StructureBufferDistanceHandler;

public final class AdapterCheck {
    public static void main(String[] args) throws Exception {
        TerraformEngine.init(args[0]);
        long seed = 236621124415672384L;
        TerraformEngine.generate(seed, true, 0, 0);
        var world = TerraformWorld.get("erodia_" + seed + "_true", seed);
        boolean[] allowed = StructureBufferDistanceHandler.canDecorateChunk(world, -108, -108);
        System.out.println("Surface and cave decoration: " + allowed[0] + ", " + allowed[1]);
        // RockyMountainsHandler requests live Bukkit physics after placing its water.
        for (int i = 0; i < 128; i++) {
            PhysicsUpdaterPopulator.pushChange(world.getName(), new SimpleLocation(16 * i, 70, 0));
        }
        if (!PhysicsUpdaterPopulator.cache.isEmpty()) throw new AssertionError("Pending Bukkit physics");
        if (!allowed[0] || !allowed[1]) throw new AssertionError("Decorations suppressed by unavailable structures");
    }
}
