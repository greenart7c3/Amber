allprojects {
    afterEvaluate {
        if (path == ":desktop") {
            val composeVersion = providers.gradleProperty("amberNixComposeVersion").get()
            val nixLinuxDeps = configurations.create("amberNixAllLinuxDesktopDeps") {
                isCanBeConsumed = false
                isCanBeResolved = true
                extendsFrom(configurations.getByName("runtimeClasspath"))
            }
            dependencies.add(nixLinuxDeps.name, "org.jetbrains.compose.desktop:desktop-jvm-linux-x64:$composeVersion")
            dependencies.add(nixLinuxDeps.name, "org.jetbrains.compose.desktop:desktop-jvm-linux-arm64:$composeVersion")
            tasks.register("nixResolveAllLinuxDesktopDeps") {
                doLast {
                    nixLinuxDeps.resolve()
                }
            }
        }
    }
}
