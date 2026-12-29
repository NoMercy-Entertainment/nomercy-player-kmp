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
val klibNameRoots: Map<String, String> =
	mapOf(
		":core" to "nomercy-player-core-kmp",
		":video-player" to "nomercy-video-player-kmp",
		":music-player" to "nomercy-music-player-kmp",
	)

subprojects {
	val project = this
	// Our own modules are the players of the internal wiring; the detekt rules do not see core.
	if (project.path != ":core:detekt-player") {
		project.tasks.withType<org.jetbrains.kotlin.gradle.tasks.KotlinCompilationTask<*>>().configureEach {
			compilerOptions.optIn.add("tv.nomercy.player.core.InternalPlayerApi")
		}
	}
	val owner: String? =
		klibNameRoots.keys.firstOrNull { root ->
			project.path == root ||
				project.path.startsWith("$root:")
		}
	if (owner != null) {
		val oldName: String =
			klibNameRoots.getValue(owner) +
				project.path.removePrefix(owner).let { rest ->
					if (rest.isEmpty()) "" else rest
				}
		if (project.path == owner) {
			project.plugins.withId("org.jetbrains.kotlin.multiplatform") {
				project.extensions.configure<org.gradle.api.plugins.BasePluginExtension> { archivesName.set(oldName) }
			}
		}
		// Main compilations only: a test compilation carrying the same name collides with it.
		project.tasks.withType<org.jetbrains.kotlin.gradle.tasks.KotlinNativeCompile>().configureEach {
			if (name.startsWith("compileKotlin")) compilerOptions.moduleName.set(oldName)
		}
		project.tasks.withType<org.jetbrains.kotlin.gradle.tasks.Kotlin2JsCompile>().configureEach {
			if (name.startsWith("compileKotlin")) compilerOptions.freeCompilerArgs.add("-Xir-module-name=$oldName")
		}
	}
}

// A local Maven directory allows the app to test the packaged AARs before release.
providers.gradleProperty("subtitleRepository").orNull?.let { directory ->
	subprojects {
		pluginManager.withPlugin("maven-publish") {
			extensions.configure<PublishingExtension> {
				repositories.maven {
					name = "staging"
					url = uri(rootProject.file(directory))
				}
			}
		}
	}
}
