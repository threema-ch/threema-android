package ch.threema.app.activities;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.res.Configuration;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.provider.Settings;
import android.text.format.DateUtils;
import android.view.Gravity;
import android.widget.Toast;

import androidx.activity.result.contract.ActivityResultContract;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.StringRes;

import org.slf4j.Logger;

import ch.threema.android.DeviceInfo;
import ch.threema.app.BuildConfig;
import ch.threema.app.R;
import ch.threema.app.dialogs.GenericAlertDialog;
import ch.threema.app.utils.ConfigUtils;

import static ch.threema.android.PermissionExtensionsKt.checkPermissionInManifest;
import static ch.threema.base.utils.LoggingKt.getThreemaLogger;

import static ch.threema.app.utils.PowermanagerUtil.isIgnoringBatteryOptimizations;
import static ch.threema.app.utils.ActiveScreenLoggerKt.logScreenVisibility;

import java.lang.reflect.Method;

/**
 * Guides user through the process of disabling battery optimization energy saving option.
 * <p>
 * If the app has the REQUEST_IGNORE_BATTERY_OPTIMIZATIONS permission, then the
 * ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS intent is used instead.
 */
public class DisableBatteryOptimizationsActivity extends ThreemaActivity implements GenericAlertDialog.DialogClickListener {
    private static final Logger logger = getThreemaLogger("DisableBatteryOptimizationsActivity");
    {
        logScreenVisibility(this, logger);
    }

    private static final int REQUEST_ID_DISABLE_BATTERY_OPTIMIZATIONS = 441;
    private static final int REQUEST_CODE_IGNORE_BATTERY_OPTIMIZATIONS = 778;
    private static final String DIALOG_TAG_DISABLE_BATTERY_OPTIMIZATIONS = "des";
    private static final String DIALOG_TAG_MIUI_WARNING = "miui";

    /**
     * The name of the affected system (e.g. "Threema Web").
     */
    public static final String EXTRA_NAME = "name";

    /**
     * Set this to a string resource ID in order to override the "continue anyways" text.
     */
    public static final String EXTRA_CANCEL_LABEL = "cancel";

    /**
     * Set this to true to disable the rationale dialog before guiding the user through the disable process
     */
    public static final String EXTRA_DISABLE_RATIONALE = "disable_rationale";


    private String name;
    @StringRes
    private int cancelLabel;
    private boolean disableRationale;
    private int actionBarSize = 0;
    private Handler dropDownHandler, listSelectHandler;

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (isFinishing()) {
            return;
        }

        if (isIgnoringBatteryOptimizations(this)) {
            setResult(RESULT_OK);
            finish();
            return;
        }

        Intent intent = getIntent();

        if (hasMIUIBatteryOptimizations()) {
            String bodyText = getString(R.string.miui_battery_optimization, getString(R.string.app_name));
            GenericAlertDialog.newInstance(R.string.battery_optimizations_title, bodyText, R.string.ok, 0).show(getSupportFragmentManager(), DIALOG_TAG_MIUI_WARNING);
            return;
        }

        // Get extras
        this.name = intent.getStringExtra(EXTRA_NAME);
        this.cancelLabel = intent.getIntExtra(EXTRA_CANCEL_LABEL, R.string.continue_anyway);
        this.disableRationale = intent.getBooleanExtra(EXTRA_DISABLE_RATIONALE, false);

        // Determine action bar size
        this.actionBarSize = ConfigUtils.getActionBarSize(this);

        if (this.disableRationale) {
            launchDisableFlow();
        } else {
            showRationaleDialog();
        }
    }

    private static boolean hasMIUIBatteryOptimizations() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || !DeviceInfo.isXiaomiDevice()) {
            return false;
        }
        try {
            Class<?> c = Class.forName("android.os.SystemProperties");
            Method get = c.getMethod("get", String.class);
            String version = (String) get.invoke(c, "ro.miui.ui.version.name");

            if (version != null) {
                return version.startsWith("V11") ||
                    version.startsWith("V12") ||
                    version.startsWith("V13") ||
                    version.startsWith("V14");
            }
        } catch (Exception ignored) {
        }
        return false;
    }

    @Override
    public void onConfigurationChanged(@NonNull Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
    }

    private void showRationaleDialog() {
        GenericAlertDialog dialog = GenericAlertDialog.newInstance(
            R.string.battery_optimizations_title,
            // TODO(ANDR-5311): This use of the "name" placeholder results in questionable grammar. A more suitable string should be used
            String.format(getString(R.string.battery_optimizations_explain), name, getString(R.string.app_name)),
            R.string.disable,
            cancelLabel
        );
        dialog.show(getSupportFragmentManager(), DIALOG_TAG_DISABLE_BATTERY_OPTIMIZATIONS);
    }

    @Override
    public void onYes(@Nullable String tag, @Nullable Object data) {
        if (tag == null) {
            return;
        }
        switch (tag) {
            case DIALOG_TAG_DISABLE_BATTERY_OPTIMIZATIONS:
                launchDisableFlow();
                break;
            case DIALOG_TAG_MIUI_WARNING:
                setResult(RESULT_CANCELED);
                finish();
                break;
        }
    }

    private void launchDisableFlow() {
        // If the REQUEST_IGNORE_BATTERY_OPTIMIZATIONS permission is granted (versions that
        // aren't distributed through Google Play), then a permission can be requested directly.
        if (checkPermissionInManifest(this, getPackageName(), "android.permission.REQUEST_IGNORE_BATTERY_OPTIMIZATIONS")) {
            final Uri appUri = Uri.parse("package:" + BuildConfig.APPLICATION_ID);
            final Intent newIntent = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, appUri);
            try {
                startActivityForResult(newIntent, REQUEST_ID_DISABLE_BATTERY_OPTIMIZATIONS);
            } catch (Exception e) {
                // Some Samsung devices don't bother implementing this API
                logger.error("Could not request battery optimization exemption", e);
                setResult(RESULT_OK);
                finish();
            }

            // Otherwise we need to guide the user through the battery optimization settings.
        } else {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                Intent intent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
                intent.setData(Uri.parse("package:" + getPackageName()));
                startActivityForResult(intent, REQUEST_ID_DISABLE_BATTERY_OPTIMIZATIONS);
            } else {
                final Intent intent = new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS);
                // Samsung Galaxy S5 with API 23 does not know this intent
                if (intent.resolveActivity(getPackageManager()) != null) {
                    startActivityForResult(intent, REQUEST_CODE_IGNORE_BATTERY_OPTIMIZATIONS);

                    dropDownHandler = new Handler();
                    dropDownHandler.postDelayed(new Runnable() {
                        @Override
                        public void run() {
                            Toast toast = Toast.makeText(getApplicationContext(), R.string.battery_optimizations_disable_guide, Toast.LENGTH_LONG);
                            toast.setGravity(Gravity.TOP | Gravity.LEFT, 0, actionBarSize * 2);
                            toast.show();
                        }
                    }, 2 * DateUtils.SECOND_IN_MILLIS);

                    listSelectHandler = new Handler();
                    listSelectHandler.postDelayed(new Runnable() {
                        @Override
                        public void run() {
                            Toast ctdToast = Toast.makeText(getApplicationContext(), String.format(getString(R.string.battery_optimizations_disable_guide_ctd), getString(R.string.app_name)), Toast.LENGTH_LONG);
                            ctdToast.setGravity(Gravity.CENTER, 0, 0);
                            ctdToast.show();
                        }
                    }, 8 * DateUtils.SECOND_IN_MILLIS);
                }
            }
        }
    }

    @Override
    public void onNo(@Nullable String tag, @Nullable Object data) {
        if (tag != null && tag.equals(DIALOG_TAG_DISABLE_BATTERY_OPTIMIZATIONS)) {
            // The user wants to continue without disabling battery optimizations
            setResult(RESULT_OK);
            finish();
        }
    }

    @Override
    public void onDialogCanceled(@Nullable String tag, @Nullable Object data) {
        setResult(RESULT_CANCELED);
        finish();
    }

    private void removeHandlers() {
        if (dropDownHandler != null) {
            dropDownHandler.removeCallbacksAndMessages(null);
        }
        if (listSelectHandler != null) {
            listSelectHandler.removeCallbacksAndMessages(null);
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);

        switch (requestCode) {
            case REQUEST_ID_DISABLE_BATTERY_OPTIMIZATIONS:
                // back from system dialog
                if (isIgnoringBatteryOptimizations(this)) {
                    setResult(RESULT_OK);
                } else {
                    setResult(RESULT_CANCELED);
                }
                finish();
                break;
            case REQUEST_CODE_IGNORE_BATTERY_OPTIMIZATIONS:
                // backup from overlay hack
                removeHandlers();
                if (isIgnoringBatteryOptimizations(this) || disableRationale) {
                    setResult(RESULT_OK);
                    finish();
                } else {
                    showRationaleDialog();
                }
                break;
            default:
                break;
        }
    }

    @Override
    public void finish() {
        // used to avoid flickering of status and navigation bar when activity is closed
        super.finish();
        overridePendingTransition(0, 0);
    }

    @NonNull
    private static Intent createIntent(@NonNull Context context, @NonNull String name) {
        Intent intent = new Intent(context, DisableBatteryOptimizationsActivity.class);
        intent.putExtra(EXTRA_NAME, name);
        return intent;
    }

    public static class Contract extends ActivityResultContract<String, Boolean> {

        @NonNull
        @Override
        public Intent createIntent(@NonNull Context context, String name) {
            return DisableBatteryOptimizationsActivity.createIntent(context, name);
        }

        @Override
        public Boolean parseResult(int resultCode, @Nullable Intent intent) {
            return resultCode == Activity.RESULT_OK;
        }
    }
}
