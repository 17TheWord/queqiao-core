dependencies {
    api(project(":command-model"))
    api(project(":event"))
    api(project(":translation"))
    api("com.google.code.gson:gson:${property("gsonVersion")}")
    implementation(project(":common"))
    implementation("org.slf4j:slf4j-api:${property("slf4jApiVersion")}")
}

mavenPublishing.pom { description.set("Platform context, result codes and server operations") }
