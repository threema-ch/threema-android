package ch.threema.app.glide

import android.content.Context
import android.graphics.Bitmap
import ch.threema.app.preference.service.PreferenceService
import ch.threema.app.services.ContactService
import ch.threema.app.services.FileService
import ch.threema.app.services.UserService
import ch.threema.app.services.avatarcache.AvatarCacheServiceImpl
import ch.threema.app.utils.AndroidContactUtil
import ch.threema.data.repositories.ContactModelRepository
import com.bumptech.glide.load.Options
import com.bumptech.glide.load.model.ModelLoader
import com.bumptech.glide.signature.ObjectKey
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

class IdentityAvatarLoader(
    private val context: Context,
) : ModelLoader<AvatarCacheServiceImpl.IdentityAvatarConfig, Bitmap>, KoinComponent {
    private val androidContactUtil: AndroidContactUtil by inject()
    private val userService: UserService by inject()
    private val contactService: ContactService by inject()
    private val preferenceService: PreferenceService by inject()
    private val fileService: FileService by inject()
    private val contactModelRepository: ContactModelRepository by inject()

    override fun buildLoadData(
        config: AvatarCacheServiceImpl.IdentityAvatarConfig,
        width: Int,
        height: Int,
        options: Options,
    ): ModelLoader.LoadData<Bitmap> =
        ModelLoader.LoadData(
            ObjectKey(config),
            IdentityAvatarFetcher(
                context = context,
                androidContactUtil = androidContactUtil,
                userService = userService,
                contactService = contactService,
                contactModelRepository = contactModelRepository,
                preferenceService = preferenceService,
                fileService = fileService,
                identityAvatarConfig = config,
            ),
        )

    override fun handles(model: AvatarCacheServiceImpl.IdentityAvatarConfig) = true
}
