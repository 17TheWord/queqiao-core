dependencies {
    api(project(":common"))
    api(project(":payload"))
    api(project(":response"))
    api(project(":platform"))
    api("org.slf4j:slf4j-api:${property("slf4jApiVersion")}")
    api("com.google.code.gson:gson:${property("gsonVersion")}")
    implementation(project(":json"))
}

mavenPublishing.pom { description.set("Protocol router, API base class and request context") }
