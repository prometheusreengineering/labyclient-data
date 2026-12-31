#!/usr/bin/env python3
"""LabyMod without its launcher, for CI: downloads it, for Verity to run as prepared clients. The record workflow runs
it here, and publishes it with the recording for the patch's CI.

  targets                       print, as JSON, every Minecraft version and loader the patch can run in: each version
                                LabyMod ships, with each loader addon (labyfabric, labyforge, labyneoforge) the addon
                                store lists for it
  fetch <dir> <target>...       download LabyMod's latest production build for each target (1.8.9-fabric) into <dir>,
                                the way the LabyMod launcher does, and write <dir>/<target>.json, the client file
                                Verity starts it from (Verity's README, "Prepared clients")

The targets share <dir>: libraries/ (LabyMod's jar, its libraries, Minecraft's and the clients), natives/<version>/,
assets/ (Minecraft's assets but sounds and languages; LabyMod's own in assets/labymod), jre/<component>/ (Mojang's Java
runtimes, as the launcher uses) and game-<loader>/, what goes into the game directory: the loader addon and what it
depends on, and the libraries they ask for. game-forge-<version>/ goes there too: the Forge files labyforge would
download at start. The loader's mods folder is labymod-neo/<loader>/<version>/mods/ there.

Everything comes from public, unauthenticated APIs the LabyMod launcher uses too (LabyMod's release storage, the
flintmc.net addon store, Mojang's piston/launchermeta), checked against the sha1 each publishes. Only the standard
library.
"""
import hashlib
import json
import os
import platform
import re
import stat
import sys
import time
import urllib.request
import zipfile
from concurrent.futures import ThreadPoolExecutor

RELEASES = "https://releases.r2.labymod.net/api/v1"
LAUNCHER_META = RELEASES + "/launcher/meta.json"
ADDON_INDEX = "https://flintmc.net/api/client-store/get-index"
ADDON_JAR = "https://flintmc.net/api/client-store/fetch-jar-by-hash/"
ASSET_OBJECTS = "https://resources.download.minecraft.net"
SKIPPED_ASSETS = ("minecraft/sounds/", "minecraft/lang/", "realms/lang/")
USER_AGENT = "prometheus-labyclient-ci"
CHANNEL = "production"
# The launcher's names (its Fm/Im/Lm tables): the instance's loader, its addon, and its -Dnet.labymod.<x>-dir.
LOADERS = {"fabric": "labyfabric", "forge": "labyforge", "neoforge": "labyneoforge"}


# Google's mirror of Maven Central, tried first: Central answers CI's runners with 429 at times, even after retries.
CENTRAL = ("https://repo.maven.apache.org/maven2/", "https://repo1.maven.org/maven2/")
CENTRAL_MIRROR = "https://maven-central.storage-download.googleapis.com/maven2/"


# Forge's Maven answers 404 at times, for minutes, for files it has.
FORGE_MAVEN = "https://maven.minecraftforge.net/"
FORGE_MIRROR = "https://maven.creeperhost.net/"


def request(url):
    if url.startswith(FORGE_MAVEN):
        for maven in (FORGE_MAVEN, FORGE_MIRROR):
            try:
                return get(maven + url[len(FORGE_MAVEN):], 2)
            except SystemExit as error:
                print(error, file=sys.stderr)
    for prefix in CENTRAL:
        if url.startswith(prefix):
            try:
                return get(CENTRAL_MIRROR + url[len(prefix):], 2)
            except SystemExit as error:
                print("%s; trying Maven Central" % error, file=sys.stderr)
    return get(url, 6)


def get(url, attempts):
    for attempt in range(attempts):
        try:
            with urllib.request.urlopen(urllib.request.Request(url, headers={"User-Agent": USER_AGENT}),
                                        timeout=120) as response:
                return response.read()
        except OSError as error:
            if attempt == attempts - 1:
                raise SystemExit("cannot download %s: %s" % (url, error))
            time.sleep(10 * (attempt + 1))


def download(url, sha1=None):
    data = request(url)
    if sha1 and hashlib.sha1(data).hexdigest() != sha1:
        raise SystemExit("%s: sha1 %s, expected %s" % (url, hashlib.sha1(data).hexdigest(), sha1))
    return data


def save(url, sha1, target):
    """Downloads to target unless it's there with that sha1 already."""
    if sha1 and os.path.isfile(target):
        with open(target, "rb") as existing:
            if hashlib.sha1(existing.read()).hexdigest() == sha1:
                return target
    data = download(url, sha1)
    os.makedirs(os.path.dirname(target), exist_ok=True)
    with open(target + ".part", "wb") as out:
        out.write(data)
    os.replace(target + ".part", target)
    return target


def os_name():
    return {"win32": "windows", "darwin": "osx"}.get(sys.platform, "linux")


def allowed(rules):
    """Mojang's library and argument rules, for this OS and an x64 machine, with every feature off."""
    if not rules:
        return True
    result = False
    for rule in rules:
        matches = True
        wanted_os = rule.get("os", {})
        if "name" in wanted_os and wanted_os["name"] != os_name():
            matches = False
        if "arch" in wanted_os and wanted_os["arch"] != "x86_64" and wanted_os["arch"] != platform.machine().lower():
            matches = False
        if any(rule.get("features", {}).values()):
            matches = False
        if matches:
            result = rule["action"] == "allow"
    return result


def version_key(version):
    return [int(part) for part in version.split(".")]


def latest():
    return json.loads(request(RELEASES + "/manifest/%s/latest.json" % CHANNEL))


def supports(range_string, version):
    """The addon store's version_string: comma-separated versions and inclusive ranges (a<b) over LabyMod's
    versions."""
    for part in range_string.split(","):
        part = part.strip()
        if "<" in part:
            low, high = part.split("<", 1)
            if version_key(low) <= version_key(version) <= version_key(high):
                return True
        elif part == version:
            return True
    return False


def addon_index():
    return {addon["namespace"]: addon for addon in json.loads(request(ADDON_INDEX))}


def targets():
    manifest = latest()
    versions = [entry["version"] for entry in manifest["minecraftVersions"] if entry.get("type") == "release"]
    addons = addon_index()
    found = []
    for version in versions:
        for loader, namespace in LOADERS.items():
            addon = addons.get(namespace)
            if addon and supports(addon["version_string"], version):
                found.append({"minecraft": version, "loader": loader})
    if not found:
        raise SystemExit("the addon store lists no loader for any LabyMod version")
    found.sort(key=lambda target: (version_key(target["minecraft"]), target["loader"]))
    print(json.dumps(found))


def maven_path(name):
    """group:artifact:version[:classifier] -> its path in a Maven repository."""
    parts = name.split(":")
    group, artifact, version = parts[0], parts[1], parts[2]
    classifier = "-" + parts[3] if len(parts) > 3 else ""
    return "/".join(group.split(".") + [artifact, version, "%s-%s%s.jar" % (artifact, version, classifier)])


def library_key(name):
    """What the launcher dedupes libraries by: group:artifact[:classifier]."""
    parts = name.split(":")
    return ":".join(parts[:2] + parts[3:])


def java_runtime(component, root):
    """Mojang's Java runtime the launcher starts this version with (launcher/meta.json's runtimeUrl)."""
    meta = json.loads(request(LAUNCHER_META))
    runtimes = json.loads(request(meta["runtimeUrl"]))
    machine = platform.machine().lower()
    if sys.platform == "win32":
        key = "windows-arm64" if machine in ("arm64", "aarch64") else "windows-x64"
    elif sys.platform == "darwin":
        key = "mac-os-arm64" if machine in ("arm64", "aarch64") else "mac-os"
    else:
        key = "linux-aarch64" if machine in ("arm64", "aarch64") else "linux"
    entries = runtimes.get(key, {}).get(component)
    if not entries:
        raise SystemExit("Mojang has no %s runtime for %s" % (component, key))
    files = json.loads(request(entries[0]["manifest"]["url"]))["files"]
    jre = os.path.join(root, "jre", component)

    def place(item):
        path, entry = item
        target = os.path.join(jre, *path.split("/"))
        if entry["type"] == "directory":
            os.makedirs(target, exist_ok=True)
        elif entry["type"] == "file":
            raw = entry["downloads"]["raw"]
            save(raw["url"], raw["sha1"], target)
            if entry.get("executable"):
                os.chmod(target, os.stat(target).st_mode | stat.S_IXUSR | stat.S_IXGRP | stat.S_IXOTH)

    with ThreadPoolExecutor(16) as pool:
        list(pool.map(place, sorted(files.items())))
    for path, entry in files.items():
        if entry["type"] == "link":
            link = os.path.join(jre, *path.split("/"))
            if not os.path.lexists(link):
                os.symlink(entry["target"], link)
    # java.exe, not javaw.exe: the game's output goes to the console.
    java = os.path.join(jre, "bin", "java.exe" if sys.platform == "win32" else "java")
    if sys.platform == "darwin" and not os.path.isfile(java):
        java = os.path.join(jre, "jre.bundle", "Contents", "Home", "bin", "java")
    if not os.path.isfile(java):
        raise SystemExit("no java in Mojang's %s runtime" % component)
    return java


def forge_files(addon_jar, version, forge):
    """What labyforge downloads at start, with no retry, saved where it looks first: without these files the game starts
    without Forge. Its classes name the Forge build of each Minecraft version; if they no longer do, it downloads them
    itself."""
    with zipfile.ZipFile(addon_jar) as archive:
        def strings(name):
            path = "net/labymod/addons/labyforge/core/%s.class" % name
            data = archive.read(path) if path in archive.namelist() else b""
            return [text.decode() for text in re.findall(rb"\x01\x00.([ -~]+)", data, re.DOTALL)]
        modern, legacy = strings("modern/ModernForgeVersion"), strings("forge/LegacyForgeProvider")
    universal = [url for url in legacy if url.startswith(FORGE_MAVEN) and "/forge/%s-" % version in url]
    if universal:
        save(universal[0], checksum(universal[0]), os.path.join(forge, "forge-%s-universal.jar" % version))
        return
    if version not in modern[:-1]:
        print("labyforge doesn't name its Forge for Minecraft %s: the game downloads it" % version, file=sys.stderr)
        return
    build = "%s-%s" % (version, modern[modern.index(version) + 1])
    libraries = os.path.join(forge, "internal", "libraries")
    path = "net/minecraftforge/forge/{0}/forge-{0}-installer.jar".format(build)
    installer = save(FORGE_MAVEN + path, checksum(FORGE_MAVEN + path), os.path.join(libraries, *path.split("/")))
    jobs = {}
    with zipfile.ZipFile(installer) as archive:
        for profile in ("install_profile.json", "version.json"):
            for library in json.loads(archive.read(profile))["libraries"]:
                artifact = library["downloads"]["artifact"]
                # Without a URL, the installer has it or makes it.
                if artifact["url"] and "maven/" + artifact["path"] not in archive.namelist():
                    jobs[artifact["path"]] = (artifact["url"], artifact["sha1"],
                                              os.path.join(libraries, *artifact["path"].split("/")))
    with ThreadPoolExecutor(8) as pool:
        list(pool.map(lambda job: save(*job), jobs.values()))


def checksum(url):
    return request(url + ".sha1").decode().split()[0]


def fetch(target, root, manifest, addons):
    version, _, loader = target.rpartition("-")
    if loader not in LOADERS:
        raise SystemExit("%s: the loader must be one of %s" % (target, ", ".join(LOADERS)))
    commit = manifest["commitReference"]
    entry = next((v for v in manifest["minecraftVersions"] if v["version"] == version), None)
    if entry is None:
        raise SystemExit("LabyMod %s doesn't ship Minecraft %s" % (manifest["labyModVersion"], version))
    addon = addons[LOADERS[loader]]
    if not supports(addon["version_string"], version):
        raise SystemExit("%s doesn't support Minecraft %s (%s)" % (LOADERS[loader], version, addon["version_string"]))

    libraries = os.path.join(root, "libraries")
    natives = os.path.join(root, "natives", version)
    jobs = []  # (url, sha1, target)
    class_path = []
    resolved = set()

    def add(name, url, sha1):
        key = library_key(name)
        if key in resolved:
            return
        resolved.add(key)
        target = os.path.join(libraries, *maven_path(name).split("/"))
        jobs.append((url, sha1, target))
        class_path.append(target)

    # LabyMod's libraries first (the launcher logs "Skipping vanilla library X because X was already resolved").
    laby_libraries = json.loads(request("%s/libraries/%s/%s.json" % (RELEASES, CHANNEL, commit)))
    for library in laby_libraries["libraries"]:
        if library["minecraftVersion"] in ("all", version):
            add(library["name"], library["url"], library["sha1"])

    # The version's own manifest (Mojang's format, LabyMod's main class and arguments): Minecraft's libraries.
    vanilla = json.loads(request(entry["customManifestUrl"]))
    native_jars = []
    for library in vanilla["libraries"]:
        if not allowed(library.get("rules")):
            continue
        downloads = library.get("downloads", {})
        if "artifact" in downloads:
            artifact = downloads["artifact"]
            add(library["name"], artifact["url"], artifact["sha1"])
        classifier = library.get("natives", {}).get(os_name())
        if classifier:
            native = downloads["classifiers"][classifier.replace("${arch}", "64")]
            native_jar = os.path.join(root, "native-jars", *native["path"].split("/"))
            jobs.append((native["url"], native["sha1"], native_jar))
            native_jars.append(native_jar)

    jar = os.path.join(libraries, "net", "labymod", "LabyMod", "4-%s" % CHANNEL, "LabyMod-4-%s.jar" % CHANNEL)
    jobs.append(("%s/download/labymod4/%s/%s.jar" % (RELEASES, CHANNEL, commit), manifest["sha1"], jar))
    client = vanilla["downloads"]["client"]
    client_jar = os.path.join(libraries, "com", "mojang", "minecraft", version, "minecraft-%s-client.jar" % version)
    jobs.append((client["url"], client["sha1"], client_jar))
    class_path += [jar, client_jar]

    # LabyMod's own assets (-Dnet.labymod.assets-dir), each <name>.jar.
    labymod_assets = os.path.join(root, "assets", "labymod")
    for name, sha1 in manifest["assets"].items():
        jobs.append(("%s/download/assets/labymod4/%s/%s/%s/%s.jar" % (RELEASES, CHANNEL, commit, name, sha1), sha1,
                     os.path.join(labymod_assets, name + ".jar")))

    # The loader addon and what it needs (modcompat), by the hash the store lists. In the game directory: LabyMod writes
    # to its addons folder.
    game = os.path.join(root, "game-" + loader, "labymod-neo")
    addon_dir = os.path.join(game, "addons")
    wanted = [addon["namespace"]] + [d["namespace"] for d in addon.get("dependencies", []) if not d.get("optional")]
    for namespace in wanted:
        jobs.append((ADDON_JAR + addons[namespace]["file_hash"], None, os.path.join(addon_dir, namespace + ".jar")))

    # Minecraft's assets but its sounds and languages (hundreds of MB, which the game starts without; English is in
    # the client jar): Forge reads the title screen's panorama from them.
    index = vanilla["assetIndex"]
    index_file = save(index["url"], index["sha1"], os.path.join(root, "assets", "indexes", index["id"] + ".json"))
    with open(index_file, encoding="utf-8") as source:
        objects = json.load(source)["objects"]
    for name, entry in objects.items():
        if name.startswith(SKIPPED_ASSETS):
            continue
        digest = entry["hash"]
        jobs.append(("%s/%s/%s" % (ASSET_OBJECTS, digest[:2], digest), digest,
                     os.path.join(root, "assets", "objects", digest[:2], digest)))
    logging = vanilla.get("logging", {}).get("client", {}).get("file")
    if logging:
        jobs.append((logging["url"], logging["sha1"], os.path.join(root, "assets", "log_configs", logging["id"])))

    # Some files are listed twice (assets share objects): two threads writing one .part would race.
    jobs = list({job[2]: job for job in jobs}.values())
    with ThreadPoolExecutor(16) as pool:
        list(pool.map(lambda job: save(*job), jobs))

    # The Maven libraries the addons ask for, where LabyMod looks first (it downloads only what's missing there): at
    # start it fetches them from Maven Central with no retry, which answers CI's runners with 429 at times.
    libraries_dir = os.path.join(game, "libraries")
    maven = []
    for namespace in wanted:
        with zipfile.ZipFile(os.path.join(addon_dir, namespace + ".jar")) as archive:
            for dependency in json.loads(archive.read("addon.json")).get("mavenDependencies", []):
                path = "/".join(dependency["group"].split(".") + [dependency["name"], dependency["version"],
                                "%s-%s.jar" % (dependency["name"], dependency["version"])])
                url = dependency["repo"].rstrip("/") + "/" + path
                maven.append((url, checksum(url), os.path.join(libraries_dir, *path.split("/"))))
    maven = list({job[2]: job for job in maven}.values())
    with ThreadPoolExecutor(8) as pool:
        list(pool.map(lambda job: save(*job), maven))
    if loader == "forge":
        forge_files(os.path.join(addon_dir, addon["namespace"] + ".jar"), version,
                    os.path.join(root, "game-forge-" + version, "labymod-neo", "forge", version))

    # Old versions' natives (LWJGL 2, jinput) are extracted to -Djava.library.path; new ones load from the class path.
    java_natives = os.path.join(natives, "java")
    os.makedirs(java_natives, exist_ok=True)
    for native_jar in native_jars:
        with zipfile.ZipFile(native_jar) as archive:
            for member in archive.namelist():
                if member.startswith("META-INF/") or member.endswith("/"):
                    continue
                with open(os.path.join(java_natives, os.path.basename(member)), "wb") as out:
                    out.write(archive.read(member))

    java = java_runtime(vanilla["javaVersion"]["component"], root)

    def inside(path):
        return os.path.relpath(path, root).replace(os.sep, "/")

    # What the launcher adds (its f6e): LabyMod's folders, the loader the instance runs, and the other loaders' addons
    # hidden.
    jvm = [
        "-Duser.dir=${game_directory}",
        "-Dnet.labymod.launcher=labymod-launcher",
        "-Dnet.labymod.assets-dir=${client_directory}/assets/labymod",
        "-Dnet.labymod.addons-dir=${game_directory}/labymod-neo/addons",
    ] + ["-Dnet.labymod.%s-dir=${game_directory}/labymod-neo/%s" % (name, name) for name in LOADERS] + [
        "-Dnet.labymod.hide-addons=" + ",".join(LOADERS.values()),
        "-Dnet.labymod.mod-loader=" + loader,
        "-Dnet.labymod.additional-addons=" + LOADERS[loader],
        "-Dnet.labymod.unsupported-addons=" + ",".join(LOADERS[name] for name in LOADERS if name != loader),
    ]
    if logging:
        jvm.append(vanilla["logging"]["client"]["argument"].replace(
            "${path}", "${client_directory}/assets/log_configs/" + logging["id"]))
    manifest_jvm = json.loads(json.dumps(vanilla["arguments"]["jvm"]).replace(
        "${natives_directory}", "${client_directory}/natives/" + version))
    client_file = {
        "id": version, "type": "release", "mainClass": vanilla["mainClass"], "assetIndex": {"id": index["id"]},
        "java": inside(java), "classpath": [inside(jar) for jar in class_path],
        "mods": "labymod-neo/%s/%s/mods" % (loader, version),
        "arguments": {"jvm": jvm + manifest_jvm, "game": vanilla["arguments"]["game"]},
    }
    with open(os.path.join(root, target + ".json"), "w", encoding="utf-8") as out:
        json.dump(client_file, out, indent=1)
    print("LabyMod %s (%s) on Minecraft %s with %s: %d libraries, Java %s" % (
        manifest["labyModVersion"], commit, version, LOADERS[loader], len(class_path),
        vanilla["javaVersion"]["majorVersion"]))


def main(argv):
    if argv == ["targets"]:
        targets()
    elif len(argv) >= 3 and argv[0] == "fetch":
        manifest, addons = latest(), addon_index()
        for target in argv[2:]:
            fetch(target, os.path.abspath(argv[1]), manifest, addons)
    else:
        raise SystemExit(__doc__)


if __name__ == "__main__":
    main(sys.argv[1:])
