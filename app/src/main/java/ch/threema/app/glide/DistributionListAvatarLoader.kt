package ch.threema.app.glide

import android.content.Context
import android.graphics.Bitmap
import ch.threema.app.services.DistributionListService
import ch.threema.app.services.avatarcache.AvatarCacheServiceImpl
import com.bumptech.glide.load.Options
import com.bumptech.glide.load.model.ModelLoader
import com.bumptech.glide.signature.ObjectKey
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

class DistributionListAvatarLoader(
    private val context: Context,
) : ModelLoader<AvatarCacheServiceImpl.DistributionListAvatarConfig, Bitmap>, KoinComponent {
    private val distributionListService: DistributionListService by inject()

    override fun buildLoadData(
        config: AvatarCacheServiceImpl.DistributionListAvatarConfig,
        width: Int,
        height: Int,
        options: Options,
    ): ModelLoader.LoadData<Bitmap> =
        ModelLoader.LoadData(
            ObjectKey(config),
            DistributionListAvatarFetcher(
                context = context,
                distributionListService = distributionListService,
                distributionListConfig = config,
            ),
        )

    override fun handles(model: AvatarCacheServiceImpl.DistributionListAvatarConfig) = true
}
