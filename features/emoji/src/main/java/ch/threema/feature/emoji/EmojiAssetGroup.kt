package ch.threema.feature.emoji

enum class EmojiAssetGroup(val value: String) {
    SMILEYS("smileys"),
    PEOPLE("people"),
    NATURE("nature"),
    FOOD("food"),
    ACTIVITY("activity"),
    TRAVEL("travel"),
    OBJECTS("objects"),
    SYMBOLS("symbols"),
    FLAGS("flags"),
    ;

    fun getAssetPath(spritemapId: Int): String =
        "emojis/$value-$spritemapId.png"
}
