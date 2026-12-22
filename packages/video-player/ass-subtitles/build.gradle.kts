import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
	alias(libs.plugins.kotlin.multiplatform)
	alias(libs.plugins.android.kmp.library)
	alias(libs.plugins.maven.publish)
}

kotlin {
	explicitApi()
	applyDefaultHierarchyTemplate()

	androidLibrary {
		namespace = "tv.nomercy.player.video.ass"
		compileSdk = 36
		minSdk = 29
		optimization.consumerKeepRules.file(project.file("consumer-rules.pro"))
		optimization.consumerKeepRules.publish = true

		withHostTestBuilder {}.configure {}

		withDeviceTestBuilder {
			sourceSetTreeName = "test"
		}.configure {
			instrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
		}

		// Netty embeds copies of these descriptors in each dependency.
		packaging {
			resources.excludes += "META-INF/INDEX.LIST"
			resources.excludes += "META-INF/io.netty.versions.properties"
		}

		compilations.configureEach {
			compileTaskProvider.configure {
				compilerOptions { jvmTarget.set(JvmTarget.JVM_21) }
			}
		}
	}

	jvm {
		compilations.configureEach {
			compileTaskProvider.configure {
				compilerOptions { jvmTarget.set(JvmTarget.JVM_21) }
			}
		}
	}

	// The engine publishes the native binding. The plugin itself is pure
	// Kotlin, so its KLIB API must have the same targets on every host.
	iosArm64()
	iosSimulatorArm64()
	iosX64()
	tvosArm64()
	tvosSimulatorArm64()

	sourceSets {
		commonMain.dependencies {
			api(project(":video-player"))
			api("tv.nomercy:engine-kmp:0.17.5-3")
			implementation(libs.kotlinx.coroutines.core)
			api(project(":core"))
		}
		getByName("androidDeviceTest").dependencies { implementation(libs.androidx.test.runner) }
		commonTest.dependencies {
			implementation(libs.okio.fakefilesystem)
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
