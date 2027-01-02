val coreProjectVersion = version.toString()

dependencies {
    api(project(":core"))
    implementation(project(":rcon"))
    implementation("org.yaml:snakeyaml:${property("snakeyamlVersion")}")

    // Runtime 关停测试通过包内连接工厂注入 RCON 故障。
    testImplementation("org.glavo:rcon-java:${property("glavoRconVersion")}")

    // 1.0.80 为 Draft 2020-12 注册了 items。测试使用 Java-WebSocket 已带入的 SLF4J API。
    testImplementation("com.networknt:json-schema-validator:${property("jsonSchemaValidatorVersion")}") {
        exclude(group = "org.slf4j", module = "slf4j-api")
    }
}

tasks.test {
    systemProperty("queqiao.test.projectVersion", coreProjectVersion)
}

mavenPublishing.pom {
    description.set("Optional host assembly, built-in APIs, management commands and services")
}
