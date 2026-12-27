# ext-worldgen

[![CI](https://github.com/ErodiaPE/ext-worldgen/actions/workflows/ci.yml/badge.svg)](https://github.com/ErodiaPE/ext-worldgen/actions/workflows/ci.yml)

PHP ZTS extension for [ErodiaPE/PocketMine-MP](https://github.com/ErodiaPE/PocketMine-MP). It generates Bedrock terrain in the PHP process using [Helix Worldgen](https://github.com/helix-bedrock/worldgen/tree/c48433627b81). The optional [TerraformGenerator](https://modrinth.com/plugin/terraformgenerator) adapter loads Java 21 through JNI. There is no separate generator service, listening port or Paper server.

## Install

1. Download the [release](https://github.com/ErodiaPE/ext-worldgen/releases) for your operating system, PHP minor version and thread-safe ABI. Use `php -v` and `php --ini` with the PHP executable that runs PocketMine.
2. Extract the archive and add a single line to that PHP configuration. For Windows x64 PHP 8.5 TS VS17 use `extension="C:/Erodia/php_worldgen.dll"`. For Linux x86-64 glibc use `extension="/opt/erodia/worldgen.so"`.
3. Check `php --ri worldgen`. For the optional Terraform generator, follow [INSTALL.md](INSTALL.md) using the separate setup archive.
4. Restart PocketMine with a PHAR containing the [generator integration](https://github.com/ErodiaPE/PocketMine-MP/tree/feature/vanilla-terraform-worldgen). Use a new world name. Existing chunks and saved generator settings remain unchanged.

| PocketMine generator | Extension dimension | What `structures=false` skips |
| --- | --- | --- |
| `vanilla` | `overworld` | Overworld structure pass |
| `vanilla_nether` | `nether` | Fortresses, bastions, ruined portals and fossil features |
| `vanilla_end` | `end` | End cities, pillars and gateways |
| `terraform` | `terraform` | Supported TerraformGenerator structures |
| `void` | Built into the PHAR | Always empty, including spawn. Use spectator mode to avoid falling. |

Merge the required entries into the existing `worlds` section of `pocketmine.yml`. Structures are enabled by default. Decorations, ores and plants can still appear with structures disabled. PocketMine's original `nether` generator remains available.

```yaml
worlds:
  my_nether:
    generator: vanilla_nether
    seed: 236621124415672384
    preset: "structures=true"
  my_end:
    generator: vanilla_end
    seed: 236621124415672384
    preset: "structures=false"
  my_overworld:
    generator: vanilla
    seed: 236621124415672384
  my_terraform:
    generator: terraform
    seed: 236621124415672384
  empty:
    generator: void
```

## API

```php
$frame = erodia_worldgen_chunk("nether", 236621124415672384, true, 20, 3);
```

Arguments are the dimension, signed 64-bit seed, structure flag and signed X/Z **chunk** coordinates. Invalid dimensions and out-of-bounds coordinates throw `ValueError`. Generation failures throw `Exception`. The return value is an EWG1 binary frame of 24 subchunks, bottom to top, spanning block Y from -64 to 319. Each subchunk holds a layer count, one or two Bedrock block hash palettes and a biome palette in XZY order. See [the standalone decoder test](tests/smoke.php).

## Generation limits

* Bedrock generation has [known differences](https://github.com/helix-bedrock/worldgen/blob/c48433627b81/STATUS.md), including some Nether lava blocks. Regression tests cover the full primary block layer of five BDS 1.26.66.1 reference chunks with random ticks disabled. They do not establish parity across all seeds and versions.
* The experimental Java integration runs TerraformGenerator 29.0.0 base terrain and decoration code on an in-memory Bukkit API. It supports the small structure pass, including underground dungeons and desert wells. Large post-generation and jigsaw structures requiring a live Bukkit world are unavailable. The adapter leaves these sites open to decoration. It places water but does not schedule Bukkit physics updates. Each decoration origin starts from clean terrain. The adapter merges its writes in coordinate order across a 5 by 5 chunk region. Features extending beyond two neighbouring chunks can still be clipped. Surface biomes apply throughout each column. Unknown biomes use plains.
* A single JVM is initialized lazily with a maximum heap of 1 GiB. Allow additional memory for PHP, native generation and Java runtime overhead. Workers can generate terrain and encode chunks concurrently within a Terraform world. Switching the seed or structure setting takes an exclusive lock because the plugin uses global settings. Ore placement can run in parallel. The remaining decoration stage is serialized to protect mutable tree templates. Bedrock workers share a bounded cache of eight generators.
* The format carries block layers and biomes. Entities, inventory contents, loot, scheduled ticks, block entity NBT, portal travel and the dragon fight require separate support. PocketMine can replace unsupported states with `info_update`.

## Build and test

Use Go 1.26 and a 64-bit JDK 21 with `JAVA_HOME` set. Build scripts stage the pinned registry data, compile the Go archive and link the PHP library. The runtime has no Go installation requirement.

On Linux x86-64 install a C compiler and the target ZTS PHP's development headers with `php-config` on PATH.

```sh
sh build-linux.sh
php -n -d "extension=$PWD/build/worldgen.so" tests/smoke.php
```

On Windows use the VS17 PHP 8.5 TS x64 devel pack, Visual Studio C++ x64 tools, MSYS2 UCRT64 GCC and binutils, and LLVM lld-link. Override `MINGW_BIN` or `LLD_LINK` for custom locations.

```powershell
.\build-windows.cmd C:\php-sdk\php-8.5.12-devel-vs17-x64
php -n -d "extension=$PWD\build\php_worldgen.dll" tests/smoke.php
```

Set `BEDROCK_ONLY=1` on Linux or append `--bedrock-only` on Windows to omit JNI and the JDK requirement. Run `go test ./...` and `go vet ./...` for the Bedrock reference tests.

To rebuild the optional engine, set `POCKETMINE_PATH` to a matching PocketMine source checkout with its Composer dependencies installed. Use PocketMine's PHP binary. The mapping generator validates 29,671 Java states and 65 biomes.

```sh
sh scripts/mappings.sh
(cd terraform && sh gradlew test installEngine)
php -n -d "extension=$PWD/build/worldgen.so" -d "worldgen.terraform_dir=$PWD/terraform/build/engine" tests/smoke.php --terraform
```

## Upgrading from earlier versions

Replace the PHP module and rebuild the optional Java engine from the matching setup archive. The Terraform fixes require the new Java engine. Start a new world to see it throughout the map. Already saved chunks stay unchanged and can form visible seams next to new ones.

The matching PocketMine branch can schedule adjacent complete chunks together. For a machine with spare cores, try 9 async workers, `chunk-generation.reserve-worker: true` and `chunk-generation.population-queue-size: 16` in the corresponding sections of `pocketmine.yml`. This leaves a worker for other asynchronous tasks. Check memory use and tick times before increasing those settings. The first Terraform request includes JVM startup and cold terrain generation.

## Releases and licensing

CI builds Linux PHP 8.1 through 8.5 ZTS and Windows PHP 8.5 TS. It tests the Java installer and JNI on both systems. Pushing a numeric version tag matching the PHP module version reruns verification before publishing the tested packages with SHA-256 checksums. See [CHANGELOG.md](CHANGELOG.md).

Original extension code is licensed under [LGPL-3.0](LICENSE). Linked libraries and data retain their terms. Read the [Helix license](https://github.com/helix-bedrock/worldgen/blob/c48433627b81/LICENSE), [additional permissions](https://github.com/helix-bedrock/worldgen/blob/c48433627b81/ADDITIONAL-PERMISSIONS.md) and [notices](notices) before deployment or redistribution. Helix places restrictions on commercial distribution. Mapping inputs come from [Geyser](https://github.com/GeyserMC/mappings/tree/2f0a8da200084688ec0919b59abf062977f50aef) and [PrismarineJS](https://github.com/PrismarineJS/minecraft-data/tree/0472b895985a7be903a86dfd8ce814c1edb8d8d2). The optional installer fetches third-party Java dependencies locally.

This project is not affiliated with Mojang or Microsoft.
