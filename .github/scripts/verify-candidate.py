"""Check the Maven Local publication from the repository root."""

import json
import sys
from graphlib import TopologicalSorter
from pathlib import Path
from xml.etree import ElementTree
from zipfile import ZipFile

version = sys.argv[1]
repo = Path(sys.argv[2]) if len(sys.argv) > 2 else Path.home() / ".m2/repository"
group = "io.github.17theword.queqiao"
modules = {
    "core" if path.name == "core" else "core-" + path.name: path
    for path in Path(".").glob("*/")
    if (path / "build.gradle.kts").is_file()
}
graph = {}
owners = {}
resources = "META-INF/io.github.17theword.queqiao/core/"


def check(condition, message):
    if not condition:
        raise SystemExit(message)


def verify_metadata(artifact, base):
    pom = ElementTree.parse(f"{base}.pom")
    for key, value in (("groupId", group), ("artifactId", artifact), ("version", version)):
        check(pom.findtext("{*}" + key) == value, f"{artifact}: wrong {key}")
    deps = {}
    graph[artifact] = set()
    for dep in pom.findall("{*}dependencies/{*}dependency"):
        key = dep.findtext("{*}groupId"), dep.findtext("{*}artifactId")
        scope = dep.findtext("{*}scope", "compile")
        required = dep.findtext("{*}version")
        check(key not in deps and scope in {"compile", "runtime"}
              and dep.findtext("{*}optional", "false") == "false", f"{artifact}: unexpected {key}")
        check(key[0] != "org.slf4j", f"{artifact}: direct SLF4J dependency")
        deps[key] = (required, scope)
        if key[0] == group:
            check(key[1] in modules and required == version, f"{artifact}: wrong dependency {key}")
            graph[artifact].add(key[1])
    if artifact == "core":
        for child in modules.keys() - {"core"}:
            check(deps.get((group, child)) == (version, "compile"), f"core must expose {child}")
    if artifact == "core-addon-api":
        check(set(deps) == {(group, "core-common"), ("com.google.code.gson", "gson")}, "Unexpected addon dependencies")
    if artifact == "core-config":
        check(set(deps) == {("org.yaml", "snakeyaml"), (group, "core-common")},
              "Unexpected core-config dependencies")

    metadata = json.loads(Path(f"{base}.module").read_text())
    variants = {variant["name"]: variant for variant in metadata["variants"]}
    for name in ("apiElements", "runtimeElements"):
        actual = {(d["group"], d["module"]): d["version"]["requires"]
                  for d in variants[name].get("dependencies", [])}
        expected = {key: v for key, (v, scope) in deps.items()
                    if scope == "compile" or name == "runtimeElements"}
        check(actual == expected, f"{artifact}: {name} differs from POM")


def verify_jars(artifact, project, base):
    for classifier in ("sources", "javadoc"):
        with ZipFile(f"{base}-{classifier}.jar") as jar:
            check(jar.testzip() is None, f"{artifact}: corrupt {classifier}")
    with ZipFile(f"{base}.jar") as jar:
        for entry in jar.infolist():
            name = entry.filename
            if not name.endswith(".class"):
                continue
            check(name not in owners, f"{name} duplicated in {artifact} and {owners.get(name)}")
            owners[name] = artifact
            check(b"org/slf4j" not in jar.read(entry), f"{name}: SLF4J reference")
            check(int.from_bytes(jar.read(entry)[6:8], "big") == 52, f"{name}: expected Java 8")
        sources = project / "src/main/java"
        for source in sources.rglob("*.java"):
            name = source.relative_to(sources).with_suffix(".class").as_posix()
            check(owners.get(name) == artifact, f"{artifact}: missing {name}")
        for name in (resources + "version.txt", resources + "server-capabilities.schema.json", "queqiao/logo.png"):
            check(jar.namelist().count(name) == int(artifact == "core"), f"{artifact}: wrong count of {name}")
            if artifact == "core":
                if name.endswith("version.txt"):
                    check(jar.read(name).decode().strip() == version, "Wrong Core version")
                else:
                    check(jar.read(name) == (project / "src/main/resources" / name).read_bytes(),
                          f"Packaged {name} differs from source")


expected = {"core", "core-common", "core-config", "core-addon-api", "core-defaults", "core-ws", "core-rcon"}
check(modules.keys() == expected, f"Unexpected projects: {sorted(modules)}")
for artifact, project in sorted(modules.items()):
    base = repo / group.replace(".", "/") / artifact / version / f"{artifact}-{version}"
    verify_metadata(artifact, base)
    verify_jars(artifact, project, base)

order = list(TopologicalSorter(graph).static_order())
print(f"{version}: {len(owners)} classes in {len(order)} artifacts (dependency order)")
print(", ".join(order))
