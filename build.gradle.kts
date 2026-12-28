plugins {
    id("com.android.application") version "8.13.0" apply false
    id("org.jetbrains.kotlin.android") version "2.2.20" apply false
}
// Windows path limits: pass -PbuildRoot=<short dir> to build outside a deeply nested checkout.
(findProperty("buildRoot") as String?)?.let { root ->
    allprojects { layout.buildDirectory.set(file("$root/${project.name}")) }
}
