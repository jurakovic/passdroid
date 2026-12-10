package com.kodholken.passdroid;

import java.util.List;

import android.app.PendingIntent;
import android.app.assist.AssistStructure;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.CancellationSignal;
import android.service.autofill.AutofillService;
import android.service.autofill.Dataset;
import android.service.autofill.FillCallback;
import android.service.autofill.FillContext;
import android.service.autofill.FillRequest;
import android.service.autofill.FillResponse;
import android.service.autofill.SaveCallback;
import android.service.autofill.SaveRequest;
import android.view.autofill.AutofillId;
import android.widget.RemoteViews;

import androidx.annotation.RequiresApi;

/**
 * Offers to fill the login fields of other apps and browsers, once the user
 * has chosen Passdroid++ as the autofill service in Android's settings.
 *
 * The service never holds the key and never answers with data. Each request
 * with login fields gets one suggestion, "Fill with Passdroid++", which
 * needs authentication and has no values. Tapping it starts
 * AutofillActivity in the other app's task, which unlocks if needed and lets
 * the user pick an entry in AutofillPickerActivity. Only the picked entry is
 * decrypted and returned to the system, which fills it. Nothing about the
 * entries leaves the app before that.
 *
 * Every app's login form reaches this code while the service is selected,
 * so it must not throw or log anything about the request, and it uses no
 * key. No response asks to save: the service never writes on another app's
 * request.
 */
@RequiresApi(Build.VERSION_CODES.O)
public class PassdroidAutofillService extends AutofillService {
    @Override
    public void onFillRequest(FillRequest request, CancellationSignal cancellationSignal,
                              FillCallback callback) {
        FillResponse response;
        try {
            response = createResponse(request);
        } catch (RuntimeException ex) {
            // A form the code doesn't expect gets no suggestion. Nothing is
            // logged: Utils.debug() logs in release builds too.
            response = null;
        }
        callback.onSuccess(response);
    }

    @Override
    public void onSaveRequest(SaveRequest request, SaveCallback callback) {
        // Not called, since no response asks to save
        callback.onFailure(null);
    }

    private FillResponse createResponse(FillRequest request) {
        List<FillContext> contexts = request.getFillContexts();
        if (contexts == null || contexts.isEmpty()) {
            return null;
        }
        AssistStructure structure = contexts.get(contexts.size() - 1).getStructure();

        // The system checks the activity against the app that asks, so an
        // app can't pose as another, e.g. as a browser
        ComponentName activity = structure.getActivityComponent();
        if (activity == null || activity.getPackageName().equals(getPackageName())) {
            return null;
        }
        String packageName = activity.getPackageName();

        FieldClassifier.LoginFields login =
                FieldClassifier.classify(AutofillStructure.read(structure));
        if (login == null) {
            return null;
        }

        // The web domain is only trusted from a browser that is checked by
        // its signing certificate. Any other app can claim any domain.
        boolean trusted = login.webDomain != null &&
                          TrustedBrowsers.isTrusted(getPackageManager(), packageName);

        // Everything the screens need is in the intent, so the system
        // doesn't have to fill anything in, and it can stay immutable
        Intent intent = new Intent(this, AutofillActivity.class);
        intent.putExtra(AutofillPickerActivity.EXTRA_LOGIN_ID, (AutofillId) login.usernameId);
        intent.putExtra(AutofillPickerActivity.EXTRA_PASSWORD_ID, (AutofillId) login.passwordId);
        intent.putExtra(AutofillPickerActivity.EXTRA_EMAIL, login.email);
        intent.putExtra(AutofillPickerActivity.EXTRA_PACKAGE, packageName);
        intent.putExtra(AutofillPickerActivity.EXTRA_WEB_DOMAIN, login.webDomain);
        intent.putExtra(AutofillPickerActivity.EXTRA_TRUSTED, trusted);
        PendingIntent pending = PendingIntent.getActivity(this, request.getId(), intent,
                PendingIntent.FLAG_CANCEL_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Dataset.Builder dataset = new Dataset.Builder(createPresentation(this));
        if (login.usernameId != null) {
            dataset.setValue((AutofillId) login.usernameId, null);
        }
        if (login.passwordId != null) {
            dataset.setValue((AutofillId) login.passwordId, null);
        }
        dataset.setAuthentication(pending.getIntentSender());

        return new FillResponse.Builder().addDataset(dataset.build()).build();
    }

    /**
     * The suggestion in the system's dropdown: the app icon and "Fill with
     * Passdroid++".
     */
    static RemoteViews createPresentation(Context context) {
        return new RemoteViews(context.getPackageName(), R.layout.autofill_item);
    }
}
