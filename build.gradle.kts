// AGP 9 compiles Kotlin itself ("built-in Kotlin"), so no Kotlin plugin is applied.
// The Kotlin version is raised here (not applied): GeckoView is built with Kotlin 2.4.
plugins {
    id("com.android.application") version "9.5.1" apply false
    id("org.jetbrains.kotlin.android") version "2.4.21" apply false
}
