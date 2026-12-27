import java.net.URI
import java.security.MessageDigest

plugins {
    java
}

repositories {
    mavenCentral()
    maven("https://repo.papermc.io/repository/maven-public/")
}

val compat by sourceSets.creating
val localJar = providers.gradleProperty("terraformJar").orNull
val original = localJar?.let { file(it) } ?: layout.buildDirectory.file("downloads/TerraformGenerator-29.0.0.jar").get().asFile
val checksum = "5691671008122c5cd4f0d6356bfb773ff397c09e9b127d8ca2814830d19d3418be9ccedb9b4205c711af42ac1672674b203c5342cd0c0aa9664db3d7dd0277bf"

fun digest(bytes: ByteArray) = MessageDigest.getInstance("SHA-512").digest(bytes).joinToString("") { "%02x".format(it) }

val preparePluginJar by tasks.registering {
    doLast {
        if (localJar == null && !original.isFile) {
            original.parentFile.mkdirs()
            val url = URI("https://cdn.modrinth.com/data/8JQgYY94/versions/KQ3ODbOh/TerraformGenerator-29.0.0.jar").toURL()
            val bytes = url.openConnection().apply {
                connectTimeout = 30000
                readTimeout = 60000
                setRequestProperty("User-Agent", "ErodiaPE/ext-worldgen")
            }.getInputStream().use { it.readBytes() }
            check(digest(bytes) == checksum) { "Unexpected TerraformGenerator download" }
            original.writeBytes(bytes)
        } else {
            check(digest(original.readBytes()) == checksum) {
                "Expected the original Modrinth TerraformGenerator 29.0.0 JAR"
            }
        }
    }
}
val converted = layout.buildDirectory.file("compat/TerraformGenerator-1.21.11.jar")

val adaptPlugin by tasks.registering(JavaExec::class) {
    dependsOn(preparePluginJar)
    classpath = compat.runtimeClasspath
    mainClass.set("PreparePlugin")
    inputs.file(original)
    outputs.file(converted)
    args(original.absolutePath, converted.get().asFile.absolutePath)
}

dependencies {
    add(compat.implementationConfigurationName, "org.ow2.asm:asm:9.9")
    implementation("io.papermc.paper:paper-api:1.21.11-R0.1-SNAPSHOT")
    implementation("org.mockbukkit.mockbukkit:mockbukkit-v1.21:4.116.3")
    runtimeOnly("org.slf4j:slf4j-nop:2.0.17")
    implementation("commons-lang:commons-lang:2.6")
    implementation(files(converted).builtBy(adaptPlugin))
    testImplementation("org.junit.jupiter:junit-jupiter:5.11.4")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.withType<JavaCompile>().configureEach {
    options.release.set(21)
    options.encoding = "UTF-8"
}

tasks.test {
    useJUnitPlatform()
}

tasks.jar {
    archiveFileName.set("erodia-terraform.jar")
    manifest {
        attributes["Class-Path"] = configurations.runtimeClasspath.get().files.joinToString(" ") { "lib/${it.name}" }
    }
}

tasks.register<Sync>("installEngine") {
    dependsOn(tasks.jar)
    into(layout.buildDirectory.dir("engine"))
    from(tasks.jar)
    val mappings = file("../mappings.tsv")
    inputs.file(mappings)
    from(mappings)
    into("lib") { from(configurations.runtimeClasspath) }
}


tasks.wrapper {
    gradleVersion = "8.14.5"
    distributionSha256Sum = "6f74b601422d6d6fc4e1f9a1ab6522f642c2fdcbc15ae33ebd30ba3d7198e854"
}
