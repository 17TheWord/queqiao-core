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
    api(project(":api"))
    api(project(":command"))
    api(project(":command-model"))
    api(project(":common"))
    api(project(":config"))
    api(project(":dynamic"))
    api(project(":event"))
    api(project(":extension"))
    api(project(":json"))
    api(project(":payload"))
    api(project(":platform"))
    api(project(":protocol"))
    api(project(":rcon"))
    api(project(":response"))
    api(project(":status"))
    api(project(":translation"))
    api(project(":ws"))
    api("org.slf4j:slf4j-api:${property("slf4jApiVersion")}")

    // 保留既有 Runtime 依赖，不向编译类路径暴露。
    runtimeOnly("commons-io:commons-io:${property("commonsIoVersion")}")

    // Runtime 关停测试通过包内连接工厂注入 RCON 故障。
    testImplementation("org.glavo:rcon-java:${property("glavoRconVersion")}")
    testImplementation("org.yaml:snakeyaml:${property("snakeyamlVersion")}")

    // 1.0.80 为 Draft 2020-12 注册了 items。沿用 Core 与测试日志实现配套的 SLF4J 1.7。
    testImplementation("com.networknt:json-schema-validator:${property("jsonSchemaValidatorVersion")}") {
        exclude(group = "org.slf4j", module = "slf4j-api")
    }
}

tasks.test {
    systemProperty("queqiao.test.projectVersion", coreProjectVersion)
}
