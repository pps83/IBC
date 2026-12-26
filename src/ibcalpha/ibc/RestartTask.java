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
import java.io.File;
import static java.lang.Thread.sleep;
import java.lang.reflect.Method;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.swing.JFrame;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;

class RestartTask
        implements Runnable {

    // The RESTART or PAUSE under way. It exists from the accepted command until the JVM exits, or until the Gateway
    // refuses the command or does not act on it.
    private static final class Leave {
        final CommandChannel channel;
        final String requestId; // captured at command time; the channel's live id may be a later command's
        final String verb;
        final boolean pauseOnly;
        boolean answered;
        boolean gatewayStarted;

        Leave(CommandChannel channel, String verb, boolean pauseOnly) {
            this.channel = channel;
            this.requestId = channel == null ? null : channel.currentRequestId();
            this.verb = verb;
            this.pauseOnly = pauseOnly;
        }
    }

    private static Leave _Leave; // guarded by RestartTask.class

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
        if (!beginLeave(mChannel, mVerb, mPauseOnly)) {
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
        if (Utils.invokeMenuItem(MainWindowManager.mainWindowManager().getMainWindow(), new String[] {"File", "Restart..."})) {
            Utils.logToConsole(mVerb + ": used the menu item File > Restart...");
            return;
        }

        // Taken once: by the event thread as it begins the call, or here for the timer while the call still waits
        final AtomicBoolean claimed = new AtomicBoolean();
        final FutureTask<?> onDemandRestart = requestOnDemandRestart(claimed);
        if (onDemandRestart != null) {
            if (gatewayStartsLeavingWithin(3000)) {
                return;
            }
            if (claimed.compareAndSet(false, true)) {
                Utils.logToConsole(mVerb + ": the Gateway did not start its on-demand restart within 3 seconds; " +
                                   "its timer is used");
            } else {
                // Begun on a slow event thread: the timer must not run beside it, so its end and departure come first
                try {
                    onDemandRestart.get();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } catch (ExecutionException e) {
                    Utils.logException(e);
                }
                if (gatewayStartsLeavingWithin(3000)) {
                    return;
                }
                Utils.logToConsole(mVerb + ": the Gateway's on-demand restart returned and the Gateway stayed; " +
                                   "its timer is used");
            }
        }

        // A minute that starts before the Gateway has the setting is missed for a day, so each set time is checked
        // and the next minute is set again when the Gateway did not act.
        for (int attempt = 1; attempt <= 3; attempt++) {
            while (LocalTime.now().getSecond() >= 58) {
                try {sleep(1);} catch (InterruptedException e) {}
            }

            LocalTime now = LocalTime.now();
            long clockRead = System.nanoTime();
            LocalTime actionTime = now.plusMinutes(1).withSecond(0).withNano(0);
            long millisToActionTime = (60 - now.getSecond()) * 1000L - now.getNano() / 1000000L;
            String actionTimeText = actionTime.format(ConfigureAutoLogoffOrRestartTimeTask.TIME_FORMAT);

            if (!setAutoRestartTime(actionTime)) return;
            long millisLeft = millisToActionTime - (System.nanoTime() - clockRead) / 1000000L;
            Utils.logToConsole(mVerb + ": the Gateway's own timer does it in " + millisLeft / 1000 +
                               " seconds; until then the Gateway stays logged in (attempt " + attempt + " of 3)");
            answerScheduled(actionTimeText);
            if (!NativeLaunch.isNativeMode()) {
                showCountdown(actionTime);
            }

            if (gatewayStartsLeavingWithin(millisLeft + 3000)) {
                return;
            }
            Utils.logToConsole(mVerb + ": the Gateway did not act at " + actionTimeText + " (attempt " + attempt + " of 3)");
        }
        String refusal = "the Gateway did not act on 3 auto-restart times";
        Utils.logError(mVerb + ": " + refusal + "; nothing more is tried");
        endLeave(refusal);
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

    // False when the Gateway's setting could not be changed: the RESTART or PAUSE ends there.
    private boolean setAutoRestartTime(LocalTime actionTime) {
        Utils.logToConsole("Setting auto-restart time to " + actionTime.format(ConfigureAutoLogoffOrRestartTimeTask.TIME_FORMAT));
        ConfigurationTask task = new ConfigurationTask(new ConfigureAutoLogoffOrRestartTimeTask("Auto restart", actionTime));
        if (task.execute()) return true;
        String why = task.lastErrorMessage();
        String refusal = "could not set auto-restart time" + (why.isEmpty() ? "" : ": " + why);
        Utils.logError(mVerb + ": " + refusal);
        endLeave(refusal);
        return false;
    }

    // Gateway 10.53 has the restart behind TWS's menu item File > Restart..., but no menu item for it. Its class and
    // method names are scrambled and belong to that version, so the class is also checked for a name that is not.
    // Returns the restart asked of the event thread, which runs only if it takes claimed first; null when this Gateway
    // has none.
    private FutureTask<?> requestOnDemandRestart(final AtomicBoolean claimed) {
        try {
            Class<?> applicationClass = Class.forName("jclient.gh");
            Object application = applicationClass.getMethod("de").invoke(null);
            if (application == null) {
                Utils.logToConsole(mVerb + ": no on-demand restart: the Gateway's application object does not exist");
                return null;
            }
            Object sessionManager = applicationClass.getMethod("S").invoke(application);
            boolean recognised = false;
            for (Method method : sessionManager.getClass().getDeclaredMethods()) {
                if (method.getName().startsWith("lambda$exitSessionGracefully")) recognised = true;
            }
            if (!recognised) {
                Utils.logToConsole(mVerb + ": no on-demand restart: " + sessionManager.getClass().getName() +
                                   " is not the class that exits the session");
                return null;
            }
            Method restart = sessionManager.getClass().getMethod("l");
            Utils.logToConsole(mVerb + ": calling the Gateway's on-demand restart, " + restart);
            final FutureTask<?> onDemandRestart = new FutureTask<>(() -> {
                if (!claimed.compareAndSet(false, true)) return;
                try {
                    restart.invoke(sessionManager);
                } catch (ReflectiveOperationException | RuntimeException e) {
                    Utils.logError(mVerb + ": the on-demand restart failed: " + e + (e.getCause() == null ? "" : ", cause: " + e.getCause()));
                }
            }, null);
            SwingUtilities.invokeLater(onDemandRestart);
            return onDemandRestart;
        } catch (ReflectiveOperationException | RuntimeException e) {
            Utils.logToConsole(mVerb + ": no on-demand restart: " + e);
            return null;
        }
    }

    private static synchronized boolean beginLeave(CommandChannel channel, String verb, boolean pauseOnly) {
        if (_Leave != null) {
            return false;
        }
        _Leave = new Leave(channel, verb, pauseOnly);
        return true;
    }

    // The auto-restart time is set: the command is answered with it, once.
    private static void answerScheduled(String actionTimeText) {
        final Leave leave;
        synchronized (RestartTask.class) {
            leave = _Leave;
            if (leave.answered) {
                return;
            }
            leave.answered = true;
        }
        if (leave.channel != null) {
            leave.channel.writeAck(leave.requestId, leave.verb + " at " + actionTimeText);
            leave.channel.close();
        }
    }

    private static synchronized boolean gatewayStartsLeavingWithin(long milliseconds) {
        long end = System.nanoTime() + milliseconds * 1000000L;
        while (!_Leave.gatewayStarted) {
            long millisLeft = (end - System.nanoTime()) / 1000000L;
            if (millisLeft <= 0) {
                return false;
            }
            try {RestartTask.class.wait(millisLeft);} catch (InterruptedException e) {}
        }
        return true;
    }

    // Called where the Gateway is seen to start a restart. False when no RESTART or PAUSE is under way; else the
    // CLOSING of that command is sent to the subscribers, and the command is answered if it was not yet.
    static boolean gatewayStartedLeaving() {
        final Leave leave;
        final boolean answer;
        synchronized (RestartTask.class) {
            leave = _Leave;
            if (leave == null) {
                return false;
            }
            answer = !leave.answered;
            leave.answered = true;
            leave.gatewayStarted = true;
            RestartTask.class.notifyAll();
        }
        Utils.logToConsole(leave.verb + ": the Gateway started its restart");
        EventBroadcaster.instance().beginClosing(leave.pauseOnly ? "SHUTDOWN" : "RESTART");
        if (answer && leave.channel != null) {
            leave.channel.writeAck(leave.requestId, leave.verb + " at once");
            leave.channel.close();
        }
        return true;
    }

    // The Gateway refused the command or did not act on it: it stays, and the next RESTART or PAUSE is accepted.
    private static void endLeave(String refusal) {
        final Leave leave;
        final boolean answer;
        synchronized (RestartTask.class) {
            leave = _Leave;
            _Leave = null;
            answer = !leave.answered;
        }
        if (leave.channel == null) {
            return;
        }
        // A launcher that was told a time waits for it, and learns here that the Gateway stays
        if (answer || leave.channel.isOfThisProcess()) {
            leave.channel.writeNack(leave.requestId, refusal);
        }
        leave.channel.close();
    }

    // True from an accepted RESTART, PAUSE or STOP until the Gateway exits: nothing may sign in again in that time.
    static boolean leaving() {
        synchronized (RestartTask.class) {
            if (_Leave != null) {
                return true;
            }
        }
        return StopTask.shutdownInProgress();
    }

    static synchronized boolean pausing() {
        return _Leave != null && _Leave.pauseOnly;
    }

    private void writeInfo(String message) {if (mChannel != null) mChannel.writeInfo(message);}
    private void writeNack(String message) {if (mChannel != null) mChannel.writeNack(message);}

    private class Countdown extends JPanel {
        private  static final long serialVersionUID = 1L;
        
        private final Font font = new Font("Arial", Font.BOLD, 36);
        private final LocalDateTime countdownTo;
        
        public Countdown(final LocalDateTime countdownTo) {
            this.setSize(250, 250);
            this.setOpaque(false);
            this.countdownTo = countdownTo;
            MyScheduledExecutorService.getInstance().scheduleAtFixedRate(this::repaint, 0, 1, TimeUnit.SECONDS);
        }

        @Override
        public void paintComponent(Graphics g) {
            super.paintComponent(g);       
            
            final Duration secsRemaining = Duration.between(LocalDateTime.now(), countdownTo);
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
