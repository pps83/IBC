// This file is part of IBC.
// Copyright (C) 2004 Steven M. Kearns (skearns23@yahoo.com )
// Copyright (C) 2004 - 2018 Richard L King (rlking@aultan.com)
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

import java.util.concurrent.TimeUnit;

/**
 * A pause of the login, asked for by LOGINPAUSE: until it is over, a session that another login has taken is left to it.
 * The Gateway stays logged in as long as nobody takes its session.
 */
final class LoginPause {

    private static long _StartedNanos; // guarded by LoginPause.class
    private static long _LengthNanos;

    private LoginPause() { }

    /** Starts the pause anew; 0 seconds end it. */
    static synchronized void start(long seconds) {
        _StartedNanos = System.nanoTime();
        _LengthNanos = TimeUnit.SECONDS.toNanos(seconds);
    }

    static synchronized boolean active() {
        return _LengthNanos != 0 && System.nanoTime() - _StartedNanos < _LengthNanos;
    }

    // A pause can arrive between the first session dialog and the handoff after phone approval.
    static boolean leaveSession(String dialog) {
        if (RestartTask.leaving()) {
            Utils.logToConsole(dialog + ", but the Gateway is leaving: the other session keeps the login");
            return true;
        }
        if (!active()) return false;
        Utils.logToConsole(dialog + ", and the login is paused: the other session keeps the login");
        if (NativeLaunch.isNativeMode()) NativeLaunch.reportSessionLeft();
        return true;
    }
}
