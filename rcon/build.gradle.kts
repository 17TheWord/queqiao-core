dependencies {
    api(project(":common"))
    api(project(":addon-api"))

    implementation("org.glavo:rcon-java:${property("glavoRconVersion")}")
}

mavenPublishing.pom { description.set("Minecraft RCON client, managed service and protocol API") }
