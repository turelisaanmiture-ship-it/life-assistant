// Based on android/architecture-templates (Apache-2.0), adapted for 啊飞记记.
pluginManagement {
    repositories {
        val cache = System.getenv("AFEI_MAVEN_PROXY")
        if (cache != null) {
            require(cache.startsWith("http://127.0.0.1:"))
            listOf("google", "central", "plugins").forEach { route -> maven {
                url = uri("$cache/$route"); isAllowInsecureProtocol = true
                if (route == "google") content {
                    includeGroupByRegex("androidx\\..*"); includeGroupByRegex("com\\.android.*"); includeGroupByRegex("com\\.google\\.testing\\.platform.*")
                }
            } }
        } else { google(); mavenCentral(); gradlePluginPortal() }
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        val cache = System.getenv("AFEI_MAVEN_PROXY")
        if (cache != null) {
            require(cache.startsWith("http://127.0.0.1:"))
            listOf("google", "central").forEach { route -> maven {
                url = uri("$cache/$route"); isAllowInsecureProtocol = true
                if (route == "google") content {
                    includeGroupByRegex("androidx\\..*"); includeGroupByRegex("com\\.android.*"); includeGroupByRegex("com\\.google\\.testing\\.platform.*")
                }
            } }
        } else { google(); mavenCentral() }
    }
}
rootProject.name = "AfeiJiji"
include(":app")
