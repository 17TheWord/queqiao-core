dependencies {
    api(project(":common"))
    api(project(":event"))
    api("com.google.code.gson:gson:${property("gsonVersion")}")
    api("org.slf4j:slf4j-api:${property("slf4jApiVersion")}")
    implementation(project(":json"))
    implementation("org.yaml:snakeyaml:${property("snakeyamlVersion")}")
}

mavenPublishing.pom { description.set("Minecraft server ping, metrics and status snapshots") }
