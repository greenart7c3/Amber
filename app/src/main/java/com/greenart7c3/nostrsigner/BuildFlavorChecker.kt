package com.greenart7c3.nostrsigner

object BuildFlavorChecker {
    private val offlineFlavors = setOf("offline", "offlinezapstore")
    private val benchmarkFlavors = setOf("benchmark")

    fun isOfflineFlavor(): Boolean = BuildConfig.FLAVOR in offlineFlavors

    fun isBenchmarkFlavor(): Boolean = BuildConfig.FLAVOR in benchmarkFlavors

    fun isFdroidBuild(): Boolean = BuildConfig.IS_FDROID_BUILD
}
