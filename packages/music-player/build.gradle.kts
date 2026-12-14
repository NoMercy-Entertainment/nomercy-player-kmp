import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.plugin.mpp.apple.XCFramework
import org.jetbrains.kotlin.gradle.plugin.mpp.apple.XCFrameworkConfig

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.android.kmp.library)
    alias(libs.plugins.skie)
    alias(libs.plugins.detekt)
    alias(libs.plugins.binary.compatibility.validator)
    alias(libs.plugins.maven.publish)
    jacoco
}

kotlin {
    explicitApi()
    applyDefaultHierarchyTemplate()

    androidLibrary {
        namespace = "tv.nomercy.player.music"
        compileSdk = 36
        minSdk = 29

        withHostTestBuilder {}.configure {}

        // AndroidKeepAliveTone opens a real AudioTrack against the real
        // audio HAL — a host test proves nothing about the odd-OEM audio
        // configurations (cheap Android TV boxes, soundbars) it exists for,
        // the exact device class F7's crash guard was written against.
        withDeviceTestBuilder {
            sourceSetTreeName = "test"
        }.configure {
            instrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        }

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

    // The browser, which is where the cast receiver plays music.
    //
    // Absent until now, and the cost was a whole second music engine: the app
    // kept its own Web Audio player alive for `cast-web` alone, so a television
    // receiving a queue ran different playback code from the phone that sent it.
    // Two engines is two definitions of crossfade, repeat and what "playing"
    // means. The audio backend itself is core's `Html5AudioBackend`.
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
        binaries.executable()
    }

    val musicXcf: XCFrameworkConfig = XCFramework("NoMercyMusicPlayer")
    listOf(
        iosArm64(),
        iosSimulatorArm64(),
        iosX64(),
        tvosArm64(),
        tvosSimulatorArm64(),
    ).forEach { target ->
        target.binaries.framework {
            baseName = "NoMercyMusicPlayer"
            isStatic = true
            binaryOption("bundleId", "tv.nomercy.player.music")

            // Core's declarations are named all over this library's public API —
            // PlayState, the event registry, the error catalogue — so without
            // this the framework ships signatures a Swift file cannot write
            // down. It is linked either way; exporting is what puts it in the
            // headers.
            //
            // The video framework has done this since a tvOS view could see one
            // of its own types and not the key type its method took. This one
            // never did, and the Swift surface gate is what finally said so.
            export(project(":core"))

            musicXcf.add(this)
        }
    }

    sourceSets {
        commonMain.dependencies {
            // A project dependency: the published POM still names core at this version.
            api(project(":core"))
            implementation(libs.kotlinx.coroutines.core)
            implementation(libs.kotlinx.serialization.json)
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
            implementation(libs.kotlinx.coroutines.test)

            // The plugin harness. Without it a plugin here could only be tested
            // through its tracker, which is why scrobble and auto-advance had
            // rules under test and no proof either one was ever reachable
            // through addPlugin.
            implementation(project(":core:testing"))
        }
        jvmTest.dependencies {
            // The surface gate asks the class what it exposes, which is the only
            // way to notice a method renamed, never written, or invented here.
            // jvmTest-only: a reflection library in the shipped artifact would be
            // a megabyte every consumer carries so a test could ask a question at
            // build time.
            implementation(kotlin("reflect"))
        }
        getByName("androidDeviceTest").dependencies {
            implementation(libs.androidx.test.runner)
        }
    }
}

skie {
    analytics {
        enabled.set(false)
    }
}

detekt {
    source.setFrom(
        "src/commonMain/kotlin",
        "src/commonTest/kotlin",
        "src/jvmTest/kotlin",
        "src/androidMain/kotlin",
        "src/appleMain/kotlin",
        "src/jvmMain/kotlin",
        // The Compose module is a separate Gradle project but the same codebase,
        // and a rule that only applies to part of a repo is a rule people learn
        // to route around.
        "ui-compose/src/commonMain/kotlin",
        "ui-compose/src/commonTest/kotlin",
        "ui-compose/src/androidHostTest/kotlin",
        "ui-compose/src/jvmTest/kotlin",
    )
    config.setFrom(rootProject.file("config/detekt/detekt.yml"))
    buildUponDefaultConfig = true
}

@OptIn(kotlinx.validation.ExperimentalBCVApi::class)
apiValidation {
    klib {
        enabled = true
        strictValidation = true
    }
}

mavenPublishing {
    publishToMavenCentral()

    // Signed where there is a key, which is CI and nowhere else.
    //
    // Unconditional signAllPublications() takes publishToMavenLocal down with
    // it — "no configured signatory" — and that is the one command that proves
    // the module metadata carries every target before anything reaches Central.
    // The signature is still mandatory where it matters: the workflow sets
    // signingInMemoryKey from the repository secret, so a release without one
    // is a release that never ran through CI.
    if (providers.gradleProperty("signingInMemoryKey").isPresent) {
        signAllPublications()
    }
}

// The conformance fixtures are inputs to the tests that read them.
//
// They are read off disk by path rather than loaded as test resources, so
// without this Gradle sees no change when one is edited and reports the whole
// suite UP-TO-DATE. A vendored scenario nudged until a port passes it would
// then never even be measured — the gate does not fail, it does not run, and
// the build is green either way.
//
// Found by editing one on purpose and watching nothing happen.
tasks.withType<Test>().configureEach {
    // A temp directory inside the build, not the machine's.
    //
    // Conscrypt extracts a native .so to `java.io.tmpdir` and loads it, and the
    // self-hosted runner executes jobs in a container whose /tmp will not take
    // one: every Android host test failed with
    // `UnsatisfiedLinkError: Failed creating temp file
    // (/tmp/libconscrypt_openjdk_jni-linux-x86_64....so)`. The same suite is
    // green on a GitHub-hosted image, so the tests were never the thing that
    // changed.
    //
    // Set here rather than in the workflow because it is a property of running
    // these tests anywhere, not of one runner.
    val temporary: java.io.File =
        layout.buildDirectory
            .dir("tmp/test-jvm")
            .get()
            .asFile
    systemProperty("java.io.tmpdir", temporary.absolutePath)
    doFirst { temporary.mkdirs() }

    inputs
        .files(
            fileTree("contract") { include("*.json") },
            fileTree("scenarios") { include("*.json") },
        ).withPropertyName("conformanceFixtures")
        .withPathSensitivity(PathSensitivity.RELATIVE)

    // What this library IS, so a test can compare it to the core it RESOLVED.
    // The two are hand-written in different files and drifted for a whole
    // renumber without anything noticing — see CoreVersionPinTest.
    systemProperty("nomercy.library.version", providers.gradleProperty("VERSION_NAME").get())
}

// The conformance gate, by name.
//
// These tests already run inside jvmTest, so a red gate blocks `build` whether
// or not this task exists. What it adds is time and a name: it answers "has this
// port drifted from the ecosystem contract" in seconds, before the multiplatform
// build spends ten minutes arriving at the same answer under a heading that says
// nothing.
tasks.register<Test>("parityConformance") {
    group = "verification"
    description = "Checks the port against the vendored contract: surface, fixtures and behaviour."

    val jvmTest: Test = tasks.named<Test>("jvmTest").get()
    testClassesDirs = jvmTest.testClassesDirs
    classpath = jvmTest.classpath

    filter {
        includeTestsMatching("tv.nomercy.player.music.conformance.*")
        includeTestsMatching("tv.nomercy.player.conformance.*")
    }

    testLogging {
        events("failed")
        showStandardStreams = false
    }
}

// P30.9 — the coverage half of the parity CI gate. Same JaCoco-not-Kover
// decision and reasoning as `nomercy-player-core-kmp`'s build.gradle.kts:
// kotlinx-kover 0.9.1 crashes at configuration time against this repo's AGP 9
// `com.android.kotlin.multiplatform.library` plugin. Scoped to jvmTest, the
// same classpath `parityConformance` above borrows.
jacoco {
    toolVersion = "0.8.13"
}

tasks.named<Test>("jvmTest") {
    extensions.configure(JacocoTaskExtension::class) {
        isEnabled = true
    }
}

tasks.register<JacocoReport>("jacocoJvmTestReport") {
    group = "verification"
    description = "Line coverage over jvmTest — the same classpath parityConformance runs on."
    dependsOn("jvmTest")

    val jvmTestTask: Test = tasks.named<Test>("jvmTest").get()
    executionData.setFrom(jvmTestTask.extensions.getByType(JacocoTaskExtension::class).destinationFile)
    sourceDirectories.setFrom(files("src/commonMain/kotlin", "src/jvmMain/kotlin"))
    classDirectories.setFrom(
        files(layout.buildDirectory.dir("classes/kotlin/jvm/main")).asFileTree.matching {
            exclude("tv/nomercy/player/music/testing/**")
        },
    )

    reports {
        xml.required.set(true)
        html.required.set(true)
    }
}

tasks.register<JacocoCoverageVerification>("jacocoJvmTestVerify") {
    group = "verification"
    description = "Fails if jvmTest line coverage over the port's own source drops under the floor."
    dependsOn("jacocoJvmTestReport")

    val reportTask: JacocoReport = tasks.named<JacocoReport>("jacocoJvmTestReport").get()
    executionData.setFrom(reportTask.executionData)
    sourceDirectories.setFrom(reportTask.sourceDirectories)
    classDirectories.setFrom(reportTask.classDirectories)

    violationRules {
        rule {
            limit {
                counter = "LINE"
                minimum = "0.60".toBigDecimal()
            }
        }
    }
}
