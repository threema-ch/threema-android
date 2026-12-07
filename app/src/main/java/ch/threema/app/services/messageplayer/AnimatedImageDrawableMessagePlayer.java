package ch.threema.app.services.messageplayer;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.graphics.drawable.Animatable;
import android.graphics.drawable.Drawable;
import android.widget.ImageView;

import com.bumptech.glide.Glide;
import com.bumptech.glide.load.DataSource;
import com.bumptech.glide.load.engine.GlideException;
import com.bumptech.glide.request.RequestListener;
import com.bumptech.glide.request.target.Target;

import org.slf4j.Logger;

import java.io.File;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import ch.threema.app.R;
import ch.threema.app.activities.MediaViewerActivity;
import ch.threema.app.activities.RequestCodes;
import ch.threema.app.messagereceiver.MessageReceiver;
import ch.threema.app.services.MessageService;
import ch.threema.app.preference.service.PreferenceService;
import ch.threema.app.utils.ConfigUtils;
import ch.threema.app.utils.IntentDataUtil;
import ch.threema.app.utils.RuntimeUtil;
import static ch.threema.base.utils.LoggingKt.getThreemaLogger;
import static ch.threema.common.JavaCompat.isNullOrEmpty;

import ch.threema.storage.models.MessageModel;
import ch.threema.storage.models.data.media.FileDataModel;
import ch.threema.storage.models.data.media.MediaMessageDataInterface;

/**
 * A message player for animated image formats supported by AnimatedImageDrawable
 * Currently, this is limited to WebP
 */
public class AnimatedImageDrawableMessagePlayer extends MessagePlayer {
    private static final Logger logger = getThreemaLogger("AnimatedImageDrawableMessagePlayer");

    private final PreferenceService preferenceService;
    private Drawable imageDrawable;
    private ImageView imageContainer;

    protected AnimatedImageDrawableMessagePlayer(
        @NonNull
        Context context,
        @NonNull
        MessageService messageService,
        @NonNull
        MessageFileDecryptionHelper messageFileDecryptionHelper,
        @NonNull
        PreferenceService preferenceService,
        @NonNull
        MessageReceiver<?> messageReceiver,
        @NonNull
        MessageModel messageModel
    ) {
        super(context, messageService, messageFileDecryptionHelper, messageReceiver, messageModel);
        this.preferenceService = preferenceService;
    }

    public AnimatedImageDrawableMessagePlayer attachContainer(ImageView container) {
        this.imageContainer = container;
        return this;
    }

    @Override
    public MediaMessageDataInterface getData() {
        return this.getMessageModel().getFileData();
    }

    @Override
    protected MessageModel setData(MediaMessageDataInterface data) {
        MessageModel messageModel = this.getMessageModel();
        messageModel.setFileData((FileDataModel) data);
        return messageModel;
    }

    @Override
    protected void open(final File decryptedFile) {
        logger.debug("open(decryptedFile)");
        if (this.currentActivityRef != null && this.currentActivityRef.get() != null && this.isReceiverMatch(this.currentMessageReceiver)) {
            final String mimeType = getMessageModel().getFileData().getMimeType();

            if (!isNullOrEmpty(mimeType) && decryptedFile.exists()) {
                if (preferenceService.isAnimationAutoplay()) {
                    autoPlay(decryptedFile);
                } else {
                    openInExternalPlayer();
                }
            }
        }
    }

    public void autoPlay(final File decryptedFile) {
        logger.debug("autoPlay(decryptedFile)");

        var activity = getCurrentActivity();
        if (this.imageContainer != null && activity != null && getMessageModel() != null) {
            this.makePause(SOURCE_UNDEFINED);

            final String mimeType = getMessageModel().getFileData().getMimeType();

            if (ConfigUtils.isDisplayableAnimatedImageFormat(mimeType)) {
                Glide.with(activity)
                    .load(new File(decryptedFile.getPath()))
                    .optionalFitCenter()
                    .error(R.drawable.ic_image_outline)
                    .addListener(new RequestListener<>() {
                        @Override
                        public boolean onLoadFailed(@Nullable GlideException e, @Nullable Object model, @NonNull Target<Drawable> target, boolean isFirstResource) {
                            return false;
                        }

                        @Override
                        public boolean onResourceReady(@NonNull Drawable resource, @NonNull Object model, Target<Drawable> target, @NonNull DataSource dataSource, boolean isFirstResource) {
                            imageDrawable = resource;
                            return false;
                        }
                    })
                    .into(imageContainer);
            }
        }
    }

    @Nullable
    private Activity getCurrentActivity() {
        var activityRef = currentActivityRef;
        return activityRef != null ? activityRef.get() : null;
    }

    @Override
    public boolean open() {
        logger.debug("open");

        return super.open();
    }

    public boolean autoPlay() {
        logger.debug("autoPlay");

        return super.open(true);
    }

    public void openInExternalPlayer() {
        RuntimeUtil.runOnUiThread(() -> {
            if (currentActivityRef != null && currentActivityRef.get() != null && this.isReceiverMatch(currentMessageReceiver)) {
                Intent intent = new Intent(getContext(), MediaViewerActivity.class);
                IntentDataUtil.append(getMessageModel(), intent);
                intent.putExtra(MediaViewerActivity.EXTRA_ID_REVERSE_ORDER, true);
                currentActivityRef.get().startActivityForResult(intent, RequestCodes.ACTIVITY_ID_MEDIA_VIEWER);
            }
        });
    }

    @Override
    protected void makePause(int source) {
        logger.debug("makePause");
        if (this.imageContainer != null && this.imageDrawable != null) {
            if (imageDrawable instanceof Animatable) {
                if (((Animatable) imageDrawable).isRunning()) {
                    ((Animatable) this.imageDrawable).stop();
                }
            }
        }
    }

    @Override
    protected void makeResume(int source) {
        logger.debug("makeResume: {}", getMessageModel().getId());
        if (this.imageContainer != null && this.imageDrawable != null) {
            if (imageDrawable instanceof Animatable) {
                if (!((Animatable) imageDrawable).isRunning()) {
                    ((Animatable) this.imageDrawable).start();
                }
            }
        }
    }

    @Override
    public void removeListeners() {
        super.removeListeners();
        logger.debug("removeListeners");

        // release animated image players if item comes out of view
        if (this.imageDrawable != null) {
            if (imageDrawable instanceof Animatable) {
                if (((Animatable) imageDrawable).isRunning()) {
                    ((Animatable) this.imageDrawable).stop();
                }
            }
            this.imageDrawable = null;
        }
    }
}
