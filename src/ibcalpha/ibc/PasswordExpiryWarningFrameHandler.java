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

import java.awt.Window;
import java.awt.event.WindowEvent;
import javax.swing.JFrame;

public class PasswordExpiryWarningFrameHandler  implements WindowHandler {
    public boolean filterEvent(Window window, int eventId) {
        switch (eventId) {
            case WindowEvent.WINDOW_OPENED:
            case WindowEvent.WINDOW_ACTIVATED:
                return true;
            default:
                return false;
        }
    }

    public void handleWindow(Window window, int eventID) {
        // The same window also tells that the password has expired or that the user is locked out
        if (NativeLaunch.isNativeMode()) {
            String text = NativeLaunch.oneLine(SwingUtils.getTexts(window));
            if (text.contains("locked out")) {
                NativeLaunch.reportLoginRefused(NativeLaunch.lockoutReason(0), text);
                return;
            }
            if (text.contains("password has expired")) {
                NativeLaunch.reportLoginRefused(NativeLaunch.REASON_BAD_CREDENTIALS, text);
                return;
            }
        }
        if (! Settings.settings().getBoolean("DismissPasswordExpiryWarning", false)) return;
        if (! SwingUtils.clickButton(window, "OK")) {
            Utils.logError("could not dismiss Password Expiry Warning because we could not find one of the controls.");
        }
    }

    public boolean recogniseWindow(Window window) {
        if (! (window instanceof JFrame)) return false;

        return (SwingUtils.titleContains(window, "Password Notice"));
    }
}
