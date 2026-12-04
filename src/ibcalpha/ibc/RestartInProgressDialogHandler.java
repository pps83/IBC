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

import java.awt.Window;
import java.awt.event.WindowEvent;

// Gateway 10.53 shows this window when it starts a restart: the one a RESTART or PAUSE asked for, or its own at the
// auto-restart time. It shows no 'Shutdown progress' dialog then, so the subscribers are told of the closing here.
public class RestartInProgressDialogHandler implements WindowHandler {
    @Override
    public boolean filterEvent(Window window, int eventId) {
        return eventId == WindowEvent.WINDOW_OPENED;
    }

    @Override
    public void handleWindow(Window window, int eventID) {
        if (!RestartTask.gatewayStartedLeaving()) {
            EventBroadcaster.instance().beginClosing("RESTART");
        }
    }

    @Override
    public boolean recogniseWindow(Window window) {
        return SwingUtils.titleContains(window, "Restart in progress");
    }
}
