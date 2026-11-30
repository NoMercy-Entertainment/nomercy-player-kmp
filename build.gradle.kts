// Plugins are put on the build classpath once, here, so the Kotlin Gradle plugin
// is not loaded per subproject. Each package applies what it needs by alias.
plugins {
    alias(libs.plugins.kotlin.multiplatform) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.android.kmp.library) apply false
    alias(libs.plugins.skie) apply false
    alias(libs.plugins.detekt) apply false
    alias(libs.plugins.binary.compatibility.validator) apply false
    alias(libs.plugins.maven.publish) apply false
    alias(libs.plugins.compose.multiplatform) apply false
    alias(libs.plugins.compose.compiler) apply false
}

// Consumers link against a klib's unique name: pin the pre-monorepo names
// (nomercy-player-core-kmp:testing, ...) on the native and wasm targets.
val klibNameRoots: Map<String, String> = mapOf(
    ":core" to "nomercy-player-core-kmp",
    ":video-player" to "nomercy-video-player-kmp",
    ":music-player" to "nomercy-music-player-kmp",
)

subprojects {
    val project = this
    val owner: String? = klibNameRoots.keys.firstOrNull { root -> project.path == root || project.path.startsWith("$root:") }
    if (owner != null) {
        val oldName: String = klibNameRoots.getValue(owner) + project.path.removePrefix(owner).let { rest ->
            if (rest.isEmpty()) "" else rest
        }
        project.plugins.withId("org.jetbrains.kotlin.multiplatform") {
            project.extensions.configure<org.jetbrains.kotlin.gradle.dsl.KotlinMultiplatformExtension> {
                targets.configureEach {
                    val klibTarget: Boolean = platformType in setOf(
                        org.jetbrains.kotlin.gradle.plugin.KotlinPlatformType.native,
                        org.jetbrains.kotlin.gradle.plugin.KotlinPlatformType.wasm,
                        org.jetbrains.kotlin.gradle.plugin.KotlinPlatformType.js,
                    )
                    if (klibTarget) {
                        compilations.configureEach {
                            compileTaskProvider.configure {
                                compilerOptions.moduleName.set(oldName)
                            }
                        }
                    }
                }
            }
        }
    }
}
