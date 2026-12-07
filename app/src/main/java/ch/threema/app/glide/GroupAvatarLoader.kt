package ch.threema.app.glide

import android.content.Context
import android.graphics.Bitmap
import ch.threema.app.services.FileService
import ch.threema.app.services.avatarcache.AvatarCacheServiceImpl
import ch.threema.data.repositories.GroupModelRepository
import com.bumptech.glide.load.Options
import com.bumptech.glide.load.model.ModelLoader
import com.bumptech.glide.signature.ObjectKey
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

class GroupAvatarLoader(
    private val context: Context,
) : ModelLoader<AvatarCacheServiceImpl.GroupAvatarConfig, Bitmap>, KoinComponent {
    private val groupModelRepository: GroupModelRepository by inject()
    private val fileService: FileService by inject()

    override fun buildLoadData(
        config: AvatarCacheServiceImpl.GroupAvatarConfig,
        width: Int,
        height: Int,
        options: Options,
    ): ModelLoader.LoadData<Bitmap> =
        ModelLoader.LoadData(
            ObjectKey(config),
            GroupAvatarFetcher(
                context = context,
                groupModelRepository = groupModelRepository,
                fileService = fileService,
                config = config,
            ),
        )

    override fun handles(model: AvatarCacheServiceImpl.GroupAvatarConfig) = true
}
