import com.github.jengelman.gradle.plugins.shadow.tasks.ShadowJar

plugins {
    id("com.gradleup.shadow") version "8.3.11"
    id("maven-publish")
}

repositories {
}

dependencies {
    implementation(project(":minevnlib-master"))
    implementation(project(":minevnlib-bukkit"))
    implementation(project(":minevnlib-bungee"))
    implementation(project(":minevnlib-paper"))
}

val sourcesJar by tasks.registering(Jar::class) {
    archiveClassifier.set("sources")
    from(sourceSets.main.get().allSource)
    from(project(":minevnlib-master").sourceSets.main.get().allSource)
    from(project(":minevnlib-bukkit").sourceSets.main.get().allSource)
    from(project(":minevnlib-bungee").sourceSets.main.get().allSource)
    from(project(":minevnlib-paper").sourceSets.main.get().allSource)
}

publishing {
    publications {
        create<MavenPublication>("mavenJava") {
            artifact(tasks.shadowJar.get().archiveFile)
            artifact(sourcesJar.get())
        }
    }

    repositories {
        maven {
            name = "minevn"
            val mavenPath = project.properties["mavenPath"]
            url = if (mavenPath != null) {
                println("publish to: $mavenPath")
                uri(mavenPath)
            } else {
                credentials {
                    username = System.getenv("MAVEN_USERNAME")
                    password = System.getenv("MAVEN_PASSWORD")
                }
                uri("https://repo.minevn.net/releases")
            }
        }
    }
}

configurations {
    register("shadowNoKotlin") {
        extendsFrom(configurations.getByName("runtimeClasspath"))
        exclude(group = "org.jetbrains.kotlin", module = "kotlin-stdlib")
    }
}

tasks {
    val jarName = "MineVNLib"

    fun ShadowJar.changePackages() {
        // relocate to avoid conflict
        relocate("com.zaxxer.hikari", "net.minevn.libs.hikari")
        relocate("com.fasterxml.jackson", "net.minevn.libs.jackson")
        relocate("com.google.gson", "net.minevn.libs.gson")
        relocate("com.google.zxing", "net.minevn.libs.zxing")
        relocate("net.wesjd.anvilgui", "net.minevn.libs.anvilgui")
        relocate("com.cryptomorin.xseries", "net.minevn.libs.xseries")
        relocate("com.cronutils", "net.minevn.libs.cronutils")
        exclude("META-INF/versions/21/org/h2/util/Utils21.class")
        exclude("META-INF/*.RSA", "META-INF/*.DSA", "META-INF/*.SF")
    }

    // shadow with kotlin
    shadowJar {
        changePackages()
        archiveFileName.set("$jarName-$version.jar")
    }

    // shadow without kotlin
    val noKotlinConfig = configurations.getByName("shadowNoKotlin")
    val shadowNoKotlin by registering(ShadowJar::class) {
        configurations = listOf(noKotlinConfig)
        changePackages()
        archiveFileName.set("$jarName-no-kotlin-$version.jar")
    }

    val customCopy by registering(Task::class) {
        dependsOn(shadowJar, shadowNoKotlin)

        val path = project.properties["shadowPath"]
        if (path != null) {
            doLast {
                println(path)
                copy {
                    from(shadowJar.get().archiveFile)
                    into(path)
                }
                copy {
                    from(shadowNoKotlin.get().archiveFile)
                    into(path)
                }
                println("Copied")
            }
        }
    }

    assemble {
        dependsOn(shadowJar, shadowNoKotlin, customCopy)
    }
}
