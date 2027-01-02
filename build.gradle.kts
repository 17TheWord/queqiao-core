import com.vanniktech.maven.publish.MavenPublishBaseExtension
import org.gradle.external.javadoc.StandardJavadocDocletOptions

plugins {
    base
    id("com.vanniktech.maven.publish") version "0.37.0" apply false
}

val coreProjectVersion = providers.gradleProperty("projectVersion").get()
val coreArtifact = providers.gradleProperty("artifactId").get()

allprojects {
    tasks.withType<Javadoc>().configureEach {
        options {
            this as StandardJavadocDocletOptions
            encoding = "UTF-8"
            charSet = "UTF-8"
            docEncoding = "UTF-8"
            // 不链接外部 JDK 文档，避免 Java 8 文档重定向使构建失败。
            if (JavaVersion.current().isJava9Compatible) {
                addBooleanOption("html5", true)
            }
            addBooleanOption("Xdoclint:none", true)
        }
    }
}

subprojects {
    apply(plugin = "java-library")
    apply(plugin = "jacoco")
    apply(plugin = "com.vanniktech.maven.publish")
    apply(plugin = "signing")

    group = providers.gradleProperty("projectGroup").get()
    version = coreProjectVersion

    extensions.configure<JavaPluginExtension> {
        sourceCompatibility = JavaVersion.VERSION_1_8
        targetCompatibility = JavaVersion.VERSION_1_8
        withSourcesJar()
    }

    tasks.withType<JavaCompile>().configureEach {
        options.encoding = "UTF-8"
        // 限制 Java 8 语法及 API，保证旧版服务端兼容。
        options.release.set(8)
    }

    repositories {
        mavenCentral()
    }

    dependencies {
        "testImplementation"("org.slf4j:slf4j-simple:${property("slf4jSimpleVersion")}")
        "testImplementation"("org.junit.jupiter:junit-jupiter-api:${property("junitJupiterApiVersion")}")
        "testRuntimeOnly"("org.junit.jupiter:junit-jupiter-engine:${property("junitJupiterApiVersion")}")
        "testRuntimeOnly"("org.junit.platform:junit-platform-launcher:${property("junitJupiterPlatformLauncherVersion")}")
    }

    tasks.named<Test>("test") {
        useJUnitPlatform()

        // 测试工作目录隔离，避免读写项目根目录的配置。
        val testWorkDir = layout.buildDirectory.dir("test-workdir").get().asFile
        doFirst { testWorkDir.mkdirs() }
        workingDir = testWorkDir

        finalizedBy("jacocoTestReport")
    }

    tasks.named("check") {
        dependsOn("jacocoTestReport")
    }

    tasks.named<JacocoReport>("jacocoTestReport") {
        dependsOn("test")
        reports {
            xml.required.set(true)
            html.required.set(true)
        }
    }

    val moduleId = if (name == "core") coreArtifact else "$coreArtifact-$name"
    val moduleName = if (name == "core") providers.gradleProperty("name").get() else "QueQiao Core $name"
    extensions.configure<BasePluginExtension> {
        archivesName.set(moduleId)
    }

    extensions.configure<MavenPublishBaseExtension> {
        coordinates(
            groupId = providers.gradleProperty("projectGroup").get(),
            artifactId = moduleId,
            version = coreProjectVersion
        )
        publishToMavenCentral()

        signAllPublications()

        pom {
            name.set(moduleName)
            description.set(providers.gradleProperty("description"))
            url.set(providers.gradleProperty("url"))
            licenses {
                license {
                    name.set("The MIT License")
                    url.set("https://opensource.org/license/mit/")
                    distribution.set("repo")
                }
            }
            developers {
                developer {
                    id.set(providers.gradleProperty("developerId"))
                    name.set(providers.gradleProperty("developerName"))
                }
            }
            scm {
                url.set(providers.gradleProperty("url"))
                connection.set("scm:git:" + providers.gradleProperty("url").get() + ".git")
                developerConnection.set(
                    "scm:git:ssh://github.com/" + providers.gradleProperty("githubRepository").get() + ".git"
                )
            }
        }
    }

    extensions.configure<SigningExtension> {
        isRequired = providers.gradleProperty("signingRequired")
            .map(String::toBoolean)
            .orElse(false)
            .get()
    }
}

// 也支持用绝对任务路径从根项目执行全量检查和组装。
tasks.check { dependsOn(subprojects.map { it.tasks.named("check") }) }
tasks.assemble { dependsOn(subprojects.map { it.tasks.named("assemble") }) }
tasks.clean { dependsOn(subprojects.map { it.tasks.named("clean") }) }

// 站点保留一份可跨模块跳转的文档，Maven 各制品仍附带自己的 Javadoc。
tasks.register<Javadoc>("aggregateJavadoc") {
    group = "documentation"
    description = "Generate one API reference for all Core modules."
    destinationDir = layout.buildDirectory.dir("docs/javadoc").get().asFile
    val sources = subprojects.map { it.extensions.getByType<SourceSetContainer>()["main"] }
    source(sources.map { it.allJava })
    classpath = files(sources.map { it.compileClasspath })
}
