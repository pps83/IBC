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

import java.util.LinkedHashSet;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import javax.swing.JButton;
import javax.swing.JDialog;
import javax.swing.SwingUtilities;

public class DefaultConfigDialogManager extends ConfigDialogManager {

    private volatile JDialog configDialog = null;
    private volatile GetConfigDialogTask configDialogTask;

    private final Object futureCreationLock = new Object();
    private Future<JDialog> configDialogFuture;

    /* records the number of 'things' (including possibly the user) that
     * are currently accessing the config dialog
    */
    private int usageCount;

    private final Set<String> requiredStartupConfigs = new LinkedHashSet<>();
    private final Set<String> pendingRequiredConfigs = new LinkedHashSet<>();
    private String startupConfigFailure;

    @Override
    public void logDiagnosticMessage(){
        Utils.logToConsole("using default config dialog manager");
    }

    /**
     * Records the fact that the config dialog has closed.
     */
    @Override
    public void clearConfigDialog() {
        openedByUser = false;
        configDialog = null;
    }

    /**
     * Returns the Global Configuration dialog, if necessary blocking the calling thread until
     * either it is available or a specified timeout has elapsed.
     * 
     * If the Global Configuration dialog is currently open, it is returned immediately without blocking
     * the calling thread.
     * 
     * Calling this method from the Swing event dispatch thread results in an IllegalStateException
     * being thrown.
     * 
     * @param timeout
     * the length of time to wait for the Global Configuration dialog to become available. If this is
     * negative, the calling thread blocks until the dialog becomes available.
     * @param unit
     * the time units for the timeout parameter
     * @return
     * null if the timeout expires before the Global Configuration dialog becomes available; otherwise
     * the Global Configuration dialog
     * @throws IllegalStateException 
     * the method has been called from the Swing event dispatch thread
     */
    @Override
    public JDialog getConfigDialog(long timeout, TimeUnit unit) throws IllegalStateException {
        /* Note that caching a config dialog doesn't work, since they seem to
         * be one-time-only. So we have to go via the menu each time this 
         * method is called (if it isn't currently open or being opened).
        */

        if (SwingUtilities.isEventDispatchThread()) throw new IllegalStateException();

        Utils.logToConsole("Getting config dialog");

        final Future<JDialog> dialogFuture;
        synchronized(futureCreationLock) {
            if (configDialog != null) {
                Utils.logToConsole("Config dialog already found");
                return configDialog;
            }
            if (configDialogFuture != null) {
                    Utils.logToConsole("Waiting for config dialog future to complete");
            } else {
                Utils.logToConsole("Creating config dialog future");
                configDialogTask = new GetConfigDialogTask();
                ExecutorService exec = Executors.newSingleThreadExecutor();
                configDialogFuture = exec.submit((Callable<JDialog>)configDialogTask);
                exec.shutdown();
            }
            // setConfigDialog clears the field once the dialog is there
            dialogFuture = configDialogFuture;
        }

        try {
            final JDialog dialog = timeout < 0 ? dialogFuture.get() : dialogFuture.get(timeout, unit);
            Utils.logToConsole("Got config dialog from future");
            return dialog;
        } catch (TimeoutException | InterruptedException e) {
            return null;
        } catch (ExecutionException e) {
            Throwable t = e.getCause();
            if (t instanceof IbcException) {
                Utils.logError("getConfigDialog could not find " + t.getMessage());
                return null;
            }
            if (t instanceof RuntimeException) throw (RuntimeException)t;
            if (t instanceof Error) throw (Error)t;
            throw new IllegalStateException(t);
        }
    }

    /**
     * Returns the Global Configuration dialog, if necessary blocking the calling thread until
     * it is available.
     * 
     * If the Global Configuration dialog is currently open, it is returned immediately without blocking
     * the calling thread.
     * 
     * Calling this method from the Swing event dispatch thread results in an IllegalStateException
     * being thrown.
     * 
     * @return
     * the Global Configuration dialog, or null if the relevant menu entries cannot be found
     * @throws IllegalStateException 
     * the method has been called from the Swing event dispatch thread
     */
    @Override
    public JDialog getConfigDialog() throws IllegalStateException {
        return getConfigDialog(-1, TimeUnit.MILLISECONDS);
    }

    private boolean openedByUser;
    @Override
    public void setConfigDialog(JDialog window) {
        synchronized(futureCreationLock) {
            configDialog = window;
            if (configDialogTask == null) {
                // config dialog opened by user
                openedByUser = true;
            } else {
                configDialogTask.setConfigDialog(window);
                configDialogTask = null;
                configDialogFuture = null;
            }
        }
    }

    private boolean apiConfigChangeConfirmationExpected;
    @Override
    public boolean getApiConfigChangeConfirmationExpected() {
        return apiConfigChangeConfirmationExpected;
    }

    @Override
    public void reserveConfigDialog() {
        incrementUsage();
    }

    @Override
    public void releaseConfigDialog() {
        decrementUsage();
    }

    @Override
    public void setApiConfigChangeConfirmationExpected() {
        apiConfigChangeConfirmationExpected = true;
    }

    @Override
    public void setApiConfigChangeConfirmationHandled() {
        apiConfigChangeConfirmationExpected = false;
    }

    private synchronized void incrementUsage() {
        usageCount++;
    }

    private synchronized void decrementUsage() {
        usageCount--;
        if (openedByUser) return;
        if (usageCount == 0) GuiDeferredExecutor.instance().execute(this::applyConfigDialog);
    }

    @Override
    public synchronized void requireStartupConfig(String setting) {
        requiredStartupConfigs.add(setting);
        pendingRequiredConfigs.add(setting);
    }

    @Override
    public synchronized void confirmStartupConfig(String setting) {
        pendingRequiredConfigs.remove(setting);
    }

    @Override
    public void failStartupConfig(String setting, String reason) {
        final String detail = (reason == null || reason.isEmpty()) ? "configuration failed" : reason;
        EventBroadcaster.instance().blockReady();
        final boolean report;
        synchronized (this) {
            pendingRequiredConfigs.remove(setting);
            report = (startupConfigFailure == null);
            if (report) {
                startupConfigFailure = setting + " " + detail;
            }
        }
        if (report) {
            NativeLaunch.reportConfigWarning(setting, detail);
            NativeLaunch.reportConfigFailed(setting, detail);
        }
    }

    private String checkStartupConfigFailure() {
        final String missingSetting;
        synchronized (this) {
            if (startupConfigFailure != null) return startupConfigFailure;
            if (pendingRequiredConfigs.isEmpty()) return null;
            missingSetting = pendingRequiredConfigs.iterator().next();
        }
        failStartupConfig(missingSetting, "setting was not confirmed");
        synchronized (this) {
            return startupConfigFailure;
        }
    }

    private void failRequiredStartupConfigIfAny(String reason) {
        final String setting;
        synchronized (this) {
            if (requiredStartupConfigs.isEmpty()) return;
            setting = requiredStartupConfigs.iterator().next();
        }
        failStartupConfig(setting, reason);
    }

    private synchronized boolean hasRequiredStartupConfigs() {
        return !requiredStartupConfigs.isEmpty();
    }

    private synchronized void completeStartupConfigs() {
        requiredStartupConfigs.clear();
        pendingRequiredConfigs.clear();
    }

    private synchronized boolean inUse() {
        return usageCount != 0;
    }

    private void applyConfigDialog() {
        // Without a dialog nothing was configured: there is nothing to close and the Gateway is not ready
        if (inUse() || configDialog == null) return;
        final String failure = checkStartupConfigFailure();
        if (failure != null) {
            Utils.logError("Required startup configuration failed (" + failure + "): no READY");
            return;
        }
        final boolean enforcingStartup = NativeLaunch.isNativeMode() && hasRequiredStartupConfigs();
        // Only its OK applies the settings: a dialog without one leaves them unmade, and the Gateway is not ready
        final JButton okButton = SwingUtils.findButton(configDialog, "OK");
        if (okButton == null) {
            Utils.logError("The configuration dialog has no OK button: its settings are not applied, no READY");
            if (enforcingStartup) {
                failRequiredStartupConfigIfAny("configuration dialog OK button not found");
            }
            return;
        }
        if (enforcingStartup && !okButton.isEnabled()) {
            Utils.logError("The configuration dialog OK button is disabled: its settings are not applied, no READY");
            failRequiredStartupConfigIfAny("configuration dialog OK button is disabled");
            return;
        }
        SwingUtils.clickButton(okButton);
        if (enforcingStartup) {
            completeStartupConfigs();
        }
        Utils.logToConsole("Configuration tasks completed");
        EventBroadcaster.instance().emitReady();
        GuiDeferredExecutor.instance().execute(() -> MainWindowManager.mainWindowManager().iconizeIfRequired());
    }



}
