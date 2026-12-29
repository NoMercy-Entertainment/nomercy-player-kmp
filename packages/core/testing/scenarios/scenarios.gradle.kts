// The shared player scenarios in a player's commonTest.
//
// The files are the vendored copy in packages/core/scenarios/player. A test on an
// Apple or a browser target cannot read them from disk, so they are written into
// Kotlin source under build/. The runner beside this script plays them.
//
// Apply it before the `kotlin` block, which adds the two source folders: this
// script cannot see the Kotlin plugin's types.

val scenarioHome = rootProject.layout.projectDirectory.dir("packages/core")
val scenarioFiles = scenarioHome.dir("scenarios/player")
val generatedScenarios = layout.buildDirectory.dir("generated/scenarios/commonTest/kotlin")

val generateScenarioSources =
	tasks.register("generateScenarioSources") {
		val files =
			scenarioFiles.asFileTree.matching {
				include("*.json")
				exclude("*.schema.json")
			}
		val lock = scenarioHome.file("scenarios/player.lock.json").asFile
		val output = generatedScenarios

		inputs.files(files)
		inputs.file(lock)
		outputs.dir(output)

		doLast {
			fun literal(text: String): String {
				val escaped: String =
					text
						.replace("\\", "\\\\")
						.replace("\"", "\\\"")
						.replace("$", "\\$")
						.replace("\r", "")
						.replace("\n", "\\n")
				return "\"$escaped\""
			}

			val entries: String =
				files.files
					.sortedBy { it.name }
					.joinToString("") { "\t\t${literal(it.name)} to\n\t\t\t${literal(it.readText())},\n" }
			val target = output.get().file("tv/nomercy/player/scenarios/ScenarioSources.kt").asFile
			target.parentFile.mkdirs()
			target.writeText(
				"package tv.nomercy.player.scenarios\n\n" +
					"internal val SCENARIO_SOURCES: Map<String, String> =\n\tmapOf(\n$entries\t)\n\n" +
					"internal val SCENARIO_LOCK: String =\n\t${literal(lock.readText())}\n",
			)
		}
	}
