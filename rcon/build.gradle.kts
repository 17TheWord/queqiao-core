dependencies {
    api(project(":common"))
    api("org.slf4j:slf4j-api:${property("slf4jApiVersion")}")
    implementation("org.glavo:rcon-java:${property("glavoRconVersion")}")
}

mavenPublishing.pom { description.set("Minecraft RCON client") }
