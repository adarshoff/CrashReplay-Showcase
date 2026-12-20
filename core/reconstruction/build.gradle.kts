plugins {
    id("crashreplay.jvm.library")
}

dependencies {
    api(projects.core.model)
}

tasks.test {
    // Lets SyntheticTraceFilesTest find testdata/ without guessing at relative paths.
    systemProperty("crashreplay.testdata", rootProject.file("testdata").absolutePath)
}

// Regenerates testdata/synthetic/. Checked-in output is verified against the
// generator by SyntheticTraceFilesTest, so run this after changing a scenario.
val generateSyntheticTraces by tasks.registering(JavaExec::class) {
    group = "crashreplay"
    description = "Writes the synthetic CSV traces into testdata/synthetic/."
    mainClass.set("com.crashreplay.core.reconstruction.SyntheticTraceWriter")
    classpath = sourceSets["main"].runtimeClasspath
    args(rootProject.file("testdata/synthetic").absolutePath)
}
