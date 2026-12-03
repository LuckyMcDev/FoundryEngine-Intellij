import org.jetbrains.intellij.platform.gradle.TestFrameworkType

lateinit var repository: String

plugins {
    id("org.jetbrains.kotlin.jvm")
    id("org.jetbrains.intellij.platform")
    id("me.modmuss50.mod-publish-plugin") version "2.2.1"
}

kotlin {
    jvmToolchain(25)
}

dependencies {
    testImplementation(libs.junit)

    intellijPlatform {
        intellijIdea("2026.2.3")
        testFramework(TestFrameworkType.Platform)

        bundledPlugin("com.intellij.gradle")
    }
}

intellijPlatform {
    pluginConfiguration {
        ideaVersion {
            sinceBuild = "233"
            untilBuild = provider { null }
        }
    }
}

publishMods {
    file = tasks.named<Zip>("buildPlugin").flatMap { it.archiveFile }

    changelog = providers.fileContents(
        rootProject.layout.projectDirectory.file("CHANGELOG.md")
    ).asText.orElse("No changelog provided.")

    type = me.modmuss50.mpp.ReleaseType.ALPHA
    displayName = "Foundry Engine IntelliJ Plugin ${project.version}"
    version = project.version.toString()

    github {
        repository = "LuckyMcDev/FoundryEngine-Intellij"
        commitish = "master"
        tagName = "v${project.version}"
        accessToken = providers.environmentVariable("GITHUB_TOKEN")
    }
}