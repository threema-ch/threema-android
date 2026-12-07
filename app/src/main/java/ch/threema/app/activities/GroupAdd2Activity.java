package ch.threema.app.activities;

import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import org.koin.java.KoinJavaComponent;
import org.slf4j.Logger;

import java.util.Set;

import androidx.annotation.AnyThread;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.StringRes;
import androidx.appcompat.app.ActionBar;
import androidx.compose.ui.platform.ComposeView;
import ch.threema.app.R;
import ch.threema.app.compose.common.interop.ComposeJavaBridge;
import ch.threema.app.di.JavaDependencyContainer;
import ch.threema.app.groupflows.GroupFlowResult;
import ch.threema.app.groupflows.GroupCreateProperties;
import ch.threema.app.dialogs.ContactEditDialog;
import ch.threema.app.profilepicture.CheckedProfilePicture;
import ch.threema.app.utils.IntentDataUtil;
import ch.threema.app.utils.RuntimeUtil;
import ch.threema.base.utils.CoroutinesExtensionKt;

import static ch.threema.base.utils.LoggingKt.getThreemaLogger;

import ch.threema.data.datatypes.GroupConversationId;
import ch.threema.data.models.GroupModel;
import kotlin.Unit;
import kotlinx.coroutines.Deferred;

import static ch.threema.app.utils.ActiveScreenLoggerKt.logScreenVisibility;
import static ch.threema.app.groupflows.GroupFlowResultKt.GROUP_FLOWS_LOADING_DIALOG_TIMEOUT_SECONDS;

public class GroupAdd2Activity extends GroupEditActivity implements ContactEditDialog.ContactEditDialogClickListener {
    private static final Logger logger = getThreemaLogger("GroupAdd2Activity");
    {
        logScreenVisibility(this, logger);
    }

    private static final String BUNDLE_GROUP_IDENTITIES = "grId";

    @NonNull
    private final JavaDependencyContainer dependencies = KoinJavaComponent.get(JavaDependencyContainer.class);

    private String[] groupIdentities;

    @Override
    protected void initActivity(@Nullable Bundle savedInstanceState) {
        setContentView(R.layout.activity_group_add2);

        final ActionBar actionBar = getSupportActionBar();
        if (actionBar != null) {
            actionBar.setTitle("");
        }

        if (getIntent() != null) {
            this.groupIdentities = IntentDataUtil.getContactIdentities(getIntent());
        }

        if (savedInstanceState == null) {
            launchGroupSetNameAndAvatarDialog();
        } else {
            groupIdentities = savedInstanceState.getStringArray(BUNDLE_GROUP_IDENTITIES);
        }
    }

    private void createGroup(
        @NonNull final String groupName,
        @NonNull final Set<String> groupIdentities,
        @Nullable final Uri avatarUri
    ) {
        final @NonNull ComposeView composeDialogView = findViewById(R.id.loading_dialog_container);
        composeDialogView.setVisibility(View.VISIBLE);
        ComposeJavaBridge.setLoadingWithTimeoutDialog(
            composeDialogView,
            R.string.creating_group,
            GROUP_FLOWS_LOADING_DIALOG_TIMEOUT_SECONDS,
            this::onLoadingDialogDismissRequest,
            true
        );

        Deferred<GroupFlowResult> createGroupFlowResultDeferred = dependencies.getGroupFlowDispatcher().runCreateGroupFlow(
            dependencies.getAppRestrictions(),
            new GroupCreateProperties(
                groupName,
                CheckedProfilePicture.getOrConvertFromUri(this, avatarUri),
                groupIdentities
            )
        );

        CoroutinesExtensionKt.onCompleted(
            createGroupFlowResultDeferred,
            exception -> {
                logger.error("The create-group-flow failed exceptionally", exception);
                onGroupCreationFailed(
                    GroupFlowResult.Failure.Other.INSTANCE,
                    composeDialogView
                );
                return Unit.INSTANCE;
            },
            groupFlowResult -> {
                if (groupFlowResult instanceof GroupFlowResult.Success) {
                    onGroupCreatedSuccessfully(((GroupFlowResult.Success) groupFlowResult).getGroupModel());
                } else if (groupFlowResult instanceof GroupFlowResult.Failure) {
                    onGroupCreationFailed(
                        (GroupFlowResult.Failure) groupFlowResult,
                        composeDialogView
                    );
                }
                return Unit.INSTANCE;
            }
        );
    }

    private Unit onLoadingDialogDismissRequest() {
        setResult(RESULT_CANCELED);
        finish();
        return Unit.INSTANCE;
    }

    @AnyThread
    private void onGroupCreatedSuccessfully(@NonNull GroupModel newModel) {
        RuntimeUtil.runOnUiThread(() -> {
            final Intent intent = ComposeMessageActivity.createIntent(
                this,
                new GroupConversationId(newModel.getDatabaseId())
            );
            setResult(RESULT_OK);
            startActivity(intent);
            finish();
        });
    }

    @AnyThread
    private void onGroupCreationFailed(
        @NonNull GroupFlowResult.Failure createGroupFlowResultFailure,
        @NonNull ComposeView composeDialogView
    ) {
        RuntimeUtil.runOnUiThread(() -> {
            ComposeJavaBridge.setLoadingWithTimeoutDialog(
                composeDialogView,
                R.string.creating_group,
                GROUP_FLOWS_LOADING_DIALOG_TIMEOUT_SECONDS,
                this::onLoadingDialogDismissRequest,
                false
            );
            final @StringRes int errorMessageRes;
            if (createGroupFlowResultFailure instanceof GroupFlowResult.Failure.Network) {
                errorMessageRes = R.string.error_creating_group_network;
            } else {
                errorMessageRes = R.string.error_creating_group_internal;
            }
            new MaterialAlertDialogBuilder(GroupAdd2Activity.this)
                .setTitle(R.string.error)
                .setMessage(errorMessageRes)
                .setPositiveButton(R.string.ok, null)
                .setOnDismissListener((dialog) -> {
                    setResult(RESULT_CANCELED);
                    finish();
                })
                .show();
        });
    }

    @Override
    public void onYes(String tag, String text1, String text2, @Nullable Uri avatarUri) {
        String groupName = text1 != null ? text1 : "";
        createGroup(groupName, Set.of(this.groupIdentities), avatarUri);
    }

    @Override
    public void onNo(String tag) {
        finish();
    }

    @Override
    protected void onSaveInstanceState(@NonNull Bundle outState) {
        outState.putSerializable(BUNDLE_GROUP_IDENTITIES, groupIdentities);
        super.onSaveInstanceState(outState);
    }
}
