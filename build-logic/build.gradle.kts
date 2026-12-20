plugins {
    `kotlin-dsl`
}

kotlin {
    jvmToolchain(17)
}

// `implementation`, not `compileOnly`: the convention plugins in src/main/kotlin are
// precompiled SCRIPT plugins that use `plugins { id("...") }` blocks, and Gradle
// resolves those ids against this project's runtime classpath.
dependencies {
    implementation(libs.android.gradlePlugin)
    implementation(libs.kotlin.gradlePlugin)
    implementation(libs.compose.compiler.gradlePlugin)
    implementation(libs.ksp.gradlePlugin)
    implementation(libs.hilt.gradlePlugin)
}
