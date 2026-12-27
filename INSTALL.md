# TerraformGenerator setup

Use the release archive named `worldgen-TerraformGenerator-setup-<version>.zip`. Install a 64-bit JDK 21, set `JAVA_HOME` and extract the archive to a permanent directory. Open a terminal there. Run the following command once with Internet access.

Windows PowerShell

```powershell
cd terraform
.\gradlew.bat installEngine
```

Linux

```sh
cd terraform
sh gradlew installEngine
```

The wrapper obtains Gradle 8.14.5. The build downloads [TerraformGenerator 29.0.0](https://modrinth.com/plugin/terraformgenerator/version/KQ3ODbOh), checks its SHA-512 digest, adapts a local copy and resolves its API libraries. You can supply an existing original JAR with `-PterraformJar=/absolute/path/TerraformGenerator.jar`. No Minecraft server or Go installation is involved.

Point `worldgen.terraform_dir` at the absolute path of **terraform/build/engine**. Keep the whole directory together, including `lib/` and `mappings.tsv`. Set `worldgen.java_home` to the Java 21 installation if the PocketMine process lacks `JAVA_HOME`. Restart PocketMine. The JVM runs inside PHP only when a Terraform chunk is requested. Generation does not need network access.

The optional generator is experimental. See the [limitations](README.md#generation-limits) before enabling it.
