// This file is part of IBC.
// Copyright (C) 2004 Steven M. Kearns (skearns23@yahoo.com )
// Copyright (C) 2004 - 2025 Richard L King (rlking@aultan.com)
// For conditions of distribution and use, see copyright notice in COPYING.txt

// IBC is free software: you can redistribute it and/or modify
// it under the terms of the GNU General Public License as published by
// the Free Software Foundation, either version 3 of the License, or
// (at your option) any later version.

// IBC is distributed in the hope that it will be useful,
// but WITHOUT ANY WARRANTY; without even the implied warranty of
// MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
// GNU General Public License for more details.

// You should have received a copy of the GNU General Public License
// along with IBC.  If not, see <http://www.gnu.org/licenses/>.

package ibcalpha.ibc;

import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;

/**
 * "Remember me" for a login: the launcher asks for it beside the user name and the password (IBC_REMEMBER_LOGIN=yes).
 *
 * The Gateway can log in without the password and the second factor from a file, autorestart in the folder of the user,
 * but it writes that file only when it restarts itself. This lets it write the file right after the login, while it
 * goes on running. A start with -Drestart=&lt;folder of the user&gt; then logs in with it, any number of times, also
 * after a crash.
 *
 * It lasts until IBKR ends the logins of the week, on Sunday at 01:00 of New York, or until somebody logs in with the
 * password as this user on this computer. Then the password and the second factor are needed again.
 */
final class RememberedLogin {

    private RememberedLogin() { }

    /** The Gateway has just logged in. What came of it is reported to the launcher. */
    static void write() {
        if (!NativeLaunch.rememberLogin()) return;
        MyCachedThreadPool.getInstance().execute(() -> {
            try {
                NativeLaunch.reportEvent(letTheGatewayWriteIt() ? "LOGIN_REMEMBERED"
                        : "LOGIN_NOT_REMEMBERED the Gateway did not write the file; its own log says why");
            } catch (InvocationTargetException e) {
                NativeLaunch.reportEvent("LOGIN_NOT_REMEMBERED " + NativeLaunch.oneLine(String.valueOf(e.getCause())));
            } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
                NativeLaunch.reportEvent("LOGIN_NOT_REMEMBERED " + NativeLaunch.oneLine(e.toString()));
            }
        });
    }

    // jclient.autorestart.a is the task with which the Gateway restarts itself: its run() writes the file and ends the
    // process. Only the method that writes the file is called here. The one-letter names were read from Gateway 10.53
    // and can be others in the next version: doc/IBC.md of backtest-engine says how they are found. All of them are
    // looked up by their types before the first one is called: another method of that name could do anything.
    private static boolean letTheGatewayWriteIt() throws ReflectiveOperationException {
        Class<?> restartType = Class.forName("twslaunch.autorestart.AutoRestartType");
        Method loginManager = Class.forName("twslaunch.jsetting.I").getMethod("a");
        Class<?> restartTask = Class.forName("jclient.autorestart.a");
        Constructor<?> constructor = restartTask.getDeclaredConstructor(restartType,
                Class.forName("twslaunch.autoupdate.PreferredChannel"), boolean.class, loginManager.getReturnType());
        Method currentUser = restartTask.getDeclaredMethod("e");
        Method writeFile = restartTask.getDeclaredMethod("a", boolean.class, currentUser.getReturnType());
        // A Gateway of the same version number can be another build with other names
        if (!Modifier.isStatic(loginManager.getModifiers()) || !Modifier.isStatic(currentUser.getModifiers())
                || !currentUser.getReturnType().getName().startsWith("twslaunch.jclient.login.")
                || Modifier.isStatic(writeFile.getModifiers()) || writeFile.getReturnType() != boolean.class)
            throw new NoSuchMethodException("the restart task of this Gateway has other methods");
        currentUser.setAccessible(true);
        writeFile.setAccessible(true);

        Object user = currentUser.invoke(null);
        if (user == null) return false;
        Object onDemand = restartType.getField("ON_DEMAND").get(null);
        Object task = constructor.newInstance(onDemand, null, false, loginManager.invoke(null));
        return (Boolean) writeFile.invoke(task, false, user);
    }
}
