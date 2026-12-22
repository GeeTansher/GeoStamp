package app.geostamp.access

enum class PremiumFeature { BATCH_PHOTOS, UNLIMITED_PROJECTS }

fun interface FeatureAccess {
    // The editor reads the current grant synchronously, never a billing or network API.
    fun allows(feature: PremiumFeature): Boolean
}
