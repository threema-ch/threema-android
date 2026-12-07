package ch.threema.app.emojis;

import android.util.SparseArray;

import androidx.annotation.DrawableRes;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.StringRes;

import ch.threema.feature.emoji.EmojiAssetGroup;

public class EmojiGroup {
    private final @Nullable EmojiAssetGroup assetGroup;
    private final @DrawableRes int groupIcon;
    private final @StringRes int groupName;
    private final @NonNull SparseArray<EmojiSpritemapBitmap> spritemapBitmaps = new SparseArray<>();

    EmojiGroup(
        @Nullable EmojiAssetGroup assetGroup,
        @DrawableRes int groupIcon,
        @StringRes int groupName
    ) {
        this.assetGroup = assetGroup;
        this.groupIcon = groupIcon;
        this.groupName = groupName;
    }

    public @DrawableRes int getGroupIcon() {
        return groupIcon;
    }

    public @StringRes int getGroupName() {
        return groupName;
    }

    @Nullable
    public String getAssetPath(int spritemapId) {
        if (assetGroup == null) {
            return null;
        }
        return assetGroup.getAssetPath(spritemapId);
    }

    @Nullable
    public EmojiSpritemapBitmap getSpritemapBitmap(int spritemapId) {
        return this.spritemapBitmaps.get(spritemapId);
    }

    public void setSpritemapBitmap(int spritemapId, @NonNull EmojiSpritemapBitmap spritemapBitmap) {
        this.spritemapBitmaps.put(spritemapId, spritemapBitmap);
    }

}
