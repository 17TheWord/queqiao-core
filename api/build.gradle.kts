dependencies {
    api(project(":protocol"))
    api(project(":event"))
    api(project(":payload"))
    api(project(":response"))
    api(project(":platform"))
    api(project(":dynamic"))
    api(project(":status"))
    api(project(":config"))
}

mavenPublishing.pom { description.set("Built-in protocol APIs and default registration") }
