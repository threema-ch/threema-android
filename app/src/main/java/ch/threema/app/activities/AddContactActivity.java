package ch.threema.app.activities;

import android.Manifest;
import android.annotation.SuppressLint;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.Window;
import android.widget.Toast;

import org.koin.java.KoinJavaComponent;
import org.slf4j.Logger;

import java.time.Instant;

import androidx.activity.result.ActivityResultLauncher;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.StringRes;
import androidx.fragment.app.DialogFragment;

import ch.threema.android.permissions.CameraPermissionContract;
import ch.threema.app.AppConstants;
import ch.threema.app.BuildConfig;
import ch.threema.app.BuildFlavor;
import ch.threema.app.R;
import ch.threema.app.asynctasks.AddContactRestrictionPolicy;
import ch.threema.app.asynctasks.AlreadyVerified;
import ch.threema.app.asynctasks.BasicAddOrUpdateContactBackgroundTask;
import ch.threema.app.asynctasks.ContactResult;
import ch.threema.app.asynctasks.ContactCreated;
import ch.threema.app.asynctasks.ContactExists;
import ch.threema.app.asynctasks.ContactModified;
import ch.threema.app.asynctasks.Failed;
import ch.threema.app.asynctasks.PolicyViolation;
import ch.threema.app.camera.QRScannerActivity;
import ch.threema.app.contactdetails.ContactDetailActivity;
import ch.threema.app.di.JavaDependencyContainer;
import ch.threema.app.dialogs.GenericAlertDialog;
import ch.threema.app.dialogs.GenericProgressDialog;
import ch.threema.app.dialogs.NewContactDialog;
import ch.threema.app.utils.ConfigUtils;
import ch.threema.app.utils.DialogUtil;
import ch.threema.app.utils.IntentDataUtil;
import ch.threema.app.utils.executor.BackgroundExecutor;
import ch.threema.app.qrcodes.ContactUrlResult;
import ch.threema.app.qrcodes.ContactUrlUtil;
import ch.threema.app.webclient.activities.SessionsActivity;
import ch.threema.app.webclient.services.WebSessionQRCodeParser;
import ch.threema.app.webclient.services.WebSessionQRCodeParserImpl;

import static ch.threema.base.utils.LoggingKt.getThreemaLogger;

import ch.threema.common.Base64;
import ch.threema.data.datatypes.ContactCreateReason;
import ch.threema.domain.models.AcquaintanceLevel;
import kotlin.Unit;

import static ch.threema.app.startup.AppStartupUtilKt.finishAndRestartLaterIfNotReady;
import static ch.threema.app.utils.ActiveScreenLoggerKt.logScreenVisibility;
import static ch.threema.domain.protocol.csp.ProtocolDefines.IDENTITY_LEN;

public class AddContactActivity extends ThreemaActivity implements GenericAlertDialog.DialogClickListener, NewContactDialog.NewContactDialogClickListener {
    private static final String DIALOG_TAG_ADD_PROGRESS = "ap";
    private static final String DIALOG_TAG_ADD_ERROR = "ae";
    private static final String DIALOG_TAG_ADD_BY_ID = "abi";

    public static final String EXTRA_ADD_BY_ID = "add_by_id";
    public static final String EXTRA_ADD_BY_QR = "add_by_qr";
    public static final String EXTRA_QR_RESULT = "qr_result";

    private static final Logger logger = getThreemaLogger("AddContactActivity");
    {
        logScreenVisibility(this, logger);
    }

    @NonNull
    private final JavaDependencyContainer dependencies = KoinJavaComponent.get(JavaDependencyContainer.class);

    private final BackgroundExecutor backgroundExecutor = new BackgroundExecutor();

    private final ActivityResultLauncher<String> scanQrCodeLauncher = registerForActivityResult(new QRScannerActivity.Contract(), scannedContent -> {
        if (scannedContent != null) {
            handleScannedQrCode(scannedContent);
        }
    });
    private final ActivityResultLauncher<Unit> cameraPermissionLauncher = registerForActivityResult(new CameraPermissionContract(), isGranted -> {
        if (isGranted) {
            scanQrCodeLauncher.launch(getString(R.string.qr_scanner_id_hint));
        } else if (!shouldShowRequestPermissionRationale(Manifest.permission.CAMERA)) {
            // TODO(ANDR-5211): Use rationale as intended
            ConfigUtils.showPermissionRationale(
                this,
                getWindow().getDecorView().findViewById(android.R.id.content),
                R.string.permission_camera_qr_required
            );
        }
    });

    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (isFinishing()) {
            return;
        }
        if (!dependencies.getIdentityProvider().hasIdentity()) {
            finish();
            return;
        }
        if (finishAndRestartLaterIfNotReady(this)) {
            return;
        }

        supportRequestWindowFeature(Window.FEATURE_NO_TITLE);

        onNewIntent(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (intent != null) {
            String action = intent.getAction();

            if (action != null) {
                if (action.equals(Intent.ACTION_VIEW)) {
                    Uri dataUri = intent.getData();

                    if (dataUri != null) {
                        String scheme = dataUri.getScheme();
                        String host = dataUri.getHost();

                        if (scheme != null && host != null) {
                            if (
                                (BuildConfig.uriScheme.equals(scheme) && "add".equals(host))
                                    ||
                                    ("https".equals(scheme) && BuildConfig.actionUrl.equals(host) && "/add".equals(dataUri.getPath()))
                            ) {

                                String id = dataUri.getQueryParameter("id");

                                if (id != null) {
                                    addContactByIdentity(id);
                                }
                            }
                        }
                    }
                }
            }
            if (intent.getStringExtra(EXTRA_QR_RESULT) != null) {
                parseQrResult(intent.getStringExtra(EXTRA_QR_RESULT));
            }

            if (intent.getBooleanExtra(EXTRA_ADD_BY_QR, false)) {
                cameraPermissionLauncher.launch(Unit.INSTANCE);
            }

            if (intent.getBooleanExtra(EXTRA_ADD_BY_ID, false)) {
                requestID();
            }
        }
    }

    private void parseQrResult(String payload) {
        // first: try to parse as contact result (contact scan)
        ContactUrlUtil contactUrlUtil = KoinJavaComponent.get(ContactUrlUtil.class);
        ContactUrlResult contactQRCode = contactUrlUtil.parse(payload);

        if (contactQRCode != null) {
            addContactByQRResult(contactQRCode);
            return;
        }

        // second: try uri scheme
        String scannedIdentity = null;
        Uri uri = Uri.parse(payload);
        if (uri != null) {
            String scheme = uri.getScheme();
            if (BuildConfig.uriScheme.equals(scheme) && "add".equals(uri.getAuthority())) {
                scannedIdentity = uri.getQueryParameter("id");
            } else if ("https".equals(scheme) && BuildConfig.contactActionUrl.equals(uri.getHost())) {
                scannedIdentity = uri.getLastPathSegment();
            }

            if (scannedIdentity != null && scannedIdentity.length() == IDENTITY_LEN) {
                addContactByIdentity(scannedIdentity);
            }
        }
    }

    private void addContactByIdentity(final String identity) {
        if (identity == null) {
            logger.error("Identity is null");
            finish();
            return;
        }

        addContactByIdentity(identity, null);
    }

    /**
     * start a web client session (payload must be validated before
     * the method is called)
     * <p>
     * fix #ANDR-570
     *
     * @param payload a valid payload
     */
    private void startWebClientByQRResult(final byte[] payload) {
        if (payload != null) {
            // start web client session screen with payload data and finish my screen
            Intent webClientIntent = SessionsActivity.createIntent(this);
            IntentDataUtil.append(payload, webClientIntent);
            this.finish();
            startActivity(webClientIntent);
        }
    }

    @SuppressLint("StaticFieldLeak")
    private void addContactByQRResult(@NonNull final ContactUrlResult contactUrlResult) {
        logger.info("Adding contact from QR code");
        if (contactUrlResult.isExpired(Instant.now())) {
            GenericAlertDialog.newInstance(R.string.title_adduser, getString(R.string.expired_barcode), R.string.ok, 0).show(getSupportFragmentManager(), "ex");
            return;
        }

        addContactByIdentity(contactUrlResult.getIdentity(), contactUrlResult.getPublicKey());
    }

    private void addContactByIdentity(@NonNull String identity, @Nullable byte[] publicKey) {
        if (dependencies.getLockAppService().isLocked()) {
            finish();
            return;
        }

        backgroundExecutor.execute(
            new BasicAddOrUpdateContactBackgroundTask(
                identity,
                AcquaintanceLevel.DIRECT,
                dependencies.getValidContactsLookupSteps(),
                dependencies.getContactModelRepository(),
                AddContactRestrictionPolicy.CHECK,
                dependencies.getAppRestrictions(),
                ContactCreateReason.USER,
                publicKey
            ) {
                @Override
                public void onBefore() {
                    GenericProgressDialog.newInstance(R.string.creating_contact, R.string.please_wait).show(getSupportFragmentManager(), DIALOG_TAG_ADD_PROGRESS);
                }

                @Override
                public void onFinished(@NonNull ContactResult result) {
                    if (isDestroyed()) {
                        return;
                    }

                    DialogUtil.dismissDialog(getSupportFragmentManager(), DIALOG_TAG_ADD_PROGRESS);

                    if (result instanceof ContactCreated) {
                        showContactAndFinish(identity, R.string.creating_contact_successful);
                    } else if (result instanceof ContactModified) {
                        if (((ContactModified) result).getAcquaintanceLevelChanged()) {
                            showContactAndFinish(identity, R.string.creating_contact_successful);
                        } else {
                            showContactAndFinish(identity, R.string.scan_successful);
                        }
                    } else if (result instanceof AlreadyVerified) {
                        showContactAndFinish(identity, R.string.scan_duplicate);
                    } else if (result instanceof ContactExists) {
                        showContactAndFinish(identity, R.string.identity_already_exists);
                    } else if (result instanceof PolicyViolation) {
                        Toast.makeText(AddContactActivity.this, R.string.disabled_by_policy_short, Toast.LENGTH_SHORT).show();
                        finish();
                    } else if (result instanceof Failed) {
                        GenericAlertDialog.newInstance(
                            BuildFlavor.IS_ON_PREM ? R.string.invalid_onprem_id_title : R.string.title_adduser,
                            ((Failed) result).message,
                            R.string.close,
                            0
                        ).show(getSupportFragmentManager(), DIALOG_TAG_ADD_ERROR);
                    }
                }
            }
        );
    }

    private void showContactDetail(String id) {
        Intent intent = new Intent(this, ContactDetailActivity.class);
        intent.putExtra(AppConstants.INTENT_DATA_CONTACT, id);
        this.startActivity(intent);
        finish();
    }

    private void showContactAndFinish(@NonNull String identity, @StringRes int stringRes) {
        Toast.makeText(this.getApplicationContext(), stringRes, Toast.LENGTH_SHORT).show();
        showContactDetail(identity);
        finish();
    }

    private void requestID() {
        DialogFragment dialogFragment = NewContactDialog.newInstance(
            R.string.menu_add_contact,
            R.string.enter_id_hint,
            R.string.ok,
            R.string.cancel);
        dialogFragment.show(getSupportFragmentManager(), DIALOG_TAG_ADD_BY_ID);
    }

    private void handleScannedQrCode(@NonNull String payload) {
        // first: try to parse as content result (contact scan)
        ContactUrlUtil contactUrlUtil = KoinJavaComponent.get(ContactUrlUtil.class);
        ContactUrlResult contactQRCode = contactUrlUtil.parse(payload);

        if (contactQRCode != null) {
            // ok, try to add contact
            if (contactQRCode.isExpired(Instant.now())) {
                GenericAlertDialog.newInstance(R.string.title_adduser, getString(R.string.expired_barcode), R.string.ok, 0).show(getSupportFragmentManager(), "ex");
            } else {
                addContactByQRResult(contactQRCode);
            }

            // return, qr code valid and exit method
            DialogUtil.dismissDialog(getSupportFragmentManager(), DIALOG_TAG_ADD_BY_ID);
            return;
        }

        // second: try uri scheme
        String scannedIdentity = null;
        Uri uri = Uri.parse(payload);
        if (uri != null) {
            String scheme = uri.getScheme();
            if (BuildConfig.uriScheme.equals(scheme) && "add".equals(uri.getAuthority())) {
                scannedIdentity = uri.getQueryParameter("id");
            } else if ("https".equals(scheme) && BuildConfig.contactActionUrl.equals(uri.getHost())) {
                scannedIdentity = uri.getLastPathSegment();
            }

            if (scannedIdentity != null && scannedIdentity.length() == IDENTITY_LEN) {
                addContactByIdentity(scannedIdentity);
                return;
            }
        }

        // third: try to parse as web client qr
        try {
            byte[] base64Payload = Base64.decode(payload);
            final WebSessionQRCodeParser webClientQRCodeParser = new WebSessionQRCodeParserImpl();
            webClientQRCodeParser.parse(base64Payload); // throws if QR is not valid
            // it was a valid web client qr code, exit method
            startWebClientByQRResult(base64Payload);
            return;
        } catch (IllegalArgumentException | WebSessionQRCodeParser.InvalidQrCodeException x) {
            // not a valid base64 or web client payload
            // ignore and continue
        }
        Toast.makeText(this, R.string.invalid_threema_qr_code, Toast.LENGTH_SHORT).show();
        finish();
    }

    @Override
    public void onYes(@Nullable String tag, @Nullable Object data) {
        finish();
    }

    @Override
    public void onNo(@Nullable String tag, @Nullable Object data) {
        finish();
    }

    @Override
    public void onContactEnter(String tag, String text) {
        if (text != null) {
            addContactByIdentity(text);
        }
    }

    @Override
    public void onCancel(String tag) {
        finish();
    }

    @Override
    public void onScanButtonClick(String tag) {
        logger.info("Scan button clicked");
        cameraPermissionLauncher.launch(Unit.INSTANCE);
    }
}
