// This file is part of IBC.
// Copyright (C) 2004 Steven M. Kearns (skearns23@yahoo.com )
// Copyright (C) 2004 - 2023 Richard L King (rlking@aultan.com)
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

import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics;
import static java.awt.GraphicsDevice.WindowTranslucency.TRANSLUCENT;
import java.awt.GraphicsEnvironment;
import java.awt.IllegalComponentStateException;
import java.awt.Window;
import java.io.File;
import static java.lang.Thread.sleep;
import java.lang.reflect.Method;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.concurrent.TimeUnit;
import javax.swing.JFrame;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;

class RestartTask
        implements Runnable {

    private static final SwitchLock _Running = new SwitchLock();
    private static PendingTerminalClose _PendingTerminalClose;
    private static boolean _GatewayPauseScheduled;

    private static final class PendingTerminalClose {
        final CommandChannel channel;
        final String closeReason;
        final String ackMessage;
        final String requestId; // captured at command time; the channel's live id may be a later command's

        PendingTerminalClose(CommandChannel channel, String closeReason, String ackMessage, String requestId) {
            this.channel = channel;
            this.closeReason = closeReason;
            this.ackMessage = ackMessage;
            this.requestId = requestId;
        }
    }

    private final CommandChannel mChannel;
    
    private final boolean mPauseOnly;

    private final String mVerb;

    RestartTask(final CommandChannel channel,
                final boolean pauseOnly) {
        mChannel = channel;
        mPauseOnly = pauseOnly;
        mVerb = mPauseOnly ? "PAUSE" : "RESTART";
    }

    @Override
    public void run() {
        if (! _Running.set()) {
            Utils.logToConsole(mVerb + " already in progress");
            writeNack(mVerb + " already in progress");
            if (mChannel != null) {
                mChannel.close();
            }
            return;
        }

        try {
            if (mPauseOnly) {
                writeInfo("Pausing TWS");
                createPauseFlagFile();
            } else {
                writeInfo("Restarting TWS");
                EventBroadcaster.instance().emitRestarting();
            }
            restart(mPauseOnly);
        } catch (Exception ex) {
            writeNack(ex.getMessage());
            Utils.exitWithException(ErrorCodes.UNHANDLED_EXCEPTION, ex);
        }
    }
    
    private void createPauseFlagFile() {
        if (NativeLaunch.isNativeMode()) {
            return;
        }
        try {
        new File(System.getProperty("jtsConfigDir") + 
                 File.separator + 
                 "PAUSE" + 
                 System.getProperty("ibcsessionid"))
                .createNewFile();
        } catch (java.io.IOException e) {
            Utils.exitWithException(ErrorCodes.UNHANDLED_EXCEPTION, e);
        }
    }

    void restart(final boolean pauseOnly) {
        setPendingTerminalClose(mChannel, pauseOnly ? "SHUTDOWN" : "RESTART", mVerb + " in progress");
        if (Utils.invokeMenuItem(MainWindowManager.mainWindowManager().getMainWindow(), new String[] {"File", "Restart..."})) {
            Utils.logToConsole(mVerb + ": used the menu item File > Restart...");
            return;
        }
        clearPendingTerminalClose(false);
        setGatewayPauseScheduled(pauseOnly);

        if (requestOnDemandRestart()) {
            if (gatewayStartsItsRestartWithin(3000)) {
                Utils.logToConsole(mVerb + ": the Gateway started its on-demand restart");
                writeAck(mVerb + " at once");
                if (mChannel != null) {
                    mChannel.close();
                }
                return;
            }
            Utils.logToConsole(mVerb + ": the Gateway did not start its on-demand restart within 3 seconds; its timer is used");
        }

        // A minute that starts before the Gateway has the setting is missed for a day, so each set time is checked
        // and the next minute is set again when the Gateway did not act. Keep _Running set until the Gateway exits;
        // another RESTART/PAUSE before then would race the same Gateway setting.
        boolean answered = false;
        for (int attempt = 1; attempt <= 3; attempt++) {
            while (LocalTime.now().getSecond() >= 58) {
                try {sleep(1);} catch (InterruptedException e) {}
            }

            LocalTime now = LocalTime.now();
            long clockRead = System.nanoTime();
            LocalTime actionTime = now.plusMinutes(1).withSecond(0).withNano(0);
            long millisToActionTime = (60 - now.getSecond()) * 1000L - now.getNano() / 1000000L;
            String actionTimeText = actionTime.format(DateTimeFormatter.ofPattern("hh:mm a"));

            if (!setAutoRestartTime(actionTime, answered)) return;
            long millisLeft = millisToActionTime - (System.nanoTime() - clockRead) / 1000000L;
            Utils.logToConsole(mVerb + ": the Gateway's own timer does it in " + millisLeft / 1000 +
                               " seconds; until then the Gateway stays logged in (attempt " + attempt + " of 3)");
            if (!answered) {
                writeAck(mVerb + " at "  + actionTimeText);
                if (mChannel != null) {
                    mChannel.close();
                }
                answered = true;
            }
            showCountdown(actionTime);

            if (gatewayStartsItsRestartWithin(millisLeft + 3000)) {
                Utils.logToConsole(mVerb + ": the Gateway started its restart at " + actionTimeText);
                return;
            }
            Utils.logToConsole(mVerb + ": the Gateway did not act at " + actionTimeText + " (attempt " + attempt + " of 3)");
        }
        Utils.logError(mVerb + ": the Gateway did not act on 3 auto-restart times; nothing more is tried");
    }

    private void showCountdown(LocalTime actionTime) {
        try {
            if (!GraphicsEnvironment.getLocalGraphicsEnvironment().getDefaultScreenDevice().isWindowTranslucencySupported(TRANSLUCENT)) return;
        } catch (IllegalComponentStateException e) {
            return;
        }

        JFrame window = MainWindowManager.mainWindowManager().getMainWindow();
        window.setOpacity(0.80f);
        
        RestartTask.Countdown countdown = new RestartTask.Countdown(actionTime.isBefore(LocalTime.now()) 
                                            ? actionTime.atDate(LocalDate.now().plusDays(1)) 
                                            : actionTime.atDate(LocalDate.now()));
        window.setGlassPane(countdown);
        countdown.setVisible(true);
    }

    // False when the Gateway's setting could not be changed: an unanswered command is then refused.
    private boolean setAutoRestartTime(LocalTime actionTime, boolean answered) {
        Utils.logToConsole("Setting auto-restart time to " + actionTime.format(DateTimeFormatter.ofPattern("hh:mm a")));
        ConfigurationTask task = new ConfigurationTask(new ConfigureAutoLogoffOrRestartTimeTask("Auto restart", actionTime));
        if (task.execute()) return true;
        String why = task.lastErrorMessage();
        Utils.logError(mVerb + ": could not set auto-restart time" + (why.isEmpty() ? "" : ": " + why));
        if (!answered) {
            writeNack("could not set auto-restart time" + (why.isEmpty() ? "" : ": " + why));
        }
        if (mChannel != null) {
            mChannel.close();
        }
        setGatewayPauseScheduled(false);
        clearPendingTerminalClose(true);
        return false;
    }

    // Gateway 10.53 has the restart behind TWS's menu item File > Restart..., but no menu item for it. Its class and
    // method names are scrambled and belong to that version, so the class is also checked for a name that is not.
    private boolean requestOnDemandRestart() {
        try {
            Class<?> applicationClass = Class.forName("jclient.gh");
            Object application = applicationClass.getMethod("de").invoke(null);
            if (application == null) {
                Utils.logToConsole(mVerb + ": no on-demand restart: the Gateway's application object does not exist");
                return false;
            }
            Object sessionManager = applicationClass.getMethod("S").invoke(application);
            boolean recognised = false;
            for (Method method : sessionManager.getClass().getDeclaredMethods()) {
                if (method.getName().startsWith("lambda$exitSessionGracefully")) recognised = true;
            }
            if (!recognised) {
                Utils.logToConsole(mVerb + ": no on-demand restart: " + sessionManager.getClass().getName() +
                                   " is not the class that exits the session");
                return false;
            }
            Method restart = sessionManager.getClass().getMethod("l");
            Utils.logToConsole(mVerb + ": calling the Gateway's on-demand restart, " + restart);
            SwingUtilities.invokeLater(() -> {
                try {
                    restart.invoke(sessionManager);
                } catch (ReflectiveOperationException | RuntimeException e) {
                    Utils.logError(mVerb + ": the on-demand restart failed: " + e + (e.getCause() == null ? "" : ", cause: " + e.getCause()));
                }
            });
            return true;
        } catch (ReflectiveOperationException | RuntimeException e) {
            Utils.logToConsole(mVerb + ": no on-demand restart: " + e);
            return false;
        }
    }

    private static boolean gatewayStartsItsRestartWithin(long milliseconds) {
        long end = System.nanoTime() + milliseconds * 1000000L;
        while (System.nanoTime() < end) {
            for (Window window : Window.getWindows()) {
                if (window.isShowing() && (SwingUtils.titleContains(window, "Restart in progress") ||
                                           SwingUtils.titleContains(window, "Shutdown progress") ||
                                           SwingUtils.titleContains(window, "Exit Session Setting"))) {
                    return true;
                }
            }
            try {sleep(50);} catch (InterruptedException e) {}
        }
        return false;
    }

    private static synchronized void setPendingTerminalClose(CommandChannel channel, String closeReason, String ackMessage) {
        _PendingTerminalClose = new PendingTerminalClose(channel, closeReason, ackMessage,
                channel == null ? null : channel.currentRequestId());
    }

    private static synchronized void clearPendingTerminalClose(boolean releaseRunning) {
        _PendingTerminalClose = null;
        if (releaseRunning) {
            _Running.clear();
        }
    }

    static boolean commitPendingTerminalClose() {
        final PendingTerminalClose pending;
        synchronized (RestartTask.class) {
            if (_PendingTerminalClose == null) {
                return false;
            }
            pending = _PendingTerminalClose;
            _PendingTerminalClose = null;
        }

        EventBroadcaster.instance().beginClosing(pending.closeReason);
        if (pending.channel != null) {
            pending.channel.writeAck(pending.requestId, pending.ackMessage);
            pending.channel.close();
        }
        return true;
    }

    // True from an accepted RESTART, PAUSE or STOP until the Gateway exits: nothing may sign in again in that time.
    static boolean leaving() {
        return _Running.query() || StopTask.shutdownInProgress();
    }

    private static synchronized void setGatewayPauseScheduled(boolean scheduled) {
        _GatewayPauseScheduled = scheduled;
    }

    static synchronized boolean consumeGatewayPauseScheduled() {
        boolean result = _GatewayPauseScheduled;
        _GatewayPauseScheduled = false;
        return result;
    }

    private void writeAck(String message) {if (mChannel != null) mChannel.writeAck(message);}
    private void writeInfo(String message) {if (mChannel != null) mChannel.writeInfo(message);}
    private void writeNack(String message) {if (mChannel != null) mChannel.writeNack(message);}

    private class Countdown extends JPanel {
        private  static final long serialVersionUID = 1L;
        
        private final Font font = new Font("Arial", Font.BOLD, 36);
        private final LocalDateTime countdownTo;
        private Duration secsRemaining;
        
        public Countdown(final LocalDateTime countdownTo) {
            this.setSize(250, 250);
            this.setOpaque(false);
            this.countdownTo = countdownTo;
            MyScheduledExecutorService.getInstance().scheduleAtFixedRate(  () -> {
                                                secsRemaining = Duration.between(LocalDateTime.now(), this.countdownTo);
                                                this.repaint();
                                            }, 
                                            0, 
                                            1, 
                                            TimeUnit.SECONDS);
        }

        @Override
        public void paintComponent(Graphics g) {
            super.paintComponent(g);       
            
            g.setColor(Color.WHITE);
            g.setFont(font);
            if (secsRemaining.isNegative()) {
                g.drawString(mVerb + " in progress", 50, 300);
            } else {
                g.drawString(mVerb + " in " + secsRemaining.getSeconds() + " seconds", 50, 300);
            }
        }  
    }
}
