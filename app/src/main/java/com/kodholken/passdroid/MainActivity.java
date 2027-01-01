/*    
    This file is part of the Passdroid password management software.
    
    Copyright (C) 2009-2012  Magnus Eriksson <eriksson.mag@gmail.com>

    This program is free software: you can redistribute it and/or modify
    it under the terms of the GNU General Public License as published by
    the Free Software Foundation, either version 3 of the License, or
    (at your option) any later version.

    This program is distributed in the hope that it will be useful,
    but WITHOUT ANY WARRANTY; without even the implied warranty of
    MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
    GNU General Public License for more details.

    You should have received a copy of the GNU General Public License
    along with this program.  If not, see <http://www.gnu.org/licenses/>.
*/

package com.kodholken.passdroid;

import java.util.List;

import com.kodholken.passdroid.db.DbMigration;
import com.kodholken.passdroid.db.SystemData;
import com.kodholken.passdroid.db.Vaults;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;

/**
 * Main activity of the application. This is started upon application startup
 * and will determine which parts to launch depending on the stored application
 * state. It is the root of the application's task: started on top of it, it
 * finishes, so that the task shows as it was.
 */
public class MainActivity extends Activity {	
    @Override
    protected void onCreate(Bundle savedInstanceState) {
    	super.onCreate(savedInstanceState);

    	// Started on top of the application's own task. Android does that
    	// instead of only bringing the task to the front when the intent
    	// differs from the one that started the task, e.g. the launcher's
    	// after an installer's "Open". Finishing here skips onResume(), so
    	// the task shows as it was, without a second login screen or list.
    	// Another app that starts this activity in its own task, without
    	// FLAG_ACTIVITY_NEW_TASK, is finished here too and gets nothing.
    	if (!isTaskRoot()) {
    		finish();
    	}
    }

    @Override
    public void onResume() {
    	super.onResume();
    	
    	// Other activities use SessiongetInstance().setExitMain() to indicate
    	// whether we should exit the the application or spawn a new activity
    	// when control returns to this activity.
    	if (Session.getInstance().getExitMain()) {
    		Session.getInstance().setExitMain(false);
    		finish();
    		return;
    	}
    	
    	startup();
    }
    
    /*
     * This method launch different activities depending on the application
     * state. If the user is flagged as logged in we proceed to the password
     * list activity. If the database of the current vault was written by a
     * version that stored the data differently we perform migration steps.
     * if we detect that this is the first time the application is run we
     * prompt the user for a master password.
     */
    private void startup() {
    	if (Session.getInstance().isLoggedIn()) {
    		Utils.startPasswordActivity(this);
    		return;
    	}

    	// The current vault is one of them, if there are any
    	List<Vaults.Vault> vaults = Vaults.checkCurrent(this);

    	SystemData system = new SystemData(this);
    	system.verifyTable();

    	// The entries are converted after the login, see
    	// LoginActivity#loginDone
    	DbMigration.preLoginMigration(system);

    	// First time logins is detected by the absence of a vault, a
    	// database with a master password
    	if (!vaults.isEmpty()) {
        	Intent i = new Intent(this, LoginActivity.class);
        	startActivity(i);
    	} else {
        	Intent i = new Intent(this, InitializeActivity.class);
        	startActivity(i);
    	}
    }
}