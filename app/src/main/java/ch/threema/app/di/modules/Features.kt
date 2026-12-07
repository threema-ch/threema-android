package ch.threema.app.di.modules

import ch.threema.app.activities.directory.directoryFeatureModule
import ch.threema.app.activities.referral.referralFeatureModule
import ch.threema.app.activities.starred.starredFeatureModule
import ch.threema.app.androidcontactsync.androidContactFeatureModule
import ch.threema.app.applock.appLockFeatureModule
import ch.threema.app.applogo.appLogoFeatureModule
import ch.threema.app.apptaskexecutor.appTaskExecutorFeatureModule
import ch.threema.app.archive.archiveFeatureModule
import ch.threema.app.availabilitystatus.availabilityStatusFeatureModule
import ch.threema.app.backupcenter.backupCenterFeatureModule
import ch.threema.app.backuprestore.backupRestoreFeatureModule
import ch.threema.app.backuprestore.libthreema.backupFeatureModule
import ch.threema.app.camera.cameraFeatureModule
import ch.threema.app.compose.edithistory.editHistoryFeatureModule
import ch.threema.app.contactdetails.contactDetailsFeatureModule
import ch.threema.app.conversation.conversationFeatureModule
import ch.threema.app.conversations.conversationsFeatureModule
import ch.threema.app.dev.devFeatureModule
import ch.threema.app.dialogs.loadingtimeout.LoadingWithTimeoutDialogViewModel
import ch.threema.app.drafts.draftsFeatureModule
import ch.threema.app.emojireactions.emojiReactionsFeatureModule
import ch.threema.app.errorreporting.errorReportingModule
import ch.threema.app.files.filesFeatureModule
import ch.threema.app.fragments.composemessage.composeMessageFeatureModule
import ch.threema.app.globalsearch.globalSearchFeatureModule
import ch.threema.app.home.homeFeatureModule
import ch.threema.app.identitylinks.identityLinkFeatureModule
import ch.threema.app.location.locationFeatureModule
import ch.threema.app.logging.loggingFeatureModule
import ch.threema.app.mediaattacher.mediaAttacherFeatureModule
import ch.threema.app.mediagallery.mediaGalleryFeatureModule
import ch.threema.app.messagedetails.messageDetailsFeatureModule
import ch.threema.app.multidevice.multiDeviceFeatureModule
import ch.threema.app.notifications.notificationModule
import ch.threema.app.passphrase.passphraseFeatureModule
import ch.threema.app.pinlock.pinLockFeatureModule
import ch.threema.app.poll.pollFeatureModule
import ch.threema.app.preference.preferenceFeatureModule
import ch.threema.app.problemsolving.problemSolvingFeatureModule
import ch.threema.app.profilepicture.profilePictureFeatureModule
import ch.threema.app.qrcodes.qrCodesFeatureModule
import ch.threema.app.reset.resetFeatureModule
import ch.threema.app.restrictions.appRestrictionsFeatureModule
import ch.threema.app.servermessage.serverMessageFeatureModule
import ch.threema.app.services.servicesFeatureModule
import ch.threema.app.setupwizard.setupWizardFeatureModule
import ch.threema.app.shortcuts.shortcutsFeatureModule
import ch.threema.app.spamreporting.spamReportingFeatureModule
import ch.threema.app.startup.startupFeatureModule
import ch.threema.app.storagemanagement.storageManagementFeatureModule
import ch.threema.app.support.supportFeatureModule
import ch.threema.app.tasks.tasksFeatureModule
import ch.threema.app.threemasafe.threemaSafeFeatureModule
import ch.threema.app.troubleshooting.troubleShootingFeatureModule
import ch.threema.app.typingindicator.typingIndicatorFeatureModule
import ch.threema.app.ui.AvatarEditViewModel
import ch.threema.app.ui.GroupDetailViewModel
import ch.threema.app.voicemessage.voiceMessageFeatureModule
import ch.threema.app.voip.voipFeatureModule
import ch.threema.app.webclient.webclientFeatureModule
import ch.threema.app.webviews.webViewsFeatureModule
import ch.threema.app.widget.widgetFeatureModule
import ch.threema.app.workers.workersFeatureModule
import ch.threema.localcrypto.localCryptoFeatureModule
import org.koin.core.module.dsl.viewModel
import org.koin.dsl.module
import org.koin.plugin.module.dsl.viewModel

/**
 * Provides feature specific components, such as view models and use cases.
 */
val featuresModule = module {
    includes(
        androidContactFeatureModule,
        appLockFeatureModule,
        appLogoFeatureModule,
        appRestrictionsFeatureModule,
        appTaskExecutorFeatureModule,
        archiveFeatureModule,
        availabilityStatusFeatureModule,
        backupCenterFeatureModule,
        backupFeatureModule,
        backupRestoreFeatureModule,
        conversationsFeatureModule,
        conversationFeatureModule,
        cameraFeatureModule,
        composeMessageFeatureModule,
        contactDetailsFeatureModule,
        devFeatureModule,
        directoryFeatureModule,
        draftsFeatureModule,
        editHistoryFeatureModule,
        emojiReactionsFeatureModule,
        errorReportingModule,
        filesFeatureModule,
        globalSearchFeatureModule,
        homeFeatureModule,
        identityLinkFeatureModule,
        loggingFeatureModule,
        localCryptoFeatureModule,
        locationFeatureModule,
        mediaAttacherFeatureModule,
        mediaGalleryFeatureModule,
        messageDetailsFeatureModule,
        multiDeviceFeatureModule,
        notificationModule,
        passphraseFeatureModule,
        pinLockFeatureModule,
        pollFeatureModule,
        preferenceFeatureModule,
        problemSolvingFeatureModule,
        profilePictureFeatureModule,
        qrCodesFeatureModule,
        referralFeatureModule,
        resetFeatureModule,
        serverMessageFeatureModule,
        servicesFeatureModule,
        setupWizardFeatureModule,
        shortcutsFeatureModule,
        spamReportingFeatureModule,
        starredFeatureModule,
        startupFeatureModule,
        storageManagementFeatureModule,
        supportFeatureModule,
        tasksFeatureModule,
        threemaSafeFeatureModule,
        troubleShootingFeatureModule,
        typingIndicatorFeatureModule,
        voiceMessageFeatureModule,
        voipFeatureModule,
        webclientFeatureModule,
        webViewsFeatureModule,
        widgetFeatureModule,
        workersFeatureModule,
    )

    // Everything below this line is placed here temporarily, as there's no associated feature package yet. It should be moved into one eventually.
    viewModel<AvatarEditViewModel> { AvatarEditViewModel(get()) }
    viewModel<GroupDetailViewModel>()
    viewModel<LoadingWithTimeoutDialogViewModel>()
}
