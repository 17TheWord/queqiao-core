dependencies {
    // ConfigStore 和 ConfigWriter 的公开方法接收 Logger。
    api(project(":common"))
    implementation("org.yaml:snakeyaml:${property("snakeyamlVersion")}")
}

mavenPublishing {
    pom {
        name.set("QueQiao Core Config")
        description.set("Configuration loading, validation and synchronization for QueQiao")
    }
}
