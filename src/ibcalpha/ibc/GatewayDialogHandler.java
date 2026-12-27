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
import javax.swing.JDialog;
import javax.swing.JTextArea;
import javax.swing.JTextPane;

public class GatewayDialogHandler implements WindowHandler {

    private static final String CONN_FAIL = "Connection to server failed";
    private static final String WRONG_MODE_TEXT = "Trading Mode";
    // Opened when a cancel comes just before the Gateway sends the order to IBKR. The order is discarded, the API client
    // has been told so, and nobody has to act.
    private static final String ORDER_DISCARDED = "This order cannot be submitted";

    @Override
    public boolean filterEvent(Window window, int eventId) {
        switch (eventId) {
            case WindowEvent.WINDOW_OPENED:
                return true;
            default:
                return false;
        }
    }

    @Override
    public void handleWindow(Window window, int eventID) {
        String labelText = SwingUtils.getLabelTexts(window);
        // since this is a generic dialog, we always log the label text
        Utils.logToConsole(labelText);
        // The Gateway draws the title inside the window, so it comes after the message
        String shown = NativeLaunch.oneLine(SwingUtils.getVisibleTexts(window));
        if (shown.equals(ORDER_DISCARDED + " " + SwingUtils.getWindowTitle(window))) {
            Utils.logToConsole(ORDER_DISCARDED);
            if (! SwingUtils.clickButton(window, "OK")) {
                Utils.logError("could not dismiss the discarded order dialog because we could not find the OK button");
            }
            return;
        }
        // The CONN_FAIL text appears in a JTextPane / JTextArea in recent Gateway builds, not a
        // JLabel, so getLabelTexts misses it.
        JTextPane pane = SwingUtils.findTextPane(window, CONN_FAIL);
        JTextArea area = SwingUtils.findTextArea(window, CONN_FAIL);
        if (labelText.startsWith(CONN_FAIL) || pane != null || area != null) {
            String body = labelText;
            if (pane != null) {
                body = pane.getText();
            } else if (area != null) {
                body = area.getText();
            }
            Utils.logToConsole(body);
            if (NativeLaunch.isNativeMode()) {
                // The one refusal in this dialog that no retry can fix names the mode toggle; the rest is IBKR's side.
                String reason = body.contains(WRONG_MODE_TEXT) ? NativeLaunch.REASON_WRONG_MODE
                                                               : NativeLaunch.REASON_UNAVAILABLE;
                NativeLaunch.reportLoginRefused(reason, body);
                return;
            }
            EventBroadcaster.instance().emitConnectionFailed();
            Utils.logToConsole("Cold restart in progress");
            // stop tidily and do a cold restart
            MyCachedThreadPool.getInstance().execute(new StopTask(null, true, "Cold restart after " + CONN_FAIL));

            if (! SwingUtils.clickButton(window, "OK")) {
                Utils.logError("could not dismiss Login Error dialog because we could not find the OK button");
            }
        } else {
            // for other instances of this dialog, just leave it on display for the user to handle. For example,
            // it is used when setting Trusted IP addresses in the Gateway
            NativeLaunch.reportUnhandledOrder(window);
        }
    }

    @Override
    public boolean recogniseWindow(Window window) {
        if (! (window instanceof JDialog)) return false;

        return (SwingUtils.titleContains(window, "Gateway"));
    }
    
}
