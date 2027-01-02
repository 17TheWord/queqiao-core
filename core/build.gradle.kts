val coreProjectVersion = version.toString()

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
    api(project(":config"))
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
