import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.plugin.mpp.apple.XCFramework
import org.jetbrains.kotlin.gradle.plugin.mpp.apple.XCFrameworkConfig

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.kmp.library)
    alias(libs.plugins.maven.publish)
}

// The stand-ins, shipped.
//
// Every consumer that tests against this player needs a backend that does not
// decode anything, and every one of them was writing their own. Three fakes for
// one interface is three answers to "what does this engine do when a seek lands
// past the end", and the library's own suite is the only one whose answer is
// checked.
//
// Its own artifact rather than a package inside the engine: a consumer shipping
// a player should not carry the fakes into production, and the web trio draws
// the same line with its ./testing export.
kotlin {
    explicitApi()
    applyDefaultHierarchyTemplate()

    androidLibrary {
        namespace = "tv.nomercy.player.testing"
        compileSdk = 36
        minSdk = 29

        compilations.configureEach {
            compileTaskProvider.configure {
                compilerOptions { jvmTarget.set(JvmTarget.JVM_21) }
            }
        }
    }

    jvm {
        compilations.all {
            compileTaskProvider.configure {
                compilerOptions { jvmTarget.set(JvmTarget.JVM_21) }
            }
        }
    }

    // Matches the engine's own wasmJs target — a wasmJs consumer (cast-web,
    // via nomercy-video-player-kmp's wasmJsTest) needs these fakes on that
    // target too, or its test classpath cannot resolve this artifact at all.
    wasmJs {
        browser {
            // Chrome refuses to start as root without --no-sandbox, and the
            // self-hosted Linux runners run as root. karma.config.d/no-sandbox.js
            // says the same thing, but the run log still named the stock
            // "ChromeHeadless" launcher timing out, so say it here too, where
            // Gradle cannot skip it.
            testTask {
                useKarma {
                    useChromeHeadlessNoSandbox()
                    useConfigDirectory(rootProject.file("karma.config.d"))
                }
            }
        }
    }

    // The same Apple targets the engine has, assembled into their own
    // framework. A fake that existed everywhere except the platform whose
    // conformance is hardest to run would leave that platform writing its own
    // again — and exporting these into the engine's framework would put test
    // doubles in every consumer's production binary, which is the thing this
    // module being separate exists to prevent.
    val testingXcf: XCFrameworkConfig = XCFramework("NoMercyPlayerTesting")
    listOf(
        iosArm64(),
        iosSimulatorArm64(),
        iosX64(),
        tvosArm64(),
        tvosSimulatorArm64(),
    ).forEach { target ->
        target.binaries.framework {
            baseName = "NoMercyPlayerTesting"
            isStatic = true
            binaryOption("bundleId", "tv.nomercy.player.testing")
            export(project(":core"))
            testingXcf.add(this)
        }
    }

    sourceSets {
        commonMain.dependencies {
            api(project(":core"))
            implementation(libs.kotlinx.coroutines.core)
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
            implementation(libs.kotlinx.coroutines.test)
        }
    }
}

mavenPublishing {
    publishToMavenCentral()

    if (providers.gradleProperty("signingInMemoryKey").isPresent) {
        signAllPublications()
    }
}
