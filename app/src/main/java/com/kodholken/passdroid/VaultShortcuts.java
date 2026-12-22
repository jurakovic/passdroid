package com.kodholken.passdroid;

import java.util.Collections;

import android.content.Context;
import android.content.Intent;
import android.content.pm.ShortcutInfo;
import android.content.pm.ShortcutManager;
import android.graphics.drawable.Icon;
import android.os.Build;

import androidx.annotation.RequiresApi;

/**
 * The shortcuts of vaults on the home screen, from Android 8.0 on. The user
 * adds the one of the vault they are logged into in the settings. It has the
 * vault's name and the app's icon, and starts VaultShortcutActivity, which
 * opens the login screen on that vault.
 *
 * An app can only ask the launcher to add a shortcut, and can't remove one:
 * the shortcut follows a rename of its vault, and is disabled when the vault
 * is deleted, see Vaults.
 */
public final class VaultShortcuts {
    /** What a tap on a vault's shortcut does, see VaultShortcutActivity. */
    enum Action {
        /** Logged into the vault: bring the app to the front as it is. */
        OPEN,
        /** Logged out: make the vault current and open its login screen. */
        SWITCH,
        /** Logged into another vault: log out, then as SWITCH. */
        LOG_OUT_AND_SWITCH,
        /** The vault no longer exists: say so and bring the app to the front. */
        GONE
    }

    private VaultShortcuts() {
    }

    /**
     * @param loggedIn whether the user is logged into a vault.
     * @param exists   whether the shortcut's vault still exists.
     * @param current  whether the shortcut's vault is the current one, the
     *                 one the user is logged into if they are.
     * @return what a tap on the shortcut does. Logged out it is SWITCH for
     *         the current vault too, so that the login screen always opens
     *         afresh.
     */
    static Action actionFor(boolean loggedIn, boolean exists, boolean current) {
        if (!exists) {
            return Action.GONE;
        }
        if (!loggedIn) {
            return Action.SWITCH;
        }
        return current ? Action.OPEN : Action.LOG_OUT_AND_SWITCH;
    }

    /**
     * @return the id of a vault's shortcut.
     */
    static String shortcutId(String vaultId) {
        return "vault-" + vaultId;
    }

    /**
     * @return true if a shortcut can be added: from Android 8.0 on, if the
     *         default launcher supports it.
     */
    public static boolean isSupported(Context context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            return false;
        }

        ShortcutManager manager = context.getSystemService(ShortcutManager.class);
        return manager != null && manager.isRequestPinShortcutSupported();
    }

    /**
     * Ask the launcher to add the shortcut of a vault to the home screen. It
     * asks the user in a dialog of its own, and doesn't say what they chose.
     *
     * @return false if the launcher could not be asked.
     */
    @RequiresApi(Build.VERSION_CODES.O)
    public static boolean pin(Context context, String vaultId, String name) {
        ShortcutManager manager = context.getSystemService(ShortcutManager.class);
        if (manager == null) {
            return false;
        }

        ShortcutInfo shortcut = build(context, vaultId, name);
        try {
            // The default vault has the same id when it is set up again after
            // the last vault was deleted, which disabled its shortcut, and a
            // disabled one can't be added. Does nothing for a vault without
            // a shortcut, as does the update.
            manager.enableShortcuts(Collections.singletonList(shortcut.getId()));
            // One that is on the home screen already shows the current name
            manager.updateShortcuts(Collections.singletonList(shortcut));
            return manager.requestPinShortcut(shortcut, null);
        } catch (IllegalArgumentException | IllegalStateException ex) {
            Utils.error("Failed to add the shortcut of a vault: " + ex);
            return false;
        }
    }

    /**
     * Show the new name of a vault on its shortcut, if it has one. A failure
     * is only logged, so that it doesn't fail the rename.
     */
    public static void rename(Context context, String vaultId, String name) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            return;
        }

        ShortcutManager manager = context.getSystemService(ShortcutManager.class);
        if (manager == null) {
            return;
        }

        try {
            manager.updateShortcuts(Collections.singletonList(
                    build(context, vaultId, name)));
        } catch (IllegalArgumentException | IllegalStateException ex) {
            Utils.error("Failed to rename the shortcut of a vault: " + ex);
        }
    }

    /**
     * Disable the shortcut of a deleted vault, if it has one: it stays on the
     * home screen until the user removes it, and a tap on it shows a message.
     * A failure is only logged, so that it doesn't fail the delete.
     */
    public static void disable(Context context, String vaultId) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            return;
        }

        ShortcutManager manager = context.getSystemService(ShortcutManager.class);
        if (manager == null) {
            return;
        }

        try {
            manager.disableShortcuts(Collections.singletonList(shortcutId(vaultId)),
                                     context.getString(R.string.vault_shortcut_gone));
        } catch (IllegalArgumentException | IllegalStateException ex) {
            Utils.error("Failed to disable the shortcut of a vault: " + ex);
        }
    }

    @RequiresApi(Build.VERSION_CODES.O)
    private static ShortcutInfo build(Context context, String vaultId, String name) {
        // A shortcut on the home screen keeps this intent across updates of
        // the app, so the name of the class and the extra must stay as they
        // are. It needs an action.
        Intent intent = new Intent(context, VaultShortcutActivity.class)
            .setAction(Intent.ACTION_MAIN)
            .putExtra(VaultShortcutActivity.EXTRA_VAULT, vaultId);

        return new ShortcutInfo.Builder(context, shortcutId(vaultId))
            .setShortLabel(name)
            .setIcon(Icon.createWithResource(context, R.drawable.safe_icon_large))
            .setIntent(intent)
            .build();
    }
}
