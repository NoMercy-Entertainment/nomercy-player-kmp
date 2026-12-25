pluginManagement {
	repositories {
		google {
			content {
				includeGroupByRegex("com\\.android.*")
				includeGroupByRegex("com\\.google.*")
				includeGroupByRegex("androidx.*")
			}
		}
		mavenCentral()
		gradlePluginPortal()
	}
}

dependencyResolutionManagement {
	// PREFER, not FAIL. The Kotlin/Wasm Gradle plugin adds the Binaryen
	// distribution as a PROJECT repository at task-config time (to run
	// wasm-opt on the wasmJs production build), which FAIL_ON_PROJECT_REPOS
	// rejects outright as "added by unknown code" — confirmed live in CI the
	// day this repo's wasmJs target landed. PREFER_SETTINGS still means only
	// repositories explicitly declared here are ever consulted; it just stops
	// rejecting a project-added repo that duplicates one already declared
	// below, which is exactly this plugin's own case. Same fix
	// nomercy-app-kmp's settings.gradle.kts already carries for the same
	// plugin behaviour (Node/Yarn/Binaryen), applied here for the same reason.
	repositoriesMode.set(RepositoriesMode.PREFER_SETTINGS)
	repositories {
		google()
		mavenCentral()

		// The subtitle engine comes from our own repository. -PsubtitleRepository=<folder>
		// tests an engine build that is not released yet.
		val unreleasedEngines = providers.gradleProperty("subtitleRepository").orNull?.let { folder -> file(folder) }
		exclusiveContent {
			forRepository { maven(unreleasedEngines ?: "https://repo.nomercy.tv/maven") }
			filter { includeModuleByRegex("tv\\.nomercy", "engine-(api|kmp)(-.*)?") }
		}

		// Node, downloaded by the Kotlin/Wasm plugin to run wasmJsBrowserTest
		// (Karma needs a Node toolchain). Same class of project-repo addition
		// as Binaryen below.
		ivy("https://nodejs.org/dist") {
			name = "Node Distributions"
			patternLayout { artifact("v[revision]/[artifact](-v[revision]-[classifier]).[ext]") }
			metadataSources { artifact() }
			content { includeModule("org.nodejs", "node") }
		}

		// Yarn, downloaded by the same plugin and for the same reason.
		ivy("https://github.com/yarnpkg/yarn/releases/download") {
			name = "Yarn Distributions"
			patternLayout { artifact("v[revision]/[artifact](-v[revision]).[ext]") }
			metadataSources { artifact() }
			content { includeModule("com.yarnpkg", "yarn") }
		}

		// Binaryen, downloaded by the Kotlin/Wasm plugin to run wasm-opt on a
		// wasmJs production build. See the repositoriesMode comment above.
		ivy("https://github.com/WebAssembly/binaryen/releases/download") {
			name = "Binaryen Distributions"
			patternLayout { artifact("version_[revision]/binaryen-version_[revision]-[classifier].[ext]") }
			metadataSources { artifact() }
			content { includeModule("com.github.webassembly", "binaryen") }
		}
	}
}

rootProject.name = "nomercy-player-kmp"

// One build for the three packages. Paths carry the package name so the three
// ui-compose modules do not clash; Maven coordinates come from each module's gradle.properties.
val modules: Map<String, String> =
	linkedMapOf(
		":core" to "packages/core",
		// The advisory rule pack. A detekt ruleset is a plain jar detekt loads, not
		// part of the multiplatform library it checks.
		":core:detekt-player" to "packages/core/detekt-player",
		// The shipped fakes: a consumer shipping a player carries no stand-in backend.
		":core:testing" to "packages/core/testing",
		// Compose surfaces that belong to the engine rather than to either player.
		":core:ui-compose" to "packages/core/ui-compose",
		// The plugin a consumer copies. In the build so the scaffold keeps compiling;
		// deliberately not published.
		":core:templates:plugin" to "packages/core/templates/plugin",
		":video-player" to "packages/video-player",
		":video-player:ui-compose" to "packages/video-player/ui-compose",
		// A native subtitle library is a dependency a consumer can decline.
		":video-player:ass-subtitles" to "packages/video-player/ass-subtitles",
		":music-player" to "packages/music-player",
		":music-player:ui-compose" to "packages/music-player/ui-compose",
	)

modules.forEach { (path, dir) ->
	include(path)
	project(path).projectDir = file(dir)
}

// Local development before the coordinated Maven release.
val libass = file("../nomercy-libass")
if (libass.resolve("settings.gradle.kts").isFile) includeBuild(libass)
