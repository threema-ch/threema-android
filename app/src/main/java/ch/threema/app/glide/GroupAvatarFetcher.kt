package ch.threema.app.glide

import android.content.Context
import android.graphics.Bitmap
import androidx.vectordrawable.graphics.drawable.VectorDrawableCompat
import ch.threema.android.decodeToBitmap
import ch.threema.android.transform
import ch.threema.app.R
import ch.threema.app.services.FileService
import ch.threema.app.services.avatarcache.AvatarCacheServiceImpl
import ch.threema.app.utils.AvatarConverterUtil
import ch.threema.data.datatypes.IdColor
import ch.threema.data.models.GroupModel
import ch.threema.data.repositories.GroupModelRepository
import com.bumptech.glide.Priority
import com.bumptech.glide.load.data.DataFetcher

/**
 * This class is used to get the avatars from the database or create the default avatars. The results of the loaded bitmaps will be cached by glide (if possible).
 */
class GroupAvatarFetcher(
    private val context: Context,
    private val groupModelRepository: GroupModelRepository,
    private val fileService: FileService,
    private val config: AvatarCacheServiceImpl.GroupAvatarConfig,
) : AvatarFetcher(context) {
    private val groupDefaultAvatar: VectorDrawableCompat? by lazy {
        VectorDrawableCompat.create(
            context.resources,
            R.drawable.ic_group,
            null,
        )
    }

    override fun loadData(priority: Priority, callback: DataFetcher.DataCallback<in Bitmap>) {
        val groupModel: GroupModel? = config.subject?.let { groupIdentity ->
            groupModelRepository.getByGroupIdentity(groupIdentity)
        }
        val defaultAvatar: Boolean
        val defaultAvatarIfNone: Boolean
        when (config.options.defaultAvatarPolicy) {
            AvatarOptions.DefaultAvatarPolicy.DEFAULT_FALLBACK -> {
                defaultAvatar = false
                defaultAvatarIfNone = true
            }

            AvatarOptions.DefaultAvatarPolicy.CUSTOM_AVATAR -> {
                defaultAvatar = false
                defaultAvatarIfNone = false
            }

            AvatarOptions.DefaultAvatarPolicy.DEFAULT_AVATAR -> {
                defaultAvatar = true
                defaultAvatarIfNone = true
            }
        }
        val backgroundColor = getBackgroundColor(config.options)

        if (defaultAvatar || groupModel == null) {
            callback.onDataReady(
                buildDefaultAvatar(
                    groupModel,
                    config.options.highRes,
                    backgroundColor,
                ),
            )
        } else {
            callback.onDataReady(
                loadGroupAvatar(
                    groupModel,
                    config.options.highRes,
                    defaultAvatarIfNone,
                    backgroundColor,
                ),
            )
        }
    }

    private fun loadGroupAvatar(
        groupModel: GroupModel,
        highRes: Boolean,
        returnDefaultAvatarIfNone: Boolean,
        backgroundColor: Int,
    ): Bitmap? {
        var groupImage: Bitmap? = fileService.getGroupProfilePicture(groupModel.getDatabaseId())
            ?.enforceJpegIfNotGateway(groupModel.groupIdentity.creatorIdentity)
            ?.decodeToBitmap()
        if (groupImage != null && !highRes) {
            return groupImage.transform { groupImage ->
                AvatarConverterUtil.convert(context.resources, groupImage)
            }
        }
        if (groupImage == null && returnDefaultAvatarIfNone) {
            groupImage = buildDefaultAvatar(groupModel, highRes, backgroundColor)
        }
        return groupImage
    }

    private fun buildDefaultAvatar(
        groupModel: GroupModel?,
        highRes: Boolean,
        backgroundColor: Int,
    ): Bitmap {
        val color = groupModel?.data?.idColor?.getThemedColor(context)
            ?: IdColor.invalid().getThemedColor(context)
        return if (highRes) {
            buildDefaultAvatarHighRes(groupDefaultAvatar, color, backgroundColor)
        } else {
            buildDefaultAvatarLowRes(groupDefaultAvatar, color)
        }
    }
}
