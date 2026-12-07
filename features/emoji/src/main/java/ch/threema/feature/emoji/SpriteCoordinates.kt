package ch.threema.feature.emoji

import androidx.compose.runtime.Immutable

@Immutable
@ConsistentCopyVisibility
data class SpriteCoordinates internal constructor(
    @JvmField val groupId: Int,
    @JvmField val spritemapId: Int,
    @JvmField val x: Int,
    @JvmField val y: Int,
)
