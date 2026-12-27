## 0.1.5

* Keep neighbouring Overworld decoration dependencies cached across a 16-chunk view sweep by increasing the terrain cache capacity.

Rebuild the PHP module and the optional Terraform engine package from this release. Existing chunks stay saved; newly generated chunks may differ at old borders.

## 0.1.4

* Keep the same block placement order for wells and dungeon walls across JVM restarts and cached schematic loads.
* Separate the noise settings for bog rivers and muddy bogs, badlands walls and details, and shattered savanna crevices and height scaling.
* Compare the same forest, dungeon, well and bog chunks in independent JVMs with different generation orders.

Rebuild the optional Terraform engine with this installer. Existing chunks stay saved. Newly generated chunks in the affected biomes may change at old borders.

## 0.1.3

* Keep Rocky Mountains water placement without queuing live Bukkit physics. This prevents a null scheduler failure during long exploration.
* Allow trees and cave decoration in areas reserved for large structures that the adapter cannot place. The normal spawn buffer and supported small structures remain in use.
* Run the ore pass in parallel, keep mutable tree templates protected, and reduce temporary allocations for neighbouring terrain and noise lookups.
* Read Bedrock block, biome and water arrays directly when encoding chunks. The EWG1 format is unchanged.

Update the native module and rebuild the optional Terraform engine with this version of the installer. Existing worlds retain their saved chunks. Newly generated Terraform chunks may differ around previously reserved sites. Use a fresh world for consistent borders.

## 0.1.2

* Match TerraformGenerator's cached height precision on the first terrain pass. This prevents a one-block difference at rare shorelines when chunks are recomputed after cache eviction.
* Include a cold-cache shoreline check alongside the cross-chunk tree and worker-order tests.

Rebuild the optional Java engine from this setup archive to get the fix. Existing saved terrain stays as it is.

## 0.1.1

* Generate each Terraform decoration origin once per cache entry and merge branches and leaves across chunk boundaries in a stable order. Make the random stream and branch noise independent of worker order.
* Generate base terrain and encode Terraform chunks concurrently within a world. Reuse biome palettes and common block states, and coalesce overlapping requests.
* Speed up uniform palettes and Nether and End encoding while preserving the Bedrock output format.
* Test cross-border oak branches and compare serial and parallel forest generation in CI.

Update the PHP module **and** rebuild the Terraform engine from the matching setup archive. Use a fresh world for consistent borders. Existing chunks are preserved. The PocketMine integration branch also allows concurrent generation of adjacent chunks. Large TerraformGenerator post-generation and jigsaw structures remain unavailable.

## 0.1.0

First public version of the ErodiaPE PHP extension for in-process terrain generation.

* Bedrock Overworld, Nether and End with per-world structure settings.
* Optional experimental TerraformGenerator integration with Java 21. Use the separate setup archive and follow INSTALL.md.
* Choose the module matching the operating system, PHP minor version and thread-safe ABI. Keep the notices bundled with it.

The PocketMine fork must have the matching generator integration. This module returns terrain, block layers and biomes. It does not implement gameplay, block entity contents or exact parity with BDS. Large TerraformGenerator post-generation and jigsaw structures are unavailable. See README.md for details.
