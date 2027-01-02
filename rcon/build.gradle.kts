dependencies {
    api(project(":common"))

    implementation("org.glavo:rcon-java:${property("glavoRconVersion")}")
}

mavenPublishing.pom { description.set("Minecraft RCON client") }
