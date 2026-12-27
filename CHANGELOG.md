## 0.1.0

First public version of the ErodiaPE PHP extension for in-process terrain generation.

* Bedrock Overworld, Nether and End with per-world structure settings.
* Optional experimental TerraformGenerator integration with Java 21. Use the separate setup archive and follow INSTALL.md.
* Choose the module matching the operating system, PHP minor version and thread-safe ABI. Keep the notices bundled with it.

The PocketMine fork must have the matching generator integration. This module returns terrain, block layers and biomes. It does not implement gameplay, block entity contents or exact parity with BDS. Large TerraformGenerator post-generation and jigsaw structures are unavailable. See README.md for details.
