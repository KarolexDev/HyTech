plugins {
    idea
    java
    `maven-publish`
    // Pinned on purpose: a new plugin version should not change the build unasked.
    id("com.azuredoom.hytale-tools") version "1.0.54"
}

group = "com.karolex"
version = property("mod_version") as String

repositories {
    mavenCentral()
}

dependencies {
    compileOnly(libs.jetbrains.annotations)
    compileOnly(libs.jspecify)

    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.launcher)
}

// `test`: the mod's own tests. `solverTest`: the ported solver tests (about a minute).
tasks.withType<Test>().configureEach {
    jvmArgs("-Xss16m")
    testLogging {
        events("failed")
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
}
tasks.named<Test>("test") {
    useJUnitPlatform { excludeTags("solver") }
}
val solverTest by tasks.registering(Test::class) {
    description = "Runs the ported solver tests."
    group = "verification"
    testClassesDirs = sourceSets["test"].output.classesDirs
    classpath = sourceSets["test"].runtimeClasspath
    useJUnitPlatform { includeTags("solver") }
}

hytaleTools {
    javaVersion = property("java_version").toString().toInt()
    hytaleVersion = property("hytale_version").toString()
    patchline = property("patchline").toString()

    manifestGroup = property("manifest_group").toString()
    modId = property("mod_id").toString()
    modDescription = property("mod_description").toString()
    modUrl = property("mod_url").toString()
    modCredits = property("mod_author").toString()
    mainClass = property("main_class").toString()
    includesPack = property("includes_pack").toString().toBoolean()
    disabledByDefault = property("disabled_by_default").toString().toBoolean()
    // The lines between poles are drawn with the beam plugin; it must load before this mod.
    manifestOptionalDependencies = "Hytale:Beam=*"

    // Don't build the large hytale-assets.jar from Assets.zip for the IDE.
    generateAssetsBinary = false
    // Reload changed classes while the test server runs (best with JetBrains Runtime).
    hotSwapEnabled = true

    // Local Hytale install, set in the personal ~/.gradle/gradle.properties.
    findProperty("hytaleHomeOverride")?.toString()?.let { hytaleHomeOverride = it }
}

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(property("java_version").toString().toInt())
    }

    withSourcesJar()
}

tasks.named<Jar>("jar") {
    // project.property: inside a task block, property() would ask the task, not the project
    archiveBaseName.set(project.property("mod_name").toString())
}

tasks.withType<Jar> {
    manifest {
        attributes["Specification-Title"] = rootProject.name
        attributes["Specification-Version"] = version
        attributes["Implementation-Title"] = project.name
        attributes["Implementation-Version"] =
            providers.environmentVariable("COMMIT_SHA_SHORT")
                .map { "${version}-${it}" }
                .getOrElse(version.toString())
    }
}

publishing {
    repositories {
        // This is where you put repositories that you want to publish to.
        // Do NOT put repositories for your dependencies here.
    }

    publications {
        create<MavenPublication>("maven") {
            from(components["java"])
        }
    }
}

// IDEA no longer automatically downloads sources/javadoc jars for dependencies, so we need to explicitly enable the behavior.
idea {
    module {
        isDownloadSources = true
        isDownloadJavadoc = true
        // Local research folder, not part of the mod (ignored by git as well)
        excludeDirs.add(file("Playground"))
    }
}

tasks.register("incrementPatch") {
    group = "versioning"
    description = "Increments the patch version: 0.1.0 → 0.1.1"
    doLast {
        val propsFile = file("gradle.properties")
        val content = propsFile.readText()
        val regex = Regex("""mod_version=(\d+)\.(\d+)\.(\d+)""")
        val match = regex.find(content) ?: error("mod_version not found in gradle.properties")
        val newVersion = "${match.groupValues[1]}.${match.groupValues[2]}.${match.groupValues[3].toInt() + 1}"
        propsFile.writeText(content.replace(match.value, "mod_version=$newVersion"))
        println("✅ Patch bumped: ${match.groupValues[0].substringAfter("=")} → $newVersion")
    }
}

tasks.register("incrementMinor") {
    group = "versioning"
    description = "Increments the minor version: 0.1.0 → 0.2.0"
    doLast {
        val propsFile = file("gradle.properties")
        val content = propsFile.readText()
        val regex = Regex("""mod_version=(\d+)\.(\d+)\.(\d+)""")
        val match = regex.find(content) ?: error("mod_version not found in gradle.properties")
        val newVersion = "${match.groupValues[1]}.${match.groupValues[2].toInt() + 1}.0"
        propsFile.writeText(content.replace(match.value, "mod_version=$newVersion"))
        println("✅ Minor bumped: ${match.groupValues[0].substringAfter("=")} → $newVersion")
    }
}

tasks.register("incrementMajor") {
    group = "versioning"
    description = "Increments the major version: 0.1.0 → 1.0.0"
    doLast {
        val propsFile = file("gradle.properties")
        val content = propsFile.readText()
        val regex = Regex("""mod_version=(\d+)\.(\d+)\.(\d+)""")
        val match = regex.find(content) ?: error("mod_version not found in gradle.properties")
        val newVersion = "${match.groupValues[1].toInt() + 1}.0.0"
        propsFile.writeText(content.replace(match.value, "mod_version=$newVersion"))
        println("✅ Major bumped: ${match.groupValues[0].substringAfter("=")} → $newVersion")
    }
}
