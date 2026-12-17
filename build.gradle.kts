// nations: a nation (faction) manager for arbor, built on its public API only. Same compiler rules as
// arbor: --release 21, -Xlint:all -Werror, reproducible jar. No third-party dependencies, so the unit
// tests are plain Java (test-src/, a tiny assertion harness, run by the unitTest task as part of check).
plugins { java }

sourceSets {
    main {
        java.setSrcDirs(listOf("src"))
        resources.setSrcDirs(listOf("resources"))
    }
    test {
        java.setSrcDirs(listOf("test-src"))
        resources.setSrcDirs(emptyList<String>())
    }
}

// Substituted by the included arbor build (settings.gradle.kts).
dependencies {
    compileOnly("dev.danielstephenson.arbor:api")
    // The core uses only arbor's plain records (ChunkPos), so the tests need the api jar too, still no server.
    testImplementation("dev.danielstephenson.arbor:api")
}

tasks.withType<JavaCompile>().configureEach {
    options.release.set(21)
    options.encoding = "UTF-8"
    options.compilerArgs.addAll(listOf("-Xlint:all", "-Werror"))
}

// The tests exercise only the pure core (plus arbor's plain value records), no server.
val unitTest by tasks.registering(JavaExec::class) {
    group = "verification"
    description = "Runs the plain-Java unit tests of the pure core."
    dependsOn("testClasses")
    classpath = sourceSets["test"].runtimeClasspath + sourceSets["main"].output
    mainClass.set("dev.danielstephenson.arbor.nations.CoreTests")
}
// The crash tests drive arbor's real FileDataStore (reached by reflection) in a temp folder: needs the agent classes,
// built by `./gradlew :agent:classes` in the arbor checkout (check.sh does it first).
val arborRepoDir = providers.gradleProperty("arborRepo").orNull ?: System.getenv("ARBOR_REPO") ?: "../arbor"
val crashTest by tasks.registering(JavaExec::class) {
    group = "verification"
    description = "Kills the mod at every store write of a scripted session and checks the data after a restart."
    dependsOn("testClasses")
    classpath = sourceSets["test"].runtimeClasspath + sourceSets["main"].output + files("$arborRepoDir/agent/build/classes/java/main")
    mainClass.set("dev.danielstephenson.arbor.nations.CrashTests")
}
tasks.named("check") { dependsOn(unitTest, crashTest) }

tasks.jar {
    archiveFileName.set("nations.jar")
    isPreserveFileTimestamps = false
    isReproducibleFileOrder = true
}
