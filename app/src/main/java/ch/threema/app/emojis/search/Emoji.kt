package ch.threema.app.emojis.search

import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.TypeConverters

@Entity
data class Emoji(
    @PrimaryKey val sequence: String,
    val order: Long,
    @TypeConverters(DiversityConverters::class)
    val diversities: List<String>?,
)
