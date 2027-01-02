dependencies {
    api(project(":command-model"))
    api(project(":platform"))
    api(project(":payload"))
    api("com.google.code.gson:gson:${property("gsonVersion")}")
    api("org.slf4j:slf4j-api:${property("slf4jApiVersion")}")
    implementation(project(":config"))
}

mavenPublishing.pom { description.set("Dynamic command registry, synchronization and persistence") }
