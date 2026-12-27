// CI seulement : Maven Central refuse par moments les machines de GitHub (HTTP 429).
// Les mêmes fichiers sont servis par le miroir officiel de Google.
fun RepositoryHandler.mirror() = all {
    if (this is MavenArtifactRepository && url.toString().contains("repo.maven.apache.org")) {
        setUrl("https://maven-central.storage-download.googleapis.com/maven2/")
    }
}
beforeSettings {
    pluginManagement.repositories.mirror()
    dependencyResolutionManagement.repositories.mirror()
}
