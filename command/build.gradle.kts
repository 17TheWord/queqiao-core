dependencies {
    api(project(":command-model"))
    api(project(":config"))
    api(project(":event"))
    api(project(":ws"))
    api("org.slf4j:slf4j-api:${property("slf4jApiVersion")}")
    implementation(project(":common"))
}

mavenPublishing.pom { description.set("Command routing, execution context and built-in commands") }
