package com.kodholken.passdroid;

import java.io.IOException;
import java.io.InputStream;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.DialogInterface;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Build;
import android.provider.MediaStore;
import android.view.View;
import android.widget.EditText;

/**
 * A button that reads a QR code, scanned with the camera or read from an
 * image such as a screenshot. On the add and edit screens it fills in the 2FA
 * secret from a setup QR code, and the system, email and username fields as
 * well if they are empty. With a listener, on the import from Google
 * Authenticator, it hands over the text of an export QR code instead, and
 * takes no other.
 *
 * The activity must pass its results to onActivityResult().
 */
public class QrScan {
    /** Gets the text of each export QR code that is read. */
    interface MigrationListener {
        /** @param text what GoogleAuthMigration.parse() accepts. */
        void onMigration(String text);
    }

    private static final int REQUEST_CAMERA = 0x51;
    private static final int REQUEST_IMAGE = 0x52;

    // Larger images are scaled down, e.g. photos. Screenshots are not.
    private static final int MAX_IMAGE_SIZE = 2500;

    private final Activity activity;
    // Null for setup QR codes
    private final MigrationListener listener;

    /** For setup QR codes, on a screen with the fields to fill in. */
    public QrScan(Activity activity, View button) {
        this(activity, button, null);
    }

    /** For export QR codes. */
    QrScan(Activity activity, View button, MigrationListener listener) {
        this.activity = activity;
        this.listener = listener;

        button.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                chooseSource();
            }
        });
    }

    /**
     * @param migration whether an export QR code is needed, not a setup one.
     * @return whether a QR code can be used.
     */
    static boolean isUsable(String text, boolean migration) {
        return migration ? GoogleAuthMigration.parse(text) != null :
                           Totp.getSecretToStore(text) != null;
    }

    /**
     * @param migration see isUsable().
     * @return message explaining why a QR code can not be used.
     */
    static int getInvalidMessage(String text, boolean migration) {
        if (migration) {
            return R.string.qr_not_migration;
        }

        if (text.regionMatches(true, 0, "otpauth-migration:", 0, 18)) {
            return R.string.qr_migration;
        }

        return R.string.qr_not_totp;
    }

    private void chooseSource() {
        CharSequence [] sources = {
            activity.getString(R.string.scan_with_camera),
            activity.getString(R.string.scan_from_image)
        };

        new AlertDialog.Builder(activity)
            .setTitle(R.string.scan_qr_code)
            .setItems(sources, new DialogInterface.OnClickListener() {
                @Override
                public void onClick(DialogInterface dialog, int which) {
                    if (which == 0) {
                        Intent intent = new Intent(activity, ScanActivity.class);
                        intent.putExtra(ScanActivity.EXTRA_MIGRATION, listener != null);
                        activity.startActivityForResult(intent, REQUEST_CAMERA);
                    } else {
                        pickImage();
                    }
                }
            })
            .show();
    }

    private void pickImage() {
        Intent intent;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent = new Intent(MediaStore.ACTION_PICK_IMAGES);
        } else {
            intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("image/*");
        }

        // The picker is another application so we give the user more time
        // than usual before being logged out.
        Session.getInstance().setExtendedTimeout(true);
        try {
            activity.startActivityForResult(intent, REQUEST_IMAGE);
        } catch (ActivityNotFoundException ex) {
            Session.getInstance().setExtendedTimeout(false);
            Utils.alertDialog(activity, activity.getString(R.string.failure),
                              activity.getString(R.string.no_image_picker));
        }
    }

    /**
     * @return true if the result was for a scan.
     */
    public boolean onActivityResult(int requestCode, int resultCode, Intent data) {
        if (requestCode != REQUEST_CAMERA && requestCode != REQUEST_IMAGE) {
            return false;
        }

        // This is called before onResume() so check for timeout here as well
        Session.clearTimeoutTimer(activity);
        if (!Session.getInstance().isLoggedIn()) {
            activity.finish();
            return true;
        }

        if (resultCode != Activity.RESULT_OK || data == null) {
            return true;
        }

        if (requestCode == REQUEST_CAMERA) {
            apply(data.getStringExtra(ScanActivity.EXTRA_TEXT));
        } else if (data.getData() != null) {
            readImage(data.getData());
        }

        return true;
    }

    /**
     * Look for a QR code in an image. Decoding a large image takes a moment
     * so it is done in the background.
     */
    private void readImage(final Uri uri) {
        final String [] text = new String[1];

        Utils.runWithProgress(activity, activity.getString(R.string.scan_reading_image),
                new Runnable() {
            @Override
            public void run() {
                text[0] = decodeImage(uri);
            }
        }, new Runnable() {
            @Override
            public void run() {
                if (text[0] == null) {
                    Utils.alertDialog(activity, activity.getString(R.string.failure),
                                      activity.getString(R.string.qr_not_found));
                } else {
                    apply(text[0]);
                }
            }
        });
    }

    private String decodeImage(Uri uri) {
        try {
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inJustDecodeBounds = true;
            decode(uri, options);

            options.inJustDecodeBounds = false;
            options.inSampleSize = 1;
            while (Math.max(options.outWidth, options.outHeight) /
                   options.inSampleSize > MAX_IMAGE_SIZE) {
                options.inSampleSize *= 2;
            }

            Bitmap bitmap = decode(uri, options);
            if (bitmap == null) {
                return null;
            }

            int width = bitmap.getWidth();
            int height = bitmap.getHeight();
            int [] pixels = new int[width * height];
            bitmap.getPixels(pixels, 0, width, 0, 0, width, height);
            bitmap.recycle();

            return QrDecoder.decodeArgb(pixels, width, height);
        } catch (IOException | RuntimeException | OutOfMemoryError ex) {
            ex.printStackTrace();
            return null;
        }
    }

    private Bitmap decode(Uri uri, BitmapFactory.Options options) throws IOException {
        InputStream input = activity.getContentResolver().openInputStream(uri);
        if (input == null) {
            throw new IOException("Unable to open " + uri);
        }

        try {
            return BitmapFactory.decodeStream(input, null, options);
        } finally {
            input.close();
        }
    }

    private void apply(String text) {
        boolean migration = listener != null;
        if (text == null || !isUsable(text, migration)) {
            Utils.alertDialog(activity, activity.getString(R.string.failure),
                              activity.getString(getInvalidMessage(
                                      text != null ? text : "", migration)));
            return;
        }

        if (migration) {
            listener.onMigration(text);
            return;
        }

        ((EditText) activity.findViewById(R.id.totp)).setText(Totp.getSecretToStore(text));

        fillIfEmpty(R.id.system, Totp.getIssuer(text));

        // The account is usually an email address
        String account = Totp.getAccount(text);
        if (account != null && account.contains("@")) {
            fillIfEmpty(R.id.email, account);
        } else {
            fillIfEmpty(R.id.username, account);
        }
    }

    private void fillIfEmpty(int id, String value) {
        EditText field = (EditText) activity.findViewById(id);
        if (value != null && field.getText().length() == 0) {
            field.setText(value);
        }
    }
}
