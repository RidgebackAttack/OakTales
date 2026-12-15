plugins {
    id("com.android.application") version "9.5.1" apply false
    // Kotlin ist ab AGP 9 eingebaut; diese Plug-ins legen die Kotlin-Version fest
    id("org.jetbrains.kotlin.plugin.compose") version "2.4.21" apply false
    id("org.jetbrains.kotlin.plugin.serialization") version "2.4.21" apply false
}
