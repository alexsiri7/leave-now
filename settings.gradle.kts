pluginManagement {
    repositories {
        google {
            content {
                includeGroupAndSubgroups("androidx")
                includeGroupAndSubgroups("com.android")
                includeGroupAndSubgroups("com.google.android")
            }
        }
        mavenCentral {
            content {
                excludeGroupAndSubgroups("androidx")
                excludeGroupAndSubgroups("com.android")
                excludeGroupAndSubgroups("com.google.android")
            }
        }
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google {
            content {
                includeGroupAndSubgroups("androidx")
                includeGroupAndSubgroups("com.android")
                includeGroupAndSubgroups("com.google.android")
            }
        }
        mavenCentral {
            content {
                excludeGroupAndSubgroups("androidx")
                excludeGroupAndSubgroups("com.android")
                excludeGroupAndSubgroups("com.google.android")
            }
        }
    }
}

rootProject.name = "leave-now"
include(":app")
