import org.gradle.external.javadoc.StandardJavadocDocletOptions

plugins {
    `java-library`
    `maven-publish`
    jacoco
    id("com.vanniktech.maven.publish") version "0.37.0"
    signing
}

val coreProjectVersion = providers.gradleProperty("projectVersion").get()

subprojects {
    apply(plugin = "java-library")
    apply(plugin = "jacoco")
    apply(plugin = "com.vanniktech.maven.publish")
    apply(plugin = "signing")
}

allprojects {
    group = providers.gradleProperty("projectGroup").get()
    version = coreProjectVersion

    java {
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
        testImplementation("org.slf4j:slf4j-simple:${property("slf4jSimpleVersion")}")
        testImplementation("org.junit.jupiter:junit-jupiter-api:${property("junitJupiterApiVersion")}")
        testRuntimeOnly("org.junit.jupiter:junit-jupiter-engine:${property("junitJupiterApiVersion")}")
        testRuntimeOnly("org.junit.platform:junit-platform-launcher:${property("junitJupiterPlatformLauncherVersion")}")
    }

    tasks.test {
        useJUnitPlatform()

        // 测试工作目录隔离，避免读写项目根目录的配置。
        val testWorkDir = layout.buildDirectory.dir("test-workdir").get().asFile
        doFirst { testWorkDir.mkdirs() }
        workingDir = testWorkDir

        finalizedBy(tasks.jacocoTestReport)
    }

    tasks.withType<Javadoc> {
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
        classpath += sourceSets.main.get().output + sourceSets.main.get().compileClasspath
    }

    tasks.named("check") {
        dependsOn("jacocoTestReport")
    }

    tasks.jacocoTestReport {
        dependsOn(tasks.test)
        reports {
            xml.required.set(true)
            html.required.set(true)
        }
    }

    val moduleId = if (this == rootProject) providers.gradleProperty("artifactId").get() else name

    mavenPublishing {
        coordinates(
            groupId = providers.gradleProperty("projectGroup").get(),
            artifactId = moduleId,
            version = coreProjectVersion
        )
        publishToMavenCentral()

        signAllPublications()

        pom {
            name.set(providers.gradleProperty("name"))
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

    signing {
        isRequired = providers.gradleProperty("signingRequired")
            .map(String::toBoolean)
            .orElse(false)
            .get()
    }
}

tasks.processResources {
    // 同一工作区从默认版本切换到候选版本时，必须重新生成这个资源。
    val versionProperties = mapOf("coreVersion" to coreProjectVersion)
    inputs.properties(versionProperties)
    filteringCharset = "UTF-8"
    filesMatching("META-INF/io.github.17theword.queqiao/core/version.txt") {
        expand(versionProperties)
    }
}

dependencies {
    api(project(":core-config"))
    implementation("com.google.code.gson:gson:${property("gsonVersion")}")
    implementation("commons-io:commons-io:${property("commonsIoVersion")}")
    implementation("org.yaml:snakeyaml:${property("snakeyamlVersion")}")
    implementation("org.java-websocket:Java-WebSocket:${property("javaWebSocketVersion")}")
    implementation("org.slf4j:slf4j-api:${property("slf4jApiVersion")}")
    implementation("org.glavo:rcon-java:${property("glavoRconVersion")}")

    // 1.0.80 为 Draft 2020-12 注册了 items。沿用 Core 与测试日志实现配套的 SLF4J 1.7。
    testImplementation("com.networknt:json-schema-validator:${property("jsonSchemaValidatorVersion")}") {
        exclude(group = "org.slf4j", module = "slf4j-api")
    }
}

tasks.test {
    systemProperty("queqiao.test.projectVersion", coreProjectVersion)
}
