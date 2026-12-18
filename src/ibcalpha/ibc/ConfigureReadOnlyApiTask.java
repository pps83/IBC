// This file is part of IBC.
// Copyright (C) 2004 Steven M. Kearns (skearns23@yahoo.com )
// Copyright (C) 2004 - 2019 Richard L King (rlking@aultan.com)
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

import javax.swing.JCheckBox;
import javax.swing.JDialog;

public class ConfigureReadOnlyApiTask implements ConfigurationAction{

    private final boolean readOnlyApi;
    private JDialog configDialog;

    ConfigureReadOnlyApiTask(boolean readOnlyApi) {
        this.readOnlyApi = readOnlyApi;
    }

    private String settingName() {
        return "ReadOnlyApi=" + readOnlyApi;
    }

    private void failInNativeMode(String reason) {
        if (NativeLaunch.isNativeMode()) {
            ConfigDialogManager.configDialogManager().failStartupConfig(settingName(), reason);
        }
    }

    @Override
    public void run() {
        try {
            Utils.logToConsole("Setting ReadOnlyApi");

            Utils.selectApiSettings(configDialog);

            JCheckBox readOnlyApiCheckbox = SwingUtils.findCheckBox(configDialog, "Read-Only API");
            if (readOnlyApiCheckbox == null) {
                // NB: we don't throw here because older TWS versions did not have this setting
                Utils.logError("could not find Read-Only API checkbox");
                failInNativeMode("checkbox not found");
                return;
            }

            if (readOnlyApiCheckbox.isSelected() == readOnlyApi) {
                Utils.logToConsole("Read-Only API checkbox is already set to: " + readOnlyApi);
            } else {
                if (!SessionManager.isGateway()) {
                    JCheckBox cb = SwingUtils.findCheckBox(configDialog, "Enable ActiveX and Socket Clients");
                    if (cb == null) throw new IbcException("could not find Enable ActiveX checkbox");
                    if (cb.isSelected()) ConfigDialogManager.configDialogManager().setApiConfigChangeConfirmationExpected();
                }
                if (NativeLaunch.isNativeMode() && !readOnlyApiCheckbox.isEnabled()) {
                    Utils.logError("Read-Only API checkbox is disabled");
                    failInNativeMode("checkbox is disabled");
                    return;
                }
                readOnlyApiCheckbox.setSelected(readOnlyApi);
                if (NativeLaunch.isNativeMode() && readOnlyApiCheckbox.isSelected() != readOnlyApi) {
                    Utils.logError("Read-Only API checkbox remained: " + readOnlyApiCheckbox.isSelected());
                    failInNativeMode("checkbox remained " + readOnlyApiCheckbox.isSelected());
                    return;
                }
                Utils.logToConsole("Read-Only API checkbox is now set to: " + readOnlyApi);
            }
            if (NativeLaunch.isNativeMode()) {
                ConfigDialogManager.configDialogManager().confirmStartupConfig(settingName());
            }
        } catch (IbcException e) {
            Utils.logException(e);
            failInNativeMode(e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName());
        }
    }

    @Override
    public void onFailure(String reason) {
        failInNativeMode(reason == null || reason.isEmpty() ? "configuration task failed" : reason);
    }

    @Override
    public void initialise(JDialog configDialog) {
        this.configDialog = configDialog;
    }
}
