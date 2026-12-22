package app.geostamp.access

import app.geostamp.stamp.StampDesign
import app.geostamp.stamp.StampFont
import app.geostamp.stamp.StampPalette
import app.geostamp.stamp.StampTemplate

enum class PremiumFeature {
    BATCH_PHOTOS, UNLIMITED_PROJECTS, UNLIMITED_PLACES, UNLIMITED_PRESETS, MORE_MAPS,
    ALL_STYLES, CUSTOM_FONT, CUSTOM_BRANDING,
}

fun interface FeatureAccess {
    // The editor reads the current grant synchronously, never a billing or network API.
    fun allows(feature: PremiumFeature): Boolean
}

// Every plan limit in one place, so the free and Premium plans can be tuned without touching the editor.
object PlanLimits {
    const val FREE_PROJECTS = 2
    const val FREE_PLACES = 3
    const val FREE_PRESETS = 3
    const val FREE_MAPS_PER_DAY = 3
    const val PREMIUM_MAPS_PER_DAY = 60
    const val MAX_BATCH = 100
}

val StampTemplate.free get() = this == StampTemplate.CLASSIC || this == StampTemplate.SIMPLE
val StampPalette.free get() = this == StampPalette.INK || this == StampPalette.PAPER
val StampFont.free get() = this == StampFont.SANS || this == StampFont.SERIF || this == StampFont.MONO

// What a design needs beyond the free plan: extra looks, an imported font, or a custom badge.
fun StampDesign.premiumFeatures(): Set<PremiumFeature> = buildSet {
    if (!style.template.free || !style.palette.free || !style.font.free) add(PremiumFeature.ALL_STYLES)
    if (customFont != null) add(PremiumFeature.CUSTOM_FONT)
    if (logo != null || style.brand.isNotBlank() || !style.showBadge) add(PremiumFeature.CUSTOM_BRANDING)
}
