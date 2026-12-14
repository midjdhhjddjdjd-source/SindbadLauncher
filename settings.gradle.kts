pluginManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
        gradlePluginPortal()
        //插件门户偶尔会抽风（构建时整批 job 一起挂在 foojay 插件解析上），
        //这里放一个镜像兜底，门户正常时根本不会走到它
        maven("https://maven.aliyun.com/repository/gradle-plugin")
    }
}

// 不再使用 foojay 工具链解析插件：构建里没有任何地方声明 jvmToolchain，
// 它唯一的实际作用是在每次构建时多打一次插件门户，而门户一抽风整个矩阵就红。
// CI 和本地都显式装了 JDK，去掉它不影响工具链。

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        maven("https://jitpack.io")
    }
}

rootProject.name = "ZalithLauncher"

include(":ZalithLauncher")
include(":LWJGL")
include(":LWJGL:patches")
project(":LWJGL:patches").projectDir = file("LWJGL/patches")
include(":LWJGL:lwjgl-3.3.3")
project(":LWJGL:lwjgl-3.3.3").projectDir = file("LWJGL/3.3.3")
include(":LWJGL:lwjgl-3.4.1")
project(":LWJGL:lwjgl-3.4.1").projectDir = file("LWJGL/3.4.1")
include(":LayerController")
include(":ColorPicker")
include(":CardGrid")
include(":Terracotta")
include(":InputMap")
include(":Guide")
include(":PetLib")
